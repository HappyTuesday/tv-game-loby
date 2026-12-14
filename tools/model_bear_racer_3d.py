"""Editable, original detailed realtime racer. Blender 3.3.21; no add-ons.

blender --background --python tools/model_bear_racer_3d.py
Open assets/bear-racer/racer-3d.blend, edit any mesh/material and export again:
blender assets/bear-racer/racer-3d.blend -b -P tools/model_bear_racer_3d.py -- --export-only
Coordinates: Blender -Y is forward; exported +Z is forward, +Y is up.
"""
import math
from pathlib import Path
import struct
import sys

import bpy
from mathutils import Vector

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
    bump.inputs["Strength"].default_value = .12 if kind in (5, 6) else .025
    bump.inputs["Distance"].default_value = .018
    mat.node_tree.links.new(noise.outputs["Fac"], bump.inputs["Height"])
    mat.node_tree.links.new(bump.outputs["Normal"], node.inputs["Normal"])
    return mat


def shape(name, loc, scale, mat, kind="box"):
    if kind == "sphere":
        bpy.ops.mesh.primitive_uv_sphere_add(segments=24, ring_count=12, location=loc)
    elif kind == "wheel":
        bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=1, depth=2,
                                          location=loc, rotation=(0, math.pi / 2, 0))
    else:
        bpy.ops.mesh.primitive_cube_add(size=2, location=loc)
    obj = bpy.context.object
    obj.name = name
    obj.scale = scale
    obj.data.materials.append(mat)
    if kind == "box":
        obj.data.use_auto_smooth = True
        bevel = obj.modifiers.new("Soft manufactured edges", "BEVEL")
        bevel.width = .12
        bevel.segments = 3
        obj.modifiers.new("Weighted normals", "WEIGHTED_NORMAL")
    else:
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


