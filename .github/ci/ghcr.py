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
REQUEST_ID = re.compile(r"[0-9a-f]{1,16}(?::[0-9a-f]{1,16}){3,5}", re.IGNORECASE)
ERROR_MESSAGES = {
    "Bad credentials": "Credenciales rechazadas.",
    "Requires authentication": "La operación requiere autenticación.",
    "Resource not accessible by integration": "La instalación no tiene acceso al recurso.",
    "Not Found": "Recurso no visible con esta credencial.",
    "Bad Request": "GitHub rechazó la petición.",
    "Validation Failed": "GitHub rechazó los parámetros de la petición.",
    "The value of `per_page` multiplied by `page` cannot be greater than 10000.":
        "La paginación supera el límite de GitHub.",
}
ERROR_CODES = {
    "DENIED": "El registro denegó el acceso.",
    "UNAUTHORIZED": "El registro requiere autenticación.",
    "NAME_UNKNOWN": "El registro no reconoce el nombre del paquete.",
    "MANIFEST_UNKNOWN": "El registro no encuentra el manifiesto solicitado.",
}
QUERY_FIELDS = {"visibility", "package_type", "page", "per_page"}
VALIDATION_CODES = {"invalid", "missing", "missing_field"}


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


def error_detail(headers, raw):
    details = []
    request_id = headers.get("X-GitHub-Request-Id", "")
    if REQUEST_ID.fullmatch(request_id):
        details.append(f"X-GitHub-Request-Id={request_id}.")
    try:
        body = json.loads(raw) if len(raw) <= 16_384 else None
    except (ValueError, RecursionError):
        return " ".join(details)
    if isinstance(body, dict):
        message = body.get("message")
        if isinstance(message, str) and message in ERROR_MESSAGES:
            details.append(ERROR_MESSAGES[message])
        errors = body.get("errors")
        if isinstance(errors, list):
            for error in errors[:10]:
                if not isinstance(error, dict):
                    continue
                code, field = error.get("code"), error.get("field")
                if isinstance(code, str) and code in ERROR_CODES:
                    details.append(ERROR_CODES[code])
                elif isinstance(code, str) and code in VALIDATION_CODES and isinstance(field, str) and field in QUERY_FIELDS:
                    details.append(f"GitHub señaló un problema con el parámetro {field}.")
    return " ".join(dict.fromkeys(details))


def check_status(response, operation, expected=200):
    status, headers, raw = response
    if status == expected:
        return
    reason = "Autenticación o acceso rechazado." if status in (401, 403) else "Respuesta inesperada."
    detail = error_detail(headers, raw)
    raise ValueError(f"{operation} (HTTP {status}). {reason} {detail}".rstrip())


def require_private_package(package):
    require(isinstance(package, dict) and package.get("name") == "gtog-backend"
            and package.get("package_type") == "container", "El paquete no corresponde a la imagen configurada.")
    require(package.get("visibility") == "private", "La publicación exige un paquete privado.")


def package_exists(allow_first):
    response = api(PRIVATE_PACKAGE)
    if response[0] != 404:
        check_status(response, "GitHub Packages (consulta del paquete)")
        require_private_package(json.loads(response[2]))
        return True

    # El listado autorizado puede mostrar el paquete privado aunque la consulta directa devuelva 404.
    query = urlencode({"package_type": "container", "per_page": 100})
    listing = api(f"{PACKAGE_API}?{query}")
    check_status(listing, "GitHub Packages (listado)")
    _, headers, raw = listing
    packages = json.loads(raw)
    require(isinstance(packages, list) and all(isinstance(package, dict) for package in packages),
            "Listado de paquetes inesperado.")
    matches = [package for package in packages if package.get("name") == "gtog-backend"]
    require(len(matches) <= 1, "El listado devolvió varios candidatos para gtog-backend.")
    if matches:
        require_private_package(matches[0])
        return True

    require('rel="next"' not in headers.get("Link", ""), MANUAL)
    public = api(PRIVATE_PACKAGE, token=False)
    require(public[0] != 200, "El paquete es públicamente accesible. La publicación está bloqueada.")
    check_status(public, "GitHub Packages (consulta pública)", expected=404)
    require(allow_first, MANUAL)
    return False


def manifest(revision):
    auth = base64.b64encode(f'{os.environ["GITHUB_ACTOR"]}:{os.environ["GH_TOKEN"]}'.encode()).decode()
    query = urlencode({"service": "ghcr.io", "scope": f"repository:{PACKAGE}:pull"})
    response = request(f"https://ghcr.io/token?{query}", f"Basic {auth}")
    check_status(response, "GHCR (token de lectura)")
    token = json.loads(response[2])["token"]
    response = request(f"https://ghcr.io/v2/{PACKAGE}/manifests/sha-{revision}",
                       f"Bearer {token}", ", ".join(sorted(MANIFEST_TYPES)))
    status, headers, raw = response
    if status == 404:
        try:
            body = json.loads(raw)
        except ValueError:
            body = None
        errors = body.get("errors") if isinstance(body, dict) else None
        if isinstance(errors, list) and errors and all(
                isinstance(error, dict) and error.get("code") == "MANIFEST_UNKNOWN" for error in errors):
            return None
    check_status(response, "GHCR (manifiesto, comprueba el acceso al paquete)")
    data = json.loads(raw)
    digest = headers.get("Docker-Content-Digest")
    require(digest == "sha256:" + hashlib.sha256(raw).hexdigest(), "Digest de manifiesto distinto del contenido.")
    require(data.get("schemaVersion") == 2 and data.get("mediaType") in MANIFEST_TYPES
            and DIGEST.fullmatch(data["config"]["digest"]) and data["layers"]
            and all(DIGEST.fullmatch(layer["digest"]) for layer in data["layers"]),
            "GHCR no devolvió un manifiesto de imagen verificable.")
    return {"digest": digest, "config_id": data["config"]["digest"]}


def receipt_data(artifact_id):
    response = api(f"{API}/actions/artifacts/{artifact_id}/zip")
    check_status(response, "GitHub Actions (ubicación del recibo)", expected=302)
    headers = response[1]
    require("Location" in headers, "No se puede descargar el recibo de publicación.")
    # La URL de descarga ya está firmada. Nunca reenviar GITHUB_TOKEN al almacén de artefactos.
    response = request(headers["Location"], limit=128_000)
    check_status(response, "GitHub Actions (descarga del recibo)")
    with ZipFile(BytesIO(response[2])) as archive:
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
    response = api(f"{API}/actions/workflows/{WORKFLOW}/runs?{query}")
    check_status(response, "GitHub Actions (ejecuciones)")
    for run in json.loads(response[2])["workflow_runs"]:
        if (run["head_sha"], run["head_branch"], run["conclusion"], run["head_repository"]["full_name"],
                run["event"], run["path"]) != (revision, "main", "success", REPO, "workflow_dispatch",
                                              f".github/workflows/{WORKFLOW}"):
            continue
        response = api(f'{API}/actions/runs/{run["id"]}/artifacts?per_page=100')
        check_status(response, "GitHub Actions (artefactos)")
        for artifact in json.loads(response[2])["artifacts"]:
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
    response = api(API)
    check_status(response, "GitHub (repositorio)")
    require(json.loads(response[2]).get("full_name") == REPO, "No se pudo acreditar el acceso al repositorio.")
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
