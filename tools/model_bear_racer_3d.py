"""Editable, original detailed realtime racer with baked vertex AO. Blender 3.3.21; no add-ons.

blender --background --python tools/model_bear_racer_3d.py
Open assets/bear-racer/racer-3d.blend, edit any mesh/material and export again:
blender assets/bear-racer/racer-3d.blend -b -P tools/model_bear_racer_3d.py -- --export-only
Coordinates: Blender -Y is forward; exported +Z is forward, +Y is up.
"""
import math
from pathlib import Path
import struct
import sys

import bmesh
import bpy
from mathutils import Vector
from mathutils.bvhtree import BVHTree

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "assets/bear-racer/racer-3d.blend"
OUTPUT = ROOT / "app/src/main/assets/bear-racer/racer.brm"
PREVIEW = ROOT / "assets/bear-racer/racer-3d-preview.png"


def material(name, color, metallic=0.0, roughness=.65, kind=0, detail_scale=4):
    mat = bpy.data.materials.new(name)
    mat.diffuse_color = (*color, 1)
    mat.use_nodes = True
    node = mat.node_tree.nodes.get("Principled BSDF")
    node.inputs["Base Color"].default_value = (*color, 1)
    node.inputs["Metallic"].default_value = metallic
    node.inputs["Roughness"].default_value = roughness
    mat["surface_kind"], mat["detail_scale"] = kind, detail_scale
    noise = mat.node_tree.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 140 if kind in (5, 6) else 210
    noise.inputs["Detail"].default_value = 2
    bump = mat.node_tree.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = .10 if kind in (5, 6) else .015
    bump.inputs["Distance"].default_value = .018
    mat.node_tree.links.new(noise.outputs["Fac"], bump.inputs["Height"])
    mat.node_tree.links.new(bump.outputs["Normal"], node.inputs["Normal"])
    return mat


def shape(name, loc, scale, mat, kind="box", bevel_width=.042, segments=2):
    if kind == "sphere":
        bpy.ops.mesh.primitive_uv_sphere_add(segments=24, ring_count=12, location=loc)
    elif kind == "small_sphere":
        bpy.ops.mesh.primitive_uv_sphere_add(segments=14, ring_count=8, location=loc)
    elif kind == "wheel":
        bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=1, depth=2,
                                          location=loc, rotation=(0, math.pi / 2, 0))
    else:
        bpy.ops.mesh.primitive_cube_add(size=2, location=loc)
    obj = bpy.context.object
    obj.name = name
    obj.scale = scale
    obj.data.materials.append(mat)
    if kind in ("box", "chamfer"):
        # Apply non-uniform scale first so bevels stay uniform in world metres.
        bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
        obj.data.use_auto_smooth = True
        min_half = min(abs(scale[0]), abs(scale[1]), abs(scale[2]))
        width = min(bevel_width, min_half * .42)
        if width > .002:
            bevel = obj.modifiers.new("Soft manufactured edges", "BEVEL")
            bevel.width = width
            bevel.segments = segments
            bevel.limit_method = "NONE"
            obj.modifiers.new("Weighted normals", "WEIGHTED_NORMAL")
    elif kind != "plain":
        for poly in obj.data.polygons:
            poly.use_smooth = True
    return obj


def ring(name, loc, radius, thickness, mat):
    bpy.ops.mesh.primitive_torus_add(major_segments=32, minor_segments=4,
                                    location=loc, rotation=(0, math.pi / 2, 0),
                                    major_radius=radius, minor_radius=thickness)
    obj = bpy.context.object
    obj.name = name
    obj.data.materials.append(mat)
    for poly in obj.data.polygons:
        poly.use_smooth = True
    return obj


