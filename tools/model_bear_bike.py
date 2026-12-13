"""Build and render the Bear Bike rider sprite in Blender.

Usage:
    /Applications/Blender.app/Contents/MacOS/Blender -b -P tools/model_bear_bike.py -- --preview
    /Applications/Blender.app/Contents/MacOS/Blender -b -P tools/model_bear_bike.py -- --final

The final render is a transparent 1600 x 1800 PNG at app/src/main/assets/bear-bike/rider.png.
The script also writes rider_anchor.json with the projected rear-wheel contact point,
so the Android renderer can anchor the sprite to the road without guessing.
"""

from __future__ import annotations

import json
import math
import os
import sys

import bpy
from mathutils import Matrix, Vector
from bpy_extras.object_utils import world_to_camera_view

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSET_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "bear-bike")
PREVIEW = "--preview" in sys.argv
FINAL = "--final" in sys.argv

WIDTH, HEIGHT = (800, 900) if PREVIEW else (1600, 1800)
SAMPLES = 32 if PREVIEW else 128

os.makedirs(ASSET_DIR, exist_ok=True)


def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)


def material(name, color, roughness=0.5, metallic=0.0, sheen=0.0,
             coat=0.0, noise_scale=0.0, noise_strength=0.0, emission=None):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nodes = mat.node_tree.nodes
    links = mat.node_tree.links
    bsdf = nodes.get("Principled BSDF")
    bsdf.inputs["Base Color"].default_value = (*color, 1.0)
    bsdf.inputs["Roughness"].default_value = roughness
    bsdf.inputs["Metallic"].default_value = metallic
    if bsdf.inputs.get("Sheen Weight"):
        bsdf.inputs["Sheen Weight"].default_value = sheen
    if bsdf.inputs.get("Coat Weight"):
        bsdf.inputs["Coat Weight"].default_value = coat
    if emission is not None:
        if bsdf.inputs.get("Emission Color"):
            bsdf.inputs["Emission Color"].default_value = (*emission, 1.0)
            bsdf.inputs["Emission Strength"].default_value = 5.0
    if noise_scale > 0:
        tex = nodes.new("ShaderNodeTexNoise")
        tex.inputs["Scale"].default_value = noise_scale
        tex.inputs["Detail"].default_value = 8.0
        tex.inputs["Roughness"].default_value = 0.7
        bump = nodes.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value = noise_strength
        bump.inputs["Distance"].default_value = 0.012
        links.new(tex.outputs["Fac"], bump.inputs["Height"])
        links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def fur_material(name, base, dark, light):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    nodes = mat.node_tree.nodes
    links = mat.node_tree.links
    bsdf = nodes.get("Principled BSDF")
    bsdf.inputs["Roughness"].default_value = 0.78
    if bsdf.inputs.get("Sheen Weight"):
        bsdf.inputs["Sheen Weight"].default_value = 0.55
        bsdf.inputs["Sheen Tint"].default_value = (0.8, 0.6, 0.42, 1.0)
    tex = nodes.new("ShaderNodeTexNoise")
    tex.inputs["Scale"].default_value = 22.0
    tex.inputs["Detail"].default_value = 10.0
    tex.inputs["Roughness"].default_value = 0.72
    ramp = nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.elements[0].position = 0.28
    ramp.color_ramp.elements[0].color = (*dark, 1.0)
    ramp.color_ramp.elements[1].position = 0.72
    ramp.color_ramp.elements[1].color = (*light, 1.0)
    links.new(tex.outputs["Fac"], ramp.inputs["Fac"])
    links.new(ramp.outputs["Color"], bsdf.inputs["Base Color"])
    fine = nodes.new("ShaderNodeTexNoise")
    fine.inputs["Scale"].default_value = 120.0
    fine.inputs["Detail"].default_value = 4.0
    bump = nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.13
    bump.inputs["Distance"].default_value = 0.004
    links.new(fine.outputs["Fac"], bump.inputs["Height"])
    links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def assign(obj, mat):
    obj.data.materials.append(mat)


def smooth(obj):
    for poly in obj.data.polygons:
        poly.use_smooth = True


