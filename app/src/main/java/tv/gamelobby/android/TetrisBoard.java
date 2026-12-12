package tv.gamelobby.android;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Pure-Java Tetris rules: SRS rotation with wall kicks, 7-bag randomizer, hold,
 * lock delay, guideline scoring and a compact save string.
 *
 * <p>Coordinates use x = 0..9 from the left and y = 0..19 from the top. A piece
 * may temporarily occupy y &lt; 0 after a kick; locking any cell above the
 * visible board tops out the player.</p>
 */
final class TetrisBoard {
    interface Listener {
        void onMove();

        void onRotate();

        void onLock();

        void onHardDrop(int distance);

        void onHold();

        void onLineClear(int count, boolean tetris, boolean tspin, int combo, int b2b, int points);

        void onLevelUp(int level);

        void onGameOver();

        default void onSpawn() {
        }
    }

    enum Mode { IDLE, PLAYING, CLEARING, OVER }

    static final int COLS = 10;
    static final int ROWS = 20;
    static final int PIECES = 7;
    static final int MAX_LEVEL = 20;
    static final float LOCK_DELAY = .5f;
    static final float CLEAR_DURATION = .34f;
    static final float DAS = .16f;
    static final float ARR = .045f;

    // SRS orientation matrices, four rows per state. Pieces use their standard
    // 4 x 4 bounding boxes so the kick offsets line up with the guideline data.
    private static final String[][] PATTERNS = {
            { // I
                    "....,IIII,....,....",
                    "..I.,..I.,..I.,..I.",
                    "....,....,IIII,....",
                    ".I..,.I..,.I..,.I.."
            },
            { // J
                    "J...,JJJ.,....,....",
                    ".JJ.,.J..,.J..,....",
                    "....,JJJ.,..J.,....",
                    ".J..,.J..,JJ..,...."
            },
            { // L
                    "..L.,LLL.,....,....",
                    ".L..,.L..,.LL.,....",
                    "....,LLL.,L...,....",
                    "LL..,.L..,.L..,...."
            },
            { // O
                    ".OO.,.OO.,....,....",
                    ".OO.,.OO.,....,....",
                    ".OO.,.OO.,....,....",
                    ".OO.,.OO.,....,...."
            },
            { // S
                    ".SS.,SS..,....,....",
                    ".S..,.SS.,..S.,....",
                    "....,.SS.,SS..,....",
                    "S...,SS..,.S..,...."
            },
            { // T
                    ".T..,TTT.,....,....",
                    ".T..,.TT.,.T..,....",
                    "....,TTT.,.T..,....",
                    ".T..,TT..,.T..,...."
            },
            { // Z
                    "ZZ..,.ZZ.,....,....",
                    "..Z.,.ZZ.,.Z..,....",
                    "....,ZZ..,.ZZ.,....",
                    ".Z..,ZZ..,Z...,...."
            }
    };

    // SRS kick offsets. The published tables use positive y upwards; the board
    // uses positive y downwards, so entries are converted when applied.
    private static final int[][][] KICKS_JLSTZ = {
            {{0, 0}, {-1, 0}, {-1, 1}, {0, -2}, {-1, -2}},
            {{0, 0}, {1, 0}, {1, -1}, {0, 2}, {1, 2}},
            {{0, 0}, {1, 0}, {1, -1}, {0, 2}, {1, 2}},
            {{0, 0}, {-1, 0}, {-1, 1}, {0, -2}, {-1, -2}},
            {{0, 0}, {1, 0}, {1, 1}, {0, -2}, {1, -2}},
            {{0, 0}, {-1, 0}, {-1, -1}, {0, 2}, {-1, 2}},
            {{0, 0}, {-1, 0}, {-1, -1}, {0, 2}, {-1, 2}},
            {{0, 0}, {1, 0}, {1, 1}, {0, -2}, {1, -2}}
    };

    private static final int[][][] KICKS_I = {
            {{0, 0}, {-2, 0}, {1, 0}, {-2, -1}, {1, 2}},
            {{0, 0}, {2, 0}, {-1, 0}, {2, 1}, {-1, -2}},
            {{0, 0}, {-1, 0}, {2, 0}, {-1, 2}, {2, -1}},
            {{0, 0}, {1, 0}, {-2, 0}, {1, -2}, {-2, 1}},
            {{0, 0}, {2, 0}, {-1, 0}, {2, 1}, {-1, -2}},
            {{0, 0}, {-2, 0}, {1, 0}, {-2, -1}, {1, 2}},
            {{0, 0}, {1, 0}, {-2, 0}, {1, -2}, {-2, 1}},
            {{0, 0}, {-1, 0}, {2, 0}, {-1, 2}, {2, -1}}
    };

