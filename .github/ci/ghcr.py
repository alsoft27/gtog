"""Publica y comprueba la imagen validada sin reasignar una etiqueta existente."""
import base64
import hashlib
from io import BytesIO
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from zipfile import BadZipFile, ZipFile

from policy import ARCHIVE, DIGEST, IDENTITY, OUTPUT, archive_identity, docker_json, file_sha, require, summary, write_json

REPO = "alsoft27/gtog"
PACKAGE = "alsoft27/gtog-backend"
IMAGE = f"ghcr.io/{PACKAGE}"
SOURCE = f"https://github.com/{REPO}"
API = f"https://api.github.com/repos/{REPO}"
PACKAGE_API = "https://api.github.com/users/alsoft27/packages"
PRIVATE_PACKAGE = f"{PACKAGE_API}/container/gtog-backend"
WORKFLOW = "backend-image.yml"
MANIFEST_TYPES = {"application/vnd.oci.image.manifest.v1+json",
                  "application/vnd.docker.distribution.manifest.v2+json"}
MANUAL = ("No se puede distinguir un paquete inexistente de uno inaccesible. "
          "Comprueba su existencia y visibilidad como propietario en GitHub Packages. "
          "Si existe, concede acceso a alsoft27/gtog. Confirma la primera publicación solo si no existe.")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def request(url, authorization=None, accept="application/vnd.github+json", limit=2_000_000):
    require(urlsplit(url).scheme == "https", "El servicio devolvió una URL sin HTTPS.")
    headers = {"Accept": accept, "User-Agent": "gtog-backend-ci"}
    if authorization:
        headers["Authorization"] = authorization
    if urlsplit(url).hostname == "api.github.com":
        headers["X-GitHub-Api-Version"] = "2022-11-28"
    opener = build_opener(NoRedirect())
    try:
        response = opener.open(Request(url, headers=headers), timeout=12)
    except HTTPError as error:
        response = error
    with response:
        content = response.read(limit + 1)
        require(len(content) <= limit, "El servicio devolvió una respuesta mayor de la esperada.")
        return response.code, response.headers, content


def api(url, token=True):
    return request(url, f'Bearer {os.environ["GH_TOKEN"]}' if token else None)


def check_status(status, service):
    require(status not in (401, 403), f"{service} rechazó la autenticación o el permiso de acceso.")
    require(status == 200, f"Respuesta ambigua de {service} (HTTP {status}).")


def package_exists(allow_first):
    status, _, raw = api(PRIVATE_PACKAGE)
    if status == 404:
        # El endpoint para usuarios individuales puede mostrar un paquete privado mediante el listado autorizado.
        query = urlencode({"package_type": "container", "visibility": "private", "per_page": 100})
        status, headers, raw = api(f"{PACKAGE_API}?{query}")
        if status == 200:
            packages = json.loads(raw)
            require(isinstance(packages, list), "Listado de paquetes inesperado.")
            if any(package.get("name") == "gtog-backend" and package.get("visibility") == "private"
                   for package in packages):
                return True
            require('rel="next"' not in headers.get("Link", ""), MANUAL)
        elif status != 404:
            check_status(status, "GitHub Packages (listado)")
        public, _, _ = api(PRIVATE_PACKAGE, token=False)
        require(public != 200, "El paquete es públicamente accesible. La publicación está bloqueada.")
        require(public == 404 and allow_first, MANUAL)
        return False

    check_status(status, "GitHub Packages")
    package = json.loads(raw)
    require(package.get("name") == "gtog-backend" and package.get("package_type") == "container",
            "El paquete no corresponde a la imagen configurada.")
    require(package.get("visibility") == "private", "La publicación exige un paquete privado.")
    return True


def manifest(revision):
    auth = base64.b64encode(f'{os.environ["GITHUB_ACTOR"]}:{os.environ["GH_TOKEN"]}'.encode()).decode()
    query = urlencode({"service": "ghcr.io", "scope": f"repository:{PACKAGE}:pull"})
    status, _, raw = request(f"https://ghcr.io/token?{query}", f"Basic {auth}")
    check_status(status, "GHCR (token de lectura)")
    token = json.loads(raw)["token"]
    status, headers, raw = request(f"https://ghcr.io/v2/{PACKAGE}/manifests/sha-{revision}",
                                   f"Bearer {token}", ", ".join(sorted(MANIFEST_TYPES)))
    if status == 404:
        errors = json.loads(raw).get("errors")
        require(isinstance(errors, list) and errors and all(error.get("code") == "MANIFEST_UNKNOWN" for error in errors),
                "GHCR devolvió un 404 ambiguo. Comprueba el acceso del repositorio al paquete.")
        return None
    check_status(status, "GHCR (manifiesto)")
    data = json.loads(raw)
    digest = headers.get("Docker-Content-Digest")
    require(digest == "sha256:" + hashlib.sha256(raw).hexdigest(), "Digest de manifiesto distinto del contenido.")
    require(data.get("schemaVersion") == 2 and data.get("mediaType") in MANIFEST_TYPES
            and DIGEST.fullmatch(data["config"]["digest"]) and data["layers"]
            and all(DIGEST.fullmatch(layer["digest"]) for layer in data["layers"]),
            "GHCR no devolvió un manifiesto de imagen verificable.")
    return {"digest": digest, "config_id": data["config"]["digest"]}


