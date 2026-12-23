#!/usr/bin/env python3
"""Emit RELEASE_MANIFEST.json describing the artifacts this build produced.

RG21-01 (APK gate): before this, nothing in the repository tied a built APK to
the source commit that produced it. A reviewer had to trust a prose claim, and a
stale APK could be relabelled as a fresh build. This script makes the binding
machine-checkable:

    RELEASE_MANIFEST.json  <->  the APK bytes  <->  the git commit  <->  the gate receipt

It reads the APK that is actually on disk (never a remembered hash), derives the
signing identity from the APK itself with apksigner, and records the source SHA
from git. `ReleaseManifestTest` asserts the manifest on disk agrees with the
current commit so it cannot drift.

Usage:  python3 scripts/emit_release_manifest.py [--check]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "RELEASE_MANIFEST.json"
VERSION_PROPERTIES = REPO / "version.properties"
RECEIPT_GLOB = ".agent-state/artifacts/ci-local/ci-receipt-*.json"
INTERNAL_QA_APK = "app/build/outputs/apk/internalQa/app-internalQa.apk"
INTERNAL_QA_MANIFEST = "INTERNAL_QA_MANIFEST.json"
RECEIPT_OF_RECORD = ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"
SEVEN_GATES = ("ndk", "room", "jvm", "lint", "native", "apk", "tooling")

# Long gate label → short gate ID mapping (T03-D / CI-F01 / Patch C).
# ci-local.sh run_gate emits long labels; emit_release_manifest.py validates
# receipts against these canonical short IDs so a receipt's gateResults can be
# cross-checked unambiguously.
GATE_LABEL_TO_ID = {
    "NDK health check": "ndk",
    "Room schema assets": "room",
    "APK package (:app:assembleDebug :app:assembleRelease :app:assembleInternalQa)": "apk",
    "JVM unit tests (:app:cleanTestDebugUnitTest :app:testDebugUnitTest)": "jvm",
    "Lint (:app:lintDebug)": "lint",
    "Native build (:app:externalNativeBuildDebug)": "native",
    "Repository tooling tests (scripts/tests)": "tooling",
}


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, **kw)


def git(*args) -> str:
    r = run(["git", *args], cwd=REPO)
    if r.returncode != 0:
        raise SystemExit(f"git {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout.strip()


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_version_properties() -> dict[str, str]:
    props: dict[str, str] = {}
    for line in VERSION_PROPERTIES.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        props[k.strip()] = v.strip()
    return props


def discover_android_sdk() -> Path | None:
    for candidate in (
        os.environ.get("ANDROID_SDK_ROOT"),
        os.environ.get("ANDROID_HOME"),
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"),
        os.path.expanduser("~/Android/Sdk"),
        os.path.expanduser("~/Library/Android/sdk"),
    ):
        if candidate and Path(candidate).is_dir():
            return Path(candidate)
    return None


def discover_apksigner() -> str | None:
    sdk = discover_android_sdk()
    if not sdk:
        return None
    bt_dir = sdk / "build-tools"
    if not bt_dir.is_dir():
        return None
    for bt in sorted(bt_dir.iterdir(), key=lambda p: p.name, reverse=True):
        for name in ("apksigner", "apksigner.bat"):
            p = bt / name
            if p.is_file():
                return str(p)
    return None


def signing_identity(apk: Path) -> dict:
    """Derive the signing state from the APK bytes, not from build config."""
    apksigner = discover_apksigner()
    result = {
        "state": "UNKNOWN",
        "verified": False,
        "certificateDn": None,
        "certificateSha256": None,
        "verifier": "apksigner",
    }
    if not apksigner:
        return result

    verify = run([apksigner, "verify", str(apk)])
    result["verified"] = verify.returncode == 0
    if not result["verified"]:
        result["state"] = "UNSIGNED_SIGNING_READY"
        return result

    certs = run([apksigner, "verify", "--print-certs", str(apk)])
    out = certs.stdout
    dn = re.search(r"Signer #1 certificate DN:\s*(.+)", out)
    sha = re.search(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]+)", out)
    result["certificateDn"] = dn.group(1).strip() if dn else None
    result["certificateSha256"] = sha.group(1).strip().lower() if sha else None

    dn_text = result["certificateDn"] or ""
    if "CN=Android Debug" in dn_text:
        result["state"] = "INTERNAL_TEST_ONLY"
    elif result["certificateSha256"]:
        result["state"] = "SIGNED_KEY_PRESENT"
    return result


def newest_receipt(run_dir: str | None, explicit_receipt: Path | None) -> Path | None:
    """The receipt the manifest binds to.

    When CI_LOCAL_ARTIFACT_DIR is set (GitHub Actions CI-F01) or --receipt is given,
    prefer the receipt from the current run's artifact directory so the manifest
    binds to the receipt produced in this exact run, not a historical one.
    No fallback to RECEIPT_OF_RECORD.json when an explicit run-scoped source exists.
    """
    if explicit_receipt is not None:
        return explicit_receipt if explicit_receipt.is_file() else None
    if run_dir:
        run_receipts = sorted(Path(run_dir).glob("ci-receipt-*.json"))
        if run_receipts:
            return run_receipts[-1]
    return None


def validate_receipt(receipt_data: dict, head: str, head_tree: str | None = None) -> None:
    """Fail-closed receipt validation (Patch C). Raises SystemExit on any problem.

    Requirements:
      - Exactly 7 gates, each matching GATE_LABEL_TO_ID short IDs or long labels,
        no duplicates, no unknown gates.
      - status == "PASS" for all gates (PASS_UNSIGNED allowed only for apk at APK layer).
      - exitCode is int == 0 for every gate and for total.
      - sourceSha == head (full SHA).
      - sourceTree == head_tree (HEAD^{tree}) when head_tree provided.
    """
    exit_code = receipt_data.get("exitCode")
    if exit_code is None or type(exit_code) is not int or exit_code != 0:
        raise SystemExit(f"receipt exitCode={exit_code!r} is not int 0 — receipt not green")

    source_sha = receipt_data.get("sourceSha")
    if not source_sha or source_sha != head:
        raise SystemExit(f"receipt sourceSha={source_sha!r} != HEAD={head}")

    if head_tree is not None:
        source_tree = receipt_data.get("sourceTree")
        if not source_tree or source_tree != head_tree:
            raise SystemExit(
                f"receipt sourceTree={source_tree!r} != HEAD^{{tree}}={head_tree}"
            )

    gates = receipt_data.get("gateResults") or receipt_data.get("gates") or []
    if not isinstance(gates, list) or len(gates) != 7:
        raise SystemExit(f"receipt must contain exactly 7 gates, got {len(gates) if isinstance(gates, list) else type(gates).__name__}")

    seen_ids = set()
    for g in gates:
        if not isinstance(g, dict):
            raise SystemExit(f"receipt gate entry is not a dict: {g!r}")
        raw_name = g.get("gate")
        if raw_name is None:
            raise SystemExit("receipt gate entry missing 'gate' name")
        # Resolve long label -> short id, or accept short id directly.
        gate_id = GATE_LABEL_TO_ID.get(raw_name, raw_name)
        if gate_id not in SEVEN_GATES:
            raise SystemExit(f"receipt contains unknown gate: {raw_name!r}")
        if gate_id in seen_ids:
            raise SystemExit(f"receipt contains duplicate gate: {raw_name!r}")
        seen_ids.add(gate_id)

        status = g.get("status")
        if status not in ("PASS", "PASS_UNSIGNED"):
            raise SystemExit(f"receipt gate {raw_name} status={status!r} not PASS")
        if gate_id == "apk" and status == "PASS_UNSIGNED":
            # PASS_UNSIGNED allowed only at apk layer.
            pass
        elif status != "PASS":
            raise SystemExit(f"receipt gate {raw_name} status={status!r} not PASS")

        gate_exit = g.get("exitCode")
        if type(gate_exit) is not int or gate_exit != 0:
            raise SystemExit(f"receipt gate {raw_name} exitCode={gate_exit!r} not int 0")

    missing = [gid for gid in SEVEN_GATES if gid not in seen_ids]
    if missing:
        raise SystemExit(f"receipt incomplete — missing gates: {missing}")


QA_CERT_PIN = "9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487"

APK_VARIANTS = (
    {
        "id": "debug",
        "apk_rel": "app/build/outputs/apk/debug/app-debug.apk",
        "expected_package": "com.spektrashoot.app.debug",
        "receipt_prefix": "apk-receipt-debug",
    },
    {
        "id": "internal_qa",
        "apk_rel": "app/build/outputs/apk/internalQa/app-internalQa.apk",
        "expected_package": "com.spektrashoot.app.internalqa",
        "receipt_prefix": "apk-receipt-internal-qa",
    },
    {
        "id": "release",
        "apk_rel": "app/build/outputs/apk/release/app-release-unsigned.apk",
        "expected_package": "com.spektrashoot.app",
        "receipt_prefix": "apk-receipt-release",
    },
)


def _normalize_path(path_str: str) -> str:
    """Normalize a path across separators (Windows backslash -> forward slash)."""
    return path_str.replace("\\", "/")


def _same_path(a: str, b: str) -> bool:
    return _normalize_path(a) == _normalize_path(b)


def validate_artifacts(receipt_path: Path, receipt_data: dict, release_apk: Path, repo: Path) -> dict:
    """Validate the three APK variants against their same-run receipts (Patch D).

    The per-variant receipts are written by the real APK checker in ci-local.sh
    (aapt structure parse + apksigner verification). This function validates
    those receipts against the actual APK bytes and the expected identity
    contract, fail-closed. It does not re-implement apksigner/aapt; it refuses
    any receipt that is missing, mismatched, or self-contradictory.
    """
    head_sha = git("rev-parse", "HEAD")
    head_tree = git("rev-parse", "HEAD^{tree}")

    version_props = read_version_properties()
    version_name = version_props.get("VERSION_NAME")
    version_code = version_props.get("VERSION_CODE")

    match = re.match(r"^(?:ci-receipt|apk-receipt-release)-(\d{8}-\d{6})\.json$", receipt_path.name)
    if not match:
        raise SystemExit(
            f"validate_artifacts: receipt {receipt_path.name!r} does not match "
            "ci-receipt-YYYYMMDD-HHMMSS.json — cannot bind same-run APK receipts"
        )
    run_suffix = match.group(1)

    results = {}
    for variant in APK_VARIANTS:
        vid = variant["id"]
        apk = repo / variant["apk_rel"]
        rec_file = receipt_path.parent / f"{variant['receipt_prefix']}-{run_suffix}.json"
        if not rec_file.is_file():
            raise SystemExit(
                f"validate_artifacts: missing APK receipt for {vid} for this run "
                f"(expected {rec_file.name})"
            )
        try:
            rec = json.loads(rec_file.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise SystemExit(f"validate_artifacts: cannot read {rec_file}: {exc}")

        if apk.is_symlink():
            raise SystemExit(f"validate_artifacts: {apk} is a symlink — refused")
        if not apk.is_file():
            raise SystemExit(f"validate_artifacts: {apk} is not a regular file")
        apk_size = apk.stat().st_size
        if apk_size == 0:
            raise SystemExit(f"validate_artifacts: {apk} is zero bytes")

        rec_sha = rec.get("sha256")
        rec_size = rec.get("size")
        if not rec_sha or not isinstance(rec_size, int) or rec_size <= 0:
            raise SystemExit(
                f"validate_artifacts: {vid} receipt has no certified sha256/size"
            )
        actual_sha = sha256(apk)
        if actual_sha != rec_sha:
            raise SystemExit(
                f"validate_artifacts: {vid} sha256 {actual_sha} != receipt {rec_sha}"
            )
        if apk_size != rec_size:
            raise SystemExit(
                f"validate_artifacts: {vid} size {apk_size} != receipt {rec_size}"
            )

        if rec.get("expectedPackage") != variant["expected_package"]:
            raise SystemExit(
                f"validate_artifacts: {vid} expectedPackage={rec.get('expectedPackage')!r} "
                f"!= {variant['expected_package']}"
            )
        if rec.get("packageName") != variant["expected_package"]:
            raise SystemExit(
                f"validate_artifacts: {vid} packageName={rec.get('packageName')!r} "
                f"!= {variant['expected_package']}"
            )
        if rec.get("versionName") != version_name:
            raise SystemExit(
                f"validate_artifacts: {vid} versionName={rec.get('versionName')!r} "
                f"!= {version_name!r}"
            )
        if str(rec.get("versionCode")) != str(version_code):
            raise SystemExit(
                f"validate_artifacts: {vid} versionCode={rec.get('versionCode')!r} "
                f"!= {version_code!r}"
            )
        if rec.get("structureValid") is not True:
            raise SystemExit(f"validate_artifacts: {vid} structureValid is not true")
        if rec.get("aaptUsed") is not True:
            raise SystemExit(f"validate_artifacts: {vid} aaptUsed is not true")
        abis = rec.get("abis") or []
        if not isinstance(abis, list) or "arm64-v8a" not in abis:
            raise SystemExit(
                f"validate_artifacts: {vid} abis={abis!r} does not include arm64-v8a"
            )

        overall = rec.get("overall")
        if vid == "release":
            if overall != "PASS_UNSIGNED":
                raise SystemExit(
                    f"validate_artifacts: release overall={overall!r} != PASS_UNSIGNED"
                )
            if rec.get("signatureState") != "ABSENT":
                raise SystemExit(
                    f"validate_artifacts: release signatureState="
                    f"{rec.get('signatureState')!r} != ABSENT"
                )
            if rec.get("signature_verified") != 0:
                raise SystemExit(
                    f"validate_artifacts: release signature_verified="
                    f"{rec.get('signature_verified')!r} != 0"
                )
            if rec.get("hasSignatureBlock") is not False:
                raise SystemExit(
                    "validate_artifacts: release hasSignatureBlock must be false"
                )
            if rec.get("signerDn"):
                raise SystemExit(
                    f"validate_artifacts: release signerDn={rec.get('signerDn')!r} "
                    "must be empty"
                )
        else:
            if overall != "PASS":
                raise SystemExit(
                    f"validate_artifacts: {vid} overall={overall!r} != PASS"
                )
            if rec.get("signature_verified") != 1:
                raise SystemExit(
                    f"validate_artifacts: {vid} signature_verified="
                    f"{rec.get('signature_verified')!r} != 1"
                )
            if rec.get("signatureState") != "VERIFIED":
                raise SystemExit(
                    f"validate_artifacts: {vid} signatureState="
                    f"{rec.get('signatureState')!r} != VERIFIED"
                )
            if rec.get("certMatch") is not True:
                raise SystemExit(
                    f"validate_artifacts: {vid} certMatch is not true"
                )
            cert = (rec.get("certSha256") or "").lower()
            if not cert or cert != QA_CERT_PIN.lower():
                raise SystemExit(
                    f"validate_artifacts: {vid} cert SHA256 {rec.get('certSha256')!r} "
                    f"!= QA pin {QA_CERT_PIN}"
                )

        results[vid] = {
            "apk": variant["apk_rel"],
            "expected_package": variant["expected_package"],
            "packageName": rec.get("packageName"),
            "versionName": rec.get("versionName"),
            "versionCode": rec.get("versionCode"),
            "abis": abis,
            "sha256": actual_sha,
            "size": apk_size,
            "receipt": str(rec_file.relative_to(repo)) if rec_file.is_relative_to(repo) else str(rec_file),
            "overall": overall,
            "signatureState": rec.get("signatureState"),
            "certSha256": rec.get("certSha256"),
        }

    seen_shas = {r["sha256"] for r in results.values()}
    if len(seen_shas) != 3:
        raise SystemExit(
            "validate_artifacts: duplicate APK SHA256 across variants — possible masquerade"
        )
    seen_paths = {r["apk"] for r in results.values()}
    if len(seen_paths) != 3:
        raise SystemExit(
            "validate_artifacts: duplicate APK path across variants — possible masquerade"
        )

    expected_release = (repo / APK_VARIANTS[2]["apk_rel"]).resolve()
    if release_apk is not None and release_apk.resolve() != expected_release:
        raise SystemExit(
            f"validate_artifacts: --release-apk {release_apk} is not the release "
            f"artifact {expected_release}"
        )

    return {
        "head_sha": head_sha,
        "head_tree": head_tree,
        "version_name": version_name,
        "version_code": int(version_code or "0"),
        "variants": results,
    }


def build_apk_entry(apk: Path, receipt_data: dict | None, head: str, receipt_path: Path | None) -> dict:
    """Build the manifest apk entry — fail-closed when bound to a receipt."""
    certified = (receipt_data or {}).get("apkSummary") or {}
    if certified.get("sha256") and certified.get("size"):
        # Receipt-bound: certified build. Verify on-disk APK hash matches receipt.
        if apk.is_file():
            actual = sha256(apk)
            if actual != certified["sha256"]:
                raise SystemExit(f"APK sha256={actual} != receipt certified sha256={certified['sha256']}")
            actual_size = apk.stat().st_size
            if actual_size != certified["size"]:
                raise SystemExit(f"APK size={actual_size} != receipt certified size={certified['size']}")
        try:
            apk_path = apk.relative_to(REPO).as_posix() if apk.is_file() else None
        except ValueError:
            apk_path = str(apk) if apk.is_file() else None
        return {
            "path": apk_path or certified.get("path"),
            "sha256": certified["sha256"],
            "size": certified["size"],
            "signing": signing_identity(apk) if apk.is_file() else {
                "state": certified.get("signingState", "UNKNOWN"),
                "verified": certified.get("signature_verified") == 1,
                "certificateDn": certified.get("signerDn") or None,
                "certificateSha256": None,
                "verifier": "apksigner",
            },
            "source": "gate receipt apkSummary (the certified build)",
            "receiptBound": receipt_path is not None,
        }
    elif apk.is_file():
        # Provisional: no certified receipt — hash from disk, no PASS claim.
        return {
            "path": apk.relative_to(REPO).as_posix(),
            "sha256": sha256(apk),
            "size": apk.stat().st_size,
            "signing": signing_identity(apk),
            "source": "APK on disk (provisional — no gate receipt bound)",
            "receiptBound": False,
        }
    else:
        return {"path": None, "reason": "no APK on disk — run assembleRelease first", "receiptBound": False}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--allow-empty", action="store_true", dest="allow_empty",
                    help="permit --check to pass when no APK/receipt is bound "
                         "(for bootstrap trees before the first build)")
    ap.add_argument("--apk", default=None, help="explicit APK path (default: pick the built release APK)")
    ap.add_argument("--provisional", action="store_true",
                    help="provisional mode: bind to HEAD + APK bytes only, no gate "
                         "receipt required, no PASS claim. Cannot enter verified upload.")
    ap.add_argument("--receipt", type=Path, default=None,
                    help="explicit gate receipt path (required for finalized mode)")
    ap.add_argument("--validate-artifacts", action="store_true",
                    help="validate all three APK variants against per-run receipts "
                         "(Patch D). Requires --receipt (full Gate receipt) or "
                         "--apk-receipt (APK-only, before the Gate receipt exists).")
    ap.add_argument("--release-apk", default=None,
                    help="explicit release APK path (used with --validate-artifacts)")
    ap.add_argument("--repo", default=None,
                    help="repo root to validate against (default: this script's repo)")
    ap.add_argument("--output-dir", type=Path, default=None,
                    help="Directory for generated run manifests (default: repo root)")
    ap.add_argument("--apk-receipt", type=Path, default=None,
                    help="Release APK receipt used to bind same-run APK receipts "
                         "(APK-only validation; no Gate receipt needed)")
    args = ap.parse_args()

    props = read_version_properties()

    # D1.1: manifest output directory. Provisional/finalized run manifests are
    # isolated to the run-scoped artifact directory; the repository-root
    # manifests are committed evidence and must not be overwritten by a run.
    output_dir = args.output_dir.resolve() if args.output_dir is not None else REPO
    release_manifest_out = output_dir / "RELEASE_MANIFEST.json"
    internal_qa_manifest_out = output_dir / INTERNAL_QA_MANIFEST

    if args.provisional and args.output_dir is None:
        raise SystemExit("--provisional requires an isolated --output-dir")
    if args.provisional and output_dir == REPO.resolve():
        raise SystemExit("provisional manifests must not overwrite repository manifests")
    # D1.2: provisional never reads any Gate receipt.
    if args.provisional and args.receipt is not None:
        raise SystemExit("--provisional and --receipt are mutually exclusive")

    # D2.1: APK-only validation path. Runs before any Gate receipt resolution or
    # manifest generation and never calls validate_receipt()/build_apk_entry().
    if args.apk_receipt is not None:
        if (not args.validate_artifacts or args.receipt is not None
                or args.provisional or args.check):
            raise SystemExit(
                "--apk-receipt requires --validate-artifacts "
                "and cannot be combined with manifest modes"
            )
        repo = Path(args.repo).resolve() if args.repo else REPO
        if repo != REPO.resolve():
            raise SystemExit("--repo must identify the current script repository")
        apk_receipt_path = args.apk_receipt.resolve()
        if not apk_receipt_path.is_file():
            raise SystemExit(f"APK receipt not found: {apk_receipt_path}")
        if not re.fullmatch(r"apk-receipt-release-\d{8}-\d{6}\.json", apk_receipt_path.name):
            raise SystemExit("Expected release APK receipt filename")
        try:
            apk_receipt_data = json.loads(apk_receipt_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise SystemExit(f"APK receipt {apk_receipt_path} unreadable or invalid JSON: {exc}")
        release_apk_path = (
            Path(args.release_apk)
            if args.release_apk
            else repo / APK_VARIANTS[2]["apk_rel"]
        )
        result = validate_artifacts(apk_receipt_path, apk_receipt_data, release_apk_path, repo)
        print(json.dumps(result, ensure_ascii=False))
        return 0

    if (args.validate_artifacts and args.receipt is None
            and args.apk_receipt is None):
        raise SystemExit("--validate-artifacts requires --receipt or --apk-receipt")

    if args.apk:
        apk = Path(args.apk)
    else:
        candidates = [
            REPO / "app/build/outputs/apk/release/app-release.apk",
            REPO / "app/build/outputs/apk/release/app-release-unsigned.apk",
        ]
        apk = next((c for c in candidates if c.is_file()), candidates[-1])

    head = git("rev-parse", "HEAD")
    run_dir = os.environ.get("CI_LOCAL_ARTIFACT_DIR")

    # Receipt binding rules (T03-D / CI-F01 / CI-F05):
    #   - --receipt given → use it explicitly (finalized mode).
    #   - CI_LOCAL_ARTIFACT_DIR set → prefer run-scoped receipt, NO fallback to history.
    #   - Neither → provisional mode (--provisional required), no receipt.
    receipt_path: Path | None = None
    receipt_data = None
    if not args.provisional:
        if args.receipt is not None:
            receipt_path = args.receipt if args.receipt.is_file() else None
            if receipt_path is None:
                raise SystemExit(f"--receipt {args.receipt} not found")
        elif args.check and run_dir:
            # --check keeps the run-scoped resolution contract; finalized
            # emission (and --validate-artifacts) must name an explicit --receipt.
            run_receipts = sorted(Path(run_dir).glob("ci-receipt-*.json"))
            receipt_path = run_receipts[-1] if run_receipts else None
    # else: provisional never reads any Gate receipt (D1.2)

    if receipt_path:
        try:
            receipt_data = json.loads(receipt_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise SystemExit(f"receipt {receipt_path} unreadable or invalid JSON: {exc}")

    # Finalized mode: receipt present and not --provisional → fail-closed validation.
    if receipt_path and not args.provisional:
        validate_receipt(receipt_data, head, git("rev-parse", "HEAD^{tree}"))
        build_sha = receipt_data.get("sourceSha") or head
        manifest_source_commit = build_sha
    else:
        # Provisional mode: HEAD only, no receipt claim.
        if not args.provisional:
            raise SystemExit("no gate receipt bound and --provisional not set — refusing to emit "
                             "a manifest without a certified receipt")
        build_sha = head
        manifest_source_commit = head

    manifest: dict = {
        "schemaVersion": 1,
        "product": props.get("PRODUCT_NAME", "SpektraShot"),
        "versionName": props.get("VERSION_NAME"),
        "versionCode": int(props.get("VERSION_CODE", "0")),
        "channel": props.get("VERSION_CHANNEL"),
        "applicationId": "com.spektrashoot.app",
        "mode": "finalized" if receipt_path and not args.provisional else "provisional",
        # `source.commit` is the commit the ARTIFACT was built from. In finalized
        # mode it comes from the validated receipt.sourceSha; in provisional mode
        # it is HEAD. Recording HEAD in finalized mode would make the manifest
        # self-invalidating on later commits; HEAD here is manifestGeneratedAtCommit.
        "source": {
            "commit": manifest_source_commit,
            "branch": git("rev-parse", "--abbrev-ref", "HEAD"),
            "manifestGeneratedAtCommit": head,
            # F4: exclude per-run regenerated files, NOT the whole ci-local
            # directory.
            #
            # RECEIPT_OF_RECORD.json must be excluded too. ci-local.sh rewrites it
            # on every green run, so `dirty` was always true and carried no
            # information. Tampering is covered by the receipt binding and SHA256SUMS.
            "dirty": bool(git("status", "--porcelain", "--", ".",
                                  ":!.agent-state/artifacts/ci-local/ci-receipt-*",
                                  ":!.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json",
                                  ":!.agent-state/artifacts/ci-local/gate-results-*",
                                  ":!.agent-state/artifacts/ci-local/jvm-summary-*",
                                  ":!.agent-state/artifacts/ci-local/native-summary-*",
                                  ":!.agent-state/artifacts/ci-local/apk-receipt-*",
                                  ":!.agent-state/logs",
                                  ":!RELEASE_MANIFEST.json",
                                  ":!INTERNAL_QA_MANIFEST.json")),
        },
        "apk": build_apk_entry(apk, receipt_data, head, receipt_path),
        "gateReceipt": None,
        "externalGates": {
            "githubActions": "BLOCKED_BILLING",
            "device": "DEVICE_PENDING",
            "independentReview": "SELF_REVIEW_ONLY",
            "productionSigning": "SIGNING_PENDING",
        },
    }

    if receipt_path and not args.provisional:
        try:
            data = json.loads(receipt_path.read_text(encoding="utf-8"))
            try:
                rec_path_str = receipt_path.relative_to(REPO).as_posix()
            except ValueError:
                rec_path_str = str(receipt_path)
            manifest["gateReceipt"] = {
                "path": rec_path_str,
                "exitCode": data.get("exitCode"),
                "sourceSha": data.get("sourceSha"),
                "jvmTests": (data.get("jvmSummary") or {}).get("totalTests"),
                "jvmFailures": (data.get("jvmSummary") or {}).get("totalFailures"),
            }
        except (json.JSONDecodeError, OSError) as exc:
            manifest["gateReceipt"] = {"path": str(receipt_path), "error": str(exc)}

    text = json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"

    if args.check:
        if not release_manifest_out.is_file():
            print(f"MISSING {release_manifest_out}")
            return 1
        current = release_manifest_out.read_text(encoding="utf-8")

        def durable(doc: dict) -> dict:
            """The claims that must not drift.

            `manifestGeneratedAtCommit` describes the moment the file was written,
            not the artifact, so a later docs commit legitimately changes it.
            Comparing it would mark the manifest stale on every commit and make
            --check useless — it would never be able to report OK.

            `dirty` is NOT excluded. F3: popping it meant a hand-edited
            `dirty:false` — or deleting the key entirely, since popping a missing
            key is a no-op on both sides — passed --check silently. The field is a
            claim about how the artifact was built, so it is verified separately
            below rather than dropped from comparison.
            """
            clone = json.loads(json.dumps(doc))
            src = clone.get("source", {})
            src.pop("manifestGeneratedAtCommit", None)
            return clone

        # F6: an empty binding is not a satisfied binding. Without this, --check
        # returned OK on a tree with no APK and no receipt, i.e. "OK" could mean
        # "there is nothing to verify".
        if not args.allow_empty and manifest.get("apk", {}).get("path") is None:
            print("STALE    --check requires a bound APK; the manifest records none. "
                  "Run assembleRelease and regenerate, or pass --allow-empty.")
            return 1
        if not args.allow_empty and manifest.get("gateReceipt") is None:
            print("STALE    --check requires a gate receipt; the manifest cites none. "
                  "Run scripts/ci-local.sh and regenerate, or pass --allow-empty.")
            return 1

        if current == text:
            print(f"OK       RELEASE_MANIFEST.json matches HEAD {manifest['source']['commit'][:12]}")
            return 0
        try:
            old = json.loads(current)
        except json.JSONDecodeError:
            print("STALE    RELEASE_MANIFEST.json is not valid JSON")
            return 1

        if durable(old) == durable(manifest):
            print(f"OK       RELEASE_MANIFEST.json durable claims match "
                  f"(source {manifest['source']['commit'][:12]}); only the "
                  f"generation stamp differs")
            return 0

        print("STALE    RELEASE_MANIFEST.json durable claims disagree with the current tree")
        old_d, new_d = durable(old), durable(manifest)

        def walk(a, b, prefix=""):
            """Name the leaf that differs, not just the top-level section.

            Reporting "differs: source" while both sides show the same
            source.commit is actively misleading — it sends the reader to the
            wrong field.
            """
            if isinstance(a, dict) and isinstance(b, dict):
                for k in sorted(set(a) | set(b)):
                    yield from walk(a.get(k), b.get(k), f"{prefix}.{k}" if prefix else k)
            elif isinstance(a, list) and isinstance(b, list):
                if len(a) != len(b):
                    yield f"{prefix} (length {len(a)} vs {len(b)})"
                else:
                    for i, (x, y) in enumerate(zip(a, b)):
                        yield from walk(x, y, f"{prefix}[{i}]")
            elif a != b:
                yield f"{prefix}: {a!r} -> {b!r}"

        for line in walk(old_d, new_d):
            print(f"  differs: {line}")
        return 1

    # Patch D: --validate-artifacts validates all three APK variants against
    # per-run receipts BEFORE writing any manifest. Fail-closed: any mismatch
    # exits non-zero without writing.
    if args.validate_artifacts:
        release_apk_path = Path(args.release_apk) if args.release_apk else apk
        repo_root = Path(args.repo).resolve() if args.repo else REPO
        va = validate_artifacts(receipt_path, receipt_data, release_apk_path, repo_root)
        print(json.dumps(va, indent=2))
        raise SystemExit(0)

    release_manifest_out.parent.mkdir(parents=True, exist_ok=True)
    release_manifest_out.write_text(text, encoding="utf-8", newline="\n")
    print(f"WROTE    {release_manifest_out}  source={manifest['source']['commit'][:12]}  "
          f"apk={manifest['apk'].get('sha256', 'none')}")

    # Internal QA APK: installable, debug-signed, distinct applicationId. Written as
    # a SEPARATE manifest so it can never be mistaken for the customer release
    # candidate — the two artifacts carry different signing identities.
    iqa = REPO / INTERNAL_QA_APK
    if iqa.is_file():
        iqa_signing = signing_identity(iqa)
        iqa_manifest = {
            "schemaVersion": 1,
            "product": props.get("PRODUCT_NAME", "SpektraShot"),
            "versionName": props.get("VERSION_NAME"),
            "versionCode": int(props.get("VERSION_CODE", "0")),
            "channel": props.get("VERSION_CHANNEL"),
            "artifactClass": "INTERNAL_TEST_ONLY",
            "distribution": "Internal QA only - NOT a customer release",
            "applicationId": "com.spektrashoot.app.internalqa",
            "apk": {
                "path": INTERNAL_QA_APK,
                "sha256": sha256(iqa),
                "size": iqa.stat().st_size,
                "signing": iqa_signing,
            },
            "source": manifest["source"],
        }
        internal_qa_manifest_out.parent.mkdir(parents=True, exist_ok=True)
        internal_qa_manifest_out.write_text(
            json.dumps(iqa_manifest, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"WROTE    {internal_qa_manifest_out}  sha256={iqa_manifest['apk']['sha256'][:12]}  "
              f"signing={iqa_signing['state']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
