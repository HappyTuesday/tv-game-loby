package tv.gamelobby.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import tv.gamelobby.android.Merge2048Board.Action;
import tv.gamelobby.android.Merge2048Board.Dir;
import tv.gamelobby.android.Merge2048Board.Mode;
import tv.gamelobby.android.Merge2048Board.Phase;

/**
 * Dependency-free JVM checks for the 2048 Planet rules. Run with:
 *
 * <pre>
 * javac -d /tmp/merge-check app/src/main/java/tv/gamelobby/android/Merge2048Board.java \
 *   tools/Merge2048BoardCheck.java
 * java -cp /tmp/merge-check tv.gamelobby.android.Merge2048BoardCheck
 * </pre>
 */
public final class Merge2048BoardCheck {
    private static int passed;
    private static int failures;

    private static final class Events implements Merge2048Board.Listener {
        int slides;
        int invalid;
        int meteorSpawns;
        int shatters;
        int expires;
        int energyReady;
        int novas;
        int rescueNovas;
        int targets;
        int gameOvers;
        int undos;
        boolean lastMerged;
        int lastMergeCount;
        int lastBestMerge;
        int lastCombo;
        int lastGained;
        boolean lastShatterByNova;
        int lastNovaNewValue;
        int lastNovaMeteors;
        int lastTargetTile;
        final List<String> log = new ArrayList<>();

        @Override
        public void onSlide(boolean merged, int mergeCount, int bestMerge, int combo,
                int gained) {
            slides++;
            lastMerged = merged;
            lastMergeCount = mergeCount;
            lastBestMerge = bestMerge;
            lastCombo = combo;
            lastGained = gained;
            log.add("slide:" + merged + ":" + mergeCount + ":" + bestMerge + ":" + combo
                    + ":" + gained);
        }

        @Override
        public void onInvalid() {
            invalid++;
            log.add("invalid");
        }

        @Override
        public void onMeteorSpawned(int x, int y) {
            meteorSpawns++;
            log.add("meteor:" + x + "," + y);
        }

        @Override
        public void onMeteorShattered(int x, int y, boolean byNova) {
            shatters++;
            lastShatterByNova = byNova;
            log.add("shatter:" + x + "," + y + ":" + byNova);
        }

        @Override
        public void onMeteorExpired(int x, int y) {
            expires++;
            log.add("expired:" + x + "," + y);
        }

        @Override
        public void onEnergyReady() {
            energyReady++;
            log.add("ready");
        }

        @Override
        public void onNova(boolean rescue, int newValue, int meteors) {
            novas++;
            if (rescue) rescueNovas++;
            lastNovaNewValue = newValue;
            lastNovaMeteors = meteors;
            log.add("nova:" + rescue + ":" + newValue + ":" + meteors);
        }

        @Override
        public void onTargetReached(int tile) {
            targets++;
            lastTargetTile = tile;
            log.add("target:" + tile);
        }

        @Override
        public void onUndo() {
            undos++;
            log.add("undo");
        }

        @Override
        public void onGameOver() {
            gameOvers++;
            log.add("gameover");
        }

        boolean has(String event) {
            return log.contains(event);
        }

        int countStarting(String prefix) {
            int count = 0;
            for (String entry : log) {
                if (entry.startsWith(prefix)) count++;
            }
            return count;
        }
    }

    public static void main(String[] args) {
        run("enum rules and mode table", Merge2048BoardCheck::modeTable);
        run("initial board and deterministic seed", Merge2048BoardCheck::initialBoard);
        run("invalid slide does nothing", Merge2048BoardCheck::invalidSlide);
        run("single merge scoring and animation data", Merge2048BoardCheck::singleMerge);
        run("quad merge and no chain merge", Merge2048BoardCheck::quadMerge);
        run("right and down directions", Merge2048BoardCheck::rightAndDown);
        run("meteor blocks sliding", Merge2048BoardCheck::meteorBlocks);
        run("meteor shatters beside a merge", Merge2048BoardCheck::meteorShattersAdjacent);
        run("diagonal meteor does not shatter", Merge2048BoardCheck::meteorDiagonal);
        run("meteor fuse expires without score", Merge2048BoardCheck::meteorExpires);
        run("meteor spawn schedule", Merge2048BoardCheck::meteorSpawnsOnSchedule);
        run("meteor spawn needs three empty cells", Merge2048BoardCheck::meteorNeedsSpace);
        run("meteor spawn respects the cap", Merge2048BoardCheck::meteorRespectsCap);
        run("storm mode schedule and multiplier", Merge2048BoardCheck::stormRules);
        run("consecutive combo formula", Merge2048BoardCheck::consecutiveCombo);
        run("non-merge slide resets combo", Merge2048BoardCheck::comboResets);
        run("energy ready fires once", Merge2048BoardCheck::energyReady);
        run("roam target ends run with a win", Merge2048BoardCheck::roamWin);
        run("storm target ends run with multiplier", Merge2048BoardCheck::stormWin);
        run("no-move loss", Merge2048BoardCheck::noMoveLoss);
        run("full-energy auto rescue continues", Merge2048BoardCheck::autoRescueContinues);
        run("full-energy auto rescue that cannot help loses",
                Merge2048BoardCheck::autoRescueFails);
        run("manual nova clears meteors and doubles lowest", Merge2048BoardCheck::manualNova);
        run("manual nova works without meteors", Merge2048BoardCheck::novaWithoutMeteors);
        run("nova requires full energy", Merge2048BoardCheck::novaNeedsEnergy);
        run("nova can reach the target", Merge2048BoardCheck::novaWins);
        run("nova leaving no legal slide ends the run", Merge2048BoardCheck::novaDeadlockEndsRun);
        run("nova leaving a legal slide keeps playing", Merge2048BoardCheck::novaKeepsPlaying);
        run("undo restores state and random sequence", Merge2048BoardCheck::undoRestores);
        run("undo history survives save and restore", Merge2048BoardCheck::undoSurvivesSave);
        run("encode and restore round trip", Merge2048BoardCheck::encodeRoundTrip);
        run("over and idle states round trip", Merge2048BoardCheck::overAndIdleRoundTrip);
        run("corrupt saves are rejected atomically", Merge2048BoardCheck::badSaves);
        run("random play keeps invariants", Merge2048BoardCheck::randomPlayInvariants);
        if (failures > 0) {
            System.err.println(failures + " check(s) failed, " + passed + " passed");
            System.exit(1);
        }
        System.out.println("All " + passed + " Merge2048 board checks passed");
    }

    private static void run(String label, Runnable check) {
        try {
            check.run();
        } catch (Throwable error) {
            failures++;
            System.err.println("FAIL " + label + ": " + error);
            error.printStackTrace();
        }
    }

