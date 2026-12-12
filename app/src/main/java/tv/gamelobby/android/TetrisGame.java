package tv.gamelobby.android;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tv.gamelobby.android.TetrisScores.Entry;

final class TetrisGame implements GameSession, TetrisBoard.Listener, TetrisRenderer.Host {
    private final TvUi ui;
    private final TetrisScores scores;
    private final TetrisBoard board;
    private final TetrisView view;
    private final TetrisSounds sounds = new TetrisSounds();
    private final ArrayList<Entry> ranking = new ArrayList<>();

    private String runId;
    private Entry currentEntry;
    private int currentRank = -1;
    private int selectedAction;
    private int startLevel = 1;
    private boolean clearConfirm;
    private int clearChoice;
    private boolean recorded, stored, newBest, resultCleared, active;
    private int stickDirection;
    private int combinedDirection;
    private boolean keyLeft, keyRight, keyDown;
    private boolean stickDown;
    private boolean stickUpArmed = true;
    private boolean triggerHard, triggerHold;
    private long lastHardDropAction;
    private boolean lastHardDropAxis;
    private long lastDpadKey;
    private boolean confirmHeld;
    private TetrisBoard.Mode confirmMode;
    private int confirmCode, confirmDevice;
    private long confirmDown;
    private Runnable exitHandler;

