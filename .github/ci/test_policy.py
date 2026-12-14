"""Prueba las decisiones de publicación sin Docker ni servicios externos."""
import copy
from email.message import Message
import hashlib
import json
import os
from pathlib import Path
import unittest
from unittest.mock import patch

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
        return status, headers or Message(), json.dumps(data).encode()

    def test_first_publication_requires_explicit_owner_confirmation(self):
        responses = [self.response(404), self.response(200, []), self.response(404)]
        with patch.object(ghcr, "api", side_effect=responses):
            self.assertFalse(ghcr.package_exists(True))
        with patch.object(ghcr, "api", side_effect=responses), self.assertRaisesRegex(ValueError, "inaccesible"):
            ghcr.package_exists(False)

    def test_public_and_denied_packages_are_not_eligible_even_with_confirmation(self):
        for responses in ([self.response(200, {"name": "gtog-backend", "package_type": "container",
                                                "visibility": "public"})],
                          [self.response(403)],
                          [self.response(404), self.response(404), self.response(200)],
                          [self.response(404), self.response(403)]):
            with self.subTest(responses=responses), patch.object(ghcr, "api", side_effect=responses), self.assertRaises(
                    ValueError):
                ghcr.package_exists(True)

    def test_private_package_visible_through_an_authorized_listing(self):
        with patch.object(ghcr, "api", side_effect=[self.response(404), self.response(200, [
            {"name": "gtog-backend", "visibility": "private"},
        ])]):
            self.assertTrue(ghcr.package_exists(False))

    def test_only_explicit_manifest_unknown_can_mean_missing_tag(self):
        token = self.response(200, {"token": "synthetic"})
        with patch.dict(os.environ, {"GITHUB_ACTOR": "owner", "GH_TOKEN": "synthetic"}):
            with patch.object(ghcr, "request", side_effect=[
                token, self.response(404, {"errors": [{"code": "MANIFEST_UNKNOWN"}]})
            ]):
                self.assertIsNone(ghcr.manifest("a" * 40))
            with patch.object(ghcr, "request", side_effect=[
                token, self.response(404, {"errors": [{"code": "NAME_UNKNOWN"}]})
            ]), self.assertRaisesRegex(ValueError, "ambiguo"):
                ghcr.manifest("a" * 40)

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

    def test_receipt_must_match_successful_run_and_current_digest(self):
        run = {"id": 123, "run_attempt": 2}
        remote = {"digest": "sha256:" + "1" * 64, "config_id": "sha256:" + "2" * 64}
        receipt = {"run_id": "123", "publication_attempt": "2", "validation_attempt": "1",
                   "revision": "a" * 40, "archive_sha": "b" * 64, "image": ghcr.IMAGE,
                   "source": ghcr.SOURCE, "visibility": "private", "layers": ["sha256:" + "3" * 64], **remote}
        self.assertTrue(ghcr.receipt_matches(receipt, run, "a" * 40, remote))
        for key in ("run_id", "publication_attempt", "revision", "digest", "config_id", "archive_sha", "visibility"):
            other = copy.copy(receipt)
            other[key] = "incorrect"
            self.assertFalse(ghcr.receipt_matches(other, run, "a" * 40, remote))

    def test_existing_tag_without_a_receipt_from_a_successful_workflow_cannot_be_reused(self):
        run = {"id": 123, "run_attempt": 2, "head_sha": "a" * 40, "head_branch": "main",
               "conclusion": "failure", "head_repository": {"full_name": ghcr.REPO},
               "event": "workflow_dispatch", "path": f".github/workflows/{ghcr.WORKFLOW}"}
        with patch.object(ghcr, "api", return_value=self.response(200, {"workflow_runs": [run]})):
            self.assertFalse(ghcr.verified_publication("a" * 40, {}))
        run["conclusion"] = "success"
        with patch.object(ghcr, "api", side_effect=[self.response(200, {"workflow_runs": [run]}),
                                                     self.response(200, {"artifacts": []})]):
            self.assertFalse(ghcr.verified_publication("a" * 40, {}))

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


if __name__ == "__main__":
    unittest.main()
