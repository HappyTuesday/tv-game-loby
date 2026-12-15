package tv.gamelobby.android;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

/** Owns the entire EGL failure boundary, including setup and buffer swaps. */
@android.annotation.SuppressLint("ViewConstructor") // Created with a renderer, never inflated.
final class BearRacerGlSurface extends SurfaceView implements SurfaceHolder.Callback {
    private final Object gate = new Object();
    private final BearRacerGlRenderer renderer;
    private final Thread worker;
    private boolean resumed = true, available, dirty = true, closed, released = true;
    private int width, height;
    private volatile long lastPresentedAt;
    private volatile long startedAt = SystemClock.uptimeMillis();

    BearRacerGlSurface(Context context, BearRacerGlRenderer renderer) {
        super(context);
        this.renderer = renderer;
        getHolder().addCallback(this);
        worker = new Thread(this::run, "BearRacer-EGL");
        worker.start();
    }

    boolean hasStalled() {
        return stalled(SystemClock.uptimeMillis(), startedAt, lastPresentedAt);
    }

    static boolean stalled(long now, long started, long presented) {
        return presented == 0 ? now - started > 8000 : now - presented > 3000;
    }

    void requestRender() {
        synchronized (gate) {
            dirty = true;
            gate.notifyAll();
        }
    }

    void onResume() {
        synchronized (gate) {
            renderer.ready = false;
            lastPresentedAt = 0;
            startedAt = SystemClock.uptimeMillis();
            resumed = true;
            dirty = true;
            gate.notifyAll();
        }
    }

    void onPause() {
        synchronized (gate) {
            resumed = false;
            renderer.ready = false;
            gate.notifyAll();
            awaitRelease();
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        synchronized (gate) {
            available = true;
            lastPresentedAt = 0;
            startedAt = SystemClock.uptimeMillis();
            dirty = true;
            gate.notifyAll();
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        synchronized (gate) {
            width = w;
            height = h;
            dirty = true;
            gate.notifyAll();
        }
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        synchronized (gate) {
            available = false;
            width = height = 0;
            renderer.ready = false;
            gate.notifyAll();
            awaitRelease();
        }
    }

    void release() {
        synchronized (gate) {
            closed = true;
            renderer.ready = false;
            gate.notifyAll();
            awaitRelease();
        }
        getHolder().removeCallback(this);
    }

    @Override protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }

    private void awaitRelease() {
        long deadline = SystemClock.uptimeMillis() + 1500;
        while (!released && worker.isAlive()) {
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) {
                renderer.fail(new IllegalStateException("EGL release timed out"));
                return;
            }
            try { gate.wait(remaining); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean active() {
        return !closed && resumed && available && width > 0 && height > 0;
    }

    private void run() {
        try {
            while (!renderer.failed) {
                synchronized (gate) {
                    while (!closed && !active()) gate.wait();
                    if (closed) return;
                    released = false;
                }
                try {
                    renderSession();
                } catch (RuntimeException | OutOfMemoryError error) {
                    synchronized (gate) {
                        if (active() || error instanceof OutOfMemoryError) {
                            renderer.fail(error);
                        }
                    }
                } finally {
                    synchronized (gate) {
                        renderer.ready = false;
                        released = true;
                        gate.notifyAll();
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (gate) {
                released = true;
                gate.notifyAll();
            }
        }
    }

    private void renderSession() throws InterruptedException {
        EGL10 egl = (EGL10) EGLContext.getEGL();
        EGLDisplay display = EGL10.EGL_NO_DISPLAY;
        EGLContext context = EGL10.EGL_NO_CONTEXT;
        EGLSurface surface = EGL10.EGL_NO_SURFACE;
        try {
            display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            if (display == EGL10.EGL_NO_DISPLAY
                    || !egl.eglInitialize(display, new int[2])) throw eglError(egl, "initialize");
            EGLConfig config = null;
            String failedOp = "choose config";
            for (int samples : new int[]{4, 2, 0}) {
                EGLConfig candidate = chooseConfig(egl, display, samples);
                if (candidate == null) { failedOp = "choose config"; continue; }
                EGLContext tryCtx = egl.eglCreateContext(display, candidate, EGL10.EGL_NO_CONTEXT,
                        new int[]{0x3098, 2, EGL10.EGL_NONE});
                if (tryCtx == null || tryCtx == EGL10.EGL_NO_CONTEXT) {
                    failedOp = "create context";
                    continue;
                }
                synchronized (gate) {
                    if (!active()) {
                        egl.eglDestroyContext(display, tryCtx);
                        return;
                    }
                }
                EGLSurface trySurface = egl.eglCreateWindowSurface(display, candidate, getHolder(), null);
                if (trySurface == null || trySurface == EGL10.EGL_NO_SURFACE) {
                    egl.eglDestroyContext(display, tryCtx);
                    failedOp = "create surface";
                    continue;
                }
                if (!egl.eglMakeCurrent(display, trySurface, trySurface, tryCtx)) {
                    egl.eglDestroySurface(display, trySurface);
                    egl.eglDestroyContext(display, tryCtx);
                    failedOp = "make current";
                    continue;
                }
                config = candidate;
                context = tryCtx;
                surface = trySurface;
                break;
            }
            if (config == null) throw eglError(egl, failedOp);
            renderer.onSurfaceCreated(null, config);
            int drawnWidth = 0, drawnHeight = 0;
            while (!renderer.failed) {
                int w, h;
                synchronized (gate) {
                    while (active() && !dirty) gate.wait();
                    if (!active()) return;
                    dirty = false;
                    w = width;
                    h = height;
                }
                if (w != drawnWidth || h != drawnHeight) {
                    renderer.onSurfaceChanged(null, w, h);
                    drawnWidth = w;
                    drawnHeight = h;
                }
                renderer.onDrawFrame(null);
                if (renderer.failed) return;
                synchronized (gate) { if (!active()) return; }
                if (!egl.eglSwapBuffers(display, surface)) throw eglError(egl, "swap buffers");
                lastPresentedAt = SystemClock.uptimeMillis();
                renderer.ready = true;
            }
        } finally {
            // All EGL resources belong to this thread and die with this session.
            if (display != EGL10.EGL_NO_DISPLAY) {
                try {
                    egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE,
                            EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);
                    if (surface != null && surface != EGL10.EGL_NO_SURFACE) {
                        egl.eglDestroySurface(display, surface);
                    }
                    if (context != null && context != EGL10.EGL_NO_CONTEXT) {
                        egl.eglDestroyContext(display, context);
                    }
                } catch (RuntimeException error) {
                    Log.w("BearRacer3D", "EGL cleanup failed", error);
                } finally {
                    egl.eglTerminate(display);
                }
            }
        }
    }

    private static EGLConfig chooseConfig(EGL10 egl, EGLDisplay display, int samples) {
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        int[] attributes = samples > 0 ? new int[]{
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                0x3040, 4, 0x3032, 1, 0x3031, samples, EGL10.EGL_NONE
        } : new int[]{
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                0x3040, 4, EGL10.EGL_NONE
        };
        if (egl.eglChooseConfig(display, attributes, configs, 1, count)
                && count[0] > 0 && configs[0] != null) {
            return configs[0];
        }
        return null;
    }

    private static IllegalStateException eglError(EGL10 egl, String operation) {
        return new IllegalStateException("EGL " + operation + ": 0x"
                + Integer.toHexString(egl.eglGetError()));
    }
}
