"""Fault-inject the real EGL host on the JVM, using minimal platform stubs.

Requires JDK 17+. This checks thread/error control flow, not Android drivers or
Surface composition. Run: python tools/check_bear_racer_egl.py
"""
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / ".checks/egl"
STUBS = {
    "android/annotation/SuppressLint.java":
        "package android.annotation; public @interface SuppressLint {String[] value();}",
    "android/content/Context.java": "package android.content; public class Context {}",
    "android/os/SystemClock.java": """package android.os; public class SystemClock {
 public static long uptimeMillis(){return System.nanoTime()/1000000;} }""",
    "android/util/Log.java": """package android.util; public class Log {
 public static int w(String t,String m,Throwable e){return 0;} }""",
    "android/view/SurfaceHolder.java": """package android.view;
public interface SurfaceHolder {
 void addCallback(Callback c); void removeCallback(Callback c);
 interface Callback {void surfaceCreated(SurfaceHolder h);
 void surfaceChanged(SurfaceHolder h,int f,int w,int d);
 void surfaceDestroyed(SurfaceHolder h);}
}""",
    "android/view/SurfaceView.java": """package android.view;
public class SurfaceView {
 public SurfaceView(android.content.Context c){}
 private final SurfaceHolder holder=new SurfaceHolder(){
 public void addCallback(SurfaceHolder.Callback c){}
 public void removeCallback(SurfaceHolder.Callback c){}};
 public SurfaceHolder getHolder(){return holder;}
 protected void onDetachedFromWindow(){}
}""",
    "javax/microedition/khronos/egl/EGLConfig.java":
        "package javax.microedition.khronos.egl; public class EGLConfig {}",
    "javax/microedition/khronos/egl/EGLDisplay.java":
        "package javax.microedition.khronos.egl; public class EGLDisplay {}",
    "javax/microedition/khronos/egl/EGLSurface.java":
        "package javax.microedition.khronos.egl; public class EGLSurface {}",
    "javax/microedition/khronos/egl/EGLContext.java": """package javax.microedition.khronos.egl;
public class EGLContext {public static EGL10 backend; public static Object getEGL(){return backend;}}""",
    "javax/microedition/khronos/egl/EGL10.java": """package javax.microedition.khronos.egl;
public interface EGL10 {
 EGLDisplay EGL_NO_DISPLAY=new EGLDisplay(); Object EGL_DEFAULT_DISPLAY=new Object();
 EGLContext EGL_NO_CONTEXT=new EGLContext(); EGLSurface EGL_NO_SURFACE=new EGLSurface();
 int EGL_RED_SIZE=0x3024,EGL_GREEN_SIZE=0x3023,EGL_BLUE_SIZE=0x3022,
 EGL_DEPTH_SIZE=0x3025,EGL_SURFACE_TYPE=0x3033,EGL_WINDOW_BIT=4,EGL_NONE=0x3038;
 EGLDisplay eglGetDisplay(Object o); boolean eglInitialize(EGLDisplay d,int[] v);
 boolean eglChooseConfig(EGLDisplay d,int[] a,EGLConfig[] c,int n,int[] count);
 EGLContext eglCreateContext(EGLDisplay d,EGLConfig c,EGLContext shared,int[] a);
 EGLSurface eglCreateWindowSurface(EGLDisplay d,EGLConfig c,Object window,int[] a);
 boolean eglMakeCurrent(EGLDisplay d,EGLSurface a,EGLSurface b,EGLContext c);
 boolean eglSwapBuffers(EGLDisplay d,EGLSurface s); int eglGetError();
 boolean eglDestroySurface(EGLDisplay d,EGLSurface s);
 boolean eglDestroyContext(EGLDisplay d,EGLContext c); boolean eglTerminate(EGLDisplay d);
}""",
    "tv/gamelobby/android/BearRacerGlRenderer.java": """package tv.gamelobby.android;
import javax.microedition.khronos.egl.EGLConfig;
final class BearRacerGlRenderer {
 volatile boolean ready,failed,drawFailure; volatile int sessions,frames;
 void onSurfaceCreated(Object g,EGLConfig c){sessions++;}
 void onSurfaceChanged(Object g,int w,int h){}
 void onDrawFrame(Object g){if(drawFailure)throw new IllegalStateException("draw");frames++;}
 void fail(Throwable e){ready=false;failed=true;}
}""",
}
CHECK = r"""
package tv.gamelobby.android;
import android.content.Context;
import javax.microedition.khronos.egl.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class BearRacerEglCheck {
 static int checks;
 static final List<BearRacerGlSurface> surfaces=new ArrayList<>();
 static void check(boolean value,String message){
  if(!value)throw new AssertionError(message);checks++;
 }
 static void await(BooleanSupplier value,String message)throws Exception{
  long end=System.nanoTime()+3000000000L;
  while(!value.getAsBoolean()&&System.nanoTime()<end)Thread.sleep(5);
  check(value.getAsBoolean(),message);
 }
 static BearRacerGlSurface start(FakeEgl egl,BearRacerGlRenderer renderer){
  EGLContext.backend=egl;
  BearRacerGlSurface view=new BearRacerGlSurface(new Context(),renderer);
  surfaces.add(view);view.surfaceCreated(view.getHolder());
  view.surfaceChanged(view.getHolder(),0,1920,1080);return view;
 }
 public static void main(String[] args)throws Exception{
  AtomicInteger uncaught=new AtomicInteger();
  Thread.setDefaultUncaughtExceptionHandler((t,e)->{e.printStackTrace();uncaught.incrementAndGet();});
  try {
   for(String stage:new String[]{"display","initialize","config","context","surface","current","swap","throw","draw"}){
    FakeEgl egl=new FakeEgl();egl.stage=stage;
    BearRacerGlRenderer renderer=new BearRacerGlRenderer();renderer.drawFailure=stage.equals("draw");
    BearRacerGlSurface view=start(egl,renderer);
    await(()->renderer.failed,"failure caught: "+stage);
    view.onDetachedFromWindow();
    check(!renderer.ready,"failed session not ready: "+stage);
    if(!stage.equals("display"))check(egl.terminated>0,"display released: "+stage);
   }
   FakeEgl eglMsaaSurf=new FakeEgl();BearRacerGlRenderer renMsaaSurf=new BearRacerGlRenderer();
   eglMsaaSurf.failMsaaSurface=true;
   BearRacerGlSurface viewMsaaSurf=start(eglMsaaSurf,renMsaaSurf);
   await(()->renMsaaSurf.ready,"MSAA surface failure falls back to 0x");
   check(!renMsaaSurf.failed&&eglMsaaSurf.configAttempts>=3,"retried down to 0x on MSAA surface failure");
   viewMsaaSurf.onDetachedFromWindow();

   FakeEgl egl=new FakeEgl();BearRacerGlRenderer renderer=new BearRacerGlRenderer();
   egl.rejectMsaa=true;
   BearRacerGlSurface view=start(egl,renderer);
   await(()->renderer.ready,"first frame presented without MSAA");
   check(egl.configAttempts>=3,"probed 4x/2x MSAA then fell back to 0x");
   int frames=renderer.frames;
   view.onPause();view.requestRender();Thread.sleep(30);
   check(renderer.frames==frames&&!renderer.ready,"paused without drawing");
   check(egl.terminated==1,"pause releases EGL");
   view.onResume();view.requestRender();
   await(()->renderer.ready&&renderer.sessions==2,"resume creates new context");
   view.surfaceDestroyed(view.getHolder());
   check(!renderer.failed&&!renderer.ready&&egl.terminated==2,"destroy releases without failure");
   view.surfaceCreated(view.getHolder());view.surfaceChanged(view.getHolder(),0,3840,2160);
   await(()->renderer.ready&&renderer.sessions==3,"surface recreated");
   egl.stage="swap";view.requestRender();
   await(()->renderer.failed,"swap fails after prior success");
   check(!renderer.ready,"swap failure clears ready");
   view.onDetachedFromWindow();
   check(egl.terminated==3,"failed swap releases session");
   check(!BearRacerGlSurface.stalled(9000,1000,0),"initialization grace");
   check(BearRacerGlSurface.stalled(9001,1000,0),"initialization timeout");
   check(!BearRacerGlSurface.stalled(8000,1000,5000),"frame grace");
   check(BearRacerGlSurface.stalled(8001,1000,5000),"post-ready freeze timeout");
   BearRacerGlSurface unattached=new BearRacerGlSurface(new Context(),new BearRacerGlRenderer());
   surfaces.add(unattached);unattached.release();
   java.lang.reflect.Field field=BearRacerGlSurface.class.getDeclaredField("worker");
   field.setAccessible(true);
   for(BearRacerGlSurface item:surfaces){
    Thread worker=(Thread)field.get(item);
    await(()->!worker.isAlive(),"closed worker exits");
   }
   check(uncaught.get()==0,"no uncaught EGL failures");
   System.out.println("All "+checks+" Bear Racer EGL host checks passed");
  }finally{for(BearRacerGlSurface view:surfaces)view.onDetachedFromWindow();}
 }
 static final class FakeEgl implements EGL10 {
  volatile String stage="";volatile int terminated,configAttempts;volatile boolean rejectMsaa,failMsaaSurface;
  static final EGLConfig MSAA_CFG=new EGLConfig(),BASE_CFG=new EGLConfig();
  public EGLDisplay eglGetDisplay(Object o){return stage.equals("display")?EGL_NO_DISPLAY:new EGLDisplay();}
  public boolean eglInitialize(EGLDisplay d,int[] v){
   if(stage.equals("throw"))throw new IllegalStateException("injected EGL exception");
   return !stage.equals("initialize");
  }
  public boolean eglChooseConfig(EGLDisplay d,int[] a,EGLConfig[] c,int n,int[] count){
   configAttempts++;
   if(stage.equals("config")){count[0]=0;return true;}
   boolean msaa=false;
   if(a!=null){for(int v:a){if(v==0x3032){msaa=true;break;}}}
   if(rejectMsaa&&msaa){count[0]=0;return true;}
   count[0]=1;c[0]=msaa?MSAA_CFG:BASE_CFG;return true;
  }
  public EGLContext eglCreateContext(EGLDisplay d,EGLConfig c,EGLContext s,int[] a){
   return stage.equals("context")?EGL_NO_CONTEXT:new EGLContext();
  }
  public EGLSurface eglCreateWindowSurface(EGLDisplay d,EGLConfig c,Object w,int[] a){
   if(stage.equals("surface")||(failMsaaSurface&&c==MSAA_CFG))return EGL_NO_SURFACE;
   return new EGLSurface();
  }
  public boolean eglMakeCurrent(EGLDisplay d,EGLSurface a,EGLSurface b,EGLContext c){return !stage.equals("current");}
  public boolean eglSwapBuffers(EGLDisplay d,EGLSurface s){return !stage.equals("swap");}
  public int eglGetError(){return 0x300d;}
  public boolean eglDestroySurface(EGLDisplay d,EGLSurface s){return true;}
  public boolean eglDestroyContext(EGLDisplay d,EGLContext c){return true;}
  public boolean eglTerminate(EGLDisplay d){terminated++;return true;}
 }
}
"""

if __name__ == "__main__":
    sources = []
    for name, text in {**STUBS, "tv/gamelobby/android/BearRacerEglCheck.java": CHECK}.items():
        path = OUT / "src" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        sources.append(str(path))
    actual = ROOT / "app/src/main/java/tv/gamelobby/android/BearRacerGlSurface.java"
    if actual.stat().st_size > 314572800:
        raise ValueError("Source exceeds 300 MiB")
    java_home = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    javac = str(java_home / "javac.exe") if (java_home / "javac.exe").exists() else "javac"
    java = str(java_home / "java.exe") if (java_home / "java.exe").exists() else "java"
    classes = str(OUT / "classes")
    subprocess.run([javac, "-encoding", "UTF-8", "-d", classes, *sources, str(actual)], check=True)
    subprocess.run([java, "-cp", classes, "tv.gamelobby.android.BearRacerEglCheck"], check=True)
