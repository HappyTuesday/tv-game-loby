package tv.gamelobby.android;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Random;
import java.util.UUID;

final class MazeGame implements GameSession {
    private enum Stage { CHOOSE, DRIVE, DOCKED }

    private static final int INK = 0xff19345e, TEAL = 0xff096674, PAPER = 0xfffffcf0;
    private static final int[] LEVEL_COLORS = {
            0xff00766f, 0xff196ba6, 0xff6f54a6, 0xffb84169, 0xffad5022
    };
    private static final MazeBoard.Level[] LEVELS = MazeBoard.Level.values();
    private final TvUi ui;
    private final Random random = new Random();
    private final LinearLayout root, panel;
    private final MazeView map;
    private final MazeTimes times;
    private final MazeSounds sounds = new MazeSounds();
    private final Runnable hold = this::glide;
    private final Runnable arrival = this::dock;
    private final Runnable tick = this::updateClock;
    private final Button[] buttons = new Button[LEVELS.length];
    private MazeBoard board;
    private Stage stage;
    private LinearLayout ranking;
    private TextView counter, clock;
    private boolean active, held, rebuilding;
    private int menuFocus, device;
    private MazeBoard.Direction pressed;
    private long downTime, elapsed, startedAt = -1;
    private String runId;

    MazeGame(TvUi ui, Bundle state) {
        this.ui = ui;
        times = new MazeTimes(ui.context);
        stage = state == null ? Stage.CHOOSE : Stage.valueOf(state.getString("stage"));
        // Versions before 0.4 saved one of three ordinal levels. Keep their original map/seed.
        int level = state == null ? 1 : state.getInt("levelNumber", 1 + 2 * state.getInt("level"));
        board = new MazeBoard(LEVELS[level - 1], state == null ? random.nextLong() : state.getLong("seed"));
        if (state != null) {
            board.restore(state.getInt("position"), state.getInt("distance"));
            menuFocus = state.getInt("focus");
            elapsed = state.getLong("elapsed");
            runId = state.getString("runId");
            if (board.won()) stage = Stage.DOCKED;
        }
        root = ui.row();
        ui.inset(root, 8, 5);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xffa3edee, 0xffcaefff, 0xffffe7a8}));
        panel = ui.column();
        panel.setBackground(ui.rounded(PAPER, 15, 0));
        map = new MazeView(ui.context, this::clearPress);
        render();
    }

    private String text(int id) { return ui.context.getString(id); }
    private String label(int id, Object... args) { return ui.context.getString(id, args); }

    private void render() {
        rebuilding = true;
        root.removeAllViews();
        panel.removeAllViews();
        counter = clock = null;
        ranking = null;
        boolean drive = stage == Stage.DRIVE;
        map.setFocusable(drive);
        map.setBoard(board, stage == Stage.CHOOSE);
        ui.inset(panel, drive ? 10 : 14, 12);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ui.dp(drive ? 128 : 244), -1);
        params.setMarginEnd(ui.dp(5));
        root.addView(panel, params);
        root.addView(map, new LinearLayout.LayoutParams(0, -1, 1));
        if (drive) {
            buildDrivePanel();
        } else {
            if (stage == Stage.CHOOSE) buildChooser();
            else buildResults();
            showRanking();
        }
        updatePosition();
        rebuilding = false;
        if (active) focus();
    }

    private void buildDrivePanel() {
        ui.line(panel, text(R.string.maze_title), 22, INK, true, 6);
        TextView level = ui.text(label(R.string.maze_level, board.level.number), 17, TvUi.TEXT, true);
        ui.inset(level, 10, 2);
        level.setBackground(ui.rounded(LEVEL_COLORS[board.level.ordinal()], 8, 0));
        panel.addView(level, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(new View(ui.context), new LinearLayout.LayoutParams(1, 0, 1));
        clock = metric(R.string.maze_elapsed, runId == null
                ? text(R.string.maze_no_time) : MazeTimes.format(elapsed));
        metric(R.string.maze_best, best(times.read(board.level.number)));
        counter = metric(R.string.maze_distance, "");
        panel.addView(new View(ui.context), new LinearLayout.LayoutParams(1, 0, 1));
        ui.line(panel, text(R.string.game_back_help), 14, TEAL, false, 0);
    }

    private TextView metric(int title, String value) {
        ui.line(panel, text(title), 15, TEAL, false, 2);
        TextView reading = ui.line(panel, value, 21, INK, true, 12);
        reading.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        reading.setFontFeatureSettings("tnum");
        return reading;
    }

    private void buildChooser() {
        ui.line(panel, text(R.string.maze_title), 29, INK, true, 2);
        ui.line(panel, text(R.string.maze_destination), 16, TEAL, false, 15);
        ui.line(panel, text(R.string.maze_choose), 16, INK, true, 6);
        LinearLayout levels = ui.row();
        panel.addView(levels);
        for (int i = 0; i < LEVELS.length; i++) {
            final int index = i;
            Button choice = ui.button(0, 20, false, () -> {
                preview(index);
                startRun();
            });
            choice.setText(String.valueOf(LEVELS[i].number));
            choice.setContentDescription(label(R.string.maze_level, LEVELS[i].number));
            ui.inset(choice, 0, 0);
            ui.styleButton(choice, LEVEL_COLORS[index], TvUi.TEXT);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ui.dp(40), 1);
            if (i > 0) params.setMarginStart(ui.dp(4));
            levels.addView(choice, params);
            buttons[i] = choice;
            choice.setOnFocusChangeListener((v, focused) -> {
                if (focused && active && !rebuilding) preview(index);
            });
        }
        linkButtons(LEVELS.length, true);
        ranking = ui.column();
        panel.addView(ranking);
        ui.line(panel, text(R.string.maze_tap), 14, TEAL, false, 2);
        ui.line(panel, text(R.string.maze_hold), 14, TEAL, false, 2);
        ui.line(panel, text(R.string.maze_select_help), 14, INK, true, 0);
    }

    private void buildResults() {
        ui.line(panel, text(R.string.maze_arrived), 24, INK, true, 4);
        ui.line(panel, runId == null ? text(R.string.maze_untimed) :
                text(R.string.maze_elapsed) + "  " + MazeTimes.format(elapsed), 20, TEAL, true, 0);
        ui.line(panel, label(R.string.maze_steps, board.distance()), 14, TEAL, false, 0);
        ranking = ui.column();
        panel.addView(ranking);
        buttons[0] = resultButton(R.string.maze_again, () -> {
            board = new MazeBoard(board.level, random.nextLong());
            startRun();
        });
        buttons[1] = resultButton(R.string.maze_change_level, () -> {
            board = new MazeBoard(board.level, random.nextLong());
            stage = Stage.CHOOSE;
            render();
        });
        linkButtons(2, false);
    }

    private Button resultButton(int title, Runnable action) {
        Button button = ui.button(title, 16, false, action);
        ui.styleButton(button, 0xff1b678a, TvUi.TEXT);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, ui.dp(40));
        params.topMargin = ui.dp(4);
        panel.addView(button, params);
        return button;
    }

    private String best(List<MazeTimes.Result> results) {
        return results.isEmpty() ? text(R.string.maze_no_time) : MazeTimes.format(results.get(0).millis);
    }

    private void showRanking() {
        List<MazeTimes.Result> scores = times.read(board.level.number);
        ranking.removeAllViews();
        ui.inset(ranking, 0, 12);
        ui.line(ranking, label(R.string.maze_ranking, board.level.number), 19, INK, true, 2);
        ui.line(ranking, text(R.string.maze_best) + "  " + best(scores), 16, TEAL, true, 4);
        if (scores.isEmpty()) {
            ui.line(ranking, text(R.string.maze_unranked), 14, INK, false, 0);
        }
        for (int i = 0; i < scores.size(); i++) {
            LinearLayout row = ui.row();
            ranking.addView(row);
            row.addView(ui.text(label(R.string.maze_rank, i + 1), 15, INK, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(ui.text(MazeTimes.format(scores.get(i).millis), 16, INK, true));
        }
    }

    private void linkButtons(int count, boolean horizontal) {
        for (int i = 0; i < count; i++) {
            Button b = buttons[i];
            int prev = buttons[Math.max(0, i - 1)].getId();
            int next = buttons[Math.min(count - 1, i + 1)].getId();
            b.setNextFocusUpId(horizontal ? b.getId() : prev);
            b.setNextFocusDownId(horizontal ? b.getId() : next);
            b.setNextFocusLeftId(horizontal ? prev : b.getId());
            b.setNextFocusRightId(horizontal ? next : b.getId());
        }
    }

    private void preview(int index) {
        if (board.level != LEVELS[index]) {
            board = new MazeBoard(LEVELS[index], board.seed);
            map.setBoard(board, true);
            showRanking();
            updatePosition();
        }
    }

    private void startRun() {
        clearPress();
        stage = Stage.DRIVE;
        runId = UUID.randomUUID().toString();
        elapsed = 0;
        menuFocus = 0;
        render();
        startClock();
    }

    private long elapsedNow() {
        return startedAt < 0 ? elapsed : elapsed + SystemClock.elapsedRealtime() - startedAt;
    }

    private void startClock() {
        if (!active || stage != Stage.DRIVE || board.won() || runId == null || startedAt >= 0) return;
        startedAt = SystemClock.elapsedRealtime();
        updateClock();
    }

    private void updateClock() {
        if (startedAt < 0) return;
        long now = elapsedNow();
        clock.setText(MazeTimes.format(now));
        root.postDelayed(tick, 100 - now % 100);
    }

    private void stopClock() {
        elapsed = elapsedNow();
        startedAt = -1;
        root.removeCallbacks(tick);
    }

    private void focus() {
        if (stage == Stage.DRIVE) map.requestFocus();
        else buttons[stage == Stage.CHOOSE ? board.level.ordinal() : menuFocus].requestFocus();
    }

    @Override public View view() { return root; }

    @Override public void resume() {
        active = true;
        sounds.open(ui.context);
        if (stage == Stage.DRIVE && board.won()) dock();
        map.setActive(true);
        focus();
        startClock();
    }

    @Override public void pause() {
        if (active && stage == Stage.DOCKED) menuFocus = buttons[1].hasFocus() ? 1 : 0;
        active = false;
        stopClock();
        clearPress();
        root.removeCallbacks(arrival);
        map.setActive(false);
        sounds.close();
    }

    @Override public Bundle saveState() {
        Bundle state = new Bundle();
        state.putString("stage", stage.name());
        state.putInt("levelNumber", board.level.number);
        state.putLong("seed", board.seed);
        state.putInt("position", board.position());
        state.putInt("distance", board.distance());
        state.putLong("elapsed", elapsedNow());
        state.putString("runId", runId);
        state.putInt("focus", active && stage == Stage.DOCKED ? (buttons[1].hasFocus() ? 1 : 0) : menuFocus);
        return state;
    }

    @Override public boolean onKeyEvent(KeyEvent event) {
        MazeBoard.Direction direction = direction(event.getKeyCode());
        if (direction == null) return false;
        boolean same = pressed == direction && device == event.getDeviceId()
                && downTime == event.getDownTime();
        if (stage != Stage.DRIVE && !same) return false;
        if (!active) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0 && !same && stage == Stage.DRIVE && !board.won()) {
                clearPress();
                pressed = direction;
                device = event.getDeviceId();
                downTime = event.getDownTime();
                travel(false);
                if (!board.won()) root.postDelayed(hold, Math.max(0,
                        downTime + ViewConfiguration.getLongPressTimeout() - SystemClock.uptimeMillis()));
            } else if (same && event.isLongPress()) {
                glide();
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP && same) {
            if (!event.isCanceled() && event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout()) glide();
            clearPress();
        }
        return true;
    }

    private static MazeBoard.Direction direction(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: return MazeBoard.Direction.UP;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return MazeBoard.Direction.RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN: return MazeBoard.Direction.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return MazeBoard.Direction.LEFT;
            default: return null;
        }
    }

    private void glide() {
        if (!active || pressed == null || held || board.won()) return;
        held = true;
        if (board.open(board.position(), pressed)) travel(true);
    }

    private void travel(boolean glide) {
        int origin = board.position();
        int moved = board.move(pressed, glide);
        int duration = map.animateMove(origin, pressed, moved);
        updatePosition();
        sounds.play(moved == 0 ? MazeSounds.Cue.BUMP : glide ? MazeSounds.Cue.GLIDE : MazeSounds.Cue.STEP);
        if (board.won()) {
            stopClock();
            if (runId != null) {
                clock.setText(MazeTimes.format(elapsed));
                times.record(board.level.number, elapsed, runId);
            }
            root.postDelayed(arrival, duration);
        }
    }

    private void updatePosition() {
        if (counter != null) counter.setText(label(R.string.maze_steps, board.distance()));
        map.setContentDescription(ui.context.getString(R.string.maze_location,
                board.position() / board.level.columns + 1, board.position() % board.level.columns + 1));
    }

    private void dock() {
        if (!active || stage != Stage.DRIVE) return;
        stage = Stage.DOCKED;
        menuFocus = 0;
        sounds.play(MazeSounds.Cue.DOCK);
        render();
        map.signalArrival();
    }

    private void clearPress() {
        root.removeCallbacks(hold);
        pressed = null;
        held = false;
    }
}
