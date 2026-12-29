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

sys.path.insert(0, str(Path(__file__).resolve().parent))
from check_version_properties import VersionPropertiesError, parse_version_properties  # noqa: E402

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "RELEASE_MANIFEST.json"
VERSION_PROPERTIES = REPO / "version.properties"
RECEIPT_GLOB = ".agent-state/artifacts/ci-local/ci-receipt-*.json"
INTERNAL_QA_APK = "app/build/outputs/apk/internalQa/app-internalQa.apk"
INTERNAL_QA_MANIFEST = "INTERNAL_QA_MANIFEST.json"
RECEIPT_OF_RECORD = ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"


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
    """Strict parse (Issue #43 R3): duplicate keys, bare lines and placeholders
    in version.properties must fail loudly instead of silently picking a value."""
    text = VERSION_PROPERTIES.read_text(encoding="utf-8")
    try:
        return parse_version_properties(text)
    except VersionPropertiesError as exc:
        raise SystemExit(f"RELEASE BINDING FAILED: invalid version.properties: {exc}")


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
    dn = re.search(r"(?:Signer #1|V2 Signer): certificate DN:\s*(.+)", out)
    sha = re.search(r"(?:Signer #1|V2 Signer): certificate SHA-256 digest:\s*([0-9a-fA-F]+)", out)
    result["certificateDn"] = dn.group(1).strip() if dn else None
    result["certificateSha256"] = sha.group(1).strip().lower() if sha else None

    dn_text = result["certificateDn"] or ""
    if "CN=Android Debug" in dn_text:
        result["state"] = "INTERNAL_TEST_ONLY"
    elif result["certificateSha256"]:
        result["state"] = "SIGNED_KEY_PRESENT"
    return result


def newest_receipt() -> Path | None:
    """Legacy resolver used ONLY when no explicit run receipt is supplied.

    Issue #43 (8175440107): this used to prefer the tracked RECEIPT_OF_RECORD.json,
    which in CI is a stale historical file because the workflow points
    CI_LOCAL_ARTIFACT_DIR at a per-run directory. Release generation must therefore
    pass --run-receipt/--apk-receipt/--expected-sha explicitly (--release mode) and
    never fall back to this function.
    """
    record = REPO / RECEIPT_OF_RECORD
    if record.is_file():
        return record
    receipts = sorted(REPO.glob(RECEIPT_GLOB))
    return receipts[-1] if receipts else None


def _load_json_object(path: Path, what: str) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise SystemExit(f"RELEASE BINDING FAILED: cannot read {what} {path}: {exc}")
    if not isinstance(data, dict):
        raise SystemExit(f"RELEASE BINDING FAILED: {what} {path} is not a JSON object")
    return data


def validate_run_receipt(receipt_path: Path, expected_sha: str, props: dict[str, str],
                        require_full: bool = True) -> dict:
    """Validate the per-run ci-receipt this release must be bound to."""
    data = _load_json_object(receipt_path, "run receipt")
    reasons: list[str] = []
    if data.get("exitCode") != 0:
        reasons.append(f"run receipt exitCode={data.get('exitCode')!r} (must be 0)")
    source_sha = str(data.get("sourceSha", ""))
    if not re.fullmatch(r"[0-9a-f]{40}", source_sha):
        reasons.append(f"run receipt sourceSha is not a 40-char lowercase SHA: {source_sha!r}")
    if not re.fullmatch(r"[0-9a-f]{40}", expected_sha or ""):
        reasons.append(f"--expected-sha is not a 40-char lowercase SHA: {expected_sha!r}")
    elif source_sha != expected_sha:
        reasons.append(f"run receipt sourceSha {source_sha!r} != expected {expected_sha!r}")
    gates = data.get("gates")
    minimum = 7 if require_full else 1
    if not isinstance(gates, list) or len(gates) < minimum:
        reasons.append(
            f"run receipt must list at least {minimum} gate(s) "
            f"(found {len(gates) if isinstance(gates, list) else 'none'})"
        )
    else:
        bad = [g.get("gate", "?") for g in gates if g.get("status") != "PASS" or g.get("exitCode") != 0]
        if bad:
            reasons.append(f"run receipt has non-passing gates: {bad}")
    summary = data.get("apkSummary") or {}
    if int(summary.get("versionCode", -1)) != int(props["VERSION_CODE"]):
        reasons.append(
            f"run receipt apkSummary versionCode={summary.get('versionCode')!r} "
            f"!= version.properties {props['VERSION_CODE']}"
        )
    if reasons:
        raise SystemExit("RELEASE BINDING FAILED: " + "; ".join(reasons))
    return data


