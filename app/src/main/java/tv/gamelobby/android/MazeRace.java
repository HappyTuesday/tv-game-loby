package tv.gamelobby.android;

import tv.gamelobby.android.MazeBoard.Direction;

/** One course and two independent positions. Reaching the goal locks both positions. */
final class MazeRace {
    final MazeBoard course;
    private final int[] cells;

    MazeRace(long seed, int[] savedCells) {
        course = new MazeBoard(MazeBoard.Level.TWO, seed);
        cells = new int[]{course.start, course.start};
        if (savedCells != null && savedCells.length == 2) {
            for (int p = 0; p < cells.length; p++) {
                if (savedCells[p] >= 0 && savedCells[p] <= course.goal) cells[p] = savedCells[p];
            }
        }
    }

    int position(int player) { return cells[player]; }

    int winner() {
        for (int p = 0; p < cells.length; p++) {
            if (cells[p] == course.goal) return p;
        }
        return -1;
    }

    boolean move(int player, Direction dir) {
        if (winner() >= 0 || !course.open(cells[player], dir)) return false;
        cells[player] += dir.dx + dir.dy * course.level.columns;
        return true;
    }
}
