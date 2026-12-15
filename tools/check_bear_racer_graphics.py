"""JVM fault injection for the real GLES material/mesh code, not a GPU benchmark.

python tools/check_bear_racer_graphics.py (JDK 17+, no Python packages required)
"""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import math
import struct
from PIL import Image
import numpy as np

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java/tv/gamelobby/android"
OUT = ROOT / ".checks/graphics"
STUBS = {
    "android/content/Context.java": """
package android.content;
public class Context {
 public final android.content.res.AssetManager assets=new android.content.res.AssetManager();
 public android.content.res.AssetManager getAssets(){return assets;}
}""",
    "android/content/res/AssetManager.java": """
package android.content.res;
public class AssetManager {
 public boolean missing;
 public static java.util.Map<String,byte[]> files=new java.util.HashMap<>();
 public java.io.InputStream open(String name)throws java.io.IOException {
  if(missing)throw new java.io.IOException("injected missing texture");
  if(files.containsKey(name))return new java.io.ByteArrayInputStream(files.get(name));
  return new java.io.ByteArrayInputStream(new byte[0]);
 }
}""",
    "android/graphics/Bitmap.java": """
package android.graphics;
public class Bitmap {
 public enum Config {ARGB_8888}
 public static int recycled;
 public int getWidth(){return BitmapFactory.width;} public int getHeight(){return 1024;}
 public void recycle(){recycled++;}
}""",
    "android/graphics/BitmapFactory.java": """
package android.graphics;
public class BitmapFactory {
 public static int width=1024; public static boolean corrupt;
 public static class Options {public boolean inScaled=true,inPremultiplied=true;public Bitmap.Config inPreferredConfig;}
 public static Bitmap decodeStream(java.io.InputStream s,Object p,Options o){
  if(o.inScaled||o.inPremultiplied)throw new AssertionError("scalar data must not be scaled or premultiplied");
  return corrupt?null:new Bitmap();
 }
}""",
    "android/util/Log.java": """
package android.util;public class Log {
 public static int w(String t,String m){return 0;}
 public static int w(String t,String m,Throwable e){return 0;}
}""",
    "android/opengl/GLUtils.java": """
package android.opengl;public class GLUtils {
 public static boolean fail;
 public static void texImage2D(int t,int l,android.graphics.Bitmap b,int border){
  if(fail){fail=false;GLES20.error=999;}
 }
}""",
}
GL = """
package android.opengl;
import java.nio.*;import java.util.*;
public class GLES20 {
 __CONSTANTS__
 public static int precision=23,maxTexture=4096,maxRenderbuffer=4096,error,id,boundTexture;
 public static int targetSize,failSize; public static boolean failAll;
 public static float anisotropy;public static String extensions="";
 public static byte[] pixel;public static float[] vertices;
 public static final Set<Integer> textures=new HashSet<>(),buffers=new HashSet<>(),frames=new HashSet<>(),depths=new HashSet<>();
 public static int compressedUploads;
 public static void reset(){
  precision=23;maxTexture=maxRenderbuffer=4096;error=id=targetSize=failSize=compressedUploads=0;
  failAll=false;anisotropy=0;extensions="";pixel=null;
  textures.clear();buffers.clear();frames.clear();depths.clear();
 }
 public static int glGetError(){int e=error;error=0;return e;}
 public static String glGetString(int key){return extensions;}
 public static void glGetFloatv(int key,float[] out,int i){out[i]=8;}
 public static void glTexParameterf(int t,int k,float v){anisotropy=v;}
 public static void glGetShaderPrecisionFormat(int s,int t,int[] r,int ri,int[] p,int pi){p[pi]=precision;}
 public static void glGetIntegerv(int k,int[] out,int i){out[i]=k==GL_MAX_TEXTURE_SIZE?maxTexture:maxRenderbuffer;}
 static void gen(int n,int[] out,int off,Set<Integer> set){for(int k=0;k<n;k++){out[off+k]=++id;set.add(id);}}
 static void del(int n,int[] out,int off,Set<Integer> set){for(int k=0;k<n;k++){set.remove(out[off+k]);}}
 public static void glGenTextures(int n,int[] out,int off){gen(n,out,off,textures);}
 public static void glDeleteTextures(int n,int[] out,int off){del(n,out,off,textures);}
 public static void glGenFramebuffers(int n,int[] out,int off){gen(n,out,off,frames);}
 public static void glDeleteFramebuffers(int n,int[] out,int off){del(n,out,off,frames);}
 public static void glGenRenderbuffers(int n,int[] out,int off){gen(n,out,off,depths);}
 public static void glDeleteRenderbuffers(int n,int[] out,int off){del(n,out,off,depths);}
 public static void glCompressedTexImage2D(int t,int lvl,int fmt,int w,int h,int b,int size,Buffer data){
  if(failAll)error=999; else compressedUploads++;
 }
 public static void glEnableVertexAttribArray(int a){}
 public static void glDisableVertexAttribArray(int a){}
 public static void glVertexAttrib2f(int a,float x,float y){}
 public static void glBindTexture(int t,int v){boundTexture=v;}
 public static void glTexParameteri(int t,int k,int v){}
 public static void glGenerateMipmap(int t){}
 public static void glTexImage2D(int a,int b,int c,int w,int h,int d,int e,int f,Buffer data){
  targetSize=w;
  if(data!=null){ByteBuffer src=(ByteBuffer)data;pixel=new byte[src.remaining()];src.get(pixel);}
  if(w>1&&(failAll||w==failSize))error=999;
 }
 public static void glBindFramebuffer(int t,int v){}
 public static void glBindRenderbuffer(int t,int v){}
 public static void glRenderbufferStorage(int a,int b,int w,int h){}
 public static void glFramebufferTexture2D(int a,int b,int c,int d,int e){}
 public static void glFramebufferRenderbuffer(int a,int b,int c,int d){}
 public static int glCheckFramebufferStatus(int target){
  return failAll||targetSize==failSize?999:GL_FRAMEBUFFER_COMPLETE;
 }
 public static void glGenBuffers(int n,int[] out,int off){gen(n,out,off,buffers);}
 public static void glDeleteBuffers(int n,int[] out,int off){del(n,out,off,buffers);}
 public static void glBindBuffer(int t,int v){}
 public static void glBufferData(int t,int size,Buffer data,int usage){
  FloatBuffer src=(FloatBuffer)data;vertices=new float[size/4];src.get(vertices);
 }
 public static void glVertexAttribPointer(int a,int b,int c,boolean d,int e,int f){}
 public static void glDrawArrays(int a,int b,int c){}
}
"""
CHECK = r"""
package tv.gamelobby.android;
import android.opengl.*;import android.graphics.*;import android.content.*;
import java.io.*;import java.nio.*;import java.nio.file.*;
public class GraphicsCheck {
 static int checks;
 static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
 static void clean(){check(GLES20.textures.isEmpty()&&GLES20.frames.isEmpty()&&GLES20.depths.isEmpty(),"optional resources cleaned");}
 static byte[] data(int version,int count){
  int floats=version==1?10:(version==3?16:14);
  ByteBuffer b=ByteBuffer.allocate(8+Math.max(0,count)*floats*4).order(ByteOrder.LITTLE_ENDIAN);
  b.put(new byte[]{66,82,77,(byte)(48+version)}).putInt(count);
  while(b.hasRemaining())b.putFloat(0);
  return b.array();
 }
 static void bad(byte[] bytes,String label)throws Exception {
  int count=GLES20.buffers.size();boolean rejected=false;
  try{BearRacerMesh.load(new ByteArrayInputStream(bytes));}catch(IOException e){rejected=true;}
  check(rejected,label);check(GLES20.buffers.size()==count,"bad mesh never uploads");
 }
 public static void main(String[] args)throws Exception {
  GLES20.reset();
  BearRacerMaterials.Shadow s=BearRacerMaterials.Shadow.create();
  check(s!=null&&s.size==2048,"full shadow target");s.release();clean();
  GLES20.reset();GLES20.precision=22;
  check(BearRacerMaterials.Shadow.create()==null,"insufficient highp disabled");clean();
  GLES20.reset();GLES20.precision=0;
  check(BearRacerMaterials.Shadow.create()==null,"missing highp disabled");clean();
  GLES20.reset();GLES20.maxTexture=1024;
  s=BearRacerMaterials.Shadow.create();check(s!=null&&s.size==1024,"texture cap respected");s.release();clean();
  GLES20.reset();GLES20.maxRenderbuffer=512;
  check(BearRacerMaterials.Shadow.create()==null,"depth cap respected");clean();
  GLES20.reset();GLES20.failSize=2048;
  s=BearRacerMaterials.Shadow.create();
  check(s!=null&&s.size==1024,"2048 failure retries 1024");
  check(GLES20.textures.size()==1&&GLES20.depths.size()==1,"failed target has no leaks");
  check(GLES20.glGetError()==GLES20.GL_NO_ERROR,"optional error drained");s.release();clean();
  GLES20.reset();GLES20.failAll=true;
  check(BearRacerMaterials.Shadow.create()==null,"all target failures disable shadows");
  check(GLES20.glGetError()==GLES20.GL_NO_ERROR,"failed target errors drained");clean();
  Context context=new Context();
  for(int failure=0;failure<4;failure++){
   GLES20.reset();context.assets.missing=failure==0;BitmapFactory.corrupt=failure==1;
   BitmapFactory.width=failure==2?512:1024;GLUtils.fail=failure==3;
   int id=BearRacerMaterials.loadDetail(context,false);
   check(GLES20.textures.size()==1&&id!=0,"texture fallback stays available");
   check(GLES20.pixel!=null&&(GLES20.pixel[0]&255)==128,"neutral detail texel");
   check(GLES20.glGetError()==GLES20.GL_NO_ERROR,"texture errors drained");
  }
  GLES20.reset();context.assets.missing=true;
  BearRacerMaterials.loadDetail(context,true);
  check((GLES20.pixel[0]&255)==128&&(GLES20.pixel[2]&255)==255,"neutral normal and AO texel");
  GLES20.reset();context.assets.missing=false;BitmapFactory.corrupt=false;BitmapFactory.width=1024;
  GLES20.extensions="GL_EXT_texture_filter_anisotropic";
  BearRacerMaterials.loadDetail(context,true);
  check(GLES20.anisotropy==4,"supported anisotropy capped at 4");
  check(Bitmap.recycled>=3,"decoded bitmaps recycled including failed uploads");
  GLES20.reset();
  BearRacerMesh mesh=BearRacerMesh.load(new ByteArrayInputStream(data(1,3)));
  check(GLES20.vertices.length==42&&GLES20.vertices[11]==.65f&&GLES20.vertices[13]==1,"BRM1 defaults");
  check(!mesh.hasUv&&mesh.stride()==56&&mesh.bytes()==168,"BRM1 stride/bytes");
  mesh.release();check(GLES20.buffers.isEmpty(),"mesh release");
  mesh=BearRacerMesh.load(new ByteArrayInputStream(data(2,3)));
  check(GLES20.vertices.length==42&&!mesh.hasUv&&mesh.stride()==56,"BRM2 accepted");mesh.release();
  mesh=BearRacerMesh.load(new ByteArrayInputStream(data(3,3)));
  check(GLES20.vertices.length==48&&mesh.hasUv&&mesh.stride()==64&&mesh.bytes()==192,"BRM3 accepted with UV");
  mesh.draw(0,1,2,3,4);mesh.release();
  bad(new byte[0],"empty");bad(data(2,0),"zero vertices");bad(data(2,4),"non-triangle");
  byte[] invalid=data(2,3);invalid[0]=0;bad(invalid,"bad magic");
  invalid=data(3,3);invalid[3]=52;bad(invalid,"BRM4 unknown magic rejected");
  invalid=data(2,3);ByteBuffer.wrap(invalid).order(ByteOrder.LITTLE_ENDIAN).putFloat(8,Float.NaN);bad(invalid,"NaN");
  invalid=data(2,3);ByteBuffer.wrap(invalid).order(ByteOrder.LITTLE_ENDIAN).putInt(4,60003);bad(invalid,"over budget");
  bad(java.util.Arrays.copyOf(data(2,3),10),"truncated");bad(java.util.Arrays.copyOf(data(2,3),177),"trailing data");
  for(String name:new String[]{"racer","racer-body","racer-wheel"}){
   Path p=Paths.get(args[0],"app/src/main/assets/bear-racer/"+name+".brm");
   if(Files.size(p)>314572800)throw new AssertionError("file size limit");
   try(InputStream in=Files.newInputStream(p)){mesh=BearRacerMesh.load(in);}
   check(GLES20.vertices.length>0&&mesh.hasUv,"real "+name+" loads as BRM3");mesh.release();
  }
  // Bloom FBO allocation, failure cleanup, and release.
  GLES20.reset();
  BearRacerMaterials.Bloom bl=BearRacerMaterials.Bloom.create();
  check(bl!=null&&GLES20.frames.size()==3&&GLES20.textures.size()==3&&GLES20.depths.size()==1,"bloom target created");
  bl.release();clean();
  GLES20.reset();GLES20.failAll=true;
  check(BearRacerMaterials.Bloom.create()==null,"bloom failure returns null");
  check(GLES20.glGetError()==GLES20.GL_NO_ERROR,"bloom failure drains GL errors");clean();
  // ETC1 atlas loading, missing-extension fallback, and real ETC1 asset upload.
  GLES20.reset();context.assets.missing=false;
  byte[] etcBytes=Files.readAllBytes(Paths.get(args[0],"app/src/main/assets/bear-racer/foliage-rgb.etc1"));
  context.assets.files.put("bear-racer/foliage-rgb.etc1",etcBytes);
  int fallbackId=BearRacerMaterials.loadEtc1Atlas(context,"bear-racer/foliage-rgb.etc1",false,0xffffffff);
  check(fallbackId!=0&&GLES20.compressedUploads==0&&GLES20.textures.size()==1,"missing ETC1 ext falls back cleanly");
  GLES20.reset();GLES20.extensions="GL_OES_compressed_ETC1_RGB8_texture GL_EXT_texture_filter_anisotropic";
  int etcId=BearRacerMaterials.loadEtc1Atlas(context,"bear-racer/foliage-rgb.etc1",false,0xffffffff);
  check(etcId!=0&&GLES20.compressedUploads==11&&GLES20.textures.size()==1,"valid ETC1 1024^2 uploads all 11 mip levels");
  GLES20.reset();GLES20.extensions="GL_OES_compressed_ETC1_RGB8_texture";GLES20.failAll=true;
  int errId=BearRacerMaterials.loadEtc1Atlas(context,"bear-racer/foliage-rgb.etc1",false,0xffffffff);
  check(errId!=0&&GLES20.glGetError()==GLES20.GL_NO_ERROR,"ETC1 upload error falls back cleanly");
  check(GLES20.buffers.isEmpty(),"all mesh resources released");
  System.out.println("BearRacer graphics checks passed: "+checks+
   " (JVM resource/error control flow; GPU and Android composition not measured)");
 }
}
"""