def receipt_data(artifact_id):
    status, headers, _ = api(f"{API}/actions/artifacts/{artifact_id}/zip")
    require(status == 302 and "Location" in headers, "No se puede descargar el recibo de publicación.")
    # La URL de descarga ya está firmada. Nunca reenviar GITHUB_TOKEN al almacén de artefactos.
    status, _, raw = request(headers["Location"], limit=128_000)
    check_status(status, "GitHub Actions (recibo)")
    with ZipFile(BytesIO(raw)) as archive:
        entry = archive.getinfo("publication-receipt.json")
        require(entry.file_size <= 16_000, "Tamaño inesperado del recibo.")
        return json.loads(archive.read(entry))


def receipt_matches(receipt, run, revision, remote):
    return (
        receipt.get("run_id") == str(run["id"])
        and receipt.get("publication_attempt") == str(run["run_attempt"])
        and re.fullmatch(r"[a-f0-9]{64}", receipt.get("archive_sha", ""))
        and str(receipt.get("validation_attempt", "")).isdigit()
        and 0 < int(receipt["validation_attempt"]) <= run["run_attempt"]
        and receipt.get("revision") == revision
        and receipt.get("image") == IMAGE
        and receipt.get("source") == SOURCE
        and receipt.get("visibility") == "private"
        and receipt.get("digest") == remote["digest"]
        and receipt.get("config_id") == remote["config_id"]
        and isinstance(receipt.get("layers"), list) and receipt["layers"]
        and all(isinstance(layer, str) and DIGEST.fullmatch(layer) for layer in receipt["layers"])
    )


def verified_publication(revision, remote):
    query = urlencode({"event": "workflow_dispatch", "status": "success", "head_sha": revision,
                       "branch": "main", "per_page": 100})
    status, _, raw = api(f"{API}/actions/workflows/{WORKFLOW}/runs?{query}")
    check_status(status, "GitHub Actions (ejecuciones)")
    for run in json.loads(raw)["workflow_runs"]:
        if (run["head_sha"], run["head_branch"], run["conclusion"], run["head_repository"]["full_name"],
                run["event"], run["path"]) != (revision, "main", "success", REPO, "workflow_dispatch",
                                              f".github/workflows/{WORKFLOW}"):
            continue
        status, _, raw = api(f'{API}/actions/runs/{run["id"]}/artifacts?per_page=100')
        check_status(status, "GitHub Actions (artefactos)")
        for artifact in json.loads(raw)["artifacts"]:
            if (artifact["name"] == f'publication-receipt-{run["run_attempt"]}'
                    and not artifact["expired"] and receipt_matches(receipt_data(artifact["id"]), run, revision, remote)):
                return True
    return False


def record_checkout(revision):
    require(re.fullmatch(r"[a-f0-9]{40}", revision)
            and os.environ["GITHUB_REPOSITORY"] == REPO and os.environ["GITHUB_REF"] == "refs/heads/main",
            "La publicación solo está disponible para una revisión de alsoft27/gtog en main.")
    require(subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() == revision,
            "El checkout no corresponde a la revisión solicitada.")


def preflight(revision, allow_first):
    status, _, raw = api(API)
    check_status(status, "GitHub (repositorio)")
    require(json.loads(raw).get("full_name") == REPO, "No se pudo acreditar el acceso al repositorio.")
    exists = package_exists(allow_first)
    remote = manifest(revision) if exists else None
    if remote:
        require(verified_publication(revision, remote),
                "Ya existe una etiqueta sin recibo válido de una ejecución satisfactoria. "
                "Consulta la recuperación manual y conserva la etiqueta.")
        summary(f"Publicación previa verificada: `{IMAGE}@{remote['digest']}`. Se reutiliza sin reconstruir.")
    elif exists:
        summary("Paquete privado comprobado. La revisión aún no tiene etiqueta.")
    else:
        summary("Primera publicación tras comprobación manual del propietario.")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as file:
        file.write(f"build={'false' if remote else 'true'}\n")


