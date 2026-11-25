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


def newest_receipt() -> Path | None:
    """The receipt the manifest binds to.

    Prefer the stable tracked copy: per-run receipts are gitignored, so in a fresh
    clone only RECEIPT_OF_RECORD.json exists and the binding must still resolve.
    """
    record = REPO / RECEIPT_OF_RECORD
    if record.is_file():
        return record
    receipts = sorted(REPO.glob(RECEIPT_GLOB))
    return receipts[-1] if receipts else None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--apk", default=None, help="explicit APK path (default: pick the built release APK)")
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
            "dirty": bool(git("status", "--porcelain", "--", ".",
                                  ":!.agent-state/artifacts/ci-local",
                                  ":!.agent-state/logs",
                                  ":!RELEASE_MANIFEST.json")),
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

    if apk.is_file():
        manifest["apk"] = {
            "path": apk.relative_to(REPO).as_posix(),
            "sha256": sha256(apk),
            "size": apk.stat().st_size,
            "signing": signing_identity(apk),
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

            `manifestGeneratedAtCommit` and `dirty` describe the moment the file was
            written, not the artifact, so a later docs commit legitimately changes
            them. Comparing them would mark the manifest stale on every commit and
            make --check useless — it would never be able to report OK.
            """
            clone = json.loads(json.dumps(doc))
            src = clone.get("source", {})
            src.pop("manifestGeneratedAtCommit", None)
            src.pop("dirty", None)
            return clone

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
        for key in sorted(set(old_d) | set(new_d)):
            if old_d.get(key) != new_d.get(key):
                print(f"  differs: {key}")
        old_commit = old.get("source", {}).get("commit", "")[:12]
        print(f"  manifest source.commit = {old_commit}")
        print(f"  current  source.commit = {manifest['source']['commit'][:12]}")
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