def sphere(name, loc, scale, mat, segments=48, rings=32):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=segments, ring_count=rings,
                                         radius=1.0, location=loc)
    obj = bpy.context.object
    obj.name = name
    obj.scale = scale
    smooth(obj)
    assign(obj, mat)
    return obj


def cylinder(name, p1, p2, radius, mat, vertices=24):
    p1 = Vector(p1)
    p2 = Vector(p2)
    vec = p2 - p1
    length = vec.length
    mid = (p1 + p2) * 0.5
    bpy.ops.mesh.primitive_cylinder_add(vertices=vertices, radius=radius,
                                        depth=length, location=mid)
    obj = bpy.context.object
    obj.name = name
    obj.rotation_mode = "QUATERNION"
    obj.rotation_quaternion = vec.to_track_quat("Z", "Y")
    smooth(obj)
    assign(obj, mat)
    return obj


def box(name, loc, scale, mat, bevel=0.01):
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=loc)
    obj = bpy.context.object
    obj.name = name
    obj.scale = scale
    assign(obj, mat)
    if bevel > 0:
        mod = obj.modifiers.new("bevel", "BEVEL")
        mod.width = bevel
        mod.segments = 3
    return obj


def torus(name, loc, major, minor, mat, rot=(math.pi / 2, 0, 0),
          major_segments=64, minor_segments=16):
    bpy.ops.mesh.primitive_torus_add(major_radius=major, minor_radius=minor,
                                     major_segments=major_segments,
                                     minor_segments=minor_segments,
                                     location=loc, rotation=rot)
    obj = bpy.context.object
    obj.name = name
    smooth(obj)
    assign(obj, mat)
    return obj


def curve(name, points, radius, mat, cyclic=False):
    data = bpy.data.curves.new(name, "CURVE")
    data.dimensions = "3D"
    data.resolution_u = 12
    data.bevel_depth = radius
    data.bevel_resolution = 3
    spline = data.splines.new("POLY")
    spline.points.add(len(points) - 1)
    for i, point in enumerate(points):
        spline.points[i].co = (*point, 1.0)
    spline.use_cyclic_u = cyclic
    obj = bpy.data.objects.new(name, data)
    bpy.context.collection.objects.link(obj)
    assign(obj, mat)
    return obj


def parent_keep(obj, parent):
    obj.parent = parent
    obj.matrix_parent_inverse = parent.matrix_world.inverted()


def look_at(obj, target):
    direction = Vector(target) - obj.location
    obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()


# ---------------------------------------------------------------------------
# Scene
# ---------------------------------------------------------------------------

reset()
scene = bpy.context.scene
scene.render.engine = "BLENDER_EEVEE"
scene.render.resolution_x = WIDTH
scene.render.resolution_y = HEIGHT
scene.render.resolution_percentage = 100
scene.render.film_transparent = True
scene.render.image_settings.file_format = "PNG"
scene.render.image_settings.color_mode = "RGBA"
scene.render.image_settings.color_depth = "8"
scene.render.image_settings.compression = 15
scene.render.filepath = os.path.join(ASSET_DIR, "rider_preview.png" if PREVIEW else "rider.png")
scene.eevee.taa_render_samples = SAMPLES
try:
    scene.eevee.use_raytracing = True
except Exception:
    pass
try:
    scene.eevee.use_shadows = True
except Exception:
    pass
scene.view_settings.look = "AgX - Medium High Contrast"
scene.view_settings.exposure = -0.35

# Materials -----------------------------------------------------------------
fur = fur_material("Bear fur", (0.20, 0.075, 0.025), (0.075, 0.022, 0.007),
                   (0.36, 0.15, 0.045))
fur_light = fur_material("Bear muzzle", (0.38, 0.20, 0.09), (0.20, 0.09, 0.035),
                         (0.56, 0.32, 0.15))
