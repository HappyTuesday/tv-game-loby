package tv.gamelobby.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java rules for 2048 Planet: a 4 x 4 slide-and-merge board with two
 * modes, meteors, star energy, nova bursts, auto rescue and limited undo.
 *
 * <p>Every valid slide follows one deterministic order: slide and merge,
 * shatter or burn down meteors, spawn one tile, check the target, try to spawn
 * a meteor, then check whether the board is stuck (with a full-energy nova
 * rescue). Reaching the target ends the run immediately. The class has no
 * Android dependencies and can be exercised on a desktop JVM.</p>
 */
final class Merge2048Board {
    interface Listener {
        default void onSlide(boolean merged, int mergeCount, int bestMerge, int combo, int gained) {
        }

        default void onInvalid() {
        }

        default void onMeteorSpawned(int x, int y) {
        }

        default void onMeteorShattered(int x, int y, boolean byNova) {
        }

        default void onMeteorExpired(int x, int y) {
        }

        default void onEnergyReady() {
        }

        default void onNova(boolean rescue, int newValue, int meteors) {
        }

        default void onTargetReached(int tile) {
        }

        default void onUndo() {
        }

        default void onGameOver() {
        }
    }

    enum Mode {
        /** Target 2048, late single meteor, two undos, no score bonus. */
        ROAM(2048, 10, 16, 8, 1, 6, 2, 100),
        /** Target 4096, dense double meteors, one undo, 1.25x score. */
        STORM(4096, 20, 10, 4, 2, 6, 1, 125);

        final int target;
        final int fourChance;
        final int meteorStart;
        final int meteorInterval;
        final int maxMeteors;
        final int meteorFuse;
        final int undoLimit;
        final int scorePercent;

        Mode(int target, int fourChance, int meteorStart, int meteorInterval,
                int maxMeteors, int meteorFuse, int undoLimit, int scorePercent) {
            this.target = target;
            this.fourChance = fourChance;
            this.meteorStart = meteorStart;
            this.meteorInterval = meteorInterval;
            this.maxMeteors = maxMeteors;
            this.meteorFuse = meteorFuse;
            this.undoLimit = undoLimit;
            this.scorePercent = scorePercent;
        }
    }

    enum Phase { IDLE, PLAYING, OVER }

    enum Dir { UP, DOWN, LEFT, RIGHT }

    enum Action { NONE, START, SLIDE, INVALID, UNDO, NOVA }

    static final int COLS = 4;
    static final int ROWS = 4;
    static final int CELLS = COLS * ROWS;
    static final int ENERGY_MAX = 100;
    static final int MAX_TILE = 1 << 20;
    static final int MAX_SCORE = 999_999_999;
    static final int METEOR_BONUS = 100;
    static final int COMBO_STEP = 20;
    static final int ENERGY_PER_TIER = 5;
    static final float RESULT_READY_TIME = .55f;

    private static final long DEFAULT_SEED = 0x9E3779B97F4A7C15L;
    private static final float MAX_ELAPSED = 604800f;

    static final class Cell {
        final int x;
        final int y;

