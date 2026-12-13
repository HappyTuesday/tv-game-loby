package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.os.Build;
import android.view.Choreographer;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Hosts a physical-resolution SurfaceView for 4K TVs. Ordinary 1080p panels and
 * API 25 devices use the regular View drawing path.
 */
@SuppressLint("ViewConstructor")
final class PuzzleView extends FrameLayout implements SurfaceHolder.Callback {
    private final PuzzleRenderer renderer;
    private final Choreographer choreographer = Choreographer.getInstance();
    private final Choreographer.FrameCallback nextFrame = this::onFrame;

    private SurfaceView hdLayer;
    private boolean running, surfaceDrawn, surfaceFailed;
    private float surfaceScale = 1f;
    private int frames;
    private int fallbackWidth, fallbackHeight;

    PuzzleView(Context context, PuzzleRenderer.Host host, Bitmap image) {
        super(context);
        renderer = new PuzzleRenderer(context, host, image);
        setBackgroundColor(0xff071426);
        setWillNotDraw(false);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setContentDescription(renderer.describe());
    }

    void start() {
        if (running) return;
        running = true;
        choreographer.postFrameCallback(nextFrame);
    }

    void stop() {
        running = false;
        choreographer.removeFrameCallback(nextFrame);
    }

    void drawOnce() {
        if (hdLayer != null && !surfaceFailed) {
            drawSurface();
        } else {
            invalidate();
        }
    }

    void beginSwap(int a, int b) {
        renderer.beginSwap(a, b);
    }

    void beginCelebration() {
        renderer.beginCelebration();
    }

    String describe() {
        return renderer.describe();
    }

    Bitmap referenceBitmap() {
        return renderer.referenceImage();
    }

    void release() {
        stop();
        renderer.release();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!surfaceFailed && Build.VERSION.SDK_INT >= 26) {
            Display display = getDisplay();
            if (display != null) {
                Display.Mode mode = display.getMode();
                Point logical = new Point();
                display.getRealSize(logical);
                surfaceScale = bufferScale(mode.getPhysicalWidth(), mode.getPhysicalHeight(),
                        logical.x, logical.y);
                if (surfaceScale > 1f) {
                    hdLayer = new SurfaceView(getContext());
                    hdLayer.setFocusable(false);
                    hdLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    hdLayer.getHolder().addCallback(this);
                    addView(hdLayer, new FrameLayout.LayoutParams(-1, -1));
                    sizeLayer(getWidth(), getHeight());
                }
            }
        }
        if (running) {
            choreographer.removeFrameCallback(nextFrame);
            choreographer.postFrameCallback(nextFrame);
        }
    }

    static float bufferScale(int physicalW, int physicalH, int logicalW, int logicalH) {
        if (physicalW < 3840 || physicalH < 2160 || logicalW <= 0 || logicalH <= 0) return 1f;
        return Math.max(1f, Math.min(Math.min(3840f / logicalW, 2160f / logicalH),
                Math.min((float) physicalW / logicalW, (float) physicalH / logicalH)));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        sizeLayer(w, h);
    }

    private void sizeLayer(int w, int h) {
        if (hdLayer != null && w > 0 && h > 0) {
            try {
                hdLayer.getHolder().setFixedSize(Math.round(w * surfaceScale),
                        Math.round(h * surfaceScale));
            } catch (RuntimeException ignored) {
                failSurface();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        if (hdLayer != null) {
            hdLayer.getHolder().removeCallback(this);
            removeView(hdLayer);
            hdLayer = null;
        }
        surfaceDrawn = false;
        super.onDetachedFromWindow();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (hdLayer != null && holder == hdLayer.getHolder()) {
            RemoteDiagnostics.recordPuzzleSize(getWidth(), getHeight(), width, height);
            drawSurface();
        }
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceDrawn = false;
    }

    private void onFrame(long frameTimeNanos) {
        if (!running) return;
        drawNow();
        frames++;
        if (frames % 30 == 0) setContentDescription(renderer.describe());
        choreographer.postFrameCallback(nextFrame);
    }

    private void drawNow() {
        if (hdLayer != null && !surfaceFailed) {
            drawSurface();
        } else {
            invalidate();
        }
    }

    private void drawSurface() {
        if (hdLayer == null || surfaceFailed || Build.VERSION.SDK_INT < 26) return;
        Surface surface = hdLayer.getHolder().getSurface();
        if (surface == null || !surface.isValid()) return;
        try {
            Canvas canvas = surface.lockHardwareCanvas();
            try {
                renderer.draw(canvas, canvas.getWidth(), canvas.getHeight());
            } finally {
                surface.unlockCanvasAndPost(canvas);
            }
            if (!surfaceDrawn) {
                surfaceDrawn = true;
                invalidate();
            }
        } catch (IllegalStateException | IllegalArgumentException
                | Surface.OutOfResourcesException | OutOfMemoryError e) {
            failSurface();
        }
    }

    private void failSurface() {
        surfaceFailed = true;
        if (hdLayer != null) {
            hdLayer.getHolder().removeCallback(this);
            hdLayer.setVisibility(GONE);
        }
        surfaceDrawn = false;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (surfaceDrawn) return;
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        if (width != fallbackWidth || height != fallbackHeight) {
            fallbackWidth = width;
            fallbackHeight = height;
            RemoteDiagnostics.recordPuzzleSize(width, height, width, height);
        }
        renderer.draw(canvas, width, height);
    }
}
