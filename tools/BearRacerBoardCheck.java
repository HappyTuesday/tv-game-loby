package tv.gamelobby.android;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Dependency-free JVM checks for the Bear Racer rules. Run with:
 * javac -d /tmp/bear-check app/src/main/java/tv/gamelobby/android/BearRacerBoard.java \
 *   tools/BearRacerBoardCheck.java
 * java -cp /tmp/bear-check tv.gamelobby.android.BearRacerBoardCheck
 */
public final class BearRacerBoardCheck {
    private static int passed;
    private static int failures;

    private static final class Events implements BearRacerBoard.Listener {
        int honey, crashes, checkpoints, finishes, fails;
        int lastPoints, lastCombo, lastHearts, lastCheckpoint;
        BearRacerBoard.Zone lastZone;
        boolean lastEntered;
        final List<String> zones = new ArrayList<>();

        public void onHoney(int points, int combo) {
            honey++;
            lastPoints = points;
            lastCombo = combo;
        }

        public void onCrash(int heartsLeft) {
            crashes++;
            lastHearts = heartsLeft;
        }

        public void onCheckpoint(int index) {
            checkpoints++;
            lastCheckpoint = index;
        }

        public void onZone(BearRacerBoard.Zone zone, boolean entered) {
            lastZone = zone;
            lastEntered = entered;
            zones.add(zone + ":" + entered);
        }

        public void onFinish() { finishes++; }
        public void onFailed() { fails++; }
    }

    public static void main(String[] args) throws Exception {
        startsInDesert();
        acceleratesAndBrakes();
        steeringMovesAcrossRoad();
        curvesPushOutward();
        beachWindBlowsOutsideTunnel();
        tunnelsAndBridgeHaveKnownRanges();
        boostAcceleratesWithoutThrottle();
        lowFpsStillHitsObstacles();
        honeyGivesComboAndEnergy();
        obstacleCostsAHeart();
        obstacleCatchesNearLaneEdge();
        threeCrashesFailTheLevel();
        checkpointsAwardPoints();
        finishAddsBonusAndStops();
        finishBeatsCollisionInTheSameStep();
        routeCurvesAreSmoothAndBounded();
        obstaclesLeaveAnOpenLane();
        obstacleLayoutIsDeterministic();
        encodeRestoreRoundTrip();
        restoreRejectsBadData();
        clearInputDropsHeldActions();
        progressIsClamped();
        if (failures > 0) {
            System.err.println(failures + " check(s) failed, " + passed + " passed");
            System.exit(1);
        }
        System.out.println("All " + passed + " Bear Racer board checks passed");
    }

    private static void startsInDesert() {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        check("start mode is playing", board.mode() == BearRacerBoard.Mode.PLAYING);
        check("start level is zero", board.level() == 0);
        check("start has three hearts", board.hearts() == 3);
        check("start is at the line", board.distance() == 0f);
        check("desert goal is 1400 m", board.goal() == 1400f);
        check("start score is zero", board.score() == 0);
        check("start zone is open", board.zone() == BearRacerBoard.Zone.OPEN);
    }

