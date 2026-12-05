package tv.gamelobby.android;

import android.graphics.Point;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.godotengine.godot.Godot;
import org.godotengine.godot.GodotActivity;
import org.godotengine.godot.plugin.GodotPlugin;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public final class RobotActivity extends GodotActivity {
    private RobotBridge bridge;
    private int[] checkpoint;
    private boolean paused;
    private boolean foreground;
    private View menu;
    private int confirmCode;
    private int confirmDevice;
    private long confirmTime;
    private View confirmFocus;

    @Override protected void onCreate(Bundle state) {
        if (state != null) {
            paused = state.getBoolean("paused");
            checkpoint = state.getIntArray("room");
        }
        super.onCreate(state);
        if (paused) showMenu();
    }

    @Override protected int getGodotAppLayout() { return R.layout.robot_activity; }

    @Override public List<String> getCommandLine() {
        return Arrays.asList("--main-pack", "res://workshop.pck", "--rendering-method", "gl_compatibility", "--rendering-driver", "opengl3");
    }

    @Override public Set<GodotPlugin> getHostPlugins(Godot engine) {
        bridge = new RobotBridge(engine, this, checkpoint);
        return Collections.singleton(bridge);
    }

    @Override public void onGodotSetupCompleted() {
        int[] maxTexture = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexture, 0);
        runOnUiThread(() -> {
            if (isFinishing() || getGodot() == null) return;
            SurfaceView surface = getGodot().getRenderView().getView();
            surface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sizeSurface(surface, maxTexture[0]));
            sizeSurface(surface, maxTexture[0]);
        });
    }

    private void sizeSurface(SurfaceView surface, int maxTexture) {
        Display display = surface.getDisplay();
        if (display == null || surface.getWidth() == 0 || surface.getHeight() == 0) return;
        float scale = 1f;
        if (Build.VERSION.SDK_INT >= 26) {
            Point logical = new Point();
            display.getRealSize(logical);
            Display.Mode mode = display.getMode();
            if (mode.getPhysicalWidth() >= 3840 && mode.getPhysicalHeight() >= 2160
                    && logical.x > 0 && logical.y > 0) {
                scale = Math.max(1f, Math.min(3840f / logical.x, 2160f / logical.y));
            }
        }
        int width = Math.round(surface.getWidth() * scale);
        int height = Math.round(surface.getHeight() * scale);
        if (scale > 1f && Math.max(width, height) <= maxTexture) {
            try {
                surface.getHolder().setFixedSize(width, height);
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                Log.w("RobotRoom", "Using the layout-sized surface", unavailable);
                surface.getHolder().setSizeFromLayout();
            }
        } else {
            surface.getHolder().setSizeFromLayout();
        }
        Log.i("RobotRoom", "layout=" + surface.getWidth() + "x" + surface.getHeight()
                + " holder=" + surface.getHolder().getSurfaceFrame());
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        syncInput();
    }

    @Override protected void onPause() {
        foreground = false;
        syncInput();
        logCheckpoint("background");
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        syncInput();
        if (focus && menu != null) menu.post(this::restoreMenuFocus);
    }

    private void restoreMenuFocus() {
        if (menu != null && !menu.hasFocus()) {
            View first = menu.findViewById(R.id.first_option);
            first.setFocusableInTouchMode(true);
            first.requestFocus();
        }
    }

    private void syncInput() {
        confirmCode = 0;
        if (bridge != null) bridge.setActive(foreground && hasWindowFocus() && !paused);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("paused", paused);
        state.putIntArray("room", bridge == null ? checkpoint : bridge.snapshot());
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        // Godot 4.4 keeps native singletons after the render thread exits.
        // Only this non-exported :robot process hosts an engine.
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    // This Activity owns TV keys; other keys follow FragmentActivity dispatch.
    @android.annotation.SuppressLint("RestrictedApi")
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        int action = event.getAction();
        if (code == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) toggleMenu();
            return true;
        }
        if (RemoteDiagnostics.isConfirm(code)) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                confirmCode = code;
                confirmDevice = event.getDeviceId();
                confirmTime = event.getDownTime();
                confirmFocus = getCurrentFocus();
            } else if (action == KeyEvent.ACTION_UP && code == confirmCode
                    && event.getDownTime() == confirmTime && event.getDeviceId() == confirmDevice) {
                confirmCode = 0;
                if (!event.isCanceled()) {
                    if (!paused && bridge != null) bridge.offer(KeyEvent.KEYCODE_DPAD_CENTER);
                    else if (paused && confirmFocus != null && confirmFocus == getCurrentFocus()) confirmFocus.performClick();
                }
            }
            return true;
        }
        if (!paused && RemoteDiagnostics.isDirection(code)) {
            if (bridge != null && event.getRepeatCount() == 0) {
                if (action == KeyEvent.ACTION_DOWN) bridge.offer(code);
                if (action == KeyEvent.ACTION_UP) bridge.offer(-code);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void toggleMenu() {
        if (paused) resumeRoom();
        else showMenu();
    }

    private void showMenu() {
        paused = true;
        syncInput();
        logCheckpoint("pause");
        FrameLayout root = findViewById(R.id.robot_root);
        menu = new TvUi(this).options(R.string.game_paused, R.string.resume_game, this::resumeRoom,
                R.string.back_to_lobby, this::finish);
        root.getChildAt(0).setVisibility(View.INVISIBLE);
        root.addView(menu);
        restoreMenuFocus();
    }

    private void resumeRoom() {
        FrameLayout root = findViewById(R.id.robot_root);
        root.removeView(menu);
        root.getChildAt(0).setVisibility(View.VISIBLE);
        menu = null;
        paused = false;
        syncInput();
        if (getGodot() != null && getGodot().getRenderView() != null) {
            getGodot().getRenderView().getView().requestFocus();
        }
    }

    private void logCheckpoint(String event) {
        if (BuildConfig.DEBUG && bridge != null) {
            Log.d("RobotRoom", event + " room=" + Arrays.toString(bridge.snapshot()));
        }
    }

    void status(String text) {
        runOnUiThread(() -> ((TextView) findViewById(R.id.robot_status)).setText(text));
    }
}
