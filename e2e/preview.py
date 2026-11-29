#!/usr/bin/env python3
"""Write a small preview of on emulator screenshot as text into the GitHub log.

The screenshots in the result artifact cannot be downloaded from a cloud session – this way it can quietFor be seen what
what on the screen. Input: raw image from `adb exec-out screencap` (without -p). Output: PNG (scaled down, few colours)
as Base64 between "PREVIEW <name> BEGIN" and "PREVIEW <name> END".
"""
import base64
import struct
import sys
import zlib

file, name = sys.argv[1], sys.argv[2]
part = int(sys.argv[3]) if len(sys.argv) > 3 else 6
raw = open(file, "rb").read()
if len(raw) < 16:
    print(f"PREVIEW {name}: no image ({len(raw)} bytes)")
    sys.exit(0)
w, h = struct.unpack_from("<II", raw, 0)
header = len(raw) - w * h * 4
if w <= 0 or h <= 0 or header not in (12, 16):
    print(f"PREVIEW {name}: unknown format ({w}x{h}, header {header})")
    sys.exit(0)
bw, bh = w // part, h // part
rows = bytearray()
for y in range(bh):
    rows.append(0)
    start = header + (y * part) * w * 4
    for x in range(bw):
        o = start + x * part * 4
        # 4 bits per colour are enough to recognise things and keep the image small.
        rows += bytes((raw[o] & 0xF0, raw[o + 1] & 0xF0, raw[o + 2] & 0xF0))


def piece(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)


png = b"\x89PNG\r\n\x1a\n" + piece(b"IHDR", struct.pack(">IIBBBBB", bw, bh, 8, 2, 0, 0, 0)) + \
    piece(b"IDAT", zlib.compress(bytes(rows), 9)) + piece(b"IEND", b"")
text = base64.b64encode(png).decode()
print(f"PREVIEW {name} BEGIN {w}x{h} -> {bw}x{bh}")
for i in range(0, len(text), 400):
    print(text[i:i + 400])
print(f"PREVIEW {name} END")
