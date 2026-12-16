package tv.gamelobby.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.util.SparseIntArray;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tv.gamelobby.android.Merge2048Board.Dir;
import tv.gamelobby.android.Merge2048Board.Mode;
import tv.gamelobby.android.Merge2048Board.Phase;
import tv.gamelobby.android.Merge2048Scores.Entry;

/**
 * Session, input mapping, audio cues and leaderboard lifecycle for 2048 Planet.
 *
 * <p>Confirm actions (start, result buttons and clear confirmation) fire once on
 * the matching key release. Slides fire once on press and repeat after a hold
 * delay; star burst and undo fire once per press. Pause and game over clear all
 * held keys, stick axes, triggers and repeat timers.</p>
 */
final class Merge2048Game implements GameSession, Merge2048Board.Listener,
        Merge2048Renderer.Host {
    private static final float REPEAT_DELAY = .42f;
    private static final float REPEAT_INTERVAL = .15f;
    private static final float STICK_DEAD_ZONE = .16f;
    private static final float STICK_PRESS = .38f;
    private static final float STICK_RELEASE = .28f;
    private static final float HAT_PRESS = .55f;
    private static final float TRIGGER_PRESS = .62f;
    private static final float TRIGGER_RELEASE = .24f;
    private static final long TRIGGER_DEDUPE_MS = 80L;
    /** Same-direction presses from D-pad and HAT/stick within this window are one action. */
    private static final long DIRECTION_DEDUPE_MS = 80L;

    private final TvUi ui;
    private final Merge2048Scores scores;
    private final Merge2048Board board;
    private final Merge2048View view;
    private final Merge2048Sounds sounds = new Merge2048Sounds();
    private final ArrayList<Entry> ranking = new ArrayList<>();
    private final InputManager inputManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final InputManager.InputDeviceListener inputListener =
            new InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int deviceId) {
                    resetInputForHotplug();
                }

                @Override public void onInputDeviceRemoved(int deviceId) {
                    resetInputForHotplug();
                }

                @Override public void onInputDeviceChanged(int deviceId) {
                }
            };

    private String runId;
    private Entry currentEntry;
    private int currentRank = -1;
    private int selectedAction;
    private boolean clearConfirm;
    private int clearChoice;
    private boolean recorded;
    private boolean stored;
    private boolean newBest;
    private boolean resultCleared;
    private boolean active;
    private boolean inputListenerRegistered;
    private Runnable exitHandler;

    // Direction keys, stick and hold-repeat state. Held D-pad keys and analog
    // axes are tracked per input device so two controllers cannot cancel each
    // other's holds, while the board still behaves as a single-player game.
    private static final class DeviceAxes {
        float x, y, hatX, hatY, right, left;
    }

    private final int[] keyHoldCount = new int[Dir.values().length];
    private final SparseIntArray keyMasks = new SparseIntArray();
    private final SparseArray<DeviceAxes> deviceAxes = new SparseArray<>();
    private Dir lastKeyDir;
    private long lastDpadKeyTime;
    private Dir stickDir;
    private boolean stickBlockedUntilNeutral;
    private Dir repeatDir;
    private float repeatTimer;
    private boolean repeatBlocked;
    private Dir lastDirection;
    private long lastDirectionTime;

    // Trigger axes, star burst / undo state, and confirm-on-release bookkeeping.
    private boolean triggerNovaHeld;
    private boolean triggerUndoHeld;
    private boolean triggersBlockedUntilNeutral;
    private long lastNovaAction;
    private long lastUndoAction;
    private boolean confirmHeld;
    private boolean confirmArmed;
    private int confirmCode;
    private int confirmDevice;
    private long confirmDown;
    private Phase confirmPhase = Phase.IDLE;

    Merge2048Game(TvUi ui, Bundle state) {
        this.ui = ui;
        scores = new Merge2048Scores(ui.context);
        board = new Merge2048Board(this);
        inputManager = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        view = new Merge2048View(ui.context, board, this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(this::onSecondaryKey);
        refreshRanking();
        if (state != null) restore(state);
    }

    // --- GameSession -------------------------------------------------------

    @Override
    public View view() {
        return view;
    }

    @Override
    public void setExitHandler(Runnable handler) {
        exitHandler = handler;
    }

    @Override
    public void resume() {
        if (active) return;
        active = true;
        clearInput();
        sounds.open(ui.context);
        sounds.resume();
        sounds.duckMusic(board.phase() == Phase.OVER);
        if (!inputListenerRegistered && inputManager != null) {
            inputManager.registerInputDeviceListener(inputListener, mainHandler);
            inputListenerRegistered = true;
        }
        view.start();
        view.requestFocus();
    }

    @Override
    public void pause() {
        if (!active) return;
        active = false;
        clearInput();
        if (inputListenerRegistered && inputManager != null) {
            inputManager.unregisterInputDeviceListener(inputListener);
            inputListenerRegistered = false;
        }
        view.stop();
        sounds.pause();
    }

    @Override
    public void dispose() {
        if (active) pause();
        sounds.close();
        view.releaseBackdrop();
    }

    @Override
    public Bundle saveState() {
        Bundle state = new Bundle();
        state.putString("board", board.encode());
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

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (RemoteDiagnostics.isConfirm(code)) {
            handleConfirm(event);
            return true;
        }
        Dir dir = directionFor(code);
        if (dir == null) return false;
        int action = event.getAction();
        int deviceId = event.getDeviceId();
        int bit = 1 << dir.ordinal();
        if (action == KeyEvent.ACTION_DOWN) {
            lastDpadKeyTime = SystemClock.uptimeMillis();
            if (event.getRepeatCount() == 0) {
                int mask = keyMasks.get(deviceId);
                if ((mask & bit) == 0) {
                    int previous = keyHoldCount[dir.ordinal()];
                    keyMasks.put(deviceId, mask | bit);
                    keyHoldCount[dir.ordinal()] = previous + 1;
                    lastKeyDir = dir;
                    // A D-pad press takes over from a held stick until the stick
                    // returns to neutral, so the two sources cannot double-slide.
                    if (stickDir != null || stickBlockedUntilNeutral) {
                        stickDir = null;
                        stickBlockedUntilNeutral = true;
                    }
                    if (previous == 0) pressDirection(dir);
                }
            }
        } else if (action == KeyEvent.ACTION_UP) {
            int mask = keyMasks.get(deviceId);
            if ((mask & bit) != 0) {
                keyMasks.put(deviceId, mask & ~bit);
                if (keyHoldCount[dir.ordinal()] > 0) keyHoldCount[dir.ordinal()]--;
                if (lastKeyDir == dir && keyHoldCount[dir.ordinal()] == 0) {
                    lastKeyDir = firstHeldKey();
                }
            }
            if (activeKeyDir() == null && stickDir == null) {
                repeatDir = null;
                repeatBlocked = false;
                repeatTimer = 0f;
            }
        }
        return true;
    }

    @Override
    public boolean onMotionEvent(MotionEvent event) {
        if (!(event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            clearInput();
            return true;
        }
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE) return false;

        int deviceId = event.getDeviceId();
        DeviceAxes axes = deviceAxes.get(deviceId);
        if (axes == null) {
            axes = new DeviceAxes();
            deviceAxes.put(deviceId, axes);
        }
        axes.x = event.getAxisValue(MotionEvent.AXIS_X);
        axes.y = event.getAxisValue(MotionEvent.AXIS_Y);
        axes.hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
        axes.hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
        axes.right = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_GAS));
        axes.left = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_BRAKE));

        float right = 0f;
        float left = 0f;
        for (int i = 0; i < deviceAxes.size(); i++) {
            DeviceAxes other = deviceAxes.valueAt(i);
            right = Math.max(right, other.right);
            left = Math.max(left, other.left);
        }
        handleTriggerAxes(right, left);
        handleStickAxes(SystemClock.uptimeMillis());
        return true;
    }

    /** Called once per fixed logic step by the view; advances hold-to-repeat. */
    void tick(float dt) {
        if (!active || board.phase() != Phase.PLAYING) {
            repeatDir = null;
            repeatBlocked = false;
            repeatTimer = 0f;
            return;
        }
        Dir held = activeKeyDir();
        if (held == null) held = stickBlockedUntilNeutral ? null : stickDir;
        if (held == null) {
            repeatDir = null;
            repeatBlocked = false;
            repeatTimer = 0f;
            return;
        }
        if (held != repeatDir) {
            repeatDir = held;
            repeatTimer = REPEAT_DELAY;
            repeatBlocked = false;
            return;
        }
        if (repeatBlocked) return;
        repeatTimer -= dt;
        if (repeatTimer > 0f) return;
        boolean moved = board.slide(held);
        if (board.phase() != Phase.PLAYING) return;
        if (moved) {
            repeatTimer = REPEAT_INTERVAL;
        } else {
            repeatBlocked = true;
            repeatTimer = 0f;
        }
    }

    // --- input -------------------------------------------------------------

    private void handleConfirm(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() != 0) return;
            confirmHeld = true;
            confirmArmed = false;
            confirmCode = code;
            confirmDevice = event.getDeviceId();
            confirmDown = event.getDownTime();
            confirmPhase = board.phase();
            if (confirmPhase == Phase.PLAYING) {
                triggerNova();
            } else if (confirmPhase == Phase.IDLE
                    || board.overTime() >= Merge2048Board.RESULT_READY_TIME) {
                confirmArmed = true;
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            boolean same = confirmHeld && confirmCode == code
                    && confirmDevice == event.getDeviceId() && confirmDown == event.getDownTime();
            // Two controllers may overlap their confirm presses. Only the release
            // that matches the latest press may consume the armed state; an older
            // press releasing first must not cancel the newer one.
            if (!same) return;
            boolean armed = confirmArmed;
            Phase phaseAtDown = confirmPhase;
            confirmHeld = false;
            confirmArmed = false;
            if (armed && !event.isCanceled() && board.phase() == phaseAtDown
                    && phaseAtDown != Phase.PLAYING) {
                activateSelection();
            }
        }
    }

    private void activateSelection() {
        if (board.phase() == Phase.IDLE) {
            startRun();
            return;
        }
        if (board.phase() != Phase.OVER) return;
        if (board.overTime() < Merge2048Board.RESULT_READY_TIME) return;
        if (clearConfirm) {
            if (clearChoice == 1) {
                clearScores();
            } else {
                clearConfirm = false;
                clearChoice = 0;
                sounds.play(Merge2048Sounds.Cue.SELECT);
            }
            return;
        }
        if (selectedAction == 0) {
            startRun();
        } else if (selectedAction == 1) {
            exitToLobby();
        } else if (!ranking.isEmpty()) {
            clearConfirm = true;
            clearChoice = 0;
            sounds.play(Merge2048Sounds.Cue.SELECT);
        }
    }

    private void pressDirection(Dir dir) {
        long now = SystemClock.uptimeMillis();
        // A controller may report the same D-pad press as both a key and a HAT
        // axis. Whichever source arrives second within the dedupe window still
        // arms the hold timer but must not slide/select a second time.
        if (board.phase() == Phase.PLAYING) {
            repeatDir = dir;
            repeatTimer = REPEAT_DELAY;
            repeatBlocked = false;
            if (wasRecentDirection(dir, now)) return;
            markDirection(dir, now);
            boolean moved = board.slide(dir);
            if (board.phase() == Phase.PLAYING && !moved) {
                repeatBlocked = true;
                repeatTimer = 0f;
            }
        } else {
            if (wasRecentDirection(dir, now)) return;
            markDirection(dir, now);
            menuStep(dir);
        }
    }

    private boolean wasRecentDirection(Dir dir, long now) {
        return dir != null && dir == lastDirection
                && now - lastDirectionTime < DIRECTION_DEDUPE_MS;
    }

    private void markDirection(Dir dir, long now) {
        lastDirection = dir;
        lastDirectionTime = now;
    }

    private void menuStep(Dir dir) {
        if (dir == null) return;
        if (board.phase() == Phase.IDLE) {
            if (dir == Dir.LEFT || dir == Dir.RIGHT) {
                board.selectMode(board.mode() == Mode.ROAM ? Mode.STORM : Mode.ROAM);
                sounds.play(Merge2048Sounds.Cue.SELECT);
            }
            return;
        }
        if (board.phase() != Phase.OVER) return;
        if (board.overTime() < Merge2048Board.RESULT_READY_TIME) return;
        if (clearConfirm) {
            clearChoice = (dir == Dir.LEFT || dir == Dir.UP) ? 0 : 1;
            sounds.play(Merge2048Sounds.Cue.SELECT);
            return;
        }
        int count = actionCount();
        if (count <= 0) return;
        int step = (dir == Dir.LEFT || dir == Dir.UP) ? -1 : 1;
        selectedAction = (selectedAction + step + count) % count;
        sounds.play(Merge2048Sounds.Cue.SELECT);
    }

    private void handleStickAxes(long now) {
        boolean keys = activeKeyDir() != null;
        // HAT axes duplicate the D-pad on many controllers; ignore them while a
        // D-pad key is held or just released. The physical left stick is not
        // delayed: a D-pad press followed by a stick push works immediately once
        // the HAT has returned to neutral (the neutral event clears the block).
        boolean hatAllowed = !keys && now - lastDpadKeyTime > 220L;

        float x = 0f;
        float y = 0f;
        float bestMagnitude = 0f;
        for (int i = 0; i < deviceAxes.size(); i++) {
            DeviceAxes axes = deviceAxes.valueAt(i);
            float ax = deadZone(axes.x);
            float ay = deadZone(axes.y);
            if (hatAllowed) {
                float hx = deadZone(axes.hatX);
                float hy = deadZone(axes.hatY);
                if (Math.abs(hx) > HAT_PRESS) {
                    ax = hx;
                    ay = 0f;
                } else if (Math.abs(hy) > HAT_PRESS) {
                    ay = hy;
                    ax = 0f;
                }
            }
            float magnitude = Math.max(Math.abs(ax), Math.abs(ay));
            if (magnitude > bestMagnitude) {
                bestMagnitude = magnitude;
                x = ax;
                y = ay;
            }
        }

        float threshold = stickDir == null ? STICK_PRESS : STICK_RELEASE;
        Dir raw = dominantDirection(x, y, threshold);

        if (raw == null) {
            // Always clear the neutral latch, even inside the D-pad/HAT window;
            // otherwise the first real stick push after a D-pad press is lost.
            stickBlockedUntilNeutral = false;
            stickDir = null;
            clearStickRepeat();
            return;
        }
        if (keys || stickBlockedUntilNeutral) {
            if (keys) stickBlockedUntilNeutral = true;
            stickDir = null;
            clearStickRepeat();
            return;
        }
        if (raw == stickDir) return;
        stickDir = raw;
        if (board.phase() == Phase.PLAYING) {
            repeatDir = raw;
            repeatTimer = REPEAT_DELAY;
            repeatBlocked = false;
            if (wasRecentDirection(raw, now)) return;
            markDirection(raw, now);
            boolean moved = board.slide(raw);
            if (board.phase() == Phase.PLAYING && !moved) {
                repeatBlocked = true;
                repeatTimer = 0f;
            }
        } else {
            if (wasRecentDirection(raw, now)) return;
            markDirection(raw, now);
            menuStep(raw);
        }
    }

    private void clearStickRepeat() {
        if (activeKeyDir() == null && stickDir == null) {
            repeatDir = null;
            repeatBlocked = false;
            repeatTimer = 0f;
        }
    }

    private void handleTriggerAxes(float right, float left) {
        if (triggersBlockedUntilNeutral) {
            if (right < TRIGGER_RELEASE && left < TRIGGER_RELEASE) {
                triggersBlockedUntilNeutral = false;
            }
            return;
        }
        if (right > TRIGGER_PRESS) {
            if (!triggerNovaHeld) {
                triggerNovaHeld = true;
                triggerNova();
            }
        } else if (right < TRIGGER_RELEASE) {
            triggerNovaHeld = false;
        }
        if (left > TRIGGER_PRESS) {
            if (!triggerUndoHeld) {
                triggerUndoHeld = true;
                triggerUndo();
            }
        } else if (left < TRIGGER_RELEASE) {
            triggerUndoHeld = false;
        }
    }

    private boolean onSecondaryKey(View v, int code, KeyEvent event) {
        boolean nova = code == KeyEvent.KEYCODE_Y || code == KeyEvent.KEYCODE_BUTTON_Y
                || code == KeyEvent.KEYCODE_BUTTON_R1 || code == KeyEvent.KEYCODE_BUTTON_R2;
        boolean undo = code == KeyEvent.KEYCODE_X || code == KeyEvent.KEYCODE_BUTTON_X
                || code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_L2;
        if (!nova && !undo) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (nova) triggerNova();
            else triggerUndo();
        }
        return true;
    }

    private void triggerNova() {
        if (board.phase() != Phase.PLAYING) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastNovaAction < TRIGGER_DEDUPE_MS) return;
        lastNovaAction = now;
        if (board.useNova()) return;
        sounds.play(Merge2048Sounds.Cue.DENY);
        view.fxDenied(R.string.merge_nova_not_ready);
    }

    private void triggerUndo() {
        if (board.phase() != Phase.PLAYING) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastUndoAction < TRIGGER_DEDUPE_MS) return;
        lastUndoAction = now;
        if (board.undo()) return;
        sounds.play(Merge2048Sounds.Cue.DENY);
        view.fxDenied(R.string.merge_undo_empty);
    }

    private void resetInputForHotplug() {
        clearInput();
        // A removed or newly added controller may never deliver the neutral
        // event that normally re-arms the stick and triggers.
        stickBlockedUntilNeutral = false;
        triggersBlockedUntilNeutral = false;
    }

    private void clearInput() {
        boolean hadStick = stickBlockedUntilNeutral || stickDir != null;
        boolean hadTrigger = triggersBlockedUntilNeutral || triggerNovaHeld || triggerUndoHeld;
        for (int i = 0; i < keyHoldCount.length; i++) keyHoldCount[i] = 0;
        keyMasks.clear();
        deviceAxes.clear();
        lastKeyDir = null;
        stickDir = null;
        repeatDir = null;
        repeatBlocked = false;
        repeatTimer = 0f;
        triggerNovaHeld = false;
        triggerUndoHeld = false;
        triggersBlockedUntilNeutral = hadTrigger;
        stickBlockedUntilNeutral = hadStick;
        confirmHeld = false;
        confirmArmed = false;
        lastNovaAction = 0L;
        lastUndoAction = 0L;
        lastDirection = null;
        lastDirectionTime = 0L;
    }

    private Dir activeKeyDir() {
        if (lastKeyDir != null && keyHoldCount[lastKeyDir.ordinal()] > 0) return lastKeyDir;
        return firstHeldKey();
    }

    private Dir firstHeldKey() {
        for (Dir dir : Dir.values()) {
            if (keyHoldCount[dir.ordinal()] > 0) return dir;
        }
        return null;
    }

    private static Dir directionFor(int code) {
        MazeBoard.Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return null;
        switch (direction) {
            case UP:
                return Dir.UP;
            case DOWN:
                return Dir.DOWN;
            case LEFT:
                return Dir.LEFT;
            default:
                return Dir.RIGHT;
        }
    }

    private static float deadZone(float value) {
        if (Math.abs(value) < STICK_DEAD_ZONE) return 0f;
        float sign = value < 0f ? -1f : 1f;
        return sign * Math.min(1f, (Math.abs(value) - STICK_DEAD_ZONE) / (1f - STICK_DEAD_ZONE));
    }

    private static Dir dominantDirection(float x, float y, float threshold) {
        float ax = Math.abs(x);
        float ay = Math.abs(y);
        if (ax < threshold && ay < threshold) return null;
        if (ax >= ay) return x < 0f ? Dir.LEFT : Dir.RIGHT;
        return y < 0f ? Dir.UP : Dir.DOWN;
    }

    // --- run and leaderboard lifecycle -------------------------------------

    private void startRun() {
        clearInput();
        runId = UUID.randomUUID().toString();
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
        sounds.play(Merge2048Sounds.Cue.START);
        view.resetEffects();
        board.start(System.nanoTime(), board.mode());
        view.requestFocus();
    }

    private void exitToLobby() {
        pause();
        if (exitHandler != null) exitHandler.run();
    }

    private void clearScores() {
        scores.clear();
        refreshRanking();
        currentEntry = null;
        currentRank = -1;
        stored = false;
        newBest = false;
        resultCleared = true;
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
        sounds.play(Merge2048Sounds.Cue.SELECT);
    }

    private Entry makeEntry() {
        String mode = board.mode() == Mode.STORM ? Merge2048Scores.MODE_STORM
                : Merge2048Scores.MODE_ROAM;
        return new Entry(board.score(), board.highestTile(), mode, board.moves(),
                Math.max(0, Math.round(board.elapsed())), System.currentTimeMillis(),
                runId == null ? "" : runId);
    }

    private void refreshRanking() {
        ranking.clear();
        ranking.addAll(scores.read());
    }

    private int actionCount() {
        return ranking.isEmpty() ? 2 : 3;
    }

    private void restore(Bundle state) {
        String savedBoard = state.getString("board");
        if (savedBoard == null || !board.restore(savedBoard)) {
            // Leave the board on the title screen instead of crashing on a bad save.
            clearConfirm = false;
            clearChoice = 0;
            selectedAction = 0;
            currentEntry = null;
            currentRank = -1;
            refreshRanking();
            return;
        }
        runId = state.getString("runId");
        recorded = state.getBoolean("recorded", false);
        stored = state.getBoolean("stored", false);
        newBest = state.getBoolean("newBest", false);
        currentRank = state.getInt("currentRank", -1);
        selectedAction = state.getInt("selectedAction", 0);
        clearConfirm = state.getBoolean("clearConfirm", false);
        clearChoice = state.getInt("clearChoice", 0);
        resultCleared = state.getBoolean("resultCleared", false);
        refreshRanking();

        if (board.phase() == Phase.OVER) {
            if (resultCleared) {
                currentEntry = null;
                currentRank = -1;
                stored = false;
                newBest = false;
                clearConfirm = false;
                clearChoice = 0;
            } else {
                restoreResult();
            }
        } else {
            currentEntry = null;
            currentRank = -1;
            stored = false;
            newBest = false;
            resultCleared = false;
            clearConfirm = false;
            clearChoice = 0;
            selectedAction = 0;
        }
        if (selectedAction >= actionCount() || selectedAction < 0) selectedAction = 0;
        if (clearChoice < 0 || clearChoice > 1) clearChoice = 0;
        if (clearConfirm && (board.phase() != Phase.OVER || ranking.isEmpty())) {
            clearConfirm = false;
            clearChoice = 0;
        }
    }

    private void restoreResult() {
        String id = runId;
        if (id == null || id.isEmpty()) {
            currentEntry = null;
            currentRank = -1;
            stored = false;
            newBest = false;
            return;
        }
        Entry existing = findEntry(id);
        if (existing != null) {
            currentEntry = existing;
            stored = true;
            recorded = true;
            currentRank = rankOf(existing);
            newBest = currentRank == 1;
            return;
        }
        if (!recorded) {
            currentEntry = makeEntry();
            currentRank = scores.record(currentEntry);
            recorded = true;
            stored = scores.contains(id);
            newBest = currentRank == 1;
            refreshRanking();
            return;
        }
        // Recorded earlier, but the row fell out of the stored top 100.
        currentEntry = makeEntry();
        stored = false;
        newBest = false;
        if (currentRank <= 0) currentRank = -1;
    }

    private Entry findEntry(String id) {
        for (Entry entry : scores.read()) {
            if (entry.runId.equals(id)) return entry;
        }
        return null;
    }

    private int rankOf(Entry target) {
        List<Entry> all = scores.read();
        for (int i = 0; i < all.size(); i++) {
            Entry entry = all.get(i);
            if (entry.runId.equals(target.runId)) return i + 1;
        }
        return -1;
    }

    // --- Merge2048Board.Listener -------------------------------------------

    @Override
    public void onSlide(boolean merged, int mergeCount, int bestMerge, int combo, int gained) {
        if (!merged) {
            sounds.playSlide();
            return;
        }
        sounds.playMerge(combo, bestMerge, mergeCount);
        if (combo >= 3 && combo % 3 == 0) {
            sounds.play(Merge2048Sounds.Cue.COMBO);
        }
    }

    @Override
    public void onInvalid() {
        sounds.play(Merge2048Sounds.Cue.DENY);
    }

    @Override
    public void onMeteorSpawned(int x, int y) {
        sounds.play(Merge2048Sounds.Cue.METEOR);
    }

    @Override
    public void onMeteorShattered(int x, int y, boolean byNova) {
        sounds.play(Merge2048Sounds.Cue.SHATTER);
    }

    @Override
    public void onMeteorExpired(int x, int y) {
        sounds.play(Merge2048Sounds.Cue.SHATTER);
    }

    @Override
    public void onEnergyReady() {
        sounds.play(Merge2048Sounds.Cue.READY);
    }

    @Override
    public void onNova(boolean rescue, int newValue, int meteors) {
        sounds.play(Merge2048Sounds.Cue.NOVA);
    }

    @Override
    public void onTargetReached(int tile) {
        sounds.play(Merge2048Sounds.Cue.TARGET);
    }

    @Override
    public void onUndo() {
        sounds.play(Merge2048Sounds.Cue.UNDO);
    }

    @Override
    public void onGameOver() {
        boolean won = board.won();
        clearInput();
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
        resultCleared = false;
        if (!recorded && runId != null && !runId.isEmpty()) {
            currentEntry = makeEntry();
            currentRank = scores.record(currentEntry);
            recorded = true;
            stored = scores.contains(runId);
            newBest = currentRank == 1;
            refreshRanking();
        }
        sounds.duckMusic(true);
        if (!won) {
            sounds.play(Merge2048Sounds.Cue.GAME_OVER);
        }
    }

    // --- Merge2048Renderer.Host --------------------------------------------

    @Override
    public String text(int id) {
        return ui.context.getString(id);
    }

    @Override
    public String text(int id, Object... args) {
        return ui.context.getString(id, args);
    }

    @Override
    public List<Entry> ranking() {
        return ranking;
    }

    @Override
    public Entry currentEntry() {
        return currentEntry;
    }

    @Override
    public int currentRank() {
        return currentRank;
    }

    @Override
    public int selectedAction() {
        return selectedAction;
    }

    @Override
    public boolean newBest() {
        return newBest;
    }

    @Override
    public boolean stored() {
        return stored;
    }

    @Override
    public boolean clearConfirm() {
        return clearConfirm;
    }

    @Override
    public int clearChoice() {
        return clearChoice;
    }

    @Override
    public boolean resultCleared() {
        return resultCleared;
    }
}
