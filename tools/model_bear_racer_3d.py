"""Editable, original low-poly realtime racer. Tested in Blender 3.3.21; no add-ons.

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


def material(name, color, metallic=0.0):
    mat = bpy.data.materials.new(name)
    mat.diffuse_color = (*color, 1)
    mat.use_nodes = True
    node = mat.node_tree.nodes.get("Principled BSDF")
    node.inputs["Base Color"].default_value = (*color, 1)
    node.inputs["Metallic"].default_value = metallic
    node.inputs["Roughness"].default_value = .36 if metallic else .65
    return mat


def shape(name, loc, scale, mat, kind="box"):
    if kind == "sphere":
        bpy.ops.mesh.primitive_uv_sphere_add(segments=16, ring_count=8, location=loc)
    elif kind == "wheel":
        bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=1, depth=2,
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
        bevel.segments = 2
        obj.modifiers.new("Weighted normals", "WEIGHTED_NORMAL")
    else:
        for poly in obj.data.polygons:
            poly.use_smooth = True
    return obj


def build():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    mint = material("Enamel - alpine mint", (.055, .65, .51), .35)
    dark = material("Graphite", (.035, .052, .069), .2)
    rubber = material("Tyres", (.018, .024, .029))
    silver = material("Brushed alloy", (.65, .73, .76), .8)
    gold = material("Warm ochre", (.97, .63, .16), .2)
    fur = material("Bear cinnamon", (.47, .24, .095))
    muzzle = material("Bear muzzle", (.79, .52, .29))
    orange = material("Racing suit", (.94, .29, .07))
    red = material("Scarf", (.78, .045, .035))
    glass = material("Visor", (.065, .20, .24), .7)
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
            shape("Tyre", (side * .76, y, .43), (.40, .40, .19), rubber, "wheel")
            shape("Wheel rim", (side * .93, y, .43), (.25, .25, .025), silver, "wheel")
            shape("Hub cap", (side * .96, y, .43), (.095, .095, .025), gold, "wheel")
        shape("Headlight", (side * .43, -1.50, .65), (.18, .04, .09), lamp)
        shape("Taillight", (side * .49, 1.49, .70), (.16, .025, .075), tail)
        shape("Wing upright", (side * .49, 1.18, 1.08), (.045, .06, .30), dark)
        shape("Wing endplate", (side * .85, 1.27, 1.36), (.04, .30, .14), gold)
    shape("Rear wing", (0, 1.26, 1.31), (.87, .27, .055), mint)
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
    scene.render.resolution_x, scene.render.resolution_y = 1200, 1000
    scene.render.resolution_percentage = 100
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "Medium High Contrast"
    SOURCE.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(SOURCE))


def export():
    vertices = []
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
            for index in triangle.loops:
                loop = mesh.loops[index]
                v = matrix @ mesh.vertices[loop.vertex_index].co
                n = (normals @ loop.normal).normalized()
                vertices.append((v.x, v.z, -v.y, n.x, n.z, -n.y, *color, emissive))
        evaluated.to_mesh_clear()
    if len(vertices) > 60000:
        raise ValueError("Model exceeds 60000 vertices; reduce subdivision before exporting")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT.open("wb") as handle:
        handle.write(b"BRM1")
        handle.write(struct.pack("<I", len(vertices)))
        for vertex in vertices:
            handle.write(struct.pack("<10f", *vertex))
    print(f"EXPORTED {len(vertices)} vertices, {OUTPUT.stat().st_size} bytes: {OUTPUT}")


if "--export-only" not in sys.argv:
    build()
export()
if "--preview" in sys.argv:
    bpy.context.scene.render.filepath = str(PREVIEW)
    bpy.ops.render.render(write_still=True)
