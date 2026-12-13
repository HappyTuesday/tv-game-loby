package tv.gamelobby.android;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.hardware.input.InputManager;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import tv.gamelobby.android.PuzzleRecords.Entry;

/** Scene selection, level progression and the swap-style jigsaw game. */
final class PuzzleGame implements GameSession, PuzzleRenderer.Host {
    private enum Stage { HOME, LEVELS, LOADING, PLAYING, REFERENCE, RESULT, CLEAR_CONFIRM, ERROR }

    private final TvUi ui;
    private final PuzzleRecords records;
    private final PuzzleSounds sounds = new PuzzleSounds();
    private final FrameLayout root;
    private final Map<String, Bitmap> thumbs = new HashMap<>();

    private Stage stage;
    private PuzzleCatalog.Scene scene;
    private int levelIndex;
    private int difficultyOrdinal;
    private PuzzleBoard board;
    private PuzzleView puzzleView;
    private View overlay;
    private String focusTag;
    private String defaultResultFocusTag;
    private String firstLevelFocusTag;
    private View firstLevelCard;
    private View firstOpenCard;
    private Runnable exitHandler;

    private long elapsed;
    private long completedAt;
    private long startedAt;
    private boolean timerRunning;
    private String runId;
    private Entry currentEntry;
    private int currentRank = -1;
    private boolean recorded, stored, newBest, resultCleared, unlockedNext;
    private boolean active;
    private volatile boolean disposed;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final InputManager inputManager;
    private final InputManager.InputDeviceListener deviceListener =
            new InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int deviceId) { }

                @Override public void onInputDeviceChanged(int deviceId) { }

                @Override public void onInputDeviceRemoved(int deviceId) {
                    clearInput();
                }
            };
    private Runnable resultRunnable;
    private volatile int loadGeneration;
    private Button[] difficultyButtons = new Button[0];
    private Button startButton;
    private final View[] sceneCards = new View[PuzzleCatalog.SCENES.length];

    private boolean confirmHeld;
    private int confirmCode, confirmDevice;
    private long confirmDown;
    private long lastDpadKey;
    private int stickX, stickY;
    private final Runnable stickRepeat = this::repeatStick;
    private final Runnable referenceHold = this::openReference;

    PuzzleGame(TvUi ui, Bundle state) {
        this.ui = ui;
        records = new PuzzleRecords(ui.context);
        inputManager = (InputManager) ui.context.getSystemService(Context.INPUT_SERVICE);
        if (inputManager != null) inputManager.registerInputDeviceListener(deviceListener, mainHandler);
        scene = PuzzleCatalog.PAW_PATROL;
        difficultyOrdinal = records.difficulty();
        root = new FrameLayout(ui.context);
        root.setBackground(pageBackground());
        root.setFocusable(false);
        if (state == null) {
            showHome();
        } else {
            restore(state);
        }
    }

    @Override public View view() { return root; }

    @Override public void setExitHandler(Runnable handler) {
        exitHandler = handler;
    }

    @Override public void resume() {
        if (active) return;
        active = true;
        boolean ducked = stage == Stage.RESULT || stage == Stage.CLEAR_CONFIRM;
        sounds.open(ui.context, ducked);
        sounds.resume();
        sounds.duckMusic(ducked);
        if (stage == Stage.PLAYING && board != null && puzzleView != null) {
            if (board.solved) {
                showResult();
            } else {
                startTimer();
                puzzleView.start();
            }
        }
        requestFocus(focusTag);
    }

    @Override public void pause() {
        if (!active) return;
        if (stage == Stage.REFERENCE) closeReference(false);
        active = false;
        stopTimer();
        clearInput();
        if (resultRunnable != null) {
            root.removeCallbacks(resultRunnable);
            resultRunnable = null;
        }
        if (puzzleView != null) puzzleView.stop();
        sounds.pause();
    }

    @Override public void dispose() {
        disposed = true;
        loadGeneration++;
        if (inputManager != null) inputManager.unregisterInputDeviceListener(deviceListener);
        if (active) pause();
        releasePuzzle();
        sounds.close();
        for (Bitmap bitmap : thumbs.values()) PuzzleArt.recycle(bitmap);
        thumbs.clear();
        root.removeAllViews();
    }

    @Override public Bundle saveState() {
        Bundle state = new Bundle();
        state.putString("stage", stage == Stage.REFERENCE ? Stage.PLAYING.name() : stage.name());
        state.putString("scene", scene.id);
        state.putInt("level", levelIndex);
        state.putInt("difficulty", difficultyOrdinal);
        if (board != null) state.putString("board", board.encode());
        state.putLong("elapsed", elapsed);
        state.putLong("completedAt", completedAt);
        state.putString("runId", runId);
        state.putBoolean("recorded", recorded);
        state.putBoolean("stored", stored);
        state.putBoolean("newBest", newBest);
        state.putBoolean("resultCleared", resultCleared);
        state.putBoolean("unlockedNext", unlockedNext);
        state.putInt("currentRank", currentRank);
        state.putString("focusTag", focusTag);
        return state;
    }

    private void restore(Bundle state) {
        try {
            stage = Stage.valueOf(state.getString("stage", Stage.HOME.name()));
        } catch (RuntimeException ignored) {
            stage = Stage.HOME;
        }
        scene = PuzzleCatalog.byId(state.getString("scene", ""));
        levelIndex = Math.max(0, Math.min(scene.levels.length - 1, state.getInt("level", 0)));
        difficultyOrdinal = Math.max(0, Math.min(
                PuzzleCatalog.Difficulty.values().length - 1,
                state.getInt("difficulty", records.difficulty())));
        elapsed = Math.max(0, state.getLong("elapsed", 0));
        completedAt = state.getLong("completedAt", 0);
        runId = state.getString("runId");
        recorded = state.getBoolean("recorded", false);
        stored = state.getBoolean("stored", false);
        newBest = state.getBoolean("newBest", false);
        resultCleared = state.getBoolean("resultCleared", false);
        unlockedNext = state.getBoolean("unlockedNext", false);
        currentRank = state.getInt("currentRank", -1);
        focusTag = state.getString("focusTag");

        String boardState = state.getString("board");
        if (stage == Stage.PLAYING || stage == Stage.RESULT || stage == Stage.CLEAR_CONFIRM) {
            PuzzleCatalog.Difficulty difficulty = difficulty();
            board = new PuzzleBoard(difficulty.cols, difficulty.rows, 1);
            if (boardState == null || !board.restore(boardState)) {
                board = null;
            }
        }

        switch (stage) {
            case PLAYING:
                if (board == null) {
                    showLevels(focusTag);
                } else if (board.solved) {
                    restoreResultBackground();
                    ensureRecorded();
                    showResult();
                } else {
                    showRestoredPuzzle();
                }
                break;
            case RESULT:
                if (board == null) {
                    showHome();
                } else {
                    restoreResultBackground();
                    ensureRecorded();
                    showResult();
                }
                break;
            case CLEAR_CONFIRM:
                if (board == null) {
                    showHome();
                } else {
                    restoreResultBackground();
                    ensureRecorded();
                    showClearConfirm();
                }
                break;
            case LOADING:
                startLevel(scene, levelIndex);
                break;
            case LEVELS:
                showLevels(focusTag);
                break;
            case ERROR:
                showError();
                break;
            case HOME:
            default:
                showHome();
                break;
        }
    }

    // --- Screens -----------------------------------------------------------

    private void showHome() {
        releasePuzzle();
        clearInput();
        if (active) sounds.duckMusic(false);
        stage = Stage.HOME;
        root.setBackground(pageBackground());
        root.removeAllViews();
        overlay = null;
        if (focusTag == null || !focusTag.startsWith("home-")) {
            focusTag = "home-scene-" + scene.index();
        }
        root.addView(buildHome(), new FrameLayout.LayoutParams(-1, -1));
        if (active) requestFocus(focusTag);
    }

    private void showLevels(String requestedFocus) {
        releasePuzzle();
        clearInput();
        if (active) sounds.duckMusic(false);
        stage = Stage.LEVELS;
        root.setBackground(pageBackground());
        root.removeAllViews();
        overlay = null;
        View page = buildLevels();
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        if (requestedFocus != null && requestedFocus.startsWith("level-")
                && root.findViewWithTag(requestedFocus) != null) {
            focusTag = requestedFocus;
        } else if ("levels-difficulty".equals(requestedFocus)) {
            focusTag = requestedFocus;
        } else {
            focusTag = firstLevelFocusTag;
        }
        if (active) requestFocus(focusTag);
    }

    private void startLevel(PuzzleCatalog.Scene selected, int index) {
        releasePuzzle();
        if (active) sounds.duckMusic(false);
        clearInput();
        scene = selected;
        levelIndex = Math.max(0, Math.min(selected.levels.length - 1, index));
        board = null;
        overlay = null;
        stage = Stage.LOADING;
        elapsed = 0;
        completedAt = 0;
        startedAt = 0;
        timerRunning = false;
        runId = null;
        currentEntry = null;
        currentRank = -1;
        recorded = false;
        stored = false;
        newBest = false;
        resultCleared = false;
        unlockedNext = false;
        focusTag = "puzzle";
        root.setBackground(pageBackground());
        root.removeAllViews();
        root.addView(buildLoading(), new FrameLayout.LayoutParams(-1, -1));
        final int generation = ++loadGeneration;
        final String asset = level().asset;
        final int targetWidth = targetImageWidth();
        new Thread(() -> {
            if (disposed || generation != loadGeneration) return;
            Bitmap image = PuzzleArt.decodeImage(ui.context, asset, targetWidth);
            mainHandler.post(() -> finishLoad(generation, image));
        }, "puzzle-decode").start();
    }

    private void finishLoad(int generation, Bitmap image) {
        if (disposed || generation != loadGeneration || stage != Stage.LOADING) {
            PuzzleArt.recycle(image);
            return;
        }
        if (image == null) {
            showError();
            return;
        }
        PuzzleCatalog.Difficulty difficulty = difficulty();
        board = new PuzzleBoard(difficulty.cols, difficulty.rows, System.nanoTime());
        runId = UUID.randomUUID().toString();
        elapsed = 0;
        completedAt = 0;
        recorded = false;
        stored = false;
        newBest = false;
        resultCleared = false;
        unlockedNext = false;
        currentEntry = null;
        currentRank = -1;
        puzzleView = new PuzzleView(ui.context, this, image);
        puzzleView.setTag("puzzle");
        puzzleView.setOnFocusChangeListener((view, focused) -> {
            if (focused) focusTag = "puzzle";
        });
        puzzleView.setOnKeyListener(this::onAuxKey);
        root.removeAllViews();
        root.addView(puzzleView, new FrameLayout.LayoutParams(-1, -1));
        stage = Stage.PLAYING;
        if (active) {
            sounds.play(PuzzleSounds.Cue.START);
            startTimer();
            puzzleView.start();
            puzzleView.requestFocus();
        } else {
            puzzleView.drawOnce();
        }
    }

    private void showRestoredPuzzle() {
        Bitmap image = PuzzleArt.decodeImage(ui.context, level().asset, targetImageWidth());
        if (image == null || board == null) {
            showError();
            return;
        }
        stage = Stage.PLAYING;
        puzzleView = new PuzzleView(ui.context, this, image);
        puzzleView.setTag("puzzle");
        puzzleView.setOnFocusChangeListener((view, focused) -> {
            if (focused) focusTag = "puzzle";
        });
        puzzleView.setOnKeyListener(this::onAuxKey);
        root.setBackground(pageBackground());
        root.removeAllViews();
        root.addView(puzzleView, new FrameLayout.LayoutParams(-1, -1));
        if (active) {
            startTimer();
            puzzleView.start();
            puzzleView.requestFocus();
        } else {
            puzzleView.drawOnce();
        }
    }

    private void restoreResultBackground() {
        if (board == null || puzzleView != null) return;
        Bitmap image = PuzzleArt.decodeImage(ui.context, level().asset, targetImageWidth());
        if (image == null) return;
        puzzleView = new PuzzleView(ui.context, this, image);
        puzzleView.setTag("puzzle");
        puzzleView.setFocusable(false);
        root.removeAllViews();
        root.addView(puzzleView, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showResult() {
        if (board == null) {
            showHome();
            return;
        }
        if (resultRunnable != null) {
            root.removeCallbacks(resultRunnable);
            resultRunnable = null;
        }
        stage = Stage.RESULT;
        clearInput();
        ensureRecorded();
        if (puzzleView != null) {
            puzzleView.stop();
            puzzleView.setFocusable(false);
            puzzleView.drawOnce();
        }
        sounds.duckMusic(true);
        root.setBackground(pageBackground());
        showOverlay(buildResult());
        if (unlockedNext && !resultCleared) {
            sounds.play(PuzzleSounds.Cue.UNLOCK);
            unlockedNext = false;
        }
        if (focusTag == null || !focusTag.startsWith("result-")
                || root.findViewWithTag(focusTag) == null) {
            focusTag = defaultResultFocusTag;
        }
        if (active) requestFocus(focusTag);
    }

    private void showClearConfirm() {
        stage = Stage.CLEAR_CONFIRM;
        sounds.duckMusic(true);
        showOverlay(buildClearConfirm());
        focusTag = "clear-cancel";
        if (active) requestFocus(focusTag);
    }

    private void showError() {
        releasePuzzle();
        stage = Stage.ERROR;
        root.setBackground(pageBackground());
        root.removeAllViews();
        overlay = null;
        root.addView(buildError(), new FrameLayout.LayoutParams(-1, -1));
        focusTag = "error-lobby";
        if (active) requestFocus(focusTag);
    }

    private void showOverlay(View next) {
        if (overlay != null) root.removeView(overlay);
        overlay = next;
        root.addView(next, new FrameLayout.LayoutParams(-1, -1));
    }

    private void releasePuzzle() {
        if (puzzleView != null) {
            root.removeView(puzzleView);
            puzzleView.release();
            puzzleView = null;
        }
    }

    // --- Completion and records --------------------------------------------

    private void completeLevel() {
        stopTimer();
        clearInput();
        int before = records.unlocked(scene.id, scene.levels.length);
        records.complete(scene.id, levelIndex + 1, scene.levels.length);
        unlockedNext = records.unlocked(scene.id, scene.levels.length) > before;
        ensureRecorded();
        sounds.play(PuzzleSounds.Cue.COMPLETE);
        sounds.duckMusic(true);
        if (puzzleView != null) puzzleView.beginCelebration();
        resultRunnable = this::showResult;
        root.postDelayed(resultRunnable, 1350);
    }

    private void ensureRecorded() {
        if (board == null) return;
        records.complete(scene.id, levelIndex + 1, scene.levels.length);
        if (resultCleared) {
            currentEntry = null;
            currentRank = -1;
            stored = false;
            return;
        }
        if (runId == null) runId = UUID.randomUUID().toString();
        if (!recorded) {
            if (completedAt == 0) completedAt = System.currentTimeMillis();
            currentEntry = new Entry(Math.max(0, elapsed), completedAt, runId);
            currentRank = records.record(scene.id, levelIndex + 1, difficultyOrdinal, currentEntry);
            recorded = true;
            stored = currentRank <= PuzzleRecords.KEEP;
            newBest = currentRank == 1;
        } else {
            if (currentEntry == null) {
                List<Entry> ranking = records.ranking(scene.id, levelIndex + 1, difficultyOrdinal);
                for (int i = 0; i < ranking.size(); i++) {
                    Entry row = ranking.get(i);
                    if (row.runId.equals(runId)) {
                        currentEntry = row;
                        currentRank = i + 1;
                        break;
                    }
                }
            }
            if (currentEntry == null && runId != null && !runId.isEmpty()) {
                if (completedAt == 0) completedAt = System.currentTimeMillis();
                currentEntry = new Entry(Math.max(0, elapsed), completedAt, runId);
            }
            if (!stored) {
                stored = records.contains(scene.id, levelIndex + 1, difficultyOrdinal, runId);
            }
        }
    }

    private void clearScoresNow() {
        records.clearScores();
        resultCleared = true;
        currentEntry = null;
        currentRank = -1;
        recorded = true;
        stored = false;
        newBest = false;
        sounds.play(PuzzleSounds.Cue.SELECT);
        showResult();
    }

    // --- Timer and input ---------------------------------------------------

    private void startTimer() {
        if (timerRunning) return;
        startedAt = SystemClock.elapsedRealtime() - elapsed;
        timerRunning = true;
    }

    private void stopTimer() {
        if (!timerRunning) return;
        elapsed = Math.max(0, SystemClock.elapsedRealtime() - startedAt);
        timerRunning = false;
    }

    private void clearInput() {
        confirmHeld = false;
        stickX = stickY = 0;
        root.removeCallbacks(stickRepeat);
        root.removeCallbacks(referenceHold);
        // The board keeps its selection; only held-key state is transient.
    }

    @Override public boolean onKeyEvent(KeyEvent event) {
        if (stage != Stage.PLAYING || puzzleView == null || board == null) return false;
        int code = event.getKeyCode();
        if (RemoteDiagnostics.isConfirm(code)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    confirmHeld = true;
                    confirmCode = code;
                    confirmDevice = event.getDeviceId();
                    confirmDown = event.getDownTime();
                    if (!board.solved) root.postDelayed(referenceHold, 700);
                }
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                root.removeCallbacks(referenceHold);
                boolean same = confirmHeld && confirmCode == code
                        && confirmDevice == event.getDeviceId()
                        && confirmDown == event.getDownTime();
                confirmHeld = false;
                if (same && !event.isCanceled() && stage == Stage.PLAYING && !board.solved) {
                    activatePiece();
                }
            }
            return true;
        }
        MazeBoard.Direction direction = RemoteDiagnostics.direction(code);
        if (direction == null) return false;
        lastDpadKey = SystemClock.uptimeMillis();
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            stickX = stickY = 0;
            root.removeCallbacks(stickRepeat);
            root.removeCallbacks(referenceHold);
            moveCursor(direction);
        }
        return true;
    }

    @Override public boolean onMotionEvent(MotionEvent event) {
        if (stage != Stage.PLAYING || board == null) return false;
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE
                || !(event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.isFromSource(InputDevice.SOURCE_GAMEPAD))) {
            return false;
        }
        float x = event.getAxisValue(MotionEvent.AXIS_X);
        float y = event.getAxisValue(MotionEvent.AXIS_Y);
        if (SystemClock.uptimeMillis() - lastDpadKey > 220) {
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            if (Math.abs(hatX) > .55f) x = hatX;
            if (Math.abs(hatY) > .55f) y = hatY;
        }
        int dx = Math.abs(x) > Math.abs(y) && Math.abs(x) > .55f ? (x > 0 ? 1 : -1) : 0;
        int dy = Math.abs(y) >= Math.abs(x) && Math.abs(y) > .55f ? (y > 0 ? 1 : -1) : 0;
        if (dx != stickX || dy != stickY) {
            stickX = dx;
            stickY = dy;
            root.removeCallbacks(stickRepeat);
            root.removeCallbacks(referenceHold);
            if (dx != 0 || dy != 0) {
                moveCursor(dx, dy);
                root.postDelayed(stickRepeat, 280);
            }
        }
        return true;
    }

    private void repeatStick() {
        if (stage != Stage.PLAYING || board == null || board.solved
                || (stickX == 0 && stickY == 0)) {
            return;
        }
        if (!moveCursor(stickX, stickY)) return;
        root.postDelayed(stickRepeat, 180);
    }

    private void moveCursor(MazeBoard.Direction direction) {
        int dx = direction == MazeBoard.Direction.LEFT ? -1
                : direction == MazeBoard.Direction.RIGHT ? 1 : 0;
        int dy = direction == MazeBoard.Direction.UP ? -1
                : direction == MazeBoard.Direction.DOWN ? 1 : 0;
        moveCursor(dx, dy);
    }

    private boolean moveCursor(int dx, int dy) {
        if (board == null || board.solved) return false;
        if (board.moveCursor(dx, dy)) {
            sounds.playMove();
            if (puzzleView != null) puzzleView.setContentDescription(puzzleView.describe());
            return true;
        }
        return false;
    }

    private void activatePiece() {
        int a = board.selected;
        int b = board.cursor;
        PuzzleBoard.Action action = board.activate();
        if (action == PuzzleBoard.Action.SELECT) {
            sounds.play(PuzzleSounds.Cue.SELECT);
        } else if (action == PuzzleBoard.Action.DESELECT) {
            sounds.play(PuzzleSounds.Cue.SELECT);
        } else if (action == PuzzleBoard.Action.SWAP || action == PuzzleBoard.Action.PLACE
                || action == PuzzleBoard.Action.SOLVED) {
            if (puzzleView != null) puzzleView.beginSwap(a, b);
            sounds.play(action == PuzzleBoard.Action.PLACE || action == PuzzleBoard.Action.SOLVED
                    ? PuzzleSounds.Cue.PLACE : PuzzleSounds.Cue.SWAP);
            if (action == PuzzleBoard.Action.SOLVED) {
                confirmHeld = false;
                completeLevel();
            }
        }
        if (puzzleView != null) puzzleView.setContentDescription(puzzleView.describe());
    }

    private boolean onAuxKey(View view, int code, KeyEvent event) {
        if (!isReferenceKey(code)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                && stage == Stage.PLAYING) {
            showReference();
        }
        return true;
    }

    private static boolean isReferenceKey(int code) {
        return code == KeyEvent.KEYCODE_X || code == KeyEvent.KEYCODE_BUTTON_X;
    }

    private void openReference() {
        if (stage == Stage.PLAYING && board != null && !board.solved && puzzleView != null) {
            showReference();
        }
    }

    private void showReference() {
        if (stage != Stage.PLAYING || puzzleView == null || board == null || board.solved) return;
        Bitmap image = puzzleView.referenceBitmap();
        if (image == null || image.isRecycled()) return;
        stage = Stage.REFERENCE;
        clearInput();
        stopTimer();
        puzzleView.stop();
        puzzleView.setFocusable(false);
        showOverlay(buildReference(image));
        focusTag = "reference-close";
        if (active) requestFocus(focusTag);
    }

    private void closeReference(boolean resumeTimer) {
        if (stage != Stage.REFERENCE) return;
        if (overlay != null) {
            root.removeView(overlay);
            overlay = null;
        }
        stage = Stage.PLAYING;
        focusTag = "puzzle";
        if (puzzleView != null) {
            puzzleView.setFocusable(true);
            if (active && resumeTimer) {
                startTimer();
                puzzleView.start();
                puzzleView.requestFocus();
            } else {
                puzzleView.drawOnce();
            }
        }
    }

    private View buildReference(Bitmap image) {
        FrameLayout overlay = new FrameLayout(ui.context);
        overlay.setBackgroundColor(0xee000000);
        overlay.setFocusable(false);

        ImageView picture = new ImageView(ui.context);
        picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        picture.setImageBitmap(image);
        picture.setFocusable(false);
        picture.setPadding(ui.dp(38), ui.dp(58), ui.dp(38), ui.dp(98));
        overlay.addView(picture, new FrameLayout.LayoutParams(-1, -1));

        TextView title = ui.text(text(R.string.puzzle_reference_title) + " · "
                + text(level().title), 24, TvUi.TEXT, true);
        title.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        titleParams.topMargin = ui.dp(16);
        overlay.addView(title, titleParams);

        Button close = ui.button(R.string.puzzle_reference_close, 17, true,
                () -> closeReference(true));
        setFocusTag(close, "reference-close");
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(ui.dp(230), ui.dp(44),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        closeParams.bottomMargin = ui.dp(24);
        overlay.addView(close, closeParams);
        TextView hint = ui.text(text(R.string.puzzle_reference_hint), 13, TvUi.MUTED, false);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-1, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hintParams.bottomMargin = ui.dp(74);
        overlay.addView(hint, hintParams);
        return overlay;
    }

    // --- Host --------------------------------------------------------------

    @Override public PuzzleBoard board() { return board; }
    @Override public PuzzleCatalog.Scene scene() { return scene; }
    @Override public PuzzleCatalog.Level level() { return scene.levels[levelIndex]; }
    @Override public int levelNumber() { return levelIndex + 1; }
    @Override public PuzzleCatalog.Difficulty difficulty() {
        return PuzzleCatalog.difficulty(difficultyOrdinal);
    }
    @Override public long elapsedMs() { return timerRunning
            ? Math.max(0, SystemClock.elapsedRealtime() - startedAt) : elapsed; }
    @Override public String text(int id) { return ui.context.getString(id); }
    @Override public String text(int id, Object... args) { return ui.context.getString(id, args); }

    // --- Home --------------------------------------------------------------

    private View buildHome() {
        LinearLayout page = ui.column();
        ui.inset(page, 24, 18);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = ui.column();
        ui.line(heading, text(R.string.puzzle_title), 33, TvUi.TEXT, true, 0);
        ui.line(heading, text(R.string.puzzle_subtitle), 16, TvUi.MUTED, false, 0);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView hint = ui.text(text(R.string.puzzle_home_hint), 14, TvUi.MUTED, false);
        hint.setGravity(Gravity.END);
        header.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout cards = ui.row();
        cards.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cardsParams = new LinearLayout.LayoutParams(-1, 0, 1);
        cardsParams.topMargin = ui.dp(12);
        cardsParams.bottomMargin = ui.dp(10);
        page.addView(cards, cardsParams);
        for (int i = 0; i < PuzzleCatalog.SCENES.length; i++) {
            PuzzleCatalog.Scene entry = PuzzleCatalog.SCENES[i];
            View card = buildSceneCard(entry, i);
            sceneCards[i] = card;
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) cardParams.setMarginStart(ui.dp(14));
            cards.addView(card, cardParams);
        }

        LinearLayout difficultyRow = ui.row();
        difficultyRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = ui.text(text(R.string.puzzle_difficulty_global), 16, TvUi.TEXT, true);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(ui.dp(112), -2);
        difficultyRow.addView(label, labelParams);
        difficultyButtons = new Button[PuzzleCatalog.Difficulty.values().length];
        for (int i = 0; i < difficultyButtons.length; i++) {
            PuzzleCatalog.Difficulty difficulty = PuzzleCatalog.difficulty(i);
            final int ordinal = i;
            Button button = ui.button(0, 15, false, () -> setDifficulty(ordinal));
            styleDifficulty(button, i == difficultyOrdinal, difficulty);
            setFocusTag(button, "home-difficulty-" + i);
            difficultyButtons[i] = button;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ui.dp(62), 1);
            params.setMarginStart(ui.dp(6));
            difficultyRow.addView(button, params);
        }
        page.addView(difficultyRow, new LinearLayout.LayoutParams(-1, -2));

        startButton = ui.button(R.string.puzzle_start, 18, true,
                () -> showLevels(null));
        Button start = startButton;
        setFocusTag(start, "home-start");
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(ui.dp(190), ui.dp(45));
        startParams.topMargin = ui.dp(10);
        startParams.bottomMargin = ui.dp(8);
        page.addView(start, startParams);


        for (int i = 0; i < PuzzleCatalog.SCENES.length; i++) {
            View card = cards.getChildAt(i);
            card.setNextFocusLeftId(i == 0 ? card.getId() : cards.getChildAt(i - 1).getId());
            card.setNextFocusRightId(i == PuzzleCatalog.SCENES.length - 1
                    ? card.getId() : cards.getChildAt(i + 1).getId());
            card.setNextFocusDownId(difficultyButtons[difficultyOrdinal].getId());
        }
        for (int i = 0; i < difficultyButtons.length; i++) {
            Button button = difficultyButtons[i];
            button.setNextFocusLeftId(i == 0 ? button.getId()
                    : difficultyButtons[i - 1].getId());
            button.setNextFocusRightId(i == difficultyButtons.length - 1 ? button.getId()
                    : difficultyButtons[i + 1].getId());
            button.setNextFocusUpId(cards.getChildAt(i % cards.getChildCount()).getId());
            button.setNextFocusDownId(start.getId());
        }
        start.setNextFocusUpId(difficultyButtons[difficultyOrdinal].getId());
        start.setNextFocusLeftId(start.getId());
        start.setNextFocusRightId(start.getId());
        start.setNextFocusDownId(cards.getChildAt(0).getId());
        updateHomeFocusGraph();
        return page;
    }

    private View buildSceneCard(PuzzleCatalog.Scene entry, int index) {
        LinearLayout card = ui.column();
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClickable(true);
        card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        card.setBackground(focusablePanel(0xff162b46, 0xff3b557c, 18));
        ui.inset(card, 11, 10);

        ImageView cover = new ImageView(ui.context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setFocusable(false);
        cover.setBackground(ui.rounded(0xff0c1b30, 12, 0));
        cover.setClipToOutline(true);
        Bitmap bitmap = thumb(entry.levels[0].thumb);
        if (bitmap != null) cover.setImageBitmap(bitmap);
        card.addView(cover, new LinearLayout.LayoutParams(-1, 0, 1));

        View accent = new View(ui.context);
        accent.setBackground(ui.rounded(entry.accent, 2, 0));
        LinearLayout.LayoutParams accentParams = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(4));
        accentParams.topMargin = ui.dp(10);
        card.addView(accent, accentParams);

        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
        nameParams.topMargin = ui.dp(6);
        card.addView(ui.text(text(entry.title), 23, TvUi.TEXT, true), nameParams);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = ui.dp(2);
        card.addView(ui.text(text(entry.subtitle), 14, TvUi.MUTED, false), subParams);
        int unlocked = records.unlocked(entry.id, entry.levels.length);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, -2);
        progressParams.topMargin = ui.dp(6);
        card.addView(ui.text(text(R.string.puzzle_levels_progress, unlocked,
                entry.levels.length), 14, entry.accent, true), progressParams);

        card.setSelected(entry == scene);
        card.setTag("home-scene-" + index);
        card.setContentDescription(text(R.string.puzzle_scene_desc, text(entry.title),
                unlocked, entry.levels.length));
        card.setOnClickListener(view -> {
            scene = entry;
            showLevels(null);
        });
        card.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                scene = entry;
                focusTag = "home-scene-" + index;
                updateSceneSelection();
                updateHomeFocusGraph();
            }
        });
        return card;
    }

    private void updateSceneSelection() {
        for (int i = 0; i < sceneCards.length; i++) {
            if (sceneCards[i] != null) sceneCards[i].setSelected(i == scene.index());
        }
    }

    private void updateHomeFocusGraph() {
        if (difficultyButtons.length == 0 || sceneCards[scene.index()] == null) return;
        View selectedCard = sceneCards[scene.index()];
        int difficultyId = difficultyButtons[difficultyOrdinal].getId();
        for (View card : sceneCards) {
            if (card != null) card.setNextFocusDownId(difficultyId);
        }
        for (Button button : difficultyButtons) {
            if (button != null) button.setNextFocusUpId(selectedCard.getId());
        }
        if (startButton != null) startButton.setNextFocusUpId(difficultyId);
    }

    private void setDifficulty(int ordinal) {
        difficultyOrdinal = Math.max(0, Math.min(
                PuzzleCatalog.Difficulty.values().length - 1, ordinal));
        records.setDifficulty(difficultyOrdinal);
        for (int i = 0; i < difficultyButtons.length; i++) {
            styleDifficulty(difficultyButtons[i], i == difficultyOrdinal,
                    PuzzleCatalog.difficulty(i));
        }
        updateHomeFocusGraph();
    }

    private void styleDifficulty(Button button, boolean selected,
            PuzzleCatalog.Difficulty difficulty) {
        button.setText(text(R.string.puzzle_difficulty_button, text(difficulty.label),
                difficulty.cols, difficulty.rows, difficulty.pieces()));
        ui.styleButton(button, selected ? TvUi.MINT : TvUi.SURFACE,
                selected ? TvUi.BACKGROUND : TvUi.TEXT);
    }

    // --- Level select ------------------------------------------------------

    private View buildLevels() {
        LinearLayout page = ui.column();
        ui.inset(page, 24, 14);
        firstLevelFocusTag = null;
        firstLevelCard = null;
        firstOpenCard = null;

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = ui.button(R.string.puzzle_back_scenes, 15, false, this::showHome);
        setFocusTag(back, "levels-back");
        header.addView(back, new LinearLayout.LayoutParams(ui.dp(118), ui.dp(38)));
        TextView title = ui.text(text(R.string.puzzle_levels_title, text(scene.title)),
                26, TvUi.TEXT, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.setMarginStart(ui.dp(14));
        header.addView(title, titleParams);
        Button difficultyButton = ui.button(0, 15, true, this::cycleDifficulty);
        difficultyButton.setText(text(R.string.puzzle_difficulty_label,
                text(difficulty().label), difficulty().cols, difficulty().rows));
        setFocusTag(difficultyButton, "levels-difficulty");
        header.addView(difficultyButton, new LinearLayout.LayoutParams(ui.dp(214), ui.dp(38)));
        page.addView(header, new LinearLayout.LayoutParams(-1, ui.dp(48)));

        int unlocked = records.unlocked(scene.id, scene.levels.length);
        LinearLayout info = ui.row();
        info.setGravity(Gravity.CENTER_VERTICAL);
        TextView progress = ui.text(text(R.string.puzzle_levels_progress, unlocked,
                scene.levels.length), 15, TvUi.MINT, true);
        info.addView(progress, new LinearLayout.LayoutParams(0, -2, 1));
        TextView hint = ui.text(text(R.string.puzzle_levels_hint), 13, TvUi.MUTED, false);
        hint.setGravity(Gravity.END);
        info.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(-1, -2);
        infoParams.topMargin = ui.dp(8);
        infoParams.bottomMargin = ui.dp(6);
        page.addView(info, infoParams);

        LinearLayout grid = ui.column();
        grid.setGravity(Gravity.CENTER);
        page.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        int columns = 5;
        int rows = (scene.levels.length + columns - 1) / columns;
        View[][] matrix = new View[rows][columns];
        for (int row = 0; row < rows; row++) {
            LinearLayout line = ui.row();
            line.setGravity(Gravity.CENTER);
            for (int col = 0; col < columns; col++) {
                int index = row * columns + col;
                if (index < scene.levels.length) {
                    View card = buildLevelCard(index, unlocked);
                    matrix[row][col] = card;
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                    params.setMargins(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
                    line.addView(card, params);
                } else {
                    View spacer = new View(ui.context);
                    line.addView(spacer, new LinearLayout.LayoutParams(0, -1, 1));
                }
            }
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(-1, ui.dp(148));
            grid.addView(line, lineParams);
        }

        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                View card = matrix[row][col];
                if (card == null) continue;
                int id = card.getId();
                View left = col > 0 ? matrix[row][col - 1] : null;
                View right = col + 1 < columns ? matrix[row][col + 1] : null;
                View up = row > 0 ? matrix[row - 1][col] : null;
                View down = row + 1 < rows ? matrix[row + 1][col] : null;
                card.setNextFocusLeftId(left == null ? id : left.getId());
                card.setNextFocusRightId(right == null ? id : right.getId());
                card.setNextFocusUpId(up == null ? difficultyButton.getId() : up.getId());
                card.setNextFocusDownId(down == null ? id : down.getId());
            }
        }
        back.setNextFocusRightId(difficultyButton.getId());
        back.setNextFocusDownId(firstLevelCard == null ? back.getId() : firstLevelCard.getId());
        difficultyButton.setNextFocusLeftId(back.getId());
        difficultyButton.setNextFocusDownId(firstLevelCard == null
                ? difficultyButton.getId() : firstLevelCard.getId());
        if (firstLevelFocusTag == null && firstOpenCard != null) {
            firstLevelFocusTag = (String) firstOpenCard.getTag();
            firstLevelCard = firstOpenCard;
        }
        return page;
    }

    private View buildLevelCard(int index, int unlocked) {
        PuzzleCatalog.Level entry = scene.levels[index];
        boolean open = index < unlocked;
        boolean cleared = records.cleared(scene.id, index + 1);
        LinearLayout card = ui.column();
        card.setId(View.generateViewId());
        card.setFocusable(open);
        card.setClickable(open);
        card.setEnabled(open);
        card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        card.setBackground(open ? focusablePanel(0xff162b46, 0xff3b557c, 14)
                : ui.rounded(0xff101d30, 14, 0x22ffffff));
        ui.inset(card, 5, 5);

        ImageView cover = new ImageView(ui.context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setFocusable(false);
        cover.setBackground(ui.rounded(0xff0c1b30, 9, 0));
        cover.setClipToOutline(true);
        Bitmap bitmap = thumb(entry.thumb);
        if (bitmap != null) cover.setImageBitmap(bitmap);
        if (!open) cover.setAlpha(.28f);
        card.addView(cover, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
        nameParams.topMargin = ui.dp(5);
        TextView name = ui.text(text(entry.title), 15, open ? TvUi.TEXT : 0xff6b7c96, true);
        name.setSingleLine(true);
        card.addView(name, nameParams);

        String status;
        if (!open) {
            status = text(R.string.puzzle_level_locked);
        } else {
            long best = records.best(scene.id, index + 1, difficultyOrdinal);
            if (best >= 0) {
                status = text(R.string.puzzle_level_best, PuzzleRecords.format(best));
            } else if (cleared) {
                status = text(R.string.puzzle_level_cleared);
            } else {
                status = text(R.string.puzzle_level_not_played);
            }
        }
        TextView statusView = ui.text(status, 12,
                !open ? 0xff6b7c96 : cleared ? TvUi.GOLD : TvUi.MUTED, false);
        statusView.setSingleLine(true);
        card.addView(statusView, new LinearLayout.LayoutParams(-1, -2));

        String focus = "level-" + index;
        if (open && firstOpenCard == null) firstOpenCard = card;
        if (open && firstLevelFocusTag == null && !cleared) {
            firstLevelFocusTag = focus;
            firstLevelCard = card;
        }
        if (open) {
            card.setContentDescription(text(R.string.puzzle_level_desc, index + 1,
                    text(entry.title), status));
            card.setOnClickListener(view -> startLevel(scene, index));
            setFocusTag(card, focus);
        }
        return card;
    }

    private void cycleDifficulty() {
        difficultyOrdinal = (difficultyOrdinal + 1) % PuzzleCatalog.Difficulty.values().length;
        records.setDifficulty(difficultyOrdinal);
        showLevels("levels-difficulty");
    }

    // --- Loading and error -------------------------------------------------

    private View buildLoading() {
        LinearLayout page = ui.column();
        page.setGravity(Gravity.CENTER);
        page.addView(ui.text(text(R.string.puzzle_loading), 34, TvUi.TEXT, true),
                new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.topMargin = ui.dp(10);
        page.addView(ui.text(text(R.string.puzzle_loading_sub, text(scene.title),
                text(level().title)), 17, TvUi.MUTED, false), subParams);
        return page;
    }

    private View buildError() {
        LinearLayout page = ui.column();
        page.setGravity(Gravity.CENTER);
        page.addView(ui.text(text(R.string.puzzle_error_title), 32, TvUi.TEXT, true),
                new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-2, -2);
        bodyParams.topMargin = ui.dp(10);
        bodyParams.bottomMargin = ui.dp(18);
        page.addView(ui.text(text(R.string.puzzle_error_body), 17, TvUi.MUTED, false),
                bodyParams);
        Button levels = ui.button(R.string.puzzle_change_level, 17, false,
                () -> showLevels(null));
        setFocusTag(levels, "error-levels");
        Button lobby = ui.button(R.string.puzzle_lobby, 17, true, () -> {
            if (exitHandler != null) exitHandler.run();
        });
        setFocusTag(lobby, "error-lobby");
        LinearLayout actions = ui.row();
        actions.setGravity(Gravity.CENTER);
        actions.addView(levels, new LinearLayout.LayoutParams(ui.dp(160), ui.dp(44)));
        LinearLayout.LayoutParams lobbyParams = new LinearLayout.LayoutParams(ui.dp(160), ui.dp(44));
        lobbyParams.setMarginStart(ui.dp(12));
        actions.addView(lobby, lobbyParams);
        levels.setNextFocusRightId(lobby.getId());
        lobby.setNextFocusLeftId(levels.getId());
        page.addView(actions, new LinearLayout.LayoutParams(-2, -2));
        return page;
    }

    // --- Result ------------------------------------------------------------

    private View buildResult() {
        int levelNumber = levelIndex + 1;
        List<Entry> ranking = records.ranking(scene.id, levelNumber, difficultyOrdinal);
        if (resultCleared) ranking.clear();
        long best = resultCleared ? -1 : records.best(scene.id, levelNumber, difficultyOrdinal);

        FrameLayout overlay = new FrameLayout(ui.context);
        overlay.setBackgroundColor(0xb3000000);
        overlay.setFocusable(false);

        LinearLayout panel = ui.row();
        panel.setBackground(ui.rounded(0xff12253f, 20, 0xff46618d));
        ui.inset(panel, 22, 18);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(ui.dp(820),
                ui.dp(462), Gravity.CENTER);
        overlay.addView(panel, panelParams);

        LinearLayout left = ui.column();
        left.setPadding(0, 0, ui.dp(18), 0);
        panel.addView(left, new LinearLayout.LayoutParams(ui.dp(296), -1));
        ui.line(left, text(R.string.puzzle_result_title), 32, TvUi.GOLD, true, 2);
        ui.line(left, text(scene.title) + " · " + text(level().title), 17, TvUi.TEXT,
                true, 4);
        ui.line(left, text(R.string.puzzle_result_sub), 13, TvUi.MUTED, false, 12);

        addMetric(left, R.string.puzzle_result_time, PuzzleRecords.format(elapsed),
                newBest && !resultCleared ? text(R.string.puzzle_new_best) : null);
        addMetric(left, R.string.puzzle_result_best,
                best < 0 ? text(R.string.puzzle_no_record) : PuzzleRecords.format(best), null);
        String rankText;
        if (resultCleared) {
            rankText = text(R.string.puzzle_cleared);
        } else if (currentRank > PuzzleRecords.KEEP) {
            rankText = text(R.string.puzzle_rank_capped);
        } else if (currentRank > 0) {
            rankText = text(R.string.puzzle_rank_value, currentRank);
        } else {
            rankText = text(R.string.puzzle_rank_none);
        }
        addMetric(left, R.string.puzzle_result_rank, rankText, null);

        if (resultCleared) {
            ui.line(left, text(R.string.puzzle_result_cleared), 13, TvUi.GOLD, true, 8);
        } else if (stored) {
            ui.line(left, text(R.string.puzzle_result_saved), 12, TvUi.MINT, false, 8);
        } else {
            ui.line(left, text(R.string.puzzle_result_unstored), 12, TvUi.MUTED, false, 8);
        }

        LinearLayout actions = ui.column();
        left.addView(actions, new LinearLayout.LayoutParams(-1, 0, 1));
        Button next = null;
        if (levelIndex + 1 < scene.levels.length) {
            next = action(R.string.puzzle_next_level, true, () -> startLevel(scene, levelIndex + 1),
                    "result-next");
        }
        Button replay = action(R.string.puzzle_replay, next == null, () -> startLevel(scene, levelIndex),
                "result-replay");
        Button levels = action(R.string.puzzle_change_level, false,
                () -> showLevels("level-" + levelIndex), "result-levels");
        Button lobby = action(R.string.puzzle_lobby, false, () -> {
            if (exitHandler != null) exitHandler.run();
        }, "result-lobby");
        Button clear = null;
        if (!ranking.isEmpty()) {
            clear = action(R.string.puzzle_clear_scores, false, this::showClearConfirm,
                    "result-clear");
        }

        LinearLayout row1 = ui.row();
        actions.addView(row1, new LinearLayout.LayoutParams(-1, ui.dp(40)));
        if (next != null) {
            row1.addView(next, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout.LayoutParams replayParams = new LinearLayout.LayoutParams(0, -1, 1);
            replayParams.setMarginStart(ui.dp(8));
            row1.addView(replay, replayParams);
        } else {
            row1.addView(replay, new LinearLayout.LayoutParams(-1, -1));
        }
        LinearLayout row2 = ui.row();
        LinearLayout.LayoutParams row2Params = new LinearLayout.LayoutParams(-1, ui.dp(40));
        row2Params.topMargin = ui.dp(8);
        actions.addView(row2, row2Params);
        row2.addView(levels, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams lobbyParams = new LinearLayout.LayoutParams(0, -1, 1);
        lobbyParams.setMarginStart(ui.dp(8));
        row2.addView(lobby, lobbyParams);
        if (clear != null) {
            LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(-1, ui.dp(34));
            clearParams.topMargin = ui.dp(8);
            actions.addView(clear, clearParams);
        }

        if (next != null) {
            next.setNextFocusRightId(replay.getId());
            replay.setNextFocusLeftId(next.getId());
            next.setNextFocusDownId(levels.getId());
            replay.setNextFocusDownId(lobby.getId());
            levels.setNextFocusUpId(next.getId());
            lobby.setNextFocusUpId(replay.getId());
            defaultResultFocusTag = "result-next";
        } else {
            replay.setNextFocusDownId(levels.getId());
            levels.setNextFocusUpId(replay.getId());
            defaultResultFocusTag = "result-replay";
        }
        levels.setNextFocusRightId(lobby.getId());
        lobby.setNextFocusLeftId(levels.getId());
        if (clear != null) {
            lobby.setNextFocusDownId(clear.getId());
            clear.setNextFocusUpId(lobby.getId());
        }

        LinearLayout right = ui.column();
        panel.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        ui.line(right, text(R.string.puzzle_ranking), 18, TvUi.TEXT, true, 8);
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        addCell(header, text(R.string.puzzle_rank_header), 11, TvUi.MUTED, ui.dp(130));
        addCell(header, text(R.string.puzzle_rank_time_header), 11, TvUi.MUTED, ui.dp(92));
        addCell(header, text(R.string.puzzle_rank_date_header), 11, TvUi.MUTED, 0);
        right.addView(header, new LinearLayout.LayoutParams(-1, ui.dp(22)));

        if (ranking.isEmpty()) {
            TextView empty = ui.text(text(resultCleared
                    ? R.string.puzzle_cleared_scores_empty : R.string.puzzle_ranking_empty),
                    13, TvUi.MUTED, false);
            empty.setPadding(0, ui.dp(10), 0, 0);
            right.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            int shown = Math.min(10, ranking.size());
            for (int i = 0; i < shown; i++) {
                addRankRow(right, i + 1, ranking.get(i), sameRun(ranking.get(i)));
            }
            if (currentRank > shown && currentEntry != null && !resultCleared) {
                addEllipsis(right);
                addRankRow(right, currentRank, currentEntry, true);
            }
        }
        return overlay;
    }

    private void addMetric(LinearLayout parent, int label, String value, String badge) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = ui.dp(7);
        parent.addView(row, rowParams);
        row.addView(ui.text(text(label), 13, TvUi.MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1));
        TextView reading = ui.text(value, 23, TvUi.TEXT, true);
        reading.setGravity(Gravity.END);
        row.addView(reading, new LinearLayout.LayoutParams(-2, -2));
        if (badge != null) {
            TextView tag = ui.text(badge, 11, TvUi.BACKGROUND, true);
            tag.setGravity(Gravity.CENTER);
            tag.setBackground(ui.rounded(TvUi.GOLD, 8, 0));
            tag.setPadding(ui.dp(6), ui.dp(1), ui.dp(6), ui.dp(1));
            LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(-2, -2);
            tagParams.setMarginStart(ui.dp(6));
            row.addView(tag, tagParams);
        }
    }

    private void addCell(LinearLayout row, String value, int size, int color, int width) {
        TextView text = ui.text(value, size, color, false);
        text.setSingleLine(true);
        row.addView(text, new LinearLayout.LayoutParams(width == 0 ? 0 : width, -2,
                width == 0 ? 1 : 0));
    }

    private void addRankRow(LinearLayout parent, int rank, Entry entry, boolean current) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (current) {
            row.setBackground(ui.rounded(0x55ffd463, 8, 0));
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, ui.dp(24));
        parent.addView(row, rowParams);
        int color = current ? TvUi.GOLD : TvUi.TEXT;
        String rankText;
        if (rank > PuzzleRecords.KEEP) {
            rankText = text(R.string.puzzle_rank_capped);
            if (current) rankText += " · " + text(R.string.puzzle_this_run);
        } else if (current) {
            rankText = rank + "  " + text(R.string.puzzle_this_run);
        } else {
            rankText = String.valueOf(rank);
        }
        addCell(row, rankText, 12, color, ui.dp(130));
        addCell(row, PuzzleRecords.format(entry.timeMs), 12, color, ui.dp(84));
        String date = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(new Date(entry.completedAt));
        addCell(row, date, 12, current ? TvUi.GOLD : TvUi.MUTED, 0);
    }

    private void addEllipsis(LinearLayout parent) {
        TextView ellipsis = ui.text("…", 14, TvUi.MUTED, false);
        ellipsis.setGravity(Gravity.CENTER);
        parent.addView(ellipsis, new LinearLayout.LayoutParams(-1, ui.dp(18)));
    }

    private boolean sameRun(Entry entry) {
        return !resultCleared && currentEntry != null
                && entry.runId.equals(currentEntry.runId);
    }

    private Button action(int label, boolean primary, Runnable action, String tag) {
        Button button = ui.button(label, 15, primary, action);
        setFocusTag(button, tag);
        return button;
    }

    // --- Clear confirmation ------------------------------------------------

    private View buildClearConfirm() {
        FrameLayout overlay = new FrameLayout(ui.context);
        overlay.setBackgroundColor(0xcc000000);
        overlay.setFocusable(false);
        LinearLayout panel = ui.column();
        panel.setBackground(ui.rounded(0xff12253f, 20, 0xff46618d));
        ui.inset(panel, 26, 22);
        overlay.addView(panel, new FrameLayout.LayoutParams(ui.dp(500), -2, Gravity.CENTER));
        ui.line(panel, text(R.string.puzzle_clear_title), 24, TvUi.TEXT, true, 8);
        ui.line(panel, text(R.string.puzzle_clear_body), 15, TvUi.MUTED, false, 8);
        ui.line(panel, text(R.string.puzzle_clear_hint), 13, TvUi.MUTED, false, 16);
        LinearLayout row = ui.row();
        panel.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(42)));
        Button cancel = ui.button(R.string.puzzle_clear_cancel, 16, false,
                this::showResult);
        setFocusTag(cancel, "clear-cancel");
        Button confirm = ui.button(R.string.puzzle_clear_yes, 16, true,
                this::clearScoresNow);
        setFocusTag(confirm, "clear-confirm");
        row.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(0, -1, 1);
        confirmParams.setMarginStart(ui.dp(10));
        row.addView(confirm, confirmParams);
        cancel.setNextFocusRightId(confirm.getId());
        confirm.setNextFocusLeftId(cancel.getId());
        return overlay;
    }

    // --- Focus helpers -----------------------------------------------------

    private void setFocusTag(View view, String tag) {
        view.setTag(tag);
        view.setOnFocusChangeListener((v, focused) -> {
            if (focused) focusTag = tag;
        });
    }

    private void requestFocus(String wanted) {
        if (!active) return;
        View target = wanted == null ? null : root.findViewWithTag(wanted);
        if (target == null) target = defaultFocus();
        if (target != null) target.requestFocus();
    }

    private View defaultFocus() {
        switch (stage) {
            case PLAYING:
                return puzzleView;
            case RESULT:
            case CLEAR_CONFIRM:
                if (stage == Stage.CLEAR_CONFIRM) return root.findViewWithTag("clear-cancel");
                View first = root.findViewWithTag(defaultResultFocusTag);
                if (first == null) first = root.findViewWithTag("result-replay");
                return first;
            case LEVELS:
                View level = root.findViewWithTag(firstLevelFocusTag);
                return level != null ? level : root.findViewWithTag("levels-difficulty");
            case ERROR:
                return root.findViewWithTag("error-lobby");
            case HOME:
            default:
                return root.findViewWithTag("home-scene-0");
        }
    }

    // --- Small helpers -----------------------------------------------------

    private Bitmap thumb(String path) {
        Bitmap bitmap = thumbs.get(path);
        if (bitmap == null) {
            bitmap = PuzzleArt.decodeThumb(ui.context, path);
            if (bitmap != null) thumbs.put(path, bitmap);
        }
        return bitmap;
    }

    private int targetImageWidth() {
        int width = ui.context.getResources().getDisplayMetrics().widthPixels;
        if (ui.context instanceof Activity && android.os.Build.VERSION.SDK_INT >= 23) {
            try {
                Display display = ((Activity) ui.context).getWindowManager()
                        .getDefaultDisplay();
                Display.Mode mode = display.getMode();
                if (mode.getPhysicalWidth() >= 3840 && mode.getPhysicalHeight() >= 2160) {
                    width = 3840;
                }
            } catch (RuntimeException ignored) {
                // Fall back to the logical width on unusual display hardware.
            }
        }
        return Math.max(1920, Math.min(3840, width));
    }

    private GradientDrawable pageBackground() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff08172c, 0xff102844, 0xff17364e, 0xff0b1d34});
    }

    private StateListDrawable focusablePanel(int fill, int border, int radius) {
        StateListDrawable background = new StateListDrawable();
        GradientDrawable focused = ui.rounded(fill, radius, TvUi.GOLD);
        focused.setStroke(ui.dp(3), TvUi.GOLD);
        background.addState(new int[]{android.R.attr.state_focused}, focused);
        GradientDrawable selected = ui.rounded(fill, radius, TvUi.MINT);
        selected.setStroke(ui.dp(2), TvUi.MINT);
        background.addState(new int[]{android.R.attr.state_selected}, selected);
        background.addState(new int[]{}, ui.rounded(fill, radius, border));
        return background;
    }

}
