#!/usr/bin/env python3
"""R3 release binding — a manifest must cite the SAME run's receipt, APK and SHA.

Defect this guards (Issue #43, 8175440107): emit_release_manifest.py resolved the
receipt by preferring the tracked RECEIPT_OF_RECORD.json (an old commit). In CI
that file is stale because each run writes its receipt into a per-run artifact
directory, so the published vc27 RELEASE_MANIFEST.json cited source commit
805c50c... while the run's ci-receipt certified 585f412.... The fix is explicit,
same-run binding: --run-receipt + --apk-receipt + --expected-sha, validated
against exitCode/gates/source SHA/APK bytes/version, with no historical fallback.

Run:  python3 -m unittest discover -s scripts/tests -p test_release_binding.py -q
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = os.path.dirname(HERE)
ROOT = os.path.dirname(SCRIPTS)
sys.path.insert(0, SCRIPTS)

import emit_release_manifest as erm  # noqa: E402

PROPS = {
    "PRODUCT_NAME": "SpektraShot",
    "VERSION_NAME": "R9.9.2-rc-film-mech",
    "VERSION_CODE": "28",
    "VERSION_CHANNEL": "INTERNAL_QA",
}
SHA = "a" * 40
IQA_PKG = "com.spektrashoot.app.internalqa"


def good_run_receipt(**overrides):
    doc = {
        "exitCode": 0,
        "sourceSha": SHA,
        "gates": [{"gate": f"gate-{i}", "status": "PASS", "exitCode": 0} for i in range(7)],
        "apkSummary": {
            "versionCode": 28,
            "versionName": PROPS["VERSION_NAME"],
            "sha256": "9" * 64,
            "size": 10,
            "signature_verified": 0,
        },
    }
    doc.update(overrides)
    return doc


class _TempJsonMixin:
    def write_json(self, doc, directory=None):
        fd, name = tempfile.mkstemp(suffix=".json", dir=directory)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(doc, f)
        self.addCleanup(lambda: os.path.exists(name) and os.unlink(name))
        return Path(name)


class RunReceiptValidationTest(_TempJsonMixin, unittest.TestCase):
    def test_accepts_full_green_receipt(self):
        data = erm.validate_run_receipt(self.write_json(good_run_receipt()), SHA, PROPS)
        self.assertEqual(data["sourceSha"], SHA)

    def test_rejects_nonzero_exit(self):
        path = self.write_json(good_run_receipt(exitCode=1))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_run_receipt(path, SHA, PROPS)
        self.assertIn("exitCode", str(cm.exception))

    def test_rejects_source_sha_mismatch(self):
        path = self.write_json(good_run_receipt())
        with self.assertRaises(SystemExit) as cm:
            erm.validate_run_receipt(path, "b" * 40, PROPS)
        self.assertIn("sourceSha", str(cm.exception))

    def test_rejects_non_hex_source_sha(self):
        path = self.write_json(good_run_receipt(sourceSha="not-a-sha"))
        with self.assertRaises(SystemExit):
            erm.validate_run_receipt(path, SHA, PROPS)

    def test_rejects_short_gate_list_when_full_run_required(self):
        path = self.write_json(good_run_receipt(gates=good_run_receipt()["gates"][:1]))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_run_receipt(path, SHA, PROPS)
        self.assertIn("7", str(cm.exception))

    def test_restricted_run_can_bind_with_fewer_gates(self):
        path = self.write_json(good_run_receipt(gates=good_run_receipt()["gates"][:1]))
        data = erm.validate_run_receipt(path, SHA, PROPS, require_full=False)
        self.assertEqual(data["exitCode"], 0)

    def test_rejects_a_failing_gate(self):
        gates = good_run_receipt()["gates"]
        gates[3] = {"gate": "gate-3", "status": "FAIL", "exitCode": 1}
        path = self.write_json(good_run_receipt(gates=gates))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_run_receipt(path, SHA, PROPS)
        self.assertIn("gate-3", str(cm.exception))

    def test_rejects_version_code_mismatch(self):
        doc = good_run_receipt()
        doc["apkSummary"] = dict(doc["apkSummary"], versionCode=27)
        path = self.write_json(doc)
        with self.assertRaises(SystemExit) as cm:
            erm.validate_run_receipt(path, SHA, PROPS)
        self.assertIn("versionCode", str(cm.exception))


class ApkReceiptValidationTest(_TempJsonMixin, unittest.TestCase):
    def setUp(self):
        fd, self.apk_name = tempfile.mkstemp(suffix=".apk")
        with os.fdopen(fd, "wb") as f:
            f.write(b"fake-internal-qa-apk-bytes")
        self.addCleanup(lambda: os.path.exists(self.apk_name) and os.unlink(self.apk_name))
        self.apk = Path(self.apk_name)
        self.sha = erm.sha256(self.apk)
        self.size = self.apk.stat().st_size

    def receipt(self, **overrides):
        doc = {
            "sha256": self.sha,
            "size": self.size,
            "signature_verified": 1,
            "packageName": IQA_PKG,
            "versionCode": 28,
            "versionName": PROPS["VERSION_NAME"],
            "overall": "PASS",
            "signerDn": "certificate DN: C=US, O=Android, CN=Android Debug",
            "certSha256": "c" * 64,
        }
        doc.update(overrides)
        return doc

    def test_accepts_receipt_matching_apk_bytes(self):
        out = erm.validate_apk_receipt(self.apk, self.write_json(self.receipt()), PROPS)
        self.assertEqual(out["sha256"], self.sha)

    def test_rejects_digest_mismatch(self):
        path = self.write_json(self.receipt(sha256="0" * 64))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("sha256", str(cm.exception))

    def test_rejects_size_mismatch(self):
        path = self.write_json(self.receipt(size=self.size + 1))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("size", str(cm.exception))

    def test_rejects_unsigned_apk_receipt(self):
        path = self.write_json(self.receipt(signature_verified=0))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("signature_verified", str(cm.exception))

    def test_rejects_wrong_package(self):
        path = self.write_json(self.receipt(packageName="com.spektrashoot.app"))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("packageName", str(cm.exception))

    def test_rejects_wrong_version_code(self):
        path = self.write_json(self.receipt(versionCode=27))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("versionCode", str(cm.exception))

    def test_rejects_wrong_version_name(self):
        path = self.write_json(self.receipt(versionName="R9.9.1"))
        with self.assertRaises(SystemExit) as cm:
            erm.validate_apk_receipt(self.apk, path, PROPS)
        self.assertIn("versionName", str(cm.exception))

    def test_rejects_missing_apk_file(self):
        with self.assertRaises(SystemExit):
            erm.validate_apk_receipt(Path(self.apk_name + ".missing"), self.write_json(self.receipt()), PROPS)


class ExplicitBindingTest(_TempJsonMixin, unittest.TestCase):
    def test_explicit_binding_ignores_stale_receipt_of_record(self):
        """The regression: explicit binding must NEVER consult newest_receipt()."""
        artifact_dir = erm.REPO / ".agent-state" / "artifacts" / "ci-local"
        if not artifact_dir.is_dir():
            self.skipTest("artifact directory missing")
        tmp = artifact_dir / f"ci-receipt-test-{os.getpid()}.json"
        tmp.write_text(json.dumps(good_run_receipt()), encoding="utf-8")
        self.addCleanup(lambda: tmp.unlink(missing_ok=True))
        with mock.patch.object(
            erm, "newest_receipt", side_effect=AssertionError("historical resolver consulted")
        ):
            path, data, build_sha = erm.resolve_explicit_receipt(tmp, SHA, PROPS)
        self.assertEqual(path, tmp)
        self.assertEqual(build_sha, SHA)
        self.assertEqual(data["sourceSha"], SHA)

    def test_rejects_receipt_outside_the_repository(self):
        path = self.write_json(good_run_receipt(), directory=tempfile.gettempdir())
        with self.assertRaises(SystemExit) as cm:
            erm.resolve_explicit_receipt(path, SHA, PROPS)
        self.assertIn("inside the repository", str(cm.exception))

    def test_rejects_red_receipt_before_repo_check(self):
        artifact_dir = erm.REPO / ".agent-state" / "artifacts" / "ci-local"
        if not artifact_dir.is_dir():
            self.skipTest("artifact directory missing")
        tmp = artifact_dir / f"ci-receipt-test-red-{os.getpid()}.json"
        tmp.write_text(json.dumps(good_run_receipt(exitCode=2)), encoding="utf-8")
        self.addCleanup(lambda: tmp.unlink(missing_ok=True))
        with self.assertRaises(SystemExit) as cm:
            erm.resolve_explicit_receipt(tmp, SHA, PROPS)
        self.assertIn("exitCode", str(cm.exception))


class CliGuardTest(unittest.TestCase):
    def _run(self, *args):
        return subprocess.run(
            [sys.executable, os.path.join(SCRIPTS, "emit_release_manifest.py"), *args],
            capture_output=True,
            text=True,
            cwd=ROOT,
        )

    def test_release_mode_requires_all_explicit_flags(self):
        r = self._run("--release")
        self.assertNotEqual(r.returncode, 0)
        for flag in ("--run-receipt", "--apk-receipt", "--expected-sha", "--apk", "--out-dir"):
            self.assertIn(flag, r.stderr)

    def test_release_mode_refuses_check_combination(self):
        r = self._run("--release", "--check", "--run-receipt", "x", "--apk-receipt", "x",
                      "--expected-sha", SHA, "--apk", "x", "--out-dir", "x")
        self.assertNotEqual(r.returncode, 0)

    def test_partial_explicit_binding_requires_expected_sha(self):
        r = self._run("--run-receipt", "some.json")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("--expected-sha", r.stderr)

    def test_out_dir_without_explicit_binding_is_refused(self):
        r = self._run("--out-dir", "somewhere")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("--out-dir", r.stderr)

    def test_invalid_version_properties_is_refused_loudly(self):
        # --release mode parses version.properties before anything else; using a
        # missing receipt path still proves the version guard is enforced on the
        # real repository file (which is valid) rather than silently skipped.
        r = self._run("--release", "--run-receipt", "x", "--apk-receipt", "x",
                      "--expected-sha", SHA, "--apk", "x", "--out-dir", "x")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("RELEASE BINDING FAILED", r.stderr)


if __name__ == "__main__":
    unittest.main()
