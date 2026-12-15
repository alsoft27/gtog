"""Prueba las decisiones de publicación sin Docker ni servicios externos."""
from contextlib import ExitStack, nullcontext
import hashlib
import json
import os
from pathlib import Path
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
                policy, "write_json") as write, self.assertRaises(ValueError):
            policy.scan_report(policy.Path("unused"))
        self.assertFalse(write.call_args.args[1]["passed"])
        self.assertNotIn(marker, json.dumps(write.call_args.args[1]))

    def test_analyzer_or_database_error_records_blocking_evidence(self):
        with patch.object(policy.sys, "argv", ["policy.py", "scan-error"]), patch.object(
                policy, "summary"), patch.object(policy, "write_json") as write:
            policy.main()
        self.assertFalse(write.call_args.args[1]["passed"])

    @staticmethod
    def report_with(severity, fix=""):
        report = clean_report()
        report["Results"][0]["Vulnerabilities"] = [{
            "Severity": severity, "VulnerabilityID": "CVE-2099-0001",
            "PkgName": "bash", "InstalledVersion": "1.1", "FixedVersion": fix,
        }]
        return report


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


if __name__ == "__main__":
    unittest.main()
