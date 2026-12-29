"""B1-RAW-LINEAR: real DNG fixture integrity tests.

The committed fixture `app/src/androidTest/assets/dng/linear_test_64x64.dng`
is generated deterministically by `scripts/make_dng_fixture.py`. These tests
run in the hosted CI tooling gate (no Android device, no native library) and
prove the fixture is a genuine uncompressed 16-bit CFA DNG, not a renamed
JPEG or a hand-written placeholder.
"""

from __future__ import annotations

import importlib.util
import os
import struct
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = os.path.dirname(HERE)
ROOT = os.path.dirname(SCRIPTS)
FIXTURE = os.path.join(
    ROOT, "app", "src", "androidTest", "assets", "dng", "linear_test_64x64.dng"
)

TYPE_SIZES = {1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 10: 8}


def _load_generator():
    path = os.path.join(SCRIPTS, "make_dng_fixture.py")
    spec = importlib.util.spec_from_file_location("make_dng_fixture", path)
    mod = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(mod)
    return mod


def _parse_ifd(data: bytes) -> dict[int, tuple[int, int, bytes]]:
    assert data[:2] == b"II"
    assert struct.unpack_from("<H", data, 2)[0] == 42
    ifd = struct.unpack_from("<I", data, 4)[0]
    count = struct.unpack_from("<H", data, ifd)[0]
    tags: dict[int, tuple[int, int, bytes]] = {}
    for i in range(count):
        off = ifd + 2 + i * 12
        tag, typ, cnt = struct.unpack_from("<HHI", data, off)
        size = TYPE_SIZES[typ] * cnt
        raw = data[off + 8: off + 12]
        if size > 4:
            ptr = struct.unpack_from("<I", raw, 0)[0]
            raw = data[ptr: ptr + size]
        else:
            raw = raw[:size]
        tags[tag] = (typ, cnt, raw)
    return tags


class B1RawFixtureTest(unittest.TestCase):
    def test_committed_fixture_is_byte_identical_to_generator(self):
        gen = _load_generator()
        with open(FIXTURE, "rb") as fh:
            committed = fh.read()
        self.assertEqual(committed, gen.build_dng())

    def test_fixture_is_64x64_16bit_uncompressed_cfa_dng(self):
        with open(FIXTURE, "rb") as fh:
            data = fh.read()
        tags = _parse_ifd(data)
        self.assertEqual(struct.unpack("<I", tags[256][2])[0], 64)  # ImageWidth
        self.assertEqual(struct.unpack("<I", tags[257][2])[0], 64)  # ImageLength
        self.assertEqual(struct.unpack("<H", tags[258][2])[0], 16)  # BitsPerSample
        self.assertEqual(struct.unpack("<H", tags[259][2])[0], 1)   # Compression
        self.assertEqual(struct.unpack("<H", tags[262][2])[0], 32803)  # CFA
        self.assertEqual(tags[33421][2], struct.pack("<HH", 2, 2))
        self.assertEqual(tags[33422][2], bytes([0, 1, 1, 2]))  # RGGB
        self.assertEqual(tags[50706][2], bytes([1, 4, 0, 0]))  # DNGVersion 1.4
        self.assertEqual(struct.unpack("<H", tags[50714][2])[0], 512)    # BlackLevel
        self.assertEqual(struct.unpack("<I", tags[50717][2])[0], 16383)  # WhiteLevel
        self.assertEqual(len(tags[50721][2]), 9 * 8)  # ColorMatrix1 9 SRATIONALs
        self.assertEqual(len(tags[50728][2]), 3 * 8)  # AsShotNeutral
        strip_offset = struct.unpack("<I", tags[273][2])[0]
        strip_bytes = struct.unpack("<I", tags[279][2])[0]
        self.assertEqual(strip_bytes, 64 * 64 * 2)
        self.assertEqual(len(data) - strip_offset, strip_bytes)

    def test_fixture_contains_non_trivial_bayer_gradient(self):
        with open(FIXTURE, "rb") as fh:
            data = fh.read()
        tags = _parse_ifd(data)
        strip_offset = struct.unpack("<I", tags[273][2])[0]
        strip = data[strip_offset: strip_offset + 64 * 64 * 2]
        vals = struct.unpack("<%dH" % (64 * 64), strip)
        self.assertGreater(len(set(vals)), 50)
        self.assertGreater(max(vals), 10000)
        self.assertLess(min(vals), 9000)


if __name__ == "__main__":
    unittest.main()
