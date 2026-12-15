"""Generate original, seamless semantic RGBA detail & normal maps using only Python's stdlib.

surface-detail.png:
  R: mineral/asphalt aggregate & subtle weathering
  G: broad organic fBm variation for terrain & clouds (no directional stripes)
  B: wood planks & warped wood grain
  A: organic foliage clusters & soft plush weave

surface-normal.png:
  R/G: tangent-space micro-normal slopes from periodic height field
  B: micro-AO cavity factor
  A: roughness modulation centered at 0.5
"""
import math
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parent.parent
SIZE = 1024
OUTPUT = ROOT / "app/src/main/assets/bear-racer/surface-detail.png"


def h2(ix, iy, salt):
    n = ((ix * 374761393 + iy * 668265263 + salt * 1442695041) & 0xffffffff)
    n = ((n ^ (n >> 13)) * 1274126177) & 0xffffffff
    return ((n ^ (n >> 16)) & 65535) / 65535.0


def build_value_grid(period, salt):
    return [[h2(x, y, salt) for x in range(period)] for y in range(period)]


def sample_periodic(grid, period, fx, fy):
    ix = int(fx) % period
    iy = int(fy) % period
    ix1 = (ix + 1) % period
    iy1 = (iy + 1) % period
    u = fx - math.floor(fx)
    v = fy - math.floor(fy)
    # Quintic C2 interpolation avoids square grid artifacts on smooth surfaces.
    u = u * u * u * (u * (u * 6.0 - 15.0) + 10.0)
    v = v * v * v * (v * (v * 6.0 - 15.0) + 10.0)
    r0 = grid[iy]
    r1 = grid[iy1]
    a = r0[ix] * (1.0 - u) + r0[ix1] * u
    b = r1[ix] * (1.0 - u) + r1[ix1] * u
    return a * (1.0 - v) + b * v


def build_worley_grid(period, salt):
    pts = []
    for cy in range(period):
        row = []
        for cx in range(period):
            jx = .18 + .64 * h2(cx, cy, salt)
            jy = .18 + .64 * h2(cx, cy, salt + 17)
            row.append((cx + jx, cy + jy))
        pts.append(row)
    return pts


def worley_f1(pts, period, fx, fy):
    cx = int(math.floor(fx))
    cy = int(math.floor(fy))
    d1 = 9.0
    for oy in (-1, 0, 1):
        py = (cy + oy) % period
        row = pts[py]
        wy_off = cy + oy - py
        for ox in (-1, 0, 1):
            px = (cx + ox) % period
            sx, sy = row[px]
            dx = fx - (sx + cx + ox - px)
            dy = fy - (sy + wy_off)
            d = dx * dx + dy * dy
            if d < d1:
                d1 = d
    return min(1.0, math.sqrt(d1))


def clamp_byte(value):
    b = int(round(value * 255.0))
    return 0 if b < 0 else (255 if b > 255 else b)


def chunk(name, data):
    return struct.pack(">I", len(data)) + name + data + struct.pack(
        ">I", zlib.crc32(name + data) & 0xffffffff)


def write_png(path, pixels):
    rows = bytearray()
    stride = SIZE * 4
    for y in range(SIZE):
        rows.append(1)  # PNG Sub filter preserves exact scalar bytes with better compression.
        row = pixels[y * stride:(y + 1) * stride]
        rows.extend((v - (row[i - 4] if i >= 4 else 0)) & 255 for i, v in enumerate(row))
    image = b"\x89PNG\r\n\x1a\n"
    image += chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
    image += chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")
    path.write_bytes(image)
    print(f"Generated original {SIZE} x {SIZE} semantic texture: {len(image)} bytes: {path}")


def generate():
    g8 = build_value_grid(8, 11)
    g16 = build_value_grid(16, 23)
    g32 = build_value_grid(32, 37)
    g64 = build_value_grid(64, 53)
    g128 = build_value_grid(128, 71)
    w16 = build_worley_grid(16, 101)
    w32 = build_worley_grid(32, 131)
    w64 = build_worley_grid(64, 157)

    pixels = bytearray(SIZE * SIZE * 4)
    height_r = [0.0] * (SIZE * SIZE)
    inv = 1.0 / SIZE
    tau = 2.0 * math.pi

    idx = 0
    h_idx = 0
    for y in range(SIZE):
        ny = y * inv
        for x in range(SIZE):
            nx = x * inv
            # Multi-octave periodic fBm.
            fbm_low = (
                .55 * sample_periodic(g8, 8, nx * 8.0, ny * 8.0)
                + .30 * sample_periodic(g16, 16, nx * 16.0, ny * 16.0)
                + .15 * sample_periodic(g32, 32, nx * 32.0, ny * 32.0)
            )
            fbm_mid = (
                .55 * sample_periodic(g32, 32, nx * 32.0, ny * 32.0)
                + .30 * sample_periodic(g64, 64, nx * 64.0, ny * 64.0)
                + .15 * sample_periodic(g128, 128, nx * 128.0, ny * 128.0)
            )
            pebble = 1.0 - worley_f1(w64, 64, nx * 64.0, ny * 64.0)
            # R: Asphalt / stone mineral aggregate + gentle weathering patches.
            agg = .34 + .32 * fbm_mid + .22 * pebble + .12 * (fbm_low - .5)
            height_r[h_idx] = agg
            h_idx += 1

            # G: Pure multi-scale fBm for natural clouds and terrain (no parallel stripes).
            terrain = .72 * fbm_low + .28 * fbm_mid

            # B: Wood planks (4 planks across tile) + wavy wood ring grain.
            plank_pos = (nx * 4.0) % 1.0
            plank_id = int(nx * 4.0) & 3
            plank_seam = 1.0 if (plank_pos < .022 or plank_pos > .978) else 0.0
            grain_phase = tau * (nx * 18.0 + .45 * fbm_low + plank_id * .31)
            wood = (.52 + .18 * math.sin(grain_phase) + .10 * (fbm_mid - .5)) * (1.0 - .45 * plank_seam)

            # A: Cellular leaf/foliage cluster + soft fur/weave micro-variation.
            cluster = 1.0 - .65 * worley_f1(w16, 16, nx * 16.0, ny * 16.0) - .35 * worley_f1(w32, 32, nx * 32.0, ny * 32.0)
            foliage = .35 + .45 * max(0.0, cluster) + .20 * (fbm_mid - .5)

            pixels[idx] = clamp_byte(agg)
            pixels[idx + 1] = clamp_byte(terrain)
            pixels[idx + 2] = clamp_byte(wood)
            pixels[idx + 3] = clamp_byte(foliage)
            idx += 4

    write_png(OUTPUT, pixels)

    normals = bytearray(SIZE * SIZE * 4)
    n_idx = 0
    for y in range(SIZE):
        ym = ((y - 1) % SIZE) * SIZE
        yc = y * SIZE
        yp = ((y + 1) % SIZE) * SIZE
        for x in range(SIZE):
            xm = (x - 1) % SIZE
            xp = (x + 1) % SIZE
            dx = (height_r[yc + xm] - height_r[yc + xp]) * 2.6
            dy = (height_r[ym + x] - height_r[yp + x]) * 2.6
            val = height_r[yc + x]
            ao = .84 + .16 * min(1.0, val / .65)
            normals[n_idx] = clamp_byte(.5 + dx)
            normals[n_idx + 1] = clamp_byte(.5 + dy)
            normals[n_idx + 2] = clamp_byte(ao)
            normals[n_idx + 3] = clamp_byte(val)
            n_idx += 4

    write_png(OUTPUT.with_name("surface-normal.png"), normals)


if __name__ == "__main__":
    generate()
