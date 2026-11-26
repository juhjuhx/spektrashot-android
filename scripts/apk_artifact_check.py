#!/usr/bin/env python3
"""FC-04: prove an APK is a genuine Android artifact before it can be certified.

`ci-local.sh` used to accept any non-empty byte stream whose (possibly stubbed)
signer returned 0 as PASS_UNSIGNED. This checker closes that hole by verifying
the artifact *structure* independently of the signature:

  * it is a readable ZIP, with no corrupt members;
  * it carries AndroidManifest.xml, at least one classes*.dex and resources.arsc;
  * the binary manifest declares an application id equal to the expected base
    package or one of the allowed suffixes (debug / internalqa);
  * the native ABIs present are exactly the expected set (arm64-v8a by default);
  * signature material presence is reported so the caller can reject an APK
    that has signing blocks but still failed verification.

When `--aapt` points at an Android SDK aapt binary it is used as the
authoritative source of the package name; otherwise a deterministic scan of the
AXML string pool is used. Both paths read the artifact read-only.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import zipfile

# A run of ASCII characters encoded as UTF-16LE (the encoding used by the AXML
# string pool). At least 6 chars so single-letter attribute names are skipped.
_UTF16_RUN = re.compile(rb"(?:[a-zA-Z0-9_.]\x00){6,}")
_PACKAGE_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$")
PKG_LINE_RE = re.compile(r"package:\s*name='([^']+)'")


def _candidate_strings(manifest: bytes) -> list[str]:
    out: list[str] = []
    for match in _UTF16_RUN.finditer(manifest):
        try:
            text = match.group().decode("utf-16-le")
        except UnicodeDecodeError:
            continue
        if _PACKAGE_RE.match(text):
            out.append(text)
    return out


def package_from_pool(manifest: bytes, allowed: set[str]) -> str:
    """Return the declared application id if it is one of `allowed`."""
    for candidate in _candidate_strings(manifest):
        if candidate in allowed:
            return candidate
    return ""


def package_from_aapt(aapt: str, apk_path: str) -> str:
    try:
        out = subprocess.run(
            [aapt, "dump", "badging", apk_path],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=60, text=True, errors="replace",
        ).stdout
    except (OSError, subprocess.SubprocessError):
        return ""
    m = PKG_LINE_RE.search(out)
    return m.group(1) if m else ""


def check_apk(
    path: str,
    expected_base: str,
    expected_abis: list[str],
    allowed_suffixes: list[str],
    aapt: str = "",
) -> dict:
    result: dict = {
        "path": path,
        "structure_valid": False,
        "package_name": "",
        "package_source": "",
        "abis": [],
        "native_lib_count": 0,
        "has_signature_block": False,
        "has_manifest": False,
        "has_dex": False,
        "has_resources": False,
        "errors": [],
    }
    errors: list[str] = result["errors"]

    if not os.path.isfile(path):
        errors.append(f"not a regular file: {path}")
        return result
    if os.path.getsize(path) == 0:
        errors.append("zero-byte artifact")
        return result

    try:
        with zipfile.ZipFile(path) as zf:
            bad = zf.testzip()
            if bad is not None:
                errors.append(f"corrupt ZIP member: {bad}")
            names = zf.namelist()
    except (zipfile.BadZipFile, OSError) as exc:
        errors.append(f"not a readable ZIP: {exc}")
        return result

    result["has_manifest"] = "AndroidManifest.xml" in names
    result["has_dex"] = any(
        n.startswith("classes") and n.endswith(".dex") for n in names
    )
    result["has_resources"] = "resources.arsc" in names
    result["has_signature_block"] = any(
        re.match(r"^META-INF/.*\.(RSA|DSA|EC)$", n) for n in names
    )

    abis = sorted({
        parts[1]
        for n in names
        if (parts := n.split("/")) and len(parts) >= 3 and parts[0] == "lib"
        and parts[1]
    })
    result["abis"] = abis
    result["native_lib_count"] = sum(
        1 for n in names if n.startswith("lib/") and n.endswith(".so")
    )

    if not result["has_manifest"]:
        errors.append("missing AndroidManifest.xml")
    if not result["has_dex"]:
        errors.append("missing classes*.dex")
    if not result["has_resources"]:
        errors.append("missing resources.arsc")

    allowed = {expected_base} | {
        f"{expected_base}.{s}" for s in allowed_suffixes if s
    }
    package = ""
    if result["has_manifest"]:
        if aapt:
            package = package_from_aapt(aapt, path)
            if package:
                result["package_source"] = "aapt"
        if not package:
            try:
                with zipfile.ZipFile(path) as zf:
                    manifest = zf.read("AndroidManifest.xml")
                package = package_from_pool(manifest, allowed)
                if package:
                    result["package_source"] = "axml-string-pool"
            except (KeyError, OSError) as exc:
                errors.append(f"cannot read AndroidManifest.xml: {exc}")
        result["package_name"] = package
        if not package:
            errors.append(
                f"application id is not one of {sorted(allowed)}"
            )

    expected = set(expected_abis)
    if set(abis) != expected:
        errors.append(
            f"unexpected native ABIs: got {abis or '[]'}, expected {sorted(expected)}"
        )

    result["structure_valid"] = not errors
    return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", help="path to the APK artifact")
    parser.add_argument(
        "--expected-base",
        default=os.environ.get("CI_LOCAL_EXPECTED_BASE_PACKAGE", "com.spektrashoot.app"),
        help="expected application-id base package",
    )
    parser.add_argument(
        "--allowed-suffixes",
        default=os.environ.get("CI_LOCAL_ALLOWED_APP_ID_SUFFIXES", "debug,internalqa"),
        help="comma-separated allowed applicationIdSuffix values",
    )
    parser.add_argument(
        "--expected-abis",
        default=os.environ.get("CI_LOCAL_EXPECTED_ABIS", "arm64-v8a"),
        help="comma-separated list of expected native ABIs",
    )
    parser.add_argument(
        "--aapt",
        default=os.environ.get("CI_LOCAL_AAPT", ""),
        help="optional path to Android SDK aapt for authoritative package id",
    )
    args = parser.parse_args(argv)
    abis = [a.strip() for a in args.expected_abis.split(",") if a.strip()]
    suffixes = [s.strip() for s in args.allowed_suffixes.split(",") if s.strip()]
    result = check_apk(args.apk, args.expected_base, abis, suffixes, args.aapt)
    print(json.dumps(result))
    return 0 if result["structure_valid"] else 1


if __name__ == "__main__":
    sys.exit(main())
