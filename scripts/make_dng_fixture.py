#!/usr/bin/env python3
"""Generate the deterministic B1 real-DNG fixture used by RawLinearInput tests.

Output: app/src/androidTest/assets/dng/linear_test_64x64.dng

The file is a valid uncompressed 16-bit CFA DNG (RGGB) with:
  * 64 x 64 pixels, BlackLevel 512, WhiteLevel 16383
  * DNGVersion 1.4.0.0, ColorMatrix1 identity, AsShotNeutral 1/1/1
    LibRaw's demosaic + ProPhoto linear conversion produces non-trivial,
    repeatable pixels (red > green > blue in average intensity).

Run from the repository root:
    python scripts/make_dng_fixture.py
"""

from __future__ import annotations

import os
import struct
import sys

W = 64
H = 64
BLACK = 512
WHITE = 16383

TYPE_BYTE = 1
TYPE_ASCII = 2
TYPE_SHORT = 3
TYPE_LONG = 4
TYPE_RATIONAL = 5
TYPE_SRATIONAL = 10


def _pack_entry(tag: int, typ: int, count: int, payload: bytes) -> bytes:
    return struct.pack("<HHI", tag, typ, count) + payload


def build_dng() -> bytes:
    # Deterministic CFA mosaic: RGGB pattern, R > G > B and a smooth gradient.
    base = {(0, 0): 12000, (0, 1): 8200, (1, 0): 8200, (1, 1): 4200}
    raw = bytearray(W * H * 2)
    for y in range(H):
        for x in range(W):
            bayer = base[(y & 1, x & 1)]
            grad = ((x * 37 + y * 53) % 400) - 200
            val = max(BLACK + 1, min(WHITE, bayer + grad))
            struct.pack_into("<H", raw, (y * W + x) * 2, val)

    # IFD entries are (tag, type, count, payload bytes). Out-of-line payloads
    # are placed after the IFD, then the strip data.
    entries: list[tuple[int, int, int, bytes]] = []

    def add(tag: int, typ: int, count: int, payload: bytes) -> None:
        entries.append((tag, typ, count, payload))

    add(254, TYPE_LONG, 1, struct.pack("<I", 0))          # NewSubfileType
    add(256, TYPE_LONG, 1, struct.pack("<I", W))          # ImageWidth
    add(257, TYPE_LONG, 1, struct.pack("<I", H))          # ImageLength
    add(258, TYPE_SHORT, 1, struct.pack("<H", 16))        # BitsPerSample
    add(259, TYPE_SHORT, 1, struct.pack("<H", 1))         # Compression = none
    add(262, TYPE_SHORT, 1, struct.pack("<H", 32803))     # Photometric = CFA
    add(271, TYPE_ASCII, 12, b"SpektraShot\x00")          # Make
    add(272, TYPE_ASCII, 15, b"SS-DNG-Test-64\x00")       # Model
    add(273, TYPE_LONG, 1, b"\x00\x00\x00\x00")          # StripOffsets (patched)
    add(274, TYPE_SHORT, 1, struct.pack("<H", 1))         # Orientation
    add(277, TYPE_SHORT, 1, struct.pack("<H", 1))         # SamplesPerPixel
    add(278, TYPE_LONG, 1, struct.pack("<I", H))          # RowsPerStrip
    add(279, TYPE_LONG, 1, struct.pack("<I", W * H * 2))   # StripByteCounts
    add(284, TYPE_SHORT, 1, struct.pack("<H", 1))         # PlanarConfiguration
    add(305, TYPE_ASCII, 36, b"SpektraShot DNG fixture generator\x00")
    add(33421, TYPE_SHORT, 2, struct.pack("<HH", 2, 2))   # CFARepeatPatternDim
    add(33422, TYPE_BYTE, 4, bytes([0, 1, 1, 2]))         # CFAPattern RGGB
    add(50706, TYPE_BYTE, 4, bytes([1, 4, 0, 0]))         # DNGVersion
    add(50707, TYPE_BYTE, 4, bytes([1, 1, 0, 0]))         # DNGBackwardVersion
    add(50708, TYPE_ASCII, 23, b"SpektraShot Test Sensor\x00")
    add(50710, TYPE_BYTE, 3, bytes([0, 1, 2]))            # CFAPlaneColor
    add(50711, TYPE_SHORT, 1, struct.pack("<H", 1))       # CFALayout
    add(50714, TYPE_SHORT, 1, struct.pack("<H", BLACK))   # BlackLevel
    add(50717, TYPE_LONG, 1, struct.pack("<I", WHITE))    # WhiteLevel
    # ColorMatrix1 identity (XYZ -> camera), 9 SRATIONALs
    ident = [(1, 1), (0, 1), (0, 1), (0, 1), (1, 1), (0, 1), (0, 1), (0, 1), (1, 1)]
    add(50721, TYPE_SRATIONAL, 9, b"".join(struct.pack("<ii", n, d) for n, d in ident))
    add(50728, TYPE_RATIONAL, 3, struct.pack("<IIIIII", 1, 1, 1, 1, 1, 1))  # AsShotNeutral
    add(50778, TYPE_SHORT, 1, struct.pack("<H", 21))      # CalibrationIlluminant1 D65

    entries.sort(key=lambda e: e[0])
    n = len(entries)
    ifd_offset = 8
    ifd_size = 2 + n * 12 + 4
    cursor = ifd_offset + ifd_size
    # Out-of-line payloads start after the IFD (word aligned).
    if cursor % 2:
        cursor += 1
    payload_offsets: dict[int, int] = {}
    blobs = bytearray()
    for idx, (tag, typ, count, payload) in enumerate(entries):
        if len(payload) > 4:
            payload_offsets[idx] = cursor
            blobs += payload
            cursor += len(payload)
            if cursor % 2:
                blobs += b"\x00"
                cursor += 1

    strip_offset = cursor
    # Patch StripOffsets payload (also out-of-line? it is 4 bytes -> inline).
    patched_entries = []
    for tag, typ, count, payload in entries:
        if tag == 273:
            payload = struct.pack("<I", strip_offset)
        patched_entries.append((tag, typ, count, payload))

    out = bytearray()
    out += b"II" + struct.pack("<HI", 42, ifd_offset)
    out += struct.pack("<H", n)
    for idx, (tag, typ, count, payload) in enumerate(patched_entries):
        if len(payload) > 4:
            out += struct.pack("<HHII", tag, typ, count, payload_offsets[idx])
        else:
            out += struct.pack("<HHI", tag, typ, count) + payload.ljust(4, b"\x00")
    out += struct.pack("<I", 0)  # next IFD
    out += blobs
    assert len(out) == strip_offset, (len(out), strip_offset)
    out += raw
    return bytes(out)


def main() -> int:
    repo_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out_path = os.path.join(
        repo_root, "app", "src", "androidTest", "assets", "dng", "linear_test_64x64.dng"
    )
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    data = build_dng()
    with open(out_path, "wb") as fh:
        fh.write(data)
    print(f"wrote {out_path} ({len(data)} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
