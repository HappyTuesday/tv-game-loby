"""Generate Bear Racer 0.17.0 BRM3 scenery Prefabs in Blender 3.3+ with BVH vertex AO
and UV coordinates mapped into world-albedo-atlas (4x4) and foliage-atlas (2x2).

Run:
  blender --background --python tools/model_bear_racer_scenery.py
Outputs:
  app/src/main/assets/bear-racer/props/*.brm  (BRM3, 16 floats / vertex)
  docs/reviews/bear-racer-0.17.0-assets.md    (Asset record card per gamefx-atlas standard)
"""
import math
import os
from pathlib import Path
import struct
import bpy
import bmesh
from mathutils import Vector, Matrix
from mathutils.bvhtree import BVHTree

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "app/src/main/assets/bear-racer/props"
REPORT_PATH = ROOT / "docs/reviews/bear-racer-0.17.0-assets.md"

PAINT, ROAD, STONE, WOOD, WATER = 0, 1, 2, 3, 4
FUR, RUBBER, METAL, GROUND, FOLIAGE, CONTACT, LIGHTPOOL = 5, 6, 7, 8, 9, 10, 11

# Deterministic 20-ray upper hemisphere directions for BVH AO baking
AO_RAYS = []
for _ring in range(3):
    _elev = math.radians(18.0 + _ring * 24.0)
    _count = (8, 7, 5)[_ring]
    for _k in range(_count):
        _az = (_k + 0.5 * _ring) * (2.0 * math.pi / _count)
        AO_RAYS.append(Vector((
            math.cos(_az) * math.cos(_elev),
            math.sin(_az) * math.cos(_elev),
            math.sin(_elev),
        )).normalized())


def tile_uv(tx, ty, grid, u, v, pad=0.006):
    """Map local [0, 1] UV into padded tile (tx, ty) of a grid x grid atlas."""
    step = 1.0 / grid
    u0 = tx * step + pad
    u1 = (tx + 1) * step - pad
    v0 = ty * step + pad
    v1 = (ty + 1) * step - pad
    return (u0 + max(0.0, min(1.0, u)) * (u1 - u0),
            v0 + max(0.0, min(1.0, v)) * (v1 - v0))


def bvh_ao(bvh, pos, normal, dist=1.8):
    """Deterministic upper-hemisphere occlusion in [0.42, 1.0]."""
    if bvh is None:
        return 1.0
    n = normal.normalized()
    up = Vector((0, 0, 1)) if abs(n.z) < 0.92 else Vector((1, 0, 0))
    t = n.cross(up).normalized()
    b = n.cross(t).normalized()
    origin = pos + n * 0.025
    hits = 0
    for r in AO_RAYS:
        d = (t * r.x + b * r.y + n * r.z).normalized()
        loc, _, _, _ = bvh.ray_cast(origin, d, dist)
        if loc is not None:
            hits += 1
    return 1.0 - 0.54 * (hits / len(AO_RAYS))


