#!/usr/bin/env python3
"""RG-FC04-A/B: focused regression tests for strict APK artifact validation.

These tests are hermetic: they build tiny synthetic APKs and AXML manifests with
standard-library Python only. They encode the exact defects the independent
review found:
  * a raw UTF-16 package string in the manifest pool is NOT proof of app id;
  * placeholder classes.dex / resources.arsc / .so bytes must be rejected;
  * aapt parse failures must fail closed, not fall back to a weak scan;
  * a v2/v3-only signed APK must not be mistaken for an unsigned one;
  * a wrong certificate fingerprint must be rejected even when apksigner says OK.
"""
from __future__ import annotations

import io
import os
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import apk_artifact_check as m  # noqa: E402


# --------------------------------------------------------------------------
# Minimal binary-XML fixtures (Real AXML, not a raw UTF-16 string dump).
# --------------------------------------------------------------------------
def _utf16_pool(strings: list[str]) -> bytes:
    offsets: list[int] = []
    blobs: list[bytes] = []
    cursor = 0
    for s in strings:
        raw = s.encode("utf-16-le")
        encoded = struct.pack("<H", len(s)) + raw + b"\x00\x00"
        offsets.append(cursor)
        blobs.append(encoded)
        cursor += len(encoded)
    while cursor % 4:
        blobs.append(b"\x00")
        cursor += 1
    strings_start = 28 + 4 * len(strings)
    body = b"".join(struct.pack("<I", o) for o in offsets) + b"".join(blobs)
    header = struct.pack("<HHIIIIII", 0x0001, 28, 28 + len(body),
                         len(strings), 0, 0, strings_start, 0)
    return header + body


def make_axml(package: str, version_code: int = 1,
              version_name: str = "1.0") -> bytes:
    strings = ["manifest", "package", "versionCode", "versionName",
               package, version_name, str(version_code)]
    i_manifest, i_package, i_vc, i_vn, i_pkg, i_ver, i_vcs = range(7)
    attrs = [
        # ns, name(string idx), rawValue, typed(size,res0,dataType,data)
        (0xFFFFFFFF, i_package, i_pkg, (8, 0, 0x03, i_pkg)),
        (0xFFFFFFFF, i_vc, i_vcs, (8, 0, 0x10, version_code)),
        (0xFFFFFFFF, i_vn, i_ver, (8, 0, 0x03, i_ver)),
    ]
    # ResXMLTree_node header: type(H) headerSize(H) size(I) lineNumber(I) comment(I)
    # ResXMLTree_attrExt: ns(I) name(I) attributeStart(H) attributeSize(H)
    #   attributeCount(H) idIndex(H) classIndex(H) styleIndex(H)
    attr_ext = struct.pack(
        "<IIHHHHHH", 0xFFFFFFFF, i_manifest, 20, 20,
        len(attrs), 0xFFFF, 0xFFFF, 0xFFFF,
    )
    attr_bytes = b""
    for ns, name, raw, tv in attrs:
        attr_bytes += struct.pack("<III", ns, name, raw)
        attr_bytes += struct.pack("<HBBI", tv[0], tv[1], tv[2], tv[3])
    start_size = 16 + len(attr_ext) + len(attr_bytes)
    node_hdr = struct.pack("<HHIII", 0x0102, 16, start_size,
                           1, 0xFFFFFFFF)
    start = node_hdr + attr_ext + attr_bytes
    end = struct.pack("<HHIII", 0x0103, 16, 24, 1, 0xFFFFFFFF)
    pool = _utf16_pool(strings)
    root = struct.pack("<HHI", 0x0003, 8, 8 + len(pool) + len(start) + len(end))
    return root + pool + start + end


