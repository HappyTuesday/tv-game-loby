package tv.gamelobby.android;

import java.util.Random;

/** Passages form a spanning tree. The seed reproduces the board across activity recreation. */
final class MazeBoard {
    enum Level {
        ONE(1, 9, 6, 12, 27), TWO(2, 11, 7, 28, 36), THREE(3, 13, 8, 31, 52),
        FOUR(4, 15, 9, 53, 70), FIVE(5, 17, 11, 58, 100);

        final int number, columns, rows, minRoute, maxRoute;

        Level(int number, int columns, int rows, int minRoute, int maxRoute) {
            this.number = number;
            this.columns = columns;
            this.rows = rows;
            this.minRoute = minRoute;
            this.maxRoute = maxRoute;
        }
    }

    enum Direction {
        UP(0, -1), RIGHT(1, 0), DOWN(0, 1), LEFT(-1, 0);

        final int dx, dy, bit;

        Direction(int dx, int dy) {
            this.dx = dx;
            this.dy = dy;
            bit = 1 << ordinal();
        }

        Direction opposite() {
            return DIRECTIONS[(ordinal() + 2) % 4];
        }
    }

    private static final Direction[] DIRECTIONS = Direction.values();
    final Level level;
    final long seed;
    final int start, goal;
    private final int[] passages;
    private int position, distance;

    MazeBoard(Level level, long seed) {
        this.level = level;
        this.seed = seed;
        Random random = new Random(seed);
        start = (1 + random.nextInt(level.rows - 2)) * level.columns;
        goal = level.columns * level.rows - 1;
        position = start;
        passages = new int[goal + 1];
        int[] stack = new int[passages.length];
        // Bound setup time and retain the closest route if no candidate falls in range.
        int bestGap = Integer.MAX_VALUE;
        for (int attempt = 0; attempt < 32; attempt++) {
            int[] candidate = new int[passages.length];
            int route = carve(random, candidate, stack);
            int gap = Math.max(0, Math.max(level.minRoute - route, route - level.maxRoute));
            if (gap < bestGap) {
                System.arraycopy(candidate, 0, passages, 0, candidate.length);
                bestGap = gap;
            }
            if (gap == 0) break;
        }
    }

    private int carve(Random random, int[] cells, int[] stack) {
        stack[0] = start;
        // Give the player a straight first move in which to try the long press.
        for (int i = 0; i < 2; i++) {
            connect(cells, start + i, Direction.RIGHT);
            stack[i + 1] = start + i + 1;
        }
        int depth = 2;
        int route = 0;
        while (depth >= 0) {
            int cell = stack[depth];
            Direction pick = null;
            int choices = 0;
            for (Direction direction : DIRECTIONS) {
                int x = cell % level.columns + direction.dx;
                int y = cell / level.columns + direction.dy;
                if (x >= 0 && x < level.columns && y >= 0 && y < level.rows
                        && cells[y * level.columns + x] == 0) {
                    choices++;
                    if (random.nextInt(choices) == 0) pick = direction;
                }
            }
            if (pick == null) {
                depth--;
            } else {
                int next = connect(cells, cell, pick);
                stack[++depth] = next;
                if (next == goal) route = depth;
            }
        }
        return route;
    }

    private int connect(int[] cells, int cell, Direction dir) {
        int next = cell + dir.dx + dir.dy * level.columns;
        cells[cell] |= dir.bit;
        cells[next] |= dir.opposite().bit;
        return next;
    }

    boolean open(int cell, Direction dir) {
        return (passages[cell] & dir.bit) != 0;
    }

    int move(Direction dir, boolean glide) {
        int moved = 0;
        while (!won() && open(position, dir)) {
            position += dir.dx + dir.dy * level.columns;
            moved++;
            if (!glide) break;
        }
        distance += moved;
        return moved;
    }

    int position() { return position; }
    int distance() { return distance; }
    boolean won() { return position == goal; }

    void restore(int cell, int travelled) {
        if (cell >= 0 && cell <= goal && travelled >= 0) {
            position = cell;
            distance = travelled;
        }
    }
}