def export_brm3(parts, out_path, bake_ao=True):
    """Export list of dicts {bm, kind, rough, metal, scale, glow, tint} to BRM3 (16 floats).
    Blender coords (X, Y, Z-up) -> Game coords (X, Z, Y) where +Y is up, +Z is forward.
    """
    # Build combined BVH for self-occlusion baking
    bvh = None
    if bake_ao:
        comb_verts = []
        comb_polys = []
        v_off = 0
        for p in parts:
            bm = p["bm"]
            bm.verts.ensure_lookup_table()
            bm.verts.index_update()
            bm.faces.ensure_lookup_table()
            for v in bm.verts:
                comb_verts.append(v.co.copy())
            for f in bm.faces:
                comb_polys.append(tuple(v.index + v_off for v in f.verts))
            v_off += len(bm.verts)
        if comb_polys:
            bvh = BVHTree.FromPolygons(comb_verts, comb_polys)

    floats = []
    min_b = [1e9, 1e9, 1e9]
    max_b = [-1e9, -1e9, -1e9]

    for p in parts:
        bm = p["bm"]
        uv_layer = bm.loops.layers.uv.verify()
        bmesh.ops.triangulate(bm, faces=bm.faces[:])
        bm.normal_update()
        kind = float(p["kind"])
        rough = float(p["rough"])
        metal = float(p["metal"])
        scale = float(p.get("scale", 1.0))
        glow = float(p.get("glow", 0.0))
        tint = p.get("tint", (1.0, 1.0, 1.0))
        flat = p.get("flat", False)

        for f in bm.faces:
            fn = f.normal
            for loop in f.loops:
                v = loop.vert
                co = v.co
                n = fn if flat else (v.normal if v.normal.length > 1e-5 else fn)
                ao = bvh_ao(bvh, co, n) if bake_ao else 1.0
                # Convert Blender (x, y, z-up) -> Game (x, z-up -> y, y-fwd -> z)
                gx, gy, gz = co.x, co.z, co.y
                nx, ny, nz = n.x, n.z, n.y
                nlen = math.sqrt(nx * nx + ny * ny + nz * nz)
                if nlen > 1e-5:
                    nx, ny, nz = nx / nlen, ny / nlen, nz / nlen
                else:
                    nx, ny, nz = 0.0, 1.0, 0.0
                uv = loop[uv_layer].uv
                r = max(0.0, min(1.0, tint[0] * ao))
                g = max(0.0, min(1.0, tint[1] * ao))
                b = max(0.0, min(1.0, tint[2] * ao))
                floats.extend([gx, gy, gz, nx, ny, nz, r, g, b, glow, kind, rough, metal, scale, uv.x, uv.y])
                for i, val in enumerate((gx, gy, gz)):
                    if val < min_b[i]: min_b[i] = val
                    if val > max_b[i]: max_b[i] = val
        bm.free()

    vcount = len(floats) // 16
    assert vcount >= 3 and vcount % 3 == 0 and vcount <= 60000, f"Bad vertex count {vcount} for {out_path}"
    buf = bytearray(b"BRM3")
    buf.extend(struct.pack("<I", vcount))
    buf.extend(struct.pack(f"<{len(floats)}f", *floats))
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(buf)
    return {
        "file": out_path.name,
        "vertices": vcount,
        "tris": vcount // 3,
        "bytes": len(buf),
        "bounds": (tuple(round(x, 2) for x in min_b), tuple(round(x, 2) for x in max_b)),
    }


def make_tube_segment(bm, uv_layer, pts, radii, sides, tx, ty, grid=4, v_repeat=1.0):
    """Extrude curved tapered tube along list of 3D Vector points with clean cylindrical UV."""
    rings = []
    for idx, (pt, rad) in enumerate(zip(pts, radii)):
        if idx == 0:
            tangent = (pts[1] - pts[0]).normalized()
        elif idx == len(pts) - 1:
            tangent = (pts[-1] - pts[-2]).normalized()
        else:
            tangent = (pts[idx + 1] - pts[idx - 1]).normalized()
        ref = Vector((1, 0, 0)) if abs(tangent.x) < 0.85 else Vector((0, 1, 0))
        u_ax = tangent.cross(ref).normalized()
        v_ax = tangent.cross(u_ax).normalized()
        ring = []
        for s in range(sides):
            a = s * 2.0 * math.pi / sides
            offset = (u_ax * math.cos(a) + v_ax * math.sin(a)) * rad
            ring.append(bm.verts.new(pt + offset))
        rings.append(ring)

    n_seg = len(rings) - 1
    for i in range(n_seg):
        v0 = (i / n_seg) * v_repeat % 1.0
        v1 = ((i + 1) / n_seg) * v_repeat
        if v1 > 1.0:
            v1 = 1.0
        for s in range(sides):
            sn = (s + 1) % sides
            u0 = s / sides
            u1 = (s + 1) / sides
            f = bm.faces.new((rings[i][s], rings[i][sn], rings[i + 1][sn], rings[i + 1][s]))
            uvs = [tile_uv(tx, ty, grid, u0, v0), tile_uv(tx, ty, grid, u1, v0),
                   tile_uv(tx, ty, grid, u1, v1), tile_uv(tx, ty, grid, u0, v1)]
            for loop, uv in zip(f.loops, uvs):
                loop[uv_layer].uv = uv


