"""Prueba las decisiones de publicación sin Docker ni servicios externos."""
from contextlib import ExitStack, nullcontext
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import socket
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from urllib.error import URLError

import ghcr
import policy


def clean_report():
    return {
        "SchemaVersion": 2, "ArtifactType": "container_image", "Results": [
            {"Class": "os-pkgs", "Type": "ubuntu", "Target": "Ubuntu", "Packages": [{"Name": "bash"}]},
            {"Class": "lang-pkgs", "Type": "jar", "Target": "Java",
             "Packages": [{"Name": "org.springframework.boot:spring-boot"}]},
        ],
    }


class TrivyPolicyTest(unittest.TestCase):
    def test_accepts_clean_report_and_reports_medium_low_unknown(self):
        self.assertTrue(policy.evaluate(clean_report())["passed"])
        for severity in ("MEDIUM", "LOW", "UNKNOWN"):
            self.assertTrue(policy.evaluate(self.report_with(severity))["passed"])

    def test_blocks_critical_and_every_high(self):
        for severity, fix, decision in (("CRITICAL", "", "bloquear"), ("HIGH", "1.2", "bloquear"),
                                        ("HIGH", "", "requiere revisión expresa")):
            with self.subTest(severity=severity, fix=fix):
                result = policy.evaluate(self.report_with(severity, fix))
                self.assertFalse(result["passed"])
                self.assertEqual(decision, result["vulnerabilities"][0]["decision"])

    def test_blocks_and_redacts_secrets(self):
        report = clean_report()
        raw = "synthetic-secret-never-publish"
        report["Results"].append({"Target": raw, "Class": "secret", "Secrets": [{"Match": raw, "Code": raw}]})
        result = policy.evaluate(report)
        self.assertFalse(result["passed"])
        self.assertEqual(1, result["secrets"])
        self.assertNotIn(raw, json.dumps(result))

    def test_blocks_empty_invalid_incomplete_and_wrong_artifact(self):
        for report in ({}, [], None, {"SchemaVersion": 1},
                       dict(clean_report(), Results=[]), dict(clean_report(), ArtifactType="filesystem"),
                       dict(clean_report(), Results=clean_report()["Results"][:1]),
                       self.report_with("UNEXPECTED")):
            with self.subTest(report=report), self.assertRaises((ValueError, TypeError)):
                policy.evaluate(report)

    def test_blocks_malformed_vulnerability(self):
        report = self.report_with("HIGH")
        del report["Results"][0]["Vulnerabilities"][0]["InstalledVersion"]
        with self.assertRaises(ValueError):
            policy.evaluate(report)

    def test_invalid_json_never_writes_source(self):
        marker = "synthetic-unauthorized-output"
        with patch.object(policy.Path, "read_text", return_value=f'{{ "{marker}": !}}'), patch.object(
                policy, "write_json") as write, patch.object(policy, "scan_evidence") as evidence, self.assertRaises(ValueError):
            policy.scan_report(policy.Path("unused"))
        self.assertFalse(write.call_args.args[1]["passed"])
        self.assertEqual("invalid_report", write.call_args.args[1]["result"])
        self.assertNotIn(marker, json.dumps(write.call_args.args[1]))
        self.assertIn("análisis inválido o incompleto", evidence.call_args.args[0])

    def test_analyzer_or_database_error_records_blocking_evidence(self):
        with patch.object(policy.sys, "argv", ["policy.py", "scan-error"]), patch.object(
                policy, "scan_evidence") as evidence, patch.object(policy, "write_json") as write:
            policy.main()
        self.assertFalse(write.call_args.args[1]["passed"])
        self.assertEqual("scanner_error", write.call_args.args[1]["result"])
        self.assertIn("fallo del analizador", evidence.call_args.args[0])

    def test_sanitized_evidence_reports_blocking_vulnerabilities_and_secrets(self):
        secret = "synthetic-secret-never-publish"
        report = self.report_with("HIGH", "1.2")
        for severity in ("CRITICAL", "MEDIUM", "LOW"):
            report["Results"][0]["Vulnerabilities"].extend(self.report_with(severity)["Results"][0]["Vulnerabilities"])
        report["Results"].append({"Target": secret, "Secrets": [{"Match": secret, "Code": secret}]})
        with patch.object(policy.Path, "read_text", return_value=json.dumps(report)), patch.object(
                policy, "write_json") as write, patch.object(policy, "summary") as summary, patch.object(
                policy.sys, "stdout", new_callable=io.StringIO) as log, self.assertRaises(ValueError):
            policy.scan_report(policy.Path("unused"))
        rendered = log.getvalue()
        self.assertEqual(rendered, "".join(call.args[0] + "\n" for call in summary.call_args_list))
        for marker in ("cobertura Ubuntu y Java", "Hallazgos totales: 5", "Hallazgos bloqueantes efectivos: 3",
                       "Hallazgos exceptuados: 0",
                       "Vulnerabilidades: 4", "Vulnerabilidades bloqueantes: 2",
                       "Secretos: 1", "CVE-2099-0001 (HIGH), bash 1.1", "versión corregida: 1.2",
                       "bloqueada por vulnerabilidades", "bloqueada por secretos"):
            self.assertIn(marker, rendered)
        self.assertNotIn(secret, rendered + json.dumps(write.call_args.args[1]))

    @staticmethod
    def report_with(severity, fix=""):
        report = clean_report()
        report["Results"][0]["Vulnerabilities"] = [{
            "Severity": severity, "VulnerabilityID": "CVE-2099-0001",
            "PkgName": "bash", "InstalledVersion": "1.1", "FixedVersion": fix,
        }]
        return report