        Cell(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    static final class TileMove {
        final int fromX;
        final int fromY;
        final int toX;
        final int toY;
        final int value;
        final boolean merged;

        TileMove(int fromX, int fromY, int toX, int toY, int value, boolean merged) {
            this.fromX = fromX;
            this.fromY = fromY;
            this.toX = toX;
            this.toY = toY;
            this.value = value;
            this.merged = merged;
        }
    }

    /**
     * Immutable description of the most recent action, used by the renderer to
     * animate a slide without duplicating any rule logic.
     */
    static final class MoveResult {
        final Action action;
        final Dir dir;
        final int[] fromGrid;
        final int[] fromMeteors;
        final List<TileMove> moves;
        final int spawnX;
        final int spawnY;
        final int spawnValue;
        final int meteorSpawnX;
        final int meteorSpawnY;
        final List<Cell> shattered;
        final List<Cell> expired;
        final int novaX;
        final int novaY;
        final int novaOldValue;
        final int novaNewValue;
        final boolean rescue;
        final int gained;
        final int baseGain;
        final int comboGain;
        final int meteorGain;
        final int novaGain;
        final int comboAfter;
        final int mergeCount;
        final int bestMerge;
        final boolean targetReachedNow;
        final boolean gameOver;

        static final class Draft {
            Action action = Action.NONE;
            Dir dir;
            int[] fromGrid = new int[CELLS];
            int[] fromMeteors = new int[CELLS];
            List<TileMove> moves = new ArrayList<>();
            int spawnX = -1;
            int spawnY = -1;
            int spawnValue;
            int meteorSpawnX = -1;
            int meteorSpawnY = -1;
            List<Cell> shattered = new ArrayList<>();
            List<Cell> expired = new ArrayList<>();
            int novaX = -1;
            int novaY = -1;
            int novaOldValue;
            int novaNewValue;
            boolean rescue;
            int gained;
            int baseGain;
            int comboGain;
            int meteorGain;
            int novaGain;
            int comboAfter;
            int mergeCount;
            int bestMerge;
            boolean targetReachedNow;
            boolean gameOver;
        }

        private MoveResult(Draft d) {
            action = d.action;
            dir = d.dir;
            fromGrid = d.fromGrid.clone();
            fromMeteors = d.fromMeteors.clone();
            moves = Collections.unmodifiableList(new ArrayList<>(d.moves));
            spawnX = d.spawnX;
            spawnY = d.spawnY;
            spawnValue = d.spawnValue;
            meteorSpawnX = d.meteorSpawnX;
            meteorSpawnY = d.meteorSpawnY;
            shattered = Collections.unmodifiableList(new ArrayList<>(d.shattered));
            expired = Collections.unmodifiableList(new ArrayList<>(d.expired));
            novaX = d.novaX;
            novaY = d.novaY;
            novaOldValue = d.novaOldValue;
            novaNewValue = d.novaNewValue;
            rescue = d.rescue;
            gained = d.gained;
            baseGain = d.baseGain;
            comboGain = d.comboGain;
            meteorGain = d.meteorGain;
            novaGain = d.novaGain;
            comboAfter = d.comboAfter;
            mergeCount = d.mergeCount;
            bestMerge = d.bestMerge;
            targetReachedNow = d.targetReachedNow;
            gameOver = d.gameOver;
        }

        static MoveResult none() {
            return new MoveResult(new Draft());
        }

        static MoveResult start() {
            Draft d = new Draft();
            d.action = Action.START;
            return new MoveResult(d);
        }

        static MoveResult invalid(Dir dir, int[] fromGrid, int[] fromMeteors) {
            Draft d = new Draft();
            d.action = Action.INVALID;
            d.dir = dir;
            d.fromGrid = fromGrid;
            d.fromMeteors = fromMeteors;
            return new MoveResult(d);
        }

        static MoveResult undo(int[] fromGrid, int[] fromMeteors, int comboAfter) {
            Draft d = new Draft();
            d.action = Action.UNDO;
            d.fromGrid = fromGrid;
            d.fromMeteors = fromMeteors;
            d.comboAfter = comboAfter;
            return new MoveResult(d);
        }
    }

    private static final class Snapshot {
        int[] grid;
        int[] meteor;
        long rngState;
        int rawScore;
        int highestTile;
        int moves;
        int combo;
        int maxCombo;
        int energy;
        int meteorsShattered;
    }

    private static final class LineTile {
        final int x;
        final int y;
        final int value;

        LineTile(int x, int y, int value) {
            this.x = x;
            this.y = y;
            this.value = value;
        }
    }

    private static final class OutTile {
        int value;
        boolean merged;
        final List<LineTile> sources = new ArrayList<>(2);

        OutTile(int value) {
            this.value = value;
        }
    }

    private static final class SlideSim {
        final int[][] next = new int[ROWS][COLS];
        final boolean[][] mergedAt = new boolean[ROWS][COLS];
        final List<TileMove> moves = new ArrayList<>();
        int baseGain;
        int mergeCount;
        int bestMerge;
        int energyGain;
        boolean changed;
    }

    private static final class NovaEffect {
        final List<Cell> cells = new ArrayList<>();
        int meteors;
        int meteorGain;
        int novaGain;
        int x = -1;
        int y = -1;
        int oldValue;
        int newValue;
    }

    private final Listener listener;
    private final List<Snapshot> undoStack = new ArrayList<>();

    private int[][] grid = new int[ROWS][COLS];
    private int[][] meteor = new int[ROWS][COLS];
    private Mode mode = Mode.ROAM;
    private Phase phase = Phase.IDLE;
    private long rngState = DEFAULT_SEED;
    private int rawScore;
    private int highestTile;
    private int moves;
    private int combo;
    private int maxCombo;
    private int energy;
    private int undosLeft = Mode.ROAM.undoLimit;
    private int meteorsShattered;
    private float elapsed;
    private float overTime;
    private int actionSerial;
    private MoveResult lastResult = MoveResult.none();

    Merge2048Board(Listener listener) {
        this.listener = listener;
    }

    // --- lifecycle ---------------------------------------------------------

    /** Selects a mode on the title screen; only allowed while idle. */
    void selectMode(Mode next) {
        if (phase != Phase.IDLE || next == null) return;
        mode = next;
        undosLeft = next.undoLimit;
    }

    /** Starts a new run in the currently selected mode with a fresh initial pair. */
    void start(long seed, Mode runMode) {
        mode = runMode == null ? Mode.ROAM : runMode;
        phase = Phase.PLAYING;
        grid = new int[ROWS][COLS];
        meteor = new int[ROWS][COLS];
        undoStack.clear();
        rngState = seed == 0 ? DEFAULT_SEED : seed;
        rawScore = 0;
        highestTile = 0;
        moves = 0;
        combo = 0;
        maxCombo = 0;
        energy = 0;
        undosLeft = mode.undoLimit;
        meteorsShattered = 0;
        elapsed = 0f;
        overTime = 0f;
        spawnInitialTile();
        spawnInitialTile();
        lastResult = MoveResult.start();
        actionSerial++;
    }

    /** Advances elapsed time while playing and the result transition while over. */
    void update(float dt) {
        if (!(dt > 0f)) return;
        if (dt > 1f) dt = 1f;
        if (phase == Phase.PLAYING) {
            elapsed = Math.min(MAX_ELAPSED, elapsed + dt);
        } else if (phase == Phase.OVER) {
            overTime = Math.min(10f, overTime + dt);
        }
    }

    // --- actions -----------------------------------------------------------

    boolean slide(Dir dir) {
        if (phase != Phase.PLAYING || dir == null) return false;
        SlideSim sim = simulate(grid, meteor, dir);
        int[] fromGrid = flatten(grid);
        int[] fromMeteors = flatten(meteor);
        if (!sim.changed) {
            actionSerial++;
            lastResult = MoveResult.invalid(dir, fromGrid, fromMeteors);
            listener.onInvalid();
            return false;
        }

        int beforeScore = score();
        Snapshot history = takeSnapshot();
        if (undosLeft > 0) {
            while (undoStack.size() >= undosLeft) undoStack.remove(0);
            undoStack.add(history);
        }

        grid = sim.next;
        int mergeCount = sim.mergeCount;
        int comboAfter = mergeCount > 0 ? combo + 1 : 0;
        long comboRaw = (long) COMBO_STEP * comboAfter * mergeCount;
        int comboGain = comboRaw > MAX_SCORE ? MAX_SCORE : (int) comboRaw;
        combo = comboAfter;
        maxCombo = Math.max(maxCombo, comboAfter);
        rawScore = addRaw(rawScore, sim.baseGain);
        rawScore = addRaw(rawScore, comboGain);
        int energyBefore = energy;
        energy = (int) Math.min(ENERGY_MAX, (long) energy + sim.energyGain);
        moves++;
        highestTile = Math.max(highestTile, maxGrid(grid));

        List<Cell> adjacentShattered = new ArrayList<>();
        List<Cell> expired = new ArrayList<>();
        int adjacentMeteorGain = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (meteor[y][x] > 0 && adjacentToMerged(sim.mergedAt, x, y)) {
                    meteor[y][x] = 0;
                    adjacentShattered.add(new Cell(x, y));
                    adjacentMeteorGain = addRaw(adjacentMeteorGain, METEOR_BONUS);
                    meteorsShattered = addRaw(meteorsShattered, 1);
                }
            }
        }
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (meteor[y][x] > 0) {
                    meteor[y][x]--;
                    if (meteor[y][x] == 0) expired.add(new Cell(x, y));
                }
            }
        }
        rawScore = addRaw(rawScore, adjacentMeteorGain);

        int spawnX = -1;
        int spawnY = -1;
        int spawnValue = 0;
        int spawnIndex = chooseEmptyIndex();
        if (spawnIndex >= 0) {
            spawnX = spawnIndex % COLS;
            spawnY = spawnIndex / COLS;
            spawnValue = nextInt(100) < mode.fourChance ? 4 : 2;
            grid[spawnY][spawnX] = spawnValue;
            highestTile = Math.max(highestTile, spawnValue);
        }

        boolean targetNow = false;
        boolean gameOver = false;
        boolean rescue = false;
        NovaEffect nova = null;
        int meteorSpawnX = -1;
        int meteorSpawnY = -1;

        if (highestTile >= mode.target) {
            targetNow = true;
            gameOver = true;
            phase = Phase.OVER;
            overTime = 0f;
            undoStack.clear();
        } else {
            if (moves >= mode.meteorStart
                    && (moves - mode.meteorStart) % mode.meteorInterval == 0
                    && meteorCount() < mode.maxMeteors
                    && countEmpty() >= 3) {
                int index = chooseEmptyIndex();
                if (index >= 0) {
                    int mx = index % COLS;
                    int my = index / COLS;
                    meteor[my][mx] = mode.meteorFuse;
                    if (hasMove()) {
                        meteorSpawnX = mx;
                        meteorSpawnY = my;
                    } else {
                        meteor[my][mx] = 0;
                    }
                }
            }
            if (!hasMove()) {
                if (energy >= ENERGY_MAX) {
                    rescue = true;
                    nova = applyNovaEffect();
                    energy = 0;
                    undoStack.clear();
                    if (highestTile >= mode.target) {
                        targetNow = true;
                        gameOver = true;
                        phase = Phase.OVER;
                        overTime = 0f;
                    } else if (!hasMove()) {
                        gameOver = true;
                        phase = Phase.OVER;
                        overTime = 0f;
                    }
                } else {
                    gameOver = true;
                    phase = Phase.OVER;
                    overTime = 0f;
                    undoStack.clear();
                }
            }
        }

        List<Cell> shattered = new ArrayList<>(adjacentShattered);
        int meteorGain = adjacentMeteorGain;
        int novaGain = 0;
        int novaX = -1;
        int novaY = -1;
        int novaOldValue = 0;
        int novaNewValue = 0;
        if (nova != null) {
            shattered.addAll(nova.cells);
            meteorGain = addRaw(meteorGain, nova.meteorGain);
            novaGain = nova.novaGain;
            novaX = nova.x;
            novaY = nova.y;
            novaOldValue = nova.oldValue;
            novaNewValue = nova.newValue;
        }
        int gained = score() - beforeScore;

        MoveResult.Draft draft = new MoveResult.Draft();
        draft.action = Action.SLIDE;
        draft.dir = dir;
        draft.fromGrid = fromGrid;
        draft.fromMeteors = fromMeteors;
        draft.moves = sim.moves;
        draft.spawnX = spawnX;
        draft.spawnY = spawnY;
        draft.spawnValue = spawnValue;
        draft.meteorSpawnX = meteorSpawnX;
        draft.meteorSpawnY = meteorSpawnY;
        draft.shattered = shattered;
        draft.expired = expired;
        draft.novaX = novaX;
        draft.novaY = novaY;
        draft.novaOldValue = novaOldValue;
        draft.novaNewValue = novaNewValue;
        draft.rescue = rescue;
        draft.gained = gained;
        draft.baseGain = sim.baseGain;
        draft.comboGain = comboGain;
        draft.meteorGain = meteorGain;
        draft.novaGain = novaGain;
        draft.comboAfter = comboAfter;
        draft.mergeCount = mergeCount;
        draft.bestMerge = sim.bestMerge;
        draft.targetReachedNow = targetNow;
        draft.gameOver = gameOver;
        actionSerial++;
        lastResult = new MoveResult(draft);

        listener.onSlide(mergeCount > 0, mergeCount, sim.bestMerge, comboAfter, gained);
        if (meteorSpawnX >= 0) listener.onMeteorSpawned(meteorSpawnX, meteorSpawnY);
        for (Cell cell : adjacentShattered) {
            listener.onMeteorShattered(cell.x, cell.y, false);
        }
        if (nova != null) {
            for (Cell cell : nova.cells) {
                listener.onMeteorShattered(cell.x, cell.y, true);
            }
            listener.onNova(true, nova.newValue, nova.meteors);
        }
        for (Cell cell : expired) {
            listener.onMeteorExpired(cell.x, cell.y);
        }
        if (targetNow) listener.onTargetReached(highestTile);
        if (!rescue && !gameOver && energyBefore < ENERGY_MAX && energy >= ENERGY_MAX) {
            listener.onEnergyReady();
        }
        if (gameOver) listener.onGameOver();
        return true;
    }

    boolean undo() {
        if (phase != Phase.PLAYING || undosLeft <= 0 || undoStack.isEmpty()) return false;
        int[] fromGrid = flatten(grid);
        int[] fromMeteors = flatten(meteor);
        Snapshot snapshot = undoStack.remove(undoStack.size() - 1);
        grid = inflate(snapshot.grid);
        meteor = inflate(snapshot.meteor);
        rngState = snapshot.rngState;
        rawScore = snapshot.rawScore;
        highestTile = snapshot.highestTile;
        moves = snapshot.moves;
        combo = snapshot.combo;
        maxCombo = snapshot.maxCombo;
        energy = snapshot.energy;
        meteorsShattered = snapshot.meteorsShattered;
        undosLeft--;
        if (undosLeft == 0) undoStack.clear();
        overTime = 0f;
        actionSerial++;
        lastResult = MoveResult.undo(fromGrid, fromMeteors, combo);
        listener.onUndo();
        return true;
    }

    boolean useNova() {
        if (phase != Phase.PLAYING || energy < ENERGY_MAX) return false;
        int[] fromGrid = flatten(grid);
        int[] fromMeteors = flatten(meteor);
        int beforeScore = score();
        undoStack.clear();
        NovaEffect nova = applyNovaEffect();
        boolean targetNow = highestTile >= mode.target;
        boolean gameOver = targetNow;
        if (!gameOver && !hasMove()) {
            // The burst can remove the only equal neighbours (or the board may
            // already be packed); with energy spent and history cleared there
            // would otherwise be no way to move or finish. End the run like any
            // other dead board instead of leaving an unrecoverable PLAYING state.
            gameOver = true;
        }
        if (gameOver) {
            phase = Phase.OVER;
            overTime = 0f;
            undoStack.clear();
        }
        int gained = score() - beforeScore;

        MoveResult.Draft draft = new MoveResult.Draft();
        draft.action = Action.NOVA;
        draft.fromGrid = fromGrid;
        draft.fromMeteors = fromMeteors;
        draft.shattered = nova.cells;
        draft.novaX = nova.x;
        draft.novaY = nova.y;
        draft.novaOldValue = nova.oldValue;
        draft.novaNewValue = nova.newValue;
        draft.gained = gained;
        draft.meteorGain = nova.meteorGain;
        draft.novaGain = nova.novaGain;
        draft.comboAfter = combo;
        draft.targetReachedNow = targetNow;
        draft.gameOver = gameOver;
        actionSerial++;
        lastResult = new MoveResult(draft);

        for (Cell cell : nova.cells) {
            listener.onMeteorShattered(cell.x, cell.y, true);
        }
        listener.onNova(false, nova.newValue, nova.meteors);
        if (targetNow) listener.onTargetReached(highestTile);
        if (gameOver) listener.onGameOver();
        return true;
    }

    // --- queries -----------------------------------------------------------

    Mode mode() {
        return mode;
    }

    Phase phase() {
        return phase;
    }

    boolean won() {
        return phase == Phase.OVER && highestTile >= mode.target;
    }

    int target() {
        return mode.target;
    }

    int score() {
        long finalScore = (long) rawScore * mode.scorePercent / 100;
        return (int) Math.min(MAX_SCORE, finalScore);
    }

    int rawScore() {
        return rawScore;
    }

    int highestTile() {
        return highestTile;
    }

    int moves() {
        return moves;
    }

    int combo() {
        return combo;
    }

    int maxCombo() {
        return maxCombo;
    }

    int energy() {
        return energy;
    }

    int undosLeft() {
        return undosLeft;
    }

    int undoLimit() {
        return mode.undoLimit;
    }

    /** True when a stored slide can be rewound right now. */
    boolean canUndo() {
        return phase == Phase.PLAYING && undosLeft > 0 && !undoStack.isEmpty();
    }

    int maxMeteors() {
        return mode.maxMeteors;
    }

    int meteorFuse() {
        return mode.meteorFuse;
    }

    int meteorsShattered() {
        return meteorsShattered;
    }

    int meteorCount() {
        int count = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (meteor[y][x] > 0) count++;
            }
        }
        return count;
    }

    int grid(int x, int y) {
        return grid[y][x];
    }

    int meteorLife(int x, int y) {
        return meteor[y][x];
    }

    float elapsed() {
        return elapsed;
    }

    float overTime() {
        return overTime;
    }

    int actionSerial() {
        return actionSerial;
    }

    MoveResult lastResult() {
        return lastResult;
    }

    /** True when at least one direction can still move or merge a tile. */
    boolean hasMove() {
        for (Dir dir : Dir.values()) {
            if (simulate(grid, meteor, dir).changed) return true;
        }
        return false;
    }

    /**
     * Flat-array equivalent of {@link #hasMove()} used by restore validation.
     * A legal slide exists exactly when a tile has a non-meteor neighbour that is
     * empty or holds the same value.
     */
    private static boolean canMove(int[] cells, int[] meteors) {
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                int index = y * COLS + x;
                int value = cells[index];
                if (value <= 0 || meteors[index] > 0) continue;
                if (x + 1 < COLS && canEnter(cells, meteors, index + 1, value)) return true;
                if (x > 0 && canEnter(cells, meteors, index - 1, value)) return true;
                if (y + 1 < ROWS && canEnter(cells, meteors, index + COLS, value)) return true;
                if (y > 0 && canEnter(cells, meteors, index - COLS, value)) return true;
            }
        }
        return false;
    }

    private static boolean canEnter(int[] cells, int[] meteors, int index, int value) {
        return meteors[index] == 0 && (cells[index] == 0 || cells[index] == value);
    }

    // --- simulation --------------------------------------------------------

    private static SlideSim simulate(int[][] cells, int[][] meteors, Dir dir) {
        SlideSim sim = new SlideSim();
        for (int line = 0; line < ROWS; line++) {
            int cursor = 0;
            while (cursor < COLS) {
                while (cursor < COLS && meteorAt(meteors, dir, line, cursor)) cursor++;
                int end = cursor;
                while (end < COLS && !meteorAt(meteors, dir, line, end)) end++;
                if (end > cursor) simulateSegment(cells, dir, line, cursor, end, sim);
                cursor = end;
                if (end < COLS) cursor++;
            }
        }
        sim.changed = sim.mergeCount > 0 || !sim.moves.isEmpty();
        return sim;
    }

    private static void simulateSegment(int[][] cells, Dir dir, int line, int start, int end,
            SlideSim sim) {
        List<LineTile> tiles = new ArrayList<>();
        for (int index = start; index < end; index++) {
            int x = lineX(dir, line, index);
            int y = lineY(dir, line, index);
            int value = cells[y][x];
            if (value > 0) tiles.add(new LineTile(x, y, value));
        }
        if (tiles.isEmpty()) return;
        List<OutTile> outs = new ArrayList<>();
        for (LineTile tile : tiles) {
            OutTile last = outs.isEmpty() ? null : outs.get(outs.size() - 1);
            if (last != null && !last.merged && last.value == tile.value
                    && last.value < MAX_TILE) {
                last.merged = true;
                last.value *= 2;
                last.sources.add(tile);
            } else {
                OutTile out = new OutTile(tile.value);
                out.sources.add(tile);
                outs.add(out);
            }
        }
        for (int slot = 0; slot < outs.size(); slot++) {
            int destIndex = start + slot;
            int destX = lineX(dir, line, destIndex);
            int destY = lineY(dir, line, destIndex);
            OutTile out = outs.get(slot);
            sim.next[destY][destX] = out.value;
            if (out.merged) {
                sim.mergedAt[destY][destX] = true;
                sim.mergeCount++;
                sim.baseGain = addRaw(sim.baseGain, out.value);
                sim.energyGain = addRaw(sim.energyGain, ENERGY_PER_TIER * tier(out.value));
                sim.bestMerge = Math.max(sim.bestMerge, out.value);
                for (LineTile source : out.sources) {
                    sim.moves.add(new TileMove(source.x, source.y, destX, destY,
                            source.value, true));
                }
            } else {
                LineTile source = out.sources.get(0);
                if (source.x != destX || source.y != destY) {
                    sim.moves.add(new TileMove(source.x, source.y, destX, destY,
                            source.value, false));
                }
            }
        }
    }

    private static boolean meteorAt(int[][] meteors, Dir dir, int line, int index) {
        return meteors[lineY(dir, line, index)][lineX(dir, line, index)] > 0;
    }

    private static int lineX(Dir dir, int line, int index) {
        switch (dir) {
            case LEFT:
                return index;
            case RIGHT:
                return COLS - 1 - index;
            case UP:
            case DOWN:
                return line;
            default:
                return index;
        }
    }

    private static int lineY(Dir dir, int line, int index) {
        switch (dir) {
            case UP:
                return index;
            case DOWN:
                return ROWS - 1 - index;
            case LEFT:
            case RIGHT:
                return line;
            default:
                return line;
        }
    }

    private static boolean adjacentToMerged(boolean[][] mergedAt, int x, int y) {
        if (x > 0 && mergedAt[y][x - 1]) return true;
        if (x + 1 < COLS && mergedAt[y][x + 1]) return true;
        if (y > 0 && mergedAt[y - 1][x]) return true;
        return y + 1 < ROWS && mergedAt[y + 1][x];
    }

    private NovaEffect applyNovaEffect() {
        NovaEffect out = new NovaEffect();
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (meteor[y][x] > 0) {
                    meteor[y][x] = 0;
                    out.cells.add(new Cell(x, y));
                    out.meteors++;
                    out.meteorGain = addRaw(out.meteorGain, METEOR_BONUS);
                    meteorsShattered = addRaw(meteorsShattered, 1);
                }
            }
        }
        int minValue = Integer.MAX_VALUE;
        int minX = -1;
        int minY = -1;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                int value = grid[y][x];
                if (value > 0 && value < minValue) {
                    minValue = value;
                    minX = x;
                    minY = y;
                }
            }
        }
        if (minX >= 0 && minValue < MAX_TILE) {
            int newValue = minValue * 2;
            grid[minY][minX] = newValue;
            out.x = minX;
            out.y = minY;
            out.oldValue = minValue;
            out.newValue = newValue;
            out.novaGain = newValue;
            highestTile = Math.max(highestTile, newValue);
        }
        energy = 0;
        rawScore = addRaw(rawScore, out.meteorGain);
        rawScore = addRaw(rawScore, out.novaGain);
        return out;
    }

    // --- spawning ----------------------------------------------------------

    private void spawnInitialTile() {
        int index = chooseEmptyIndex();
        if (index < 0) return;
        int x = index % COLS;
        int y = index / COLS;
        int value = nextInt(100) < mode.fourChance ? 4 : 2;
        grid[y][x] = value;
        highestTile = Math.max(highestTile, value);
    }

    private int chooseEmptyIndex() {
        int empty = countEmpty();
        if (empty <= 0) return -1;
        int target = nextInt(empty);
        int seen = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (grid[y][x] == 0 && meteor[y][x] == 0) {
                    if (seen == target) return y * COLS + x;
                    seen++;
                }
            }
        }
        return -1;
    }

    private int countEmpty() {
        int empty = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (grid[y][x] == 0 && meteor[y][x] == 0) empty++;
            }
        }
        return empty;
    }

    private int nextInt(int bound) {
        if (bound <= 0) return 0;
        // xorshift64*; a non-zero state never becomes zero.
        long state = rngState;
        state ^= state >>> 12;
        state ^= state << 25;
        state ^= state >>> 27;
        rngState = state;
        long value = (state * 0x2545F4914F6CDD1DL) >>> 1;
        return (int) (value % bound);
    }

    // --- persistence -------------------------------------------------------

    String encode() {
        StringBuilder out = new StringBuilder(160);
        out.append("M2048|1|").append(mode.name()).append('|').append(phase.name()).append('|');
        appendFlat(out, flatten(grid));
        out.append('|');
        appendFlat(out, flatten(meteor));
        out.append('|').append(rngState)
                .append('|').append(rawScore)
                .append('|').append(highestTile)
                .append('|').append(moves)
                .append('|').append(combo)
                .append('|').append(maxCombo)
                .append('|').append(energy)
                .append('|').append(undosLeft)
                .append('|').append(meteorsShattered)
                .append('|').append(Float.toString(elapsed))
                .append('|');
        int count = phase == Phase.PLAYING ? undoStack.size() : 0;
        out.append(count);
        for (int i = 0; i < count; i++) {
            Snapshot snapshot = undoStack.get(i);
            out.append('|');
            appendFlat(out, snapshot.grid);
            out.append(';');
            appendFlat(out, snapshot.meteor);
            out.append(';').append(snapshot.rngState)
                    .append(';').append(snapshot.rawScore)
                    .append(';').append(snapshot.highestTile)
                    .append(';').append(snapshot.moves)
                    .append(';').append(snapshot.combo)
                    .append(';').append(snapshot.maxCombo)
                    .append(';').append(snapshot.energy)
                    .append(';').append(snapshot.meteorsShattered);
        }
        return out.toString();
    }

    boolean restore(String encoded) {
        if (encoded == null) return false;
        String[] parts = encoded.split("\\|", -1);
        if (parts.length < 17 || !"M2048".equals(parts[0]) || !"1".equals(parts[1])) return false;
        Mode parsedMode;
        Phase parsedPhase;
        try {
            parsedMode = Mode.valueOf(parts[2]);
            parsedPhase = Phase.valueOf(parts[3]);
        } catch (IllegalArgumentException e) {
            return false;
        }
        int[] parsedGrid = parseTileGrid(parts[4]);
        int[] parsedMeteor = parseMeteorGrid(parts[5], parsedMode);
        if (parsedGrid == null || parsedMeteor == null || anyOverlap(parsedGrid, parsedMeteor)) {
            return false;
        }
        long parsedRng;
        int parsedRaw;
        int parsedHighest;
        int parsedMoves;
        int parsedCombo;
        int parsedMaxCombo;
        int parsedEnergy;
        int parsedUndosLeft;
        int parsedShattered;
        int parsedUndoCount;
        float parsedElapsed;
        try {
            parsedRng = Long.parseLong(parts[6]);
            parsedRaw = Integer.parseInt(parts[7]);
            parsedHighest = Integer.parseInt(parts[8]);
            parsedMoves = Integer.parseInt(parts[9]);
            parsedCombo = Integer.parseInt(parts[10]);
            parsedMaxCombo = Integer.parseInt(parts[11]);
            parsedEnergy = Integer.parseInt(parts[12]);
            parsedUndosLeft = Integer.parseInt(parts[13]);
            parsedShattered = Integer.parseInt(parts[14]);
            parsedElapsed = Float.parseFloat(parts[15]);
            parsedUndoCount = Integer.parseInt(parts[16]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (parsedRng == 0) return false;
        if (!finite(parsedElapsed) || parsedElapsed < 0f || parsedElapsed > MAX_ELAPSED) {
            return false;
        }
        if (parsedRaw < 0 || parsedRaw > MAX_SCORE) return false;
        if (parsedMoves < 0 || parsedCombo < 0 || parsedMaxCombo < 0
                || parsedCombo > parsedMaxCombo || parsedMaxCombo > parsedMoves) {
            return false;
        }
        if (parsedEnergy < 0 || parsedEnergy > ENERGY_MAX) return false;
        if (parsedUndosLeft < 0 || parsedUndosLeft > parsedMode.undoLimit) return false;
        if (parsedShattered < 0) return false;
        if (parsedUndoCount < 0 || parsedUndoCount > parsedMode.undoLimit
                || parsedUndoCount > parsedUndosLeft) {
            return false;
        }
        if (parts.length != 17 + parsedUndoCount) return false;
        if (parsedHighest < 0 || parsedHighest > MAX_TILE
                || (parsedHighest != 0 && !isPowerOfTwo(parsedHighest))) {
            return false;
        }
        int tileCount = 0;
        int maxTile = 0;
        for (int value : parsedGrid) {
            if (value > 0) {
                tileCount++;
                maxTile = Math.max(maxTile, value);
            }
        }
        int meteorCount = 0;
        for (int fuse : parsedMeteor) {
            if (fuse > 0) meteorCount++;
        }
        if (meteorCount > parsedMode.maxMeteors) return false;

        if (parsedPhase == Phase.IDLE) {
            if (tileCount != 0 || meteorCount != 0 || parsedHighest != 0 || parsedRaw != 0
                    || parsedMoves != 0 || parsedCombo != 0 || parsedMaxCombo != 0
                    || parsedEnergy != 0 || parsedShattered != 0 || parsedElapsed != 0f
                    || parsedUndoCount != 0 || parsedUndosLeft != parsedMode.undoLimit) {
                return false;
            }
        } else {
            if (tileCount == 0 || parsedHighest != maxTile) return false;
            if (parsedPhase == Phase.PLAYING) {
                if (parsedHighest >= parsedMode.target) return false;
                // A live board always has at least one legal slide; a save with
                // none would recreate the old star-burst deadlock on restore.
                if (!canMove(parsedGrid, parsedMeteor)) return false;
            }
            if (parsedPhase == Phase.OVER) {
                if (parsedMoves < 1 || parsedUndoCount != 0) return false;
                // Reaching the target is allowed to leave moves on the board; a
                // loss must actually have no legal slide.
                if (parsedHighest < parsedMode.target
                        && canMove(parsedGrid, parsedMeteor)) {
                    return false;
                }
            }
        }

        List<Snapshot> parsedStack = new ArrayList<>();
        int previousMoves = -1;
        for (int i = 0; i < parsedUndoCount; i++) {
            Snapshot snapshot = parseSnapshot(parts[17 + i], parsedMode);
            if (snapshot == null) return false;
            if (snapshot.moves >= parsedMoves || snapshot.moves <= previousMoves) return false;
            previousMoves = snapshot.moves;
            parsedStack.add(snapshot);
        }

        mode = parsedMode;
        phase = parsedPhase;
        grid = inflate(parsedGrid);
        meteor = inflate(parsedMeteor);
        rngState = parsedRng;
        rawScore = parsedRaw;
        highestTile = parsedHighest;
        moves = parsedMoves;
        combo = parsedCombo;
        maxCombo = parsedMaxCombo;
        energy = parsedEnergy;
        undosLeft = parsedUndosLeft;
        meteorsShattered = parsedShattered;
        elapsed = parsedElapsed;
        overTime = parsedPhase == Phase.OVER ? 1f : 0f;
        undoStack.clear();
        undoStack.addAll(parsedStack);
        actionSerial = 0;
        lastResult = MoveResult.none();
        return true;
    }

    private static Snapshot parseSnapshot(String text, Mode mode) {
        String[] parts = text.split(";", -1);
        if (parts.length != 10) return null;
        int[] cells = parseTileGrid(parts[0]);
        int[] meteors = parseMeteorGrid(parts[1], mode);
        if (cells == null || meteors == null || anyOverlap(cells, meteors)) return null;
        long rng;
        int raw;
        int highest;
        int moves;
        int combo;
        int maxCombo;
        int energy;
        int shattered;
        try {
            rng = Long.parseLong(parts[2]);
            raw = Integer.parseInt(parts[3]);
            highest = Integer.parseInt(parts[4]);
            moves = Integer.parseInt(parts[5]);
            combo = Integer.parseInt(parts[6]);
            maxCombo = Integer.parseInt(parts[7]);
            energy = Integer.parseInt(parts[8]);
            shattered = Integer.parseInt(parts[9]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (rng == 0 || raw < 0 || raw > MAX_SCORE || shattered < 0) return null;
        if (moves < 0 || combo < 0 || maxCombo < 0 || combo > maxCombo || maxCombo > moves) {
            return null;
        }
        if (energy < 0 || energy > ENERGY_MAX) return null;
        int tileCount = 0;
        int maxTile = 0;
        for (int value : cells) {
            if (value > 0) {
                tileCount++;
                maxTile = Math.max(maxTile, value);
            }
        }
        if (tileCount == 0 || highest != maxTile || !isPowerOfTwo(highest)
                || highest >= mode.target) {
            return null;
        }
        int meteorCount = 0;
        for (int fuse : meteors) {
            if (fuse > 0) meteorCount++;
        }
        if (meteorCount > mode.maxMeteors) return null;
        Snapshot snapshot = new Snapshot();
        snapshot.grid = cells;
        snapshot.meteor = meteors;
        snapshot.rngState = rng;
        snapshot.rawScore = raw;
        snapshot.highestTile = highest;
        snapshot.moves = moves;
        snapshot.combo = combo;
        snapshot.maxCombo = maxCombo;
        snapshot.energy = energy;
        snapshot.meteorsShattered = shattered;
        return snapshot;
    }

    private static int[] parseTileGrid(String text) {
        String[] parts = text.split(",", -1);
        if (parts.length != CELLS) return null;
        int[] values = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            int value;
            try {
                value = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (value != 0 && (!isPowerOfTwo(value) || value > MAX_TILE)) return null;
            values[i] = value;
        }
        return values;
    }

    private static int[] parseMeteorGrid(String text, Mode mode) {
        String[] parts = text.split(",", -1);
        if (parts.length != CELLS) return null;
        int[] values = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            int value;
            try {
                value = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (value < 0 || value > mode.meteorFuse) return null;
            values[i] = value;
        }
        return values;
    }

    private static boolean anyOverlap(int[] cells, int[] meteors) {
        for (int i = 0; i < CELLS; i++) {
            if (cells[i] > 0 && meteors[i] > 0) return true;
        }
        return false;
    }

    private static void appendFlat(StringBuilder out, int[] values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(',');
            out.append(values[i]);
        }
    }

    // --- test hooks --------------------------------------------------------

    /**
     * Test-only shortcut that installs a playable position without random
     * spawns. The app never calls this; JVM checks use it to exercise slide,
     * meteor, nova, rescue and undo branches with exact boards.
     */
    void loadForTest(int[] cells, int[] meteors, int rawScore, int moves, int energy,
            int undosLeft, long rngState) {
        if (phase != Phase.PLAYING && phase != Phase.IDLE) {
            throw new IllegalStateException("loadForTest requires IDLE or PLAYING");
        }
        if (cells == null || meteors == null || cells.length != CELLS
                || meteors.length != CELLS) {
            throw new IllegalArgumentException("loadForTest requires 16 cells");
        }
        grid = inflate(cells);
        meteor = inflate(meteors);
        this.rawScore = Math.max(0, Math.min(MAX_SCORE, rawScore));
        highestTile = maxGrid(grid);
        this.moves = Math.max(0, moves);
        combo = 0;
        maxCombo = 0;
        this.energy = Math.max(0, Math.min(ENERGY_MAX, energy));
        this.undosLeft = Math.max(0, Math.min(mode.undoLimit, undosLeft));
        meteorsShattered = 0;
        this.rngState = rngState == 0 ? DEFAULT_SEED : rngState;
        elapsed = 0f;
        overTime = 0f;
        phase = Phase.PLAYING;
        undoStack.clear();
        actionSerial = 0;
        lastResult = MoveResult.none();
    }

    // --- helpers -----------------------------------------------------------

    private Snapshot takeSnapshot() {
        Snapshot snapshot = new Snapshot();
        snapshot.grid = flatten(grid);
        snapshot.meteor = flatten(meteor);
        snapshot.rngState = rngState;
        snapshot.rawScore = rawScore;
        snapshot.highestTile = highestTile;
        snapshot.moves = moves;
        snapshot.combo = combo;
        snapshot.maxCombo = maxCombo;
        snapshot.energy = energy;
        snapshot.meteorsShattered = meteorsShattered;
        return snapshot;
    }

    private static int[] flatten(int[][] cells) {
        int[] out = new int[CELLS];
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                out[y * COLS + x] = cells[y][x];
            }
        }
        return out;
    }

    private static int[][] inflate(int[] values) {
        int[][] cells = new int[ROWS][COLS];
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                cells[y][x] = values[y * COLS + x];
            }
        }
        return cells;
    }

    private static int maxGrid(int[][] cells) {
        int max = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                max = Math.max(max, cells[y][x]);
            }
        }
        return max;
    }

    private static int tier(int value) {
        return Integer.numberOfTrailingZeros(value);
    }

    private static int addRaw(int base, int delta) {
        long sum = (long) base + delta;
        return sum > MAX_SCORE ? MAX_SCORE : (int) sum;
    }

    private static boolean isPowerOfTwo(int value) {
        return value > 0 && (value & (value - 1)) == 0;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }
}
