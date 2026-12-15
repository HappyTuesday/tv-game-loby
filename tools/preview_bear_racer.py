"""Export the Android meshes/shaders for a local WebGL visual check.

Requires JDK 17+. No Android emulator or Python packages required.
python tools/preview_bear_racer.py [--export-only] [--port 8765]
This is a scene inspection tool; gameplay/input/lifecycle must be tested on Android.
"""
import argparse
import ast
import functools
import http.server
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java/tv/gamelobby/android"
OUT = ROOT / ".checks/preview"
STUB = r"""
package android.opengl;
import java.nio.*;
import java.util.*;
public final class GLES20 {
 public static final int GL_ARRAY_BUFFER=1,GL_STATIC_DRAW=2,GL_FLOAT=3,GL_TRIANGLES=4;
 public static final Map<Integer,float[]> buffers=new HashMap<>();
 private static int current,id;
 public static void glGenBuffers(int n,int[] ids,int offset){ids[offset]=++id;}
 public static void glBindBuffer(int target,int buffer){current=buffer;}
 public static void glBufferData(int target,int size,Buffer data,int usage){
  FloatBuffer source=(FloatBuffer)data;
  float[] copy=new float[size/4]; source.get(copy); source.position(0);
  buffers.put(current,copy);
 }
 public static void glVertexAttribPointer(int a,int b,int c,boolean d,int e,int f){}
 public static void glEnableVertexAttribArray(int a){}
 public static void glDisableVertexAttribArray(int a){}
 public static void glVertexAttrib2f(int a,float x,float y){}
 public static void glDrawArrays(int a,int b,int c){}
 public static void glDeleteBuffers(int n,int[] ids,int offset){buffers.remove(ids[offset]);}
}
"""
CTX_STUB = "package android.content; public class Context { public android.content.res.AssetManager getAssets(){return null;} }"
ASSET_STUB = "package android.content.res; public class AssetManager { public java.io.InputStream open(String n)throws java.io.IOException{throw new java.io.IOException(n);} }"
LOG_STUB = "package android.util; public class Log { public static int w(String t,String m,Throwable e){return 0;} }"
EXPORT = r"""
package tv.gamelobby.android;
import java.nio.*;
import java.nio.file.*;
import java.io.*;
import android.opengl.GLES20;
public final class SceneExport {
 BearRacerMesh honey,shadow,flame;
 BearRacerMesh[] obstacles=new BearRacerMesh[4];
 __CREATE_OBJECTS__
 static void writeRaw(float[] data,int floats,Path path)throws Exception{
  ByteBuffer b=ByteBuffer.allocate(8+data.length*4).order(ByteOrder.LITTLE_ENDIAN);
  b.put(new byte[]{66,82,77,(byte)(floats==BearRacerMesh.FLOATS_UV?51:50)});
  b.putInt(data.length/floats);
  for(float v:data)b.putFloat(v);
  Files.write(path,b.array());
 }
 static void write(BearRacerMesh mesh,Path path)throws Exception{
  float[] data=GLES20.buffers.get(mesh.bufferId());
  writeRaw(data,mesh.floats(),path);
  mesh.release();
 }
 public static void main(String[] args)throws Exception{
  Path out=Paths.get(args[0]);
  File propsDir=new File(args[1]);
  BearRacerScenery scenery=BearRacerScenery.loadFromDirectory(propsDir);
  SceneExport exporter=new SceneExport();exporter.createObjects();
  write(exporter.honey,out.resolve("honey.brm"));
  write(exporter.shadow,out.resolve("shadow.brm"));
  write(exporter.flame,out.resolve("flame.brm"));
  for(int i=0;i<4;i++)write(exporter.obstacles[i],out.resolve("obstacle"+i+".brm"));
  try(PrintWriter json=new PrintWriter(out.resolve("courses.json").toFile(),"UTF-8")){
   json.print("[");
   for(int level=0;level<4;level++){
    if(level>0)json.print(",");
    int count=(int)Math.ceil((BearRacerBoard.goal(level)+360)/BearRacerCourse.CHUNK);
    java.util.List<Integer> lightChunks=new java.util.ArrayList<>();
    java.util.List<Integer> propChunks=new java.util.ArrayList<>();
    java.util.List<Integer> foliageChunks=new java.util.ArrayList<>();
    for(int i=0;i<count;i++){
     BearRacerCourse.ChunkData cd=BearRacerCourse.buildChunkData(level,i,scenery);
     writeRaw(cd.terrain,BearRacerMesh.FLOATS,out.resolve("course"+level+"-"+i+".brm"));
     if(cd.lights!=null){writeRaw(cd.lights,BearRacerMesh.FLOATS,out.resolve("courseLights"+level+"-"+i+".brm"));lightChunks.add(i);}
     if(cd.props!=null){writeRaw(cd.props,BearRacerMesh.FLOATS_UV,out.resolve("courseProps"+level+"-"+i+".brm"));propChunks.add(i);}
     if(cd.foliage!=null){writeRaw(cd.foliage,BearRacerMesh.FLOATS_UV,out.resolve("courseFoliage"+level+"-"+i+".brm"));foliageChunks.add(i);}
    }
    BearRacerBoard b=new BearRacerBoard(new BearRacerBoard.Listener(){
     public void onHoney(int p,int c){} public void onCrash(int h){}
     public void onCheckpoint(int i){} public void onZone(BearRacerBoard.Zone z,boolean e){}
     public void onFinish(){} public void onFailed(){}
    });b.start(level);
    json.print("{\"count\":"+count+",\"lights\":"+lightChunks.toString()+",\"props\":"+propChunks.toString()+",\"foliage\":"+foliageChunks.toString()+",\"goal\":"+b.goal()+",\"sky\":"+BearRacerCourse.SKY[level]
      +",\"fog\":"+BearRacerCourse.FOG[level]+",\"centers\":[");
    for(int i=0;i<1400;i++){if(i>0)json.print(",");json.print(BearRacerBoard.roadOffset(level,i*2));}
    json.print("],\"obstacles\":[");
    for(int i=0;i<b.obstacleCount();i++){if(i>0)json.print(",");
     json.print("["+b.obstacleZ(i)+","+b.obstacleLane(i)+","+b.obstacleType(i)+"]");}
    json.print("],\"honey\":[");
    for(int i=0;i<b.pickupCount();i++){if(i>0)json.print(",");
     json.print("["+b.pickupZ(i)+","+b.pickupLane(i)+"]");}
    json.print("]}");
   }json.print("]");
  }
 }
}
"""