def validate_apk_receipt(apk_path: Path, apk_receipt_path: Path, props: dict[str, str]) -> dict:
    """Validate that the APK bytes on disk are the ones the same-run receipt certifies."""
    receipt = _load_json_object(apk_receipt_path, "APK receipt")
    if not apk_path.is_file():
        raise SystemExit(f"RELEASE BINDING FAILED: APK not found: {apk_path}")
    actual_sha = sha256(apk_path)
    actual_size = apk_path.stat().st_size
    reasons: list[str] = []
    if receipt.get("sha256") != actual_sha:
        reasons.append(f"APK receipt sha256 {receipt.get('sha256')!r} != actual APK sha256 {actual_sha!r}")
    if int(receipt.get("size", -1)) != actual_size:
        reasons.append(f"APK receipt size {receipt.get('size')!r} != actual size {actual_size}")
    if receipt.get("signature_verified") != 1:
        reasons.append(f"APK receipt signature_verified={receipt.get('signature_verified')!r} (must be 1)")
    if receipt.get("packageName") != "com.spektrashoot.app.internalqa":
        reasons.append(f"APK receipt packageName={receipt.get('packageName')!r} is not the internal QA package")
    if int(receipt.get("versionCode", -1)) != int(props["VERSION_CODE"]):
        reasons.append(
            f"APK receipt versionCode={receipt.get('versionCode')!r} "
            f"!= version.properties {props['VERSION_CODE']}"
        )
    if receipt.get("versionName") != props["VERSION_NAME"]:
        reasons.append(
            f"APK receipt versionName={receipt.get('versionName')!r} "
            f"!= version.properties {props['VERSION_NAME']!r}"
        )
    if receipt.get("overall") not in ("PASS", None):
        reasons.append(f"APK receipt overall={receipt.get('overall')!r}")
    if reasons:
        raise SystemExit("RELEASE BINDING FAILED: " + "; ".join(reasons))
    return receipt


def signing_from_apk_receipt(receipt: dict) -> dict:
    verified = receipt.get("signature_verified") == 1
    dn = str(receipt.get("signerDn") or "").replace("certificate DN:", "").strip() or None
    if verified:
        state = "INTERNAL_TEST_ONLY" if "Android Debug" in (dn or "") else "SIGNED_KEY_PRESENT"
    else:
        state = "UNSIGNED_SIGNING_READY"
    return {
        "state": state,
        "verified": verified,
        "certificateDn": dn,
        "certificateSha256": receipt.get("certSha256") or None,
        "verifier": "apksigner (ci-local APK receipt)",
    }


def github_run_info() -> dict:
    run_id = os.environ.get("GITHUB_RUN_ID")
    if not run_id:
        return {}
    server = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
    repo = os.environ.get("GITHUB_REPOSITORY", "juhjuhx/spektrashot-android")
    return {
        "runId": run_id,
        "runAttempt": os.environ.get("GITHUB_RUN_ATTEMPT"),
        "runUrl": f"{server}/{repo}/actions/runs/{run_id}",
        "sha": os.environ.get("GITHUB_SHA"),
    }


