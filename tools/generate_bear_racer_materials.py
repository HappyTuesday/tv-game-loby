"""Generate an original, seamless RGBA detail mask using only Python's stdlib.

R: mineral grain, G: broad stone variation, B: wood rings, A: fabric/fur fibres.
This is linear scalar data, not an sRGB colour image. No external assets.
"""
import math
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parent.parent
SIZE = 1024
OUTPUT = ROOT / "app/src/main/assets/bear-racer/surface-detail.png"


def noise(x, y, period, salt):
    x, y = x % period, y % period
    n = ((x * 374761393 + y * 668265263 + salt * 1442695041) & 0xffffffff)
    n = ((n ^ (n >> 13)) * 1274126177) & 0xffffffff
    return ((n ^ (n >> 16)) & 65535) / 65535


def broad(x, y, spacing=64, salt=3):
    fx, fy = x / spacing, y / spacing
    ix, iy = int(fx), int(fy)
    u, v = fx - ix, fy - iy
    u, v = u * u * (3 - 2 * u), v * v * (3 - 2 * v)
    period = SIZE // spacing
    a = noise(ix, iy, period, salt) * (1 - u) + noise(ix + 1, iy, period, salt) * u
    b = noise(ix, iy + 1, period, salt) * (1 - u) + noise(ix + 1, iy + 1, period, salt) * u
    return a * (1 - v) + b * v


def byte(value):
    return max(0, min(255, round(value * 255)))


def chunk(name, data):
    return struct.pack(">I", len(data)) + name + data + struct.pack(
        ">I", zlib.crc32(name + data) & 0xffffffff)


def write_png(path, pixels):
    rows = bytearray()
    for y in range(SIZE):
        rows.append(1)  # PNG Sub filter preserves data while improving compression.
        row = pixels[y * SIZE * 4:(y + 1) * SIZE * 4]
        rows.extend((v - (row[i-4] if i >= 4 else 0)) & 255 for i, v in enumerate(row))
    image = b"\x89PNG\r\n\x1a\n"
    image += chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
    image += chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")
    path.write_bytes(image)
    print(f"Generated original {SIZE} x {SIZE} linear data: {len(image)} bytes: {path}")


def generate():
    pixels = bytearray()
    for y in range(SIZE):
        for x in range(SIZE):
            grain = broad(x, y, 4, 1)
            low = broad(x, y)
            wood = .5 + .22 * math.sin(2 * math.pi * (x * 20 / SIZE + low * .8))
            fibre = .5 + .22 * math.sin(2 * math.pi * (x * 224 + y * 8) / SIZE)
            pixels.extend((byte(.30 + .32 * grain + .16 * low),
                           byte(.17 + .60 * low + .06 * grain),
                           byte(wood + (grain - .5) * .06),
                           byte(fibre + (grain - .5) * .10)))
    write_png(OUTPUT, pixels)
    normals = bytearray()
    for y in range(SIZE):
        for x in range(SIZE):
            def sample(dx, dy):
                return pixels[(((y+dy) % SIZE)*SIZE+(x+dx) % SIZE)*4] / 255
            # Central differences of the same periodic height field, not
            # unrelated channels. RG encode tangent slopes, B micro-AO, A roughness.
            dx, dy = (sample(-1, 0)-sample(1, 0))*4, (sample(0, -1)-sample(0, 1))*4
            normals.extend((byte(.5+dx), byte(.5+dy),
                            byte(.86+sample(0, 0)*.14), byte(sample(0, 0))))
    write_png(OUTPUT.with_name("surface-normal.png"), normals)


if __name__ == "__main__":
    generate()