def wavy_scarf(mat):
    """Build a sculpted cloth ribbon scarf fluttering up and to the right so its broad face reads cleanly."""
    mesh = bpy.data.meshes.new("Flying scarf")
    bm = bmesh.new()
    steps = 12
    rings = []
    for i in range(steps + 1):
        t = i / steps
        cx = .15 + .42 * math.sin(t * math.pi * .68) + .04 * math.sin(t * 8.0)
        cy = .12 + .42 * t + .05 * math.sin(t * 5.0)
        cz = 1.54 + .28 * math.sin(t * math.pi * .65) + .04 * math.sin(t * 9.0)
        half_w = .082 + .038 * math.sin(t * math.pi)
        half_t = .014 * (1.0 - .3 * t)
        # Keep the broad ribbon face tilted toward the chase camera (-Y / +Z).
        dx = .012
        dz_w = half_w
        dy_t = half_t
        pts = (
            bm.verts.new((cx - dx, cy - dy_t, cz + dz_w)),
            bm.verts.new((cx + dx, cy + dy_t, cz + dz_w)),
            bm.verts.new((cx + dx, cy + dy_t, cz - dz_w)),
            bm.verts.new((cx - dx, cy - dy_t, cz - dz_w)),
        )
        rings.append(pts)
    for i in range(steps):
        a, b = rings[i], rings[i + 1]
        for k in range(4):
            k2 = (k + 1) % 4
            bm.faces.new((a[k], a[k2], b[k2], b[k]))
    bm.faces.new(rings[0][::-1])
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new("Flying scarf", mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(mat)
    for poly in obj.data.polygons:
        poly.use_smooth = True
    return obj


def build():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    # Non-metallic paint with low roughness so clearcoat + Fresnel pops cleanly.
    mint = material("Enamel - alpine mint", (.045, .64, .50), 0.0, .14, 0, 4)
    dark = material("Graphite", (.030, .042, .056), .12, .45, 0, 4)
    rubber = material("Tyres", (.022, .026, .030), 0.0, .90, 6, 4)
    silver = material("Brushed alloy", (.72, .78, .82), .85, .22, 7, 4)
    gold = material("Warm ochre", (.96, .62, .14), .20, .24, 0, 4)
    fur = material("Bear cinnamon", (.48, .25, .10), 0.0, .94, 5, 8)
    muzzle = material("Bear muzzle", (.82, .56, .32), 0.0, .90, 5, 8)
    orange = material("Racing suit", (.95, .30, .07), 0.0, .82, 5, 8)
    red = material("Scarf", (.82, .05, .04), 0.0, .84, 5, 8)
    glass = material("Visor", (.05, .16, .21), .05, .08, 0, 4)
    lamp = material("Glow headlight", (.99, .94, .76), 0.0, .18, 0, 4)
    tail = material("Glow taillight", (.96, .015, .006), 0.0, .18, 0, 4)

    # Sculpted body panels with world-uniform bevels inside [-0.95, 0.95] x [-1.65, 1.65].
    shape("Monocoque", (0, .04, .60), (.67, 1.38, .22), mint, "box", .055, 3)
    shape("Side pod left", (-.61, .02, .56), (.14, .88, .17), mint, "box", .048, 3)
    shape("Side pod right", (.61, .02, .56), (.14, .88, .17), mint, "box", .048, 3)
    shape("Front nose", (0, -1.08, .62), (.56, .52, .17), mint, "box", .055, 3)
    shape("Front splitter", (0, -1.44, .37), (.66, .19, .055), dark, "box", .022, 2)
    shape("Golden bonnet stripe", (0, -.98, .805), (.085, .56, .016), gold, "box", .008, 2)
    shape("Rear diffuser", (0, 1.30, .39), (.64, .24, .11), dark, "box", .030, 2)
    shape("Seat", (0, .34, .88), (.39, .33, .28), dark, "box", .050, 2)
    shape("Headrest hoop", (0, .64, 1.18), (.20, .06, .16), dark, "box", .028, 2)
    shape("Cockpit cowl", (0, -.52, .85), (.55, .24, .10), mint, "box", .045, 3)
    shape("Cockpit rim left", (-.57, .12, .88), (.12, .62, .12), mint, "box", .045, 2)
    shape("Cockpit rim right", (.57, .12, .88), (.12, .62, .12), mint, "box", .045, 2)
    shape("Windscreen", (0, -.49, 1.00), (.48, .055, .18), glass, "box", .020, 2)
    for side in (-1, 1):
        shape("Front fender", (side * .64, -.96, .74), (.17, .34, .09), mint, "box", .040, 2)
        shape("Rear haunch", (side * .64, 1.00, .77), (.17, .36, .11), mint, "box", .045, 2)
        for y in (-.96, 1.0):
            previous = set(bpy.context.scene.objects)
            shape("Tyre", (side * .76, y, .43), (.40, .40, .17), rubber, "wheel")
            shape("Brake disc", (side * .92, y, .43), (.24, .24, .012), dark, "wheel")
            ring("Polished wheel lip", (side * .929, y, .43), .255, .016, silver)
            for spoke in range(5):
                angle = spoke * math.tau / 5
                obj = shape("Forged spoke", (side * .935,
                            y + math.sin(angle) * .14, .43 + math.cos(angle) * .14),
                            (.012, .034, .13), silver, "box", .006, 1)
                obj.rotation_euler.x = -angle
            shape("Hub cap", (side * .936, y, .43), (.085, .085, .012), gold, "wheel")
            for offset in (-.09, .09):
                ring("Tyre shoulder rib", (side * (.76 + offset), y, .43),
                     .392, .009, rubber)
            for tread in range(12):
                angle = tread * math.tau / 12
                obj = shape("Directional tyre tread", (side * .76,
                            y + math.sin(angle) * .392, .43 + math.cos(angle) * .392),
                            (.15, .022, .009), rubber, "plain")
                obj.rotation_euler.x = -angle
            for part in set(bpy.context.scene.objects) - previous:
                part["wheel_part"] = True
                part["wheel_template"] = side == 1 and y == 1.0
        shape("Headlight bezel", (side * .43, -1.52, .63), (.19, .035, .10), silver, "box", .015, 2)
        shape("Headlight", (side * .43, -1.55, .63), (.15, .025, .072), lamp, "box", .012, 2)
        shape("Taillight bezel", (side * .48, 1.50, .68), (.175, .026, .088), dark, "box", .012, 2)
        shape("Taillight", (side * .48, 1.525, .68), (.145, .018, .064), tail, "box", .008, 2)
        shape("Wing upright", (side * .48, 1.20, 1.06), (.045, .06, .30), dark, "box", .014, 2)
        shape("Wing endplate", (side * .84, 1.27, 1.35), (.04, .29, .14), gold, "box", .016, 2)
    shape("Rear wing", (0, 1.26, 1.31), (.85, .26, .052), mint, "box", .022, 2)
    for side in (-1, 1):
        shape("Side sill", (side * .64, .05, .38), (.075, .86, .055), silver, "box", .020, 2)
        shape("Mirror stalk", (side * .68, -.40, .97), (.10, .024, .024), dark, "box", .008, 1)
        shape("Mirror housing", (side * .78, -.40, 1.00), (.085, .072, .052), mint, "box", .022, 2)
        for vent in range(4):
            shape("Cooling louvre", (side * .42, .85 + vent * .11, .83),
                  (.13, .021, .012), dark, "plain")
        shape("Exhaust", (side * .43, 1.49, .39), (.075, .13, .075), silver, "wheel")
    shape("Rear number plaque", (0, 1.535, .64), (.19, .014, .095), gold, "box", .006, 2)
    for seam in (-.27, .27):
        shape("Seat stitching", (seam, .62, 1.01), (.012, .012, .22), gold, "plain")

    # Bear driver with sculpted collar, rounded eyes and undulating cloth scarf.
    shape("Bear suit", (0, .14, 1.21), (.35, .31, .39), orange, "sphere")
    shape("Suit stripe", (0, .28, 1.23), (.11, .21, .28), gold, "sphere")
    shape("Bear head", (0, .04, 1.86), (.40, .35, .40), fur, "sphere")
    shape("Helmet crown", (0, .07, 2.08), (.43, .36, .24), mint, "sphere")
    shape("Helmet stripe", (0, .06, 2.27), (.065, .28, .028), gold, "box", .012, 2)
    for side in (-1, 1):
        shape("Bear ear", (side * .35, .04, 2.14), (.14, .11, .16), fur, "small_sphere")
        shape("Ear inner", (side * .35, -.055, 2.15), (.08, .025, .095), muzzle, "small_sphere")
        shape("Bear paw", (side * .30, -.36, 1.25), (.13, .22, .14), fur, "small_sphere")
        shape("Goggle", (side * .16, -.30, 1.94), (.16, .06, .12), glass, "small_sphere")
        shape("Bear eye", (side * .15, -.33, 1.94), (.045, .04, .048), dark, "small_sphere")
    shape("Muzzle", (0, -.30, 1.75), (.23, .14, .15), muzzle, "sphere")
    shape("Nose", (0, -.43, 1.82), (.08, .05, .055), dark, "small_sphere")
    shape("Scarf collar", (0, .06, 1.52), (.36, .32, .075), red, "sphere")
    wavy_scarf(red)

    scene = bpy.context.scene
    scene.world = bpy.data.worlds.new("Road trip sky")
    scene.world.color = (.22, .29, .35)
    for name, position, energy, size in (
            ("Warm key", (-4, -5, 7), 1000, 5),
            ("Cool rim", (4, 3, 5), 850, 4)):
        bpy.ops.object.light_add(type="AREA", location=position)
        light = bpy.context.object
        light.name = name
        light.data.energy, light.data.size = energy, size
        light.rotation_euler = (Vector((0, 0, 1)) - light.location).to_track_quat("-Z", "Y").to_euler()
    bpy.ops.object.camera_add(location=(4.7, 7.8, 4.2))
    camera = bpy.context.object
    camera.rotation_euler = (Vector((0, 0, 1.0)) - camera.location).to_track_quat("-Z", "Y").to_euler()
    camera.data.type, camera.data.ortho_scale = "ORTHO", 5.3
    scene.camera = camera
    scene.render.engine = "BLENDER_EEVEE"
    scene.eevee.use_gtao = True
    scene.eevee.gtao_distance = 3
    scene.eevee.taa_render_samples = 96
    scene.render.resolution_x, scene.render.resolution_y = 1920, 1600
    scene.render.resolution_percentage = 100
    try:
        scene.view_settings.view_transform = "Standard"
        scene.view_settings.look = "Medium High Contrast"
    except TypeError:
        pass
    SOURCE.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(SOURCE))