def add_clipped_card(bm, uv_layer, center, right, up, w, h, tx, ty, grid=2, v_range=(0.0, 1.0), double_sided=False):
    """Add compact octagon-clipped card (trims corner overdraw!) mapped to foliage tile."""
    # Octagon corners in [-0.5, 0.5] x [-0.5, 0.5]
    pts2d = [(-0.22, -0.5), (0.22, -0.5), (0.5, -0.22), (0.5, 0.22),
             (0.22, 0.5), (-0.22, 0.5), (-0.5, 0.22), (-0.5, -0.22)]
    verts = [bm.verts.new(center + right * (px * w) + up * (py * h)) for px, py in pts2d]
    v0, v1 = v_range
    f = bm.faces.new(verts)
    for loop, (px, py) in zip(f.loops, pts2d):
        u = px + 0.5
        v = v0 + (0.5 - py) * (v1 - v0)  # image top = v0, bottom = v1
        loop[uv_layer].uv = tile_uv(tx, ty, grid, u, v, pad=0.008)
    if double_sided:
        verts2 = [bm.verts.new(center + right * (px * w) + up * (py * h)) for px, py in reversed(pts2d)]
        f2 = bm.faces.new(verts2)
        for loop, (px, py) in zip(f2.loops, reversed(pts2d)):
            u = px + 0.5
            v = v0 + (0.5 - py) * (v1 - v0)
            loop[uv_layer].uv = tile_uv(tx, ty, grid, u, v, pad=0.008)


def add_uv_box(bm, uv_layer, cx, cy, cz, sx, sy, sz, tx, ty, grid=4, roof_tx=None, roof_ty=None):
    """Box in Blender space (cz = bottom, cz+sz = top) with crisp facade UV on all 4 walls."""
    x0, x1 = cx - sx * 0.5, cx + sx * 0.5
    y0, y1 = cy - sy * 0.5, cy + sy * 0.5
    z0, z1 = cz, cz + sz
    # 4 side walls with upright UV (top of wall -> v=0, bottom -> v=1)
    walls = [
        ((x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1)),
        ((x1, y0, z0), (x1, y1, z0), (x1, y1, z1), (x1, y0, z1)),
        ((x1, y1, z0), (x0, y1, z0), (x0, y1, z1), (x1, y1, z1)),
        ((x0, y1, z0), (x0, y0, z0), (x0, y0, z1), (x0, y1, z1)),
    ]
    for p0, p1, p2, p3 in walls:
        vs = [bm.verts.new(Vector(p)) for p in (p0, p1, p2, p3)]
        f = bm.faces.new(vs)
        uvs = [tile_uv(tx, ty, grid, 0, 1), tile_uv(tx, ty, grid, 1, 1),
               tile_uv(tx, ty, grid, 1, 0), tile_uv(tx, ty, grid, 0, 0)]
        for loop, uv in zip(f.loops, uvs):
            loop[uv_layer].uv = uv
    rtx = tx if roof_tx is None else roof_tx
    rty = ty if roof_ty is None else roof_ty
    top = [bm.verts.new(Vector(p)) for p in ((x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1))]
    ft = bm.faces.new(top)
    for loop, uv in zip(ft.loops, [tile_uv(rtx, rty, grid, 0.1, 0.1), tile_uv(rtx, rty, grid, 0.9, 0.1),
                                    tile_uv(rtx, rty, grid, 0.9, 0.9), tile_uv(rtx, rty, grid, 0.1, 0.9)]):
        loop[uv_layer].uv = uv