    private static void check(String label, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failures++;
            System.err.println("FAIL: " + label);
        }
    }

    // --- helpers -----------------------------------------------------------

    private static int[] board(int... xyv) {
        int[] out = new int[16];
        for (int i = 0; i < xyv.length; i += 3) {
            int x = xyv[i];
            int y = xyv[i + 1];
            int value = xyv[i + 2];
            out[y * 4 + x] = value;
        }
        return out;
    }

    private static int[] meteors(int... xyf) {
        int[] out = new int[16];
        for (int i = 0; i < xyf.length; i += 3) {
            int x = xyf[i];
            int y = xyf[i + 1];
            int fuse = xyf[i + 2];
            out[y * 4 + x] = fuse;
        }
        return out;
    }

    private static int[] emptyCells() {
        return new int[16];
    }

    private static int tileCount(Merge2048Board board) {
        int count = 0;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (board.grid(x, y) > 0) count++;
            }
        }
        return count;
    }

    private static int maxTile(Merge2048Board board) {
        int max = 0;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                max = Math.max(max, board.grid(x, y));
            }
        }
        return max;
    }

    private static String gridText(Merge2048Board board) {
        StringBuilder text = new StringBuilder();
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (text.length() > 0) text.append(',');
                text.append(board.grid(x, y));
            }
        }
        return text.toString();
    }

    private static String meteorText(Merge2048Board board) {
        StringBuilder text = new StringBuilder();
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (text.length() > 0) text.append(',');
                text.append(board.meteorLife(x, y));
            }
        }
        return text.toString();
    }

    private static Merge2048Board module(Events events) {
        Merge2048Board board = new Merge2048Board(events);
        board.selectMode(Mode.ROAM);
        return board;
    }

    private static Merge2048Board probe(Merge2048Board board) {
        Merge2048Board copy = new Merge2048Board(new Events());
        if (!copy.restore(board.encode())) {
            throw new IllegalStateException("probe restore failed");
        }
        return copy;
    }

    private static Dir findMove(Merge2048Board board, boolean wantMerge) {
        for (Dir dir : Dir.values()) {
            Merge2048Board copy = probe(board);
            if (!copy.slide(dir)) continue;
            int merges = copy.lastResult().mergeCount;
            if (wantMerge ? merges > 0 : merges == 0) return dir;
        }
        return null;
    }

    private static void load(Merge2048Board board, int[] cells, int[] meteorCells, int rawScore,
            int moves, int energy, int undosLeft, long rng) {
        board.loadForTest(cells, meteorCells, rawScore, moves, energy, undosLeft, rng);
    }

    // --- tests -------------------------------------------------------------

    private static void modeTable() {
        check("roam target", Mode.ROAM.target == 2048);
        check("roam four chance", Mode.ROAM.fourChance == 10);
        check("roam meteor schedule", Mode.ROAM.meteorStart == 16
                && Mode.ROAM.meteorInterval == 8
                && Mode.ROAM.maxMeteors == 1 && Mode.ROAM.meteorFuse == 6);
        check("roam undo and multiplier", Mode.ROAM.undoLimit == 2
                && Mode.ROAM.scorePercent == 100);
        check("storm target", Mode.STORM.target == 4096);
        check("storm four chance", Mode.STORM.fourChance == 20);
        check("storm meteor schedule", Mode.STORM.meteorStart == 10
                && Mode.STORM.meteorInterval == 4
                && Mode.STORM.maxMeteors == 2 && Mode.STORM.meteorFuse == 6);
        check("storm undo and multiplier", Mode.STORM.undoLimit == 1
                && Mode.STORM.scorePercent == 125);
        Merge2048Board board = module(new Events());
        check("select mode updates undo count", board.undosLeft() == 2);
        board.selectMode(Mode.STORM);
        check("storm undo count", board.undosLeft() == 1);
    }

    private static void initialBoard() {
        Events events = new Events();
        Merge2048Board board = module(events);
        board.start(12345L, Mode.ROAM);
        check("playing after start", board.phase() == Phase.PLAYING);
        check("two starting tiles", tileCount(board) == 2);
        boolean valuesOk = true;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int value = board.grid(x, y);
                valuesOk &= value == 0 || value == 2 || value == 4;
            }
        }
        check("starting values are 2 or 4", valuesOk);
        check("highest matches grid", board.highestTile() == maxTile(board));
        check("fresh counters", board.score() == 0 && board.energy() == 0 && board.moves() == 0
                && board.combo() == 0 && board.maxCombo() == 0 && board.undosLeft() == 2);
        check("fresh result is start", board.lastResult().action == Action.START);
        check("start serial", board.actionSerial() == 1);

        Merge2048Board same = module(new Events());
        same.start(12345L, Mode.ROAM);
        check("same seed yields same board", gridText(same).equals(gridText(board))
                && meteorText(same).equals(meteorText(board)));

        Merge2048Board storm = new Merge2048Board(new Events());
        storm.selectMode(Mode.STORM);
        storm.start(12345L, Mode.STORM);
        check("storm start", storm.mode() == Mode.STORM && storm.target() == 4096
                && storm.undosLeft() == 1 && storm.phase() == Phase.PLAYING);

        Events invalidEvents = new Events();
        Merge2048Board invalid = module(invalidEvents);
        invalid.start(5L, Mode.ROAM);
        invalid.loadForTest(board(0, 0, 2, 1, 0, 4), emptyCells(), 0, 1, 99, 2, 9L);
        invalid.selectMode(Mode.STORM);
        check("select mode ignored during play", invalid.mode() == Mode.ROAM);
    }

    private static void invalidSlide() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 4), emptyCells(), 0, 1, 0, 2, 99L);
        String before = board.encode();
        boolean moved = board.slide(Dir.LEFT);
        check("invalid returns false", !moved);
        check("invalid leaves board unchanged", board.encode().equals(before));
        check("invalid leaves phase and moves", board.phase() == Phase.PLAYING
                && board.moves() == 1 && board.score() == 0);
        check("invalid result", board.lastResult().action == Action.INVALID
                && board.lastResult().dir == Dir.LEFT);
        check("invalid listener", events.invalid == 1 && events.slides == 0);
        check("invalid advances serial", board.actionSerial() == 1);
    }

    private static void singleMerge() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 0, 2, 4242L);
        boolean moved = board.slide(Dir.LEFT);
        check("merge slide valid", moved);
        check("merge leaves 4 at origin", board.grid(0, 0) == 4);
        check("merge plus spawn keeps two tiles", tileCount(board) == 2);
        check("merge updates counters", board.moves() == 2 && board.combo() == 1
                && board.maxCombo() == 1 && board.highestTile() == 4
                && board.energy() == 10 && board.rawScore() == 24 && board.score() == 24);
        check("merge result fields", board.lastResult().action == Action.SLIDE
                && board.lastResult().mergeCount == 1
                && board.lastResult().bestMerge == 4
                && board.lastResult().baseGain == 4
                && board.lastResult().comboGain == 20
                && board.lastResult().meteorGain == 0
                && board.lastResult().gained == 24
                && board.lastResult().comboAfter == 1
                && !board.lastResult().rescue);
        check("slide listener", events.slides == 1 && events.lastMerged
                && events.lastMergeCount == 1 && events.lastBestMerge == 4
                && events.lastCombo == 1 && events.lastGained == 24);

        Merge2048Board.MoveResult result = board.lastResult();
        check("merge supplies two moving sources", result.moves.size() == 2);
        boolean sourcesOk = true;
        for (Merge2048Board.TileMove move : result.moves) {
            sourcesOk &= move.merged && move.toX == 0 && move.toY == 0 && move.value == 2;
            int sourceIndex = move.fromY * 4 + move.fromX;
            sourcesOk &= move.fromX == sourceIndex % 4
                    && move.fromY == sourceIndex / 4
                    && result.fromGrid[sourceIndex] == 2;
        }
        check("merge sources map old cells", sourcesOk && result.fromGrid[0] == 2
                && result.fromGrid[1] == 2);
        int spawnIndex = result.spawnY * 4 + result.spawnX;
        check("single spawn is valid", result.spawnX >= 0 && result.spawnY >= 0
                && result.fromGrid[spawnIndex] == 0
                && board.grid(result.spawnX, result.spawnY) == result.spawnValue
                && (result.spawnValue == 2 || result.spawnValue == 4));
        check("spawn value equals grid", board.grid(result.spawnX, result.spawnY)
                == result.spawnValue);

        Events plainEvents = new Events();
        Merge2048Board plain = module(plainEvents);
        load(plain, board(2, 0, 2), emptyCells(), 0, 1, 0, 2, 11L);
        check("plain slide valid", plain.slide(Dir.LEFT));
        check("plain slide counters", plain.moves() == 2 && plain.score() == 0
                && plain.combo() == 0 && plain.energy() == 0 && plain.lastResult().mergeCount == 0);
        Merge2048Board.MoveResult plainResult = plain.lastResult();
        check("plain move source", plainResult.moves.size() == 1
                && !plainResult.moves.get(0).merged
                && plainResult.moves.get(0).fromX == 2 && plainResult.moves.get(0).fromY == 0
                && plainResult.moves.get(0).toX == 0 && plainResult.moves.get(0).toY == 0);
    }

    private static void quadMerge() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2, 2, 0, 2, 3, 0, 2), emptyCells(), 0, 1, 0, 2, 77L);
        check("quad slide valid", board.slide(Dir.LEFT));
        check("quad merges into two fours", board.grid(0, 0) == 4 && board.grid(1, 0) == 4);
        check("quad does not chain", board.highestTile() == 4 && board.lastResult().bestMerge == 4);
        check("quad merge count and score", board.lastResult().mergeCount == 2
                && board.lastResult().baseGain == 8
                && board.lastResult().comboGain == 40
                && board.lastResult().gained == 48
                && board.rawScore() == 48 && board.energy() == 20
                && board.combo() == 1);
        check("quad result listeners", events.lastMergeCount == 2 && events.lastCombo == 1);

        Events noChainEvents = new Events();
        Merge2048Board noChain = module(noChainEvents);
        load(noChain, board(0, 0, 2, 1, 0, 2, 2, 0, 4), emptyCells(), 0, 1, 0, 2, 78L);
        noChain.slide(Dir.LEFT);
        check("2 2 4 becomes 4 4", noChain.grid(0, 0) == 4 && noChain.grid(1, 0) == 4
                && noChain.lastResult().mergeCount == 1 && noChain.lastResult().baseGain == 4
                && noChain.rawScore() == 24 && noChain.energy() == 10);
    }

    private static void rightAndDown() {
        Events events = new Events();
        Merge2048Board right = module(events);
        load(right, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 0, 2, 601L);
        check("right slide valid", right.slide(Dir.RIGHT));
        check("right merges at far edge", right.grid(3, 0) == 4
                && right.lastResult().mergeCount == 1 && right.lastResult().bestMerge == 4
                && right.rawScore() == 24);
        boolean rightMove = false;
        for (Merge2048Board.TileMove move : right.lastResult().moves) {
            rightMove |= move.merged && move.toX == 3 && move.toY == 0 && move.value == 2;
        }
        check("right move targets far edge", rightMove);

        Events downEvents = new Events();
        Merge2048Board down = module(downEvents);
        load(down, board(0, 0, 4, 0, 1, 4), emptyCells(), 0, 1, 0, 2, 602L);
        check("down slide valid", down.slide(Dir.DOWN));
        check("down merges at bottom", down.grid(0, 3) == 8
                && down.lastResult().mergeCount == 1 && down.lastResult().bestMerge == 8
                && down.rawScore() == 28 && down.energy() == 15 && down.highestTile() == 8);

        Events blockEvents = new Events();
        Merge2048Board blocked = module(blockEvents);
        load(blocked, board(0, 0, 2, 1, 0, 4), meteors(3, 0, 6), 0, 1, 0, 2, 603L);
        check("right slide with meteor valid", blocked.slide(Dir.RIGHT));
        check("tiles compact before meteor", blocked.grid(1, 0) == 2 && blocked.grid(2, 0) == 4
                && blocked.grid(3, 0) == 0);
        check("blocked meteor ages without shatter", blocked.meteorLife(3, 0) == 5
                && blocked.meteorsShattered() == 0 && blocked.lastResult().mergeCount == 0);

        Events shatterEvents = new Events();
        Merge2048Board shatter = module(shatterEvents);
        load(shatter, board(0, 0, 2, 1, 0, 2), meteors(2, 0, 6), 0, 1, 0, 2, 604L);
        check("right merge by meteor valid", shatter.slide(Dir.RIGHT));
        check("right merge stops beside meteor", shatter.grid(1, 0) == 4
                && shatter.meteorLife(2, 0) == 0 && shatter.meteorsShattered() == 1
                && shatter.lastResult().meteorGain == 100 && shatter.rawScore() == 124);
        check("right shatter event", shatterEvents.has("shatter:2,0:false"));
    }

    private static void meteorBlocks() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2, 3, 0, 2), meteors(2, 0, 6), 0, 1, 0, 2, 501L);
        check("meteor slide valid", board.slide(Dir.LEFT));
        check("merge happens before meteor", board.grid(0, 0) == 4);
        check("tile behind meteor does not cross", board.grid(3, 0) == 2);
        check("meteor remains and ages", board.meteorLife(2, 0) == 5 && board.meteorCount() == 1);
        check("blocked meteor is not shattered", board.meteorsShattered() == 0
                && board.lastResult().shattered.isEmpty());
        check("meteor block score", board.rawScore() == 24 && board.energy() == 10);
    }

    private static void meteorShattersAdjacent() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 2, 0, 2, 3, 0, 2), meteors(1, 0, 6), 0, 1, 0, 2, 502L);
        check("adjacent shatter slide valid", board.slide(Dir.LEFT));
        check("first tile stays before meteor", board.grid(0, 0) == 2);
        check("merge lands after shatter", board.meteorLife(1, 0) == 0);
        check("meteor shattered counter", board.meteorsShattered() == 1 && board.meteorCount() == 0);
        check("shatter bonus and combo", board.rawScore() == 124 && board.score() == 124
                && board.energy() == 10 && board.lastResult().meteorGain == 100
                && board.lastResult().gained == 124);
        check("shatter cells reported", board.lastResult().shattered.size() == 1
                && board.lastResult().shattered.get(0).x == 1
                && board.lastResult().shattered.get(0).y == 0);
        check("shatter listener", events.shatters == 1
                && events.has("shatter:1,0:false") && !events.lastShatterByNova);
    }

    private static void meteorDiagonal() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), meteors(1, 1, 4), 0, 1, 0, 2, 503L);
        check("diagonal slide valid", board.slide(Dir.LEFT));
        check("diagonal meteor survives", board.meteorLife(1, 1) == 3
                && board.meteorsShattered() == 0 && events.shatters == 0);
        check("diagonal score has no bonus", board.rawScore() == 24);
    }

    private static void meteorExpires() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(1, 0, 2, 2, 0, 4), meteors(3, 0, 1), 0, 1, 0, 2, 504L);
        check("expiry slide valid", board.slide(Dir.LEFT));
        check("fuse-one meteor expires", board.meteorLife(3, 0) == 0 && board.meteorCount() == 0);
        check("expiry lists the cell", board.lastResult().expired.size() == 1
                && board.lastResult().expired.get(0).x == 3
                && board.lastResult().expired.get(0).y == 0);
        check("expiry gives no score", board.score() == 0 && board.lastResult().meteorGain == 0);
        check("expiry listener", events.expires == 1 && events.has("expired:3,0"));
        check("expired cell can hold the spawn", tileCount(board) == 3);
    }

    private static void meteorSpawnsOnSchedule() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(1, 0, 2), emptyCells(), 0, 15, 0, 2, 9001L);
        check("schedule slide valid", board.slide(Dir.LEFT));
        check("meteor spawns on move 16", board.moves() == 16 && board.meteorCount() == 1
                && board.meteorsShattered() == 0);
        Merge2048Board.MoveResult result = board.lastResult();
        check("spawn location reported", result.meteorSpawnX >= 0 && result.meteorSpawnY >= 0
                && board.meteorLife(result.meteorSpawnX, result.meteorSpawnY) == 6);
        check("spawned meteor does not overlap", board.grid(result.meteorSpawnX, result.meteorSpawnY)
                == 0);
        check("spawn keeps a legal move", board.hasMove());
        check("spawn listener", events.meteorSpawns == 1
                && events.has("meteor:" + result.meteorSpawnX + "," + result.meteorSpawnY));
    }

    private static void meteorNeedsSpace() {
        int[] cells = board(
                0, 0, 2, 1, 0, 2,
                0, 1, 8, 1, 1, 16, 2, 1, 8, 3, 1, 16,
                0, 2, 16, 1, 2, 8, 2, 2, 16, 3, 2, 8,
                0, 3, 8, 1, 3, 16, 2, 3, 8, 3, 3, 16);
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, cells, emptyCells(), 0, 15, 0, 2, 901L);
        check("crowded slide valid", board.slide(Dir.LEFT));
        check("two empty cells remain", tileCount(board) + board.meteorCount() == 14);
        check("crowded spawn skipped", board.meteorCount() == 0 && board.hasMove());
        check("crowded spawn not reported", board.lastResult().meteorSpawnX == -1
                && events.meteorSpawns == 0);
    }

    private static void meteorRespectsCap() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(1, 0, 2), meteors(3, 3, 6), 0, 15, 0, 2, 902L);
        check("capped slide valid", board.slide(Dir.LEFT));
        check("existing meteor ages and blocks a new one", board.meteorCount() == 1
                && board.meteorLife(3, 3) == 5);
        check("cap skip reported", board.lastResult().meteorSpawnX == -1
                && events.meteorSpawns == 0);
    }

    private static void stormRules() {
        Events events = new Events();
        Merge2048Board board = new Merge2048Board(events);
        board.selectMode(Mode.STORM);
        load(board, board(0, 0, 4, 1, 0, 4), emptyCells(), 0, 9, 0, 1, 1203L);
        check("storm merge valid", board.slide(Dir.LEFT));
        check("storm score scales by 1.25", board.rawScore() == 28 && board.score() == 35
                && board.lastResult().gained == 35);
        check("storm target and undo", board.target() == 4096 && board.undosLeft() == 1);
        check("storm meteor starts on move 10", board.meteorCount() == 1
                && board.lastResult().meteorSpawnX >= 0 && events.meteorSpawns == 1);
        check("storm energy for 8", board.energy() == 15);
    }

    private static void consecutiveCombo() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2, 0, 1, 2, 1, 1, 2), emptyCells(), 0, 1, 0, 2, 123L);
        check("first combo slide valid", board.slide(Dir.LEFT));
        check("two merges at combo one", board.lastResult().mergeCount == 2
                && board.lastResult().baseGain == 8
                && board.lastResult().comboGain == 40
                && board.rawScore() == 48 && board.energy() == 20
                && board.combo() == 1 && board.grid(0, 0) == 4 && board.grid(0, 1) == 4);
        check("second combo slide valid", board.slide(Dir.UP));
        check("consecutive merge adds combo two", board.lastResult().mergeCount == 1
                && board.lastResult().baseGain == 8
                && board.lastResult().comboGain == 40
                && board.lastResult().comboAfter == 2
                && board.rawScore() == 96 && board.score() == 96
                && board.lastResult().gained == 48
                && board.energy() == 35 && board.combo() == 2 && board.maxCombo() == 2
                && board.grid(0, 0) == 8);
        check("combo events", events.slides == 2 && events.lastCombo == 2
                && events.lastGained == 48);
    }

    private static void comboResets() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 0, 2, 42L);
        check("combo setup merge", board.slide(Dir.LEFT) && board.combo() == 1
                && board.maxCombo() == 1 && board.rawScore() == 24);
        Dir reset = findMove(board, false);
        check("found non-merge slide", reset != null);
        check("non-merge slide valid", reset != null && board.slide(reset));
        if (reset != null) {
            check("non-merge resets combo", board.combo() == 0 && board.maxCombo() == 1
                    && board.lastResult().mergeCount == 0 && board.lastResult().comboAfter == 0);
            check("non-merge keeps score", board.rawScore() == 24 && board.lastResult().gained == 0);
            check("reset event", events.lastCombo == 0);
        }
    }

    private static void energyReady() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 95, 2, 5010L);
        check("ready slide valid", board.slide(Dir.LEFT));
        check("energy caps at 100", board.energy() == 100);
        check("ready fires once", events.energyReady == 1 && events.has("ready"));

        Events fullEvents = new Events();
        Merge2048Board full = module(fullEvents);
        load(full, board(0, 0, 2, 1, 0, 2, 0, 1, 2, 1, 1, 2), emptyCells(), 0, 1, 100, 2, 5011L);
        check("full-energy merge valid", full.slide(Dir.LEFT));
        check("full energy stays capped", full.energy() == 100
                && fullEvents.energyReady == 0);
    }

    private static void roamWin() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 1024, 1, 0, 1024), emptyCells(), 0, 1, 0, 2, 313L);
        check("winning merge valid", board.slide(Dir.LEFT));
        check("2048 ends the run", board.phase() == Phase.OVER && board.won()
                && board.highestTile() == 2048 && board.grid(0, 0) == 2048);
        check("win score", board.rawScore() == 2068 && board.score() == 2068
                && board.lastResult().gained == 2068 && board.lastResult().targetReachedNow
                && board.lastResult().gameOver);
        check("win events in order", events.targets == 1 && events.gameOvers == 1
                && events.lastTargetTile == 2048
                && events.log.indexOf("target:2048") < events.log.indexOf("gameover"));
        check("win blocks undo and nova", !board.canUndo() && !board.undo()
                && board.undosLeft() == 2 && !board.useNova());
        check("win stops the clock", board.elapsed() == 0f);
        board.update(1f);
        check("over timer advances after win", board.overTime() > 0f && board.elapsed() == 0f);
    }

    private static void stormWin() {
        Events events = new Events();
        Merge2048Board board = new Merge2048Board(events);
        board.selectMode(Mode.STORM);
        load(board, board(0, 0, 2048, 1, 0, 2048), emptyCells(), 0, 1, 0, 1, 314L);
        check("storm winning merge valid", board.slide(Dir.LEFT));
        check("4096 wins in storm", board.phase() == Phase.OVER && board.won()
                && board.highestTile() == 4096);
        check("storm win applies multiplier", board.rawScore() == 4116 && board.score() == 5145
                && board.lastResult().gained == 5145);
        check("storm win events", events.targets == 1 && events.gameOvers == 1
                && events.lastTargetTile == 4096);
    }

    private static void noMoveLoss() {
        Events events = new Events();
        Merge2048Board board = module(events);
        int[] cells = board(
                0, 0, 2, 1, 0, 4, 2, 0, 2, 3, 0, 4,
                0, 1, 4, 1, 1, 8, 2, 1, 4, 3, 1, 8,
                0, 2, 2, 1, 2, 4, 2, 2, 2, 3, 2, 16,
                1, 3, 8, 2, 3, 16, 3, 3, 8);
        load(board, cells, emptyCells(), 0, 1, 0, 2, 444L);
        check("loss board initially has a move", board.hasMove());
        check("loss slide valid", board.slide(Dir.LEFT));
        check("full board has no move", !board.hasMove() && tileCount(board) == 16);
        check("loss ends run", board.phase() == Phase.OVER && !board.won()
                && board.lastResult().gameOver && !board.lastResult().targetReachedNow);
        check("loss events", events.gameOvers == 1 && events.targets == 0
                && !events.has("target"));
        check("loss blocks undo", !board.canUndo() && !board.undo());
    }

    private static int[] rescueBoard() {
        return board(
                0, 0, 2, 1, 0, 4, 2, 0, 2, 3, 0, 4,
                0, 1, 4, 1, 1, 8, 2, 1, 4, 3, 1, 8,
                0, 2, 2, 1, 2, 4, 2, 2, 2, 3, 2, 16,
                1, 3, 8, 2, 3, 16, 3, 3, 8);
    }

    private static void autoRescueContinues() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, rescueBoard(), emptyCells(), 0, 1, 100, 2, 445L);
        check("rescue slide valid", board.slide(Dir.LEFT));
        check("rescue keeps playing", board.phase() == Phase.PLAYING && !board.won()
                && !board.lastResult().gameOver && board.lastResult().rescue);
        check("rescue doubles the first minimum", board.grid(0, 0) == 4
                && board.lastResult().novaX == 0 && board.lastResult().novaY == 0
                && board.lastResult().novaOldValue == 2 && board.lastResult().novaNewValue == 4);
        check("rescue spends energy", board.energy() == 0 && events.rescueNovas == 1
                && events.lastNovaNewValue == 4 && events.lastNovaMeteors == 0);
        check("rescue scores the double", board.rawScore() == 4 && board.lastResult().novaGain == 4
                && board.lastResult().gained == 4);
        check("rescue clears undo history", !board.canUndo() && !board.undo()
                && board.undosLeft() == 2);
        check("rescue leaves a move", board.hasMove() && board.slide(Dir.LEFT));
        check("move after rescue merges", board.lastResult().mergeCount == 1
                && board.grid(0, 0) == 8 && board.combo() == 1 && board.energy() == 15);
    }

    private static void autoRescueFails() {
        Events events = new Events();
        Merge2048Board board = module(events);
        int[] cells = board(
                0, 0, 2, 1, 0, 8, 2, 0, 2, 3, 0, 8,
                0, 1, 8, 1, 1, 16, 2, 1, 8, 3, 1, 16,
                0, 2, 2, 1, 2, 4, 2, 2, 2, 3, 2, 8,
                1, 3, 8, 2, 3, 16, 3, 3, 8);
        load(board, cells, emptyCells(), 0, 1, 100, 2, 446L);
        check("failed rescue slide valid", board.slide(Dir.LEFT));
        check("failed rescue still loses", board.phase() == Phase.OVER && !board.won()
                && board.lastResult().gameOver && board.lastResult().rescue);
        check("failed rescue doubles only the lowest", board.grid(0, 0) == 4
                && board.lastResult().novaX == 0 && board.lastResult().novaNewValue == 4
                && board.energy() == 0);
        check("failed rescue no move", !board.hasMove());
        check("failed rescue events", events.rescueNovas == 1 && events.gameOvers == 1
                && events.targets == 0);
        check("failed rescue score", board.rawScore() == 4 && board.lastResult().gained == 4);
        check("failed rescue blocks undo", !board.canUndo() && !board.undo());
    }

    private static void manualNova() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 4, 1, 0, 8, 2, 0, 2), meteors(3, 0, 6, 1, 1, 4),
                0, 1, 100, 2, 555L);
        check("manual nova accepted", board.useNova());
        check("nova clears meteors", board.meteorLife(3, 0) == 0 && board.meteorLife(1, 1) == 0
                && board.meteorCount() == 0 && board.meteorsShattered() == 2);
        check("nova doubles the lowest tile", board.grid(2, 0) == 4
                && board.lastResult().novaX == 2 && board.lastResult().novaY == 0
                && board.lastResult().novaOldValue == 2 && board.lastResult().novaNewValue == 4);
        check("nova score", board.rawScore() == 204 && board.score() == 204
                && board.lastResult().meteorGain == 200 && board.lastResult().novaGain == 4
                && board.lastResult().gained == 204);
        check("nova drains energy and stays in play", board.energy() == 0
                && board.phase() == Phase.PLAYING && board.highestTile() == 8);
        check("nova result", board.lastResult().action == Action.NOVA
                && !board.lastResult().rescue && !board.lastResult().gameOver
                && !board.lastResult().targetReachedNow
                && board.lastResult().shattered.size() == 2);
        check("nova events", events.novas == 1 && events.rescueNovas == 0
                && events.lastNovaNewValue == 4 && events.lastNovaMeteors == 2
                && events.shatters == 2 && events.has("nova:false:4:2"));
        check("nova clears undo history", !board.canUndo() && board.undosLeft() == 2);
        check("nova does not count a move", board.moves() == 1);
    }

    private static void novaWithoutMeteors() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 8, 1, 0, 4), emptyCells(), 0, 1, 100, 2, 556L);
        check("meteor-free nova accepted", board.useNova());
        check("meteor-free nova doubles lowest", board.grid(1, 0) == 8
                && board.grid(0, 0) == 8 && board.highestTile() == 8);
        check("meteor-free nova score", board.rawScore() == 8 && board.lastResult().novaGain == 8
                && board.lastResult().meteorGain == 0 && board.lastResult().gained == 8);
        check("meteor-free nova events", events.novas == 1 && events.lastNovaMeteors == 0
                && events.shatters == 0);
    }

    private static void novaNeedsEnergy() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 4, 1, 0, 8), emptyCells(), 0, 1, 99, 2, 557L);
        String before = board.encode();
        int serial = board.actionSerial();
        check("underfull nova rejected", !board.useNova());
        check("rejected nova changes nothing", board.encode().equals(before)
                && board.actionSerial() == serial && events.novas == 0);
    }

    private static void novaWins() {
        Events events = new Events();
        Merge2048Board board = new Merge2048Board(events);
        board.selectMode(Mode.STORM);
        load(board, board(0, 0, 2048, 1, 0, 2048), emptyCells(), 0, 1, 100, 1, 558L);
        check("doubling nova accepted", board.useNova());
        check("nova reaches 4096", board.phase() == Phase.OVER && board.won()
                && board.highestTile() == 4096 && board.grid(0, 0) == 4096);
        check("nova target score", board.rawScore() == 4096 && board.score() == 5120
                && board.lastResult().gained == 5120 && board.lastResult().targetReachedNow
                && board.lastResult().gameOver);
        check("nova win events", events.targets == 1 && events.gameOvers == 1
                && events.log.indexOf("nova:false:4096:0") < events.log.indexOf("target:4096")
                && events.log.indexOf("target:4096") < events.log.indexOf("gameover"));
        check("nova win blocks undo", !board.canUndo() && !board.undo());
    }

    private static void novaDeadlockEndsRun() {
        // A full board whose only equal pair (2 + 2) is broken by doubling the
        // first 2. Before the fix, useNova() left this as PLAYING with no move,
        // no energy and no undo. See the independent review's B1 reproduction.
        int[] cells = board(
                0, 0, 2, 1, 0, 2, 2, 0, 4, 3, 0, 8,
                0, 1, 8, 1, 1, 16, 2, 1, 32, 3, 1, 64,
                0, 2, 4, 1, 2, 8, 2, 2, 16, 3, 2, 32,
                0, 3, 8, 1, 3, 16, 2, 3, 32, 3, 3, 64);
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, cells, emptyCells(), 0, 31, 100, 2, 909L);
        check("dead nova setup has a move", board.hasMove());
        String before = board.encode();
        Merge2048Board probe = new Merge2048Board(new Events());
        check("dead nova setup restorable", probe.restore(before));

        check("dead nova accepted", board.useNova());
        check("dead nova ends as a loss", board.phase() == Phase.OVER && !board.won()
                && board.lastResult().action == Action.NOVA
                && board.lastResult().gameOver && !board.lastResult().targetReachedNow);
        check("dead nova still doubles the lowest", board.grid(0, 0) == 4
                && board.lastResult().novaX == 0 && board.lastResult().novaNewValue == 4);
        check("dead nova spends energy and history", board.energy() == 0
                && !board.canUndo() && board.undosLeft() == 2);
        check("dead nova has no move", !board.hasMove());
        check("dead nova events once", events.novas == 1 && events.gameOvers == 1
                && events.targets == 0 && !events.has("target")
                && events.log.indexOf("nova:false:4:0") < events.log.indexOf("gameover"));
        check("dead nova blocks further play", !board.slide(Dir.LEFT)
                && !board.slide(Dir.RIGHT) && !board.slide(Dir.UP)
                && !board.slide(Dir.DOWN) && !board.undo() && !board.useNova());
        board.update(.6f);
        check("dead nova result timer advances", board.overTime() >= .5f);
    }

    private static void novaKeepsPlaying() {
        // Same board shape, but the bottom row keeps a 32 + 32 pair after the
        // lowest 2 becomes 4, so the run must continue.
        int[] cells = board(
                0, 0, 2, 1, 0, 2, 2, 0, 4, 3, 0, 8,
                0, 1, 8, 1, 1, 16, 2, 1, 32, 3, 1, 64,
                0, 2, 4, 1, 2, 8, 2, 2, 16, 3, 2, 32,
                0, 3, 8, 1, 3, 16, 2, 3, 32, 3, 3, 32);
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, cells, emptyCells(), 0, 31, 100, 2, 910L);
        check("live nova setup has a move", board.hasMove());
        check("live nova accepted", board.useNova());
        check("live nova stays in play", board.phase() == Phase.PLAYING && !board.won()
                && !board.lastResult().gameOver && board.lastResult().action == Action.NOVA);
        check("live nova leaves the 32 pair", board.grid(2, 3) == 32 && board.grid(3, 3) == 32
                && board.grid(0, 0) == 4 && board.hasMove());
        check("live nova events", events.novas == 1 && events.gameOvers == 0
                && events.targets == 0 && board.energy() == 0 && !board.canUndo());
    }

    private static void undoRestores() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 0, 2, 777L);
        board.update(.75f);
        board.update(.5f);
        check("undo setup first move", board.slide(Dir.LEFT));
        String state1Grid = gridText(board);
        String state1Meteors = meteorText(board);
        int state1Score = board.score();
        float state1Elapsed = board.elapsed();
        check("undo stack present", board.canUndo() && board.undosLeft() == 2);
        Dir second = findMove(board, false);
        check("found second move", second != null);
        check("second move valid", second != null && board.slide(second));
        board.update(.5f);
        float elapsedBeforeUndo = board.elapsed();
        check("two moves stored", board.moves() == 3 && board.canUndo());

        check("first undo accepted", board.undo());
        check("first undo restores first move", gridText(board).equals(state1Grid)
                && meteorText(board).equals(state1Meteors) && board.score() == state1Score
                && board.moves() == 2 && board.undosLeft() == 1 && board.canUndo()
                && board.lastResult().action == Action.UNDO);
        check("undo does not rewind time", board.elapsed() == elapsedBeforeUndo
                && state1Elapsed == 1.25f);
        check("second undo accepted", board.undo());
        check("second undo restores start", board.grid(0, 0) == 2 && board.grid(1, 0) == 2
                && board.grid(2, 0) == 0 && board.grid(3, 0) == 0
                && board.score() == 0 && board.energy() == 0 && board.combo() == 0
                && board.maxCombo() == 0 && board.moves() == 1 && board.undosLeft() == 0
                && !board.canUndo());
        check("undo exhausted", !board.undo());
        check("undo listener", events.undos == 2);
        check("same move reproduces same spawn", board.slide(Dir.LEFT)
                && gridText(board).equals(state1Grid) && board.score() == state1Score);
        check("random sequence restored", board.lastResult().spawnValue > 0);
    }

    private static void undoSurvivesSave() {
        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 0, 2, 888L);
        board.update(1.5f);
        check("save setup move one", board.slide(Dir.LEFT));
        board.update(.25f);
        Dir second = findMove(board, false);
        check("save setup move two", second != null && board.slide(second));
        board.update(.5f);
        String encoded = board.encode();
        Merge2048Board restored = new Merge2048Board(new Events());
        check("restore with history accepted", restored.restore(encoded));
        check("restored state matches", restored.encode().equals(encoded)
                && gridText(restored).equals(gridText(board))
                && restored.score() == board.score() && restored.moves() == board.moves()
                && restored.undosLeft() == board.undosLeft() && restored.canUndo()
                && Math.abs(restored.elapsed() - board.elapsed()) < .0001f);
        check("restored undo one", restored.undo() && board.undo());
        check("restored undo matches", restored.encode().equals(board.encode())
                && gridText(restored).equals(gridText(board)));
        check("restored undo two", restored.undo() && board.undo());
        check("restored undo twice matches", restored.encode().equals(board.encode())
                && !restored.canUndo() && !board.canUndo());
    }

    private static void encodeRoundTrip() {
        Events events = new Events();
        Merge2048Board board = module(events);
        board.start(20261216L, Mode.ROAM);
        board.update(.4f);
        Dir[] cycle = {Dir.LEFT, Dir.DOWN, Dir.RIGHT, Dir.UP};
        int steps = 0;
        for (int i = 0; i < 80 && board.phase() == Phase.PLAYING && board.moves() < 24; i++) {
            board.slide(cycle[i % cycle.length]);
            board.update(.05f);
            steps++;
        }
        check("round trip played moves", steps > 4 && board.moves() >= 5
                && board.phase() == Phase.PLAYING);
        String encoded = board.encode();
        Merge2048Board restored = new Merge2048Board(new Events());
        check("round trip restore succeeds", restored.restore(encoded));
        check("round trip fields", restored.mode() == board.mode()
                && restored.phase() == board.phase()
                && gridText(restored).equals(gridText(board))
                && meteorText(restored).equals(meteorText(board))
                && restored.score() == board.score() && restored.rawScore() == board.rawScore()
                && restored.highestTile() == board.highestTile()
                && restored.moves() == board.moves() && restored.combo() == board.combo()
                && restored.maxCombo() == board.maxCombo()
                && restored.energy() == board.energy() && restored.undosLeft() == board.undosLeft()
                && restored.meteorsShattered() == board.meteorsShattered()
                && Math.abs(restored.elapsed() - board.elapsed()) < .0001f);
        check("round trip encode stable", restored.encode().equals(encoded));
        check("round trip has no action replay", restored.lastResult().action == Action.NONE
                && restored.actionSerial() == 0);
        while (board.canUndo()) {
            boolean a = board.undo();
            boolean b = restored.undo();
            check("parallel undo", a && b && gridText(board).equals(gridText(restored))
                    && board.score() == restored.score());
        }
        check("all undo steps matched", !restored.canUndo());
    }

    private static void overAndIdleRoundTrip() {
        Merge2048Board idle = new Merge2048Board(new Events());
        idle.selectMode(Mode.STORM);
        String idleCode = idle.encode();
        Merge2048Board idleRestored = new Merge2048Board(new Events());
        check("idle round trip", idleRestored.restore(idleCode)
                && idleRestored.phase() == Phase.IDLE && idleRestored.mode() == Mode.STORM
                && idleRestored.undosLeft() == 1);
        idleRestored.start(77L, Mode.STORM);
        check("restored idle can start", idleRestored.phase() == Phase.PLAYING
                && idleRestored.mode() == Mode.STORM && tileCount(idleRestored) == 2);

        Events events = new Events();
        Merge2048Board board = module(events);
        load(board, board(0, 0, 1024, 1, 0, 1024), emptyCells(), 0, 1, 0, 2, 313L);
        board.update(2f);
        board.slide(Dir.LEFT);
        board.update(.2f);
        check("win state before encode", board.phase() == Phase.OVER && board.won());
        String overCode = board.encode();
        Merge2048Board restored = new Merge2048Board(new Events());
        check("over round trip", restored.restore(overCode)
                && restored.phase() == Phase.OVER && restored.won()
                && restored.highestTile() == 2048 && restored.score() == board.score()
                && restored.moves() == board.moves());
        check("restored result is interactive", restored.overTime() >= Merge2048Board.RESULT_READY_TIME);
        check("restored win may keep a legal slide", restored.hasMove());
        check("restored over blocks undo", !restored.canUndo() && !restored.undo());
        restored.start(88L, Mode.ROAM);
        check("restart clears over state", restored.phase() == Phase.PLAYING
                && !restored.won() && restored.score() == 0 && restored.energy() == 0
                && restored.highestTile() <= 4 && tileCount(restored) == 2);
    }

    private static void badSaves() {
        Merge2048Board setup = module(new Events());
        load(setup, board(0, 0, 2, 1, 0, 2, 0, 1, 2, 1, 1, 2), emptyCells(), 0, 1, 0, 2, 31L);
        setup.slide(Dir.LEFT);
        Dir second = findMove(setup, false);
        if (second != null) setup.slide(second);
        String base = setup.encode();
        String[] parts = base.split("\\|", -1);
        check("bad-save base has history", parts.length >= 18);
        check("bad-save base parses", probe(setup).encode().equals(base));

        List<String[]> bad = new ArrayList<>();
        bad.add(new String[]{"null", null});
        bad.add(new String[]{"empty", ""});
        bad.add(new String[]{"magic", replace(parts, 0, "NOPE")});
        bad.add(new String[]{"version", replace(parts, 1, "2")});
        bad.add(new String[]{"mode", replace(parts, 2, "TURBO")});
        bad.add(new String[]{"phase", replace(parts, 3, "PAUSED")});
        bad.add(new String[]{"grid length", replace(parts, 4, "2,2,2")});
        bad.add(new String[]{"tile value", replace(parts, 4, replaceToken(parts[4], 0, "3"))});
        bad.add(new String[]{"tile too large", replace(parts, 4, replaceToken(parts[4], 0, "2097152"))});
        bad.add(new String[]{"negative tile", replace(parts, 4, replaceToken(parts[4], 0, "-2"))});
        bad.add(new String[]{"meteor fuse", replace(parts, 5, "7" + parts[5].substring(1))});
        bad.add(new String[]{"overlap", join(overlapMeteor(parts), "|")});
        bad.add(new String[]{"rng zero", replace(parts, 6, "0")});
        bad.add(new String[]{"negative raw", replace(parts, 7, "-5")});
        bad.add(new String[]{"highest mismatch", replace(parts, 8, "128")});
        bad.add(new String[]{"negative moves", replace(parts, 9, "-1")});
        bad.add(new String[]{"energy too high", replace(parts, 12, "101")});
        bad.add(new String[]{"undos too high", replace(parts, 13, "3")});
        bad.add(new String[]{"negative shatters", replace(parts, 14, "-1")});
        bad.add(new String[]{"nan elapsed", replace(parts, 15, "NaN")});
        bad.add(new String[]{"infinite elapsed", replace(parts, 15, "Infinity")});
        bad.add(new String[]{"negative elapsed", replace(parts, 15, "-1.0")});
        bad.add(new String[]{"undo count mismatch", replace(parts, 16, "1")});
        bad.add(new String[]{"undo count too high", replace(parts, 16, "9")});
        String[] playTarget = parts.clone();
        playTarget[8] = "2048";
        playTarget[4] = replaceToken(playTarget[4], 0, "2048");
        bad.add(new String[]{"play target state", join(playTarget, "|")});
        String[] snapshotBad = parts.clone();
        snapshotBad[17] = snapshotBad[17].replace(";", ";;");
        bad.add(new String[]{"snapshot fields", join(snapshotBad, "|")});
        String[] snapshotMoves = parts.clone();
        String[] snapFields = snapshotMoves[17].split(";", -1);
        snapFields[5] = "99";
        snapshotMoves[17] = join(snapFields, ";");
        bad.add(new String[]{"snapshot moves ahead", join(snapshotMoves, "|")});
        String[] snapshotHighest = parts.clone();
        String[] highestFields = snapshotHighest[17].split(";", -1);
        highestFields[4] = "1024";
        snapshotHighest[17] = join(highestFields, ";");
        bad.add(new String[]{"snapshot highest mismatch", join(snapshotHighest, "|")});
        String[] snapshotGrid = parts.clone();
        String[] gridFields = snapshotGrid[17].split(";", -1);
        gridFields[0] = "3" + gridFields[0].substring(1);
        snapshotGrid[17] = join(gridFields, ";");
        bad.add(new String[]{"snapshot tile", join(snapshotGrid, "|")});
        String[] invalidOver = parts.clone();
        invalidOver[3] = "OVER";
        invalidOver[9] = "0";
        invalidOver[16] = "0";
        while (invalidOver.length > 17) invalidOver = shrink(invalidOver);
        bad.add(new String[]{"over without moves", join(invalidOver, "|")});
        String[] overHistory = parts.clone();
        overHistory[3] = "OVER";
        overHistory[9] = "9";
        bad.add(new String[]{"over with history", join(overHistory, "|")});

        // Live board with no legal slide: rejected (used to be accepted and
        // recreated the star-burst deadlock).
        Merge2048Board dead = module(new Events());
        load(dead, board(
                0, 0, 4, 1, 0, 2, 2, 0, 4, 3, 0, 8,
                0, 1, 8, 1, 1, 16, 2, 1, 32, 3, 1, 64,
                0, 2, 4, 1, 2, 8, 2, 2, 16, 3, 2, 32,
                0, 3, 8, 1, 3, 16, 2, 3, 32, 3, 3, 64),
                emptyCells(), 0, 9, 0, 2, 911L);
        bad.add(new String[]{"playing without moves", dead.encode()});

        // A lost run must actually be stuck; a full board with a 2 + 2 pair is
        // not a legal loss even though a target win may still have moves.
        Merge2048Board movableLoss = module(new Events());
        load(movableLoss, board(
                0, 0, 2, 1, 0, 2, 2, 0, 4, 3, 0, 8,
                0, 1, 8, 1, 1, 16, 2, 1, 32, 3, 1, 64,
                0, 2, 4, 1, 2, 8, 2, 2, 16, 3, 2, 32,
                0, 3, 8, 1, 3, 16, 2, 3, 32, 3, 3, 64),
                emptyCells(), 0, 9, 0, 2, 912L);
        String[] movableOver = movableLoss.encode().split("\\|", -1);
        movableOver[3] = "OVER";
        movableOver[9] = "10";
        bad.add(new String[]{"loss with a legal move", join(movableOver, "|")});

        Merge2048Board target = module(new Events());
        load(target, board(0, 0, 2, 1, 0, 2), emptyCells(), 0, 1, 40, 2, 33L);
        String before = target.encode();
        for (String[] entry : bad) {
            String code = entry[1];
            boolean accepted = target.restore(code);
            boolean unchanged = target.encode().equals(before);
            check("reject " + entry[0], !accepted && unchanged);
        }
        check("bad restore kept previous state usable", target.slide(Dir.LEFT)
                && target.score() == 24);
    }

    private static String replace(String[] parts, int index, String value) {
        String[] copy = parts.clone();
        if (index < copy.length) copy[index] = value;
        return join(copy, "|");
    }

    private static String[] shrink(String[] parts) {
        String[] copy = new String[parts.length - 1];
        System.arraycopy(parts, 0, copy, 0, copy.length);
        return copy;
    }

    private static String[] overlapMeteor(String[] parts) {
        String[] copy = parts.clone();
        String[] grid = copy[4].split(",", -1);
        String[] meteor = copy[5].split(",", -1);
        for (int i = 0; i < grid.length; i++) {
            if (!"0".equals(grid[i])) {
                meteor[i] = "1";
                break;
            }
        }
        copy[5] = join(meteor, ",");
        return copy;
    }

    private static String replaceToken(String values, int index, String value) {
        String[] tokens = values.split(",", -1);
        tokens[index] = value;
        return join(tokens, ",");
    }

    private static String join(String[] values, String delimiter) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(delimiter);
            out.append(values[i]);
        }
        return out.toString();
    }

    private static void randomPlayInvariants() {
        boolean ok = true;
        int finished = 0;
        int wins = 0;
        int restores = 0;
        for (int seed = 1; seed <= 36 && ok; seed++) {
            Mode mode = seed % 2 == 0 ? Mode.STORM : Mode.ROAM;
            Events events = new Events();
            Merge2048Board board = new Merge2048Board(events);
            board.selectMode(mode);
            board.start(seed * 7919L + 17L, mode);
            Random pick = new Random(seed);
            for (int step = 0; step < 500 && board.phase() == Phase.PLAYING; step++) {
                if (board.energy() >= 100 && pick.nextInt(7) == 0) {
                    board.useNova();
                } else if (board.canUndo() && pick.nextInt(11) == 0) {
                    board.undo();
                } else {
                    board.slide(Dir.values()[pick.nextInt(4)]);
                }
                board.update(.016f);
                if (!invariants(board)) {
                    ok = false;
                    break;
                }
                if (step % 25 == 0) {
                    Merge2048Board copy = new Merge2048Board(new Events());
                    if (!copy.restore(board.encode()) || !copy.encode().equals(board.encode())) {
                        ok = false;
                    }
                    restores++;
                }
            }
            if (board.phase() == Phase.OVER) {
                finished++;
                if (board.won()) wins++;
            }
        }
        check("random play invariants hold", ok);
        check("random play reaches results and restores", finished > 0 && restores > 0);
        check("random play had a win or loss", finished > 0 && wins <= finished);
    }

    private static boolean invariants(Merge2048Board board) {
        if (board.phase() == Phase.PLAYING) {
            if (board.highestTile() >= board.target()) return false;
            if (!board.hasMove()) return false;
        }
        if (board.highestTile() != maxTile(board)) return false;
        if (board.energy() < 0 || board.energy() > Merge2048Board.ENERGY_MAX) return false;
        if (board.undosLeft() < 0 || board.undosLeft() > board.undoLimit()) return false;
        if (board.combo() < 0 || board.maxCombo() < board.combo()
                || board.maxCombo() > board.moves()) return false;
        if (board.meteorsShattered() < 0) return false;
        int meteors = 0;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int tile = board.grid(x, y);
                int fuse = board.meteorLife(x, y);
                if (tile > 0 && fuse > 0) return false;
                if (tile != 0 && (tile < 2 || (tile & (tile - 1)) != 0)) return false;
                if (fuse < 0 || fuse > board.meteorFuse()) return false;
                if (fuse > 0) meteors++;
            }
        }
        if (meteors != board.meteorCount() || meteors > board.maxMeteors()) return false;
        if (tileCount(board) == 0 && board.phase() != Phase.IDLE) return false;
        if (board.phase() == Phase.OVER) {
            if (board.canUndo() || board.undo() || board.useNova()) return false;
            if (board.won() != (board.highestTile() >= board.target())) return false;
        }
        return true;
    }
}
