package tv.gamelobby.android;

import java.util.Random;

/**
 * Pure Java state for the swap-style jigsaw. Position i is solved when it holds
 * piece i. The board never rejects a swap, so every scrambled layout can be
 * restored by the player.
 */
final class PuzzleBoard {
    enum Action { NONE, SELECT, DESELECT, SWAP, PLACE, SOLVED }

    static final int MIN_GRID = 2;
    static final int MAX_GRID = 8;
    static final int MAX_PIECES = 64;

    final int cols, rows;
    private final int[] pieces;

    int cursor;
    int selected = -1;
    int moves;
    boolean solved;

    PuzzleBoard(int cols, int rows, long seed) {
        if (cols < MIN_GRID || rows < MIN_GRID || cols > MAX_GRID || rows > MAX_GRID
                || cols * rows > MAX_PIECES) {
            throw new IllegalArgumentException("unsupported puzzle grid " + cols + "x" + rows);
        }
        this.cols = cols;
        this.rows = rows;
        pieces = new int[cols * rows];
        scramble(seed);
    }

    private PuzzleBoard(int cols, int rows, int[] pieces, int cursor, int selected,
            int moves, boolean solved) {
        this.cols = cols;
        this.rows = rows;
        this.pieces = pieces;
        this.cursor = cursor;
        this.selected = selected;
        this.moves = moves;
        this.solved = solved;
    }

    int count() {
        return pieces.length;
    }

    int pieceAt(int position) {
        return pieces[position];
    }

    int rowOf(int position) {
        return position / cols;
    }

    int colOf(int position) {
        return position % cols;
    }

    int correctCount() {
        int count = 0;
        for (int i = 0; i < pieces.length; i++) {
            if (pieces[i] == i) count++;
        }
        return count;
    }

    void scramble(long seed) {
        for (int i = 0; i < pieces.length; i++) pieces[i] = i;
        Random random = new Random(seed);
        for (int i = pieces.length - 1; i > 0; i--) {
            int swap = random.nextInt(i + 1);
            int value = pieces[i];
            pieces[i] = pieces[swap];
            pieces[swap] = value;
        }
        if (isSolvedPieces()) {
            int value = pieces[0];
            pieces[0] = pieces[1];
            pieces[1] = value;
        }
        cursor = 0;
        selected = -1;
        moves = 0;
        solved = false;
    }

    /** Moves the cursor one cell, clamped at the board edge. */
    boolean moveCursor(int dx, int dy) {
        int row = rowOf(cursor);
        int col = colOf(cursor);
        int nextRow = Math.max(0, Math.min(rows - 1, row + dy));
        int nextCol = Math.max(0, Math.min(cols - 1, col + dx));
        int next = nextRow * cols + nextCol;
        if (next == cursor) return false;
        cursor = next;
        return true;
    }

    /**
     * Selects the cursor piece, deselects it, or swaps it with the previously
     * selected piece. Returns what happened so the caller can pick a sound.
     */
    Action activate() {
        if (solved) return Action.NONE;
        if (selected < 0) {
            selected = cursor;
            return Action.SELECT;
        }
        if (selected == cursor) {
            selected = -1;
            return Action.DESELECT;
        }
        int a = selected;
        int b = cursor;
        int before = correctCount();
        int value = pieces[a];
        pieces[a] = pieces[b];
        pieces[b] = value;
        selected = -1;
        moves++;
        int after = correctCount();
        if (isSolvedPieces()) {
            solved = true;
            return Action.SOLVED;
        }
        return after > before ? Action.PLACE : Action.SWAP;
    }

    boolean isSolvedPieces() {
        for (int i = 0; i < pieces.length; i++) {
            if (pieces[i] != i) return false;
        }
        return true;
    }

    /** Restores a saved board only when the encoded data is fully consistent. */
    boolean restore(String encoded) {
        if (encoded == null) return false;
        String[] parts = encoded.split(",", -1);
        if (parts.length < 7) return false;
        try {
            int savedCols = Integer.parseInt(parts[0]);
            int savedRows = Integer.parseInt(parts[1]);
            int savedCursor = Integer.parseInt(parts[2]);
            int savedSelected = Integer.parseInt(parts[3]);
            int savedMoves = Integer.parseInt(parts[4]);
            int savedSolved = Integer.parseInt(parts[5]);
            if (savedCols != cols || savedRows != rows || savedCursor < 0
                    || savedCursor >= pieces.length || savedSelected < -1
                    || savedSelected >= pieces.length || savedMoves < 0
                    || (savedSolved != 0 && savedSolved != 1)
                    || parts.length != 6 + pieces.length) {
                return false;
            }
            boolean[] seen = new boolean[pieces.length];
            int[] restored = new int[pieces.length];
            for (int i = 0; i < pieces.length; i++) {
                int piece = Integer.parseInt(parts[6 + i]);
                if (piece < 0 || piece >= pieces.length || seen[piece]) return false;
                seen[piece] = true;
                restored[i] = piece;
            }
            for (int i = 0; i < pieces.length; i++) pieces[i] = restored[i];
            cursor = savedCursor;
            selected = savedSelected;
            moves = savedMoves;
            solved = isSolvedPieces();
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    String encode() {
        StringBuilder out = new StringBuilder();
        out.append(cols).append(',').append(rows).append(',')
                .append(cursor).append(',').append(selected).append(',')
                .append(moves).append(',').append(solved ? 1 : 0);
        for (int piece : pieces) out.append(',').append(piece);
        return out.toString();
    }

    /** Test-only factory used by the JVM rules check. */
    static PuzzleBoard fromState(int cols, int rows, int[] pieces, int cursor,
            int selected, int moves, boolean solved) {
        return new PuzzleBoard(cols, rows, pieces.clone(), cursor, selected, moves, solved);
    }
}