def build_canopy_tree():
    """Huajiang / Coast hero gnarled branching tree (trunk + separate A2C cutout foliage)."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.verify()
    # Main trunk grounded at z = -0.20m
    trunk_pts = [Vector((0, 0, -0.20)), Vector((0.05, 0.02, 0.8)), Vector((-0.06, -0.04, 2.0)), Vector((0.02, 0.04, 3.1))]
    make_tube_segment(bm, uv, trunk_pts, [0.42, 0.30, 0.23, 0.15], 7, 0, 1, 4)
    # 3 organic limbs branching outward
    limbs = [
        ([Vector((0.0, 0.0, 2.2)), Vector((0.75, 0.35, 3.1)), Vector((1.35, 0.55, 3.85))], [0.16, 0.11, 0.06]),
        ([Vector((-0.04, -0.02, 2.4)), Vector((-0.85, 0.25, 3.3)), Vector((-1.40, 0.40, 4.05))], [0.15, 0.10, 0.06]),
        ([Vector((0.02, 0.02, 2.7)), Vector((0.15, -0.82, 3.6)), Vector((0.22, -1.35, 4.35))], [0.14, 0.09, 0.05]),
    ]
    for pts, rads in limbs:
        make_tube_segment(bm, uv, pts, rads, 5, 0, 1, 4)
    rec_t = export_brm3([{"bm": bm, "kind": WOOD, "rough": 0.88, "metal": 0.0, "tint": (0.95, 0.92, 0.88)}],
                        OUT_DIR / "canopy-trunk.brm", bake_ao=True)

    # Foliage clusters: 11 clipped octagon cards around limb tips (double-sided disabled since GL_CULL_FACE is off)
    bmf = bmesh.new()
    uvf = bmf.loops.layers.uv.verify()
    clusters = [
        (Vector((0.0, 0.0, 4.35)), 3.2, 2.9, 0.0, 0.12),
        (Vector((0.0, 0.0, 4.40)), 3.1, 2.8, math.pi * 0.5, -0.10),
        (Vector((1.25, 0.50, 3.85)), 2.5, 2.3, 0.4, 0.22),
        (Vector((1.25, 0.50, 3.85)), 2.4, 2.2, 1.95, -0.18),
        (Vector((-1.30, 0.38, 4.00)), 2.6, 2.4, -0.35, 0.20),
        (Vector((-1.30, 0.38, 4.00)), 2.5, 2.3, 1.25, -0.16),
        (Vector((0.20, -1.25, 4.25)), 2.5, 2.3, 0.8, 0.15),
        (Vector((0.20, -1.25, 4.25)), 2.4, 2.2, 2.35, -0.14),
        (Vector((0.0, 0.95, 3.70)), 2.5, 2.2, 0.1, -0.22),
        (Vector((0.0, 0.0, 5.10)), 2.4, 2.0, 0.78, 0.48),
    ]
    for pos, w, h, yaw, tilt in clusters:
        right = Vector((math.cos(yaw), math.sin(yaw), 0.0))
        fwd = Vector((-math.sin(yaw), math.cos(yaw), 0.0))
        up = (Vector((0, 0, 1)) * math.cos(tilt) + fwd * math.sin(tilt)).normalized()
        add_clipped_card(bmf, uvf, pos, right, up, w, h, 0, 0, grid=2)
    rec_f = export_brm3([{"bm": bmf, "kind": FOLIAGE, "rough": 0.76, "metal": 0.0, "tint": (1.0, 1.0, 1.0)}],
                        OUT_DIR / "canopy-foliage.brm", bake_ao=False)
    return [rec_t, rec_f]


def build_shrub_tuft(name, ty_v_range, tx, ty, tint):
    """3-plane star-crossed roadside grass/scrub tuft (compact octagon cards)."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.verify()
    for i in range(3):
        yaw = i * math.pi / 3.0
        right = Vector((math.cos(yaw), math.sin(yaw), 0.0))
        up = Vector((0.0, 0.0, 1.0))
        add_clipped_card(bm, uv, Vector((0, 0, 0.42)), right, up, 1.25, 0.96, tx, ty, grid=2, v_range=ty_v_range)
    return export_brm3([{"bm": bm, "kind": FOLIAGE, "rough": 0.80, "metal": 0.0, "tint": tint}],
                       OUT_DIR / f"{name}.brm", bake_ao=False)