def make_apk(path: str, package: str = "com.spektrashoot.app",
             *, dex_magic: bool = True, arsc_magic: bool = True,
             elf_magic: bool = True, abi: str = "arm64-v8a",
             add_v1: bool = False, add_v2: bool = False,
             duplicate: bool = False,
             omit_manifest: bool = False, omit_dex: bool = False,
             omit_resources: bool = False, omit_native: bool = False,
             elf_class: int = 2, elf_machine: int = 183,
             library_name: str = "libtest.so") -> None:
    axml = make_axml(package)
    dex = b"dex\n035\x00" + b"\x00" * 64 if dex_magic else b"placeholder-dex-bytes"
    arsc = b"\x02\x00\x0c\x00" + b"\x00" * 32 if arsc_magic else b"placeholder-arsc"
    # ELF header: e_ident[16] = magic + class + data + version + osabi + abi + pad;
    # e_type[2] at 16; e_machine[2] at 18.
    elf = b"\x7fELF" + bytes([elf_class, 1, 1, 0]) + b"\x00" * 10
    elf += elf_machine.to_bytes(2, "little") + b"\x00" * 16
    if not elf_magic:
        elf = b"fake-so"
    with zipfile.ZipFile(path, "w") as z:
        if not omit_manifest:
            z.writestr("AndroidManifest.xml", axml)
        if not omit_dex:
            z.writestr("classes.dex", dex)
        if not omit_resources:
            z.writestr("resources.arsc", arsc)
        if not omit_native:
            z.writestr(f"lib/{abi}/{library_name}", elf)
        if add_v1:
            z.writestr("META-INF/CERT.RSA", b"fake-signature-block")
        if duplicate:
            z.writestr("classes.dex", dex)  # duplicate name -> rejection
    if add_v2:
        # Emulate the v2/v3 signing block: it sits between the file entries and
        # the central directory, with its footer immediately before the CD offset.
        with open(path, "rb") as f:
            data = bytearray(f.read())
        eocd = data.rfind(b"PK\x05\x06")
        cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
        footer = struct.pack("<Q", 24) + b"APK Sig Block 42"
        data[cd_offset:cd_offset] = footer
        struct.pack_into("<I", data, eocd + len(footer) + 16,
                         cd_offset + len(footer))
        with open(path, "wb") as f:
            f.write(data)


# Windows cannot execute a shebang script: apk_artifact_check._tool_argv sends a
# suffixless tool through `bash`, and spawning MSYS bash from a native Python
# process fails on this host with 0xC0000142 (NtCreateDirectoryObject) — which
# the checker then correctly reports as a failed verification. A stub written as
# `.cmd` is spawned natively through `cmd /c`, so these tests exercise the real
# code paths on Windows as well as on POSIX.
IS_WINDOWS = os.name == "nt"


def stub_name(base: str) -> str:
    """Name a verifier stub with a suffix this platform can actually execute."""
    return base + (".cmd" if IS_WINDOWS else ".sh")


def make_aapt(path: str, package: str, *, fail: bool = False,
              wrong_package: str = "") -> None:
    reported = wrong_package or package
    body = ("DOES NOT VERIFY" if fail else
            "package: name='%s' versionCode='1' versionName='1.0'" % reported)
    if path.endswith(".cmd"):
        with io.open(path, "w", newline="\r\n") as f:
            f.write("@echo off\r\n")
            f.write(body + "\r\n")
            f.write("exit /b 1\r\n" if fail else "exit /b 0\r\n")
        return
    with io.open(path, "w", newline="\n") as f:
        f.write("#!/usr/bin/env bash\n")
        f.write("echo '" + body.replace("'", "'" + chr(92) + "''") + "'\n")
        f.write("exit 1\n" if fail else "exit 0\n")
    os.chmod(path, 0o755)


def make_apksigner(path: str, verified: bool, cert: str = "",
                   tool_error: bool = False) -> None:
    if path.endswith(".cmd"):
        out = ["@echo off"]
        if tool_error:
            out += ["echo apksigner: command not found 1>&2", "exit /b 127"]
        elif verified:
            out += ["echo Signer #1 certificate SHA-256 digest: " + cert,
                    "echo Verifies", "exit /b 0"]
        else:
            out += ["echo DOES NOT VERIFY", "echo ERROR: wrong cert", "exit /b 1"]
        with io.open(path, "w", newline="\r\n") as f:
            f.write("\r\n".join(out) + "\r\n")
        return
    with io.open(path, "w", newline="\n") as f:
        f.write("#!/usr/bin/env bash\n")
        if tool_error:
            f.write("echo 'apksigner: command not found' >&2\nexit 127\n")
        elif verified:
            f.write("echo 'Signer #1 certificate SHA-256 digest: " + cert + "'\n")
            f.write("echo 'Verifies'\nexit 0\n")
        else:
            f.write("echo 'DOES NOT VERIFY'\necho 'ERROR: wrong cert'\nexit 1\n")
    os.chmod(path, 0o755)



class ApkArtifactCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="apkcheck-")
        # Without this the suite left one apkcheck-* directory per test in the repo
        # root (21 of them accumulated before anyone noticed), so every gate run
        # dirtied the working tree with untracked scratch files.
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.apk = os.path.join(self.tmp, "app.apk")

    def check(self, package="com.spektrashoot.app", **kwargs):
        return m.check_apk(self.apk, expected_package=package,
                           expected_abis=["arm64-v8a"], **kwargs)

    # ---- RG-FC04-A: structure / identity -------------------------------
    def test_valid_axml_and_real_magic_pass(self):
        make_apk(self.apk)
        r = self.check()
        self.assertTrue(r["structure_valid"], r["errors"])
        self.assertEqual(r["package_name"], "com.spektrashoot.app")
        self.assertEqual(r["package_source"], "axml-binary")
        self.assertEqual(r["abis"], ["arm64-v8a"])

    def test_raw_utf16_string_dump_is_rejected(self):
        with zipfile.ZipFile(self.apk, "w") as z:
            z.writestr("AndroidManifest.xml",
                       "com.spektrashoot.app".encode("utf-16-le"))
            z.writestr("classes.dex", b"dex\n035\x00" + b"\x00" * 64)
            z.writestr("resources.arsc", b"\x02\x00\x0c\x00" + b"\x00" * 32)
            z.writestr("lib/arm64-v8a/libtest.so",
                       b"\x7fELF\x02\x01\x01\x00" + b"\x00" * 32)
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("AndroidManifest" in e or "AXML" in e
                            for e in r["errors"]), r["errors"])

    def test_wrong_package_rejected(self):
        make_apk(self.apk, package="com.evil.app")
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("application id" in e for e in r["errors"]), r["errors"])

    def test_variant_swap_rejected(self):
        make_apk(self.apk, package="com.spektrashoot.app.internalqa")
        r = self.check(package="com.spektrashoot.app")
        self.assertFalse(r["structure_valid"])

    def test_placeholder_dex_rejected(self):
        make_apk(self.apk, dex_magic=False)
        self.assertFalse(self.check()["structure_valid"])

    def test_placeholder_arsc_rejected(self):
        make_apk(self.apk, arsc_magic=False)
        self.assertFalse(self.check()["structure_valid"])

    def test_non_elf_native_library_rejected(self):
        make_apk(self.apk, elf_magic=False)
        self.assertFalse(self.check()["structure_valid"])

    def test_wrong_abi_rejected(self):
        make_apk(self.apk, abi="x86_64")
        self.assertFalse(self.check()["structure_valid"])

    def test_duplicate_zip_entries_rejected(self):
        make_apk(self.apk, duplicate=True)
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("duplicate" in e for e in r["errors"]), r["errors"])

    def test_aapt_failure_fails_closed(self):
        make_apk(self.apk)
        aapt = os.path.join(self.tmp, stub_name("aapt"))
        make_aapt(aapt, "com.spektrashoot.app", fail=True)
        r = self.check(aapt=aapt)
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("aapt" in e for e in r["errors"]), r["errors"])

    def test_aapt_disagreement_rejected(self):
        make_apk(self.apk)
        aapt = os.path.join(self.tmp, stub_name("aapt"))
        make_aapt(aapt, "com.spektrashoot.app",
                  wrong_package="com.evil.app")
        r = self.check(aapt=aapt)
        self.assertFalse(r["structure_valid"])

    # ---- RG-FC04-B: signature state -------------------------------------
    CERT = "9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487"

    def test_unsigned_reports_absent(self):
        make_apk(self.apk)
        r = self.check()
        self.assertEqual(r["signature_state"], "ABSENT")
        self.assertFalse(r["has_signature_block"])

    def test_v1_only_signature_detected(self):
        make_apk(self.apk, add_v1=True)
        self.assertTrue(self.check()["has_v1_signature"])

    def test_v2v3_only_signature_detected(self):
        make_apk(self.apk, add_v2=True)
        r = self.check()
        self.assertTrue(r["has_v2v3_signature"])
        # Not an unsigned artifact merely because META-INF/*.RSA is absent.
        self.assertNotEqual(r["signature_state"], "ABSENT")

    def test_verified_with_pinned_cert_passes(self):
        make_apk(self.apk, add_v1=True)
        signer = os.path.join(self.tmp, stub_name("apksigner"))
        make_apksigner(signer, True, self.CERT)
        r = self.check(apksigner=signer, expected_cert_sha256=self.CERT)
        self.assertEqual(r["signature_state"], "VERIFIED")
        self.assertTrue(r["cert_match"])

    def test_wrong_cert_fingerprint_rejected(self):
        make_apk(self.apk, add_v1=True)
        signer = os.path.join(self.tmp, stub_name("apksigner"))
        make_apksigner(signer, True,
                       "0" * 64)  # verified, but not the pinned identity
        r = self.check(apksigner=signer, expected_cert_sha256=self.CERT)
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("certificate fingerprint" in e for e in r["errors"]),
                        r["errors"])

    def test_signature_material_but_failed_verification_is_invalid(self):
        make_apk(self.apk, add_v2=True)
        signer = os.path.join(self.tmp, stub_name("apksigner"))
        make_apksigner(signer, False)
        r = self.check(apksigner=signer)
        self.assertEqual(r["signature_state"], "INVALID")
        self.assertFalse(r["structure_valid"])

    def test_verifier_tool_error_fails_closed(self):
        make_apk(self.apk, add_v1=True)
        r = self.check(apksigner=os.path.join(self.tmp, "no-such-signer"))
        self.assertEqual(r["signature_state"], "TOOL_ERROR")
        self.assertFalse(r["structure_valid"])


    # ---- R03-01: mandatory members / ELF identity / versions / CLI -------
    def test_missing_manifest_rejected(self):
        make_apk(self.apk, omit_manifest=True)
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("AndroidManifest.xml" in e for e in r["errors"]), r["errors"])

    def test_missing_dex_rejected(self):
        make_apk(self.apk, omit_dex=True)
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("classes" in e and "dex" in e for e in r["errors"]), r["errors"])

    def test_missing_resources_rejected(self):
        make_apk(self.apk, omit_resources=True)
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("resources.arsc" in e for e in r["errors"]), r["errors"])

    def test_zero_native_libraries_rejected(self):
        make_apk(self.apk, omit_native=True)
        r = self.check(required_native_libraries=["libtest.so"])
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("native" in e and "libtest.so" in e for e in r["errors"]), r["errors"])

    def test_wrong_elf_machine_rejected(self):
        make_apk(self.apk, elf_machine=62)  # x86_64 machine in an arm64 ABI slot
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("ELF machine" in e for e in r["errors"]), r["errors"])

    def test_wrong_elf_class_rejected(self):
        make_apk(self.apk, elf_class=1)  # 32-bit class in an arm64 ABI slot
        r = self.check()
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("ELF class" in e for e in r["errors"]), r["errors"])

    def test_required_native_library_name_enforced(self):
        make_apk(self.apk, library_name="libother.so")
        r = self.check(required_native_libraries=["libspektrafilm_engine.so"])
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("libspektrafilm_engine.so" in e for e in r["errors"]), r["errors"])

    def test_expected_version_mismatch_rejected(self):
        make_apk(self.apk)
        r = self.check(expected_version_code=14, expected_version_name="R9.8.0-rc")
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("versionCode" in e or "versionName" in e for e in r["errors"]), r["errors"])

    def test_require_aapt_missing_tool_rejected(self):
        make_apk(self.apk)
        r = self.check(require_aapt=True)
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("aapt" in e and ("required" in e or "configured" in e)
                            for e in r["errors"]), r["errors"])

    def test_require_aapt_parse_failure_rejected(self):
        make_apk(self.apk)
        aapt = os.path.join(self.tmp, stub_name("aapt"))
        make_aapt(aapt, "com.spektrashoot.app", fail=True)
        r = self.check(aapt=aapt, require_aapt=True)
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("aapt parse failed" in e for e in r["errors"]), r["errors"])

    def test_debug_cert_forbidden_on_optional_variant(self):
        make_apk(self.apk, add_v1=True)
        signer = os.path.join(self.tmp, stub_name("apksigner"))
        make_apksigner(signer, True, self.CERT)
        r = self.check(apksigner=signer, forbidden_cert_sha256=self.CERT)
        self.assertFalse(r["structure_valid"])
        self.assertTrue(any("forbidden certificate" in e for e in r["errors"]), r["errors"])

    def test_cli_wires_version_arguments(self):
        make_apk(self.apk)
        rc = m.main([self.apk, "--expected-package", "com.spektrashoot.app",
                     "--expected-abis", "arm64-v8a",
                     "--expected-version-code", "14",
                     "--expected-version-name", "R9.8.0-rc"])
        self.assertEqual(rc, 1)  # fixture is versionCode 1 / 1.0 -> rejected


if __name__ == "__main__":
    unittest.main(verbosity=2)