def fibonacci_hemisphere(count=20):
    dirs = []
    golden = math.pi * (3.0 - math.sqrt(5.0))
    for i in range(count):
        z = (i + .5) / count
        r = math.sqrt(max(0.0, 1.0 - z * z))
        theta = golden * i
        dirs.append(Vector((math.cos(theta) * r, math.sin(theta) * r, z)))
    return dirs


HEMISPHERE = fibonacci_hemisphere(20)


def build_scene_bvh(depsgraph):
    verts, tris = [], []
    for obj in bpy.context.scene.objects:
        if obj.type != "MESH" or obj.hide_render:
            continue
        evaluated = obj.evaluated_get(depsgraph)
        mesh = evaluated.to_mesh()
        mesh.calc_loop_triangles()
        matrix = obj.matrix_world
        offset = len(verts)
        for v in mesh.vertices:
            verts.append(matrix @ v.co)
        for tri in mesh.loop_triangles:
            tris.append((offset + tri.vertices[0], offset + tri.vertices[1], offset + tri.vertices[2]))
        evaluated.to_mesh_clear()
    # Ground plane around the car for contact occlusion.
    g = len(verts)
    verts.extend((Vector((-3, -4, 0)), Vector((3, -4, 0)),
                  Vector((3, 4, 0)), Vector((-3, 4, 0))))
    tris.extend(((g, g + 1, g + 2), (g, g + 2, g + 3)))
    return BVHTree.FromPolygons(verts, tris)


