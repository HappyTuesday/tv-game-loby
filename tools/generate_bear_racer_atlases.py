"""Generate Bear Racer 0.17.0 stylized UV atlases, hardware ETC1 mipchains,
PNG preview twins, and deterministic Bund skyline reflection strip.

Run: python tools/generate_bear_racer_atlases.py
Requires: numpy, Pillow (no external texture tools required).
"""
import hashlib
import json
import math
from pathlib import Path
import struct
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
ASSETS_OUT = ROOT / "app/src/main/assets/bear-racer"
PREVIEW_OUT = ROOT / "assets/bear-racer/atlas-preview"

ETC1_TABLES = np.array([
    [2, 8, -2, -8],
    [5, 17, -5, -17],
    [9, 29, -9, -29],
    [13, 42, -13, -42],
    [18, 60, -18, -60],
    [24, 80, -24, -80],
    [33, 106, -33, -106],
    [47, 183, -47, -183],
], dtype=np.int32)
# Maps choice index 0..3 -> (msb, lsb):
# 0:+small -> (0,0), 1:+large -> (0,1), 2:-small -> (1,0), 3:-large -> (1,1)
ETC1_LSB = np.array([0, 1, 0, 1], dtype=np.uint32)
ETC1_MSB = np.array([0, 0, 1, 1], dtype=np.uint32)


def _encode_subblock(pix_rgb):
    """Encode (N, 8, 3) uint8 pixels into best 4-bit base RGB, table idx, and 8 selector indices."""
    # Mean color quantized to 4-bit (0..15), expanded by *17
    mean = pix_rgb.mean(axis=1)
    q = np.clip(np.round(mean / 17.0), 0, 15).astype(np.int32)
    base = q * 17  # (N, 3)
    # Candidate colors for all 8 tables x 4 selectors: (N, 8, 4, 3)
    cand = np.clip(base[:, None, None, :] + ETC1_TABLES[None, :, :, None], 0, 255)
    # Squared error vs each of 8 pixels: (N, 8_tables, 8_pixels, 4_sel)
    diff = pix_rgb[:, None, :, None, :].astype(np.int32) - cand[:, :, None, :, :]
    err4 = (diff * diff).sum(axis=-1)  # (N, 8_tables, 8_pixels, 4_sel)
    best_sel_per_tbl = np.argmin(err4, axis=-1)  # (N, 8_tables, 8_pixels)
    min_err_per_tbl = np.min(err4, axis=-1).sum(axis=-1)  # (N, 8_tables)
    best_tbl = np.argmin(min_err_per_tbl, axis=-1)  # (N,)
    idx_n = np.arange(pix_rgb.shape[0])
    best_sel = best_sel_per_tbl[idx_n, best_tbl]  # (N, 8)
    best_err = min_err_per_tbl[idx_n, best_tbl]  # (N,)
    return q, best_tbl.astype(np.uint32), best_sel, best_err


