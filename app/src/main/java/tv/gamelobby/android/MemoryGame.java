package tv.gamelobby.android;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class MemoryGame implements GameSession {
    private static final int COLUMNS = 3;
    private static final long MISMATCH_DELAY_MS = 800;
    private static final String[] SYMBOLS = {"★", "●", "▲"};
    private static final int[] SYMBOL_NAMES = {
            R.string.memory_star, R.string.memory_circle, R.string.memory_triangle
    };
    private static final int MATCHED = 0xff214945;

    private final TvUi ui;
    private final MemoryBoard board = new MemoryBoard();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideMismatch = this::closePair;
    private final Button[] cards = new Button[MemoryBoard.SIZE];
    private final LinearLayout layout;
    private final Button restart;
    private final TextView progress;
    private int focusedIndex;
    private long remainingMs;
    private long hideAtMs;
    private boolean running;

    MemoryGame(TvUi ui, Bundle savedState) {
        this.ui = ui;
        if (savedState != null) {
            board.restore(savedState.getIntArray("board"));
            focusedIndex = savedState.getInt("focus");
            remainingMs = savedState.getLong("remaining");
        }

        layout = ui.column();
        ui.inset(layout, 38, 23);
        ui.line(layout, text(R.string.memory_title), 29, TvUi.TEXT, true, 2);
        progress = ui.line(layout, "", 16, TvUi.MUTED, false, 12);
        for (int row = 0; row < MemoryBoard.SIZE / COLUMNS; row++) {
            LinearLayout line = ui.row();
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, 0, 1);
            rowParams.bottomMargin = ui.dp(9);
            layout.addView(line, rowParams);
            for (int column = 0; column < COLUMNS; column++) {
                int index = row * COLUMNS + column;
                Button card = ui.button(0, 34, false, () -> flip(index));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                params.setMarginStart(column == 0 ? 0 : ui.dp(9));
                line.addView(card, params);
                card.setOnFocusChangeListener((view, focused) -> {
                    if (focused) {
                        focusedIndex = index;
                    }
                });
                cards[index] = card;
            }
        }

        restart = ui.button(R.string.memory_restart, 17, false, this::restart);
        restart.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                focusedIndex = MemoryBoard.SIZE;
            }
        });
        LinearLayout footer = ui.row();
        footer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        footer.addView(restart, new LinearLayout.LayoutParams(ui.dp(150), ui.dp(45)));
        TextView hint = ui.text(text(R.string.game_back_help), 14, TvUi.MUTED, false);
        hint.setGravity(android.view.Gravity.END);
        footer.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        layout.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        linkFocus();
        render();
    }

    @Override
    public View view() {
        return layout;
    }

    @Override
    public void resume() {
        if (running) {
            return;
        }
        running = true;
        View target = focusedIndex == MemoryBoard.SIZE ? restart : cards[focusedIndex];
        target.requestFocus();
        if (board.hasMismatch()) {
            scheduleHide(remainingMs);
        }
    }

    @Override
    public void pause() {
        if (!running) {
            return;
        }
        remainingMs = timeLeft();
        handler.removeCallbacks(hideMismatch);
        running = false;
    }

    @Override
    public Bundle saveState() {
        Bundle saved = new Bundle();
        saved.putIntArray("board", board.save());
        saved.putInt("focus", focusedIndex);
        saved.putLong("remaining", timeLeft());
        return saved;
    }

    private long timeLeft() {
        return running && board.hasMismatch() ? Math.max(0, hideAtMs - SystemClock.uptimeMillis())
                : remainingMs;
    }

    private void flip(int index) {
        if (board.flip(index)) {
            if (board.hasMismatch()) {
                scheduleHide(MISMATCH_DELAY_MS);
            }
            render();
        }
    }

    private void scheduleHide(long delay) {
        hideAtMs = SystemClock.uptimeMillis() + delay;
        handler.postDelayed(hideMismatch, delay);
    }

    private void closePair() {
        remainingMs = 0;
        board.closePair();
        render();
    }

    private void restart() {
        handler.removeCallbacks(hideMismatch);
        remainingMs = 0;
        board.reset();
        cards[0].requestFocus();
        render();
    }

    private void linkFocus() {
        for (int i = 0; i < cards.length; i++) {
            Button card = cards[i];
            int column = i % COLUMNS;
            card.setNextFocusLeftId(cards[column > 0 ? i - 1 : i].getId());
            card.setNextFocusRightId(cards[column < COLUMNS - 1 ? i + 1 : i].getId());
            card.setNextFocusUpId(cards[i >= COLUMNS ? i - COLUMNS : i].getId());
            card.setNextFocusDownId(i < COLUMNS ? cards[i + COLUMNS].getId() : restart.getId());
        }
        restart.setNextFocusUpId(cards[COLUMNS].getId());
        restart.setNextFocusDownId(restart.getId());
    }

    private void render() {
        int pairs = board.matchedPairs();
        progress.setText(pairs == MemoryBoard.PAIRS ? text(R.string.memory_win)
                : ui.context.getString(R.string.memory_progress, pairs, MemoryBoard.PAIRS));
        for (int i = 0; i < cards.length; i++) {
            Button card = cards[i];
            int face = board.faceAt(i);
            boolean revealed = board.isRevealed(i);
            boolean matched = board.isMatched(i);
            card.setText(revealed ? SYMBOLS[face] + (matched ? " ✓" : "") : "?");
            String status = revealed ? text(SYMBOL_NAMES[face]) : text(R.string.memory_face_down);
            if (matched) {
                status = ui.context.getString(R.string.memory_matched, status);
            }
            card.setContentDescription(ui.context.getString(R.string.memory_card_description, i + 1, status));
            ui.styleButton(card, matched ? MATCHED : TvUi.SURFACE, matched ? TvUi.MINT : TvUi.TEXT);
        }
    }

    private String text(int id) {
        return ui.context.getString(id);
    }
}