class TemporaryTrivyExceptionTest(unittest.TestCase):
    before_expiry = datetime(2026, 12, 19, 23, 59, 59, tzinfo=timezone.utc)
    expiry = datetime(2026, 12, 20, tzinfo=timezone.utc)
    version = "1:4.13+dfsg1-4ubuntu3.4"

    @classmethod
    def report_with(cls, *names, **issue_fields):
        report = clean_report()
        report["Metadata"] = {"OS": {"Family": "ubuntu", "Name": "24.04"}}
        result = report["Results"][0]
        result["Packages"] += [{"Name": name, "Epoch": 1, "Version": "4.13+dfsg1", "Release": "4ubuntu3.4"}
                               for name in ("login", "passwd")]
        result["Vulnerabilities"] = [dict({
            "VulnerabilityID": "CVE-2026-150246", "PkgName": name, "PkgID": f"{name}@{cls.version}",
            "Severity": "HIGH", "InstalledVersion": cls.version, "Status": "affected",
        }, **issue_fields) for name in names]
        return report

    def test_exact_match_keeps_both_findings_with_reason_reference_and_expiry(self):
        report = self.report_with("login", "passwd")
        passwd = report["Results"][0]["Vulnerabilities"][1]
        del passwd["Status"], passwd["PkgID"]
        outcome = policy.evaluate(report, now=self.before_expiry)
        self.assertTrue(outcome["passed"])
        self.assertEqual(["login", "passwd"], [finding["package"] for finding in outcome["vulnerabilities"]])
        for finding in outcome["vulnerabilities"]:
            self.assertEqual("exceptuar", finding["decision"])
            self.assertEqual(self.version, finding["installed"])
            self.assertEqual("2026-12-20T00:00:00+00:00", finding["exception"]["expires_at"])
            self.assertEqual("https://ubuntu.com/security/notices/USN-9867-1", finding["exception"]["reference"])
            self.assertIn("Canonical", finding["exception"]["reason"])

    def test_blocks_other_versions_packages_cves_and_critical(self):
        for fields in ({"InstalledVersion": "1:4.13+dfsg1-4ubuntu3.2"},
                       {"InstalledVersion": "1:4.13+dfsg1-4ubuntu3.5"},
                       {"VulnerabilityID": "CVE-2026-150247"}, {"Severity": "CRITICAL"}):
            with self.subTest(fields=fields):
                result = policy.evaluate(self.report_with("login", **fields), now=self.before_expiry)
                self.assertFalse(result["passed"])
                self.assertNotIn("exception", result["vulnerabilities"][0])
        report = self.report_with("uidmap")
        report["Results"][0]["Packages"].append(dict(report["Results"][0]["Packages"][1], Name="uidmap"))
        self.assertFalse(policy.evaluate(report, now=self.before_expiry)["passed"])

    def test_requires_consistent_distribution_and_package_inventory(self):
        for metadata in (None, {}, {"OS": {"Family": "ubuntu", "Name": "22.04"}},
                         {"OS": {"Family": "debian", "Name": "24.04"}}):
            with self.subTest(metadata=metadata):
                report = self.report_with("login")
                report["Metadata"] = metadata
                self.assertFalse(policy.evaluate(report, now=self.before_expiry)["passed"])
        for change in ({"Release": "4ubuntu3.2"}, {"Epoch": True}, {"Epoch": None}, {"Name": "uidmap"}):
            with self.subTest(change=change):
                report = self.report_with("login")
                report["Results"][0]["Packages"][1].update(change)
                self.assertFalse(policy.evaluate(report, now=self.before_expiry)["passed"])
        report = self.report_with("login")
        report["Results"][1]["Vulnerabilities"] = report["Results"][0].pop("Vulnerabilities")
        self.assertFalse(policy.evaluate(report, now=self.before_expiry)["passed"])

    def test_blocks_if_trivy_supplies_a_fix_or_conflicting_status_or_package_id(self):
        for fields in ({"FixedVersion": self.version}, {"FixedVersion": " "}, {"Status": "fixed"},
                       {"PkgID": "login@1:4.13+dfsg1-4ubuntu3.2"}):
            with self.subTest(fields=fields):
                report = self.report_with("login", **fields)
                self.assertFalse(policy.evaluate(report, now=self.before_expiry)["passed"])
        with self.assertRaises(ValueError):
            policy.evaluate(self.report_with("login", FixedVersion=None), now=self.before_expiry)

    def test_blocks_at_the_exact_utc_expiry_and_after(self):
        report = self.report_with("passwd")
        for now in (self.expiry, datetime(2026, 12, 21, tzinfo=timezone.utc)):
            with self.subTest(now=now):
                outcome = policy.evaluate(report, now=now)
                self.assertFalse(outcome["passed"])
                self.assertNotIn("exception", outcome["vulnerabilities"][0])

    def test_absence_produces_removal_notice_without_blocking_even_after_expiry(self):
        report = self.report_with()
        report["Results"][0]["Packages"][1]["Release"] = "4ubuntu3.5"
        outcome = policy.evaluate(report, now=self.expiry)
        self.assertTrue(outcome["passed"])
        self.assertIn("Se puede retirar la excepción", outcome["exception_notice"])
        self.assertNotIn("exception_notice", policy.evaluate(clean_report(), now=self.expiry))
        report["Results"][0]["Vulnerabilities"] = self.report_with("login", Severity="LOW")["Results"][0]["Vulnerabilities"]
        self.assertNotIn("exception_notice", policy.evaluate(report, now=self.expiry))

    def test_scan_report_and_summary_separate_effective_blocks_and_exceptions(self):
        report = self.report_with("login", "passwd")
        report["Results"][0]["Vulnerabilities"].extend(
            self.report_with("login", Severity="CRITICAL")["Results"][0]["Vulnerabilities"])
        with patch.object(policy.Path, "read_text", return_value=json.dumps(report)), patch.object(
                policy, "datetime", wraps=datetime) as clock, patch.object(policy, "write_json") as write, patch.object(
                policy, "summary") as summary, patch.object(policy.sys, "stdout", new_callable=io.StringIO) as log:
            clock.now.return_value = self.before_expiry
            with self.assertRaisesRegex(ValueError, "Trivy bloqueó"):
                policy.scan_report(policy.Path("unused"))
        sanitized = write.call_args.args[1]
        self.assertEqual(3, sanitized["total_findings"])
        self.assertEqual(1, sanitized["blocking_findings"])
        self.assertEqual(2, sanitized["excepted_findings"])
        self.assertEqual(3, len(sanitized["vulnerabilities"]))
        rendered = log.getvalue()
        self.assertEqual(rendered, "".join(call.args[0] + "\n" for call in summary.call_args_list))
        for marker in ("Hallazgos totales: 3", "Hallazgos bloqueantes efectivos: 1", "Hallazgos exceptuados: 2",
                       "CVE-2026-150246 (CRITICAL)", "Exceptuado: CVE-2026-150246 (HIGH)",
                       "2026-12-20T00:00:00+00:00", "https://ubuntu.com/security/notices/USN-9867-1"):
            self.assertIn(marker, rendered)

    def test_scan_report_and_summary_publish_removal_notice(self):
        with patch.object(policy.Path, "read_text", return_value=json.dumps(self.report_with())), patch.object(
                policy, "write_json") as write, patch.object(policy, "scan_evidence") as evidence:
            policy.scan_report(policy.Path("unused"))
        sanitized = write.call_args.args[1]
        self.assertTrue(sanitized["passed"])
        self.assertEqual(0, sanitized["excepted_findings"])
        self.assertIn(sanitized["exception_notice"], [call.args[0] for call in evidence.call_args_list])


