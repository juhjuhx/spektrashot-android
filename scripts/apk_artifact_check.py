#!/usr/bin/env python3
"""RG-FC04-A/B: prove an APK is a genuine Android artifact and a known identity.

The previous FC-04 checker only proved that an APK *looked* like a ZIP with the
right member names and a UTF-16 package string somewhere in a buffer. The
independent review (RG-FC04-A/B) showed that is not enough:

  * a raw UTF-16 dump of a package name is not a parsed AndroidManifest;
  * placeholder classes.dex / resources.arsc / .so bytes pass name checks;
  * an aapt parse failure used to fall back to the weak string scan;
  * only META-INF/*.RSA (v1) was considered, so a v2/v3-only signature looked
    like a legitimate unsigned artifact;
  * signature verification accepted any certificate (only the DN was logged),
    and a missing verifier could fail open.

This version parses the binary AndroidManifest (AXML) as a real chunked format,
validates member magic bytes, detects v1 and v2/v3 signing material, and verifies
the signing certificate by SHA-256 fingerprint when a verifier and a pinned
fingerprint are supplied. Every ambiguous state fails closed.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import struct
import subprocess
import sys
import zipfile

PKG_LINE_RE = re.compile(r"package:\s*name='([^']+)'")
CERT_DIGEST_RE = re.compile(
    r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", re.IGNORECASE)
SIG_BLOCK_MAGIC = b"APK Sig Block 42"
DEX_MAGIC = b"dex\n"
ARSC_TYPE = 0x0002
ELF_MAGIC = b"\x7fELF"
ELF_CLASS_64 = 2
# e_machine values from the ELF ABI; the ABI slot name must match the binary.
ABI_ELF_MACHINE = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86": 3, "x86_64": 62}

RES_STRING_POOL_TYPE = 0x0001
RES_XML_START_ELEMENT_TYPE = 0x0102
RES_XML_END_ELEMENT_TYPE = 0x0103
TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10


# ---------------------------------------------------------------------------
# Binary AndroidManifest (AXML) parsing — no raw string-pool fallback.
# ---------------------------------------------------------------------------
def _u16(data: bytes, off: int) -> int:
    return struct.unpack_from("<H", data, off)[0]


def _u32(data: bytes, off: int) -> int:
    return struct.unpack_from("<I", data, off)[0]


def _decode_len8(data: bytes, off: int) -> tuple[int, int]:
    """Decode an AXML UTF-8 length varint; return (value, next_offset)."""
    first = data[off]
    if first & 0x80:
        return ((first & 0x7F) << 8) | data[off + 1], off + 2
    return first, off + 1


def _parse_string_pool(chunk: bytes) -> list[str]:
    if len(chunk) < 28:
        raise ValueError("string pool chunk too short")
    header_size = _u16(chunk, 2)
    count = _u32(chunk, 8)
    flags = _u32(chunk, 16)
    strings_start = _u32(chunk, 20)
    utf8 = bool(flags & 0x100)
    strings: list[str] = []
    for i in range(count):
        off = strings_start + _u32(chunk, header_size + 4 * i)
        if off >= len(chunk):
            raise ValueError("string offset out of range")
        if utf8:
            _nchars, p = _decode_len8(chunk, off)
            nbytes, p = _decode_len8(chunk, p)
            strings.append(chunk[p:p + nbytes].decode("utf-8", "replace"))
        else:
            n = _u16(chunk, off)
            p = off + 2
            if n & 0x8000:
                n = ((n & 0x7FFF) << 16) | _u16(chunk, p)
                p += 2
            strings.append(chunk[p:p + n * 2].decode("utf-16-le", "replace"))
    return strings


def parse_axml_manifest(axml: bytes) -> dict:
    """Parse the binary AndroidManifest and return its root-element attributes.

    Raises ValueError on any malformed chunk so callers fail closed instead of
    guessing a package name from raw bytes.
    """
    if len(axml) < 8 or _u16(axml, 0) != 0x0003:
        raise ValueError("not a binary XML document (RES_XML_TYPE missing)")

    strings: list[str] = []
    off = 8
    while off + 8 <= len(axml):
        ctype = _u16(axml, off)
        header_size = _u16(axml, off + 2)
        chunk_size = _u32(axml, off + 4)
        if header_size < 8 or chunk_size < header_size:
            raise ValueError("malformed AXML chunk header")
        if off + chunk_size > len(axml):
            raise ValueError("AXML chunk overruns document")
        if ctype == RES_STRING_POOL_TYPE:
            if strings:
                raise ValueError("duplicate string pool")
            strings = _parse_string_pool(axml[off:off + chunk_size])
        elif ctype == RES_XML_START_ELEMENT_TYPE:
            if not strings:
                raise ValueError("element before string pool")
            ext = off + header_size
            if ext + 20 > off + chunk_size:
                raise ValueError("truncated attrExt")
            name_idx = _u32(axml, ext + 4)
            if name_idx >= len(strings):
                raise ValueError("element name index out of range")
            element_name = strings[name_idx]
            attr_start = _u16(axml, ext + 8)
            attr_size = _u16(axml, ext + 10)
            attr_count = _u16(axml, ext + 12)
            if attr_size < 20:
                raise ValueError("invalid attribute size")
            base = ext + attr_start
            attrs: dict[str, object] = {}
            for j in range(attr_count):
                ap = base + j * attr_size
                if ap + 20 > off + chunk_size:
                    raise ValueError("attribute overruns element")
                name_i = _u32(axml, ap + 4)
                raw_i = _u32(axml, ap + 8)
                data_type = axml[ap + 15]
                data = _u32(axml, ap + 16)
                if name_i >= len(strings):
                    raise ValueError("attribute name index out of range")
                attr_name = strings[name_i]
                if data_type == TYPE_STRING:
                    if data >= len(strings):
                        raise ValueError("attribute value index out of range")
                    value: object = strings[data]
                elif data_type == TYPE_INT_DEC:
                    value = data
                elif raw_i != 0xFFFFFFFF and raw_i < len(strings):
                    value = strings[raw_i]
                else:
                    value = str(data)
                attrs[attr_name] = value
            if element_name == "manifest":
                return attrs
        elif ctype == RES_XML_END_ELEMENT_TYPE:
            break
        off += chunk_size
    raise ValueError("manifest start element not found")


# ---------------------------------------------------------------------------
# Signature material detection.
# ---------------------------------------------------------------------------
def has_v2v3_signing_block(path: str) -> bool:
    """Detect an APK Signing Block (v2/v3) independently of META-INF/*.RSA."""
    try:
        with open(path, "rb") as f:
            f.seek(0, 2)
            size = f.tell()
            f.seek(max(0, size - 65557))
            tail = f.read()
    except OSError:
        return False
    idx = tail.rfind(b"PK\x05\x06")
    if idx < 0 or idx + 20 > len(tail):
        return False
    cd_offset = _u32(tail, idx + 16)
    if cd_offset < 24:
        return False
    with open(path, "rb") as f:
        f.seek(cd_offset - 24)
        footer = f.read(24)
    return len(footer) == 24 and footer[8:] == SIG_BLOCK_MAGIC


def _native_path(p: str) -> str:
    """Convert an MSYS /c/... path to a Windows C:/... path for native tools."""
    m = re.match(r"^/([A-Za-z])/(.*)$", p)
    return f"{m.group(1).upper()}:/{m.group(2)}" if m else p


def _tool_argv(tool: str, subargs: list[str], files: list[str]) -> list[str]:
    """Build an argv that works for both native Windows tools and bash stubs.

    ci-local.sh passes real apksigner.bat/aapt.exe on Windows but the negative
    suite passes shebang bash stubs. Native binaries need cmd /c plus translated
    paths; bash stubs accept MSYS paths directly when run through bash.
    """
    lower = tool.lower()
    if lower.endswith((".bat", ".cmd")):
        return (["cmd", "/c", _native_path(tool)] + subargs +
                [_native_path(f) for f in files])
    if lower.endswith(".exe") or os.name != "nt":
        return [tool] + subargs + files
    # Shebang shell script (no .exe/.bat suffix) — run through bash.
    return ["bash", tool] + subargs + files


def _tool_missing(tool: str) -> bool:
    """True when `tool` names a path that does not exist.

    A bare command name is left to PATH resolution; only a value that looks
    like a path is checked. This matters because a suffixless path is routed
    through `bash` by `_tool_argv`: bash itself starts fine, so a nonexistent
    verifier script would otherwise surface as a generic non-zero exit and be
    misclassified as INVALID instead of TOOL_ERROR.
    """
    if not tool:
        return True
    looks_like_path = os.path.isabs(tool) or ("/" in tool) or ("\\" in tool)
    return looks_like_path and not os.path.exists(tool)


def run_apksigner(apksigner: str, path: str) -> tuple[int, str]:
    """Run apksigner verify --print-certs; return (rc, combined output).

    rc == 0 means verified; a non-zero rc is distinctly reported so the caller
    can separate INVALID (verifier ran, rejected) from TOOL_ERROR (no verifier).
    """
    if not apksigner:
        return 127, "no apksigner configured"
    if _tool_missing(apksigner):
        return 127, f"apksigner not found or not runnable: {apksigner}"
    argv = _tool_argv(apksigner, ["verify", "--print-certs"],
                      [os.path.abspath(path)])
    try:
        proc = subprocess.run(
            argv, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=120, text=True, errors="replace",
        )
        return proc.returncode, proc.stdout or ""
    except (FileNotFoundError, OSError):
        return 127, f"apksigner not found or not runnable: {apksigner}"
    except subprocess.SubprocessError as exc:
        return 126, f"apksigner error: {exc}"


# ---------------------------------------------------------------------------
# Main check.
# ---------------------------------------------------------------------------
def check_apk(
    path: str,
    expected_package: str | None = None,
    expected_abis: list[str] | None = None,
    allowed_suffixes: list[str] | None = None,
    *,
    aapt: str = "",
    apksigner: str = "",
    expected_cert_sha256: str = "",
    forbidden_cert_sha256: str = "",
    expected_version_code: int | None = None,
    expected_version_name: str = "",
    required_native_libraries: list[str] | None = None,
    require_aapt: bool = False,
    expected_base: str | None = None,  # backwards-compatible alias
) -> dict:
    if expected_package is None:
        expected_package = expected_base or "com.spektrashoot.app"
    expected_abis = list(expected_abis or ["arm64-v8a"])
    allowed_suffixes = list(allowed_suffixes or [])

    result: dict = {
        "path": path,
        "structure_valid": False,
        "package_name": "",
        "package_source": "",
        "version_code": None,
        "version_name": "",
        "abis": [],
        "native_lib_count": 0,
        "has_manifest": False,
        "has_dex": False,
        "has_resources": False,
        "has_v1_signature": False,
        "has_v2v3_signature": False,
        "has_signature_block": False,
        "signature_state": "ABSENT",
        "cert_sha256": "",
        "cert_match": False,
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
            infos = zf.infolist()
            names = [i.filename for i in infos]
    except (zipfile.BadZipFile, OSError) as exc:
        errors.append(f"not a readable ZIP: {exc}")
        return result

    seen: set[str] = set()
    for name in names:
        if name in seen:
            errors.append(f"duplicate ZIP member: {name}")
        seen.add(name)
        if name.startswith("/") or name.startswith("\\") or ".." in name.split("/"):
            errors.append(f"unsafe ZIP member path: {name}")

    result["has_manifest"] = "AndroidManifest.xml" in names
    dex_names = [n for n in names if re.match(r"^classes(\d*)\.dex$", n)]
    result["has_dex"] = bool(dex_names)
    result["has_resources"] = "resources.arsc" in names
    # R03-01: a genuine APK must contain all three mandatory members. Recording
    # booleans without rejecting their absence let a non-artifact pass the gate.
    if not result["has_manifest"]:
        errors.append("missing mandatory member: AndroidManifest.xml")
    if not result["has_dex"]:
        errors.append("missing mandatory member: classes*.dex")
    if not result["has_resources"]:
        errors.append("missing mandatory member: resources.arsc")
    result["has_v1_signature"] = any(
        re.match(r"^META-INF/.+\.(RSA|DSA|EC)$", n, re.IGNORECASE)
        for n in names
    )
    result["has_v2v3_signature"] = has_v2v3_signing_block(path)
    result["has_signature_block"] = (
        result["has_v1_signature"] or result["has_v2v3_signature"]
    )

    # Magic-byte proof for the members whose names used to be sufficient.
    with zipfile.ZipFile(path) as zf:
        if result["has_dex"]:
            for dex in dex_names:
                if zf.read(dex)[:4] != DEX_MAGIC:
                    errors.append(f"not a real dex file: {dex}")
        if result["has_resources"]:
            if _u16(zf.read("resources.arsc")[:4], 0) != ARSC_TYPE:
                errors.append("resources.arsc has wrong magic")

        abis = sorted({
            parts[1] for n in names
            if (parts := n.split("/")) and len(parts) >= 3
            and parts[0] == "lib" and parts[1]
        })
        result["abis"] = abis
        if set(abis) != set(expected_abis):
            errors.append(
                f"unexpected native ABIs: got {abis or '[]'}, "
                f"expected {sorted(expected_abis)}"
            )
        native = [n for n in names if n.startswith("lib/") and n.endswith(".so")]
        result["native_lib_count"] = len(native)
        if required_native_libraries:
            present = {n.split("/")[-1] for n in native}
            for lib in required_native_libraries:
                if lib not in present:
                    errors.append(f"required native library missing: {lib}")
        for so in native:
            elf = zf.read(so)
            if elf[:4] != ELF_MAGIC:
                errors.append(f"not a real ELF shared object: {so}")
                continue
            if len(elf) < 20:
                errors.append(f"truncated ELF header: {so}")
                continue
            elf_class = elf[4]
            machine = int.from_bytes(elf[18:20], "little")
            so_abi = so.split("/")[1] if len(so.split("/")) >= 3 else ""
            expected_machine = ABI_ELF_MACHINE.get(so_abi)
            if elf_class != ELF_CLASS_64:
                errors.append(
                    f"ELF class {elf_class} is not 64-bit for {so} (ABI {so_abi})")
            if expected_machine is not None and machine != expected_machine:
                errors.append(
                    f"ELF machine {machine} does not match ABI {so_abi} "
                    f"(expected {expected_machine}) for {so}")

        # --- application identity: parse the real AXML manifest --------------
        axml_attrs: dict[str, object] = {}
        if result["has_manifest"]:
            try:
                axml_attrs = parse_axml_manifest(zf.read("AndroidManifest.xml"))
            except ValueError as exc:
                errors.append(f"cannot parse binary AndroidManifest: {exc}")

        package = str(axml_attrs.get("package", ""))
        allowed = {expected_package} | {
            f"{expected_package}.{s}" for s in allowed_suffixes if s
        }
        result["package_name"] = package
        if package:
            result["package_source"] = "axml-binary"
            if package not in allowed:
                errors.append(
                    f"application id {package!r} is not one of {sorted(allowed)}"
                )
        elif result["has_manifest"] and not errors:
            errors.append("manifest has no package attribute")

        # --- aapt is authoritative and failures fail closed ------------------
        if require_aapt and not aapt:
            errors.append("aapt is required at this gate but no verifier is configured")
        if aapt:
            # aapt dump badging is a different invocation from apksigner verify.
            try:
                proc = subprocess.run(
                    _tool_argv(aapt, ["dump", "badging"],
                               [os.path.abspath(path)]),
                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                    timeout=90, text=True, errors="replace",
                )
                rc, aapt_out = proc.returncode, proc.stdout or ""
            except (FileNotFoundError, OSError,
                    subprocess.SubprocessError) as exc:
                rc, aapt_out = 127, f"aapt error: {exc}"
            if rc != 0:
                errors.append(f"aapt parse failed (rc={rc}): {aapt_out.strip()[:200]}")
            else:
                m = PKG_LINE_RE.search(aapt_out)
                if not m:
                    errors.append("aapt output has no package line")
                elif package and m.group(1) != package:
                    errors.append(
                        f"aapt package {m.group(1)!r} disagrees with AXML {package!r}"
                    )
                result["package_source"] = "aapt+axml"

        if expected_version_code is not None:
            vc = axml_attrs.get("versionCode")
            if vc != expected_version_code:
                errors.append(f"versionCode {vc!r} != expected {expected_version_code}")
        if expected_version_name:
            vn = str(axml_attrs.get("versionName", ""))
            if vn != expected_version_name:
                errors.append(f"versionName {vn!r} != expected {expected_version_name}")
        result["version_code"] = axml_attrs.get("versionCode")
        result["version_name"] = str(axml_attrs.get("versionName", ""))

        # --- signature verification: distinct states, pinned identity --------
        # ABSENT (no signature material), INVALID (material but verifier rejects),
        # TOOL_ERROR (material but no usable verifier) and VERIFIED are distinct.
        sig_material = result["has_signature_block"]
        if not sig_material:
            result["signature_state"] = "ABSENT"
            # An unsigned artifact is legitimate only when no certificate is
            # pinned for it. If a pin is supplied, the absence of signature
            # material is a fail-closed identity violation.
            if expected_cert_sha256:
                errors.append(
                    "signature material absent but a certificate fingerprint "
                    "is pinned for this variant"
                )
        elif not apksigner:
            result["signature_state"] = "TOOL_ERROR"
            errors.append(
                "signature material present but no verifier configured "
                "(cannot certify signature)"
            )
        else:
            rc, sig_out = run_apksigner(apksigner, path)
            if rc == 0:
                result["signature_state"] = "VERIFIED"
                digest_match = CERT_DIGEST_RE.search(sig_out)
                cert = digest_match.group(1).lower() if digest_match else ""
                result["cert_sha256"] = cert
                if expected_cert_sha256:
                    if not cert:
                        errors.append("verified APK but no certificate fingerprint reported")
                    elif cert != expected_cert_sha256.lower():
                        errors.append(
                            f"certificate fingerprint {cert} != pinned "
                            f"{expected_cert_sha256.lower()}"
                        )
                    else:
                        result["cert_match"] = True
                if forbidden_cert_sha256 and cert == forbidden_cert_sha256.lower():
                    errors.append(
                        f"forbidden certificate fingerprint on this variant: {cert}"
                    )
            elif rc == 127:
                result["signature_state"] = "TOOL_ERROR"
                errors.append(f"signature verifier unavailable: {sig_out[:200]}")
            else:
                result["signature_state"] = "INVALID"
                errors.append(f"signature verification failed (rc={rc})")

    result["structure_valid"] = not errors
    return result


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("apk")
    p.add_argument("--expected-package", default=os.environ.get(
        "CI_LOCAL_EXPECTED_PACKAGE", "com.spektrashoot.app"))
    p.add_argument("--allowed-suffixes", default=os.environ.get(
        "CI_LOCAL_ALLOWED_SUFFIXES", "debug,internalqa"))
    p.add_argument("--expected-abis", default=os.environ.get(
        "CI_LOCAL_EXPECTED_ABIS", "arm64-v8a"))
    p.add_argument("--aapt", default=os.environ.get("CI_LOCAL_AAPT", ""))
    p.add_argument("--apksigner", default=os.environ.get("CI_LOCAL_APKSIGNER", ""))
    p.add_argument("--expected-cert-sha256", default=os.environ.get(
        "CI_LOCAL_EXPECTED_CERT_SHA256", ""))
    p.add_argument("--forbidden-cert-sha256", default=os.environ.get(
        "CI_LOCAL_FORBIDDEN_CERT_SHA256", ""))
    p.add_argument("--expected-version-code", type=int,
                   default=os.environ.get("CI_LOCAL_EXPECTED_VERSION_CODE") or None)
    p.add_argument("--expected-version-name", default=os.environ.get(
        "CI_LOCAL_EXPECTED_VERSION_NAME", ""))
    p.add_argument("--required-native-libraries", default=os.environ.get(
        "CI_LOCAL_REQUIRED_NATIVE_LIBRARIES", "libspektrafilm_engine.so"))
    p.add_argument("--require-aapt", action="store_true",
                   default=os.environ.get("CI_LOCAL_REQUIRE_AAPT", "").lower() in ("1", "true", "yes"))
    args = p.parse_args(argv)
    suffixes = [s.strip() for s in args.allowed_suffixes.split(",") if s.strip()]
    abis = [a.strip() for a in args.expected_abis.split(",") if a.strip()]
    libs = [x.strip() for x in args.required_native_libraries.split(",") if x.strip()]
    result = check_apk(
        args.apk, args.expected_package, abis, suffixes,
        aapt=args.aapt, apksigner=args.apksigner,
        expected_cert_sha256=args.expected_cert_sha256,
        forbidden_cert_sha256=args.forbidden_cert_sha256,
        expected_version_code=args.expected_version_code,
        expected_version_name=args.expected_version_name,
        required_native_libraries=libs,
        require_aapt=args.require_aapt,
    )
    print(json.dumps(result))
    return 0 if result["structure_valid"] else 1


if __name__ == "__main__":
    sys.exit(main())
