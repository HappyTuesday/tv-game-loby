package tv.gamelobby.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tv.gamelobby.android.SnakeScores.Entry;

final class SnakeGame implements GameSession, SnakeBoard.Listener, SnakeRenderer.Host {
    private final TvUi ui;
    private final SnakeScores scores;
    private final SnakeBoard board;
    private final SnakeView view;
    private final SnakeSounds sounds = new SnakeSounds();
    private final ArrayList<Entry> ranking = new ArrayList<>();
    private final InputManager inputManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final InputManager.InputDeviceListener inputListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int deviceId) { }
        @Override public void onInputDeviceRemoved(int deviceId) {
            // A held trigger or stick must not stay latched after a controller disconnects.
            clearInput();
        }
        @Override public void onInputDeviceChanged(int deviceId) { }
    };
    private boolean inputListenerRegistered;

    private String runId;
    private Entry currentEntry;
    private int currentRank = -1;
    private int selectedAction;
    private boolean clearConfirm;
    private int clearChoice;
    private boolean recorded, stored, newBest, resultCleared, active;
    private boolean titleChallenge;
    private boolean confirmHeld;
    private SnakeBoard.Mode confirmMode;
    private int confirmCode, confirmDevice;
    private long confirmDown;
    private long gameOverAt;
    private boolean keyBoost, triggerBoost;
    private MazeBoard.Direction stickDirection;
    private long lastDpadKey;
    private Runnable exitHandler;

    SnakeGame(TvUi ui, Bundle state) {
        this.ui = ui;
        scores = new SnakeScores(ui.context);
        board = new SnakeBoard(this);
        inputManager = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        view = new SnakeView(ui.context, board, this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(this::onSecondaryKey);
        refreshRanking();
        if (state != null) restore(state);
    }

    private void restore(Bundle state) {
        boolean restored = board.restore(state.getString("board"));
        if (!restored) {
            titleChallenge = state.getBoolean("titleChallenge", false);
            return;
        }
        runId = state.getString("runId");
        recorded = state.getBoolean("recorded", false);
        stored = state.getBoolean("stored", scores.contains(runId));
        newBest = state.getBoolean("newBest", false);
        currentRank = state.getInt("currentRank", -1);
        selectedAction = state.getInt("selectedAction", 0);
        clearConfirm = state.getBoolean("clearConfirm", false);
        clearChoice = state.getInt("clearChoice", 0);
        resultCleared = state.getBoolean("resultCleared", false);
        titleChallenge = state.getBoolean("titleChallenge", board.challenge());
        if (board.mode() == SnakeBoard.Mode.OVER) {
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
        gameOverAt = 0;
    }

    private Entry makeEntry() {
        return new Entry(board.score(), board.clearedLevels(), board.maxLength(),
                Math.max(0, Math.round(board.elapsed())), board.foodsEaten(), board.challenge(),
                System.currentTimeMillis(), runId == null ? "" : runId);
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
        sounds.duckMusic(ducked());
        if (!inputListenerRegistered && inputManager != null) {
            inputManager.registerInputDeviceListener(inputListener, mainHandler);
            inputListenerRegistered = true;
        }
        view.start();
        view.requestFocus();
    }

    @Override public void pause() {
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
        state.putBoolean("clearConfirm", clearConfirm);
        state.putInt("clearChoice", clearChoice);
        state.putBoolean("resultCleared", resultCleared);
        state.putBoolean("titleChallenge", titleChallenge);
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
                }
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean samePress = confirmHeld && confirmCode == code
                        && confirmDevice == event.getDeviceId()
                        && confirmDown == event.getDownTime();
                SnakeBoard.Mode modeNow = board.mode();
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
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            handleDirection(direction);
        }
        return true;
    }

    private void handleDirection(MazeBoard.Direction direction) {
        if (board.mode() == SnakeBoard.Mode.PLAYING) {
            board.turn(direction);
        } else if (board.mode() == SnakeBoard.Mode.TITLE) {
            if (direction == MazeBoard.Direction.LEFT || direction == MazeBoard.Direction.RIGHT) {
                titleChallenge = !titleChallenge;
            }
        } else if (board.mode() == SnakeBoard.Mode.QUESTION) {
            board.selectOption(direction);
        } else if (board.mode() == SnakeBoard.Mode.OVER) {
            stepSelection(direction == MazeBoard.Direction.UP
                    || direction == MazeBoard.Direction.LEFT ? -1 : 1);
        }
    }

    private void activateSelection() {
        if (board.mode() == SnakeBoard.Mode.TITLE) {
            startRun();
        } else if (board.mode() == SnakeBoard.Mode.QUESTION) {
            board.submitAnswer();
        } else if (board.mode() == SnakeBoard.Mode.OVER) {
            if (SystemClock.uptimeMillis() - gameOverAt < 450) return;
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

    private void stepSelection(int step) {
        if (clearConfirm) {
            clearChoice = step < 0 ? 0 : 1;
            return;
        }
        int count = actionCount();
        selectedAction = (selectedAction + step + count) % count;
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

    private boolean ducked() {
        SnakeBoard.Mode mode = board.mode();
        return mode == SnakeBoard.Mode.DYING || mode == SnakeBoard.Mode.QUESTION
                || mode == SnakeBoard.Mode.QUESTION_RESULT || mode == SnakeBoard.Mode.REVIVING
                || mode == SnakeBoard.Mode.OVER;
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
        gameOverAt = 0;
        refreshRanking();
        sounds.duckMusic(false);
        sounds.play(SnakeSounds.Cue.START);
        board.start(titleChallenge);
        view.resetEffects();
        view.fxLevelStart(board.level(), board.levelTarget());
        view.requestFocus();
    }

    private void clearInput() {
        stickDirection = null;
        keyBoost = false;
        triggerBoost = false;
        confirmHeld = false;
        confirmMode = null;
        board.clearInput();
    }

    private void updateBoost() {
        board.setBoost(keyBoost || triggerBoost);
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !(event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) return false;
        float x = deadZone(event.getAxisValue(MotionEvent.AXIS_X));
        float y = deadZone(event.getAxisValue(MotionEvent.AXIS_Y));
        // Some controllers expose the D-pad only as HAT axes. Ignore HAT for a
        // short window after a real D-pad key so the same press cannot turn twice.
        if (SystemClock.uptimeMillis() - lastDpadKey > 220) {
            float hatX = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_X));
            float hatY = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_Y));
            if (Math.abs(hatX) > .55f || Math.abs(hatY) > .55f) {
                if (Math.abs(hatX) >= Math.abs(hatY)) {
                    x = hatX;
                    y = 0;
                } else {
                    y = hatY;
                    x = 0;
                }
            }
        }
        MazeBoard.Direction direction = null;
        if (Math.abs(x) > .5f || Math.abs(y) > .5f) {
            if (Math.abs(x) >= Math.abs(y)) {
                direction = x < 0 ? MazeBoard.Direction.LEFT : MazeBoard.Direction.RIGHT;
            } else {
                direction = y < 0 ? MazeBoard.Direction.UP : MazeBoard.Direction.DOWN;
            }
        }
        if (direction != stickDirection) {
            stickDirection = direction;
            if (direction != null) handleDirection(direction);
        }
        float right = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_GAS));
        boolean trigger = right > .62f;
        if (trigger != triggerBoost) {
            triggerBoost = trigger;
            updateBoost();
        }
        return true;
    }

    private static float deadZone(float value) {
        if (Math.abs(value) < .16f) return 0;
        float sign = value < 0 ? -1 : 1;
        return sign * Math.min(1f, (Math.abs(value) - .16f) / .84f);
    }

    private boolean onSecondaryKey(View v, int code, KeyEvent event) {
        boolean boost = code == KeyEvent.KEYCODE_X || code == KeyEvent.KEYCODE_BUTTON_X
                || code == KeyEvent.KEYCODE_BUTTON_R2;
        if (!boost) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                keyBoost = true;
                updateBoost();
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            keyBoost = false;
            updateBoost();
        }
        return true;
    }

    // --- SnakeBoard.Listener ----------------------------------------------

    @Override public void onEat(SnakeBoard.FoodKind kind, int points, int combo, int length) {
        sounds.playEat(kind);
        view.fxEat(kind, points, combo);
    }

    @Override public void onDeath(SnakeBoard.Cause cause) {
        confirmHeld = false;
        confirmMode = null;
        clearInput();
        sounds.play(SnakeSounds.Cue.DIE);
        sounds.duckMusic(true);
        view.fxDeath();
    }

    @Override public void onQuestion() {
        view.fxQuestion();
    }

    @Override public void onAnswer(boolean correct, int chosenIndex, int answer) {
        sounds.play(correct ? SnakeSounds.Cue.CORRECT : SnakeSounds.Cue.WRONG);
        view.fxAnswer(correct);
    }

    @Override public void onRevive() {
        sounds.duckMusic(false);
        sounds.play(SnakeSounds.Cue.REVIVE);
        view.fxRevive();
    }

    @Override public void onPredator(SnakeBoard.PredatorKind kind) {
        sounds.play(SnakeSounds.Cue.PREDATOR);
        view.fxPredator(kind);
    }

    @Override public void onSpeedLevel(int level) {
        sounds.play(SnakeSounds.Cue.SPEED);
        view.fxSpeedLevel(level);
    }

    @Override public void onLevelStart(int level) {
        view.fxLevelStart(level, board.levelTarget());
    }

    @Override public void onLevelClear(int level, boolean finalLevel) {
        sounds.play(SnakeSounds.Cue.START);
        view.fxLevelClear(finalLevel);
    }

    @Override public void onGameOver() {
        // A held confirm press must not skip the leaderboard.
        confirmHeld = false;
        confirmMode = null;
        clearInput();
        sounds.play(SnakeSounds.Cue.GAME_OVER);
        sounds.duckMusic(true);
        resultCleared = false;
        clearConfirm = false;
        clearChoice = 0;
        gameOverAt = SystemClock.uptimeMillis();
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

    // --- SnakeRenderer.Host ------------------------------------------------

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
    @Override public boolean titleChallenge() { return titleChallenge; }
}