ear_inner = material("Ear inner", (0.16, 0.065, 0.035), 0.85, noise_scale=45, noise_strength=0.3)
nose = material("Nose", (0.015, 0.012, 0.011), 0.28, coat=0.6)
eye = material("Eye", (0.006, 0.006, 0.006), 0.12, coat=1.0)
catch = material("Eye catch", (1, 1, 1), 0.1, emission=(1, 1, 1))
helmet = material("Helmet", (0.025, 0.40, 0.31), 0.34, coat=0.18, noise_scale=80, noise_strength=0.03)
helmet_dark = material("Helmet shadow", (0.018, 0.22, 0.18), 0.28)
helmet_light = material("Helmet stripe", (0.78, 0.94, 0.89), 0.25)
vest = material("Vest", (0.42, 0.105, 0.002), 0.62, sheen=0.30,
                noise_scale=220, noise_strength=0.12)
vest_dark = material("Vest seam", (0.37, 0.16, 0.01), 0.7)
reflect = material("Reflective", (0.75, 0.76, 0.74), 0.22, metallic=0.85)
scarf = material("Scarf", (0.42, 0.065, 0.004), 0.72, sheen=0.45,
                 noise_scale=160, noise_strength=0.12)
strap = material("Strap", (0.025, 0.025, 0.025), 0.6)
frame = material("Bike frame", (0.018, 0.22, 0.20), 0.26, metallic=0.65, coat=0.4)
frame_light = material("Bike frame highlight", (0.05, 0.40, 0.35), 0.22, metallic=0.55)
tire = material("Tire", (0.008, 0.008, 0.009), 0.88, noise_scale=220, noise_strength=0.3)
rubber = material("Grip", (0.012, 0.012, 0.012), 0.8)
rim = material("Rim", (0.48, 0.51, 0.53), 0.22, metallic=0.95)
spoke = material("Spoke", (0.62, 0.64, 0.66), 0.25, metallic=0.9)
leather = material("Saddle", (0.12, 0.048, 0.018), 0.46, sheen=0.25,
                   noise_scale=140, noise_strength=0.25)
red = material("Tail light", (0.55, 0.008, 0.006), 0.25, emission=(1.0, 0.02, 0.01))
amber = material("Reflector", (0.8, 0.38, 0.02), 0.2, emission=(1.0, 0.38, 0.02))
dark_metal = material("Dark metal", (0.08, 0.085, 0.09), 0.32, metallic=0.8)

hair = material("Fur hair", (0.14, 0.048, 0.013), 0.62, sheen=0.35)


def add_fur(obj, count, length):
    mod = obj.modifiers.new("fur", "PARTICLE_SYSTEM")
    psys = mod.particle_system
    st = psys.settings
    st.type = "HAIR"
    st.count = count
    st.hair_length = length
    st.emit_from = "FACE"
    st.use_advanced_hair = True
    st.child_type = "INTERPOLATED"
    st.child_percent = 2
    st.rendered_child_count = 2
    st.display_step = 2
    st.render_step = 2
    st.root_radius = 0.0015
    st.tip_radius = 0.0002
    st.radius_scale = 0.004
    try:
        st.use_hair_bspline = True
    except Exception:
        pass
    obj.data.materials.append(hair)
    st.material = len(obj.data.materials) - 1


def ribbon(name, points, width, mat, thickness=0.004):
    verts = []
    for i, point in enumerate(points):
        prev = Vector(points[max(0, i - 1)])
        nxt = Vector(points[min(len(points) - 1, i + 1)])
        tangent = nxt - prev
        perp = Vector((-tangent.z, 0.0, tangent.x))
        if perp.length < 1e-6:
            perp = Vector((0.0, 0.0, 1.0))
        perp.normalize()
        p = Vector(point)
        verts.append(p + perp * (width * 0.5))
        verts.append(p - perp * (width * 0.5))
    faces = []
    for i in range(len(points) - 1):
        a = i * 2
        faces.append((a, a + 1, a + 3, a + 2))
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(verts, [], faces)
    mesh.update()
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    assign(obj, mat)
    mod = obj.modifiers.new("solid", "SOLIDIFY")
    mod.thickness = thickness
    mod.offset = 0.0
    return obj


# ---------------------------------------------------------------------------
# Bike
# ---------------------------------------------------------------------------

