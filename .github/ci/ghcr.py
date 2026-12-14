"""Publica y comprueba la imagen validada sin reasignar una etiqueta existente."""
import base64
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener

from policy import ARCHIVE, DIGEST, IDENTITY, OUTPUT, archive_identity, docker_json, file_sha, require, summary, write_json

REPO = "alsoft27/gtog"
PACKAGE = "alsoft27/gtog-backend"
IMAGE = f"ghcr.io/{PACKAGE}"
SOURCE = f"https://github.com/{REPO}"
MANIFEST_TYPES = {"application/vnd.oci.image.manifest.v1+json",
                  "application/vnd.docker.distribution.manifest.v2+json"}
INDEX_TYPES = {"application/vnd.oci.image.index.v1+json",
               "application/vnd.docker.distribution.manifest.list.v2+json"}
REQUEST_ID = re.compile(r"[0-9a-f]{1,16}(?::[0-9a-f]{1,16}){3,5}", re.IGNORECASE)
ERROR_CODES = {
    "DENIED": "El registro denegó el acceso.",
    "UNAUTHORIZED": "El registro requiere autenticación.",
    "NAME_UNKNOWN": "El registro no reconoce el nombre del paquete.",
    "MANIFEST_UNKNOWN": "El registro no encuentra el manifiesto solicitado.",
}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def request(path, authorization, accept="application/json"):
    headers = {"Accept": accept, "User-Agent": "gtog-backend-ci", "Authorization": authorization}
    opener = build_opener(NoRedirect())
    try:
        response = opener.open(Request(f"https://ghcr.io{path}", headers=headers), timeout=12)
    except HTTPError as error:
        response = error
    except URLError:
        raise ValueError("No se pudo conectar con GHCR.") from None
    with response:
        limit = 2_000_000
        content = response.read(limit + 1)
        require(len(content) <= limit, "El servicio devolvió una respuesta mayor de la esperada.")
        return response.code, response.headers, content


def registry_errors(raw):
    try:
        body = json.loads(raw)
    except (ValueError, RecursionError):
        return []
    errors = body.get("errors") if isinstance(body, dict) else None
    if not isinstance(errors, list):
        return []
    return [error.get("code") if isinstance(error, dict) else None for error in errors]


def check_status(response, operation):
    status, headers, raw = response
    if status == 200:
        return
    details = []
    request_id = headers.get("X-GitHub-Request-Id", "")
    if REQUEST_ID.fullmatch(request_id):
        details.append(f"X-GitHub-Request-Id={request_id}.")
    for code in registry_errors(raw)[:10]:
        if isinstance(code, str) and code in ERROR_CODES:
            details.append(ERROR_CODES[code])
    reason = "Autenticación o acceso rechazado." if status in (401, 403) else "Respuesta inesperada."
    detail = " ".join(dict.fromkeys(details))
    raise ValueError(f"{operation} (HTTP {status}). {reason} {detail}".rstrip())


def manifest(revision):
    auth = base64.b64encode(f'{os.environ["GITHUB_ACTOR"]}:{os.environ["GH_TOKEN"]}'.encode()).decode()
    query = urlencode({"service": "ghcr.io", "scope": f"repository:{PACKAGE}:pull,push"})
    response = request(f"/token?{query}", f"Basic {auth}")
    check_status(response, "GHCR (token del registro)")
    token = json.loads(response[2])["token"]
    response = request(f"/v2/{PACKAGE}/manifests/sha-{revision}", f"Bearer {token}",
                       ", ".join(sorted(MANIFEST_TYPES | INDEX_TYPES)))
    status, headers, raw = response
    if status == 404:
        codes = registry_errors(raw)
        if codes and all(code == "MANIFEST_UNKNOWN" for code in codes):
            return None

    check_status(response, "GHCR (manifiesto)")
    data = json.loads(raw)
    digest = headers.get("Docker-Content-Digest")
    require(digest == "sha256:" + hashlib.sha256(raw).hexdigest(),
            "Digest de manifiesto distinto del contenido.")
    require(data.get("schemaVersion") == 2, "GHCR no devolvió un manifiesto de imagen verificable.")
    media_type = data.get("mediaType")
    if media_type in INDEX_TYPES:
        # Un índice también ocupa la etiqueta. Una publicación de GTog debe ser una imagen única.
        return {"digest": digest, "config_id": None}
    require(media_type in MANIFEST_TYPES and DIGEST.fullmatch(data["config"]["digest"])
            and data["layers"] and all(DIGEST.fullmatch(layer["digest"]) for layer in data["layers"]),
            "GHCR no devolvió un manifiesto de imagen verificable.")
    return {"digest": digest, "config_id": data["config"]["digest"]}


def record_checkout(revision):
    require(re.fullmatch(r"[a-f0-9]{40}", revision)
            and os.environ["GITHUB_REPOSITORY"] == REPO and os.environ["GITHUB_REF"] == "refs/heads/main",
            "La publicación solo está disponible para una revisión de alsoft27/gtog en main.")
    require(subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() == revision,
            "El checkout no corresponde a la revisión solicitada.")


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
    try:
        subprocess.run(["docker", *args], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True, **kwargs)
    except subprocess.CalledProcessError:
        raise ValueError(f"Docker falló durante la operación {args[0]}.") from None


def publish(revision):
    identity = validated_archive(revision)
    reference = f"{IMAGE}:sha-{revision}"
    docker("load", "--input", str(ARCHIVE))
    verify_docker_image(reference, identity)
    with tempfile.TemporaryDirectory(prefix="docker-auth-", dir=OUTPUT) as credentials:
        os.environ["DOCKER_CONFIG"] = credentials
        docker("login", "ghcr.io", "--username", os.environ["GITHUB_ACTOR"], "--password-stdin",
               input=os.environ["GH_TOKEN"] + "\n", text=True)
        existing = manifest(revision)
        if existing:
            deployed = f"{IMAGE}@{existing['digest']}"
            summary(f"La etiqueta `{reference}` ya existe con digest `{deployed}`. Publicación detenida.")
            raise ValueError(f"La etiqueta ya existe con digest {deployed}.")

        docker("push", reference)
        remote = manifest(revision)
        require(remote is not None, "GHCR aún no muestra el manifiesto tras el push.")
        require(remote["config_id"] == identity["config_id"], "El manifiesto remoto no apunta a la configuración validada.")
        deployed = f"{IMAGE}@{remote['digest']}"
        docker("pull", "--platform", "linux/amd64", deployed)
        verify_docker_image(deployed, identity)
        require(deployed in docker_json("image", "inspect", deployed)[0]["RepoDigests"],
                "Docker no pudo acreditar la descarga por el digest publicado.")
        require(manifest(revision) == remote, "La etiqueta cambió durante la comprobación.")

    write_json(OUTPUT / "publication-receipt.json", {
        **identity, **remote, "image": IMAGE, "publication_attempt": os.environ["GITHUB_RUN_ATTEMPT"],
    })
    summary(f"Publicación verificada: `{reference}`.")
    summary(f"Referencia de despliegue: `{deployed}`.")
    summary("El propietario debe confirmar en GitHub Packages que el paquete es privado antes de autorizar su despliegue.")


if __name__ == "__main__":
    try:
        revision = os.environ["GITHUB_SHA"]
        record_checkout(revision)
        publish(revision)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as error:
        # Nunca mostrar respuestas crudas ni argumentos o salidas de Docker.
        print(str(error) if type(error) is ValueError else "Falló una comprobación de GHCR o Docker.", file=sys.stderr)
        sys.exit(1)