    TetrisGame(TvUi ui, Bundle state) {
        this.ui = ui;
        scores = new TetrisScores(ui.context);
        board = new TetrisBoard(this);
        view = new TetrisView(ui.context, board, this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(this::onSecondaryKey);
        refreshRanking();
        if (state != null) restore(state);
    }

    private void restore(Bundle state) {
        String boardState = state.getString("board");
        if (boardState == null || !board.restore(boardState)) {
            board.stop();
            return;
        }
        runId = state.getString("runId");
        recorded = state.getBoolean("recorded", false);
        stored = state.getBoolean("stored", scores.contains(runId));
        newBest = state.getBoolean("newBest", false);
        currentRank = state.getInt("currentRank", -1);
        selectedAction = state.getInt("selectedAction", 0);
        startLevel = state.getInt("startLevel", 1) >= 8 ? 8 : 1;
        clearConfirm = state.getBoolean("clearConfirm", false);
        clearChoice = state.getInt("clearChoice", 0);
        resultCleared = state.getBoolean("resultCleared", false);
        if (board.mode() == TetrisBoard.Mode.OVER) {
            if (resultCleared) {
                currentEntry = null;
                currentRank = -1;
                stored = false;
                newBest = false;
                clearConfirm = false;
            } else {
                currentEntry = makeEntry();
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
        } else {
            currentEntry = null;
            currentRank = -1;
            resultCleared = false;
            clearConfirm = false;
        }
        if (selectedAction >= actionCount()) selectedAction = 0;
    }

    private Entry makeEntry() {
        return new Entry(board.score(), board.lines(), board.level(),
                Math.max(0, Math.round(board.elapsed())), System.currentTimeMillis(),
                runId == null ? "" : runId);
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
        sounds.duckMusic(board.mode() == TetrisBoard.Mode.OVER);
        view.start();
        view.requestFocus();
    }

    @Override public void pause() {
        if (!active) return;
        active = false;
        clearInput();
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
        state.putString("board", board.encode());
        state.putString("runId", runId);
        state.putBoolean("recorded", recorded);
        state.putBoolean("stored", stored);
        state.putBoolean("newBest", newBest);
        state.putInt("currentRank", currentRank);
        state.putInt("selectedAction", selectedAction);
        state.putInt("startLevel", startLevel);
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
                    confirmMode = board.mode();
                    confirmCode = code;
                    confirmDevice = event.getDeviceId();
                    confirmDown = event.getDownTime();
                    if (isRunning()) board.rotate(1);
                }
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean samePress = confirmHeld && confirmCode == code
                        && confirmDevice == event.getDeviceId()
                        && confirmDown == event.getDownTime();
                TetrisBoard.Mode modeNow = board.mode();
                boolean modeUnchanged = confirmMode == modeNow;
                confirmHeld = false;
                confirmMode = null;
                if (samePress && modeUnchanged && !event.isCanceled()) {
                    activateSelection();
                }
            }
            return true;
        }
        MazeBoard.Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return false;
        lastDpadKey = SystemClock.uptimeMillis();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                if (isRunning()) {
                    if (direction == MazeBoard.Direction.LEFT) keyLeft = true;
                    else if (direction == MazeBoard.Direction.RIGHT) keyRight = true;
                    else if (direction == MazeBoard.Direction.DOWN) keyDown = true;
                    else board.rotate(1);
                    updateHeldInput();
                } else if (board.mode() == TetrisBoard.Mode.OVER) {
                    stepSelection(direction == MazeBoard.Direction.UP
                            || direction == MazeBoard.Direction.LEFT ? -1 : 1);
                } else if (board.mode() == TetrisBoard.Mode.IDLE
                        && (direction == MazeBoard.Direction.LEFT
                        || direction == MazeBoard.Direction.RIGHT)) {
                    startLevel = startLevel == 8 ? 1 : 8;
                }
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (direction == MazeBoard.Direction.LEFT) keyLeft = false;
            else if (direction == MazeBoard.Direction.RIGHT) keyRight = false;
            else if (direction == MazeBoard.Direction.DOWN) keyDown = false;
            if (isRunning()) updateHeldInput();
        }
        return true;
    }

    private boolean isRunning() {
        TetrisBoard.Mode mode = board.mode();
        return mode == TetrisBoard.Mode.PLAYING || mode == TetrisBoard.Mode.CLEARING;
    }

    private void stepSelection(int step) {
        if (clearConfirm) {
            clearChoice = step < 0 ? 0 : 1;
            return;
        }
        int count = actionCount();
        selectedAction = (selectedAction + step + count) % count;
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !(event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) return false;
        float x = deadZone(event.getAxisValue(MotionEvent.AXIS_X));
        float y = deadZone(event.getAxisValue(MotionEvent.AXIS_Y));
        // Some controllers expose the D-pad only as HAT axes. Ignore HAT for a
        // short window after a real D-pad key so the same press cannot move twice.
        if (SystemClock.uptimeMillis() - lastDpadKey > 220) {
            float hatX = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_X));
            float hatY = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_Y));
            if (Math.abs(hatX) > .55f) x = hatX;
            if (Math.abs(hatY) > .55f) y = hatY;
        }
        if (!isRunning()) {
            stickDirection = 0;
            stickDown = false;
            combinedDirection = 0;
            board.clearInput();
            return true;
        }
        int direction = x < -.38f ? -1 : x > .38f ? 1 : 0;
        if (direction != stickDirection) {
            stickDirection = SystemClock.uptimeMillis() - lastDpadKey > 220 ? direction : 0;
            updateHeldInput();
        }
        boolean soft = y > .46f;
        if (soft != stickDown) {
            stickDown = soft;
            updateHeldInput();
        }
        if (y < -.58f) {
            if (stickUpArmed) {
                board.rotate(1);
                stickUpArmed = false;
            }
        } else if (y > -.36f) {
            stickUpArmed = true;
        }

        float right = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_GAS));
        float leftTrigger = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_BRAKE));
        if (right > .62f) {
            if (!triggerHard) {
                triggerHard = true;
                hardDropFromAxis();
            }
        } else if (right < .24f) {
            triggerHard = false;
        }
        if (leftTrigger > .62f) {
            if (!triggerHold) {
                triggerHold = true;
                board.hold();
            }
        } else if (leftTrigger < .24f) {
            triggerHold = false;
        }
        return true;
    }

    private void updateHeldInput() {
        int direction;
        if (keyLeft && !keyRight) direction = -1;
        else if (keyRight && !keyLeft) direction = 1;
        else if (keyLeft) direction = -1; // Both directions held: left wins.
        else direction = stickDirection;
        if (direction != combinedDirection) {
            if (combinedDirection != 0) board.releaseHorizontal(combinedDirection);
            combinedDirection = direction;
            if (direction != 0) board.setHorizontal(direction);
        }
        boolean soft = keyDown || stickDown;
        if (soft != board.softDropHeld()) {
            board.setSoftDrop(soft);
        }
    }

    private static float deadZone(float value) {
        if (Math.abs(value) < .16f) return 0;
        float sign = value < 0 ? -1 : 1;
        return sign * Math.min(1f, (Math.abs(value) - .16f) / .84f);
    }

    private boolean onSecondaryKey(View v, int code, KeyEvent event) {
        boolean hardDrop = code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_X
                || code == KeyEvent.KEYCODE_BUTTON_X || code == KeyEvent.KEYCODE_BUTTON_R1
                || code == KeyEvent.KEYCODE_BUTTON_R2;
        boolean hold = code == KeyEvent.KEYCODE_Y || code == KeyEvent.KEYCODE_C
                || code == KeyEvent.KEYCODE_BUTTON_Y || code == KeyEvent.KEYCODE_BUTTON_L1
                || code == KeyEvent.KEYCODE_BUTTON_L2;
        boolean counterClockwise = code == KeyEvent.KEYCODE_Z
                || code == KeyEvent.KEYCODE_BUTTON_THUMBL;
        if (!hardDrop && !hold && !counterClockwise) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (hardDrop) {
                hardDropFromKey(code);
            } else if (hold) {
                board.hold();
            } else {
                board.rotate(-1);
            }
        }
        return true;
    }

    private void hardDropFromKey(int code) {
        long now = SystemClock.uptimeMillis();
        // A single R2 press can arrive as both a key and an axis. Only suppress
        // that cross-source duplicate; rapid separate X presses must all count.
        if (code == KeyEvent.KEYCODE_BUTTON_R2
                && lastHardDropAxis && now - lastHardDropAction < 80) return;
        lastHardDropAction = now;
        lastHardDropAxis = false;
        board.hardDrop();
    }

    private void hardDropFromAxis() {
        long now = SystemClock.uptimeMillis();
        if (now - lastHardDropAction < 80) return;
        lastHardDropAction = now;
        lastHardDropAxis = true;
        board.hardDrop();
    }

    private void activateSelection() {
        if (board.mode() == TetrisBoard.Mode.IDLE) {
            startRun();
        } else if (board.mode() == TetrisBoard.Mode.OVER) {
            if (board.overTime() < .5f) return;
            if (clearConfirm) {
                if (clearChoice == 1) clearScores();
                else {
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
        sounds.play(TetrisSounds.Cue.START);
        view.resetEffects();
        board.start(System.nanoTime(), startLevel);
        view.requestFocus();
    }

    private void clearInput() {
        stickDirection = 0;
        combinedDirection = 0;
        stickDown = false;
        keyLeft = keyRight = keyDown = false;
        stickUpArmed = true;
        triggerHard = triggerHold = false;
        confirmHeld = false;
        confirmMode = null;
        board.clearInput();
    }

    // --- TetrisBoard.Listener ----------------------------------------------

    @Override public void onMove() { sounds.playMove(); }

    @Override public void onRotate() {
        sounds.play(TetrisSounds.Cue.ROTATE);
        view.fxRotate();
    }

    @Override public void onLock() {
        sounds.play(TetrisSounds.Cue.LOCK);
        view.fxLock();
    }

    @Override public void onHardDrop(int distance) {
        sounds.play(TetrisSounds.Cue.HARD_DROP);
        view.fxHardDrop(distance);
    }

    @Override public void onHold() {
        sounds.play(TetrisSounds.Cue.HOLD);
        view.fxHold();
    }

    @Override public void onLineClear(int count, boolean tetris, boolean tspin, int combo,
            int b2b, int points) {
        sounds.playClear(count, tspin);
        view.fxClear(count, tspin, tetris, combo, points, b2b);
    }

    @Override public void onLevelUp(int level) {
        sounds.play(TetrisSounds.Cue.LEVEL);
        view.fxLevel(level);
    }

    @Override public void onSpawn() {
        // A direction pressed during CLEARING was ignored by the board. Once the
        // next piece exists, re-apply the still-held input so DAS/soft drop work.
        if (combinedDirection != 0 || keyDown || stickDown || stickDirection != 0) {
            board.clearInput();
            combinedDirection = 0;
            updateHeldInput();
        }
    }

    @Override public void onGameOver() {
        // A held rotate/A press must not skip the leaderboard when the stack
        // tops out under the player's finger.
        confirmHeld = false;
        confirmMode = null;
        clearInput();
        sounds.play(TetrisSounds.Cue.GAME_OVER);
        sounds.duckMusic(true);
        resultCleared = false;
        clearConfirm = false;
        clearChoice = 0;
        if (!recorded && runId != null) {
            currentEntry = makeEntry();
            currentRank = scores.record(currentEntry);
            recorded = true;
            stored = scores.contains(runId);
            newBest = currentRank == 1;
            refreshRanking();
        }
        selectedAction = 0;
        view.fxGameOver();
    }

    // --- TetrisRenderer.Host ------------------------------------------------

    @Override public String text(int id) { return ui.context.getString(id); }

    @Override public String text(int id, Object... args) {
        return ui.context.getString(id, args);
    }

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
    @Override public int startLevel() { return startLevel; }
}