def encode_etc1_level(rgb_u8):
    """Vectorized Khronos GL_ETC1_RGB8_OES individual-mode encoder for HxWx3 uint8 array."""
    h, w, _ = rgb_u8.shape
    bw = max(1, (w + 3) // 4)
    bh = max(1, (h + 3) // 4)
    pw, ph = bw * 4, bh * 4
    if pw != w or ph != h:
        padded = np.zeros((ph, pw, 3), dtype=np.uint8)
        padded[:h, :w] = rgb_u8
        if w < pw:
            padded[:h, w:] = rgb_u8[:, -1:, :]
        if h < ph:
            padded[h:, :] = padded[h - 1:h, :]
        rgb_u8 = padded
    # Reshape into blocks (bh, bw, 4_y, 4_x, 3) -> column-major pixel index idx = x*4 + y
    blocks = rgb_u8.reshape(bh, 4, bw, 4, 3).transpose(0, 2, 3, 1, 4).reshape(-1, 16, 3)
    n = blocks.shape[0]

    # Flip=0: subblock 1 = x in {0,1} (idx 0..7), subblock 2 = x in {2,3} (idx 8..15)
    f0_s1_idx = np.array([0, 1, 2, 3, 4, 5, 6, 7], dtype=np.int32)
    f0_s2_idx = np.array([8, 9, 10, 11, 12, 13, 14, 15], dtype=np.int32)
    q1_0, t1_0, sel1_0, e1_0 = _encode_subblock(blocks[:, f0_s1_idx])
    q2_0, t2_0, sel2_0, e2_0 = _encode_subblock(blocks[:, f0_s2_idx])
    err0 = e1_0 + e2_0

    # Flip=1: subblock 1 = y in {0,1} (idx 0,1,4,5,8,9,12,13), subblock 2 = y in {2,3}
    f1_s1_idx = np.array([0, 1, 4, 5, 8, 9, 12, 13], dtype=np.int32)
    f1_s2_idx = np.array([2, 3, 6, 7, 10, 11, 14, 15], dtype=np.int32)
    q1_1, t1_1, sel1_1, e1_1 = _encode_subblock(blocks[:, f1_s1_idx])
    q2_1, t2_1, sel2_1, e2_1 = _encode_subblock(blocks[:, f1_s2_idx])
    err1 = e1_1 + e2_1

    use_f1 = err1 < err0
    q1 = np.where(use_f1[:, None], q1_1, q1_0).astype(np.uint32)
    q2 = np.where(use_f1[:, None], q2_1, q2_0).astype(np.uint32)
    t1 = np.where(use_f1, t1_1, t1_0).astype(np.uint32)
    t2 = np.where(use_f1, t2_1, t2_0).astype(np.uint32)
    flip = use_f1.astype(np.uint32)

    sel = np.zeros((n, 16), dtype=np.int32)
    sel0 = np.zeros((n, 16), dtype=np.int32)
    sel0[:, f0_s1_idx] = sel1_0
    sel0[:, f0_s2_idx] = sel2_0
    sel1 = np.zeros((n, 16), dtype=np.int32)
    sel1[:, f1_s1_idx] = sel1_1
    sel1[:, f1_s2_idx] = sel2_1
    sel = np.where(use_f1[:, None], sel1, sel0)

    hi = (
        (q1[:, 0] << 28) | (q2[:, 0] << 24)
        | (q1[:, 1] << 20) | (q2[:, 1] << 16)
        | (q1[:, 2] << 12) | (q2[:, 2] << 8)
        | (t1 << 5) | (t2 << 2) | flip
    )
    lsb_bits = ETC1_LSB[sel]
    msb_bits = ETC1_MSB[sel]
    shifts = np.arange(16, dtype=np.uint32)[None, :]
    lo = np.bitwise_or.reduce(lsb_bits << shifts, axis=1) | np.bitwise_or.reduce(msb_bits << (shifts + 16), axis=1)

    out = np.empty((n, 2), dtype=">u4")
    out[:, 0] = hi
    out[:, 1] = lo
    return out.tobytes()


def write_etc1_mipchain(rgb_img, out_path, coverage_preserve=False, cutoff=0.45):
    """Write custom ETC1 mipchain container and return (sha256_hex, levels)."""
    arr = np.asarray(rgb_img.convert("RGB"), dtype=np.uint8)
    h, w, _ = arr.shape
    src_hash = hashlib.sha256(arr.tobytes()).digest()

    mips = [arr]
    ref_cov = float((arr[:, :, 0] >= cutoff * 255.0).mean()) if coverage_preserve else 0.0
    cur = arr.astype(np.float32)
    while cur.shape[0] > 1 or cur.shape[1] > 1:
        nh = max(1, cur.shape[0] // 2)
        nw = max(1, cur.shape[1] // 2)
        if cur.shape[0] >= 2 and cur.shape[1] >= 2:
            nxt = cur.reshape(nh, 2, nw, 2, 3).mean(axis=(1, 3))
        else:
            nxt = np.asarray(Image.fromarray(np.clip(cur, 0, 255).astype(np.uint8)).resize((nw, nh), Image.BILINEAR), dtype=np.float32)
        if coverage_preserve and ref_cov > 0.01 and nh >= 4 and nw >= 4:
            ch = nxt[:, :, 0] / 255.0
            lo_s, hi_s = 0.7, 2.8
            for _ in range(12):
                mid = 0.5 * (lo_s + hi_s)
                cov = float((np.clip(ch * mid, 0.0, 1.0) >= cutoff).mean())
                if cov < ref_cov:
                    lo_s = mid
                else:
                    hi_s = mid
            scale = 0.5 * (lo_s + hi_s)
            nxt = np.clip(nxt * scale, 0.0, 255.0)
        mips.append(np.clip(np.round(nxt), 0, 255).astype(np.uint8))
        cur = nxt

    chunks = [b"ETC1", struct.pack("<III", w, h, len(mips)), src_hash]
    for m in mips:
        enc = encode_etc1_level(m)
        chunks.append(struct.pack("<I", len(enc)))
        chunks.append(enc)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(b"".join(chunks))
    return src_hash.hex(), len(mips)


def fbm_tile(size, seed, octaves=(4, 8, 16, 32)):
    """Seamless periodic multi-octave noise in [0, 1]."""
    rng = np.random.default_rng(seed)
    acc = np.zeros((size, size), dtype=np.float32)
    amp = 0.5
    tot = 0.0
    yy = np.linspace(0, 1, size, endpoint=False, dtype=np.float32)[:, None]
    xx = np.linspace(0, 1, size, endpoint=False, dtype=np.float32)[None, :]
    for freq in octaves:
        grid = rng.random((freq, freq), dtype=np.float32)
        gx = xx * freq
        gy = yy * freq
        ix = np.floor(gx).astype(np.int32)
        iy = np.floor(gy).astype(np.int32)
        fx = gx - ix
        fy = gy - iy
        fx = fx * fx * (3.0 - 2.0 * fx)
        fy = fy * fy * (3.0 - 2.0 * fy)
        x0, x1 = ix % freq, (ix + 1) % freq
        y0, y1 = iy % freq, (iy + 1) % freq
        v00 = grid[y0, x0]
        v10 = grid[y0, x1]
        v01 = grid[y1, x0]
        v11 = grid[y1, x1]
        v = (v00 * (1 - fx) + v10 * fx) * (1 - fy) + (v01 * (1 - fx) + v11 * fx) * fy
        acc += v * amp
        tot += amp
        amp *= 0.52
    return acc / tot


def paint_facade_tile(size, base_rgb, mortar_rgb, win_warm, win_cool, seed, style):
    """Paint stylized architectural facade tile (512x512) with masonry, cornices & varied windows."""
    n = fbm_tile(size, seed, (6, 12, 24, 48))
    arr = np.zeros((size, size, 3), dtype=np.float32)
    for c in range(3):
        arr[:, :, c] = base_rgb[c] * (0.86 + 0.28 * n)

    # Ashlar / brick courses or curtain wall grid
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    draw = ImageDraw.Draw(img)
    rng = np.random.default_rng(seed + 17)

    if style == "neoclassical":
        # Horizontal stone courses + vertical pilasters + cornice bands
        for y in range(0, size, 32):
            draw.line([(0, y), (size, y)], fill=mortar_rgb, width=2)
        for y in (18, 176, 344, 494):
            draw.rectangle([0, y - 6, size, y + 6], fill=tuple(min(255, int(v * 1.15)) for v in base_rgb))
            draw.line([(0, y + 7), (size, y + 7)], fill=(45, 42, 38), width=3)
        # 4 cols x 3 rows arched windows
        cols, rows = 4, 3
        for r in range(rows):
            for c in range(cols):
                cx = int((c + 0.5) * size / cols)
                cy = int(r * 168 + 94)
                ww, wh = 54, 84
                x0, y0, x1, y1 = cx - ww // 2, cy - wh // 2, cx + ww // 2, cy + wh // 2
                # Deep stone surround
                draw.rectangle([x0 - 8, y0 - 8, x1 + 8, y1 + 10], fill=mortar_rgb)
                lit = rng.random() < 0.72
                col = win_warm if (lit and rng.random() < 0.85) else (win_cool if lit else (22, 28, 38))
                if lit:
                    col = tuple(int(np.clip(v * rng.uniform(0.82, 1.12), 0, 255)) for v in col)
                draw.rounded_rectangle([x0, y0, x1, y1], radius=16, fill=col)
                # Window muntins & sill
                draw.line([(cx, y0), (cx, y1)], fill=(38, 34, 30), width=3)
                draw.line([(x0, cy + 4), (x1, cy + 4)], fill=(38, 34, 30), width=3)
                draw.rectangle([x0 - 10, y1 + 2, x1 + 10, y1 + 10], fill=tuple(min(255, int(v * 1.18)) for v in base_rgb))

    elif style == "artdeco":
        # Vertical stone piers + stepped lintels
        for x in range(0, size, 64):
            draw.rectangle([x - 5, 0, x + 5, size], fill=tuple(min(255, int(v * 1.16)) for v in base_rgb))
            draw.line([(x + 6, 0), (x + 6, size)], fill=(22, 24, 28), width=2)
        for y in (16, 144, 272, 400):
            draw.rectangle([0, y - 5, size, y + 5], fill=mortar_rgb)
        for r in range(4):
            for c in range(4):
                cx = c * 128 + 64
                cy = r * 128 + 76
                x0, y0, x1, y1 = cx - 26, cy - 36, cx + 26, cy + 34
                draw.rectangle([x0 - 4, y0 - 4, x1 + 4, y1 + 4], fill=(28, 30, 36))
                lit = rng.random() < 0.68
                col = win_warm if (lit and rng.random() < 0.75) else (win_cool if lit else (20, 26, 36))
                if lit:
                    col = tuple(int(np.clip(v * rng.uniform(0.8, 1.1), 0, 255)) for v in col)
                draw.rectangle([x0, y0, x1, y1], fill=col)
                draw.line([(cx, y0), (cx, y1)], fill=(32, 34, 40), width=3)

    elif style == "brick":
        # Brick coursing + warm heritage shopfront glow at bottom
        for row, y in enumerate(range(0, size, 16)):
            draw.line([(0, y), (size, y)], fill=mortar_rgb, width=1)
            off = 16 if (row & 1) else 0
            for x in range(off, size, 32):
                draw.line([(x, y), (x, y + 16)], fill=mortar_rgb, width=1)
        for r in range(3):
            for c in range(4):
                cx = c * 128 + 64
                cy = r * 160 + 82
                x0, y0, x1, y1 = cx - 24, cy - 36, cx + 24, cy + 36
                draw.rectangle([x0 - 6, y0 - 6, x1 + 6, y1 + 6], fill=(176, 152, 126))
                lit = (r == 2) or (rng.random() < 0.65)
                col = win_warm if lit else (26, 28, 34)
                if r == 2:
                    col = (255, 198, 108)
                draw.rounded_rectangle([x0, y0, x1, y1], radius=12, fill=col)
                draw.line([(cx, y0), (cx, y1)], fill=(54, 42, 34), width=3)

    else:  # pudong modern glass curtain wall
        for x in range(0, size, 32):
            draw.line([(x, 0), (x, size)], fill=(20, 32, 52), width=3)
        for y in range(0, size, 42):
            draw.rectangle([0, y - 4, size, y + 4], fill=(24, 38, 62))
            floor_lit = rng.random() < 0.62
            for c in range(8):
                if floor_lit and rng.random() < 0.7:
                    x0 = c * 64 + 6
                    x1 = x0 + 52
                    col = win_warm if rng.random() < 0.65 else win_cool
                    col = tuple(int(np.clip(v * rng.uniform(0.75, 1.15), 0, 255)) for v in col)
                    draw.rectangle([x0, y + 6, x1, min(size - 2, y + 36)], fill=col)

    return img


def paint_bark_tile(size, seed, palm=False):
    n1 = fbm_tile(size, seed, (4, 10, 24, 48))
    n2 = fbm_tile(size, seed + 5, (8, 24, 64))
    yy = np.linspace(0, 1, size, endpoint=False)[:, None]
    xx = np.linspace(0, 1, size, endpoint=False)[None, :]
    arr = np.zeros((size, size, 3), dtype=np.float32)
    if not palm:
        furrow = np.sin((xx * 24.0 + n1 * 2.2) * math.pi * 2.0) * 0.5 + 0.5
        grain = 0.55 * furrow + 0.45 * n2
        moss = np.clip((n1 - 0.62) * 3.5, 0.0, 1.0) * 0.45
        arr[:, :, 0] = (62 + 54 * grain) * (1 - moss) + 52 * moss
        arr[:, :, 1] = (46 + 42 * grain) * (1 - moss) + 88 * moss
        arr[:, :, 2] = (34 + 30 * grain) * (1 - moss) + 42 * moss
    else:
        rings = np.sin((yy * 18.0 + n1 * 0.8) * math.pi * 2.0) * 0.5 + 0.5
        fiber = 0.5 * rings + 0.35 * n2 + 0.15 * n1
        arr[:, :, 0] = 92 + 64 * fiber
        arr[:, :, 1] = 68 + 46 * fiber
        arr[:, :, 2] = 44 + 30 * fiber
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")


def paint_rock_tile(size, seed, desert=False):
    n1 = fbm_tile(size, seed, (4, 8, 20, 48))
    n2 = fbm_tile(size, seed + 11, (6, 16, 40))
    yy = np.linspace(0, 1, size, endpoint=False)[:, None]
    strata = np.sin((yy * (10.0 if desert else 7.0) + n1 * 1.4) * math.pi * 2.0) * 0.5 + 0.5
    crack = np.clip(1.0 - np.abs(n2 - 0.5) * 16.0, 0.0, 1.0)
    arr = np.zeros((size, size, 3), dtype=np.float32)
    if desert:
        t = 0.58 * strata + 0.42 * n1
        arr[:, :, 0] = (158 + 72 * t) * (1 - 0.32 * crack)
        arr[:, :, 1] = (102 + 58 * t) * (1 - 0.34 * crack)
        arr[:, :, 2] = (62 + 38 * t) * (1 - 0.36 * crack)
    else:
        t = 0.48 * strata + 0.52 * n1
        moss = np.clip((n2 - 0.56) * 3.0, 0.0, 1.0) * 0.52
        r = (86 + 66 * t) * (1 - 0.38 * crack)
        g = (94 + 68 * t) * (1 - 0.36 * crack)
        b = (92 + 62 * t) * (1 - 0.34 * crack)
        arr[:, :, 0] = r * (1 - moss) + 64 * moss
        arr[:, :, 1] = g * (1 - moss) + 106 * moss
        arr[:, :, 2] = b * (1 - moss) + 58 * moss
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")


def paint_cactus_tile(size, seed):
    n = fbm_tile(size, seed, (6, 16, 40))
    xx = np.linspace(0, 1, size, endpoint=False)[None, :]
    yy = np.linspace(0, 1, size, endpoint=False)[:, None]
    pleat = np.cos(xx * 12.0 * math.pi * 2.0) * 0.5 + 0.5
    ridge = np.power(pleat, 4.0)
    spine_dot = (np.power(np.cos(yy * 28.0 * math.pi * 2.0) * 0.5 + 0.5, 16.0) * ridge)
    arr = np.zeros((size, size, 3), dtype=np.float32)
    arr[:, :, 0] = 36 + 38 * pleat + 18 * n + 140 * spine_dot
    arr[:, :, 1] = 74 + 68 * pleat + 22 * n + 120 * spine_dot
    arr[:, :, 2] = 38 + 34 * pleat + 14 * n + 90 * spine_dot
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")


def paint_wood_tile(size, seed):
    n = fbm_tile(size, seed, (4, 12, 32))
    yy = np.linspace(0, 1, size, endpoint=False)[:, None]
    xx = np.linspace(0, 1, size, endpoint=False)[None, :]
    grain = np.sin((yy * 32.0 + n * 3.2 + np.sin(xx * 6.0) * 0.4) * math.pi * 2.0) * 0.5 + 0.5
    arr = np.zeros((size, size, 3), dtype=np.float32)
    arr[:, :, 0] = 132 + 64 * grain + 18 * n
    arr[:, :, 1] = 88 + 48 * grain + 14 * n
    arr[:, :, 2] = 46 + 26 * grain + 10 * n
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    draw = ImageDraw.Draw(img)
    for y in range(0, size, 128):
        draw.line([(0, y), (size, y)], fill=(54, 36, 18), width=4)
    return img


def paint_concrete_tile(size, seed):
    n = fbm_tile(size, seed, (4, 12, 32, 64))
    streak = fbm_tile(size, seed + 3, (4, 16))
    arr = np.zeros((size, size, 3), dtype=np.float32)
    base = 166 + 44 * n - 24 * streak
    arr[:, :, 0] = base * 0.98
    arr[:, :, 1] = base * 1.00
    arr[:, :, 2] = base * 1.03
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    draw = ImageDraw.Draw(img)
    for y in range(64, size, 128):
        draw.line([(0, y), (size, y)], fill=(116, 122, 128), width=3)
    return img


def paint_props_tile(size):
    """Row 2 col 3: honey label + reflective cone stripes."""
    img = Image.new("RGB", (size, size), (235, 168, 42))
    draw = ImageDraw.Draw(img)
    # Top half: honey jar golden amber with cream label
    draw.rectangle([0, 0, size, size // 2], fill=(232, 162, 38))
    draw.rectangle([48, 48, size - 48, size // 2 - 48], fill=(248, 224, 164), outline=(182, 114, 24), width=8)
    # Honeycomb emblem
    cx, cy = size // 2, size // 4
    pts = [(cx + int(math.cos(a * math.pi / 3) * 44), cy + int(math.sin(a * math.pi / 3) * 44)) for a in range(6)]
    draw.polygon(pts, fill=(224, 136, 22), outline=(146, 76, 12))
    # Bottom half: orange + reflective white traffic cone bands
    draw.rectangle([0, size // 2, size, size], fill=(238, 92, 26))
    draw.rectangle([0, size // 2 + 48, size, size // 2 + 112], fill=(244, 246, 250))
    draw.rectangle([0, size // 2 + 156, size, size // 2 + 206], fill=(244, 246, 250))
    return img


def paint_car_tiles(size):
    """Row 3: (0,3) teal paint + racing stripe + #07, (1,3) carbon weave, (2,3) tire tread, (3,3) bear fur & scarf."""
    # (0,3) Racing paint with center white/gold dual stripes and clean panel lines
    t0 = Image.new("RGB", (size, size), (24, 186, 174))
    d0 = ImageDraw.Draw(t0)
    # Subtle metallic panel variation
    n = fbm_tile(size, 91, (4, 12))
    arr0 = np.asarray(t0, dtype=np.float32) * (0.94 + 0.12 * n[:, :, None])
    t0 = Image.fromarray(np.clip(arr0, 0, 255).astype(np.uint8), "RGB")
    d0 = ImageDraw.Draw(t0)
    # Dual racing stripes along center U
    d0.rectangle([size // 2 - 58, 0, size // 2 - 14, size], fill=(246, 244, 232))
    d0.rectangle([size // 2 + 14, 0, size // 2 + 58, size], fill=(246, 244, 232))
    d0.rectangle([size // 2 - 70, 0, size // 2 - 62, size], fill=(248, 206, 68))
    d0.rectangle([size // 2 + 62, 0, size // 2 + 70, size], fill=(248, 206, 68))
    # Crisp panel seam lines
    for y in (128, 384):
        d0.line([(0, y), (size, y)], fill=(12, 92, 86), width=3)
    d0.line([(84, 0), (84, size)], fill=(12, 92, 86), width=3)
    d0.line([(size - 84, 0), (size - 84, size)], fill=(12, 92, 86), width=3)

    # (1,3) Diagonal 2x2 twill carbon fiber weave
    yy, xx = np.mgrid[0:size, 0:size]
    diag = ((xx // 6) + (yy // 6)) % 4
    weft = np.where((diag < 2), 1.0, 0.55)
    sub = np.where(((xx % 6) < 4) & ((yy % 6) < 4), 1.0, 0.72)
    cval = 26 + 42 * weft * sub
    t1 = Image.fromarray(np.stack([cval * 0.96, cval, cval * 1.08], axis=-1).clip(0, 255).astype(np.uint8), "RGB")

    # (2,3) Racing tire chevron tread
    t2 = Image.new("RGB", (size, size), (42, 44, 48))
    d2 = ImageDraw.Draw(t2)
    for y in range(-64, size + 64, 36):
        d2.line([(0, y + 36), (size // 2, y)], fill=(18, 19, 22), width=11)
        d2.line([(size, y + 36), (size // 2, y)], fill=(18, 19, 22), width=11)
    d2.line([(size // 2, 0), (size // 2, size)], fill=(20, 21, 24), width=8)
    d2.line([(48, 0), (48, size)], fill=(64, 68, 74), width=4)
    d2.line([(size - 48, 0), (size - 48, size)], fill=(64, 68, 74), width=4)

    # (3,3) Soft fur weave (top) + knitted scarf red/cream stripes (bottom)
    n3 = fbm_tile(size, 97, (8, 24, 64))
    arr3 = np.zeros((size, size, 3), dtype=np.float32)
    arr3[:, :, 0] = 186 + 38 * n3
    arr3[:, :, 1] = 132 + 30 * n3
    arr3[:, :, 2] = 74 + 22 * n3
    # Bottom half: knitted scarf ribs
    knit = np.sin(np.linspace(0, 48 * math.pi, size)[None, :]) * 0.5 + 0.5
    for y in range(size // 2, size):
        stripe = ((y - size // 2) // 32) % 2 == 0
        if stripe:
            arr3[y, :, 0] = 216 + 24 * knit[0]
            arr3[y, :, 1] = 44 + 18 * knit[0]
            arr3[y, :, 2] = 36 + 16 * knit[0]
        else:
            arr3[y, :, 0] = 236 + 16 * knit[0]
            arr3[y, :, 1] = 228 + 16 * knit[0]
            arr3[y, :, 2] = 208 + 16 * knit[0]
    t3 = Image.fromarray(np.clip(arr3, 0, 255).astype(np.uint8), "RGB")
    return t0, t1, t2, t3


def build_world_albedo_atlas():
    """2048x2048 stylized 4x4 tile atlas."""
    tile = 512
    atlas = Image.new("RGB", (tile * 4, tile * 4))
    tiles = [
        # Row 0: Architecture
        (0, 0, paint_facade_tile(tile, (164, 152, 134), (92, 84, 72), (255, 206, 118), (156, 212, 245), 11, "neoclassical")),
        (1, 0, paint_facade_tile(tile, (96, 102, 112), (56, 60, 68), (255, 198, 106), (138, 196, 240), 19, "artdeco")),
        (2, 0, paint_facade_tile(tile, (148, 92, 74), (84, 58, 48), (255, 202, 110), (168, 214, 240), 27, "brick")),
        (3, 0, paint_facade_tile(tile, (34, 52, 82), (20, 32, 54), (255, 214, 128), (118, 208, 255), 35, "pudong")),
        # Row 1: Natural bark & rock
        (0, 1, paint_bark_tile(tile, 41, palm=False)),
        (1, 1, paint_bark_tile(tile, 47, palm=True)),
        (2, 1, paint_rock_tile(tile, 53, desert=False)),
        (3, 1, paint_rock_tile(tile, 59, desert=True)),
        # Row 2: Cactus, wood, concrete, props
        (0, 2, paint_cactus_tile(tile, 67)),
        (1, 2, paint_wood_tile(tile, 71)),
        (2, 2, paint_concrete_tile(tile, 79)),
        (3, 2, paint_props_tile(tile)),
    ]
    c0, c1, c2, c3 = paint_car_tiles(tile)
    tiles.extend([(0, 3, c0), (1, 3, c1), (2, 3, c2), (3, 3, c3)])
    for tx, ty, img in tiles:
        atlas.paste(img, (tx * tile, ty * tile))
    return atlas


def build_foliage_atlas():
    """1024x1024 RGB + Alpha pair with 4 stylized cutout tiles (512x512 each)."""
    tile = 512
    rgb = Image.new("RGB", (tile * 2, tile * 2), (56, 104, 48))
    alpha = Image.new("L", (tile * 2, tile * 2), 0)

    # Tile (0,0): Broadleaf tree canopy cluster (overlapping stylized leaves with dark interior + sunlit tips)
    r0 = Image.new("RGB", (tile, tile), (44, 86, 40))
    a0 = Image.new("L", (tile, tile), 0)
    dr0, da0 = ImageDraw.Draw(r0), ImageDraw.Draw(a0)
    rng = np.random.default_rng(101)
    # Place ~180 overlapping oval leaves clustered organically around center
    for i in range(185):
        rad = math.sqrt(rng.random()) * 205.0
        ang = rng.uniform(0, math.pi * 2.0)
        cx = tile * 0.5 + math.cos(ang) * rad
        cy = tile * 0.5 + math.sin(ang) * rad
        l_ang = ang + rng.uniform(-0.7, 0.7)
        rx = rng.uniform(22, 42)
        ry = rng.uniform(12, 22)
        # Outer/upper leaves brighter sunlit lime-jade; inner deeper forest green
        bright = 0.55 + 0.45 * np.clip((rad / 205.0) * 0.7 + (1.0 - cy / tile) * 0.5, 0.0, 1.0)
        col = (
            int(np.clip((48 + 78 * bright) * rng.uniform(0.9, 1.1), 24, 220)),
            int(np.clip((92 + 94 * bright) * rng.uniform(0.9, 1.08), 48, 240)),
            int(np.clip((38 + 46 * bright) * rng.uniform(0.9, 1.08), 20, 160)),
        )
        pts = []
        for k in range(10):
            ka = k * math.pi * 2.0 / 10.0
            lx = math.cos(ka) * rx
            ly = math.sin(ka) * ry
            # Pointed leaf tip
            if k == 0 or k == 5:
                lx *= 1.25
            px = cx + lx * math.cos(l_ang) - ly * math.sin(l_ang)
            py = cy + lx * math.sin(l_ang) + ly * math.cos(l_ang)
            pts.append((px, py))
        dr0.polygon(pts, fill=col)
        da0.polygon(pts, fill=255)
    rgb.paste(r0, (0, 0))
    alpha.paste(a0, (0, 0))

    # Tile (1,0): Serrated Palm Frond (central rachis stem from bottom-center to top-center + fanning leaflets)
    r1 = Image.new("RGB", (tile, tile), (48, 118, 46))
    a1 = Image.new("L", (tile, tile), 0)
    dr1, da1 = ImageDraw.Draw(r1), ImageDraw.Draw(a1)
    # Central stem
    dr1.line([(tile // 2, tile - 14), (tile // 2, 24)], fill=(96, 134, 52), width=12)
    da1.line([(tile // 2, tile - 14), (tile // 2, 24)], fill=255, width=12)
    # 16 pairs of sweeping pointed leaflets
    for i in range(16):
        t = i / 15.0
        sy = int((tile - 34) * (1 - t) + 38 * t)
        span = math.sin(t * math.pi * 0.92 + 0.14) * 218.0
        droop = 32.0 + 46.0 * (1.0 - t)
        for side in (-1, 1):
            ex = tile * 0.5 + side * span
            ey = sy - 16 + droop * 0.45
            mx = tile * 0.5 + side * span * 0.55
            my = sy - 22
            w = 13.0 * (1.0 - 0.35 * t)
            poly = [
                (tile * 0.5, sy - w * 0.5),
                (mx, my - w * 0.7),
                (ex, ey),
                (mx, my + w * 0.75),
                (tile * 0.5, sy + w * 0.5),
            ]
            bright = 0.65 + 0.35 * t
            col = (int(46 + 44 * bright), int(124 + 62 * bright), int(42 + 26 * bright))
            dr1.polygon(poly, fill=col)
            da1.polygon(poly, fill=255)
    rgb.paste(r1, (tile, 0))
    alpha.paste(a1, (tile, 0))

    # Tile (0,1): Roadside wild grass & shrub tuft (curved blades from bottom edge)
    r2 = Image.new("RGB", (tile, tile), (64, 112, 46))
    a2 = Image.new("L", (tile, tile), 0)
    dr2, da2 = ImageDraw.Draw(r2), ImageDraw.Draw(a2)
    rng2 = np.random.default_rng(202)
    for i in range(44):
        bx = rng2.uniform(54, tile - 54)
        lean = (bx - tile * 0.5) * 0.55 + rng2.uniform(-55, 55)
        h = rng2.uniform(190, 420)
        bw = rng2.uniform(14, 24)
        mx = bx + lean * 0.45
        my = tile - 10 - h * 0.55
        tx = bx + lean
        ty = tile - 10 - h
        poly = [(bx - bw, tile - 6), (mx - bw * 0.5, my), (tx, ty), (mx + bw * 0.5, my), (bx + bw, tile - 6)]
        warm = rng2.uniform(0.0, 1.0)
        col = (int(66 + 68 * warm), int(116 + 64 * (1 - 0.3 * warm)), int(40 + 26 * (1 - warm)))
        dr2.polygon(poly, fill=col)
        da2.polygon(poly, fill=255)
    rgb.paste(r2, (0, tile))
    alpha.paste(a2, (0, tile))

    # Tile (1,1): Top-half desert dry scrub / sagebrush; bottom-left soft particle puff; bottom-right leaf sprite
    r3 = Image.new("RGB", (tile, tile), (156, 134, 86))
    a3 = Image.new("L", (tile, tile), 0)
    dr3, da3 = ImageDraw.Draw(r3), ImageDraw.Draw(a3)
    rng3 = np.random.default_rng(303)
    # Desert scrub twigs (upper half y in 16..244)
    for i in range(36):
        bx = rng3.uniform(72, tile - 72)
        lean = (bx - tile * 0.5) * 0.75 + rng3.uniform(-45, 45)
        h = rng3.uniform(100, 210)
        tx, ty = bx + lean, 244 - h
        col = (int(142 + rng3.uniform(-16, 26)), int(132 + rng3.uniform(-14, 22)), int(76 + rng3.uniform(-12, 18)))
        dr3.line([(bx, 244), (tx, ty)], fill=col, width=10)
        da3.line([(bx, 244), (tx, ty)], fill=255, width=10)
        # Small desert leaf clumps on twig tips
        dr3.ellipse([tx - 16, ty - 14, tx + 16, ty + 14], fill=(134, 146, 86))
        da3.ellipse([tx - 16, ty - 14, tx + 16, ty + 14], fill=255)
    # Bottom-left soft dust/mist puff (x in 0..256, y in 256..512)
    yy, xx = np.mgrid[0:256, 0:256]
    dist = np.hypot((xx - 128) / 112.0, (yy - 128) / 112.0)
    puff = np.clip(1.0 - dist * dist, 0.0, 1.0) ** 1.6
    puff_rgb = np.full((256, 256, 3), 245, dtype=np.uint8)
    r3.paste(Image.fromarray(puff_rgb, "RGB"), (0, 256))
    a3.paste(Image.fromarray((puff * 255).astype(np.uint8), "L"), (0, 256))
    # Bottom-right crisp falling leaf / petal sprite (x in 256..512, y in 256..512)
    lx, ly = 384, 384
    leaf_poly = [(lx - 80, ly), (lx - 24, ly - 54), (lx + 84, ly), (lx - 24, ly + 54)]
    dr3.polygon(leaf_poly, fill=(242, 234, 214))
    da3.polygon(leaf_poly, fill=255)

    rgb.paste(r3, (tile, tile))
    alpha.paste(a3, (tile, tile))
    return rgb, alpha


def build_bund_skyline_reflection():
    """Deterministic 2048x64 RGBA reflection strip matching BearRacerCourse level 3 Pudong skyline."""
    w, h = 2048, 64
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    # Level 3 goal is 2120m (+360m buffer -> ~2480m mapped across 2048 texels)
    z_max = 2480.0
    for z in range(0, int(z_max), 34):
        idx = z // 34
        is_pearl = (z >= 1000 and z < 1034)
        u0 = int((z / z_max) * w)
        if is_pearl:
            # Oriental Pearl Tower silhouette + glowing magenta/pink spheres
            cx = min(w - 1, u0 + 8)
            draw.line([(cx, h - 1), (cx, 4)], fill=(120, 140, 185, 220), width=3)
            draw.ellipse([cx - 8, 22, cx + 8, 36], fill=(255, 118, 178, 255))
            draw.ellipse([cx - 6, 10, cx + 6, 20], fill=(255, 146, 204, 255))
            draw.line([(cx, 2), (cx, 10)], fill=(255, 210, 236, 255), width=2)
            continue
        bh = 22 + ((idx * 17) % 34)
        bw = 10 + ((idx * 7) % 10)
        x0 = max(0, u0)
        x1 = min(w - 1, u0 + bw)
        y0 = max(2, h - bh)
        # Dark midnight blue-slate skyscraper body
        draw.rectangle([x0, y0, x1, h - 1], fill=(22, 30, 48, 230))
        # Warm amber & cyan window dots along building height
        for wy in range(y0 + 3, h - 3, 4):
            for wx in range(x0 + 2, x1 - 1, 3):
                hval = ((wx * 73856093) ^ (wy * 19349663) ^ (idx * 83492791)) & 15
                if hval < 6:
                    col = (255, 198, 96, 255) if hval < 4 else (112, 206, 255, 245)
                    draw.point((wx, wy), fill=col)
    # Soft vertical blur slightly to emulate gentle water reflection shimmer
    img = img.filter(ImageFilter.GaussianBlur(radius=0.6))
    return img


def main():
    ASSETS_OUT.mkdir(parents=True, exist_ok=True)
    PREVIEW_OUT.mkdir(parents=True, exist_ok=True)

    world = build_world_albedo_atlas()
    world_png = PREVIEW_OUT / "world-albedo-atlas.png"
    world.save(world_png, optimize=True)
    world_hash, world_mips = write_etc1_mipchain(world, ASSETS_OUT / "world-albedo-atlas.etc1")

    fol_rgb, fol_alpha = build_foliage_atlas()
    fol_rgb_png = PREVIEW_OUT / "foliage-rgb.png"
    fol_alpha_png = PREVIEW_OUT / "foliage-alpha.png"
    fol_rgb.save(fol_rgb_png, optimize=True)
    fol_alpha_rgb = Image.merge("RGB", (fol_alpha, fol_alpha, fol_alpha))
    fol_alpha_rgb.save(fol_alpha_png, optimize=True)
    fol_rgb_hash, fol_rgb_mips = write_etc1_mipchain(fol_rgb, ASSETS_OUT / "foliage-rgb.etc1")
    fol_alpha_hash, fol_alpha_mips = write_etc1_mipchain(
        fol_alpha_rgb, ASSETS_OUT / "foliage-alpha.etc1", coverage_preserve=True, cutoff=0.45
    )

    refl = build_bund_skyline_reflection()
    refl_path = ASSETS_OUT / "bund-skyline-refl.png"
    refl.save(refl_path, optimize=True)

    manifest = {
        "world-albedo-atlas": {
            "width": world.width, "height": world.height, "levels": world_mips,
            "sha256": world_hash, "etc1Bytes": (ASSETS_OUT / "world-albedo-atlas.etc1").stat().st_size,
        },
        "foliage-rgb": {
            "width": fol_rgb.width, "height": fol_rgb.height, "levels": fol_rgb_mips,
            "sha256": fol_rgb_hash, "etc1Bytes": (ASSETS_OUT / "foliage-rgb.etc1").stat().st_size,
        },
        "foliage-alpha": {
            "width": fol_alpha.width, "height": fol_alpha.height, "levels": fol_alpha_mips,
            "sha256": fol_alpha_hash, "etc1Bytes": (ASSETS_OUT / "foliage-alpha.etc1").stat().st_size,
        },
        "bund-skyline-refl": {
            "width": refl.width, "height": refl.height, "pngBytes": refl_path.stat().st_size,
        },
    }
    (PREVIEW_OUT / "atlas-manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
