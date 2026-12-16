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


def validate_receipt(receipt_data: dict, head: str) -> None:
    """Fail-closed receipt validation. Raises SystemExit on any problem."""
    exit_code = receipt_data.get("exitCode")
    if exit_code is None or exit_code != 0:
        raise SystemExit(f"receipt exitCode={exit_code!r} is not 0 — receipt not green")
    source_sha = receipt_data.get("sourceSha")
    if not source_sha or source_sha != head:
        raise SystemExit(f"receipt sourceSha={source_sha!r} != HEAD={head}")
    gates = receipt_data.get("gateResults") or receipt_data.get("gates") or []
    gate_statuses = {g.get("gate") for g in gates if isinstance(g, dict)}
    missing = [g for g in SEVEN_GATES if g not in gate_statuses]
    if missing:
        raise SystemExit(f"receipt incomplete — missing gates: {missing}")
    # Every executed gate must be PASS (or PASS_UNSIGNED for apk receipt)
    for g in gates:
        if isinstance(g, dict) and g.get("status") not in ("PASS", "PASS_UNSIGNED"):
            raise SystemExit(f"receipt gate {g.get('gate')} status={g.get('status')} not PASS")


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
        return {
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
    args = ap.parse_args()

    props = read_version_properties()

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
    if args.receipt is not None:
        receipt_path = args.receipt if args.receipt.is_file() else None
        if receipt_path is None:
            raise SystemExit(f"--receipt {args.receipt} not found")
    elif run_dir:
        run_receipts = sorted(Path(run_dir).glob("ci-receipt-*.json"))
        receipt_path = run_receipts[-1] if run_receipts else None
    # else: no receipt source → provisional

    receipt_data = None
    if receipt_path:
        try:
            receipt_data = json.loads(receipt_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise SystemExit(f"receipt {receipt_path} unreadable or invalid JSON: {exc}")

    # Finalized mode: receipt present and not --provisional → fail-closed validation.
    if receipt_path and not args.provisional:
        validate_receipt(receipt_data, head)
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

    if receipt_path:
        try:
            data = json.loads(receipt_path.read_text(encoding="utf-8"))
            manifest["gateReceipt"] = {
                "path": receipt_path.relative_to(REPO).as_posix(),
                "exitCode": data.get("exitCode"),
                "sourceSha": data.get("sourceSha"),
                "jvmTests": (data.get("jvmSummary") or {}).get("totalTests"),
                "jvmFailures": (data.get("jvmSummary") or {}).get("totalFailures"),
            }
        except (json.JSONDecodeError, OSError) as exc:
            manifest["gateReceipt"] = {"path": str(receipt_path), "error": str(exc)}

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
        (REPO / INTERNAL_QA_MANIFEST).write_text(
            json.dumps(iqa_manifest, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"WROTE    {INTERNAL_QA_MANIFEST}  sha256={iqa_manifest['apk']['sha256'][:12]}  "
              f"signing={iqa_signing['state']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
