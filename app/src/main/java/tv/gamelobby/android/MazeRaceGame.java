package tv.gamelobby.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

import tv.gamelobby.android.MazeBoard.Direction;

final class MazeRaceGame implements GameSession, InputManager.InputDeviceListener {
    private static final int EMPTY = -1;
    private final TvUi ui;
    private final LinearLayout root;
    private final MazeView map;
    private final TextView status;
    private final TextView[] badges = new TextView[2];
    private final Button again;
    private final InputManager inputs;
    private final Random random = new Random();
    private final Player[] players = {new Player(0), new Player(1)};
    private final SparseArray<KeyEvent> joins = new SparseArray<>();
    private MazeRace race;
    private boolean active;

    MazeRaceGame(TvUi ui, Bundle state) {
        this.ui = ui;
        inputs = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        root = ui.row();
        ui.inset(root, 8, 5);
        LinearLayout panel = ui.column();
        panel.setGravity(Gravity.CENTER_VERTICAL);
        ui.inset(panel, 12, 10);
        root.addView(panel, new LinearLayout.LayoutParams(ui.dp(172), -1));
        ui.line(panel, label(R.string.race_title), 22, TvUi.TEXT, true, 14);
        for (Player p : players) {
            badges[p.index] = ui.line(panel, "", 16, p.index == 0 ? MazeView.MINT : MazeView.AMBER, true, 6);
            if (state != null) {
                p.id = state.getInt("device" + p.index, EMPTY);
                p.descriptor = state.getString("descriptor" + p.index);
            }
        }
        status = ui.line(panel, "", 18, TvUi.TEXT, true, 12);
        ui.line(panel, label(R.string.race_controls), 14, TvUi.MUTED, false, 8);
        ui.line(panel, label(R.string.race_pause), 14, TvUi.MUTED, false, 10);
        again = ui.button(R.string.maze_again, 17, true, this::rematch);
        panel.addView(again, new LinearLayout.LayoutParams(-1, ui.dp(42)));
        map = new MazeView(ui.context, this::clearInput);
        root.addView(map, new LinearLayout.LayoutParams(0, -1, 1));
        race = state == null ? new MazeRace(random.nextLong(), null)
                : new MazeRace(state.getLong("seed"), state.getIntArray("cells"));
        map.setRace(race);
        updatePanel();
    }

    private String label(int resource, Object... args) {
        return ui.context.getString(resource, args);
    }

    private void rematch() {
        clearInput();
        race = new MazeRace(random.nextLong(), null);
        map.setRace(race);
        updatePanel();
    }

    private boolean ready() {
        return players[0].id != EMPTY && players[1].id != EMPTY;
    }

    private void updatePanel() {
        for (Player p : players) {
            badges[p.index].setText(label(p.id == EMPTY ? R.string.race_empty : R.string.race_ready,
                    p.index + 1));
        }
        int winner = race.winner();
        if (winner >= 0) {
            status.setText(label(R.string.race_win, winner + 1));
        } else {
            status.setText(ready() ? R.string.race_go : R.string.race_join);
        }
        map.setFocusable(winner < 0);
        again.setVisibility(winner >= 0 ? View.VISIBLE : View.GONE);
        if (active) (winner >= 0 ? again : map).requestFocus();
        updateLocations();
    }

    private void updateLocations() {
        int w = race.course.level.columns;
        int a = race.position(0), b = race.position(1);
        map.setContentDescription(label(R.string.race_locations,
                a / w + 1, a % w + 1, b / w + 1, b % w + 1));
        map.refreshRace();
    }

    @Override public View view() { return root; }

    @Override public void resume() {
        if (active) return;
        active = true;
        inputs.registerInputDeviceListener(this, null);
        for (Player p : players) {
            if (p.id != EMPTY) checkDevice(p.id);
        }
        map.setActive(true);
        updatePanel();
    }

    @Override public void pause() {
        if (active) inputs.unregisterInputDeviceListener(this);
        active = false;
        clearInput();
        map.setActive(false);
    }

