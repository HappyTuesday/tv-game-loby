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
import java.util.Locale;
import java.util.UUID;

import tv.gamelobby.android.BearRacerScores.Entry;

final class BearRacerGame implements GameSession, BearRacerBoard.Listener,
        BearRacerRenderer.Host {
    enum Phase { TITLE, PLAYING, RESULT }

    static final int[] TITLES = {
            R.string.bear_racer_level_1,
            R.string.bear_racer_level_2,
            R.string.bear_racer_level_3,
            R.string.bear_racer_level_4
    };
    static final int[] SUBTITLES = {
            R.string.bear_racer_level_1_sub,
            R.string.bear_racer_level_2_sub,
            R.string.bear_racer_level_3_sub,
            R.string.bear_racer_level_4_sub
    };
    static final int[] ENGLISH = {
            R.string.bear_racer_level_1_en,
            R.string.bear_racer_level_2_en,
            R.string.bear_racer_level_3_en,
            R.string.bear_racer_level_4_en
    };

    private final TvUi ui;
    private final BearRacerScores scores;
    private final BearRacerProgress progress;
    private final BearRacerBoard board;
    private final BearRacerView view;
    private final BearRacerSounds sounds = new BearRacerSounds();
    private final ArrayList<Entry> ranking = new ArrayList<>();
    private final int[] bestScoreCache = new int[BearRacerBoard.LEVEL_COUNT];
    private final int[] bestSecondsCache = new int[BearRacerBoard.LEVEL_COUNT];
    private final InputManager inputManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final InputManager.InputDeviceListener inputListener =
            new InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int deviceId) { }
                @Override public void onInputDeviceRemoved(int deviceId) { clearInput(); }
                @Override public void onInputDeviceChanged(int deviceId) { }
            };

    private Phase phase = Phase.TITLE;
    private int selectedLevel;
    private float intro;
    private float resultAge;
    private float titleClock;
    private String runId;
    private Entry currentEntry;
    private int currentRank = -1;
    private int selectedAction;
    private boolean clearConfirm;
    private int clearChoice;
    private boolean recorded;
    private boolean stored;
    private boolean newBest;
    private boolean resultRowCleared;
    private boolean resultCompleted;
    private boolean active;
    private boolean inputListenerRegistered;
    private boolean keyUp, keyDown, keyLeft, keyRight;
    private boolean stickUp, stickDown;
    private float stickSteer;
    private boolean triggerThrottle, triggerBrake;
    private boolean keyBoost;
    private boolean lastBoosting;
    private boolean confirmHeld;
    private int confirmCode, confirmDevice;
    private long confirmDown;
    private Phase confirmPhase;
    private long resultShownAt;
    private Runnable exitHandler;

    BearRacerGame(TvUi ui, Bundle state) {
        this.ui = ui;
        scores = new BearRacerScores(ui.context);
        progress = new BearRacerProgress(ui.context);
        board = new BearRacerBoard(this);
        selectedLevel = progress.lastLevel();
        inputManager = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        view = new BearRacerView(ui.context, board, this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnKeyListener(this::onSecondaryKey);
        refreshRanking();
        if (state != null) restore(state);
    }

    // --- session ---------------------------------------------------------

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
        sounds.duckMusic(phase == Phase.RESULT);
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
        state.putString("phase", phase.name());
        state.putInt("selectedLevel", selectedLevel);
        state.putString("board", board.encode());
        state.putString("runId", runId);
        state.putInt("currentRank", currentRank);
        state.putInt("selectedAction", selectedAction);
        state.putBoolean("clearConfirm", clearConfirm);
        state.putInt("clearChoice", clearChoice);
        state.putBoolean("recorded", recorded);
        state.putBoolean("stored", stored);
        state.putBoolean("newBest", newBest);
        state.putBoolean("resultRowCleared", resultRowCleared);
        state.putBoolean("resultCompleted", resultCompleted);
        state.putFloat("intro", intro);
        state.putFloat("resultAge", resultAge);
        return state;
    }

    private void restore(Bundle state) {
        selectedLevel = Math.max(0, Math.min(BearRacerBoard.LEVEL_COUNT - 1,
                state.getInt("selectedLevel", progress.lastLevel())));
        try {
            phase = Phase.valueOf(state.getString("phase", Phase.TITLE.name()));
        } catch (IllegalArgumentException ignored) {
            phase = Phase.TITLE;
        }
        intro = Math.max(0f, state.getFloat("intro", 0f));
        resultAge = Math.max(0f, state.getFloat("resultAge", 0f));
        if (phase == Phase.PLAYING || phase == Phase.RESULT) {
            if (!board.restore(state.getString("board"))) {
                phase = Phase.TITLE;
                board.start(selectedLevel);
                return;
            }
            runId = state.getString("runId");
            currentRank = state.getInt("currentRank", -1);
            selectedAction = state.getInt("selectedAction", 0);
            clearConfirm = state.getBoolean("clearConfirm", false);
            clearChoice = state.getInt("clearChoice", 0);
            recorded = state.getBoolean("recorded", false);
            stored = state.getBoolean("stored", runId != null && scores.contains(runId));
            newBest = state.getBoolean("newBest", false);
            resultRowCleared = state.getBoolean("resultRowCleared", false);
            resultCompleted = state.getBoolean("resultCompleted",
                    board.mode() == BearRacerBoard.Mode.CLEAR);
            selectedLevel = board.level();
            refreshRanking();
            if (phase == Phase.RESULT && !resultRowCleared) {
                if (!recorded && runId != null) {
                    recordRun();
                } else if (runId != null) {
                    stored = scores.contains(runId);
                }
                currentEntry = recorded ? makeEntry() : null;
                if (currentEntry != null && currentRank <= 0 && runId != null) {
                    List<Entry> rows = scores.readForLevel(selectedLevel);
                    for (int i = 0; i < rows.size(); i++) {
                        if (runId.equals(rows.get(i).runId)) {
                            currentRank = i + 1;
                            break;
                        }
                    }
                }
            }
            if (phase == Phase.RESULT) {
                resultShownAt = SystemClock.uptimeMillis();
                refreshRanking();
                if (selectedAction >= actionCount()) selectedAction = 0;
            }
        } else {
            phase = Phase.TITLE;
            board.start(selectedLevel);
        }
        clearInput();
    }

    @Override public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (RemoteDiagnostics.isConfirm(code)) {
            handleConfirm(event);
            return true;
        }
        MazeBoard.Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return false;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (phase == Phase.PLAYING) {
            setDriveDirection(direction, down);
        } else if (down && event.getRepeatCount() == 0) {
            handleMenuDirection(direction);
        }
        return true;
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !(event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) {
            return false;
        }
        float x = deadZone(event.getAxisValue(MotionEvent.AXIS_X));
        float y = deadZone(event.getAxisValue(MotionEvent.AXIS_Y));
        float hatX = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_X));
        float hatY = deadZone(event.getAxisValue(MotionEvent.AXIS_HAT_Y));
        if (Math.abs(hatX) > .55f || Math.abs(hatY) > .55f) {
            if (Math.abs(hatX) >= Math.abs(hatY)) x = hatX;
            else y = hatY;
        }
        stickSteer = x;
        stickUp = y < -.45f;
        stickDown = y > .45f;
        triggerThrottle = event.getAxisValue(MotionEvent.AXIS_RTRIGGER) > .55f
                || event.getAxisValue(MotionEvent.AXIS_GAS) > .55f;
        triggerBrake = event.getAxisValue(MotionEvent.AXIS_LTRIGGER) > .55f
                || event.getAxisValue(MotionEvent.AXIS_BRAKE) > .55f;
        if (phase == Phase.PLAYING) applyDriveInput();
        return true;
    }

    private boolean onSecondaryKey(View v, int code, KeyEvent event) {
        boolean boostKey = code == KeyEvent.KEYCODE_X
                || code == KeyEvent.KEYCODE_BUTTON_X
                || code == KeyEvent.KEYCODE_BUTTON_R2;
        if (!boostKey) return false;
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

    private void updateBoost() {
        if (phase != Phase.PLAYING) {
            board.setBoost(false);
            return;
        }
        board.setBoost(keyBoost);
    }

    private void setDriveDirection(MazeBoard.Direction direction, boolean down) {
        switch (direction) {
            case UP: keyUp = down; break;
            case DOWN: keyDown = down; break;
            case LEFT: keyLeft = down; break;
            case RIGHT: keyRight = down; break;
            default: break;
        }
        applyDriveInput();
    }

    private void applyDriveInput() {
        if (phase != Phase.PLAYING) return;
        int throttle = 0;
        if (keyUp || stickUp || triggerThrottle) throttle = 1;
        if (keyDown || stickDown || triggerBrake) throttle = -1;
        board.setThrottle(throttle);
        float steer = 0f;
        if (keyLeft) steer -= 1f;
        if (keyRight) steer += 1f;
        if (steer == 0f) steer = stickSteer;
        board.setSteer(steer);
        board.setBoost(keyBoost);
    }

    private void handleMenuDirection(MazeBoard.Direction direction) {
        if (phase == Phase.TITLE) {
            int step = direction == MazeBoard.Direction.LEFT ? -1
                    : direction == MazeBoard.Direction.RIGHT ? 1 : 0;
            if (step != 0) {
                selectedLevel = (selectedLevel + step + BearRacerBoard.LEVEL_COUNT)
                        % BearRacerBoard.LEVEL_COUNT;
                sounds.playMove();
                view.fxTitleSelection();
            }
            return;
        }
        if (phase == Phase.RESULT) {
            if (SystemClock.uptimeMillis() - resultShownAt < 300) return;
            if (clearConfirm) {
                if (direction == MazeBoard.Direction.LEFT) clearChoice = 0;
                else if (direction == MazeBoard.Direction.RIGHT) clearChoice = 1;
            } else {
                int step = direction == MazeBoard.Direction.UP ? -1 : 1;
                int count = actionCount();
                selectedAction = (selectedAction + step + count) % count;
                sounds.playMove();
            }
        }
    }

    private void handleConfirm(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                confirmHeld = true;
                confirmCode = code;
                confirmDevice = event.getDeviceId();
                confirmDown = event.getDownTime();
                confirmPhase = phase;
            }
            return;
        }
        if (event.getAction() != KeyEvent.ACTION_UP) return;
        boolean same = confirmHeld && confirmCode == code
                && confirmDevice == event.getDeviceId() && confirmDown == event.getDownTime();
        confirmHeld = false;
        if (!same || event.isCanceled() || confirmPhase != phase) return;
        if (phase == Phase.TITLE) {
            if (progress.isUnlocked(selectedLevel)) {
                startLevel(selectedLevel);
            } else {
                sounds.play(BearRacerSounds.Cue.MOVE);
            }
        } else if (phase == Phase.PLAYING) {
            sounds.play(BearRacerSounds.Cue.HORN);
            view.fxHorn();
        } else if (phase == Phase.RESULT) {
            if (SystemClock.uptimeMillis() - resultShownAt < 700) return;
            activateResult();
        }
    }

    private int actionCount() {
        if (phase != Phase.RESULT) return 0;
        int count = 2;
        if (resultCompleted && selectedLevel < BearRacerBoard.LEVEL_COUNT - 1) count++;
        boolean hasRanking = !ranking.isEmpty();
        if (hasRanking && !resultRowCleared) count++;
        return count;
    }

    private void activateResult() {
        if (clearConfirm) {
            if (clearChoice == 1) clearScores();
            else {
                clearConfirm = false;
                clearChoice = 0;
            }
            return;
        }
        boolean hasNext = resultCompleted
                && selectedLevel < BearRacerBoard.LEVEL_COUNT - 1;
        int action = selectedAction;
        if (action == 0) {
            if (hasNext) {
                startLevel(selectedLevel + 1);
            } else {
                startLevel(selectedLevel);
            }
        } else if (action == 1) {
            if (hasNext) {
                startLevel(selectedLevel);
            } else {
                leave();
            }
        } else if (action == 2) {
            if (hasNext) {
                leave();
            } else if (!ranking.isEmpty() && !resultRowCleared) {
                clearConfirm = true;
                clearChoice = 0;
            }
        } else if (action == 3) {
            if (!ranking.isEmpty() && !resultRowCleared) {
                clearConfirm = true;
                clearChoice = 0;
            }
        }
    }

    private void leave() {
        pause();
        if (exitHandler != null) exitHandler.run();
    }

    // --- run flow --------------------------------------------------------

    private void startLevel(int level) {
        if (!progress.isUnlocked(level)) return;
        clearInput();
        selectedLevel = level;
        progress.remember(level);
        runId = UUID.randomUUID().toString();
        recorded = false;
        stored = false;
        newBest = false;
        currentEntry = null;
        currentRank = -1;
        clearConfirm = false;
        clearChoice = 0;
        resultRowCleared = false;
        resultCompleted = false;
        selectedAction = 0;
        resultAge = 0f;
        intro = 1.25f;
        phase = Phase.PLAYING;
        board.start(level);
        refreshRanking();
        lastBoosting = false;
        sounds.duckMusic(false);
        sounds.play(BearRacerSounds.Cue.SELECT);
        view.resetEffects();
        view.requestFocus();
    }

    private void recordRun() {
        if (recorded || runId == null) return;
        currentEntry = makeEntry();
        currentRank = scores.record(currentEntry);
        recorded = true;
        stored = scores.contains(runId);
        newBest = resultCompleted && currentRank == 1;
        refreshRanking();
    }

    private Entry makeEntry() {
        return new Entry(selectedLevel, resultCompleted, board.score(),
                Math.round(board.distance()), Math.max(1, (int) Math.ceil(board.time())),
                board.honey(), board.crashes(), System.currentTimeMillis(),
                runId == null ? "" : runId);
    }

    private void refreshRanking() {
        List<Entry> all = scores.read();
        for (int level = 0; level < BearRacerBoard.LEVEL_COUNT; level++) {
            Entry best = null;
            for (Entry entry : all) {
                if (entry.level == level) {
                    best = entry;
                    break;
                }
            }
            bestScoreCache[level] = best == null ? -1 : best.score;
            bestSecondsCache[level] = best == null ? -1 : best.seconds;
        }
        ranking.clear();
        for (Entry entry : all) {
            if (entry.level == selectedLevel) ranking.add(entry);
        }
    }

    private void clearScores() {
        scores.clear();
        ranking.clear();
        currentEntry = null;
        currentRank = -1;
        stored = false;
        newBest = false;
        resultRowCleared = true;
        clearConfirm = false;
        clearChoice = 0;
        selectedAction = 0;
        refreshRanking();
    }

    private void clearInput() {
        keyUp = keyDown = keyLeft = keyRight = false;
        stickUp = stickDown = false;
        stickSteer = 0f;
        triggerThrottle = triggerBrake = false;
        keyBoost = false;
        confirmHeld = false;
        lastBoosting = false;
        board.clearInput();
    }

    private static float deadZone(float value) {
        if (Math.abs(value) < .16f) return 0f;
        float sign = value < 0f ? -1f : 1f;
        return sign * Math.min(1f, (Math.abs(value) - .16f) / .84f);
    }

    // --- per-frame -------------------------------------------------------

    void update(float dt) {
        if (!active) return;
        titleClock += dt;
        if (phase == Phase.TITLE) return;
        if (phase == Phase.PLAYING) {
            if (intro > 0f) {
                intro = Math.max(0f, intro - dt);
            } else {
                board.update(dt);
            }
            boolean boosting = board.boosting();
            if (boosting != lastBoosting) {
                if (boosting) sounds.play(BearRacerSounds.Cue.BOOST);
                lastBoosting = boosting;
            }
        } else {
            resultAge += dt;
        }
    }

    // --- board listener --------------------------------------------------

    @Override public void onHoney(int points, int combo) {
        sounds.playHoney(combo);
        view.fxHoney(points, combo);
    }

    @Override public void onCrash(int heartsLeft) {
        sounds.play(BearRacerSounds.Cue.CRASH);
        view.fxCrash(heartsLeft);
    }

    @Override public void onCheckpoint(int index) {
        sounds.play(BearRacerSounds.Cue.CHECKPOINT);
        view.fxCheckpoint(index);
    }

    @Override public void onZone(BearRacerBoard.Zone zone, boolean entered) {
        if (zone == BearRacerBoard.Zone.TUNNEL && entered) {
            sounds.play(BearRacerSounds.Cue.TUNNEL);
        }
        view.fxZone(zone, entered);
    }

    @Override public void onFinish() {
        resultCompleted = true;
        sounds.play(BearRacerSounds.Cue.CLEAR);
        sounds.duckMusic(true);
        progress.complete(selectedLevel);
        recordRun();
        phase = Phase.RESULT;
        resultAge = 0f;
        resultShownAt = SystemClock.uptimeMillis();
        selectedAction = 0;
        clearConfirm = false;
        clearChoice = 0;
        clearInput();
        refreshRanking();
        view.fxFinish();
    }

    @Override public void onFailed() {
        resultCompleted = false;
        sounds.play(BearRacerSounds.Cue.FAIL);
        sounds.duckMusic(true);
        recordRun();
        phase = Phase.RESULT;
        resultAge = 0f;
        resultShownAt = SystemClock.uptimeMillis();
        selectedAction = 0;
        clearConfirm = false;
        clearChoice = 0;
        clearInput();
        refreshRanking();
        view.fxFail();
    }

    // --- renderer host ---------------------------------------------------

    @Override public String text(int id) { return ui.context.getString(id); }

    @Override public String text(int id, Object... args) {
        return ui.context.getString(id, args);
    }

    @Override public BearRacerBoard board() { return board; }
    @Override public int phase() {
        return phase == Phase.TITLE ? 0 : phase == Phase.PLAYING ? 1 : 2;
    }
    @Override public int selectedLevel() { return selectedLevel; }
    @Override public boolean levelUnlocked(int level) { return progress.isUnlocked(level); }
    @Override public int unlockedLevels() { return progress.unlocked(); }
    @Override public boolean levelCleared(int level) { return progress.cleared(level); }
    @Override public int bestScore(int level) {
        return level >= 0 && level < bestScoreCache.length ? bestScoreCache[level] : -1;
    }
    @Override public int bestSeconds(int level) {
        return level >= 0 && level < bestSecondsCache.length ? bestSecondsCache[level] : -1;
    }
    @Override public List<Entry> ranking() { return ranking; }
    @Override public Entry currentEntry() { return currentEntry; }
    @Override public int currentRank() { return currentRank; }
    @Override public int selectedAction() { return selectedAction; }
    @Override public boolean newBest() { return newBest; }
    @Override public boolean stored() { return stored; }
    @Override public boolean clearConfirm() { return clearConfirm; }
    @Override public int clearChoice() { return clearChoice; }
    @Override public boolean resultRowCleared() { return resultRowCleared; }
    @Override public boolean resultCompleted() { return resultCompleted; }
    @Override public int resultLevel() { return selectedLevel; }
    @Override public boolean campaignComplete() { return progress.allCleared(); }
    @Override public float intro() { return intro; }
    @Override public float resultAge() { return resultAge; }
    @Override public float titleClock() { return titleClock; }
    @Override public String levelName(int level) {
        return text(TITLES[Math.max(0, Math.min(TITLES.length - 1, level))]);
    }
    @Override public String levelSubtitle(int level) {
        return text(SUBTITLES[Math.max(0, Math.min(SUBTITLES.length - 1, level))]);
    }
    @Override public String levelEnglish(int level) {
        return text(ENGLISH[Math.max(0, Math.min(ENGLISH.length - 1, level))]);
    }
    @Override public String formatSeconds(int seconds) {
        int safe = Math.max(0, seconds);
        return String.format(Locale.ROOT, "%d:%02d", safe / 60, safe % 60);
    }
}