rear = Vector((0.0, -0.47, 0.35))
front = Vector((0.0, 0.55, 0.35))
bb = Vector((0.0, -0.06, 0.44))
seat_top = Vector((0.0, -0.20, 0.93))
head_bottom = Vector((0.0, 0.44, 0.53))
head_top = Vector((0.0, 0.40, 0.96))

rear_hub = rear.copy()
front_hub = front.copy()

torus("rear tire", rear, 0.315, 0.034, tire)
torus("front tire", front, 0.315, 0.034, tire)
torus("rear rim", rear, 0.276, 0.012, rim)
torus("front rim", front, 0.276, 0.012, rim)
# Inner rim walls for depth.
torus("rear rim inner", rear, 0.255, 0.006, dark_metal)
torus("front rim inner", front, 0.255, 0.006, dark_metal)
# Spokes.
for i in range(24):
    a = i * math.tau / 24
    p = Vector((math.cos(a) * 0.27, rear.y, rear.z + math.sin(a) * 0.27))
    cylinder("rear spoke %d" % i, rear_hub, p, 0.0032, spoke, vertices=8)
    p2 = Vector((math.cos(a) * 0.27, front.y, front.z + math.sin(a) * 0.27))
    cylinder("front spoke %d" % i, front_hub, p2, 0.0032, spoke, vertices=8)
# Hubs and cassette.
cylinder("rear hub", (rear.x, rear.y - 0.05, rear.z),
         (rear.x, rear.y + 0.05, rear.z), 0.045, rim, 24)
cylinder("front hub", (front.x, front.y - 0.05, front.z),
         (front.x, front.y + 0.05, front.z), 0.038, rim, 24)
for i in range(6):
    torus("cassette %d" % i, (0, rear.y + 0.07 + i * 0.012, rear.z),
          0.048 - i * 0.003, 0.004, dark_metal, rot=(0, math.pi / 2, 0),
          major_segments=32, minor_segments=8)
# Frame tubes.
frame_parts = [
    ("chain stay", rear_hub, bb),
    ("seat stay", rear_hub, seat_top),
    ("seat tube", bb, seat_top),
    ("top tube", seat_top, head_top),
    ("down tube", head_bottom, bb),
    ("head tube", head_bottom, head_top),
    ("fork left", head_bottom, front_hub),
]
for name, p1, p2 in frame_parts:
    cylinder(name, p1, p2, 0.025 if "stay" in name or "tube" in name else 0.021,
             frame, 20)
cylinder("front fork 2", (head_bottom.x + 0.035, head_bottom.y, head_bottom.z),
         (front_hub.x + 0.035, front_hub.y, front_hub.z), 0.014, frame, 16)
cylinder("rear dropout", rear_hub, (0, rear.y, rear.z + 0.04), 0.03, frame, 16)
# Seatpost and saddle.
cylinder("seatpost", seat_top, (0, -0.215, 1.02), 0.018, dark_metal, 16)
saddle = box("saddle", (0, -0.225, 1.05), (0.21, 0.15, 0.045), leather, 0.035)
saddle.rotation_euler[0] = -0.06
box("saddle rail", (0, -0.22, 1.015), (0.16, 0.02, 0.012), dark_metal, 0.004)
# Stem and handlebar.
cylinder("stem", head_top, (0, 0.36, 1.11), 0.02, dark_metal, 16)
bar_y = 0.38
bar_z = 1.12
cylinder("handlebar", (-0.33, bar_y, bar_z), (0.33, bar_y, bar_z), 0.016, dark_metal, 16)
cylinder("grip L", (-0.35, bar_y, bar_z), (-0.24, bar_y, bar_z), 0.027, rubber, 16)
cylinder("grip R", (0.24, bar_y, bar_z), (0.35, bar_y, bar_z), 0.027, rubber, 16)
# Brake levers.
curve("brake L", [(-0.22, bar_y - 0.02, bar_z - 0.01),
                  (-0.24, bar_y + 0.02, bar_z - 0.06),
                  (-0.20, bar_y + 0.03, bar_z - 0.10)], 0.008, dark_metal)
curve("brake R", [(0.22, bar_y - 0.02, bar_z - 0.01),
                  (0.24, bar_y + 0.02, bar_z - 0.06),
                  (0.20, bar_y + 0.03, bar_z - 0.10)], 0.008, dark_metal)