class RegistryPolicyTest(unittest.TestCase):
    def test_artifact_download_uses_the_directory_expected_by_the_publisher(self):
        workflow = (Path(__file__).resolve().parents[1] / "workflows/backend-image.yml").read_text(encoding="utf-8")
        _, _, download = workflow.partition("uses: actions/download-artifact@")
        step = download.split("\n      - ", 1)[0]
        self.assertIn("artifact-ids: ${{ needs.validate.outputs.artifact-id }}", step)
        self.assertIn(f"path: {policy.ARCHIVE.parent.as_posix()}", step)
        self.assertRegex(step, r"(?m)^\s+merge-multiple: true\s*$")

    @staticmethod
    def response(status, data=None, headers=None):
        return status, headers or {}, json.dumps(data).encode()

    def test_only_explicit_manifest_unknown_can_mean_missing_tag(self):
        token = self.response(200, {"token": "synthetic"})
        with patch.dict(os.environ, {"GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic"}):
            with patch.object(ghcr, "request", side_effect=[
                token, self.response(404, {"errors": [{"code": "MANIFEST_UNKNOWN"}]})
            ]):
                self.assertIsNone(ghcr.manifest("a" * 40))
            for status, codes in ((401, ["MANIFEST_UNKNOWN"]), (403, ["DENIED"]), (404, []),
                                  (404, ["NAME_UNKNOWN"]), (404, ["MANIFEST_UNKNOWN", "DENIED"]),
                                  (429, []), (502, [])):
                with self.subTest(status=status, codes=codes), patch.object(ghcr, "request", side_effect=[
                    token, self.response(status, {"errors": [{"code": code} for code in codes]})
                ]), self.assertRaisesRegex(ValueError, f"HTTP {status}"):
                    ghcr.manifest("a" * 40)

            with patch.object(ghcr, "request", return_value=self.response(401)), self.assertRaisesRegex(
                    ValueError, "token del registro.*HTTP 401"):
                ghcr.manifest("a" * 40)

    def test_registry_diagnostics_redact_unknown_fields_and_credentials(self):
        secret = "synthetic-token-never-log"
        request_id = "ABCD:1234:0C45:DCBA:12345678"
        headers = {"X-GitHub-Request-Id": request_id, "Authorization": f"Bearer {secret}"}
        body = {"message": secret, "errors": [{"code": "DENIED", "detail": secret}, {"code": secret}]}
        with self.assertRaises(ValueError) as error:
            ghcr.check_status(self.response(403, body, headers), "GHCR (manifiesto)")
        diagnostic = str(error.exception)
        for expected in ("GHCR (manifiesto)", "HTTP 403", request_id, "El registro denegó el acceso"):
            self.assertIn(expected, diagnostic)
        self.assertNotIn(secret, diagnostic)
        self.assertNotIn("Authorization", diagnostic)

    def test_checks_manifest_content_and_config_as_distinct_hashes(self):
        config = "sha256:" + "0" * 64
        raw = json.dumps({"schemaVersion": 2, "mediaType": sorted(ghcr.MANIFEST_TYPES)[0],
                          "config": {"digest": config}, "layers": [{"digest": "sha256:" + "1" * 64}]}).encode()
        digest = "sha256:" + hashlib.sha256(raw).hexdigest()
        fetch = [self.response(200, {"token": "synthetic"}), (200, {"Docker-Content-Digest": digest}, raw)]
        with patch.dict(os.environ, {"GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic"}), patch.object(
                ghcr, "request", side_effect=fetch):
            self.assertEqual({"digest": digest, "config_id": config}, ghcr.manifest("a" * 40))
        fetch[1] = (200, {"Docker-Content-Digest": config}, raw)
        with patch.dict(os.environ, {"GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic"}), patch.object(
                ghcr, "request", side_effect=fetch), self.assertRaisesRegex(ValueError, "Digest"):
            ghcr.manifest("a" * 40)

    def test_existing_index_also_occupies_the_tag(self):
        raw = json.dumps({"schemaVersion": 2, "mediaType": sorted(ghcr.INDEX_TYPES)[0]}).encode()
        digest = "sha256:" + hashlib.sha256(raw).hexdigest()
        with patch.dict(os.environ, {"GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic"}), patch.object(
                ghcr, "request", side_effect=[
                    self.response(200, {"token": "synthetic"}), (200, {"Docker-Content-Digest": digest}, raw),
                ]):
            self.assertEqual({"digest": digest, "config_id": None}, ghcr.manifest("a" * 40))

    def test_tampered_archive_or_different_validation_never_passes(self):
        sha = "a" * 64
        identity = {"archive_sha": sha, "run_id": "123", "validation_attempt": "1",
                    "revision": "c" * 40, "source": ghcr.SOURCE, "layers": ["correct"]}
        with patch.dict(os.environ, {"VALIDATED_ARCHIVE_SHA": sha, "GITHUB_RUN_ID": "123",
                                      "GITHUB_RUN_ATTEMPT": "1"}), patch.object(
                ghcr.IDENTITY.__class__, "read_text", return_value=json.dumps(identity)):
            with patch.object(ghcr, "file_sha", return_value="b" * 64), self.assertRaisesRegex(ValueError, "SHA-256"):
                ghcr.validated_archive("c" * 40)
            with patch.object(ghcr, "file_sha", return_value=sha), patch.object(
                    ghcr, "archive_identity", return_value={"layers": ["changed"]}), self.assertRaisesRegex(
                    ValueError, "capas"):
                ghcr.validated_archive("c" * 40)