def build_rock(name, tx, ty, scale_xyz, seed, tint):
    """Sculpted angular stratified rock cluster grounded at z = -0.25m."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.verify()
    bmesh.ops.create_icosphere(bm, subdivisions=2, radius=1.0)
    for v in bm.verts:
        p = v.co
        # Deterministic angular faceting + horizontal strata pinch
        n1 = math.sin(p.x * 3.1 + seed) * math.cos(p.y * 2.7 - seed * 0.7) * 0.18
        n2 = math.sin(p.z * 5.2 + p.x * 2.1 + seed) * 0.10
        r = 1.0 + n1 + n2
        v.co = Vector((p.x * scale_xyz[0] * r, p.y * scale_xyz[1] * r, max(-0.35, (p.z * 0.72 + 0.42) * scale_xyz[2] * r)))
    # Box/cylindrical UV mapping onto rock tile
    for f in bm.faces:
        for loop in f.loops:
            c = loop.vert.co
            ang = (math.atan2(c.y, c.x) / (2.0 * math.pi)) % 1.0
            vv = max(0.0, min(1.0, 1.0 - (c.z + 0.35) / (scale_xyz[2] * 1.45)))
            loop[uv].uv = tile_uv(tx, ty, 4, ang, vv)
    return export_brm3([{"bm": bm, "kind": STONE, "rough": 0.86, "metal": 0.0, "tint": tint, "flat": True}],
                       OUT_DIR / f"{name}.brm", bake_ao=True)


def build_palm():
    """Curved segmented palm trunk + 8 arched serrated frond cards."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.verify()
    pts = []
    rads = []
    for i in range(9):
        t = i / 8.0
        lean = math.sin(t * math.pi * 0.65) * 0.95
        pts.append(Vector((lean, lean * 0.25, -0.18 + t * 5.65)))
        rads.append(0.32 * (1.0 - 0.52 * t))
    make_tube_segment(bm, uv, pts, rads, 7, 1, 1, 4, v_repeat=1.0)
    # Coconut cluster under crown
    top = pts[-1]
    for k in range(3):
        a = k * 2.0 * math.pi / 3.0
        res = bmesh.ops.create_icosphere(bm, subdivisions=1, radius=0.16,
                                         matrix=Matrix.Translation(top + Vector((math.cos(a) * 0.22, math.sin(a) * 0.22, -0.18))))
        for v in res["verts"]:
            for l in v.link_loops:
                l[uv].uv = tile_uv(1, 1, 4, 0.5, 0.5)
    rec_t = export_brm3([{"bm": bm, "kind": WOOD, "rough": 0.84, "metal": 0.0, "tint": (0.98, 0.94, 0.88)}],
                        OUT_DIR / "palm-trunk.brm", bake_ao=True)

    # 8 arched 3-segment curved frond strips radiating from `top`
    bmf = bmesh.new()
    uvf = bmf.loops.layers.uv.verify()
    for i in range(8):
        ang = i * (2.0 * math.pi / 8.0) + (0.2 if (i & 1) else 0.0)
        dir_xy = Vector((math.cos(ang), math.sin(ang), 0.0))
        side_xy = Vector((-math.sin(ang), math.cos(ang), 0.0))
        elev_boost = 0.24 if (i & 1) else -0.04
        segs = [
            (0.00, 0.05, 0.34, 1.00),
            (1.05, 0.52 + elev_boost, 0.92, 0.66),
            (2.15, 0.36 + elev_boost * 0.7, 0.96, 0.33),
            (3.15, -0.45 + elev_boost * 0.4, 0.32, 0.02),
        ]
        rows = []
        for dist, dz, hw, v_coord in segs:
            c = top + dir_xy * dist + Vector((0, 0, dz))
            vl = bmf.verts.new(c - side_xy * hw)
            vr = bmf.verts.new(c + side_xy * hw)
            rows.append((vl, vr, v_coord))
        for k in range(len(rows) - 1):
            l0, r0, v0 = rows[k]
            l1, r1, v1 = rows[k + 1]
            f = bmf.faces.new((l0, r0, r1, l1))
            uvs = [tile_uv(1, 0, 2, 0.04, v0, pad=0.006), tile_uv(1, 0, 2, 0.96, v0, pad=0.006),
                   tile_uv(1, 0, 2, 0.96, v1, pad=0.006), tile_uv(1, 0, 2, 0.04, v1, pad=0.006)]
            for loop, uvc in zip(f.loops, uvs):
                loop[uvf].uv = uvc
    rec_f = export_brm3([{"bm": bmf, "kind": FOLIAGE, "rough": 0.72, "metal": 0.0, "tint": (1.0, 1.0, 1.0)}],
                        OUT_DIR / "palm-foliage.brm", bake_ao=False)
    return [rec_t, rec_f]