def main():
    def half(value):
        try:
            rounded = struct.unpack("<e", struct.pack("<e", value))[0]
        except OverflowError:
            return math.copysign(math.inf, value)
        # Also exercise implementations that flush half subnormals to zero.
        return 0.0 if abs(rounded) < 2**-14 else rounded
    for distance in (.35, .36, 1, 12, 95, 256, 300, 340, 390, 750):
        for direction in ((1, 0, 0), (1/math.sqrt(3),)*3, (.6, 0, .8)):
            vector = [half(distance * n / 16) for n in direction]
            squared = half(sum(half(n*n) for n in vector))
            length = half(math.sqrt(squared))
            recovered = half(length*16)
            normal = [half(n/length) for n in vector]
            assert math.isfinite(recovered) and abs(recovered-distance) <= distance*.003
            assert all(math.isfinite(n) for n in normal)
            assert abs(sum(n*n for n in normal)-1) < .006
    assert not math.isfinite(half(half(300)*half(300))), (
        "the half-precision test must reproduce the original overflow")
    print("Mediump distance/direction checks passed: 30 cases, near plane to 750 m")
    meshes = {}
    for name in ("racer", "racer-body", "racer-wheel"):
        path = ROOT / f"app/src/main/assets/bear-racer/{name}.brm"
        if path.stat().st_size > 314572800:
            raise ValueError(f"File exceeds 300 MiB: {path}")
        raw = path.read_bytes()
        magic = raw[:4]
        assert magic in (b"BRM2", b"BRM3"), f"Unexpected magic {magic} for {name}"
        floats = 16 if magic == b"BRM3" else 14
        count = struct.unpack_from("<I", raw, 4)[0]
        assert len(raw) == 8 + count * floats * 4
        meshes[name] = list(struct.iter_unpack(f"<{floats}f", raw[8:]))
        for vertex in meshes[name]:
            assert all(math.isfinite(v) for v in vertex)
            assert abs(sum(n*n for n in vertex[3:6])-1) < .001
    # Verify all BRM3 scenery prefabs
    props_dir = ROOT / "app/src/main/assets/bear-racer/props"
    prop_files = sorted(props_dir.glob("*.brm"))
    assert len(prop_files) >= 15, f"Expected >= 15 BRM3 scenery prefabs, found {len(prop_files)}"
    for pf in prop_files:
        raw = pf.read_bytes()
        assert raw[:4] == b"BRM3", f"Expected BRM3 for {pf.name}"
        count = struct.unpack_from("<I", raw, 4)[0]
        assert count >= 3 and count % 3 == 0 and len(raw) == 8 + count * 64
        for vertex in struct.iter_unpack("<16f", raw[8:]):
            assert all(math.isfinite(v) for v in vertex)
            assert abs(sum(n*n for n in vertex[3:6])-1) < .002
    # Verify ETC1 atlases match their PNG preview twins (dimensions, mip count, SHA-256 source hash)
    manifest = json.loads((ROOT / "assets/bear-racer/atlas-preview/atlas-manifest.json").read_text(encoding="utf-8"))
    for key in ("world-albedo-atlas", "foliage-rgb", "foliage-alpha"):
        etc_raw = (ROOT / f"app/src/main/assets/bear-racer/{key}.etc1").read_bytes()
        assert etc_raw[:4] == b"ETC1"
        ew, eh, elv = struct.unpack_from("<III", etc_raw, 4)
        ehash = etc_raw[16:48].hex()
        png_img = Image.open(ROOT / f"assets/bear-racer/atlas-preview/{key}.png").convert("RGB")
        assert png_img.size == (ew, eh)
        png_hash = hashlib.sha256(np.asarray(png_img, dtype=np.uint8).tobytes()).hexdigest()
        assert ehash == png_hash == manifest[key]["sha256"], f"ETC1/PNG source hash mismatch for {key}"
        assert elv == manifest[key]["levels"]
    print(f"Scenery BRM3 ({len(prop_files)} prefabs) and ETC1/PNG twin SHA-256 checks passed")
    complete = meshes["racer"]
    assert max(abs(v[0]) for v in complete) <= .951
    assert max(abs(v[2]) for v in complete) <= 1.651
    def points(vertices):
        return {tuple(round(p, 4) for p in v[:3]) for v in vertices}
    assembled = list(meshes["racer-body"])
    for side in (-1, 1):
        for axle in (.96, -1):
            assembled += [(side*(v[0]+.76), v[1]+.43, v[2]+axle)
                          for v in meshes["racer-wheel"]]
    # Mirroring changes which vertices are repeated across triangle diagonals.
    # Compare occupied positions rather than duplicate triangle-vertex counts.
    original = points(complete)
    rebuilt = points(assembled)
    assert len(complete) == len(assembled) and original == rebuilt, (
        "split wheels must reconstruct the stationary full model")
    print(f"Model bounds/normals/reassembly passed; uploaded unique vertices: "
          f"{len(meshes['racer-body']) + len(meshes['racer-wheel'])}, "
          f"full model: {len(complete)}")
    sources = {}
    for name in ("BearRacerMaterials", "BearRacerMesh", "BearRacerPerf"):
        path = JAVA / (name + ".java")
        if path.stat().st_size > 314572800:
            raise ValueError(f"File exceeds 300 MiB: {path}")
        sources[name] = path.read_text(encoding="utf-8")
    names = sorted(set(re.findall(r"GLES20\.(GL_\w+)", "".join(sources.values()))))
    constants = "public static final int " + ",".join(
        f"{name}={0 if name == 'GL_NO_ERROR' else i+1}" for i, name in enumerate(names)) + ";"
    stubs = dict(STUBS)
    stubs["android/opengl/GLES20.java"] = GL.replace("__CONSTANTS__", constants)
    stubs["tv/gamelobby/android/GraphicsCheck.java"] = CHECK
    paths = []
    for relative, text in stubs.items():
        path = OUT / "src" / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        paths.append(str(path))
    java_home = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    javac = str(java_home / "javac.exe") if (java_home / "javac.exe").exists() else "javac"
    java = str(java_home / "java.exe") if (java_home / "java.exe").exists() else "java"
    subprocess.run([javac, "-encoding", "UTF-8",
                    "-d", str(OUT / "classes"), *paths,
                    *(str(JAVA / f"{name}.java") for name in sources)], check=True)
    subprocess.run([java, "-cp", str(OUT / "classes"),
                    "tv.gamelobby.android.GraphicsCheck", str(ROOT)], check=True)


if __name__ == "__main__":
    main()
