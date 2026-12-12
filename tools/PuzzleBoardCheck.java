package tv.gamelobby.android;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** JVM checks for the pure-Java jigsaw rules. */
public final class PuzzleBoardCheck {
    private static int checks;

    public static void main(String[] args) {
        scramblesArePermutationsAndNeverStartSolved();
        cursorStopsAtEdges();
        selectDeselectAndSwap();
        swapThatFixesPiecesReportsPlace();
        finalSwapReportsSolved();
        encodeRestoreRoundTrip();
        masterGridRoundTrip();
        solvedRestoreRecomputesFromPieces();
        rejectsBrokenEncoding();
        respectsGridLimits();
        System.out.println("PuzzleBoardCheck: " + checks + " checks passed");
    }

    private static void scramblesArePermutationsAndNeverStartSolved() {
        for (int seed = 0; seed < 10000; seed++) {
            PuzzleBoard board = new PuzzleBoard(4, 3, seed);
            check(board.count() == 12, "piece count");
            check(!board.solved, "scramble must not be solved");
            check(!board.isSolvedPieces(), "scramble pieces must not be solved");
            Set<Integer> seen = new HashSet<>();
            for (int i = 0; i < board.count(); i++) {
                check(seen.add(board.pieceAt(i)), "duplicate piece at " + i);
            }
            check(seen.size() == 12, "all pieces present");
        }
    }

    private static void cursorStopsAtEdges() {
        PuzzleBoard board = new PuzzleBoard(3, 2, 7);
        check(board.cursor == 0, "cursor starts at 0");
        check(!board.moveCursor(-1, 0), "left edge");
        check(!board.moveCursor(0, -1), "top edge");
        check(board.cursor == 0, "cursor remains 0");
        check(board.moveCursor(2, 0), "move right");
        check(board.cursor == 2, "cursor 2");
        check(!board.moveCursor(1, 0), "right edge");
        check(board.moveCursor(0, 1), "move down");
        check(board.cursor == 5, "cursor 5");
        check(!board.moveCursor(0, 1), "bottom edge");
        check(board.moveCursor(-2, 0), "move left twice");
        check(board.cursor == 3, "cursor 3");
    }

    private static void selectDeselectAndSwap() {
        PuzzleBoard board = new PuzzleBoard(3, 2, 11);
        check(board.activate() == PuzzleBoard.Action.SELECT, "first confirm selects");
        check(board.selected == board.cursor, "selected cursor");
        check(board.activate() == PuzzleBoard.Action.DESELECT, "same cell deselects");
        check(board.selected == -1, "nothing selected");
        int beforeMoves = board.moves;
        check(board.activate() == PuzzleBoard.Action.SELECT, "select again");
        board.moveCursor(1, 0);
        PuzzleBoard.Action action = board.activate();
        check(action == PuzzleBoard.Action.SWAP || action == PuzzleBoard.Action.PLACE,
                "different cell swaps");
        check(board.selected == -1, "swap clears selection");
        check(board.moves == beforeMoves + 1, "move counted");
    }

    private static void swapThatFixesPiecesReportsPlace() {
        PuzzleBoard board = PuzzleBoard.fromState(3, 2,
                new int[]{1, 0, 2, 3, 5, 4}, 0, -1, 0, false);
        board.selected = 0;
        board.cursor = 1;
        check(board.activate() == PuzzleBoard.Action.PLACE, "fixing a pair reports place");
        check(board.correctCount() == 4, "two more pieces correct");
        check(!board.solved, "not yet complete");
    }

    private static void finalSwapReportsSolved() {
        PuzzleBoard board = PuzzleBoard.fromState(3, 2,
                new int[]{1, 0, 2, 3, 4, 5}, 1, 0, 0, false);
        check(board.activate() == PuzzleBoard.Action.SOLVED, "final swap reports solved");
        check(board.solved, "solved flag");
        check(board.isSolvedPieces(), "pieces solved");
        check(board.activate() == PuzzleBoard.Action.NONE, "solved board ignores confirm");
    }

    private static void encodeRestoreRoundTrip() {
        PuzzleBoard original = new PuzzleBoard(6, 4, 12345);
        original.moveCursor(2, 1);
        original.activate();
        original.moveCursor(3, 2);
        original.activate();
        String encoded = original.encode();

        PuzzleBoard restored = new PuzzleBoard(6, 4, 99);
        check(restored.restore(encoded), "restore accepts encoded state");
        check(restored.encode().equals(encoded), "round trip is stable");
        check(restored.cursor == original.cursor, "cursor restored");
        check(restored.selected == original.selected, "selection restored");
        check(restored.moves == original.moves, "moves restored");
    }

    private static void masterGridRoundTrip() {
        PuzzleBoard master = new PuzzleBoard(8, 5, 424242);
        check(master.count() == 40, "master has 40 pieces");
        master.moveCursor(6, 3);
        master.activate();
        master.moveCursor(-3, 1);
        master.activate();
        String encoded = master.encode();
        PuzzleBoard restored = new PuzzleBoard(8, 5, 1);
        check(restored.restore(encoded), "8x5 state restores");
        check(restored.encode().equals(encoded), "8x5 round trip stable");
        check(restored.cursor == master.cursor, "8x5 cursor restored");
        check(restored.selected == master.selected, "8x5 selection restored");
    }

    private static void solvedRestoreRecomputesFromPieces() {
        PuzzleBoard solved = PuzzleBoard.fromState(3, 2,
                new int[]{0, 1, 2, 3, 4, 5}, 5, -1, 7, false);
        String encoded = solved.encode();
        PuzzleBoard restored = new PuzzleBoard(3, 2, 1);
        check(restored.restore(encoded), "solved state restores");
        check(restored.solved, "solved flag recomputed from pieces");
        check(restored.correctCount() == 6, "all pieces correct");
    }

    private static void rejectsBrokenEncoding() {
        PuzzleBoard board = new PuzzleBoard(3, 2, 1);
        check(!board.restore(null), "null rejected");
        check(!board.restore(""), "empty rejected");
        check(!board.restore("3,2,0,-1,0"), "short rejected");
        check(!board.restore("3,2,0,-1,0,0,0,0,0,0,0,9"), "out-of-range piece rejected");
        check(!board.restore("3,2,0,-1,0,0,0,0,0,0,0,0"), "duplicate piece rejected");
        check(!board.restore("3,2,0,-1,0,0,0,0,0,0,0"), "missing piece rejected");
        check(!board.restore("4,3,0,-1,0,0,0,1,2,3,4,5,6,7,8,9,10,11"), "wrong grid rejected");
        check(!board.restore("3,2,9,-1,0,0,0,1,2,3,4,5"), "bad cursor rejected");
        check(!board.restore("3,2,0,-1,0,2,0,1,2,3,4,5"), "bad solved flag rejected");
    }

    private static void respectsGridLimits() {
        expectIllegal(1, 2);
        expectIllegal(2, 1);
        expectIllegal(9, 2);
        expectIllegal(2, 9);
        new PuzzleBoard(8, 5, 1);
        new PuzzleBoard(2, 2, new Random().nextLong());
    }

    private static void expectIllegal(int cols, int rows) {
        try {
            new PuzzleBoard(cols, rows, 1);
            throw new AssertionError("expected IllegalArgumentException for " + cols + "x" + rows);
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