    private static final int[][][] CELLS = new int[PIECES][4][8];
    private static final int[] CELL_COUNT = new int[PIECES];

    static {
        for (int type = 0; type < PIECES; type++) {
            int expected = -1;
            for (int rotation = 0; rotation < 4; rotation++) {
                String[] rows = PATTERNS[type][rotation].split(",");
                int n = 0;
                for (int y = 0; y < 4; y++) {
                    for (int x = 0; x < 4; x++) {
                        if (rows[y].charAt(x) != '.') {
                            CELLS[type][rotation][n++] = x;
                            CELLS[type][rotation][n++] = y;
                        }
                    }
                }
                if (expected < 0) expected = n / 2;
                else if (n / 2 != expected) {
                    throw new IllegalStateException("Piece " + type + " has an uneven shape");
                }
            }
            CELL_COUNT[type] = expected;
        }
    }

    private final Listener listener;
    private final int[][] board = new int[ROWS][COLS];
    private final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private final int[] bag = new int[PIECES];
    private final boolean[] clearing = new boolean[ROWS];
    private Random random;

    private Mode mode = Mode.IDLE;
    private int activeType = -1;
    private int activeRotation;
    private int activeX;
    private int activeY;
    private int holdType = -1;
    private boolean canHold = true;
    private int bagIndex = PIECES;
    private int score;
    private int lines;
    private int level = 1;
    private int baseLevel = 1;
    private int combo = -1;
    private boolean backToBack;
    private int pieces;
    private float elapsed;
    private float gravityAccumulator;
    private float lockTimer;
    private int lockResets;
    private boolean softDropHeld;
    private boolean leftHeld;
    private boolean rightHeld;
    private int lastHorizontal;
    private float dasTimer;
    private float arrTimer;
    private boolean lastActionRotate;
    private float clearTimer;
    private int lastClearCount;
    private boolean lastClearTspin;
    private boolean lastClearTetris;
    private int lastClearPoints;
    private int lastClearB2b;
    private float overTimer;
    private int spawnSerial;
    private int lockSerial;
    private int clearSerial;
    private int hardDropSerial;
    private int lastLockType = -1;
    private int lastLockRotation;
    private int lastLockX;
    private int lastLockY;

    TetrisBoard(Listener listener) {
        this.listener = listener;
    }

    void start(long seed) {
        start(seed, 1);
    }