def build():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    mint = material("Enamel - alpine mint", (.055, .65, .51), .35, .22)
    dark = material("Graphite", (.035, .052, .069), .2, .48)
    rubber = material("Tyres", (.018, .024, .029), 0, .94, 6, 4)
    silver = material("Brushed alloy", (.65, .73, .76), .8, .26, 7)
    gold = material("Warm ochre", (.97, .63, .16), .55, .30, 7)
    fur = material("Bear cinnamon", (.47, .24, .095), 0, .97, 5, 8)
    muzzle = material("Bear muzzle", (.79, .52, .29), 0, .95, 5, 8)
    orange = material("Racing suit", (.94, .29, .07), 0, .87, 5, 8)
    red = material("Scarf", (.78, .045, .035), 0, .86, 5, 8)
    glass = material("Visor", (.065, .20, .24), .65, .14)
    lamp = material("Glow headlight", (.96, .91, .69))
    tail = material("Glow taillight", (1.0, .12, .045))

    shape("Monocoque", (0, 0, .62), (.71, 1.40, .22), mint)
    shape("Front nose", (0, -1.05, .65), (.59, .54, .18), mint)
    shape("Golden bonnet stripe", (0, -.94, .845), (.09, .58, .015), gold)
    shape("Rear diffuser", (0, 1.28, .40), (.68, .24, .12), dark)
    shape("Seat", (0, .32, .94), (.41, .37, .34), dark)
    shape("Cockpit rim left", (-.58, .12, .92), (.13, .65, .13), mint)
    shape("Cockpit rim right", (.58, .12, .92), (.13, .65, .13), mint)
    shape("Windscreen", (0, -.49, 1.01), (.48, .055, .20), glass)
    for side in (-1, 1):
        for y in (-.96, 1.0):
            previous = set(bpy.context.scene.objects)
            shape("Tyre", (side * .76, y, .43), (.40, .40, .17), rubber, "wheel")
            shape("Brake disc", (side * .92, y, .43), (.24, .24, .012), dark, "wheel")
            ring("Polished wheel lip", (side * .929, y, .43), .255, .016, silver)
            for spoke in range(5):
                angle = spoke * math.tau / 5
                obj = shape("Forged spoke", (side * .935,
                            y + math.sin(angle) * .14, .43 + math.cos(angle) * .14),
                            (.012, .035, .13), silver, "plain")
                obj.rotation_euler.x = -angle
            shape("Hub cap", (side * .935, y, .43), (.085, .085, .012), gold, "wheel")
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
        shape("Headlight", (side * .43, -1.50, .65), (.18, .04, .09), lamp)
        shape("Taillight", (side * .49, 1.49, .70), (.16, .025, .075), tail)
        shape("Wing upright", (side * .49, 1.18, 1.08), (.045, .06, .30), dark)
        shape("Wing endplate", (side * .85, 1.27, 1.36), (.04, .30, .14), gold)
    shape("Rear wing", (0, 1.26, 1.31), (.87, .27, .055), mint)
    for side in (-1, 1):
        shape("Side sill", (side * .65, .07, .40), (.08, .92, .06), silver)
        shape("Mirror stalk", (side * .69, -.40, .98), (.10, .025, .025), dark)
        shape("Mirror housing", (side * .79, -.40, 1.01), (.09, .075, .055), mint)
        for vent in range(4):
            shape("Cooling louvre", (side * .43, .85 + vent * .11, .86),
                  (.13, .021, .012), dark, "plain")
        shape("Exhaust", (side * .43, 1.48, .41), (.075, .13, .075), silver, "wheel")
    shape("Rear number plaque", (0, 1.507, .65), (.20, .012, .10), gold)
    for seam in (-.28, .28):
        shape("Seat stitching", (seam, .61, 1.03), (.012, .012, .24), gold, "plain")
    shape("Bear suit", (0, .14, 1.23), (.35, .31, .40), orange, "sphere")
    shape("Bear head", (0, .04, 1.88), (.40, .35, .40), fur, "sphere")
    shape("Helmet crown", (0, .07, 2.10), (.43, .36, .24), mint, "sphere")
    shape("Helmet stripe", (0, .06, 2.29), (.065, .28, .03), gold)
    for side in (-1, 1):
        shape("Bear ear", (side * .35, .04, 2.16), (.14, .11, .16), fur, "sphere")
        shape("Ear inner", (side * .35, -.055, 2.17), (.08, .025, .095), muzzle, "sphere")
        shape("Bear paw", (side * .30, -.36, 1.27), (.13, .22, .14), fur, "sphere")
        shape("Goggle", (side * .16, -.30, 1.96), (.16, .06, .12), glass, "sphere")
    shape("Muzzle", (0, -.30, 1.77), (.23, .14, .15), muzzle, "sphere")
    shape("Nose", (0, -.43, 1.84), (.08, .05, .055), dark, "sphere")
    shape("Scarf collar", (0, .06, 1.53), (.36, .32, .065), red)
    scarf = shape("Flying scarf", (.20, .61, 1.64), (.10, .47, .045), red)
    scarf.rotation_euler.x = -.22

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
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "Medium High Contrast"
    SOURCE.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(SOURCE))


def export():
    vertices, body, wheel = [], [], []
    depsgraph = bpy.context.evaluated_depsgraph_get()
    for obj in bpy.context.scene.objects:
        if obj.type != "MESH" or obj.hide_render:
            continue
        evaluated = obj.evaluated_get(depsgraph)
        mesh = evaluated.to_mesh()
        mesh.calc_loop_triangles()
        mesh.calc_normals_split()
        matrix = obj.matrix_world
        normals = matrix.to_3x3().inverted().transposed()
        for triangle in mesh.loop_triangles:
            mat = mesh.materials[triangle.material_index] if mesh.materials else None
            linear = tuple(mat.diffuse_color[:3]) if mat else (.5, .5, .5)
            # Blender material values are linear; the runtime's solid-colour
            # palette and framebuffer are sRGB. Export into that same space.
            color = tuple(12.92 * c if c <= .0031308 else
                          1.055 * c ** (1 / 2.4) - .055 for c in linear)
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
                vertex = (v.x, v.z, -v.y, n.x, n.z, -n.y,
                          *color, emissive, *surface)
                vertices.append(vertex)
                if not obj.get("wheel_part", False):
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
            handle.write(b"BRM2")
            handle.write(struct.pack("<I", len(data)))
            for vertex in data:
                handle.write(struct.pack("<14f", *vertex))
        print(f"EXPORTED {len(data)} vertices, {path.stat().st_size} bytes: {path}")


if "--export-only" not in sys.argv:
    build()
export()
if "--preview" in sys.argv:
    bpy.context.scene.render.filepath = str(PREVIEW)
    bpy.ops.render.render(write_still=True)