def validated_archive(revision):
    identity = json.loads(IDENTITY.read_text())
    require(file_sha(ARCHIVE) == identity["archive_sha"] == os.environ["VALIDATED_ARCHIVE_SHA"],
            "SHA-256 del archivo distinto del que superó la validación.")
    attempt = identity["validation_attempt"]
    require(identity["run_id"] == os.environ["GITHUB_RUN_ID"] and attempt.isdigit()
            and 0 < int(attempt) <= int(os.environ["GITHUB_RUN_ATTEMPT"])
            and identity["revision"] == revision and identity["source"] == SOURCE,
            "La evidencia no corresponde a esta ejecución y revisión.")
    require(all(identity.get(key) == value for key, value in archive_identity().items()),
            "La configuración, capas o etiquetas OCI del archivo no coinciden con la evidencia.")
    return identity


def verify_docker_image(reference, identity):
    image = docker_json("image", "inspect", reference)[0]
    labels = image["Config"]["Labels"]
    require(image["Id"] == identity["config_id"] and image["RootFS"]["Layers"] == identity["layers"]
            and (image["Os"], image["Architecture"]) == ("linux", "amd64")
            and labels["org.opencontainers.image.source"] == identity["source"]
            and labels["org.opencontainers.image.revision"] == identity["revision"],
            "El ID de configuración, las capas o las etiquetas OCI no coinciden con la imagen validada.")


def docker(*args, **kwargs):
    subprocess.run(["docker", *args], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True, **kwargs)


def checked_manifest(revision):
    for attempt in range(6):
        try:
            if package_exists(False):
                result = manifest(revision)
                if result:
                    return result
        except ValueError as error:
            if str(error) != MANUAL:
                raise
        if attempt != 5:
            time.sleep(3)
    raise ValueError("No se pudo confirmar la etiqueta y la visibilidad privada después del push.")


def publish(revision, allow_first):
    identity = validated_archive(revision)
    reference = f"{IMAGE}:sha-{revision}"
    docker("load", "--input", str(ARCHIVE))
    verify_docker_image(reference, identity)
    with tempfile.TemporaryDirectory(prefix="docker-auth-", dir=OUTPUT) as credentials:
        os.environ["DOCKER_CONFIG"] = credentials
        docker("login", "ghcr.io", "--username", os.environ["GITHUB_ACTOR"], "--password-stdin",
               input=os.environ["GH_TOKEN"] + "\n", text=True)
        remote = manifest(revision) if package_exists(allow_first) else None
        if remote:
            require(int(identity["validation_attempt"]) < int(os.environ["GITHUB_RUN_ATTEMPT"])
                    and remote["config_id"] == identity["config_id"],
                    "La etiqueta ya existe. No se puede verificar como recuperación de esta publicación.")
            summary("Recuperación tras publicación interrumpida: se verifica la etiqueta existente sin push.")
        else:
            docker("push", reference)
            remote = checked_manifest(revision)
        require(remote["config_id"] == identity["config_id"], "El manifiesto remoto no apunta a la configuración validada.")
        deployed = f"{IMAGE}@{remote['digest']}"
        docker("pull", "--platform", "linux/amd64", deployed)
        verify_docker_image(deployed, identity)
        require(deployed in docker_json("image", "inspect", deployed)[0]["RepoDigests"],
                "Docker no pudo acreditar la descarga por el digest publicado.")
        require(manifest(revision) == remote and package_exists(False),
                "La etiqueta o la visibilidad del paquete cambió durante la comprobación.")
    write_json(OUTPUT / "publication-receipt.json", {
        **identity, **remote, "image": IMAGE, "publication_attempt": os.environ["GITHUB_RUN_ATTEMPT"],
        "visibility": "private",
    })
    summary(f"Imagen privada verificada: `{reference}`.")
    summary(f"Referencia de despliegue: `{deployed}`.")
    summary("Pendientes en infraestructura: promoción por digest, recursos, Atlas real, HTTPS y Caddy.")


if __name__ == "__main__":
    try:
        revision = os.environ["GITHUB_SHA"]
        record_checkout(revision)
        allow_first = os.environ.get("CONFIRM_NEW_PACKAGE") == "true"
        command = {"check": preflight, "publish": publish}[sys.argv[1]]
        command(revision, allow_first)
    except (ValueError, KeyError, TypeError, OSError, URLError, BadZipFile, subprocess.SubprocessError) as error:
        # Nunca mostrar respuestas crudas, URLs firmadas ni argumentos de Docker.
        print(str(error) if type(error) is ValueError else "Falló una comprobación de GHCR o GitHub Actions.", file=sys.stderr)
        sys.exit(1)
