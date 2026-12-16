package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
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
 *
 * <p>The frame loop advances the shared fixed step ({@code 1/120 s}, at most six
 * steps per display frame) for both the rules board and the game's input/long-press
 * timer, then lets the renderer animate and draw. That keeps a held direction
 * repeating at the same cadence whether the panel runs at 30, 60 or 120 Hz.</p>
 */
@SuppressLint("ViewConstructor")
final class Merge2048View extends FrameLayout implements SurfaceHolder.Callback {
    private final Merge2048Board board;
    private final Merge2048Game game;
    private final Merge2048Renderer renderer;
    private final Choreographer choreographer = Choreographer.getInstance();
    private final Choreographer.FrameCallback nextFrame = this::onFrame;

    private SurfaceView hdLayer;
    private boolean running, surfaceDrawn, surfaceFailed;
    private float surfaceScale = 1f;
    private long lastFrameNanos;
    private float accumulator;
    private int frames;
    private int fallbackWidth, fallbackHeight;

    Merge2048View(Context context, Merge2048Board board, Merge2048Game game) {
        super(context);
        this.board = board;
        this.game = game;
        renderer = new Merge2048Renderer(context, game, board);
        setBackgroundColor(Merge2048Renderer.BACKGROUND);
        setWillNotDraw(false);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    }

    void start() {
        if (running) return;
        running = true;
        lastFrameNanos = 0;
        accumulator = 0;
        setContentDescription(renderer.describe());
        choreographer.postFrameCallback(nextFrame);
    }

    void stop() {
        running = false;
        choreographer.removeFrameCallback(nextFrame);
    }

    void releaseBackdrop() {
        renderer.releaseBackdrop();
    }

    void resetEffects() {
        renderer.resetEffects();
    }

    void fxDenied(int messageRes) {
        renderer.fxDenied(messageRes);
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
            lastFrameNanos = 0;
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
            RemoteDiagnostics.recordMergeSize(getWidth(), getHeight(), width, height);
            drawSurface();
        }
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceDrawn = false;
    }

    private void onFrame(long frameTimeNanos) {
        if (!running) return;
        float dt = lastFrameNanos == 0 ? 1f / 60f
                : Math.max(0, Math.min(.05f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f));
        lastFrameNanos = frameTimeNanos;
        accumulator = Math.min(.10f, accumulator + dt);
        int steps = 0;
        while (accumulator >= 1f / 120f && steps < 6) {
            board.update(1f / 120f);
            game.tick(1f / 120f);
            accumulator -= 1f / 120f;
            steps++;
        }
        renderer.update(dt);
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
        if (!running && lastFrameNanos == 0) return;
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
            RemoteDiagnostics.recordMergeSize(width, height, width, height);
        }
        renderer.draw(canvas, width, height);
    }
}
