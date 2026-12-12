package tv.gamelobby.android;

import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tv.gamelobby.android.StarScores.Entry;

final class StarFighterGame implements GameSession, StarWorld.Listener, StarRenderer.Host {
    private final TvUi ui;
    private final StarScores scores;
    private final StarWorld world;
    private final StarFighterView view;
    private final StarSounds sounds = new StarSounds();
    private final ArrayList<Entry> ranking = new ArrayList<>();

    private String runId;
    private long seed;
    private Entry currentEntry;
    private int currentRank = -1;
    private int selectedAction;
    private boolean clearConfirm;
    private int clearChoice;
    private boolean recorded, stored, newBest, resultCleared, active;
    private boolean up, down, left, right;
    private float axisX, axisY;
    private boolean triggerHeld;
    private boolean confirmHeld;
    private StarWorld.Mode confirmMode;
    private int confirmCode, confirmDevice;
    private long confirmDown;
    private Runnable exitHandler;

    StarFighterGame(TvUi ui, Bundle state) {
        this.ui = ui;
        scores = new StarScores(ui.context);
        seed = state == null ? System.nanoTime() : state.getLong("seed", System.nanoTime());
        world = new StarWorld(seed, this);
        view = new StarFighterView(ui.context, world, this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(this::onSecondaryKey);
        refreshRanking();
        if (state == null) {
            world.mode = StarWorld.Mode.TITLE;
        } else {
            restore(state);
        }
    }

    private void restore(Bundle state) {
        runId = state.getString("runId");
        seed = state.getLong("seed", seed);
        currentRank = state.getInt("currentRank", -1);
        selectedAction = state.getInt("selectedAction", 0);
        clearConfirm = state.getBoolean("clearConfirm", false);
        clearChoice = state.getInt("clearChoice", 0);
        resultCleared = state.getBoolean("resultCleared", false);
        recorded = state.getBoolean("recorded", false);
        stored = state.getBoolean("stored", scores.contains(runId));
        newBest = state.getBoolean("newBest", false);
        StarWorld.Mode mode = StarWorld.Mode.valueOf(
                state.getString("mode", StarWorld.Mode.TITLE.name()));
        if (mode == StarWorld.Mode.PLAYING) {
            world.restoreRun(state.getInt("score"), state.getInt("lives", 3),
                    state.getInt("shield", 3), state.getInt("power", 1),
                    state.getInt("bombs", 2), state.getInt("wave", 0),
                    state.getBoolean("cleared", false), state.getFloat("waveDelay", 1.4f),
                    state.getInt("kills"), state.getInt("shotsFired"),
                    state.getInt("shotsHit"), state.getFloat("elapsed", 0), seed);
        } else if (mode == StarWorld.Mode.OVER) {
            world.mode = StarWorld.Mode.OVER;
            world.score = state.getInt("score");
            world.wave = state.getInt("wave");
            world.lives = state.getInt("lives");
            world.kills = state.getInt("kills");
            world.shotsFired = state.getInt("shotsFired");
            world.shotsHit = state.getInt("shotsHit");
            world.elapsed = state.getFloat("elapsed", 0);
            if (resultCleared) {
                currentEntry = null;
                currentRank = -1;
                stored = false;
                newBest = false;
                clearConfirm = false;
            } else {
                currentEntry = new Entry(world.score, world.wave, world.kills, world.shotsFired,
                        world.shotsHit, System.currentTimeMillis(), runId == null ? "" : runId);
                if (!recorded && runId != null) {
                    currentRank = scores.record(currentEntry);
                    recorded = true;
                    stored = scores.contains(runId);
                    newBest = currentRank == 1;
                    refreshRanking();
                } else if (!stored && runId != null) {
                    stored = scores.contains(runId);
                }
            }
            if (selectedAction >= actionCount()) selectedAction = 0;
        } else {
            world.mode = StarWorld.Mode.TITLE;
            resultCleared = false;
            clearConfirm = false;
            clearChoice = 0;
        }
    }

    private void refreshRanking() {
        ranking.clear();
        ranking.addAll(scores.read());
    }

    @Override public View view() { return view; }

    @Override public void setExitHandler(Runnable handler) {
        exitHandler = handler;
    }

    @Override public void resume() {
        if (active) return;
        active = true;
        clearInput();
        sounds.open(ui.context);
        sounds.resume();
        sounds.duckMusic(world.mode == StarWorld.Mode.OVER);
        view.start();
        view.requestFocus();
    }

    @Override public void pause() {
        if (!active) return;
        active = false;
        clearInput();
        world.setFiring(false);
        view.stop();
        sounds.pause();
    }

    @Override public void dispose() {
        if (active) pause();
        sounds.close();
        view.releaseBackdrop();
    }

    @Override public Bundle saveState() {
        Bundle state = new Bundle();
        state.putString("mode", world.mode.name());
        state.putInt("score", world.score);
        state.putInt("lives", world.lives);
        state.putInt("shield", world.shield);
        state.putInt("power", world.power);
        state.putInt("bombs", world.bombs);
        state.putInt("wave", world.wave);
        state.putBoolean("cleared", world.waveCleared());
        state.putFloat("waveDelay", world.waveDelay());
        state.putInt("kills", world.kills);
        state.putInt("shotsFired", world.shotsFired);
        state.putInt("shotsHit", world.shotsHit);
        state.putFloat("elapsed", world.elapsed);
        state.putLong("seed", seed);
        state.putString("runId", runId);
        state.putBoolean("recorded", recorded);
        state.putBoolean("stored", stored);
        state.putBoolean("newBest", newBest);
        state.putInt("currentRank", currentRank);
        state.putInt("selectedAction", selectedAction);
        state.putBoolean("clearConfirm", clearConfirm);
        state.putInt("clearChoice", clearChoice);
        state.putBoolean("resultCleared", resultCleared);
        return state;
    }

    @Override public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (RemoteDiagnostics.isConfirm(code)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    confirmHeld = true;
                    confirmMode = world.mode;
                    confirmCode = code;
                    confirmDevice = event.getDeviceId();
                    confirmDown = event.getDownTime();
                    if (world.mode == StarWorld.Mode.PLAYING) world.setFiring(true);
                }
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean samePress = confirmHeld && confirmCode == code
                        && confirmDevice == event.getDeviceId()
                        && confirmDown == event.getDownTime();
                StarWorld.Mode modeNow = world.mode;
                boolean modeUnchanged = confirmMode == modeNow;
                confirmHeld = false;
                confirmMode = null;
                if (modeNow == StarWorld.Mode.PLAYING) {
                    world.setFiring(false);
                } else if (samePress && modeUnchanged && !event.isCanceled()) {
                    activateSelection();
                }
            }
            return true;
        }
        MazeBoard.Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                setDirection(direction, true);
                if (world.mode == StarWorld.Mode.OVER) {
                    boolean backward = direction == MazeBoard.Direction.UP
                            || direction == MazeBoard.Direction.LEFT;
                    if (clearConfirm) {
                        clearChoice = backward ? 0 : 1;
                    } else {
                        int count = actionCount();
                        selectedAction = backward
                                ? (selectedAction + count - 1) % count
                                : (selectedAction + 1) % count;
                    }
                }
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            setDirection(direction, false);
        }
        updateInput();
        return true;
    }

    private void setDirection(MazeBoard.Direction direction, boolean pressed) {
        if (direction == MazeBoard.Direction.UP) up = pressed;
        else if (direction == MazeBoard.Direction.DOWN) down = pressed;
        else if (direction == MazeBoard.Direction.LEFT) left = pressed;
        else right = pressed;
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !(event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) return false;
        float x = event.getAxisValue(MotionEvent.AXIS_X);
        float y = event.getAxisValue(MotionEvent.AXIS_Y);
        float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
        float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (Math.abs(hatX) + Math.abs(hatY) > .55f) {
            x = hatX;
            y = hatY;
        }
        axisX = deadZone(x);
        axisY = deadZone(y);
        float trigger = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_GAS));
        if (trigger > .62f) {
            if (!triggerHeld) {
                triggerHeld = true;
                if (world.mode == StarWorld.Mode.PLAYING) world.dropBomb();
            }
        } else if (trigger < .28f) {
            triggerHeld = false;
        }
        updateInput();
        return true;
    }

    private static float deadZone(float value) {
        if (Math.abs(value) < .18f) return 0;
        float sign = value < 0 ? -1 : 1;
        return sign * Math.min(1f, (Math.abs(value) - .18f) / .82f);
    }

    private void updateInput() {
        float x = (right ? 1 : 0) - (left ? 1 : 0);
        float y = (down ? 1 : 0) - (up ? 1 : 0);
        world.setInput(x, y, axisX, axisY);
    }

    private boolean onSecondaryKey(View v, int code, KeyEvent event) {
        boolean bombKey = code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_BUTTON_X
                || code == KeyEvent.KEYCODE_BUTTON_Y || code == KeyEvent.KEYCODE_BUTTON_R1
                || code == KeyEvent.KEYCODE_BUTTON_R2 || code == KeyEvent.KEYCODE_BUTTON_L1
                || code == KeyEvent.KEYCODE_BUTTON_L2;
        if (!bombKey) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                && world.mode == StarWorld.Mode.PLAYING) {
            world.dropBomb();
        }
        return true;
    }

    private void activateSelection() {
        if (world.mode == StarWorld.Mode.TITLE) {
            startRun();
        } else if (world.mode == StarWorld.Mode.OVER) {
            if (clearConfirm) {
                if (clearChoice == 1) {
                    clearScores();
                } else {
                    clearConfirm = false;
                    clearChoice = 0;
                }
            } else if (selectedAction == 0) {
                startRun();
            } else if (selectedAction == 1) {
                pause();
                if (exitHandler != null) exitHandler.run();
            } else if (!ranking.isEmpty()) {
                clearConfirm = true;
                clearChoice = 0;
            }
        }
    }

    private int actionCount() {
        return ranking.isEmpty() ? 2 : 3;
    }

    private void clearScores() {
        scores.clear();
        ranking.clear();
        currentEntry = null;
        currentRank = -1;
        stored = false;
        newBest = false;
        resultCleared = true;
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
    }

    private void startRun() {
        clearInput();
        runId = UUID.randomUUID().toString();
        seed = System.nanoTime();
        currentEntry = null;
        currentRank = -1;
        recorded = false;
        stored = false;
        newBest = false;
        resultCleared = false;
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
        refreshRanking();
        sounds.duckMusic(false);
        world.startRun(seed);
        view.requestFocus();
    }

    private void clearInput() {
        up = down = left = right = false;
        axisX = axisY = 0;
        triggerHeld = false;
        confirmHeld = false;
        confirmMode = null;
        updateInput();
    }

    // --- StarWorld.Listener -------------------------------------------------

    @Override public void onPlayerShot() { sounds.play(StarSounds.Cue.SHOT); }
    @Override public void onEnemyShot() { sounds.playEnemyShot(); }
    @Override public void onHit() { sounds.playHit(); }
    @Override public void onExplosion(boolean big) {
        sounds.play(big ? StarSounds.Cue.BIG_EXPLODE : StarSounds.Cue.EXPLODE);
    }
    @Override public void onPickup(int kind) { sounds.play(StarSounds.Cue.PICKUP); }
    @Override public void onShieldHit() { sounds.play(StarSounds.Cue.SHIELD); }
    @Override public void onHurt() { sounds.play(StarSounds.Cue.BIG_EXPLODE); }
    @Override public void onBomb() { sounds.play(StarSounds.Cue.BOMB); }
    @Override public void onWave(int wave) { sounds.play(StarSounds.Cue.WAVE); }
    @Override public void onBoss() { sounds.play(StarSounds.Cue.BOSS); }

    @Override public void onGameOver() {
        // The player is usually holding A/Enter when the last fighter explodes.
        // Do not let that same release trigger the focused replay action.
        confirmHeld = false;
        confirmMode = null;
        sounds.play(StarSounds.Cue.GAME_OVER);
        sounds.duckMusic(true);
        resultCleared = false;
        clearConfirm = false;
        clearChoice = 0;
        if (!recorded && runId != null) {
            currentEntry = new Entry(world.score, world.wave, world.kills, world.shotsFired,
                    world.shotsHit, System.currentTimeMillis(), runId);
            currentRank = scores.record(currentEntry);
            recorded = true;
            stored = scores.contains(runId);
            newBest = currentRank == 1;
            refreshRanking();
        }
        selectedAction = 0;
    }

    @Override public void onStart() {
        sounds.duckMusic(false);
        currentEntry = null;
        currentRank = -1;
        recorded = false;
        stored = false;
        newBest = false;
        resultCleared = false;
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
        confirmHeld = false;
        confirmMode = null;
        sounds.play(StarSounds.Cue.START);
    }

    // --- StarRenderer.Host --------------------------------------------------

    @Override public String text(int id) { return ui.context.getString(id); }
    @Override public String text(int id, Object... args) { return ui.context.getString(id, args); }
    @Override public List<Entry> ranking() { return ranking; }
    @Override public Entry currentEntry() { return currentEntry; }
    @Override public int currentRank() { return currentRank; }
    @Override public int selectedAction() { return selectedAction; }
    @Override public boolean newBest() { return newBest; }
    @Override public boolean stored() { return stored; }
    @Override public boolean clearConfirm() { return clearConfirm; }
    @Override public int clearChoice() { return clearChoice; }
    @Override public boolean resultCleared() { return resultCleared; }
    @Override public String runId() { return runId; }
}