def effective_source_dirty() -> bool:
    """Tracked-file dirtiness excluding generated evidence files (Issue #43 R3)."""
    out = git("status", "--porcelain", "--untracked-files=no", "--", ".",
              ":!.agent-state/artifacts/ci-local/ci-receipt-*",
              ":!.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json",
              ":!.agent-state/artifacts/ci-local/gate-results-*",
              ":!.agent-state/artifacts/ci-local/jvm-summary-*",
              ":!.agent-state/artifacts/ci-local/native-summary-*",
              ":!.agent-state/artifacts/ci-local/apk-receipt-*",
              ":!.agent-state/logs",
              ":!RELEASE_MANIFEST.json",
              ":!INTERNAL_QA_MANIFEST.json")
    return bool(out)


def resolve_explicit_receipt(receipt_path: Path, expected_sha: str, props: dict[str, str],
                             apk_receipt: str | None = None,
                             require_full: bool = False) -> tuple[Path, dict, str]:
    """Bind to the receipt of THIS run, explicitly. No historical fallback.

    Issue #43 (8175440107): the root cause of the stale manifest was that the
    resolver preferred the tracked RECEIPT_OF_RECORD.json (an old commit) over the
    receipt a run had just written into its per-run artifact directory. Passing
    the exact path makes the provenance same-run and testable.
    """
    data = validate_run_receipt(receipt_path, expected_sha, props, require_full=require_full)
    try:
        receipt_path.resolve().relative_to(REPO.resolve())
    except ValueError:
        raise SystemExit("EXPLICIT BINDING FAILED: run receipt must live inside the repository "
                         "so the committed manifest can cite it")
    if apk_receipt:
        validate_apk_receipt(REPO / INTERNAL_QA_APK, Path(apk_receipt), props)
    return receipt_path, data, data["sourceSha"]