# Bell.
bpy.ops.mesh.primitive_uv_sphere_add(segments=32, ring_count=16, radius=0.035,
                                     location=(-0.17, bar_y + 0.01, bar_z + 0.035))
bell = bpy.context.object
bell.scale[2] = 0.65
smooth(bell)
assign(bell, rim)
# Crank and pedals.
crank_z = 0.44
cylinder("bottom bracket", (-0.07, -0.06, crank_z), (0.07, -0.06, crank_z),
         0.035, dark_metal, 20)
disc = cylinder("chainring", (-0.055, -0.06, crank_z), (-0.045, -0.06, crank_z),
                0.105, rim, 40)
for side in (-1, 1):
    crank_end = (side * 0.115, -0.06 + side * 0.14, crank_z - 0.12)
    cylinder("crank %d" % side, (side * 0.03, -0.06, crank_z), crank_end,
             0.017, dark_metal, 12)
    pedal = box("pedal %d" % side, (crank_end[0], crank_end[1], crank_end[2] - 0.02),
                (0.075, 0.10, 0.016), rubber, 0.012)
    pedal.rotation_euler[1] = 0.05
# Chain.
chain_points = []
for i in range(22):
    a = i * math.tau / 22
    chain_points.append((0.0, -0.06 + math.cos(a) * 0.105, crank_z + math.sin(a) * 0.105))
curve("chainring chain", chain_points, 0.006, dark_metal, cyclic=True)
# Mudguard over rear wheel.
guard = []
for i in range(18):
    a = math.pi * 0.18 + i * math.pi * 0.64 / 17
    guard.append((0, rear.y + math.cos(a) * 0.36, rear.z + math.sin(a) * 0.36))
curve("rear mudguard", guard, 0.012, frame_light)
# Tail light and reflector.
# Valve and tiny details.
for side in (-1, 1):
    sphere("valve %d" % side, (side * 0.03, rear.y - 0.315, rear.z),
           (0.012, 0.012, 0.03), dark_metal)

# ---------------------------------------------------------------------------
# Bear
# ---------------------------------------------------------------------------
body = bpy.data.objects.new("bear body root", None)
bpy.context.collection.objects.link(body)
body.location = (0, 0.0, 0.0)

torso = sphere("torso", (0, 0.0, 1.19), (0.29, 0.235, 0.31), fur)
parent_keep(torso, body)
hips = sphere("hips", (0, 0.01, 0.94), (0.21, 0.19, 0.18), fur)
parent_keep(hips, body)
# Vest as a rounded vest band around the torso.
bpy.ops.mesh.primitive_uv_sphere_add(segments=48, ring_count=28, radius=1.0,
                                     location=(0, 0.0, 1.23))
vest_obj = bpy.context.object
vest_obj.name = "vest"
vest_obj.scale = (0.305, 0.248, 0.225)
smooth(vest_obj)
assign(vest_obj, vest)
parent_keep(vest_obj, body)
# Reflective patch on the back of the vest.
for z in (1.115, 1.245):
    strip = box("reflective strip %f" % z, (0, -0.246, z), (0.17, 0.006, 0.022), reflect, 0.003)
    parent_keep(strip, body)
for side in (-1, 1):
    seam = curve("vest seam %d" % side, [(side * 0.11, -0.244, 1.34),
                                        (side * 0.14, -0.25, 1.18),
                                        (side * 0.11, -0.238, 1.02)], 0.006, vest_dark)
    parent_keep(seam, body)
# Shoulder straps.
for side in (-1, 1):
    curve("vest strap %d" % side, [(side * 0.20, 0.03, 1.40),
                                  (side * 0.25, 0.12, 1.24),
                                  (side * 0.22, 0.15, 1.08)], 0.015, vest_dark)
    parent_keep(bpy.context.object, body)