class PublicationTest(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.revision = "a" * 40
        self.config = "sha256:" + "0" * 64
        self.layer = "sha256:" + "1" * 64
        self.digest = "sha256:" + "2" * 64
        self.reference = f"{ghcr.IMAGE}:sha-{self.revision}"
        self.deployed = f"{ghcr.IMAGE}@{self.digest}"
        self.remote = {"config_id": self.config, "digest": self.digest}
        stack.enter_context(patch.dict(os.environ, {
            "GITHUB_RUN_ATTEMPT": "1", "GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic",
        }))
        stack.enter_context(patch.object(ghcr, "validated_archive", return_value={
            "config_id": self.config, "layers": [self.layer], "source": ghcr.SOURCE, "revision": self.revision,
        }))
        stack.enter_context(patch.object(ghcr.tempfile, "TemporaryDirectory", return_value=nullcontext("synthetic")))
        self.docker = stack.enter_context(patch.object(ghcr, "docker"))
        self.local_image = {
            "Id": self.config, "RootFS": {"Layers": [self.layer]}, "Os": "linux", "Architecture": "amd64",
            "Config": {"Labels": {"org.opencontainers.image.source": ghcr.SOURCE,
                                  "org.opencontainers.image.revision": self.revision}},
            "RepoDigests": [self.deployed],
        }
        self.inspect = stack.enter_context(patch.object(ghcr, "docker_json", return_value=[self.local_image]))
        self.receipt = stack.enter_context(patch.object(ghcr, "write_json"))
        self.summary = stack.enter_context(patch.object(ghcr, "summary"))

    def commands(self):
        return [item.args for item in self.docker.call_args_list]

    def test_authentication_or_connectivity_errors_prevent_push(self):
        for error in (ValueError("HTTP 401"), ValueError("HTTP 403"), URLError("unavailable")):
            with self.subTest(error=error), patch.object(ghcr, "manifest", side_effect=error), self.assertRaises(
                    type(error)):
                ghcr.publish(self.revision)
            self.assertFalse(any(args[0] == "push" for args in self.commands()))
        self.receipt.assert_not_called()

    def test_existing_tag_reports_digest_and_never_pushes(self):
        with patch.object(ghcr, "manifest", return_value=self.remote), self.assertRaisesRegex(ValueError, self.digest):
            ghcr.publish(self.revision)
        self.assertIn(self.deployed, self.summary.call_args.args[0])
        self.assertEqual([args[0] for args in self.commands()], ["load", "login"])
        self.receipt.assert_not_called()

    def test_pushes_loaded_image_once_then_verifies_digest_and_records_evidence(self):
        with patch.object(ghcr, "manifest", side_effect=[None, self.remote, self.remote]):
            ghcr.publish(self.revision)
        self.assertEqual([args[0] for args in self.commands()], ["load", "login", "push", "pull"])
        self.assertIn(("push", self.reference), self.commands())
        self.assertIn(("pull", "--platform", "linux/amd64", self.deployed), self.commands())
        evidence = self.receipt.call_args.args[1]
        self.assertEqual(evidence["digest"], self.digest)
        self.assertEqual(evidence["config_id"], self.config)
        self.assertNotIn("visibility", evidence)

    def test_does_not_issue_receipt_if_the_pulled_layers_differ(self):
        modified = {**self.local_image, "RootFS": {"Layers": ["sha256:" + "a" * 64]}}
        self.inspect.side_effect = [[self.local_image], [modified]]
        with patch.object(ghcr, "manifest", side_effect=[None, self.remote]), self.assertRaisesRegex(
                ValueError, "capas"):
            ghcr.publish(self.revision)
        self.receipt.assert_not_called()

    def test_does_not_issue_receipt_if_tag_changes_after_push(self):
        changed = {**self.remote, "digest": "sha256:" + "3" * 64}
        with patch.object(ghcr, "manifest", side_effect=[None, self.remote, changed]), self.assertRaisesRegex(
                ValueError, "etiqueta cambió"):
            ghcr.publish(self.revision)
        self.receipt.assert_not_called()


class ContainerCleanupTest(unittest.TestCase):
    def setUp(self):
        logs = policy.OUTPUT.parent.resolve()
        logs.mkdir(exist_ok=True)
        directory = TemporaryDirectory(prefix="ci-cleanup-", dir=logs)
        self.addCleanup(directory.cleanup)
        self.workspace = Path(directory.name)
        self.calls = self.workspace / "calls"

        self.command("docker", '''
printf 'docker %s\n' "$*" >> "$CALLS"
case "$1" in
    port) printf '127.0.0.1:27018\n' ;;
    pull) exit "${SCAN_STATUS:-0}" ;;
    run) if [[ "${*: -1}" == --version ]]; then printf 'Version: 0.77.0\n'; fi ;;
    exec|rm) ;;
    *) exit 99 ;;
esac
''')
        self.command("timeout", 'shift\nexec "$@"\n')
        self.command("mvnw", '''
printf 'mvnw %s\n' "$*" >> "$CALLS"
if [[ "$*" == "-B -ntp clean verify" ]]; then exit "${MAVEN_STATUS:-0}"; fi
''')
        self.command("sha256sum", "printf 'synthetic  %s\\n' \"$1\"\n")
        self.command("jq", "printf 'synthetic\\n'\n")
        self.command("python3", 'printf "python3 %s\\n" "$*" >> "$CALLS"\n')

    def command(self, name, body):
        path = self.workspace / name
        path.write_text("#!/bin/bash\nset -eu\n" + body, encoding="utf-8")
        path.chmod(0o700)

    def run_phase(self, phase, **statuses):
        self.calls.write_text("", encoding="utf-8")
        script = Path(__file__).with_name("containers.sh").resolve()
        return subprocess.run(
            ["bash", str(script), phase], cwd=self.workspace, capture_output=True, text=True, timeout=10,
            env={"PATH": f"{self.workspace}{os.pathsep}{os.defpath}", "CALLS": str(self.calls),
                 "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_SHA": "a" * 40,
                 "GITHUB_STEP_SUMMARY": str(self.workspace / "summary"), "BACKEND_IMAGE": "fixture",
                 "MONGO_IMAGE": "fixture-mongo", "TRIVY_IMAGE": "fixture-trivy", **statuses},
        )

    def test_maven_removes_the_container_and_preserves_success_or_failure(self):
        for status in (0, 23):
            with self.subTest(status=status):
                result = self.run_phase("maven", MAVEN_STATUS=str(status))
                self.assertEqual(result.returncode, status, result.stderr)
                self.assertEqual(self.calls.read_text().splitlines()[-2:], [
                    "mvnw -B -ntp clean verify", "docker rm -fv gtog-123-1-maven",
                ])

    def test_scan_removes_private_files_and_preserves_success_or_failure(self):
        for pull_status, expected in ((0, 0), (23, 1)):
            with self.subTest(pull_status=pull_status):
                result = self.run_phase("scan", SCAN_STATUS=str(pull_status))
                self.assertEqual(result.returncode, expected, result.stderr)
                expected_check = "trivy" if pull_status == 0 else "scan-error"
                self.assertIn(f"python3 .github/ci/policy.py {expected_check}", self.calls.read_text())
                self.assertFalse((self.workspace / policy.OUTPUT / "scan-private").exists())
                self.assertIn("limpieza de temporales correcta", result.stdout)

    def test_scan_uses_runner_identity_and_retains_evidence_if_cleanup_fails(self):
        self.command("rm", 'exit 1\n')
        self.command("python3", '''
printf '{}\n' > execution-logs/ci/trivy-report.json
exit "$POLICY_STATUS"
''')
        private = self.workspace / policy.OUTPUT / "scan-private"
        for policy_status, expected in ((0, 1), (23, 23)):
            with self.subTest(policy_status=policy_status):
                result = self.run_phase("scan", POLICY_STATUS=str(policy_status))
                self.assertEqual(result.returncode, expected, result.stderr)
                self.assertIn("error de limpieza", result.stderr)
                self.assertIn("error de limpieza", (self.workspace / "summary").read_text())
                for path in (private, private / "cache", private / "home", private / "tmp"):
                    self.assertEqual(path.stat().st_mode & 0o777, 0o700)
                self.assertEqual((private.parent / "trivy-report.json").read_text(), "{}\n")
                runs = [line for line in self.calls.read_text().splitlines() if line.startswith("docker run ")]
                self.assertEqual(len(runs), 4)
                for line in runs:
                    self.assertIn(f"--user {os.getuid()}:{os.getgid()} --env HOME=/work/home --env TMPDIR=/work/tmp",
                                  line)
                    self.assertIn("dst=/image.tar,readonly", line)
                self.assertIn("--network none", runs[-1])
                self.assertIn("--offline-scan", runs[-1])
                # Dejar limpio el siguiente intento sin usar el rm simulado.
                for path in (private / "cache", private / "home", private / "tmp"):
                    path.rmdir()
                (private / "trivy.log").unlink()
                private.rmdir()


class SmokeHealthTest(unittest.TestCase):
    def setUp(self):
        script = Path(__file__).with_name("containers.sh").read_text(encoding="utf-8")
        self.functions, self.dispatch = script.rsplit('\ncase ', 1)
        self.variables = {"PATH": os.environ["PATH"], "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1",
                          "GITHUB_SHA": "a" * 40, "BACKEND_IMAGE": "fixture"}

    def shell(self, script, stdin=None, args=()):
        return subprocess.run(["bash", "-c", script, "fixture", *args], env=self.variables,
                              stdin=stdin, capture_output=True, text=True, timeout=5)

    def test_reads_status_headers_and_json_independently(self):
        fake_exec = """
timeout() { [[ "$1" == 5s ]] || exit 99; shift; "$@"; }
docker() { [[ "$1 $2" == "exec fixture" ]] || exit 99; shift 2; "$@"; }
health_probe fixture
"""
        source = self.functions.replace("exec 3<>/dev/tcp/127.0.0.1/8080", "exec 3<&0")
        cases = [
            ("200", b'{"status":"UP"}', 0, "HTTP 200. UP"),
            ("200", b'{\n "status": "UP"\n}', 0, "HTTP 200. UP"),
            ("200", b'{"status":"UP","groups":["liveness","readiness"]}', 0, "HTTP 200. UP"),
            ("200", b'{"status":"UP","groups":"synthetic-secret"}', 0, "HTTP 200. UP"),
            ("200", b'{"status":"DOWN"}', 1, "Estado raíz distinto de UP: DOWN"),
            ("200", b'{"status":"UNKNOWN","groups":[]}', 1, "Campos conocidos: groups, status"),
            ("200", b'{"status":"synthetic-secret","synthetic-secret":true}', 1,
             "Estado raíz distinto de UP: no reconocido. Campos conocidos: status."),
            ("200", b'{"groups":[]}', 1, "Estado raíz distinto de UP: ausente"),
            ("200", b'{"status":"UP","components":{"mongo":"synthetic-secret"}}', 2,
             "Privacidad incumplida con estado UP. Campos conocidos: components, status."),
            ("200", b'{"status":"UP","details":null}', 2, "Privacidad incumplida con estado UP"),
            ("200", b'[{"status":"UP"}]', 1, "Estructura JSON inesperada"),
            ("200", b'{"status":"UP"} {"status":"UP"}', 1, "Estructura JSON inesperada"),
            ("200", b'  \r\n', 1, "Cuerpo HTTP vacío"),
            ("503", b'{"status":"DOWN"}', 1, "HTTP 503."),
            ("200", b'{broken', 1, "JSON inválido."),
            ("invalid", b'{"status":"UP"}', 1, "Respuesta HTTP inválida"),
        ]
        for status, body, code, message in cases:
            with self.subTest(status=status, body=body):
                client, server = socket.socketpair()
                with client, server:
                    server.settimeout(2)
                    line = f"HTTP/1.1 {status} \r\n" if status != "invalid" else "sin estado\r\n"
                    server.sendall(line.encode() + b"X-Fixture: synthetic-header\r\n\r\n" + body)
                    server.shutdown(socket.SHUT_WR)
                    result = self.shell(source + fake_exec, stdin=client)
                    self.assertIn(b"GET /actuator/health HTTP/1.0\r\n", server.recv(4096))
                self.assertEqual(result.returncode, code, result.stderr)
                self.assertIn(message, result.stdout)
                self.assertNotIn("synthetic-header", result.stdout)
                self.assertNotIn("synthetic-secret", result.stdout)

    def test_privacy_failure_stops_the_wait_for_both_profiles(self):
        fake = """
timeout() { shift; "$@"; }
docker() {
    case "$1" in
      inspect) echo running ;;
      exec) printf '200\n{"status":"UP","groups":[],"details":{"secret":"synthetic-secret"}}\n' ;;
      *) return 99 ;;
    esac
}
sleep() { echo 'unexpected retry' >&2; exit 99; }
smoke_context=$1
status=0
wait_for_health fixture || status=$?
printf '%s | %s | %s | %s\n' "$smoke_context" "$phase" "$last_http" "$last_probe"
exit "$status"
"""
        for profile in ("dev", "prod"):
            with self.subTest(profile=profile):
                result = self.shell(self.functions + fake, args=(profile,))
                self.assertEqual(result.returncode, 1, result.stderr)
                self.assertIn(f"{profile} | privacidad de salud HTTP | 200 | HTTP 200. Privacidad incumplida",
                              result.stdout)
                self.assertNotIn("synthetic-secret", result.stdout)

    def test_connection_failure_and_timeout_have_distinct_reasons(self):
        source = self.functions.replace("exec 3<>/dev/tcp/127.0.0.1/8080", "exec 3<>/dev/null/fixture")
        result = self.shell(source + """
timeout() { shift; "$@"; }
docker() { shift 2; "$@"; }
health_probe fixture
""")
        self.assertEqual(result.returncode, 1)
        self.assertIn("No se pudo conectar", result.stdout)
        self.assertEqual(result.stderr, "")

        result = self.shell(self.functions + """
timeout() { [[ "$1" == 5s ]] || exit 99; printf '200\n'; return 124; }
health_probe fixture
""")
        self.assertEqual(result.returncode, 1)
        self.assertIn("HTTP 200. Se agotó el plazo", result.stdout)

    def test_stopped_container_reports_evidence_before_workflow_cleanup(self):
        fake = """
timeout() { shift; "$@"; }
docker() {
    case "$1 $2" in
      "inspect --format")
        if [[ "$3" == '{{.State.Status}}' ]]; then echo exited
        else echo 'Estado=exited salida=17 OOM=false'; fi ;;
      "logs --tail")
        echo 'APPLICATION FAILED TO START synthetic-secret'
        echo 'Caused by: java.net.UnknownHostException: mongodb://synthetic-secret'
        return 2 ;;
      "ps -aq") echo fixture ;;
      "rm -fv") echo 'cleanup fixture' >&2 ;;
      "network ls") ;;
      "exec fixture") echo 'unexpected probe' >&2; return 99 ;;
      *) return 99 ;;
    esac
}
rm() { :; }
mongo_eval() { echo '{primary: true}'; }
health_probe() { echo 'unexpected probe' >&2; return 99; }
build_image() {
    smoke_context=dev
    smoke_container=fixture
    smoke_mongo=fixture-mongo
    image_phase 'salud HTTP'
    wait_for_health fixture
}
"""
        program = self.functions + "\n" + fake + "\ncase " + self.dispatch
        result = self.shell(program, args=("image",))
        self.assertEqual(result.returncode, 1)
        for marker in ("[dev] Falló: salud HTTP", "dejó de estar en ejecución", "Estado=exited salida=17 OOM=false",
                       "APPLICATION FAILED TO START", "java.net.UnknownHostException", "Replica Set: {primary: true}"):
            self.assertIn(marker, result.stderr)
        self.assertNotIn("synthetic-secret", result.stderr)
        self.assertNotIn("unexpected probe", result.stderr)
        self.assertNotIn("cleanup fixture", result.stderr)
        cleanup = self.shell(program, args=("cleanup",))
        self.assertEqual(cleanup.returncode, 0)
        self.assertIn("cleanup fixture", cleanup.stderr)

    def test_diagnostics_preserve_original_failure_and_last_http(self):
        fake = """
timeout() { shift; "$@"; }
docker() {
    case "$1 $2" in
      "inspect --format")
        if [[ "$3" == '{{.State.Status}}' ]]; then echo running
        else return 9; fi ;;
      "exec fixture")
        [[ "$3" == bash ]] ;;
      *) return 9 ;;
    esac
}
mongo_eval() { return 9; }
build_image() {
    smoke_context=prod
    smoke_container=fixture
    smoke_mongo=fixture-mongo
    image_phase 'salud HTTP'
    last_http=503
    last_probe='Se agotó el plazo del intento de salud.'
    return 23
}
"""
        result = self.shell(self.functions + "\n" + fake + "\ncase " + self.dispatch, args=("image",))
        self.assertEqual(result.returncode, 23)
        self.assertIn("[prod] Falló: salud HTTP (salida 23)", result.stderr)
        self.assertIn("Último código HTTP: 503", result.stderr)
        self.assertIn("Última sonda: Se agotó el plazo", result.stderr)
        self.assertIn("Estado del contenedor no disponible", result.stderr)
        self.assertIn("DNS hacia MongoDB: no se pudo confirmar", result.stderr)
        self.assertIn("TCP hacia MongoDB: accesible", result.stderr)


if __name__ == "__main__":
    unittest.main()
