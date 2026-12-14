package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.app.ActivityManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.os.Build;
import android.view.Choreographer;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Hosts realtime 3D and a transparent HUD at the display's physical resolution.
 * Older devices and failed surfaces retain the complete Canvas drawing path.
 */
@SuppressLint("ViewConstructor")
final class BearRacerView extends FrameLayout implements SurfaceHolder.Callback {
    private final BearRacerGame game;
    private final BearRacerRenderer renderer;
    private final BearRacerBoard board;
    private final Choreographer choreographer = Choreographer.getInstance();
    private final Choreographer.FrameCallback nextFrame = this::onFrame;

    private SurfaceView hdLayer;
    private BearRacerGlSurface glLayer;
    private BearRacerGlRenderer glRenderer;
    private boolean glPaused = true;
    private boolean running, surfaceDrawn, surfaceFailed;
    private float surfaceScale = 1f;
    private long lastFrameNanos;
    private int frames;
    private int fallbackWidth, fallbackHeight;

    BearRacerView(Context context, BearRacerBoard board, BearRacerGame game) {
        super(context);
        this.game = game;
        this.board = board;
        renderer = new BearRacerRenderer(context, game, board);
        setBackgroundColor(0xff141922);
        setWillNotDraw(false);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    }

    void start() {
        if (running) return;
        running = true;
        if (glLayer != null && glPaused) {
            glRenderer.ready = false;
            glRenderer.publish(board, game.phase(), game.selectedLevel());
            glLayer.onResume();
            glPaused = false;
        }
        lastFrameNanos = 0;
        choreographer.postFrameCallback(nextFrame);
    }

    void stop() {
        running = false;
        choreographer.removeFrameCallback(nextFrame);
        if (glLayer != null && !glPaused) {
            glLayer.onPause();
            glPaused = true;
        }
    }

    void releaseBackdrop() {
        renderer.releaseBackdrop();
    }

    void resetEffects() {
        renderer.resetEffects();
    }

    void fxHoney(int points, int combo) {
        renderer.fxHoney(points, combo);
    }

    void fxCrash(int heartsLeft) {
        renderer.fxCrash(heartsLeft);
    }

    void fxCheckpoint(int index) {
        renderer.fxCheckpoint(index);
    }

    void fxZone(BearRacerBoard.Zone zone, boolean entered) {
        renderer.fxZone(zone, entered);
    }

    void fxFinish() {
        renderer.fxFinish();
    }

    void fxFail() {
        renderer.fxFail();
    }

    void fxHorn() {
        renderer.fxHorn();
    }

    void fxTitleSelection() {
        renderer.fxTitleSelection();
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
                createGlLayer();
                if (surfaceScale > 1f || glLayer != null) {
                    hdLayer = new SurfaceView(getContext());
                    hdLayer.setFocusable(false);
                    hdLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    if (glLayer != null) {
                        hdLayer.setZOrderMediaOverlay(true);
                        hdLayer.getHolder().setFormat(PixelFormat.TRANSLUCENT);
                    }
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

    private void createGlLayer() {
        if (glRenderer != null && glRenderer.failed) return;
        ActivityManager manager = (ActivityManager) getContext()
                .getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null || manager.getDeviceConfigurationInfo().reqGlEsVersion < 0x20000) return;
        try {
            glRenderer = new BearRacerGlRenderer(getContext());
            glRenderer.publish(board, game.phase(), game.selectedLevel());
            glLayer = new BearRacerGlSurface(getContext(), glRenderer);
            glLayer.setFocusable(false);
            glLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            glPaused = false;
            setBackgroundColor(Color.TRANSPARENT);
            addView(glLayer, 0, new FrameLayout.LayoutParams(-1, -1));
        } catch (RuntimeException | OutOfMemoryError ignored) {
            disableGl();
        }
    }

    private void disableGl() {
        if (glRenderer != null) glRenderer.failed = true;
        if (glLayer != null) {
            glLayer.release();
            removeView(glLayer);
            glLayer = null;
        }
        glPaused = true;
        setBackgroundColor(0xff141922);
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
                if (glLayer != null) glLayer.getHolder().setFixedSize(
                        Math.round(w * surfaceScale), Math.round(h * surfaceScale));
            } catch (RuntimeException ignored) {
                failSurface();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        if (glLayer != null) {
            glLayer.release();
            removeView(glLayer);
            glLayer = null;
        }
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
            RemoteDiagnostics.recordBearRacerSize(getWidth(), getHeight(), width, height);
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
        game.update(dt);
        renderer.update(dt);
        if (glLayer != null) {
            if (glRenderer.failed || glLayer.hasStalled()) {
                disableGl();
            } else {
                glRenderer.publish(board, game.phase(), game.selectedLevel());
                renderer.setPlayerAnchor(glRenderer.playerScreenX, glRenderer.playerScreenY);
                glLayer.requestRender();
            }
        }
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
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
                renderer.draw(canvas, canvas.getWidth(), canvas.getHeight(),
                        glLayer != null && glRenderer.ready);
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
        disableGl();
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
            RemoteDiagnostics.recordBearRacerSize(width, height, width, height);
        }
        renderer.draw(canvas, width, height);
    }
}