# Neck.
neck = sphere("neck", (0, 0.0, 1.43), (0.13, 0.13, 0.10), fur)
parent_keep(neck, body)
# Tail.
tail = sphere("tail", (0, 0.25, 1.00), (0.075, 0.07, 0.08), fur)
parent_keep(tail, body)
# Legs and feet. Feet rest near the pedals.
for side in (-1, 1):
    hip = (side * 0.14, 0.02, 0.90)
    knee = (side * 0.18, 0.10, 0.68)
    ankle = (side * 0.14, 0.05, 0.49)
    cylinder("thigh %d" % side, hip, knee, 0.085, fur, 20)
    cylinder("shin %d" % side, knee, ankle, 0.065, fur, 20)
    sphere("knee %d" % side, knee, (0.075, 0.075, 0.075), fur)
    foot = sphere("foot %d" % side, (side * 0.145, 0.09, 0.45),
                  (0.085, 0.13, 0.055), fur)
    parent_keep(foot, body)
    # Toe claws.
    for toe in (-1, 0, 1):
        sphere("claw %d %d" % (side, toe),
               (side * 0.145 + toe * 0.025, 0.20, 0.44),
               (0.010, 0.020, 0.010), nose, segments=12, rings=8)
# Arms to the handlebar grips.
for side in (-1, 1):
    shoulder = (side * 0.23, 0.02, 1.34)
    elbow = (side * 0.28, 0.22, 1.18)
    paw = (side * 0.32, 0.37, 1.14)
    cylinder("upper arm %d" % side, shoulder, elbow, 0.078, fur, 20)
    sphere("elbow %d" % side, elbow, (0.072, 0.072, 0.072), fur)
    cylinder("forearm %d" % side, elbow, paw, 0.065, fur, 20)
    hand = sphere("paw %d" % side, paw, (0.075, 0.085, 0.06), fur)
    # Fingers over the grip.
    for finger in (-1, 0, 1):
        sphere("finger %d %d" % (side, finger),
               (side * 0.255 + finger * 0.02, 0.42, 1.10),
               (0.012, 0.025, 0.010), fur, segments=12, rings=8)
# Scarf ring and tails.
bpy.ops.mesh.primitive_torus_add(major_radius=0.145, minor_radius=0.024,
                                 major_segments=48, minor_segments=12,
                                 location=(0, 0.0, 1.445))
scarf_ring = bpy.context.object
scarf_ring.scale[1] = 0.92
assign(scarf_ring, scarf)
parent_keep(scarf_ring, body)

# Head assembly, turned slightly toward the camera for a three-quarter view.
head = bpy.data.objects.new("bear head root", None)
bpy.context.collection.objects.link(head)
head.location = (0, -0.02, 1.62)
head.rotation_euler[2] = math.radians(-18)
head.parent = body

def head_part(obj):
    obj.parent = head
    obj.matrix_parent_inverse = Matrix.Identity(4)
    return obj

skull = sphere("skull", (0, 0, 0), (0.225, 0.205, 0.215), fur)
head_part(skull)
muzzle = sphere("muzzle", (0, 0.17, -0.045), (0.115, 0.105, 0.085), fur_light)
head_part(muzzle)
nose_obj = sphere("nose", (0, 0.265, -0.015), (0.042, 0.030, 0.028), nose)
head_part(nose_obj)
# Smile.
curve("mouth", [(-0.06, 0.245, -0.075), (0, 0.255, -0.095), (0.06, 0.245, -0.075)],
      0.007, nose)
head_part(bpy.context.object)
for side in (-1, 1):
    eye_obj = sphere("eye %d" % side, (side * 0.085, 0.186, 0.055),
                     (0.026, 0.015, 0.030), eye, segments=24, rings=16)
    head_part(eye_obj)
    catch_obj = sphere("catch %d" % side, (side * 0.078, 0.201, 0.066),
                       (0.008, 0.006, 0.010), catch, segments=12, rings=8)
    head_part(catch_obj)
    ear = sphere("ear %d" % side, (side * 0.255, 0.005, 0.015),
                 (0.064, 0.060, 0.062), fur)
    head_part(ear)
    inner = sphere("ear inner %d" % side, (side * 0.25, 0.032, 0.015),
                   (0.038, 0.028, 0.038), ear_inner, segments=24, rings=16)
    head_part(inner)
