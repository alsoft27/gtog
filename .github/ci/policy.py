"""Comprueba la evidencia local y genera informes que se pueden publicar."""
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile

OUTPUT = Path("execution-logs/ci")
ARCHIVE = OUTPUT / "image/backend.tar"
IDENTITY = OUTPUT / "image/identity.json"
DIGEST = re.compile(r"sha256:[a-f0-9]{64}\Z")
IDENTIFIER = re.compile(r"[A-Za-z0-9_.:+~-]{1,150}\Z")
SHADOW_CVE = "CVE-2026-150246"
SHADOW_PACKAGES = ("login", "passwd")
SHADOW_VERSION = "1:4.13+dfsg1-4ubuntu3.4"
SHADOW_EXPIRY = datetime(2026, 12, 20, tzinfo=timezone.utc)
SHADOW_ADVISORY = "https://ubuntu.com/security/notices/USN-9867-1"
SHADOW_REASON = "Canonical confirma esta revisión de Noble como corregida en USN-9867-1."


def require(condition, message):
    if not condition:
        raise ValueError(message)


def summary(line):
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as file:
        file.write(line + "\n")


def scan_evidence(line):
    print(line)
    summary(line)


def write_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def file_sha(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def docker_json(*args):
    return json.loads(subprocess.check_output(["docker", *args]))


def list_field(item, key):
    value = item.get(key, [])
    require(isinstance(value, list) and all(isinstance(entry, dict) for entry in value),
            f"Campo {key} inválido en el informe.")
    return value


def safe_identifier(value):
    return value if isinstance(value, str) and IDENTIFIER.fullmatch(value) else "[omitido]"


def installed_shadow_fix(packages, name):
    entries = [package for package in packages if package.get("Name") == name]
    if len(entries) != 1:
        return False
    package = entries[0]
    epoch = package.get("Epoch")
    return (type(epoch) is int and epoch == 1
            and f'{epoch}:{package.get("Version")}-{package.get("Release")}' == SHADOW_VERSION)


def evaluate(report, *, now=None):
    require(isinstance(report, dict) and report.get("SchemaVersion") == 2, "Esquema de Trivy inválido.")
    require(report.get("ArtifactType") == "container_image", "El informe no corresponde a una imagen.")
    results = list_field(report, "Results")
    require(results, "Informe sin resultados.")
    metadata = report.get("Metadata")
    os_metadata = metadata.get("OS") if isinstance(metadata, dict) else None
    os_results = [result for result in results if result.get("Class") == "os-pkgs"]
    noble = (isinstance(os_metadata, dict) and os_metadata.get("Family") == "ubuntu"
             and os_metadata.get("Name") == "24.04"
             and len(os_results) == 1 and os_results[0].get("Type") == "ubuntu")
    shadow_packages = list_field(os_results[0], "Packages") if noble else []
    shadow_fixed = {name for name in SHADOW_PACKAGES if installed_shadow_fix(shadow_packages, name)}
    before_expiry = (datetime.now(timezone.utc) if now is None else now) < SHADOW_EXPIRY
    shadow_detected = False
    operating_system = java = False
    findings = []
    secret_count = 0
    for result in results:
        require(isinstance(result.get("Target"), str) and result["Target"], "Resultado sin objetivo.")
        packages = list_field(result, "Packages")
        if result.get("Class") == "os-pkgs" and result.get("Type") == "ubuntu":
            operating_system |= any(package.get("Name") for package in packages)
        if result.get("Class") == "lang-pkgs" and result.get("Type") == "jar":
            java |= any(str(package.get("Name", "")).split(":")[-1] == "spring-boot" for package in packages)
        secret_count += len(list_field(result, "Secrets"))
        for issue in list_field(result, "Vulnerabilities"):
            severity = issue.get("Severity")
            require(severity in {"CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN"},
                    "Vulnerabilidad sin severidad válida.")
            require(isinstance(issue.get("VulnerabilityID"), str) and issue["VulnerabilityID"]
                    and isinstance(issue.get("PkgName"), str) and issue["PkgName"]
                    and isinstance(issue.get("InstalledVersion"), str) and issue["InstalledVersion"],
                    "Vulnerabilidad incompleta.")
            fix = issue.get("FixedVersion", "")
            require(isinstance(fix, str), "Corrección inválida en el informe.")
            decision = "informar"
            if severity == "CRITICAL" or (severity == "HIGH" and fix.strip()):
                decision = "bloquear"
            elif severity == "HIGH":
                decision = "requiere revisión expresa"
            finding = {
                "id": safe_identifier(issue["VulnerabilityID"]),
                "package": safe_identifier(issue["PkgName"]),
                "installed": safe_identifier(issue["InstalledVersion"]),
                "fixed": ", ".join(safe_identifier(version.strip()) for version in fix.split(",")) if fix else "",
                "severity": severity, "decision": decision,
            }
            if issue["VulnerabilityID"] == SHADOW_CVE:
                shadow_detected = True
                expected_pkg_id = f'{issue["PkgName"]}@{SHADOW_VERSION}'
                if (before_expiry and noble and result is os_results[0]
                        and severity == "HIGH" and issue["PkgName"] in shadow_fixed
                        and issue["InstalledVersion"] == SHADOW_VERSION and not fix
                        and issue.get("Status", "unknown") in ("affected", "unknown")
                        and issue.get("PkgID", expected_pkg_id) == expected_pkg_id):
                    finding["decision"] = "exceptuar"
                    finding["exception"] = {
                        "reason": SHADOW_REASON, "expires_at": SHADOW_EXPIRY.isoformat(), "reference": SHADOW_ADVISORY,
                    }
            findings.append(finding)
    require(operating_system and java, "Falta evidencia del análisis de Ubuntu o del JAR de Spring Boot.")
    passed = secret_count == 0 and all(finding["decision"] in {"informar", "exceptuar"} for finding in findings)
    outcome = {"passed": passed, "coverage": ["ubuntu", "java"], "secrets": secret_count, "vulnerabilities": findings}
    if noble and not shadow_detected:
        outcome["exception_notice"] = f"Trivy ya no detecta {SHADOW_CVE} en la imagen Noble. Se puede retirar la excepción."
    return outcome


def scan_report(raw):
    output = OUTPUT / "trivy-report.json"
    try:
        report = evaluate(json.loads(raw.read_text(encoding="utf-8")))
    except (ValueError, KeyError, TypeError, OSError) as exc:
        # Los errores del decodificador y el informe original pueden contener datos sensibles.
        message = str(exc) if type(exc) is ValueError else "Informe de Trivy no válido o no disponible."
        write_json(output, {"passed": False, "result": "invalid_report", "error": message})
        scan_evidence(f"Trivy: análisis inválido o incompleto. {message} Publicación bloqueada.")
        raise ValueError(message) from None
    counts = {severity: sum(finding["severity"] == severity for finding in report["vulnerabilities"])
              for severity in ("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN")}
    blocking = [finding for finding in report["vulnerabilities"] if finding["decision"] not in {"informar", "exceptuar"}]
    excepted = [finding for finding in report["vulnerabilities"] if finding["decision"] == "exceptuar"]
    report.update(total_vulnerabilities=sum(counts.values()), severities=counts, blocking_vulnerabilities=len(blocking),
                  total_findings=sum(counts.values()) + report["secrets"], blocking_findings=len(blocking) + report["secrets"],
                  excepted_findings=len(excepted))
    write_json(output, report)
    severities = ", ".join(f"{name}={count}" for name, count in counts.items())
    scan_evidence(f"Trivy: cobertura Ubuntu y Java. Hallazgos totales: {report['total_findings']}. "
                  f"Hallazgos bloqueantes efectivos: {report['blocking_findings']}. Hallazgos exceptuados: {len(excepted)}. "
                  f"Vulnerabilidades: {report['total_vulnerabilities']} "
                  f"({severities}). Vulnerabilidades bloqueantes: {len(blocking)}. Secretos: {report['secrets']}.")
    for finding in blocking:
        scan_evidence(f"- {finding['id']} ({finding['severity']}), {finding['package']} "
                      f"{finding['installed']}, versión corregida: {finding['fixed'] or 'sin corrección disponible'}.")
    for finding in excepted:
        exception = finding["exception"]
        scan_evidence(f"- Exceptuado: {finding['id']} ({finding['severity']}), {finding['package']} {finding['installed']}. "
                      f"{exception['reason']} Caduca {exception['expires_at']}. {exception['reference']}")
    if "exception_notice" in report:
        scan_evidence(report["exception_notice"])
    if report["passed"]:
        scan_evidence("Trivy: política superada.")
    if blocking:
        scan_evidence("Trivy: publicación bloqueada por vulnerabilidades.")
    if report["secrets"]:
        scan_evidence("Trivy: publicación bloqueada por secretos.")
    require(report["passed"], "Trivy bloqueó la publicación. Consultar el informe saneado.")


def junit():
    totals = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
    destination = OUTPUT / "junit"
    destination.mkdir(parents=True, exist_ok=True)
    for path in sorted(Path("target/surefire-reports").glob("TEST-*.xml")):
        original = ET.parse(path).getroot()
        attributes = {"name": safe_identifier(original.get("name"))}
        for key in totals:
            value = int(original.attrib[key])
            require(value >= 0, "Recuento JUnit inválido.")
            totals[key] += value
            attributes[key] = str(value)
        suite = ET.Element("testsuite", attributes)
        for test in original.findall("testcase"):
            case = ET.SubElement(suite, "testcase", {
                "classname": safe_identifier(test.get("classname")),
                "name": safe_identifier(re.split(r"[\[(]", test.get("name", ""), maxsplit=1)[0]),
                "time": test.get("time", "") if re.fullmatch(r"[0-9.]+", test.get("time", "")) else "0",
            })
            for status in ("failure", "error", "skipped"):
                if test.find(status) is not None:
                    ET.SubElement(case, status)
        ET.ElementTree(suite).write(destination / path.name, encoding="utf-8", xml_declaration=True)
    write_json(OUTPUT / "test-counts.json", totals)
    summary("Pruebas Maven: " + ", ".join(f"{key}={value}" for key, value in totals.items()))


def test_gate():
    totals = json.loads((OUTPUT / "test-counts.json").read_text())
    require(totals["tests"] >= 1464 and not any(totals[key] for key in ("failures", "errors", "skipped")),
            "La suite no conserva las 1.464 pruebas de referencia sin fallos ni omisiones.")


def inspect_image(image):
    config = docker_json("image", "inspect", image)[0]
    runtime = config["Config"]
    require((config["Os"], config["Architecture"], runtime["User"]) == ("linux", "amd64", "10001:10001"),
            "Plataforma o usuario de ejecución inesperados.")
    require(runtime["Entrypoint"] == ["java", "-jar", "/app/gtog.jar"] and
            set(runtime["ExposedPorts"]) == {"8080/tcp"}, "Entrypoint o puerto inesperados.")
    variables = dict(item.split("=", 1) for item in runtime["Env"])
    require(variables.get("TZ") == "UTC" and variables.get("GTOG_REQUIRE_EXTERNAL_CONFIG") == "true",
            "Zona horaria o guarda de despliegue inesperadas.")
    require(not any(re.search(r"SPRING_|MONGODB|MAILJET|SECRET|PASSWORD|TOKEN|MAPBOX|CREDENTIAL", name, re.I)
                    for name in variables), "Configuración de despliegue o credenciales empaquetadas.")
    version = subprocess.check_output(
        ["docker", "run", "--rm", "--network", "none", "--entrypoint", "java", image, "-version"],
        stderr=subprocess.STDOUT, text=True)
    require('version "25.0.5"' in version and "+8" in version, "Versión de Java inesperada.")
    packages = subprocess.check_output(
        ["docker", "run", "--rm", "--network", "none", "--entrypoint", "dpkg-query", image,
         "-W", "libc6", "libc-bin", "locales"], text=True)
    summary("Paquetes Ubuntu en runtime: " + ", ".join(" ".join(line.split()) for line in packages.splitlines()))
    subprocess.run(["docker", "run", "--rm", "--network", "none", "--entrypoint", "bash", image, "-ec",
                    'test "$(id -u):$(id -g)" = 10001:10001 && test "$(date +%Z)" = UTC '
                    '&& ! command -v javac && ! command -v mvn && test ! -d /build'], check=True)
    history = subprocess.check_output(
        ["docker", "history", "--no-trunc", "--format", "{{.CreatedBy}}", image], text=True)
    require(history.strip() and config["RootFS"]["Layers"], "Historial o capas de imagen ausentes.")
    require(not re.search(r"[A-Z_]*(PASSWORD|TOKEN|SECRET|API_KEY)[A-Z_]*\s*=|mongodb(?:\+srv)?://[^\s]+@",
                          history, re.I), "El historial contiene posibles credenciales.")
    run = f'gtog-{os.environ["GITHUB_RUN_ID"]}-{os.environ["GITHUB_RUN_ATTEMPT"]}'
    container = subprocess.check_output(
        ["docker", "create", "--network", "none", "--label", f"org.gtog.ci-run={run}", image],
        text=True).strip()
    try:
        jar_path = OUTPUT / "runtime/gtog.jar"
        subprocess.run(["docker", "cp", f"{container}:/app/gtog.jar", str(jar_path)], check=True)
        with ZipFile(jar_path) as jar:
            names = jar.namelist()
            require(not any(re.search(r"(?:^|/)application-(prod|test)\.(properties|ya?ml)$", name)
                            for name in names), "El JAR incluye configuración específica de un despliegue.")
            require("BOOT-INF/classes/application-dev.properties" in names and
                    b"Spring-Boot-Version: 4.1.3" in jar.read("META-INF/MANIFEST.MF"), "JAR inesperado.")
    finally:
        subprocess.run(["docker", "rm", "-v", container], check=True, stdout=subprocess.DEVNULL)
    metadata = json.loads((OUTPUT / "runtime/build.json").read_text())
    materials = metadata.get("buildx.build.provenance", {}).get("materials", [])
    for material in materials:
        uri = material.get("uri", "")
        digest = material.get("digest", {}).get("sha256", "")
        if re.fullmatch(r"pkg:docker/(?:library/)?eclipse-temurin@25\.0\.5_8-(?:jdk|jre)-noble(?:\?platform=linux%2Famd64)?",
                        uri) and DIGEST.fullmatch("sha256:" + digest):
            summary(f"Base de construcción registrada: {uri} @ sha256:{digest}.")
    summary("Imagen inspeccionada: Temurin 25.0.5+8, linux/amd64, 10001:10001, UTC y 8080/tcp. JAR Boot 4.1.3.")


def archive_identity():
    with tarfile.open(ARCHIVE) as archive:
        manifest = json.load(archive.extractfile("manifest.json"))
        require(len(manifest) == 1, "El archivo debe contener una única imagen.")
        config_bytes = archive.extractfile(manifest[0]["Config"]).read()
        config = json.loads(config_bytes)
    layers = config["rootfs"]["diff_ids"]
    require(bool(layers) and all(DIGEST.fullmatch(layer) for layer in layers), "Capas de imagen inválidas.")
    labels = config["config"]["Labels"]
    require((config["os"], config["architecture"]) == ("linux", "amd64"), "Plataforma distinta en el archivo.")
    return {
        "config_id": "sha256:" + hashlib.sha256(config_bytes).hexdigest(),
        "layers": layers,
        "revision": labels["org.opencontainers.image.revision"],
        "source": labels["org.opencontainers.image.source"],
    }


def record_image(image):
    identity = archive_identity()
    local = docker_json("image", "inspect", image)[0]
    require(local["Id"] == identity["config_id"] and local["RootFS"]["Layers"] == identity["layers"],
            "La configuración o las capas del archivo difieren de la imagen probada.")
    require(identity["revision"] == os.environ["GITHUB_SHA"] and
            identity["source"] == f'{os.environ["GITHUB_SERVER_URL"]}/{os.environ["GITHUB_REPOSITORY"]}',
            "Etiquetas OCI incompatibles con la ejecución.")
    identity.update(archive_sha=file_sha(ARCHIVE), run_id=os.environ["GITHUB_RUN_ID"],
                    validation_attempt=os.environ["GITHUB_RUN_ATTEMPT"])
    write_json(IDENTITY, identity)
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as file:
        file.write(f'archive-sha={identity["archive_sha"]}\n')


def main():
    command, *args = sys.argv[1:]
    if command == "junit":
        junit()
    elif command == "test-gate":
        test_gate()
    elif command == "trivy":
        scan_report(Path(args[0]))
    elif command == "scan-error":
        write_json(OUTPUT / "trivy-report.json", {
            "passed": False, "result": "scanner_error", "error": "Falló Trivy o la descarga de sus bases.",
        })
        scan_evidence("Trivy: fallo del analizador o de sus bases. Publicación bloqueada.")
    elif command == "inspect":
        inspect_image(args[0])
    elif command == "record":
        record_image(args[0])
    else:
        raise ValueError("Comando de validación desconocido.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as error:
        print(str(error) if type(error) is ValueError else "Falló una comprobación de CI.", file=sys.stderr)
        sys.exit(1)
