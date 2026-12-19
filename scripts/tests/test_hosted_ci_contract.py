"""Hosted CI contract regression tests (R09.2 T05).

Every test runs in a TemporaryDirectory with a disposable git repo. Nothing is
written to the product root, no real APK is touched, no Hosted Action is
triggered, and ci-local.sh is never invoked without a bound (no recursion).

  CI01: ci-local.sh honours CI_LOCAL_ARTIFACT_DIR / CI_LOCAL_LOG_DIR and does
        not write to the product root.
  CI02: process-scoped core.autocrlf=false reaches child git subprocesses.
  CI03: QA_KEY_PENDING=1 -> ci-local.sh exits 78 before SDK discovery/build.
  CI04: run-scoped dir has no receipt but history RECEIPT_OF_RECORD exists ->
        emitter refuses (no history fallback).
  CI05: missing internal-qa APK receipt -> --validate-artifacts FAIL.
  CI06: zero-byte APK -> --validate-artifacts FAIL.
  CI07: receipt sourceSha / sourceTree mismatch -> FAIL.
  CI08: APK digest mismatch actual vs receipt -> FAIL.
  CI09: six gates PASS, one FAIL -> finalized manifest refused.
  CI10: emitter failure leaves an existing RELEASE_MANIFEST.json untouched.
  CI11: provisional mode never binds a historical/run receipt.
  CI12: complete legal fixture -> --validate-artifacts + finalized manifest OK;
        identity-negative matrix (package / version / ABI / QA pin / release
        signed / duplicate APK SHA) all FAIL.
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent.parent
CI_LOCAL = REPO / "scripts" / "ci-local.sh"
EMIT_MANIFEST = REPO / "scripts" / "emit_release_manifest.py"
PYTHON = sys.executable

QA_PIN = "9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487"
TS = "20260101-000000"
VERSION_NAME = "R9.8.0-rc"
VERSION_CODE = "14"

VARIANTS = (
    ("debug", "app/build/outputs/apk/debug/app-debug.apk", "com.spektrashoot.app.debug", "apk-receipt-debug"),
    ("internal_qa", "app/build/outputs/apk/internalQa/app-internalQa.apk", "com.spektrashoot.app.internalqa", "apk-receipt-internal-qa"),
    ("release", "app/build/outputs/apk/release/app-release-unsigned.apk", "com.spektrashoot.app", "apk-receipt-release"),
)


def _resolve_fixture_bash():
    """Resolve a working MSYS bash executable (Git for Windows on nt)."""
    if os.name != "nt":
        found = shutil.which("bash")
        if not found:
            raise RuntimeError("BASH_UNAVAILABLE")
        return str(Path(found).resolve())
    git = shutil.which("git")
    if not git:
        raise RuntimeError("GIT_FOR_WINDOWS_UNAVAILABLE")
    for parent in Path(git).resolve().parents:
        candidate = parent / "bin" / "bash.exe"
        if candidate.is_file():
            probe = subprocess.run(
                [str(candidate), "-c", "uname -s"],
                capture_output=True, text=True, timeout=15,
            )
            if probe.returncode == 0 and probe.stdout.strip().startswith(("MINGW", "MSYS")):
                return str(candidate)
    raise RuntimeError("GIT_FOR_WINDOWS_BASH_UNAVAILABLE")


def _msys(path: Path) -> str:
    native = str(Path(path).resolve())
    if os.name != "nt":
        return native
    result = subprocess.run(
        [_resolve_fixture_bash(), "-c", 'cygpath -u -- "$1"', "ptc", native],
        capture_output=True, text=True, check=True, timeout=15,
    )
    return result.stdout.strip()


def _git(repo: Path, *args: str) -> str:
    proc = subprocess.run(
        ["git", *args], cwd=str(repo), capture_output=True, text=True, check=True
    )
    return proc.stdout.strip()


def _sha256(path: Path) -> str:
    import hashlib
    return hashlib.sha256(path.read_bytes()).hexdigest()


class HostedCITest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp(prefix="ci-contract-"))
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.bash_exe = _resolve_fixture_bash()
        self.ci_local_msys = _msys(CI_LOCAL)
        self.repo = self._make_repo()
        self.head = _git(self.repo, "rev-parse", "HEAD")
        self.tree = _git(self.repo, "rev-parse", "HEAD^{tree}")

    # ------------------------------------------------------------- fixtures
    def _make_repo(self) -> Path:
        repo = self.tmp / "repo"
        repo.mkdir()
        _git(repo, "init", "-q")
        _git(repo, "config", "user.email", "ci@example.invalid")
        _git(repo, "config", "user.name", "CI Contract")
        (repo / "version.properties").write_text(
            "PRODUCT_NAME=SpektraShot\n"
            f"VERSION_NAME={VERSION_NAME}\n"
            f"VERSION_CODE={VERSION_CODE}\n"
            "VERSION_CHANNEL=COMMERCIAL_RC\n",
            encoding="utf-8",
        )
        (repo / "scripts").mkdir()
        shutil.copy2(EMIT_MANIFEST, repo / "scripts" / "emit_release_manifest.py")
        (repo / "README.md").write_text("fixture\n", encoding="utf-8")
        _git(repo, "add", "-A")
        _git(repo, "commit", "-q", "-m", "fixture")
        return repo

    def _clean_env(self, **extra: str) -> dict:
        env = os.environ.copy()
        for key in list(env):
            if key.startswith("CI_LOCAL_") or key in ("QA_KEY_PENDING", "GIT_CONFIG_COUNT",
                                                       "GIT_CONFIG_KEY_0", "GIT_CONFIG_VALUE_0"):
                env.pop(key)
        env.update(extra)
        return env

    def _emitter(self, *args: str, env: dict | None = None) -> subprocess.CompletedProcess:
        return subprocess.run(
            [PYTHON, str(self.repo / "scripts" / "emit_release_manifest.py"), *args],
            cwd=str(self.repo),
            env=env or self._clean_env(),
            capture_output=True, text=True, timeout=60,
        )

    def _apk_receipt(self, variant: str, sha: str, size: int, **overrides) -> dict:
        vid, apk_rel, pkg, _prefix = next(v for v in VARIANTS if v[0] == variant)
        rec = {
            "path": apk_rel,
            "sha256": sha,
            "size": size,
            "signature_verified": 1 if vid != "release" else 0,
            "signaturePolicy": "required" if vid != "release" else "optional",
            "signerDn": "CN=Android Debug,O=Android,C=US" if vid != "release" else "",
            "structureValid": True,
            "packageName": pkg,
            "expectedPackage": pkg,
            "abis": ["arm64-v8a"],
            "hasSignatureBlock": vid != "release",
            "signatureState": "VERIFIED" if vid != "release" else "ABSENT",
            "certSha256": QA_PIN if vid != "release" else "",
            "expectedCertSha256": QA_PIN if vid != "release" else "",
            "certMatch": vid != "release",
            "versionCode": int(VERSION_CODE),
            "versionName": VERSION_NAME,
            "aaptUsed": True,
            "signingState": "DEBUG_SIGNED" if vid != "release" else "SIGNING_PENDING",
            "overall": "PASS" if vid != "release" else "PASS_UNSIGNED",
        }
        rec.update(overrides)
        return rec

    def _gate_receipt(self, source_sha: str | None = None, source_tree: str | None = None,
                      gate_overrides: dict | None = None, apk_summary: dict | None = None,
                      repo: Path | None = None) -> dict:
        labels = {
            "ndk": "NDK health check",
            "room": "Room schema assets",
            "apk": "APK package (:app:assembleDebug :app:assembleRelease :app:assembleInternalQa)",
            "jvm": "JVM unit tests (:app:cleanTestDebugUnitTest :app:testDebugUnitTest)",
            "lint": "Lint (:app:lintDebug)",
            "native": "Native build (:app:externalNativeBuildDebug)",
            "tooling": "Repository tooling tests (scripts/tests)",
        }
        gates = []
        for gid, label in labels.items():
            g = {"gate": label, "status": "PASS", "exitCode": 0, "duration": 1}
            if gate_overrides and gid in gate_overrides:
                g.update(gate_overrides[gid])
            gates.append(g)
        target = repo or self.repo
        if source_sha is None:
            source_sha = _git(target, "rev-parse", "HEAD")
        if source_tree is None:
            source_tree = _git(target, "rev-parse", "HEAD^{tree}")
        return {
            "schemaVersion": 1,
            "timestamp": "2026-01-01T00:00:00",
            "worktree": str(target),
            "branch": "feat/test",
            "sourceSha": source_sha,
            "sourceTree": source_tree,
            "command": "ci-local.sh",
            "exitCode": 0,
            "gates": gates,
            "jvmSummary": {"totalTests": 1277, "totalFailures": 0},
            "nativeSummary": {"status": "PASS"},
            "apkSummary": apk_summary or {},
            "treeStatus": "0 uncommitted files",
            "gateLog": f"ci-local-{TS}.log",
        }

    def _write_artifact_fixture(self, *, gate_overrides: dict | None = None,
                                apk_overrides: dict | None = None,
                                apk_receipt_overrides: dict | None = None,
                                omit_receipt: str | None = None,
                                zero_byte: str | None = None) -> Path:
        """Create a full green artifact set in an isolated run dir."""
        art = self.tmp / "artifacts" / "ci-local"
        art.mkdir(parents=True, exist_ok=True)
        apk_summary = {}
        for vid, apk_rel, _pkg, prefix in VARIANTS:
            apk = self.repo / apk_rel
            apk.parent.mkdir(parents=True, exist_ok=True)
            if zero_byte == vid:
                apk.write_bytes(b"")
            else:
                apk.write_bytes(f"FIXTURE-{vid}-BYTES-{self.head}".encode("utf-8"))
            sha = _sha256(apk)
            size = apk.stat().st_size
            over = dict(apk_overrides or {})
            rec = self._apk_receipt(vid, sha, size, **over.get(vid, {}))
            if vid == "release":
                apk_summary = rec
            if omit_receipt == vid:
                continue
            (art / f"{prefix}-{TS}.json").write_text(json.dumps(rec), encoding="utf-8")
        gate = self._gate_receipt(gate_overrides=gate_overrides, apk_summary=apk_summary)
        (art / f"ci-receipt-{TS}.json").write_text(json.dumps(gate), encoding="utf-8")
        return art


    # ---------------------------------------------------------- staging helper
    def _staging_script(self, run_id: int, run_attempt: int = 1) -> str:
        """Extract the Stage CI artifacts run block from the tracked ci.yml."""
        workflow = (REPO / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
        lines = workflow.splitlines()
        start = None
        for i, line in enumerate(lines):
            if "name: Stage CI artifacts to visible directory" in line:
                start = i
                break
        if start is None:
            self.fail("staging step not found in ci.yml")
        run_idx = None
        for j in range(start, len(lines)):
            if lines[j].strip() == "run: |":
                run_idx = j
                break
        if run_idx is None:
            self.fail("staging run block not found in ci.yml")
        block = []
        for k in range(run_idx + 1, len(lines)):
            ln = lines[k]
            if ln.strip() == "":
                block.append("")
                continue
            if not ln.startswith("          "):
                break
            block.append(ln[10:])
        script = "\n".join(block)
        script = script.replace("${{ github.run_id }}", str(run_id))
        script = script.replace("${{ github.run_attempt }}", str(run_attempt))
        script = script.replace("${{ github.sha }}", self.head)
        return script

    def _run_staging(self, run_id: int, **env_extra) -> subprocess.CompletedProcess:
        env = self._clean_env(
            GITHUB_WORKSPACE=_msys(self.repo),
            CI_LOCAL_ARTIFACT_DIR=_msys(self.tmp / "artifacts" / "ci-local"),
            CI_LOCAL_LOG_DIR=_msys(self.tmp / "logs" / "ci-local"),
            CHECKOUT_SHA=self.head,
            CHECKOUT_TREE=self.tree,
            PR_HEAD_SHA="",
            PR_BASE_SHA="",
            CI_LOCAL_PYTHON=PYTHON,
        )
        env.update(env_extra)
        script = self._staging_script(run_id)
        return subprocess.run(
            [self.bash_exe, "-c", script],
            cwd=str(self.repo), env=env, capture_output=True, text=True, timeout=120,
        )

    # ------------------------------------------------------------------ CI01
    def test_ci01_child_reads_run_id_and_run_attempt(self):
        """ci-local.sh writes its log under the run-scoped LOG_DIR and never into
        the product root; QA fail-closed proves env is read before SDK."""
        art = self.tmp / "run" / "run-123-attempt-1"
        logs = self.tmp / "logs" / "run-123-attempt-1"
        env = self._clean_env(
            CI_LOCAL_ARTIFACT_DIR=_msys(art),
            CI_LOCAL_LOG_DIR=_msys(logs),
            QA_KEY_PENDING="1",
            CI_LOCAL_PYTHON=PYTHON,
        )
        proc = subprocess.run(
            [self.bash_exe, self.ci_local_msys],
            cwd=str(self.repo), env=env, capture_output=True, text=True, timeout=60,
        )
        self.assertEqual(proc.returncode, 78, proc.stdout + proc.stderr)
        self.assertIn("QA_KEY_PENDING", proc.stderr)
        self.assertTrue(art.is_dir(), "run-scoped artifact dir was not created")
        self.assertTrue(logs.is_dir(), "run-scoped log dir was not created")
        # Product root must not gain ci-local artifacts from this run.
        self.assertFalse((self.repo / ".agent-state").exists())

    # ------------------------------------------------------------------ CI02
    def test_ci02_autocrlf_passed_to_child_git_fixture(self):
        """GIT_CONFIG_COUNT/KEY_0/VALUE_0 reaches child git subprocesses."""
        fixture = self.tmp / "git-fixture"
        fixture.mkdir()
        _git(fixture, "init", "-q")
        env = self._clean_env(
            GIT_CONFIG_COUNT="1",
            GIT_CONFIG_KEY_0="core.autocrlf",
            GIT_CONFIG_VALUE_0="false",
        )
        proc = subprocess.run(
            ["git", "config", "--get", "core.autocrlf"],
            cwd=str(fixture), env=env, capture_output=True, text=True, timeout=15,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.strip(), "false")

    # ------------------------------------------------------------------ CI03
    def test_ci03_qa_key_pending_nonzero_exit(self):
        """QA_KEY_PENDING=1 -> exit 78 BEFORE SDK discovery/build."""
        art = self.tmp / "art" / "run-1-attempt-1"
        logs = self.tmp / "logs" / "run-1-attempt-1"
        env = self._clean_env(
            CI_LOCAL_ARTIFACT_DIR=_msys(art),
            CI_LOCAL_LOG_DIR=_msys(logs),
            QA_KEY_PENDING="1",
        )
        proc = subprocess.run(
            [self.bash_exe, self.ci_local_msys],
            cwd=str(self.repo), env=env, capture_output=True, text=True, timeout=60,
        )
        self.assertEqual(proc.returncode, 78, proc.stdout + proc.stderr)
        combined = proc.stdout + proc.stderr
        self.assertIn("QA_KEY_PENDING", combined)
        self.assertNotIn(":app:assemble", combined)
        self.assertNotIn("no Android SDK", combined,
                         "QA fail-closed must fire before SDK discovery")

    # ------------------------------------------------------------------ CI04
    def test_ci04_run_scoped_dir_no_receipt_but_history_exists_still_fail(self):
        """History RECEIPT_OF_RECORD.json must not satisfy an empty run dir."""
        history = self.repo / ".agent-state" / "artifacts" / "ci-local"
        history.mkdir(parents=True, exist_ok=True)
        (history / "RECEIPT_OF_RECORD.json").write_text(
            json.dumps(self._gate_receipt()), encoding="utf-8"
        )
        run_dir = self.tmp / "run-empty" / "run-1-attempt-1"
        run_dir.mkdir(parents=True)
        env = self._clean_env(CI_LOCAL_ARTIFACT_DIR=_msys(run_dir))
        proc = self._emitter(env=env)
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("no gate receipt bound", proc.stderr)
        self.assertFalse((self.repo / "RELEASE_MANIFEST.json").exists())

    # ------------------------------------------------------------------ CI05
    def test_ci05_missing_internalqa_receipt_fail(self):
        """Missing internal-qa APK receipt -> --validate-artifacts FAIL."""
        art = self._write_artifact_fixture(omit_receipt="internal_qa")
        proc = self._emitter(
            "--validate-artifacts",
            "--receipt", str(art / f"ci-receipt-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("missing APK receipt for internal_qa", proc.stderr)

    # ------------------------------------------------------------------ CI06
    def test_ci06_zero_byte_apk_fail(self):
        """Zero-byte APK -> --validate-artifacts FAIL."""
        art = self._write_artifact_fixture(zero_byte="debug")
        proc = self._emitter(
            "--validate-artifacts",
            "--receipt", str(art / f"ci-receipt-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("zero bytes", proc.stderr)

    # ------------------------------------------------------------------ CI07
    def test_ci07_receipt_source_sha_and_tree_mismatch_fail(self):
        """sourceSha or sourceTree != HEAD/HEAD^{tree} -> FAIL."""
        bad_sha = self.tmp / "bad-sha"
        bad_sha.mkdir()
        (bad_sha / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt(source_sha="0" * 40)), encoding="utf-8"
        )
        proc = self._emitter("--receipt", str(bad_sha / f"ci-receipt-{TS}.json"))
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("sourceSha", proc.stderr)

        bad_tree = self.tmp / "bad-tree"
        bad_tree.mkdir()
        (bad_tree / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt(source_tree="f" * 40)), encoding="utf-8"
        )
        proc = self._emitter("--receipt", str(bad_tree / f"ci-receipt-{TS}.json"))
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("sourceTree", proc.stderr)

    # ------------------------------------------------------------------ CI08
    def test_ci08_receipt_hash_mismatch_actual_fail(self):
        """APK digest != receipt digest -> FAIL."""
        art = self._write_artifact_fixture(
            apk_overrides={"debug": {"sha256": "ff" * 32}}
        )
        proc = self._emitter(
            "--validate-artifacts",
            "--receipt", str(art / f"ci-receipt-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("sha256", proc.stderr)

    # ------------------------------------------------------------------ CI09
    def test_ci09_six_pass_one_fail_no_verified_upload(self):
        """Six gates PASS, one FAIL -> finalized manifest refused."""
        art = self.tmp / "six-pass"
        art.mkdir()
        gate = self._gate_receipt(
            gate_overrides={"tooling": {"status": "FAIL", "exitCode": 1}}
        )
        (art / f"ci-receipt-{TS}.json").write_text(json.dumps(gate), encoding="utf-8")
        proc = self._emitter("--receipt", str(art / f"ci-receipt-{TS}.json"))
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertFalse((self.repo / "RELEASE_MANIFEST.json").exists())

    # ------------------------------------------------------------------ CI10
    def test_ci10_manifest_emitter_nonzero_no_overwrite(self):
        """Emitter failure must not overwrite an existing RELEASE_MANIFEST.json."""
        manifest = self.repo / "RELEASE_MANIFEST.json"
        manifest.write_text('{"sentinel": true}\n', encoding="utf-8")
        bad = self.tmp / "bad"
        bad.mkdir()
        (bad / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt(source_sha="0" * 40)), encoding="utf-8"
        )
        proc = self._emitter("--receipt", str(bad / f"ci-receipt-{TS}.json"))
        self.assertNotEqual(proc.returncode, 0)
        self.assertEqual(manifest.read_text(encoding="utf-8"), '{"sentinel": true}\n')

    # ------------------------------------------------------------------ CI11
    def test_ci11_provisional_mode_no_history_receipt(self):
        """Provisional mode never binds a run/history gate receipt."""
        history = self.repo / ".agent-state" / "artifacts" / "ci-local"
        history.mkdir(parents=True, exist_ok=True)
        (history / "RECEIPT_OF_RECORD.json").write_text(
            json.dumps(self._gate_receipt()), encoding="utf-8"
        )
        run_dir = self.tmp / "run" / "run-1-attempt-1"
        run_dir.mkdir(parents=True)
        (run_dir / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt()), encoding="utf-8"
        )
        out_dir = self.tmp / "provisional-out"
        env = self._clean_env(CI_LOCAL_ARTIFACT_DIR=_msys(run_dir))
        proc = self._emitter("--provisional", "--output-dir", str(out_dir), env=env)
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        manifest = json.loads((out_dir / "RELEASE_MANIFEST.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["mode"], "provisional")
        self.assertIsNone(manifest["gateReceipt"])
        self.assertFalse(manifest["apk"]["receiptBound"])
        self.assertFalse((self.repo / "RELEASE_MANIFEST.json").exists())

    # ------------------------------------------------------------------ CI12
    def test_ci12_complete_legal_fixture_allows_finalize(self):
        """Complete legal fixture -> validate-artifacts + finalized manifest OK;
        identity-negative matrix all FAIL."""
        art = self._write_artifact_fixture()
        receipt = art / f"ci-receipt-{TS}.json"
        release_apk = self.repo / VARIANTS[2][1]
        proc = self._emitter(
            "--validate-artifacts",
            "--receipt", str(receipt),
            "--release-apk", str(release_apk),
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        report = json.loads(proc.stdout)
        self.assertEqual(report["head_sha"], self.head)
        self.assertEqual(report["head_tree"], self.tree)
        self.assertEqual(set(report["variants"]), {"debug", "internal_qa", "release"})

        proc = self._emitter("--receipt", str(receipt), "--apk", str(release_apk))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        manifest = json.loads((self.repo / "RELEASE_MANIFEST.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["mode"], "finalized")
        self.assertEqual(manifest["source"]["commit"], self.head)
        self.assertIsNotNone(manifest["gateReceipt"])

        # Identity-negative matrix: each defect must FAIL validate_artifacts.
        negative_cases = {
            "wrong packageName": {"debug": {"packageName": "com.evil.app"}},
            "wrong expectedPackage": {"debug": {"expectedPackage": "com.evil.app"}},
            "wrong versionName": {"internal_qa": {"versionName": "9.9.9"}},
            "wrong versionCode": {"internal_qa": {"versionCode": 999}},
            "wrong ABI": {"debug": {"abis": ["armeabi-v7a"]}},
            "wrong QA pin": {"debug": {"certSha256": "0" * 64}},
            "certMatch false": {"debug": {"certMatch": False}},
            "release signed": {"release": {"overall": "PASS", "signatureState": "VERIFIED",
                                          "signature_verified": 1, "hasSignatureBlock": True}},
            "release not PASS_UNSIGNED": {"release": {"overall": "PASS"}},
            "structure invalid": {"debug": {"structureValid": False}},
            "aapt not used": {"debug": {"aaptUsed": False}},
        }
        for name, overrides in negative_cases.items():
            with self.subTest(case=name):
                # Fresh temp repo copy per case so artifacts never leak.
                case_repo = self.tmp / ("neg-" + name.replace(" ", "-"))
                shutil.copytree(self.repo, case_repo, ignore=shutil.ignore_patterns(".git"))
                _git(case_repo, "init", "-q")
                _git(case_repo, "config", "user.email", "ci@example.invalid")
                _git(case_repo, "config", "user.name", "CI Contract")
                _git(case_repo, "add", "-A")
                _git(case_repo, "commit", "-q", "-m", "fixture")
                case_art = case_repo / ".agent-state" / "artifacts" / "ci-local"
                case_art.mkdir(parents=True, exist_ok=True)
                for vid, apk_rel, _pkg, prefix in VARIANTS:
                    apk = case_repo / apk_rel
                    apk.parent.mkdir(parents=True, exist_ok=True)
                    if not apk.is_file():
                        apk.write_bytes(f"FIXTURE-{vid}-BYTES-{self.head}".encode("utf-8"))
                    sha = _sha256(apk)
                    size = apk.stat().st_size
                    rec = self._apk_receipt(vid, sha, size, **overrides.get(vid, {}))
                    (case_art / f"{prefix}-{TS}.json").write_text(json.dumps(rec), encoding="utf-8")
                gate = self._gate_receipt(apk_summary={}, repo=case_repo)
                (case_art / f"ci-receipt-{TS}.json").write_text(json.dumps(gate), encoding="utf-8")
                neg_proc = subprocess.run(
                    [PYTHON, str(case_repo / "scripts" / "emit_release_manifest.py"),
                     "--validate-artifacts",
                     "--receipt", str(case_art / f"ci-receipt-{TS}.json"),
                     "--release-apk", str(case_repo / VARIANTS[2][1])],
                    cwd=str(case_repo), env=self._clean_env(),
                    capture_output=True, text=True, timeout=60,
                )
                self.assertNotEqual(neg_proc.returncode, 0,
                                    f"{name}: must fail, got: {neg_proc.stdout}")
                self.assertNotIn("sourceSha", neg_proc.stderr,
                                 f"{name}: failed on sourceSha, not on the identity defect")

        # Duplicate APK SHA across variants (masquerade) must FAIL.
        dup_repo = self.tmp / "neg-duplicate"
        shutil.copytree(self.repo, dup_repo, ignore=shutil.ignore_patterns(".git"))
        _git(dup_repo, "init", "-q")
        _git(dup_repo, "config", "user.email", "ci@example.invalid")
        _git(dup_repo, "config", "user.name", "CI Contract")
        _git(dup_repo, "add", "-A")
        _git(dup_repo, "commit", "-q", "-m", "fixture")
        dup_art = dup_repo / ".agent-state" / "artifacts" / "ci-local"
        dup_art.mkdir(parents=True, exist_ok=True)
        debug_apk = dup_repo / VARIANTS[0][1]
        debug_apk.parent.mkdir(parents=True, exist_ok=True)
        debug_apk.write_bytes(b"SAME-BYTES")
        for vid, apk_rel, _pkg, prefix in VARIANTS:
            apk = dup_repo / apk_rel
            apk.parent.mkdir(parents=True, exist_ok=True)
            apk.write_bytes(b"SAME-BYTES")
            sha = _sha256(apk)
            rec = self._apk_receipt(vid, sha, apk.stat().st_size)
            (dup_art / f"{prefix}-{TS}.json").write_text(json.dumps(rec), encoding="utf-8")
        (dup_art / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt(apk_summary={}, repo=dup_repo)), encoding="utf-8"
        )
        dup_proc = subprocess.run(
            [PYTHON, str(dup_repo / "scripts" / "emit_release_manifest.py"),
             "--validate-artifacts",
             "--receipt", str(dup_art / f"ci-receipt-{TS}.json"),
             "--release-apk", str(dup_repo / VARIANTS[2][1])],
            cwd=str(dup_repo), env=self._clean_env(),
            capture_output=True, text=True, timeout=60,
        )
        self.assertNotEqual(dup_proc.returncode, 0, dup_proc.stdout + dup_proc.stderr)
        self.assertIn("duplicate APK SHA256", dup_proc.stderr)

        # --- staging fixture: positive path (complete set) ---
        art = self.tmp / "artifacts" / "ci-local"
        logs = self.tmp / "logs" / "ci-local"
        logs.mkdir(parents=True, exist_ok=True)
        (art / f"jvm-summary-{TS}.json").write_text(
            json.dumps({"overall": "PASS", "totalTests": 1277, "totalFailures": 0}),
            encoding="utf-8",
        )
        (art / f"native-summary-{TS}.json").write_text(
            json.dumps({"status": "PASS"}), encoding="utf-8"
        )
        # D1: run-scoped finalized manifests live under manifests/finalized.
        (art / "manifests" / "finalized").mkdir(parents=True, exist_ok=True)
        (art / "manifests" / "finalized" / "RELEASE_MANIFEST.json").write_text(
            '{"mode": "finalized"}' + chr(10), encoding="utf-8"
        )
        (art / "manifests" / "finalized" / "INTERNAL_QA_MANIFEST.json").write_text(
            '{"artifactClass": "INTERNAL_TEST_ONLY"}' + chr(10), encoding="utf-8"
        )
        (logs / f"ci-local-{TS}.log").write_text("gate log" + chr(10), encoding="utf-8")
        (self.repo / "app" / "build" / "reports").mkdir(parents=True, exist_ok=True)
        (self.repo / "app" / "build" / "reports" / "lint-results-debug.xml").write_text(
            "<lint/>" + chr(10), encoding="utf-8"
        )
        (self.repo / "app" / "build" / "reports" / "lint-results-debug.txt").write_text(
            "lint ok" + chr(10), encoding="utf-8"
        )
        (self.repo / "app" / "build" / "test-results" / "testDebugUnitTest").mkdir(
            parents=True, exist_ok=True
        )
        (self.repo / "app" / "build" / "test-results" / "testDebugUnitTest" / "TEST-fixture.xml").write_text(
            "<testsuite/>" + chr(10), encoding="utf-8"
        )
        ok = self._run_staging(9001)
        self.assertEqual(ok.returncode, 0, ok.stdout + ok.stderr)
        staging_dir = self.repo / "ci-staging" / f"run-9001-attempt-1-{self.head}"
        self.assertTrue((staging_dir / "SHA256SUMS").is_file())
        check = subprocess.run(
            [self.bash_exe, "-c", "sha256sum -c SHA256SUMS"],
            cwd=str(staging_dir), capture_output=True, text=True, timeout=60,
        )
        self.assertEqual(check.returncode, 0, check.stdout + check.stderr)

        # --- staging fixture: negative path (missing required category) ---
        (art / f"native-summary-{TS}.json").unlink()
        bad = self._run_staging(9002)
        self.assertNotEqual(bad.returncode, 0, bad.stdout + bad.stderr)
        self.assertIn("MISSING CATEGORY", bad.stderr)


    # ------------------------------------------------------------------ CI13
    def _sentinel_root(self):
        """Write committed root manifests + history receipt; return them."""
        rm = self.repo / "RELEASE_MANIFEST.json"
        qm = self.repo / "INTERNAL_QA_MANIFEST.json"
        hist = self.repo / ".agent-state" / "artifacts" / "ci-local" / "RECEIPT_OF_RECORD.json"
        hist.parent.mkdir(parents=True, exist_ok=True)
        rm.write_text('{"sentinel": "root-release"}' + chr(10), encoding="utf-8")
        qm.write_text('{"sentinel": "root-qa"}' + chr(10), encoding="utf-8")
        hist.write_text('{"sentinel": "history-receipt"}' + chr(10), encoding="utf-8")
        return rm, qm, hist

    def test_ci13_provisional_isolated_output_dir(self):
        """D1: --provisional with isolated --output-dir succeeds, root manifests untouched."""
        rm, qm, hist = self._sentinel_root()
        before = (rm.read_bytes(), qm.read_bytes(), hist.read_bytes())
        art = self._write_artifact_fixture()
        out_dir = self.tmp / "prov-out"
        proc = self._emitter(
            "--provisional", "--apk", str(self.repo / VARIANTS[2][1]),
            "--output-dir", str(out_dir),
            env=self._clean_env(CI_LOCAL_ARTIFACT_DIR=_msys(art)),
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        manifest = json.loads((out_dir / "RELEASE_MANIFEST.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["mode"], "provisional")
        self.assertIsNone(manifest["gateReceipt"])
        self.assertFalse(manifest["apk"]["receiptBound"])
        self.assertEqual((rm.read_bytes(), qm.read_bytes(), hist.read_bytes()), before)

    def test_ci14_provisional_requires_output_dir(self):
        """D1: --provisional without --output-dir is refused."""
        proc = self._emitter("--provisional", "--apk", str(self.repo / VARIANTS[2][1]))
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("isolated --output-dir", proc.stderr)
        self.assertFalse((self.repo / "RELEASE_MANIFEST.json").exists())

    def test_ci15_provisional_output_dir_repo_root_refused(self):
        """D1: --provisional --output-dir <repo root> is refused."""
        proc = self._emitter(
            "--provisional", "--apk", str(self.repo / VARIANTS[2][1]),
            "--output-dir", str(self.repo),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("must not overwrite repository manifests", proc.stderr)
        self.assertFalse((self.repo / "RELEASE_MANIFEST.json").exists())

    def test_ci16_provisional_and_receipt_mutually_exclusive(self):
        """D1: --provisional and --receipt cannot be combined."""
        art = self._write_artifact_fixture()
        out_dir = self.tmp / "prov-out"
        proc = self._emitter(
            "--provisional", "--receipt", str(art / f"ci-receipt-{TS}.json"),
            "--output-dir", str(out_dir),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("mutually exclusive", proc.stderr)

    def test_ci17_provisional_ignores_history_receipt_in_run_dir(self):
        """D1: run dir with a history receipt still produces a receipt-free provisional manifest."""
        rm, qm, hist = self._sentinel_root()
        before = (rm.read_bytes(), qm.read_bytes(), hist.read_bytes())
        run_dir = self.tmp / "run" / "run-1-attempt-1"
        run_dir.mkdir(parents=True)
        (run_dir / f"ci-receipt-{TS}.json").write_text(
            json.dumps(self._gate_receipt()), encoding="utf-8"
        )
        out_dir = self.tmp / "prov-out"
        proc = self._emitter(
            "--provisional", "--apk", str(self.repo / VARIANTS[2][1]),
            "--output-dir", str(out_dir),
            env=self._clean_env(CI_LOCAL_ARTIFACT_DIR=_msys(run_dir)),
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        manifest = json.loads((out_dir / "RELEASE_MANIFEST.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["mode"], "provisional")
        self.assertIsNone(manifest["gateReceipt"])
        self.assertFalse(manifest["apk"]["receiptBound"])
        self.assertEqual((rm.read_bytes(), qm.read_bytes(), hist.read_bytes()), before)

    def test_ci18_apk_only_validation_before_gate_receipt(self):
        """D2: legal three APK receipts with no Gate receipt -> APK-only PASS, no manifest written."""
        rm, qm, hist = self._sentinel_root()
        before = (rm.read_bytes(), qm.read_bytes(), hist.read_bytes())
        art = self._write_artifact_fixture()
        proc = self._emitter(
            "--validate-artifacts",
            "--apk-receipt", str(art / f"apk-receipt-release-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        report = json.loads(proc.stdout)
        self.assertEqual(set(report["variants"]), {"debug", "internal_qa", "release"})
        self.assertEqual((rm.read_bytes(), qm.read_bytes(), hist.read_bytes()), before)
        self.assertFalse((self.repo / "manifests").exists())

    def test_ci19_apk_only_missing_qa_receipt_or_wrong_hash(self):
        """D2: APK-only path fails closed on missing QA receipt / wrong hash."""
        art = self._write_artifact_fixture(omit_receipt="internal_qa")
        proc = self._emitter(
            "--validate-artifacts",
            "--apk-receipt", str(art / f"apk-receipt-release-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("missing APK receipt for internal_qa", proc.stderr)

        art2 = self._write_artifact_fixture(apk_overrides={"debug": {"sha256": "ff" * 32}})
        proc2 = self._emitter(
            "--validate-artifacts",
            "--apk-receipt", str(art2 / f"apk-receipt-release-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc2.returncode, 0, proc2.stdout + proc2.stderr)
        self.assertIn("sha256", proc2.stderr)

    def test_ci20_apk_receipt_as_gate_receipt_rejected(self):
        """D2: an APK receipt passed to finalized --receipt fails full Gate validation."""
        art = self._write_artifact_fixture()
        proc = self._emitter(
            "--validate-artifacts",
            "--receipt", str(art / f"apk-receipt-release-{TS}.json"),
            "--release-apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertNotIn("variants", proc.stdout)
        proc2 = self._emitter(
            "--receipt", str(art / f"apk-receipt-release-{TS}.json"),
            "--apk", str(self.repo / VARIANTS[2][1]),
        )
        self.assertNotEqual(proc2.returncode, 0, proc2.stdout + proc2.stderr)

    def test_ci21_apk_receipt_mode_exclusivity(self):
        """D2: --apk-receipt cannot be combined with manifest modes or missing --validate-artifacts."""
        art = self._write_artifact_fixture()
        for args in (
            ("--apk-receipt", str(art / f"apk-receipt-release-{TS}.json")),
            ("--validate-artifacts", "--apk-receipt", str(art / f"apk-receipt-release-{TS}.json"),
             "--provisional"),
            ("--validate-artifacts", "--apk-receipt", str(art / f"apk-receipt-release-{TS}.json"),
             "--receipt", str(art / f"ci-receipt-{TS}.json")),
        ):
            proc = self._emitter(*args)
            self.assertNotEqual(proc.returncode, 0, proc.stdout + proc.stderr)



if __name__ == "__main__":
    unittest.main()