# Helmet shell and details.
helmet_obj = sphere("helmet", (0, 0.0, 0.115), (0.238, 0.224, 0.130), helmet)
head_part(helmet_obj)
# Brim.
bpy.ops.mesh.primitive_torus_add(major_radius=0.225, minor_radius=0.014,
                                 major_segments=64, minor_segments=10,
                                 location=(0, 0.005, 0.055))
brim = bpy.context.object
brim.scale[1] = 0.93
assign(brim, helmet_dark)
head_part(brim)
# Small front visor and rear vents.
visor = box("visor", (0, 0.205, 0.085), (0.17, 0.055, 0.012), helmet_dark, 0.008)
head_part(visor)
# Vents.

for i in range(3):
    vent = box("vent %d" % i, (0, -0.13, 0.16 - i * 0.055),
               (0.006, 0.028, 0.018), helmet_dark, 0.003)
    head_part(vent)
# Chin strap.
curve("chin strap", [(-0.20, 0.04, 0.08), (-0.17, 0.10, -0.10),
                     (-0.08, 0.16, -0.16)], 0.007, strap)
head_part(bpy.context.object)
curve("chin strap 2", [(0.20, 0.04, 0.08), (0.17, 0.10, -0.10),
                       (0.08, 0.16, -0.16)], 0.007, strap)
head_part(bpy.context.object)

add_fur(torso, 3200, 0.012)
add_fur(hips, 1000, 0.010)
add_fur(neck, 300, 0.010)
for side in (-1, 1):
    add_fur(bpy.data.objects["upper arm %d" % side], 500, 0.009)
    add_fur(bpy.data.objects["forearm %d" % side], 450, 0.009)
    add_fur(bpy.data.objects["thigh %d" % side], 500, 0.009)

# ---------------------------------------------------------------------------
# Camera and lights
# ---------------------------------------------------------------------------
target = bpy.data.objects.new("target", None)
bpy.context.collection.objects.link(target)
target.location = (0, 0.0, 0.9)

camera_data = bpy.data.cameras.new("camera")
camera = bpy.data.objects.new("camera", camera_data)
bpy.context.collection.objects.link(camera)
camera.location = (0.72, -5.15, 2.15)
look_at(camera, target.location)
camera_data.lens = 76
scene.camera = camera

def area(name, loc, energy, color, size):
    data = bpy.data.lights.new(name, "AREA")
    data.energy = energy
    data.color = color
    data.shape = "DISK"
    data.size = size
    obj = bpy.data.objects.new(name, data)
    bpy.context.collection.objects.link(obj)
    obj.location = loc
    look_at(obj, (0, 0, 1.0))
    return obj

area("key", (-2.2, -2.4, 3.6), 360, (1.0, 0.82, 0.62), 3.0)
area("fill", (2.8, -2.0, 1.8), 150, (0.62, 0.76, 1.0), 2.5)
area("rim", (0.6, 2.0, 3.2), 420, (1.0, 0.90, 0.76), 2.0)
area("bounce", (0, -2.2, 0.2), 90, (1.0, 0.86, 0.70), 2.0)
world = bpy.data.worlds.new("world")
scene.world = world
world.use_nodes = True
bg = world.node_tree.nodes.get("Background")
bg.inputs["Color"].default_value = (0.04, 0.05, 0.07, 1.0)
bg.inputs["Strength"].default_value = 0.35

# ---------------------------------------------------------------------------
# Render
# ---------------------------------------------------------------------------

bpy.context.view_layer.update()
anchor = world_to_camera_view(scene, camera, Vector((0, rear.y, 0.0)))
top = world_to_camera_view(scene, camera, Vector((0, rear.y, 1.95)))
bbox = {
    "width": WIDTH,
    "height": HEIGHT,
    "anchor_x": anchor.x,
    "anchor_y": anchor.y,
    "top_y": top.y,
    "lens": camera_data.lens,
    "samples": SAMPLES,
    "preview": PREVIEW,
}
with open(os.path.join(ASSET_DIR, "rider_anchor.json"), "w") as handle:
    json.dump(bbox, handle, indent=2)
print("ANCHOR", bbox)
bpy.ops.render.render(write_still=True)
print("RENDERED", scene.render.filepath)
