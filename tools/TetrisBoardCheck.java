package tv.gamelobby.android;

import java.util.Arrays;

/**
 * Dependency-free JVM checks for the pure Tetris rules. Run with:
 * javac -d /tmp/tetris-check app/src/main/java/tv/gamelobby/android/TetrisBoard.java tools/TetrisBoardCheck.java
 * java -cp /tmp/tetris-check tv.gamelobby.android.TetrisBoardCheck
 */
public final class TetrisBoardCheck {
    private static int passed;
    private static int failures;

    private static final class Events implements TetrisBoard.Listener {
        int moves, rotates, locks, holds, clears, levels, games;
        int lastClearCount, lastPoints, lastCombo;
        boolean lastTspin, lastTetris;

        public void onMove() { moves++; }
        public void onRotate() { rotates++; }
        public void onLock() { locks++; }
        public void onHardDrop(int distance) {}
        public void onHold() { holds++; }
        public void onLineClear(int count, boolean tetris, boolean tspin, int combo,
                int b2b, int points) {
            clears++;
            lastClearCount = count;
            lastTetris = tetris;
            lastTspin = tspin;
            lastCombo = combo;
            lastPoints = points;
        }
        public void onLevelUp(int level) { levels++; }
        public void onGameOver() { games++; }
    }

    public static void main(String[] args) {
        bagHasEveryPiece();
        shapesAreConsistent();
        holdIsOncePerPiece();
        wallKickMovesIOnLeftWall();
        lockDelayWaitsThenLocks();
        singleLineClearAndCompression();
        fourLineClearScoresTetris();
        expertStartLevelsUp();
        topsOutEventually();
        serializationRoundTrip();
        if (failures > 0) {
            System.err.println(failures + " check(s) failed, " + passed + " passed");
            System.exit(1);
        }
        System.out.println("All " + passed + " Tetris board checks passed");
    }

    private static void bagHasEveryPiece() {
        TetrisBoard board = new TetrisBoard(new Events());
        board.start(1234);
        board.resetBagForTest();
        int[] pieces = board.bagPiecesForTest(70);
        boolean ok = pieces.length == 70;
        for (int bag = 0; bag < 10 && ok; bag++) {
            boolean[] seen = new boolean[7];
            for (int i = 0; i < 7; i++) seen[pieces[bag * 7 + i]] = true;
            for (boolean value : seen) ok &= value;
        }
        check("7-bag produces complete bags", ok);
    }

    private static void shapesAreConsistent() {
        boolean ok = true;
        for (int type = 0; type < 7; type++) {
            int count = TetrisBoard.cellCount(type);
            ok &= count == 4;
            for (int rot = 0; rot < 4; rot++) {
                for (int i = 0; i < count; i++) {
                    int x = TetrisBoard.cellXAt(type, rot, i);
                    int y = TetrisBoard.cellYAt(type, rot, i);
                    ok &= x >= 0 && x < 4 && y >= 0 && y < 4;
                }
            }
        }
        check("all seven pieces have four cells in every rotation", ok);
    }

    private static void holdIsOncePerPiece() {
        TetrisBoard board = new TetrisBoard(new Events());
        board.start(7);
        int first = board.activeType();
        boolean firstHold = board.hold();
        boolean secondHold = board.hold();
        board.hardDrop();
        board.update(.4f);
        boolean nextHold = board.hold();
        check("hold works once, then again after lock",
                firstHold && !secondHold && nextHold && board.holdType() != first);
    }

    private static void wallKickMovesIOnLeftWall() {
        TetrisBoard board = new TetrisBoard(new Events());
        board.start(9);
        board.setActiveForTest(0, 1, -2, 4);
        board.setHorizontal(0);
        boolean rotated = board.rotate(-1);
        boolean valid = board.activeRotation() == 0
                && !board.collides(board.activeType(), board.activeRotation(),
                board.activeX(), board.activeY());
        check("SRS kick moves I piece off the left wall", rotated && valid);
    }

    private static void lockDelayWaitsThenLocks() {
        Events events = new Events();
        TetrisBoard board = new TetrisBoard(events);
        board.start(11);
        board.setActiveForTest(4, 0, 3, 19);
        board.update(.30f);
        int before = events.locks;
        board.update(.30f);
        check("lock delay waits 0.5s", before == 0 && events.locks == 1);
    }