def vertex_ao(bvh, pos, normal, max_dist=.85, min_ao=.38):
    n = normal.normalized()
    up = Vector((0, 0, 1)) if abs(n.z) < .9 else Vector((1, 0, 0))
    t = n.cross(up).normalized()
    b = n.cross(t).normalized()
    origin = pos + n * .018
    hits = 0.0
    for d in HEMISPHERE:
        ray = (t * d.x + b * d.y + n * d.z).normalized()
        hit, _, _, dist = bvh.ray_cast(origin, ray, max_dist)
        if hit is not None:
            hits += 1.0 - (dist / max_dist) * .65
    return max(min_ao, min(1.0, 1.0 - (hits / len(HEMISPHERE)) * .88))


def export():
    vertices, body, wheel = [], [], []
    depsgraph = bpy.context.evaluated_depsgraph_get()
    bvh = build_scene_bvh(depsgraph)
    for obj in bpy.context.scene.objects:
        if obj.type != "MESH" or obj.hide_render:
            continue
        evaluated = obj.evaluated_get(depsgraph)
        mesh = evaluated.to_mesh()
        mesh.calc_loop_triangles()
        mesh.calc_normals_split()
        matrix = obj.matrix_world
        normals = matrix.to_3x3().inverted().transposed()
        # Accumulate smooth world normal per vertex for clean AO sampling.
        vnorm = [Vector((0, 0, 0)) for _ in mesh.vertices]
        for loop in mesh.loops:
            vnorm[loop.vertex_index] += normals @ loop.normal
        ao_cache = {}
        is_wheel = obj.get("wheel_part", False)
        for v_idx, v in enumerate(mesh.vertices):
            wp = matrix @ v.co
            wn = vnorm[v_idx]
            if wn.length_squared < 1e-8:
                ao_cache[v_idx] = 1.0
            elif is_wheel:
                # Wheel spins around local X; keep tyre/rim AO rotation-invariant
                # (skip ground plane bias on the template so spinning stays uniform).
                r_dist = math.hypot(wp.y - (1.0 if wp.y > 0 else -.96), wp.z - .43)
                crevice = .78 + .22 * min(1.0, max(0.0, (r_dist - .12) / .28))
                ao_cache[v_idx] = min(1.0, crevice * (.88 + .12 * (abs(wp.x) / .95)))
            else:
                ao_cache[v_idx] = vertex_ao(bvh, wp, wn)
        for triangle in mesh.loop_triangles:
            mat = mesh.materials[triangle.material_index] if mesh.materials else None
            linear = tuple(mat.diffuse_color[:3]) if mat else (.5, .5, .5)
            emissive = 1.0 if mat and mat.name.startswith("Glow") else 0.0
            node = mat.node_tree.nodes.get("Principled BSDF") if mat else None
            surface = (float(mat.get("surface_kind", 0)) if mat else 0,
                       node.inputs["Roughness"].default_value if node else .65,
                       node.inputs["Metallic"].default_value if node else 0,
                       float(mat.get("detail_scale", 4)) if mat else 4)
            for index in triangle.loops:
                loop = mesh.loops[index]
                v = matrix @ mesh.vertices[loop.vertex_index].co
                n = (normals @ loop.normal).normalized()
                ao = 1.0 if emissive > .5 else ao_cache[loop.vertex_index]
                # Map hero car parts to world-albedo-atlas row 3 (4x4 grid, pad 0.008).
                name_obj = obj.name
                uv = (-1.0, -1.0)
                if name_obj in ("Monocoque", "Front nose", "Cockpit cowl"):
                    lu = max(0.0, min(1.0, (v.x + 0.72) / 1.44))
                    lv = max(0.0, min(1.0, (v.y + 1.55) / 3.10))
                    uv = (0.008 + lu * 0.234, 0.758 + lv * 0.234)
                elif name_obj in ("Rear wing", "Rear diffuser", "Front splitter", "Wing upright"):
                    lu = ((v.x + 1.0) * 0.5) % 1.0
                    lv = ((v.y + v.z + 2.0) * 0.5) % 1.0
                    uv = (0.258 + lu * 0.234, 0.758 + lv * 0.234)
                elif name_obj.startswith("Tyre") and not name_obj.startswith("Tyre shoulder"):
                    wy = v.y - (1.0 if v.y > 0 else -.96)
                    wz = v.z - .43
                    ang = (math.atan2(wz, wy) / math.tau) % 1.0
                    ax = max(0.0, min(1.0, (abs(v.x) - 0.58) / 0.36))
                    uv = (0.508 + ax * 0.234, 0.758 + ang * 0.234)
                elif name_obj in ("Bear head", "Bear ear"):
                    ang = (math.atan2(v.y - 0.04, v.x) / math.tau) % 1.0
                    el = max(0.0, min(1.0, (v.z - 1.46) / 0.84))
                    uv = (0.758 + ang * 0.234, 0.758 + el * 0.110)

                # Multiply baked AO in linear space before converting to sRGB.
                # For atlas-mapped surfaces, encode AO tint so atlas provides full vibrant albedo.
                base_lin = (1.0, 1.0, 1.0) if uv[0] >= 0.0 else linear
                color = tuple(12.92 * (c * ao) if (c * ao) <= .0031308 else
                              1.055 * (c * ao) ** (1 / 2.4) - .055 for c in base_lin)
                vertex = (v.x, v.z, -v.y, n.x, n.z, -n.y,
                          *color, emissive, *surface, uv[0], uv[1])
                vertices.append(vertex)
                if not is_wheel:
                    body.append(vertex)
                elif obj.get("wheel_template", False):
                    wheel.append((v.x - .76, v.z - .43, -v.y + 1.0,
                                  *vertex[3:]))
        evaluated.to_mesh_clear()
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    for name, data in (("racer", vertices), ("racer-body", body), ("racer-wheel", wheel)):
        if not 0 < len(data) <= 60000:
            raise ValueError(f"{name} has invalid vertex count: {len(data)}")
        path = OUTPUT.with_name(name + ".brm")
        with path.open("wb") as handle:
            handle.write(b"BRM3")
            handle.write(struct.pack("<I", len(data)))
            for vertex in data:
                handle.write(struct.pack("<16f", *vertex))
        print(f"EXPORTED {len(data)} vertices, {path.stat().st_size} bytes: {path}")


if "--export-only" not in sys.argv:
    build()
export()
if "--preview" in sys.argv:
    bpy.context.scene.render.filepath = str(PREVIEW)
    bpy.ops.render.render(write_still=True)