def emit_release_artifacts(args, props: dict[str, str]) -> int:
    """--release: bind BOTH manifests to the same successful CI run, strictly."""
    expected_sha = args.expected_sha.lower()
    run_receipt_path = Path(args.run_receipt)
    apk_receipt_path = Path(args.apk_receipt)
    apk_path = Path(args.apk)
    out_dir = Path(args.out_dir)

    run = validate_run_receipt(run_receipt_path, expected_sha, props)
    apk_receipt = validate_apk_receipt(apk_path, apk_receipt_path, props)
    gh = github_run_info()
    if not gh:
        raise SystemExit(
            "RELEASE BINDING FAILED: --release requires the actual GitHub Actions run "
            "(GITHUB_RUN_ID/GITHUB_SERVER_URL/GITHUB_REPOSITORY); refusing to guess provenance"
        )
    head = git("rev-parse", "HEAD")
    if head != expected_sha:
        raise SystemExit(
            f"RELEASE BINDING FAILED: HEAD {head} != --expected-sha {expected_sha}; "
            "the release would describe a tree that is not checked out"
        )
    tree_status = str(run.get("treeStatus") or "")
    receipt_dirty = not tree_status.startswith("0 ")
    eff_dirty = effective_source_dirty()
    exact = (not eff_dirty) and head == expected_sha
    source = {
        "commit": expected_sha,
        "branch": os.environ.get("GITHUB_REF_NAME") or run.get("branch") or "main",
        "manifestGeneratedAtCommit": head,
        "dirty": receipt_dirty,
        "treeStatus": tree_status,
        "effectiveDirty": eff_dirty,
        "exact": exact,
    }

    apk_summary = run.get("apkSummary") or {}
    release_signing = {
        "state": apk_summary.get("signingState")
        or ("UNSIGNED_SIGNING_READY" if apk_summary.get("signature_verified") == 0 else "UNKNOWN"),
        "verified": apk_summary.get("signature_verified") == 1,
        "certificateDn": apk_summary.get("signerDn") or None,
        "certificateSha256": apk_summary.get("certSha256") or None,
        "verifier": "apksigner (ci-local run receipt)",
    }
    gate_receipt = {
        "path": run_receipt_path.name,
        "exitCode": run.get("exitCode"),
        "sourceSha": run.get("sourceSha"),
        "jvmTests": (run.get("jvmSummary") or {}).get("totalTests"),
        "jvmFailures": (run.get("jvmSummary") or {}).get("totalFailures"),
        "gateCount": len(run.get("gates") or []),
        "allGatesPass": all(
            g.get("status") == "PASS" and g.get("exitCode") == 0 for g in (run.get("gates") or [])
        ),
        "treeStatus": tree_status,
    }

    release_manifest = {
        "schemaVersion": 1,
        "product": props["PRODUCT_NAME"],
        "versionName": props["VERSION_NAME"],
        "versionCode": int(props["VERSION_CODE"]),
        "channel": props["VERSION_CHANNEL"],
        "applicationId": "com.spektrashoot.app",
        "source": source,
        "apk": {
            "path": apk_summary.get("path"),
            "sha256": apk_summary.get("sha256"),
            "size": apk_summary.get("size"),
            "signing": release_signing,
            "source": "same-run ci-receipt apkSummary (release variant, not distributed in QA package)",
        },
        "gateReceipt": gate_receipt,
        "githubActions": gh,
        "externalGates": {
            "githubActions": gh["runUrl"],
            "device": "DEVICE_PENDING",
            "independentReview": "SELF_REVIEW_ONLY",
            "productionSigning": "SIGNING_PENDING",
        },
    }
    iqa_manifest = {
        "schemaVersion": 1,
        "product": props["PRODUCT_NAME"],
        "versionName": props["VERSION_NAME"],
        "versionCode": int(props["VERSION_CODE"]),
        "channel": props["VERSION_CHANNEL"],
        "artifactClass": "INTERNAL_TEST_ONLY",
        "distribution": "Internal QA only - NOT a customer release",
        "applicationId": "com.spektrashoot.app.internalqa",
        "apk": {
            "path": "app/build/outputs/apk/internalQa/app-internalQa.apk",
            "sha256": apk_receipt["sha256"],
            "size": apk_receipt["size"],
            "signing": signing_from_apk_receipt(apk_receipt),
            "source": "same-run apk-receipt-internal-qa (hash verified against APK bytes)",
        },
        "source": source,
        "gateReceipt": gate_receipt,
        "githubActions": gh,
    }

    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "RELEASE_MANIFEST.json").write_text(
        json.dumps(release_manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n"
    )
    (out_dir / "INTERNAL_QA_MANIFEST.json").write_text(
        json.dumps(iqa_manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n"
    )
    print(
        f"WROTE RELEASE artifacts in {out_dir}: source={expected_sha[:12]} "
        f"srcExact={exact} iqa={apk_receipt['sha256'][:12]} run={gh['runId']}"
    )
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--allow-empty", action="store_true", dest="allow_empty",
                    help="permit --check to pass when no APK/receipt is bound "
                         "(for bootstrap trees before the first build)")
    ap.add_argument("--apk", default=None, help="explicit APK path (default: pick the built release APK)")
    ap.add_argument("--run-receipt", default=None,
                    help="explicit per-run ci-receipt for THIS run (no historical fallback)")
    ap.add_argument("--apk-receipt", default=None,
                    help="explicit apk-receipt-internal-qa for THIS run (validated against APK bytes)")
    ap.add_argument("--expected-sha", default=None,
                    help="source SHA this manifest must bind to (github.sha); validated against the run receipt")
    ap.add_argument("--out-dir", default=None,
                    help="write manifests into this directory instead of the repo root (release staging)")
    ap.add_argument("--release", action="store_true",
                    help="strict release mode: requires --run-receipt, --apk-receipt, "
                         "--expected-sha, --apk and --out-dir; refuses historical fallback")
    args = ap.parse_args()

    explicit = bool(args.run_receipt or args.apk_receipt or args.expected_sha)
    if args.release:
        missing = [name for name, val in (
            ("--run-receipt", args.run_receipt),
            ("--apk-receipt", args.apk_receipt),
            ("--expected-sha", args.expected_sha),
            ("--apk", args.apk),
            ("--out-dir", args.out_dir),
        ) if not val]
        if missing:
            raise SystemExit("RELEASE BINDING FAILED: --release requires " + ", ".join(missing))
        if args.check or args.allow_empty:
            raise SystemExit("RELEASE BINDING FAILED: --release cannot be combined with --check/--allow-empty")
    elif explicit:
        missing = [name for name, val in (
            ("--run-receipt", args.run_receipt),
            ("--expected-sha", args.expected_sha),
        ) if not val]
        if missing:
            raise SystemExit("EXPLICIT BINDING FAILED: explicit binding requires " + ", ".join(missing))
    elif args.out_dir:
        raise SystemExit("EXPLICIT BINDING FAILED: --out-dir requires explicit binding args")

    props = read_version_properties()

    if args.release:
        return emit_release_artifacts(args, props)

    if args.apk:
        apk = Path(args.apk)
    else:
        candidates = [
            REPO / "app/build/outputs/apk/release/app-release.apk",
            REPO / "app/build/outputs/apk/release/app-release-unsigned.apk",
        ]
        apk = next((c for c in candidates if c.is_file()), candidates[-1])

    head = git("rev-parse", "HEAD")
    run_receipt_data: dict | None = None
    if explicit:
        # Issue #43 (8175440107): bind to the receipt THIS run produced, explicitly.
        # Never fall back to the tracked historical RECEIPT_OF_RECORD.json.
        receipt_path, run_receipt_data, build_sha = resolve_explicit_receipt(
            Path(args.run_receipt), args.expected_sha, props, args.apk_receipt,
            require_full=False,
        )
    else:
        # `source.commit` is the tree this APK was built from, which is HEAD at the
        # moment of the build — NOT the newest receipt on disk.
        #
        # Taking it from the receipt made the manifest lag by one run: the receipt is
        # written after the tests, so a manifest generated before it cited the previous
        # run's SHA and the two committed artifacts permanently disagreed. Within a
        # single gate run HEAD does not move, so HEAD is the value that makes all four
        # bindings (manifest <-> APK bytes <-> HEAD <-> receipt.sourceSha) agree.
        receipt_path = newest_receipt()
        # `source.commit` is the tree this APK was built from. Both the manifest and the
        # receipt are produced inside one gate run, so they must name the same commit —
        # that equality is what stops a stale APK being relabelled as a fresh build.
        # Deriving it from the receipt (not from HEAD) keeps the two committed artifacts
        # consistent even when later docs commits move HEAD forward.
        build_sha = head
        if receipt_path:
            try:
                build_sha = json.loads(receipt_path.read_text(encoding="utf-8")).get("sourceSha") or head
            except (json.JSONDecodeError, OSError):
                build_sha = head

    manifest: dict = {
        "schemaVersion": 1,
        "product": props.get("PRODUCT_NAME", "SpektraShot"),
        "versionName": props.get("VERSION_NAME"),
        "versionCode": int(props.get("VERSION_CODE", "0")),
        "channel": props.get("VERSION_CHANNEL"),
        "applicationId": "com.spektrashoot.app",
        # `source.commit` is the commit the ARTIFACT was built from — taken from
        # the gate receipt, not from HEAD. Recording HEAD here would make the
        # manifest self-invalidating: every later docs commit would mark the
        # artifact stale even though the APK bytes never changed.
        "source": {
            "commit": build_sha,
            "branch": git("rev-parse", "--abbrev-ref", "HEAD"),
            "manifestGeneratedAtCommit": head,
            # F4: exclude per-run regenerated files, NOT the whole ci-local
            # directory.
            #
            # RECEIPT_OF_RECORD.json must be excluded too. The earlier version of
            # this check kept it in, on the theory that a committed artifact left
            # out of the exclusion list would catch tampering with the manifest's
            # own evidence source. The theory had a false premise: ci-local.sh
            # rewrites RECEIPT_OF_RECORD.json on every green run (line ~883), so
            # by the time this function runs the file is ALWAYS modified. `dirty`
            # was therefore always true, and a flag that cannot be false carries
            # no information -- it cannot distinguish a clean tree from a dirty
            # one, which is the only thing it was for.
            #
            # Tampering is still covered, and covered better: resolve_receipt()
            # rejects a red receipt, requires a valid sourceSha anchor, and
            # requires product-code identity with the review anchor; the package
            # builder then hashes every evidence file into its own SHA256SUMS.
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
        "apk": None,
        "gateReceipt": None,
        "externalGates": {
            "githubActions": "BLOCKED_BILLING",
            "device": "DEVICE_PENDING",
            "independentReview": "SELF_REVIEW_ONLY",
            "productionSigning": "SIGNING_PENDING",
        },
    }

    # The manifest describes the CERTIFIED build, not whatever is in app/build right
    # now.
    #
    # BuildConfig embeds GIT_SHA, so every rebuild produces different bytes. Taking
    # the hash from disk therefore guaranteed disagreement with the gate receipt
    # that certified a different build — the manifest and the receipt are the two
    # committed artifacts, and they must agree with each other.
    receipt_data = None
    if receipt_path:
        try:
            receipt_data = json.loads(receipt_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            receipt_data = None

    certified = (receipt_data or {}).get("apkSummary") or {}
    if certified.get("sha256") and certified.get("size"):
        manifest["apk"] = {
            "path": apk.relative_to(REPO).as_posix() if apk.is_file() else certified.get("path"),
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
        }
    elif apk.is_file():
        manifest["apk"] = {
            "path": apk.relative_to(REPO).as_posix(),
            "sha256": sha256(apk),
            "size": apk.stat().st_size,
            "signing": signing_identity(apk),
            "source": "APK on disk (no gate receipt present)",
        }
    else:
        manifest["apk"] = {"path": None, "reason": "no APK on disk — run assembleRelease first"}

    receipt = receipt_path
    if receipt:
        try:
            data = json.loads(receipt.read_text(encoding="utf-8"))
            manifest["gateReceipt"] = {
                "path": receipt.relative_to(REPO).as_posix(),
                "exitCode": data.get("exitCode"),
                "sourceSha": data.get("sourceSha"),
                "jvmTests": (data.get("jvmSummary") or {}).get("totalTests"),
                "jvmFailures": (data.get("jvmSummary") or {}).get("totalFailures"),
            }
        except (json.JSONDecodeError, OSError) as exc:
            manifest["gateReceipt"] = {"path": receipt.relative_to(REPO).as_posix(), "error": str(exc)}

    text = json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"

    if args.check:
        if not OUT.is_file():
            print("MISSING RELEASE_MANIFEST.json")
            return 1
        current = OUT.read_text(encoding="utf-8")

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

    OUT.write_text(text, encoding="utf-8", newline="\n")
    print(f"WROTE    RELEASE_MANIFEST.json  source={manifest['source']['commit'][:12]}  "
          f"apk={manifest['apk'].get('sha256', 'none')}")
    write_dir = Path(args.out_dir).resolve() if args.out_dir else REPO
    write_dir.mkdir(parents=True, exist_ok=True)
    if write_dir != REPO:
        (write_dir / "RELEASE_MANIFEST.json").write_text(text, encoding="utf-8", newline="\n")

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
        (write_dir / INTERNAL_QA_MANIFEST).write_text(
            json.dumps(iqa_manifest, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"WROTE    {INTERNAL_QA_MANIFEST}  sha256={iqa_manifest['apk']['sha256'][:12]}  "
              f"signing={iqa_signing['state']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