def small_text(path):
    if path.stat().st_size > 314572800:
        raise ValueError(f"File exceeds 300 MiB: {path}")
    return path.read_text(encoding="utf-8")


def extract_fx(renderer):
    def floats(text):
        return [float(x.rstrip("fF")) for x in re.findall(r"-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?[fF]?", text)]

    def vec_array(name):
        block = re.search(rf"float\[\]\[\]\s+{name}\s*=\s*\{{([\s\S]*?)\}};", renderer)[1]
        rows = []
        for entry in re.findall(r"(?:normalizeVec\(([^)]+)\)|\{([^}]+)\})", block):
            nums = floats(entry[0] or entry[1])
            if entry[0]:
                l = (nums[0] ** 2 + nums[1] ** 2 + nums[2] ** 2) ** 0.5
                nums = [v / l for v in nums]
            rows.append(nums)
        return rows

    def scalar_array(name):
        block = re.search(rf"float\[\]\s+{name}\s*=\s*\{{([^}}]+)\}};", renderer)[1]
        return floats(block)

    keys2d = ("SUN_DIR", "SUN_COLOR", "GROUND_BOUNCE", "RIM_COLOR", "LIFT", "GAIN")
    keys1d = ("EXPOSURE", "SATURATION", "AMBIENT_BASE", "SUN_BASE",
              "HEIGHT_FOG", "HEIGHT_FOG_BASE", "HEIGHT_FOG_RATE", "BLOOM_STRENGTH")
    fx = {k: vec_array(k) for k in keys2d}
    for k in keys1d:
        fx[k] = scalar_array(k)
    return fx