    private static void singleLineClearAndCompression() {
        Events events = new Events();
        TetrisBoard board = new TetrisBoard(events);
        board.start(12);
        clearRowsForTest(board, 1);
        board.setActiveForTest(0, 1, 7, 16);
        board.setCellForTest(0, 5, 4); // marker in the row above the cleared one
        board.hardDrop();
        boolean clearing = board.mode() == TetrisBoard.Mode.CLEARING;
        while (board.mode() == TetrisBoard.Mode.CLEARING) board.update(.05f);
        boolean cleared = board.lines() == 1 && board.cell(0, 6) == 4;
        check("single clear scores and compresses rows",
                clearing && cleared && events.lastClearCount == 1 && events.lastPoints == 100);
    }

    private static void fourLineClearScoresTetris() {
        Events events = new Events();
        TetrisBoard board = new TetrisBoard(events);
        board.start(13);
        for (int y = 16; y < 20; y++) {
            for (int x = 0; x < 9; x++) board.setCellForTest(x, y, 1);
        }
        board.setActiveForTest(0, 1, 7, 12);
        board.hardDrop();
        while (board.mode() == TetrisBoard.Mode.CLEARING) board.update(.05f);
        check("four-line clear awards TETRIS points",
                board.lines() == 4 && events.lastClearCount == 4 && events.lastTetris
                        && events.lastPoints == 800);
    }

    private static void expertStartLevelsUp() {
        Events events = new Events();
        TetrisBoard board = new TetrisBoard(events);
        board.start(14, 8);
        board.setProgressForTest(9, 8, 8);
        for (int y = 19; y > 18; y--) {
            for (int x = 0; x < 9; x++) board.setCellForTest(x, y, 1);
        }
        board.setActiveForTest(0, 1, 7, 16);
        board.hardDrop();
        while (board.mode() == TetrisBoard.Mode.CLEARING) board.update(.05f);
        check("expert mode starts at 8 and levels up after ten lines",
                board.level() == 9 && board.lines() == 10);
    }

    private static void topsOutEventually() {
        Events events = new Events();
        TetrisBoard board = new TetrisBoard(events);
        board.start(15);
        for (int i = 0; i < 200 && board.mode() != TetrisBoard.Mode.OVER; i++) {
            if (board.mode() == TetrisBoard.Mode.PLAYING) board.hardDrop();
            board.update(.4f);
            while (board.mode() == TetrisBoard.Mode.CLEARING) board.update(.4f);
        }
        check("stacking at the spawn column tops out", board.mode() == TetrisBoard.Mode.OVER
                && events.games == 1);
    }

    private static void serializationRoundTrip() {
        TetrisBoard board = new TetrisBoard(new Events());
        board.start(16);
        board.setHorizontal(-1);
        board.rotate(1);
        board.hold();
        board.hardDrop();
        board.update(.2f);
        String encoded = board.encode();
        TetrisBoard restored = new TetrisBoard(new Events());
        boolean ok = restored.restore(encoded);
        boolean equal = restored.mode() == board.mode()
                && restored.score() == board.score()
                && restored.lines() == board.lines()
                && restored.level() == board.level()
                && restored.activeType() == board.activeType()
                && restored.activeX() == board.activeX()
                && restored.activeY() == board.activeY()
                && restored.holdType() == board.holdType()
                && Arrays.equals(restored.nextTypes(5), board.nextTypes(5));
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 10; x++) equal &= restored.cell(x, y) == board.cell(x, y);
        }
        check("save string restores board, piece, queue and score", ok && equal);
        check("corrupt save string is rejected", !restored.restore("T1|broken")
                && !restored.restore("T2|not-a-board"));
        String[] fields = encoded.split("\\|", -1);
        fields[6] = "7";
        check("invalid hold piece is rejected",
                !new TetrisBoard(new Events()).restore(String.join("|", fields)));
        String[] overlap = encoded.split("\\|", -1);
        overlap[1] = "1".repeat(200);
        overlap[2] = "0";
        overlap[3] = "0";
        overlap[4] = "3";
        overlap[5] = "0";
        check("overlapping restored piece is rejected",
                !new TetrisBoard(new Events()).restore(String.join("|", overlap)));
        String[] notFinite = encoded.split("\\|", -1);
        notFinite[14] = "NaN";
        check("non-finite timing is rejected",
                !new TetrisBoard(new Events()).restore(String.join("|", notFinite)));
    }

    private static void clearRowsForTest(TetrisBoard board, int count) {
        for (int y = 19; y > 19 - count; y--) {
            for (int x = 0; x < 9; x++) board.setCellForTest(x, y, 1);
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("PASS  " + name);
        } else {
            failures++;
            System.err.println("FAIL  " + name);
        }
    }
}