def build_cactus():
    """Ribbed 10-pleat saguaro cactus with two curved arms and rounded caps."""
    bm = bmesh.new()
    uv = bm.loops.layers.uv.verify()
    # Main stem grounded at z=-0.18
    make_tube_segment(bm, uv,
                      [Vector((0, 0, -0.18)), Vector((0, 0, 1.4)), Vector((0, 0, 3.2)), Vector((0, 0, 4.1)), Vector((0, 0, 4.35))],
                      [0.40, 0.42, 0.40, 0.34, 0.06], 10, 0, 2, 4)
    # Left arm
    make_tube_segment(bm, uv,
                      [Vector((-0.30, 0, 1.85)), Vector((-0.88, 0, 1.92)), Vector((-1.10, 0, 2.25)), Vector((-1.12, 0, 3.35)), Vector((-1.12, 0, 3.55))],
                      [0.24, 0.25, 0.25, 0.22, 0.05], 8, 0, 2, 4)
    # Right arm
    make_tube_segment(bm, uv,
                      [Vector((0.30, 0, 2.25)), Vector((0.84, 0, 2.34)), Vector((1.05, 0, 2.66)), Vector((1.06, 0, 3.65)), Vector((1.06, 0, 3.85))],
                      [0.23, 0.24, 0.24, 0.21, 0.05], 8, 0, 2, 4)
    return export_brm3([{"bm": bm, "kind": GROUND, "rough": 0.78, "metal": 0.0, "tint": (0.96, 1.0, 0.94)}],
                       OUT_DIR / "cactus-hero.brm", bake_ao=True)


