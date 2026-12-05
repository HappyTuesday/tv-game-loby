package tv.gamelobby.android;

import org.godotengine.godot.Godot;
import org.godotengine.godot.plugin.GodotPlugin;
import org.godotengine.godot.plugin.UsedByGodot;

import java.util.ArrayDeque;

/** UI events cross to GDScript on the physics thread. Never retain a held key across focus loss. */
public final class RobotBridge extends GodotPlugin {
    private final RobotActivity host;
    private final ArrayDeque<Integer> keys = new ArrayDeque<>();
    private int[] state;
    private boolean active;
    static final int RESET_INPUT = -100;

    RobotBridge(Godot engine, RobotActivity host, int[] saved) {
        super(engine);
        this.host = host;
        state = saved == null ? new int[0] : saved;
    }

    @Override public String getPluginName() { return "RobotRoom"; }

    synchronized void setActive(boolean value) {
        keys.clear();
        keys.add(RESET_INPUT);
        active = value;
    }

    synchronized void offer(int code) {
        if (active) keys.add(code);
    }

    @Override public void onGLSurfaceChanged(javax.microedition.khronos.opengles.GL10 gl,
            int width, int height) {
        android.util.Log.i("RobotRoom", "GL surface=" + width + "x" + height);
    }

    @UsedByGodot public synchronized boolean isPlaying() { return active; }

    @UsedByGodot public synchronized int nextKey() {
        return keys.isEmpty() ? 0 : keys.remove();
    }

    @UsedByGodot public synchronized void checkpoint(int x, int y, int patrolTick, int door, int phase) {
        if (state.length != 5) state = new int[5];
        state[0] = x;
        state[1] = y;
        state[2] = patrolTick;
        state[3] = door;
        state[4] = phase;
    }

    @UsedByGodot public synchronized int[] snapshot() { return state.clone(); }
    @UsedByGodot public void status(String text) { host.status(text); }
}