def export():
    OUT.mkdir(parents=True, exist_ok=True)
    src = OUT / "src"
    src.mkdir(exist_ok=True)
    (OUT / "classes").mkdir(exist_ok=True)
    renderer = small_text(JAVA / "BearRacerGlRenderer.java")
    create = renderer.split("    private void createObjects() {", 1)[1]
    create = "private void createObjects() {" + create.split(
        "    private static float tangent(", 1)[0]
    (src / "GLES20.java").write_text(STUB, encoding="utf-8")
    (src / "Context.java").write_text(CTX_STUB, encoding="utf-8")
    (src / "AssetManager.java").write_text(ASSET_STUB, encoding="utf-8")
    (src / "Log.java").write_text(LOG_STUB, encoding="utf-8")
    (src / "SceneExport.java").write_text(
        EXPORT.replace("__CREATE_OBJECTS__", create), encoding="utf-8")
    java_home = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    javac = str(java_home / "javac.exe") if (java_home / "javac.exe").exists() else "javac"
    java = str(java_home / "java.exe") if (java_home / "java.exe").exists() else "java"
    subprocess.run([javac, "-encoding", "UTF-8", "-d", str(OUT / "classes"),
                    str(src / "GLES20.java"), str(src / "Context.java"),
                    str(src / "AssetManager.java"), str(src / "Log.java"),
                    str(src / "SceneExport.java"),
                    *(str(JAVA / f"{name}.java") for name in
                      ("BearRacerBoard", "BearRacerCourse", "BearRacerMesh", "BearRacerScenery"))], check=True)
    subprocess.run([java, "-cp", str(OUT / "classes"),
                    "tv.gamelobby.android.SceneExport", str(OUT),
                    str(ROOT / "app/src/main/assets/bear-racer/props")], check=True)
    constants = {}
    for name in ("VERTEX", "FRAGMENT", "SKY_VERTEX", "SKY_FRAGMENT",
                 "SHADOW_VERTEX", "SHADOW_FRAGMENT",
                 "BLOOM_VERTEX", "BLOOM_FRAGMENT", "BLUR_VERTEX", "BLUR_FRAGMENT", "COMP_FRAGMENT"):
        block = renderer.split(f"private static final String {name} =", 1)[1]
        tokens = re.match(r'\s*((?:"(?:\\.|[^"\\])*"\s*\+?\s*)+);', block)
        if tokens is None:
            raise ValueError(f"Cannot extract {name}; update preview exporter")
        constants[name] = "".join(ast.literal_eval(s) for s in
                                  re.findall(r'"(?:\\.|[^"\\])*"', tokens[1]))
    (OUT / "shaders.json").write_text(json.dumps(constants), encoding="utf-8")
    (OUT / "fx.json").write_text(json.dumps(extract_fx(renderer)), encoding="utf-8")
    for name in ("racer.brm", "racer-body.brm", "racer-wheel.brm",
                 "surface-detail.png", "surface-normal.png", "bund-skyline-refl.png"):
        asset = ROOT / "app/src/main/assets/bear-racer" / name
        if asset.stat().st_size > 314572800:
            raise ValueError(f"Asset exceeds file limit: {asset}")
        shutil.copyfile(asset, OUT / name)
    for twin in ("world-albedo-atlas.png", "foliage-rgb.png", "foliage-alpha.png"):
        asset = ROOT / "assets/bear-racer/atlas-preview" / twin
        if asset.stat().st_size > 314572800:
            raise ValueError(f"Asset exceeds file limit: {asset}")
        shutil.copyfile(asset, OUT / twin)
    shutil.copyfile(ROOT / "tools/bear_racer_preview.html", OUT / "index.html")
    print(f"Exported Android geometry and shaders to {OUT}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--export-only", action="store_true")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    export()
    if not args.export_only:
        print(f"Scene preview: http://127.0.0.1:{args.port}", flush=True)
        handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(OUT))
        http.server.ThreadingHTTPServer(("127.0.0.1", args.port), handler).serve_forever()
