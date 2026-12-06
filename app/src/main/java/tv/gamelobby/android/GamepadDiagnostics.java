package tv.gamelobby.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Visible input devices and the most recent readings for each Android device ID. */
final class GamepadDiagnostics implements InputManager.InputDeviceListener {
    private final TvUi ui;
    private final InputManager inputs;
    final LinearLayout panel;
    private final TextView heading;
    private final LinearLayout cards;
    private final TextView empty;
    private final SparseArray<Card> devices = new SparseArray<>();
    private boolean listening;

    GamepadDiagnostics(TvUi ui) {
        this.ui = ui;
        inputs = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        panel = ui.column();
        ui.inset(panel, 15, 12);
        panel.setBackground(ui.rounded(TvUi.PANEL, 15, TvUi.BORDER));
        heading = ui.line(panel, "", 19, TvUi.MINT, true, 6);
        ScrollView scroll = new ScrollView(ui.context);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        cards = ui.column();
        scroll.addView(cards);
        empty = ui.line(cards, "请连接手柄，然后分别按 A 核对设备编号。", 15, TvUi.MUTED, false, 0);
    }

    void start() {
        if (listening) return;
        listening = true;
        inputs.registerInputDeviceListener(this, null);
        for (int id : inputs.getInputDeviceIds()) onInputDeviceAdded(id);
        updateCount();
    }

    void stop() {
        if (!listening) return;
        listening = false;
        inputs.unregisterInputDeviceListener(this);
        while (devices.size() > 0) remove(devices.keyAt(0));
    }

    @Override public void onInputDeviceAdded(int id) {
        InputDevice device = inputs.getInputDevice(id);
        if (!listening || !RemoteDiagnostics.isGamepad(device) || devices.get(id) != null) return;
        Card card = new Card(device);
        devices.put(id, card);
        cards.addView(card.view);
        updateCount();
    }

    @Override public void onInputDeviceRemoved(int id) {
        remove(id);
        updateCount();
    }

    @Override public void onInputDeviceChanged(int id) {
        remove(id);
        onInputDeviceAdded(id);
        updateCount();
    }

    private void remove(int id) {
        Card card = devices.get(id);
        if (card == null) return;
        card.axes.removeCallbacks(card);
        cards.removeView(card.view);
        devices.remove(id);
    }

    private void updateCount() {
        heading.setText(ui.context.getString(R.string.connected_gamepads, devices.size()));
        empty.setVisibility(devices.size() == 0 ? View.VISIBLE : View.GONE);
    }

    boolean recordKey(KeyEvent event) {
        if (!RemoteDiagnostics.isGamepad(event.getDevice())) return false;
        Card card = devices.get(event.getDeviceId());
        if (card == null) return false;
        int code = event.getKeyCode();
        if (!RemoteDiagnostics.isDiagnosticKey(code) && event.isSystem()) return false;
        card.key.setText(RemoteDiagnostics.keyDetail(event));
        return true;
    }

    boolean recordMotion(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false;
        Card card = devices.get(event.getDeviceId());
        if (card == null) return false;
        card.read(event);
        return true;
    }

    private static final String[] AXIS_LABELS = {"摇杆", "十字键", "扳机", "其他轴"};

    private static int axisGroup(int id) {
        switch (id) {
            case MotionEvent.AXIS_X: case MotionEvent.AXIS_Y: case MotionEvent.AXIS_Z:
            case MotionEvent.AXIS_RX: case MotionEvent.AXIS_RY: case MotionEvent.AXIS_RZ:
                return 0;
            case MotionEvent.AXIS_HAT_X: case MotionEvent.AXIS_HAT_Y:
                return 1;
            case MotionEvent.AXIS_LTRIGGER: case MotionEvent.AXIS_RTRIGGER:
            case MotionEvent.AXIS_GAS: case MotionEvent.AXIS_BRAKE:
                return 2;
            default:
                return 3;
        }
    }

    private final class Card implements Runnable {
        final LinearLayout view = ui.column();
        final TextView key, axes;
        final List<Integer> axisIds = new ArrayList<>();
        final float[] values;
        boolean pending;

        Card(InputDevice device) {
            view.setPadding(0, ui.dp(3), 0, ui.dp(10));
            ui.line(view, "#" + device.getId() + "  " + device.getName(), 17, TvUi.TEXT, true, 2);
            key = ui.line(view, "等待按键", 14, TvUi.GOLD, false, 2);
            axes = ui.line(view, "", 14, TvUi.MUTED, false, 0);
            for (InputDevice.MotionRange range : device.getMotionRanges()) {
                if (range.isFromSource(InputDevice.SOURCE_JOYSTICK) && !axisIds.contains(range.getAxis())) {
                    axisIds.add(range.getAxis());
                }
            }
            Collections.sort(axisIds, (a, b) -> {
                int group = Integer.compare(axisGroup(a), axisGroup(b));
                return group != 0 ? group : Integer.compare(a, b);
            });
            values = new float[axisIds.size()];
            axes.setText(values.length == 0 ? "设备未上报摇杆轴" : "拨动摇杆、十字键或扳机查看轴值");
        }

        void read(MotionEvent event) {
            for (int i = 0; i < values.length; i++) values[i] = event.getAxisValue(axisIds.get(i));
            if (!pending && values.length > 0) {
                pending = true;
                axes.postDelayed(this, 50);
            }
        }

        @Override public void run() {
            pending = false;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < values.length; i++) {
                int id = axisIds.get(i);
                if (i == 0 || axisGroup(id) != axisGroup(axisIds.get(i - 1))) {
                    if (i > 0) text.append('\n');
                    text.append(AXIS_LABELS[axisGroup(id)]).append("  ");
                } else {
                    text.append("   ");
                }
                String axis = MotionEvent.axisToString(id);
                text.append(axis.startsWith("AXIS_") ? axis.substring(5) : axis)
                        .append('\u00a0').append(String.format(Locale.ROOT, "%.2f", values[i]));
            }
            axes.setText(text);
        }
    }
}