    void start(long seed, int startLevel) {
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) board[y][x] = 0;
            clearing[y] = false;
        }
        queue.clear();
        random = new Random(seed);
        bagIndex = PIECES;
        activeType = -1;
        activeRotation = 0;
        activeX = 0;
        activeY = 0;
        holdType = -1;
        canHold = true;
        score = 0;
        lines = 0;
        baseLevel = Math.max(1, Math.min(MAX_LEVEL, startLevel));
        level = baseLevel;
        combo = -1;
        backToBack = false;
        pieces = 0;
        elapsed = 0;
        gravityAccumulator = 0;
        lockTimer = 0;
        lockResets = 0;
        softDropHeld = leftHeld = rightHeld = false;
        lastHorizontal = 0;
        dasTimer = arrTimer = 0;
        lastActionRotate = false;
        clearTimer = 0;
        lastClearCount = 0;
        lastClearTspin = false;
        lastClearTetris = false;
        lastClearPoints = 0;
        lastClearB2b = 0;
        overTimer = 0;
        spawnSerial = 0;
        lockSerial = 0;
        clearSerial = 0;
        hardDropSerial = 0;
        mode = Mode.PLAYING;
        ensureQueue(5);
        spawnNext();
    }

    void update(float dt) {
        if (dt <= 0) return;
        if (mode == Mode.CLEARING) {
            elapsed += dt;
            clearTimer += dt;
            if (clearTimer >= CLEAR_DURATION) finishClear();
            return;
        }
        if (mode == Mode.OVER) {
            overTimer += dt;
            return;
        }
        if (mode != Mode.PLAYING || activeType < 0) return;
        elapsed += dt;
        updateAutoShift(dt);

        float interval = softDropHeld ? Math.min(.035f, gravityInterval())
                : gravityInterval();
        gravityAccumulator += dt;
        int guard = 0;
        while (gravityAccumulator >= interval && mode == Mode.PLAYING && guard++ < 24) {
            gravityAccumulator -= interval;
            if (!collides(activeType, activeRotation, activeX, activeY + 1)) {
                activeY++;
                lockTimer = 0;
                if (softDropHeld) score++;
                if (isGrounded()) gravityAccumulator = 0;
            } else {
                gravityAccumulator = 0;
                break;
            }
        }
        if (isGrounded()) {
            lockTimer += dt;
            if (lockTimer >= LOCK_DELAY) lockPiece();
        } else {
            lockTimer = 0;
        }
    }

    private void updateAutoShift(float dt) {
        int direction = 0;
        if (leftHeld && rightHeld) direction = lastHorizontal;
        else if (leftHeld) direction = -1;
        else if (rightHeld) direction = 1;
        if (direction == 0) {
            dasTimer = arrTimer = 0;
            return;
        }
        dasTimer += dt;
        if (dasTimer < DAS) {
            arrTimer = 0;
            return;
        }
        arrTimer += dt;
        while (arrTimer >= ARR) {
            if (!move(direction)) {
                arrTimer = 0;
                break;
            }
            arrTimer -= ARR;
        }
    }

    boolean move(int dx) {
        if (mode != Mode.PLAYING || dx == 0) return false;
        if (collides(activeType, activeRotation, activeX + dx, activeY)) return false;
        activeX += dx;
        lastActionRotate = false;
        resetLockAfterInput();
        listener.onMove();
        return true;
    }

    boolean rotate(int direction) {
        if (mode != Mode.PLAYING || activeType < 0 || direction == 0) return false;
        int from = activeRotation;
        int to = (from + (direction > 0 ? 1 : 3)) & 3;
        int[][][] kicks = activeType == 0 ? KICKS_I : KICKS_JLSTZ;
        int tableIndex;
        if (direction > 0) {
            tableIndex = from * 2;
        } else {
            tableIndex = from == 0 ? 7 : from * 2 - 1;
        }
        int[][] table = kicks[tableIndex];
        for (int i = 0; i < table.length; i++) {
            int dx = table[i][0];
            int dy = -table[i][1];
            if (!collides(activeType, to, activeX + dx, activeY + dy)) {
                activeX += dx;
                activeY += dy;
                activeRotation = to;
                lastActionRotate = true;
                resetLockAfterInput();
                listener.onRotate();
                return true;
            }
        }
        return false;
    }

    private void resetLockAfterInput() {
        if (activeType < 0 || mode != Mode.PLAYING) return;
        if (isGrounded() && lockResets < 15) {
            lockTimer = 0;
            lockResets++;
        } else if (!isGrounded()) {
            lockTimer = 0;
        }
    }

    void setSoftDrop(boolean held) {
        if (mode != Mode.PLAYING) {
            softDropHeld = false;
            return;
        }
        if (held && !softDropHeld) {
            gravityAccumulator = 0;
            if (!collides(activeType, activeRotation, activeX, activeY + 1)) {
                activeY++;
                score++;
                lockTimer = 0;
            }
        }
        softDropHeld = held;
        if (!held) gravityAccumulator = 0;
    }

    void setHorizontal(int direction) {
        if (mode != Mode.PLAYING) {
            leftHeld = rightHeld = false;
            dasTimer = arrTimer = 0;
            return;
        }
        if (direction < 0) {
            if (!leftHeld) {
                leftHeld = true;
                lastHorizontal = -1;
                dasTimer = arrTimer = 0;
                move(-1);
            }
        } else if (direction > 0) {
            if (!rightHeld) {
                rightHeld = true;
                lastHorizontal = 1;
                dasTimer = arrTimer = 0;
                move(1);
            }
        } else {
            leftHeld = rightHeld = false;
            dasTimer = arrTimer = 0;
        }
    }

    void releaseHorizontal(int direction) {
        if (direction < 0) leftHeld = false;
        else if (direction > 0) rightHeld = false;
        if (!leftHeld && !rightHeld) {
            dasTimer = arrTimer = 0;
        } else if (leftHeld) {
            lastHorizontal = -1;
        } else {
            lastHorizontal = 1;
        }
    }

    void toggleSoftDrop() {
        setSoftDrop(!softDropHeld);
    }

    void hardDrop() {
        if (mode != Mode.PLAYING || activeType < 0) return;
        int ghost = ghostY();
        int distance = ghost - activeY;
        if (distance > 0) {
            activeY = ghost;
            score += distance * 2;
            lockTimer = LOCK_DELAY;
            hardDropSerial++;
            listener.onHardDrop(distance);
        }
        lockPiece();
    }

    boolean hold() {
        if (mode != Mode.PLAYING || activeType < 0 || !canHold) return false;
        int current = activeType;
        if (holdType < 0) {
            holdType = current;
            activeType = -1;
            spawnNext();
        } else {
            int swapped = holdType;
            holdType = current;
            spawnPiece(swapped);
        }
        canHold = false;
        listener.onHold();
        return true;
    }

    private void lockPiece() {
        if (mode != Mode.PLAYING || activeType < 0) return;
        lastLockType = activeType;
        lastLockRotation = activeRotation;
        lastLockX = activeX;
        lastLockY = activeY;
        boolean topOut = false;
        for (int i = 0; i < cellCount(activeType); i++) {
            int x = activeX + cellX(activeType, activeRotation, i);
            int y = activeY + cellY(activeType, activeRotation, i);
            if (y < 0) {
                topOut = true;
            } else if (y < ROWS && x >= 0 && x < COLS) {
                board[y][x] = activeType + 1;
            }
        }
        boolean tspin = activeType == 5 && lastActionRotate && isTSpin();
        activeType = -1;
        lockSerial++;
        listener.onLock();
        if (topOut) {
            mode = Mode.OVER;
            overTimer = 0;
            lockTimer = 0;
            softDropHeld = false;
            listener.onGameOver();
            return;
        }

        List<Integer> full = new ArrayList<>();
        for (int y = 0; y < ROWS; y++) {
            boolean rowFull = true;
            for (int x = 0; x < COLS; x++) {
                if (board[y][x] == 0) {
                    rowFull = false;
                    break;
                }
            }
            if (rowFull) full.add(y);
        }
        if (full.isEmpty()) {
            combo = -1;
            mode = Mode.PLAYING;
            spawnNext();
            return;
        }
        clearRows(full, tspin);
    }

    private void clearRows(List<Integer> full, boolean tspin) {
        int count = full.size();
        boolean tetris = count == 4;
        boolean difficult = tetris || tspin;
        boolean b2bBonus = difficult && backToBack;
        if (difficult) backToBack = true;
        else backToBack = false;
        combo++;
        int base;
        if (tspin) {
            base = count == 1 ? 800 : count == 2 ? 1200 : 1600;
        } else {
            base = count == 1 ? 100 : count == 2 ? 300 : count == 3 ? 500 : 800;
        }
        int points = base * level;
        if (b2bBonus) points = Math.round(points * 1.5f);
        if (combo > 0) points += 50 * combo * level;
        score += points;
        lines += count;
        lastClearCount = count;
        lastClearTspin = tspin;
        lastClearTetris = tetris;
        lastClearPoints = points;
        lastClearB2b = b2bBonus ? 1 : 0;
        clearSerial++;
        for (int y : full) clearing[y] = true;
        clearTimer = 0;
        mode = Mode.CLEARING;
        listener.onLineClear(count, tetris, tspin, combo, b2bBonus ? 1 : 0, points);
        int nextLevel = Math.min(MAX_LEVEL, baseLevel + lines / 10);
        if (nextLevel > level) {
            level = nextLevel;
            listener.onLevelUp(level);
        }
    }

    private void finishClear() {
        int write = ROWS - 1;
        for (int y = ROWS - 1; y >= 0; y--) {
            if (clearing[y]) continue;
            if (write != y) System.arraycopy(board[y], 0, board[write], 0, COLS);
            write--;
        }
        for (int y = write; y >= 0; y--) {
            for (int x = 0; x < COLS; x++) board[y][x] = 0;
        }
        for (int y = 0; y < ROWS; y++) clearing[y] = false;
        clearTimer = 0;
        mode = Mode.PLAYING;
        spawnNext();
    }

    private boolean isTSpin() {
        int[][] corners = {{0, 0}, {2, 0}, {0, 2}, {2, 2}};
        int occupied = 0;
        for (int[] corner : corners) {
            int x = activeX + corner[0];
            int y = activeY + corner[1];
            if (x < 0 || x >= COLS || y >= ROWS || (y >= 0 && board[y][x] != 0)) {
                occupied++;
            }
        }
        return occupied >= 3;
    }

    private void spawnNext() {
        ensureQueue(1);
        int type = queue.removeFirst();
        ensureQueue(5);
        spawnPiece(type);
    }

    private void spawnPiece(int type) {
        activeType = type;
        activeRotation = 0;
        activeX = 3;
        activeY = 0;
        pieces++;
        canHold = true;
        lockTimer = 0;
        lockResets = 0;
        gravityAccumulator = 0;
        lastActionRotate = false;
        spawnSerial++;
        if (collides(type, 0, activeX, activeY)) {
            activeType = -1;
            mode = Mode.OVER;
            overTimer = 0;
            listener.onGameOver();
            return;
        }
        listener.onSpawn();
    }

    private void ensureQueue(int wanted) {
        while (queue.size() < wanted) queue.addLast(takeFromBag());
    }

    private int takeFromBag() {
        if (bagIndex >= PIECES) {
            for (int i = 0; i < PIECES; i++) bag[i] = i;
            if (random == null) random = new Random(0x7e7215L);
            for (int i = PIECES - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int tmp = bag[i];
                bag[i] = bag[j];
                bag[j] = tmp;
            }
            bagIndex = 0;
        }
        return bag[bagIndex++];
    }

    int ghostY() {
        if (activeType < 0) return activeY;
        int y = activeY;
        while (!collides(activeType, activeRotation, activeX, y + 1)) y++;
        return y;
    }

    boolean collides(int type, int rotation, int x, int y) {
        int count = cellCount(type);
        for (int i = 0; i < count; i++) {
            int bx = x + cellX(type, rotation, i);
            int by = y + cellY(type, rotation, i);
            if (bx < 0 || bx >= COLS || by >= ROWS) return true;
            if (by >= 0 && board[by][bx] != 0) return true;
        }
        return false;
    }

    private boolean isGrounded() {
        return activeType >= 0
                && collides(activeType, activeRotation, activeX, activeY + 1);
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static int cellX(int type, int rotation, int index) {
        return CELLS[type][rotation][index * 2];
    }

    private static int cellY(int type, int rotation, int index) {
        return CELLS[type][rotation][index * 2 + 1];
    }

    static int cellCount(int type) {
        return CELL_COUNT[type];
    }

    static int cellXAt(int type, int rotation, int index) {
        return cellX(type, rotation, index);
    }

    static int cellYAt(int type, int rotation, int index) {
        return cellY(type, rotation, index);
    }

    int cell(int x, int y) {
        if (x < 0 || x >= COLS || y < 0 || y >= ROWS) return 0;
        return board[y][x];
    }

    void setCellForTest(int x, int y, int value) {
        board[y][x] = value;
    }

    void setActiveForTest(int type, int rotation, int x, int y) {
        activeType = type;
        activeRotation = rotation;
        activeX = x;
        activeY = y;
        mode = Mode.PLAYING;
        lockTimer = 0;
        lockResets = 0;
    }

    void setProgressForTest(int newLines, int newLevel, int newBaseLevel) {
        lines = Math.max(0, newLines);
        level = Math.max(1, Math.min(MAX_LEVEL, newLevel));
        baseLevel = Math.max(1, Math.min(MAX_LEVEL, newBaseLevel));
    }

    int[] bagPiecesForTest(int count) {
        int[] result = new int[count];
        for (int i = 0; i < count; i++) result[i] = takeFromBag();
        return result;
    }

    void resetBagForTest() {
        bagIndex = PIECES;
    }

    int stackHeight() {
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (board[y][x] != 0) return ROWS - y;
            }
        }
        return 0;
    }

    int[] nextTypes(int count) {
        int[] result = new int[Math.min(count, queue.size())];
        int i = 0;
        for (int type : queue) {
            if (i >= result.length) break;
            result[i++] = type;
        }
        return result;
    }

    int nextType(int index) {
        int i = 0;
        for (int type : queue) {
            if (i++ == index) return type;
        }
        return -1;
    }

    int previewCount() {
        return queue.size();
    }

    float gravityInterval() {
        double value = Math.pow(.8 - (level - 1) * .007, level - 1);
        return (float) Math.max(.028, Math.min(1.0, value));
    }

    float lockProgress() {
        return Math.min(1f, lockTimer / LOCK_DELAY);
    }

    float clearProgress() {
        return Math.min(1f, clearTimer / CLEAR_DURATION);
    }

    boolean isClearingRow(int y) {
        return y >= 0 && y < ROWS && clearing[y];
    }

    int visibleClearingCount() {
        int count = 0;
        for (boolean row : clearing) if (row) count++;
        return count;
    }

    float elapsed() {
        return elapsed;
    }

    int score() {
        return score;
    }

    int lines() {
        return lines;
    }

    int level() {
        return level;
    }

    int combo() {
        return combo;
    }

    boolean backToBack() {
        return backToBack;
    }

    int pieces() {
        return pieces;
    }

    int activeType() {
        return activeType;
    }

    int activeRotation() {
        return activeRotation;
    }

    int activeX() {
        return activeX;
    }

    int activeY() {
        return activeY;
    }

    int holdType() {
        return holdType;
    }

    boolean canHold() {
        return canHold;
    }

    boolean softDropHeld() {
        return softDropHeld;
    }

    Mode mode() {
        return mode;
    }

    float overTime() {
        return overTimer;
    }

    int lastClearCount() {
        return lastClearCount;
    }

    boolean lastClearTspin() {
        return lastClearTspin;
    }

    boolean lastClearTetris() {
        return lastClearTetris;
    }

    int spawnSerial() {
        return spawnSerial;
    }

    int lastLockType() {
        return lastLockType;
    }

    int lastLockRotation() {
        return lastLockRotation;
    }

    int lastLockX() {
        return lastLockX;
    }

    int lastLockY() {
        return lastLockY;
    }

    void clearInput() {
        softDropHeld = leftHeld = rightHeld = false;
        dasTimer = arrTimer = 0;
        lastHorizontal = 0;
    }

    void stop() {
        mode = Mode.IDLE;
        activeType = -1;
        clearInput();
    }

    /** Compact save format; every field is validated when restored. */
    String encode() {
        StringBuilder boardText = new StringBuilder(ROWS * COLS);
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) boardText.append((char) ('0' + board[y][x]));
        }
        StringBuilder rows = new StringBuilder();
        for (int y = 0; y < ROWS; y++) {
            if (!clearing[y]) continue;
            if (rows.length() > 0) rows.append(',');
            rows.append(y);
        }
        StringBuilder next = new StringBuilder();
        for (int type : queue) {
            if (next.length() > 0) next.append(',');
            next.append(type);
        }
        StringBuilder bagText = new StringBuilder();
        for (int i = 0; i < PIECES; i++) {
            if (i > 0) bagText.append(',');
            bagText.append(bag[i]);
        }
        return "T1|" + boardText + "|" + activeType + "|" + activeRotation + "|"
                + activeX + "|" + activeY + "|" + holdType + "|" + (canHold ? 1 : 0) + "|"
                + score + "|" + lines + "|" + level + "|" + combo + "|"
                + (backToBack ? 1 : 0) + "|" + pieces + "|" + elapsed + "|"
                + mode.name() + "|" + rows + "|" + clearTimer + "|" + next + "|"
                + bagText + "|" + bagIndex + "|" + overTimer + "|"
                + spawnSerial + "|" + lockSerial + "|" + clearSerial + "|"
                + hardDropSerial + "|" + lastClearCount + "|"
                + (lastClearTspin ? 1 : 0) + "|" + (lastClearTetris ? 1 : 0) + "|"
                + lastClearPoints + "|" + lastClearB2b;
    }

    boolean restore(String encoded) {
        if (encoded == null) return false;
        String[] parts = encoded.split("\\|", -1);
        if (parts.length != 31 || !"T1".equals(parts[0])) return false;
        try {
            String boardText = parts[1];
            if (boardText.length() != ROWS * COLS) return false;
            for (int y = 0; y < ROWS; y++) {
                for (int x = 0; x < COLS; x++) {
                    char c = boardText.charAt(y * COLS + x);
                    if (c < '0' || c > '7') return false;
                    board[y][x] = c - '0';
                }
                clearing[y] = false;
            }
            activeType = Integer.parseInt(parts[2]);
            activeRotation = Integer.parseInt(parts[3]);
            activeX = Integer.parseInt(parts[4]);
            activeY = Integer.parseInt(parts[5]);
            holdType = Integer.parseInt(parts[6]);
            canHold = "1".equals(parts[7]);
            score = Math.max(0, Integer.parseInt(parts[8]));
            lines = Math.max(0, Integer.parseInt(parts[9]));
            level = Math.max(1, Math.min(MAX_LEVEL, Integer.parseInt(parts[10])));
            baseLevel = Math.max(1, level - Math.max(0, lines) / 10);
            combo = Integer.parseInt(parts[11]);
            backToBack = "1".equals(parts[12]);
            pieces = Math.max(0, Integer.parseInt(parts[13]));
            float elapsedValue = Float.parseFloat(parts[14]);
            if (!finite(elapsedValue)) return false;
            elapsed = Math.max(0, elapsedValue);
            mode = Mode.valueOf(parts[15]);
            if (!parts[16].isEmpty()) {
                for (String row : parts[16].split(",")) {
                    int y = Integer.parseInt(row);
                    if (y < 0 || y >= ROWS) return false;
                    clearing[y] = true;
                }
            }
            float clearValue = Float.parseFloat(parts[17]);
            if (!finite(clearValue)) return false;
            clearTimer = Math.max(0, clearValue);
            queue.clear();
            if (!parts[18].isEmpty()) {
                for (String type : parts[18].split(",")) {
                    int value = Integer.parseInt(type);
                    if (value < 0 || value >= PIECES) return false;
                    queue.addLast(value);
                }
            }
            bagIndex = Integer.parseInt(parts[20]);
            int bagCount = 0;
            if (!parts[19].isEmpty()) {
                for (String type : parts[19].split(",")) {
                    if (bagCount >= PIECES) return false;
                    int value = Integer.parseInt(type);
                    if (value < 0 || value >= PIECES) return false;
                    bag[bagCount++] = value;
                }
            }
            if (bagIndex < 0 || bagIndex > PIECES) return false;
            if (bagCount < PIECES) {
                for (int i = 0; i < PIECES; i++) bag[i] = i;
                bagIndex = PIECES;
            }
            float overValue = Float.parseFloat(parts[21]);
            if (!finite(overValue)) return false;
            overTimer = Math.max(0, overValue);
            spawnSerial = Math.max(0, Integer.parseInt(parts[22]));
            lockSerial = Math.max(0, Integer.parseInt(parts[23]));
            clearSerial = Math.max(0, Integer.parseInt(parts[24]));
            hardDropSerial = Math.max(0, Integer.parseInt(parts[25]));
            lastClearCount = Integer.parseInt(parts[26]);
            lastClearTspin = "1".equals(parts[27]);
            lastClearTetris = "1".equals(parts[28]);
            lastClearPoints = Integer.parseInt(parts[29]);
            lastClearB2b = Integer.parseInt(parts[30]);
            if (activeType < -1 || activeType >= PIECES) return false;
            if (activeRotation < 0 || activeRotation > 3) return false;
            if (holdType < -1 || holdType >= PIECES) return false;
            if (mode == Mode.PLAYING && activeType < 0) return false;
            if (mode == Mode.PLAYING && visibleClearingCount() > 0) return false;
            if (mode == Mode.PLAYING
                    && collides(activeType, activeRotation, activeX, activeY)) return false;
            if (mode == Mode.CLEARING && visibleClearingCount() == 0) return false;
            if (mode == Mode.CLEARING && activeType >= 0) return false;
            if (mode == Mode.OVER) activeType = -1;
            softDropHeld = leftHeld = rightHeld = false;
            dasTimer = arrTimer = 0;
            lastActionRotate = false;
            lockTimer = 0;
            lockResets = 0;
            gravityAccumulator = 0;
            random = new Random(elapsed == 0 ? 1 : (long) (elapsed * 1000));
            ensureQueue(5);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