def build_bund_buildings():
    """3 heritage Bund facade modules + Pudong skyscraper + Oriental Pearl Tower."""
    records = []

    # Facade A: Neoclassical with stepped cornice & green copper dome cupola
    bm = bmesh.new(); uv = bm.loops.layers.uv.verify()
    add_uv_box(bm, uv, 0, 0, -0.2, 12.0, 10.0, 16.5, 0, 0, 4, roof_tx=2, roof_ty=2)
    add_uv_box(bm, uv, 0, 0, 16.1, 12.6, 10.6, 0.9, 2, 2, 4)
    # Rooftop clock/dome pedestal
    add_uv_box(bm, uv, 0, 0, 17.0, 4.6, 4.6, 3.2, 0, 0, 4)
    bm_dome = bmesh.new(); uvd = bm_dome.loops.layers.uv.verify()
    bmesh.ops.create_uvsphere(bm_dome, u_segments=12, v_segments=6, radius=2.1,
                              matrix=Matrix.Translation(Vector((0, 0, 20.2))))
    for f in bm_dome.faces:
        for l in f.loops:
            l[uvd].uv = tile_uv(2, 2, 4, 0.5, 0.5)
    records.append(export_brm3([
        {"bm": bm, "kind": STONE, "rough": 0.74, "metal": 0.0, "tint": (0.86, 0.84, 0.80), "flat": True},
        {"bm": bm_dome, "kind": METAL, "rough": 0.45, "metal": 0.55, "tint": (0.24, 0.52, 0.46)},
    ], OUT_DIR / "bund-facade-a.brm", bake_ao=True))

    # Facade B: Art-Deco stepped tower with pyramid spire
    bm = bmesh.new(); uv = bm.loops.layers.uv.verify()
    add_uv_box(bm, uv, 0, 0, -0.2, 11.5, 10.0, 19.0, 1, 0, 4, roof_tx=2, roof_ty=2)
    add_uv_box(bm, uv, 0, 0, 18.8, 7.2, 6.8, 5.2, 1, 0, 4, roof_tx=2, roof_ty=2)
    # Pyramid spire
    bm_sp = bmesh.new(); uvsp = bm_sp.loops.layers.uv.verify()
    bmesh.ops.create_cone(bm_sp, cap_ends=True, cap_tris=False, segments=4, radius1=3.2, radius2=0.05, depth=5.4,
                          matrix=Matrix.Translation(Vector((0, 0, 26.7))) @ Matrix.Rotation(math.pi * 0.25, 4, 'Z'))
    for f in bm_sp.faces:
        for l in f.loops:
            l[uvsp].uv = tile_uv(2, 2, 4, 0.5, 0.5)
    records.append(export_brm3([
        {"bm": bm, "kind": STONE, "rough": 0.68, "metal": 0.08, "tint": (0.82, 0.84, 0.88), "flat": True},
        {"bm": bm_sp, "kind": METAL, "rough": 0.42, "metal": 0.50, "tint": (0.28, 0.48, 0.44), "flat": True},
    ], OUT_DIR / "bund-facade-b.brm", bake_ao=True))

    # Facade C: Brick terracotta heritage block with pitched cornice
    bm = bmesh.new(); uv = bm.loops.layers.uv.verify()
    add_uv_box(bm, uv, 0, 0, -0.2, 12.2, 10.0, 14.8, 2, 0, 4, roof_tx=2, roof_ty=2)
    add_uv_box(bm, uv, 0, 0, 14.5, 12.8, 10.6, 0.8, 2, 2, 4)
    records.append(export_brm3([
        {"bm": bm, "kind": STONE, "rough": 0.82, "metal": 0.0, "tint": (0.88, 0.82, 0.78), "flat": True},
    ], OUT_DIR / "bund-facade-c.brm", bake_ao=True))

    # Pudong modern glass skyscraper
    bm = bmesh.new(); uv = bm.loops.layers.uv.verify()
    add_uv_box(bm, uv, 0, 0, -0.2, 14.0, 14.0, 46.0, 3, 0, 4, roof_tx=3, roof_ty=0)
    add_uv_box(bm, uv, 0, 0, 45.8, 9.5, 9.5, 11.0, 3, 0, 4, roof_tx=3, roof_ty=0)
    bm_top = bmesh.new(); uvt = bm_top.loops.layers.uv.verify()
    add_uv_box(bm_top, uvt, 0, 0, 56.8, 9.8, 9.8, 0.9, 3, 0, 4)
    records.append(export_brm3([
        {"bm": bm, "kind": METAL, "rough": 0.28, "metal": 0.45, "tint": (0.88, 0.92, 1.0), "flat": True},
        {"bm": bm_top, "kind": PAINT, "rough": 0.2, "metal": 0.0, "glow": 0.85, "tint": (0.45, 0.82, 1.0), "flat": True},
    ], OUT_DIR / "pudong-tower.brm", bake_ao=False))

    # Oriental Pearl Tower (signature Pudong landmark)
    bm_body = bmesh.new(); uvb = bm_body.loops.layers.uv.verify()
    # 3 slanted tripod struts + 3 vertical columns
    for i in range(3):
        a = i * 2.0 * math.pi / 3.0
        make_tube_segment(bm_body, uvb,
                          [Vector((math.cos(a) * 11.0, math.sin(a) * 11.0, -0.2)),
                           Vector((math.cos(a) * 4.5, math.sin(a) * 4.5, 18.0))],
                          [1.4, 1.1], 6, 2, 2, 4)
        make_tube_segment(bm_body, uvb,
                          [Vector((math.cos(a) * 2.4, math.sin(a) * 2.4, -0.2)),
                           Vector((math.cos(a) * 2.2, math.sin(a) * 2.2, 56.0))],
                          [1.05, 0.90], 6, 2, 2, 4)
    make_tube_segment(bm_body, uvb, [Vector((0, 0, 56.0)), Vector((0, 0, 78.0))], [1.1, 0.18], 8, 2, 2, 4)

    bm_glow = bmesh.new(); uvg = bm_glow.loops.layers.uv.verify()
    for z, rad in ((20.0, 5.8), (44.0, 4.4), (58.0, 2.2)):
        res = bmesh.ops.create_uvsphere(bm_glow, u_segments=14, v_segments=8, radius=rad,
                                        matrix=Matrix.Translation(Vector((0, 0, z))))
        for v in res["verts"]:
            for l in v.link_loops:
                l[uvg].uv = (-1.0, -1.0)
    records.append(export_brm3([
        {"bm": bm_body, "kind": METAL, "rough": 0.36, "metal": 0.45, "tint": (0.72, 0.78, 0.88)},
        {"bm": bm_glow, "kind": PAINT, "rough": 0.25, "metal": 0.1, "glow": 0.75, "tint": (0.98, 0.44, 0.72)},
    ], OUT_DIR / "oriental-pearl.brm", bake_ao=False))

    return records