    @Override public Bundle saveState() {
        Bundle state = new Bundle();
        state.putLong("seed", race.course.seed);
        state.putIntArray("cells", new int[]{race.position(0), race.position(1)});
        for (Player p : players) {
            state.putInt("device" + p.index, p.id);
            state.putString("descriptor" + p.index, p.descriptor);
        }
        return state;
    }

    private static boolean controller(InputDevice device) {
        return device != null && !device.isVirtual() && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                || device.supportsSource(InputDevice.SOURCE_JOYSTICK));
    }

    private Player assigned(int id) {
        for (Player p : players) {
            if (p.id != EMPTY && p.id == id) return p;
        }
        return null;
    }

    private void join(InputDevice device) {
        if (assigned(device.getId()) != null) return;
        for (Player p : players) {
            if (p.id == EMPTY) {
                p.id = device.getId();
                p.descriptor = device.getDescriptor();
                updatePanel();
                return;
            }
        }
    }

    @Override public void onInputDeviceAdded(int id) { }
    @Override public void onInputDeviceChanged(int id) { checkDevice(id); }
    @Override public void onInputDeviceRemoved(int id) {
        joins.remove(id);
        Player p = assigned(id);
        if (p != null) {
            p.id = EMPTY;
            p.descriptor = null;
            clearInput();
            updatePanel();
        }
    }

    private void checkDevice(int id) {
        Player p = assigned(id);
        InputDevice device = inputs.getInputDevice(id);
        if (p != null && (!controller(device) || !device.getDescriptor().equals(p.descriptor))) {
            onInputDeviceRemoved(id);
        }
    }

    @Override public boolean onKeyEvent(KeyEvent event) {
        if (race.winner() >= 0) return false;
        int code = event.getKeyCode();
        int id = event.getDeviceId();
        if (RemoteDiagnostics.isConfirm(code)) {
            if (active && !ready() && controller(event.getDevice())) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    joins.put(id, new KeyEvent(event));
                } else if (event.getAction() == KeyEvent.ACTION_UP) {
                    KeyEvent down = joins.get(id);
                    joins.remove(id);
                    if (!event.isCanceled() && down != null && down.getKeyCode() == code
                            && down.getDownTime() == event.getDownTime()) join(event.getDevice());
                }
            }
            return true;
        }
        Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return false;
        Player p = assigned(id);
        if (active && ready() && p != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                p.key = direction;
            } else if (event.getAction() == KeyEvent.ACTION_UP && p.key == direction) {
                p.key = null;
            }
            p.update();
        }
        return true;
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false;
        Player p = assigned(event.getDeviceId());
        if (active && ready() && race.winner() < 0 && p != null) {
            Direction dir = axisDirection(event.getAxisValue(MotionEvent.AXIS_HAT_X),
                    event.getAxisValue(MotionEvent.AXIS_HAT_Y));
            p.axis = dir != null ? dir : axisDirection(event.getAxisValue(MotionEvent.AXIS_X),
                    event.getAxisValue(MotionEvent.AXIS_Y));
            p.update();
        }
        return true;
    }

    private static Direction axisDirection(float x, float y) {
        if (Math.max(Math.abs(x), Math.abs(y)) < .5f) return null;
        if (Math.abs(x) > Math.abs(y)) return x < 0 ? Direction.LEFT : Direction.RIGHT;
        return y < 0 ? Direction.UP : Direction.DOWN;
    }

    private void clearInput() {
        joins.clear();
        for (Player p : players) {
            p.key = p.axis = p.held = null;
            root.removeCallbacks(p);
        }
    }

    private final class Player implements Runnable {
        final int index;
        int id = EMPTY;
        String descriptor;
        Direction key, axis, held;

        Player(int index) { this.index = index; }

        void update() {
            Direction next = key != null ? key : axis;
            if (next == held) return;
            held = next;
            root.removeCallbacks(this);
            if (held != null && step()) root.postDelayed(this, 290);
        }

        @Override public void run() {
            if (active && ready() && held != null && step()) root.postDelayed(this, 155);
        }

        boolean step() {
            if (!race.move(index, held)) return false;
            if (race.winner() >= 0) {
                clearInput();
                updatePanel();
                return false;
            }
            updateLocations();
            return true;
        }
    }
}
