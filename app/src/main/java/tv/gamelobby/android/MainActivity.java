package tv.gamelobby.android;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity implements LobbyView.Listener {
    private enum Screen { LOBBY, GAME, PAUSE, DEVICES, EXIT }

    private final RemoteDiagnostics diagnostics = new RemoteDiagnostics();
    private TvUi ui;
    private GameUsage usage;
    private FrameLayout content;
    private TextView eventText;
    private GamepadDiagnostics gamepads;
    private LobbyView lobby;
    private LobbyView.Focus lobbyFocus = LobbyView.Focus.PLAY;
    private GameCatalog.Entry selected;
    private GameSession game;
    private Screen screen;
    private boolean foreground;
    private View confirmTarget;
    private int confirmCode;
    private int confirmDevice;
    private long confirmDownTime;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new TvUi(this);
        usage = new GameUsage(this);
        content = new FrameLayout(this);
        content.setBackgroundColor(TvUi.BACKGROUND);
        setContentView(content);

        String savedId = state == null ? null : state.getString("selected");
        selected = savedId == null ? null : GameCatalog.select(savedId);
        if (state == null) {
            showLobby();
            return;
        }
        lobbyFocus = LobbyView.Focus.valueOf(state.getString("lobbyFocus", LobbyView.Focus.PLAY.name()));
        Screen savedScreen = Screen.valueOf(state.getString("screen", Screen.LOBBY.name()));
        switch (savedScreen) {
            case GAME:
            case PAUSE:
                if (selected == null) {
                    selected = GameCatalog.select(null);
                }
                game = selected.factory.create(ui, state.getBundle("game"));
                game.setExitHandler(this::showLobby);
                if (savedScreen == Screen.GAME) {
                    showGame();
                } else {
                    showPause();
                }
                break;
            case DEVICES:
                showDevices();
                break;
            case EXIT:
                showExit();
                break;
            case LOBBY:
                showLobby();
                break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        if (gamepads != null) gamepads.start();
        if (screen == Screen.GAME) {
            game.resume();
        }
    }

    @Override
    protected void onPause() {
        foreground = false;
        if (gamepads != null) gamepads.stop();
        clearConfirm();
        if (screen == Screen.GAME) {
            game.pause();
        }
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (screen == Screen.LOBBY) {
            lobbyFocus = lobby.focusedArea();
        }
        state.putString("screen", screen.name());
        state.putString("selected", selected.id);
        state.putString("lobbyFocus", lobbyFocus.name());
        if (game != null) {
            state.putBundle("game", game.saveState());
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean testingGamepad = foreground && gamepads != null && gamepads.recordKey(event);
        if (diagnostics.record(event, testingGamepad) && eventText != null) {
            eventText.setText(diagnostics.getEventText());
        }
        int code = event.getKeyCode();
        if (testingGamepad) {
            if ((code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK)
                    && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                    && event.getEventTime() - event.getDownTime() >= 1000) showLobby();
            return true;
        }
        boolean confirm = RemoteDiagnostics.isConfirm(code);
        if (screen == Screen.GAME && (confirm || RemoteDiagnostics.isDirection(code))
                && game.onKeyEvent(event)) {
            if (confirm) {
                clearConfirm();
            }
            return true;
        }
        if (!confirm) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            confirmTarget = getCurrentFocus();
            confirmCode = code;
            confirmDevice = event.getDeviceId();
            confirmDownTime = event.getDownTime();
        } else if (event.getAction() == KeyEvent.ACTION_UP && samePress(event)) {
            View target = confirmTarget;
            clearConfirm();
            if (!event.isCanceled() && target != null && target == getCurrentFocus()) {
                target.performClick();
            }
        }
        return true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (foreground && gamepads != null && gamepads.recordMotion(event)) return true;
        return (foreground && screen == Screen.GAME && game.onMotionEvent(event))
                || super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_BUTTON_B) return super.onKeyDown(code, event);
        if (event.getRepeatCount() == 0) event.startTracking();
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_BUTTON_B) return super.onKeyUp(code, event);
        if (event.isTracking() && !event.isCanceled()) onBackPressed();
        return true;
    }

    private boolean samePress(KeyEvent release) {
        return confirmTarget != null && confirmCode == release.getKeyCode()
                && confirmDownTime == release.getDownTime() && confirmDevice == release.getDeviceId();
    }

    private void clearConfirm() {
        confirmTarget = null;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            clearConfirm();
        }
    }

    @Override
    protected void onDestroy() {
        if (game != null) {
            game.dispose();
            game = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        switch (screen) {
            case LOBBY:
                lobbyFocus = lobby.focusedArea();
                showExit();
                break;
            case GAME:
                showPause();
                break;
            case PAUSE:
                showGame();
                break;
            case DEVICES:
            case EXIT:
                showLobby();
                break;
        }
    }

    @Override
    public void select(GameCatalog.Entry entry) {
        selected = entry;
    }

    @Override
    public void play(GameCatalog.Entry entry, LobbyView.Focus origin) {
        selected = entry;
        lobbyFocus = origin;
        usage.record(entry.id);
        game = entry.factory.create(ui, null);
        game.setExitHandler(this::showLobby);
        showGame();
    }

    private void showLobby() {
        if (game != null) {
            game.pause();
            game.dispose();
            game = null;
        }
        lobby = new LobbyView(ui, selected, usage, this);
        show(Screen.LOBBY, lobby.view());
        lobby.requestFocus(lobbyFocus);
    }

    private void showGame() {
        show(Screen.GAME, game.view());
        if (foreground) {
            game.resume();
        }
    }

    private void showPause() {
        if (screen == Screen.GAME && foreground) {
            game.pause();
        }
        showOptions(Screen.PAUSE, R.string.game_paused,
                R.string.resume_game, this::showGame, R.string.back_to_lobby, this::showLobby);
    }

    private void showExit() {
        showOptions(Screen.EXIT, R.string.confirm_exit, R.string.stay_in_lobby, this::showLobby,
                R.string.exit_game_lobby, this::finish);
    }

    private void showOptions(Screen next, int title, int firstLabel, Runnable firstAction,
            int secondLabel, Runnable secondAction) {
        FrameLayout page = new FrameLayout(this);
        LinearLayout panel = ui.column();
        panel.setBackground(ui.rounded(TvUi.PANEL, 23, TvUi.BORDER));
        ui.inset(panel, 24, 22);
        page.addView(panel, new FrameLayout.LayoutParams(ui.dp(350), -2, Gravity.CENTER));
        ui.line(panel, getText(title), 26, TvUi.TEXT, true, 13);
        Button first = ui.button(firstLabel, 18, true, firstAction);
        Button second = ui.button(secondLabel, 17, false, secondAction);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, ui.dp(45));
        actionParams.bottomMargin = ui.dp(8);
        panel.addView(first, actionParams);
        panel.addView(second, new LinearLayout.LayoutParams(-1, ui.dp(45)));
        first.setNextFocusDownId(second.getId());
        second.setNextFocusUpId(first.getId());
        show(next, page);
        first.requestFocus();
    }

    @Override
    public void showDevices() {
        lobbyFocus = LobbyView.Focus.DEVICES;
        LinearLayout page = ui.column();
        ui.inset(page, 26, 14);
        ui.line(page, getText(R.string.device_tools), 26, TvUi.TEXT, true, 8);
        LinearLayout panels = ui.row();
        LinearLayout.LayoutParams panelsParams = new LinearLayout.LayoutParams(-1, 0, 1);
        panelsParams.bottomMargin = ui.dp(8);
        page.addView(panels, panelsParams);

        LinearLayout devicePanel = ui.column();
        ui.inset(devicePanel, 15, 12);
        devicePanel.setBackground(ui.rounded(TvUi.PANEL, 15, TvUi.BORDER));
        LinearLayout.LayoutParams deviceParams = new LinearLayout.LayoutParams(0, -1, 1);
        deviceParams.setMarginEnd(ui.dp(10));
        panels.addView(devicePanel, deviceParams);
        ui.line(devicePanel, getText(R.string.device_information), 19, TvUi.MINT, true, 2);
        TextView device = ui.line(devicePanel, "", 15, TvUi.TEXT, false, 0);
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                device.setText(RemoteDiagnostics.deviceText(getResources(),
                        getWindowManager().getDefaultDisplay(), v.getWidth(), v.getHeight())));

        ui.line(devicePanel, getText(R.string.recent_keys), 19, TvUi.MINT, true, 2);
        TextView log = ui.line(devicePanel, diagnostics.getEventText(), 14, TvUi.TEXT, false, 0);
        log.setTypeface(Typeface.MONOSPACE);

        GamepadDiagnostics controllerPanel = new GamepadDiagnostics(ui);
        panels.addView(controllerPanel.panel, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout footer = ui.row();
        footer.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(footer, new LinearLayout.LayoutParams(-1, ui.dp(42)));
        Button back = ui.button(R.string.back_to_lobby, 17, false, this::showLobby);
        footer.addView(back, new LinearLayout.LayoutParams(ui.dp(134), -1));
        TextView hint = ui.text(getText(R.string.gamepad_test_hint), 15, TvUi.MUTED, false);
        ui.inset(hint, 12, 0);
        footer.addView(hint);
        show(Screen.DEVICES, page);
        eventText = log;
        gamepads = controllerPanel;
        if (foreground) gamepads.start();
        back.requestFocus();
    }

    private void show(Screen next, View view) {
        clearConfirm();
        if (gamepads != null) {
            gamepads.stop();
            gamepads = null;
        }
        screen = next;
        eventText = null;
        if (next != Screen.LOBBY) {
            lobby = null;
        }
        content.removeAllViews();
        content.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }
}