    private static void acceleratesAndBrakes() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        board.setThrottle(1);
        advance(board, 4f);
        float fast = board.speed();
        check("throttle accelerates past cruise", fast > 80f);
        check("accelerating advances distance", board.distance() > 60f);
        board.setThrottle(-1);
        advance(board, 2f);
        check("brake sheds speed", board.speed() < fast - 30f);
        board.setThrottle(0);
        set(board, "playerX", 0f);
        advance(board, .8f);
        check("coasting recovers toward cruise", board.speed() > 38f);
    }

    private static void steeringMovesAcrossRoad() {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        board.setSteer(1f);
        advance(board, .8f);
        check("right steering moves right", board.playerX() > .15f);
        board.setSteer(-1f);
        advance(board, 1.6f);
        check("left steering moves left", board.playerX() < -.1f);
    }

    private static void curvesPushOutward() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        set(board, "distance", 260f);
        set(board, "speed", 150f);
        set(board, "playerX", 0f);
        float curve = BearRacerBoard.curveAt(0, 260f);
        advance(board, .5f);
        check("curve produces outward drift",
                curve == 0f || board.playerX() * curve < 0f);
    }

    private static void beachWindBlowsOutsideTunnel() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(2);
        set(board, "time", 13.2f);
        set(board, "zone", BearRacerBoard.Zone.OPEN);
        set(board, "distance", 400f);
        advance(board, .5f);
        check("bridge approach wind becomes active", Math.abs(board.wind()) > .2f);
        set(board, "distance", 200f);
        set(board, "zone", BearRacerBoard.Zone.TUNNEL);
        set(board, "time", 29.2f);
        set(board, "wind", .92f);
        advance(board, 1.2f);
        check("tunnel has no wind", Math.abs(board.wind()) < .1f);
    }

    private static void tunnelsAndBridgeHaveKnownRanges() {
        check("desert has no tunnel", BearRacerBoard.tunnels(0).length == 0);
        check("beach has no bridge", !BearRacerBoard.hasBridge(1));
        check("bridge level has a bridge", BearRacerBoard.hasBridge(2));
        check("bridge level has one approach tunnel", BearRacerBoard.tunnels(2).length == 2);
        check("bund has tunnels", BearRacerBoard.tunnels(3).length == 4);
        check("tunnel zone at 200 m", BearRacerBoard.zoneAt(2, 200f)
                == BearRacerBoard.Zone.TUNNEL);
        check("bridge zone at 700 m", BearRacerBoard.zoneAt(2, 700f)
                == BearRacerBoard.Zone.BRIDGE);
        check("open after bridge", BearRacerBoard.zoneAt(2, 1500f)
                == BearRacerBoard.Zone.OPEN);
    }

    private static void boostAcceleratesWithoutThrottle() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        set(board, "energy", 1f);
        board.setBoost(true);
        advance(board, 1.5f);
        check("boost accelerates without throttle", board.speed() > 180f);
        check("boost consumes energy", board.energy() < .4f);
    }

    private static void lowFpsStillHitsObstacles() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        Object obstacle = firstObstacle(board);
        set(board, "distance", (Float) get(obstacle, "z") - 3f);
        set(board, "speed", 90f);
        set(board, "playerX", (Float) get(obstacle, "lane"));
        set(board, "invulnerable", 0f);
        board.update(.25f);
        check("30 Hz frame cannot tunnel through obstacle", board.hearts() == 2);
    }

    private static void honeyGivesComboAndEnergy() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        List<?> pickups = (List<?>) get(board, "pickups");
        Object first = pickups.get(0);
        float z = (Float) get(first, "z");
        float lane = (Float) get(first, "lane");
        set(board, "distance", z - 3f);
        set(board, "speed", 60f);
        set(board, "playerX", lane);
        advance(board, .5f);
        check("honey is collected", board.honey() >= 1);
        check("honey starts a combo", board.combo() >= 1);
        check("honey adds score", board.score() >= 50);
        check("honey fills boost energy", board.energy() > .15f);
        check("honey listener fired", events.honey >= 1 && events.lastPoints >= 50);
    }

    private static void obstacleCostsAHeart() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        Object obstacle = firstObstacle(board);
        set(board, "distance", (Float) get(obstacle, "z") - 4f);
        set(board, "speed", 80f);
        set(board, "playerX", (Float) get(obstacle, "lane"));
        set(board, "invulnerable", 0f);
        advance(board, 1f);
        check("obstacle removes one heart", board.hearts() == 2);
        check("crash listener fired", events.crashes == 1 && events.lastHearts == 2);
        check("crash slows the car", board.speed() < 70f);
        check("crash enters crash mode", board.mode() == BearRacerBoard.Mode.CRASH);
        advance(board, 1.2f);
        check("crash recovers with hearts left", board.mode() == BearRacerBoard.Mode.PLAYING);
    }

    private static void obstacleCatchesNearLaneEdge() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        Object obstacle = firstObstacle(board);
        float lane = (Float) get(obstacle, "lane");
        set(board, "distance", (Float) get(obstacle, "z") - 4f);
        set(board, "speed", 80f);
        set(board, "playerX", lane + .30f);
        set(board, "invulnerable", 0f);
        advance(board, .4f);
        check("car footprint catches near-lane obstacle", board.hearts() == 2);
    }

    private static void threeCrashesFailTheLevel() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        Method crash = BearRacerBoard.class.getDeclaredMethod("crash",
                Class.forName("tv.gamelobby.android.BearRacerBoard$Obstacle"));
        crash.setAccessible(true);
        for (int i = 0; i < 3; i++) {
            set(board, "mode", BearRacerBoard.Mode.PLAYING);
            set(board, "invulnerable", 0f);
            crash.invoke(board, firstObstacle(board));
        }
        check("third crash leaves zero hearts", board.hearts() == 0);
        advance(board, 1.2f);
        check("zero hearts fail the level", board.mode() == BearRacerBoard.Mode.FAILED);
        check("fail listener fires once", events.fails == 1);
        board.update(1f);
        check("failed state does not advance", board.mode() == BearRacerBoard.Mode.FAILED);
    }

    private static void checkpointsAwardPoints() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        set(board, "distance", 1400f / 3f - 1f);
        set(board, "speed", 90f);
        advance(board, .5f);
        check("first checkpoint awarded", board.checkpoints() == 1);
        check("checkpoint adds 200", board.score() >= 200);
        check("checkpoint listener fired", events.checkpoints == 1
                && events.lastCheckpoint == 1);
    }

    private static void finishAddsBonusAndStops() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        set(board, "distance", 1395f);
        set(board, "speed", 100f);
        set(board, "time", 70f);
        advance(board, .5f);
        check("finish clears the level", board.mode() == BearRacerBoard.Mode.CLEAR);
        check("finish flag set", board.finished());
        check("finish listener fires once", events.finishes == 1);
        check("finish score includes hearts bonus", board.score() >= 1200 + 2800);
        advance(board, .5f);
        check("clear state freezes", board.mode() == BearRacerBoard.Mode.CLEAR);
    }

    private static void finishBeatsCollisionInTheSameStep() throws Exception {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(0);
        set(board, "distance", 1399.8f);
        set(board, "speed", 200f);
        set(board, "playerX", 0f);
        board.update(.02f);
        check("finish wins over a same-step crash", board.mode() == BearRacerBoard.Mode.CLEAR);
        check("finish does not remove a heart", board.hearts() == 3);
    }

    private static void routeCurvesAreSmoothAndBounded() {
        for (int level = 0; level < BearRacerBoard.LEVEL_COUNT; level++) {
            float previous = BearRacerBoard.curveAt(level, 0f);
            boolean bounded = true;
            boolean smooth = true;
            for (float d = 2f; d < BearRacerBoard.goal(level); d += 2f) {
                float now = BearRacerBoard.curveAt(level, d);
                if (Math.abs(now) > 1.2f) bounded = false;
                if (Math.abs(now - previous) > .05f) smooth = false;
                previous = now;
            }
            check("level " + (level + 1) + " curve is bounded", bounded);
            check("level " + (level + 1) + " curve is smooth", smooth);
        }
    }

    private static void obstaclesLeaveAnOpenLane() throws Exception {
        for (int level = 0; level < BearRacerBoard.LEVEL_COUNT; level++) {
            BearRacerBoard board = new BearRacerBoard(new Events());
            board.start(level);
            List<?> obstacles = (List<?>) get(board, "obstacles");
            boolean open = true;
            for (int i = 0; i < obstacles.size(); i++) {
                Object a = obstacles.get(i);
                float z = (Float) get(a, "z");
                Set<Float> lanes = new HashSet<>();
                lanes.add(Math.round((Float) get(a, "lane") * 100f) / 100f);
                for (int j = i + 1; j < obstacles.size(); j++) {
                    Object b = obstacles.get(j);
                    float bz = (Float) get(b, "z");
                    if (Math.abs(bz - z) <= 4f) {
                        lanes.add(Math.round((Float) get(b, "lane") * 100f) / 100f);
                    }
                }
                if (lanes.size() >= 3) open = false;
            }
            check("level " + (level + 1) + " never closes all lanes", open);
        }
    }

    private static void obstacleLayoutIsDeterministic() throws Exception {
        BearRacerBoard first = new BearRacerBoard(new Events());
        first.start(3);
        BearRacerBoard second = new BearRacerBoard(new Events());
        second.start(3);
        List<?> a = (List<?>) get(first, "obstacles");
        List<?> b = (List<?>) get(second, "obstacles");
        boolean same = a.size() == b.size();
        for (int i = 0; same && i < a.size(); i++) {
            same = Float.compare((Float) get(a.get(i), "z"), (Float) get(b.get(i), "z")) == 0
                    && Float.compare((Float) get(a.get(i), "lane"),
                    (Float) get(b.get(i), "lane")) == 0;
        }
        check("course obstacles are deterministic", same);
    }

    private static void encodeRestoreRoundTrip() {
        Events events = new Events();
        BearRacerBoard board = new BearRacerBoard(events);
        board.start(2);
        board.setThrottle(1);
        board.setSteer(.4f);
        board.setBoost(true);
        advance(board, 6f);
        float distance = board.distance();
        float speed = board.speed();
        int hearts = board.hearts();
        int score = board.score();
        String encoded = board.encode();
        BearRacerBoard restored = new BearRacerBoard(new Events());
        check("restore accepts encoded state", restored.restore(encoded));
        check("restore keeps distance", Math.abs(restored.distance() - distance) < .001f);
        check("restore keeps speed", Math.abs(restored.speed() - speed) < .001f);
        check("restore keeps hearts", restored.hearts() == hearts);
        check("restore keeps score", restored.score() == score);
        check("restore keeps level", restored.level() == 2);
        check("restore keeps mode", restored.mode() == board.mode());
    }

    private static void restoreRejectsBadData() {
        BearRacerBoard board = new BearRacerBoard(new Events());
        check("null save rejected", !board.restore(null));
        check("garbage save rejected", !board.restore("nope"));
        check("short save rejected", !board.restore("v1|1|2"));
        check("nan save rejected", !board.restore(
                "v1|0|NaN|50|0|0|0|0|3|0|0|0|0|0|0|0|0|0|0|0|0|PLAYING|0|0|0|0|0"));
        check("negative distance rejected", !board.restore(
                "v1|0|-5|50|0|0|0|0|3|0|0|0|0|0|0|0|0|0|0|0|0|PLAYING|0|0|0|0|0"));
        check("bad mode rejected", !board.restore(
                "v1|0|10|50|0|0|0|0|3|0|0|0|0|0|0|0|0|0|0|0|0|FLYING|0|0|0|0|0"));
    }

    private static void clearInputDropsHeldActions() {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        board.setThrottle(-1);
        board.setSteer(1f);
        board.setBoost(true);
        board.clearInput();
        check("clear input drops throttle", board.throttle() == 0);
        check("clear input drops steering", board.steer() == 0f);
        check("clear input drops boost", !board.boostHeld());
    }

    private static void progressIsClamped() throws Exception {
        BearRacerBoard board = new BearRacerBoard(new Events());
        board.start(0);
        check("start progress zero", board.progress() == 0f);
        set(board, "distance", 700f);
        check("half progress", Math.abs(board.progress() - .5f) < .001f);
        set(board, "distance", 2000f);
        check("progress clamps at one", board.progress() == 1f);
    }

    private static Object firstObstacle(BearRacerBoard board) throws Exception {
        List<?> obstacles = (List<?>) get(board, "obstacles");
        return obstacles.get(0);
    }

    private static void advance(BearRacerBoard board, float seconds) {
        int frames = Math.max(1, Math.round(seconds * 120f));
        for (int i = 0; i < frames; i++) board.update(1f / 120f);
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void check(String label, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failures++;
            System.err.println("FAIL: " + label);
        }
    }
}