def build_catseye_stud():
    """Low-profile reflective road stud (emissive amber lens for night/tunnel readability)."""
    bm = bmesh.new(); uv = bm.loops.layers.uv.verify()
    add_uv_box(bm, uv, 0, 0, 0.0, 0.18, 0.18, 0.032, 2, 2, 4)
    bm_g = bmesh.new(); uvg = bm_g.loops.layers.uv.verify()
    add_uv_box(bm_g, uvg, 0, -0.095, 0.008, 0.13, 0.02, 0.022, 3, 2, 4)
    for f in bm_g.faces:
        for l in f.loops:
            l[uvg].uv = (-1.0, -1.0)
    return export_brm3([
        {"bm": bm, "kind": METAL, "rough": 0.4, "metal": 0.6, "tint": (0.45, 0.48, 0.52), "flat": True},
        {"bm": bm_g, "kind": PAINT, "rough": 0.15, "metal": 0.0, "glow": 0.90, "tint": (1.0, 0.82, 0.32), "flat": True},
    ], OUT_DIR / "catseye-stud.brm", bake_ao=False)


def main():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    records = []
    records.extend(build_canopy_tree())
    records.append(build_shrub_tuft("shrub-foliage", (0.0, 1.0), 0, 1, (1.0, 1.0, 1.0)))
    records.append(build_shrub_tuft("desert-scrub-foliage", (0.0, 0.48), 1, 1, (1.0, 0.96, 0.88)))
    records.append(build_rock("cliff-rock", 2, 1, (2.2, 1.8, 1.65), 1.3, (0.95, 0.96, 0.94)))
    records.append(build_rock("desert-rock", 3, 1, (2.4, 1.9, 1.55), 2.7, (1.0, 0.95, 0.90)))
    records.extend(build_palm())
    records.append(build_cactus())
    records.extend(build_bund_buildings())
    records.append(build_catseye_stud())

    # Write asset record card following gamefx-atlas asset-to-engine.md
    lines = [
        "# 小熊赛车 0.17.0 场景 Prefab 资产记录卡",
        "",
        "> 生成工具：`tools/model_bear_racer_scenery.py`（Blender 3.3.21 原创程序化建模 + 20 射线 BVH AO 烘焙）  ",
        "> 许可：项目原创代码生成，无第三方受限素材  ",
        "> 碰撞语义：全部为视觉装饰资产（无碰撞体），严格放置于 `|x| > ROAD_HALF_WIDTH + 0.4f` 或贴地低矮道钉",
        "",
        "| 资产文件 | 顶点数 | 三角面 | 体积 (B) | 米制包围盒 Min → Max (X, Y, Z) |",
        "| :--- | ---: | ---: | ---: | :--- |",
    ]
    total_bytes = 0
    for r in records:
        total_bytes += r["bytes"]
        lines.append(f"| `{r['file']}` | {r['vertices']} | {r['tris']} | {r['bytes']} | `{r['bounds'][0]}` → `{r['bounds'][1]}` |")
    lines.append("")
    lines.append(f"合计：{len(records)} 个 `BRM3` Prefab，总计 {total_bytes:,} 字节（{total_bytes / 1024.0:.1f} KiB）。")
    REPORT_PATH.parent.mkdir(parents=True, exist_ok=True)
    REPORT_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Exported {len(records)} BRM3 scenery prefabs ({total_bytes} bytes)")


if __name__ == "__main__":
    main()
