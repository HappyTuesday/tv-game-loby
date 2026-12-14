package tv.gamelobby.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Pure-Java rules for Bear Racer. The board owns the deterministic course,
 * speed/steering physics, obstacles, honey pickups and the level state machine,
 * so the whole game can be advanced and checked on a plain JVM.
 */
final class BearRacerBoard {
    static final int LEVEL_COUNT = 4;
    static final int MAX_HEARTS = 3;
    static final int MAX_COMBO = 8;

    static final float CRUISE_SPEED = 72f;
    static final float MIN_SPEED = 32f;
    static final float BOOST_TOP = 225f;

    private static final float STEP = 1f / 120f;
    // Metres, shared by both renderers and swept collision. A narrower-looking
    // road must never silently enlarge a collider.
    static final float ROAD_HALF_WIDTH = 6f;
    static final float PLAYER_DEPTH = 2.4f;
    static final float CAR_HALF_WIDTH = .95f;
    static final float CAR_HALF_LENGTH = 1.65f;
    static final float HONEY_HALF_WIDTH = .38f;
    static final float OBSTACLE_HALF_LENGTH = .65f;

    static float obstacleHalfWidth(int type) {
        return type == 2 ? 1.05f : type == 1 ? .80f : .95f;
    }

    private static final float[] GOALS = {1400f, 1600f, 1800f, 2000f};
    private static final float[] PARS = {95f, 110f, 125f, 140f};
    private static final float[] TOPS = {165f, 175f, 180f, 190f};
    private static final float[] CRUISES = {70f, 72f, 74f, 76f};
    private static final float[] GAP_MIN = {46f, 40f, 36f, 32f};
    private static final float[] GAP_MAX = {68f, 60f, 54f, 48f};

    private static final float[] EMPTY = new float[0];
    private static final float ROAD_STEP = 2f;
    private static final int ROAD_SAMPLES = 1400;
    private static final float[][] ROAD_OFFSETS = new float[LEVEL_COUNT][ROAD_SAMPLES];
    private static final float[] TUNNEL_3 = {0f, 300f};
    private static final float[] BRIDGE_3 = {300f, 1450f};
    private static final float[] TUNNEL_4 = {560f, 790f, 1460f, 1640f};

    enum Mode { IDLE, PLAYING, CRASH, CLEAR, FAILED }

    enum Zone { OPEN, TUNNEL, BRIDGE }

    interface Listener {
        void onHoney(int points, int combo);
        void onCrash(int heartsLeft);
        void onCheckpoint(int index);
        void onZone(Zone zone, boolean entered);
        void onFinish();
        void onFailed();
    }

    private static final class Obstacle {
        final float z;
        final float lane;
        final int type;
        boolean hit;

        Obstacle(float z, float lane, int type) {
            this.z = z;
            this.lane = lane;
            this.type = type;
        }
    }

    private static final class Pickup {
        final float z;
        final float lane;
        boolean taken;

        Pickup(float z, float lane) {
            this.z = z;
            this.lane = lane;
        }
    }

    private static final class LevelSpec {
        final float goal;
        final float par;
        final float top;
        final float cruise;
        final float gapMin;
        final float gapMax;

        LevelSpec(int level) {
            goal = GOALS[level];
            par = PARS[level];
            top = TOPS[level];
            cruise = CRUISES[level];
            gapMin = GAP_MIN[level];
            gapMax = GAP_MAX[level];
        }
    }

    static {
        for (int level = 0; level < LEVEL_COUNT; level++) {
            float offset = 0f;
            for (int i = 0; i < ROAD_SAMPLES; i++) {
                ROAD_OFFSETS[level][i] = offset;
                offset += curveAt(level, i * ROAD_STEP) * ROAD_STEP * .11f;
            }
        }
    }

    private final Listener listener;
    private final LevelSpec[] specs = new LevelSpec[LEVEL_COUNT];

    private Mode mode = Mode.IDLE;
    private Zone zone = Zone.OPEN;
    private int level;
    private float distance;
    private float speed;
    private float playerX;
    private int throttle;
    private float steer;
    private float lateralVelocity;
    private boolean boostHeld;
    private boolean boosting;
    private float energy;
    private int hearts;
    private int bonusScore;
    private int honey;
    private int combo;
    private float comboTimer;
    private int checkpoints;
    private int crashes;
    private float time;
    private float invulnerable;
    private float crashTimer;
    private float wind;
    private float stepAccumulator;
    private boolean finished;
    private boolean failed;
    private float finishBonus;

    private List<Obstacle> obstacles = new ArrayList<>();
    private List<Pickup> pickups = new ArrayList<>();
    private int nextObstacle;
    private int nextPickup;
    private int finishEvents;
    private int failEvents;

    BearRacerBoard(Listener listener) {
        this.listener = listener;
        for (int i = 0; i < LEVEL_COUNT; i++) specs[i] = new LevelSpec(i);
    }

    // --- course ----------------------------------------------------------

    static float goal(int level) {
        return GOALS[clampLevel(level)];
    }

    static float par(int level) {
        return PARS[clampLevel(level)];
    }

    static float topSpeed(int level) {
        return TOPS[clampLevel(level)];
    }

    private static int clampLevel(int level) {
        return Math.max(0, Math.min(LEVEL_COUNT - 1, level));
    }

    /** -1 is a hard left bend, +1 a hard right bend. */
    static float curveAt(int level, float distance) {
        float d = Math.max(0f, distance);
        switch (clampLevel(level)) {
            case 0:
                return .42f * (float) Math.sin(d * .0105f)
                        + .16f * (float) Math.sin(d * .030f + 1.7f);
            case 1:
                return .58f * (float) Math.sin(d * .0125f + .4f)
                        + .23f * (float) Math.sin(d * .034f + 2.2f);
            case 2: {
                // The bridge itself is straight and exposed; the approach
                // and exit tunnels bend away from it.
                float base = .36f * (float) Math.sin(d * .011f + .2f)
                        + .14f * (float) Math.sin(d * .026f + 1.1f);
                float bridge = smoothWindow(d, 300f, 1450f, 40f);
                return base * (1f - .78f * bridge);
            }
            default:
                return .74f * (float) Math.sin(d * .016f + .8f)
                        + .26f * (float) Math.sin(d * .044f + 2.6f);
        }
    }

    private static float smoothWindow(float d, float start, float end, float edge) {
        if (d <= start - edge || d >= end + edge) return 0f;
        if (d < start + edge) return smooth((d - (start - edge)) / (2f * edge));
        if (d > end - edge) return smooth(((end + edge) - d) / (2f * edge));
        return 1f;
    }

    private static float smooth(float t) {
        float x = Math.max(0f, Math.min(1f, t));
        return x * x * (3f - 2f * x);
    }

    /** Lateral world offset of the road centre in metres, integrated from the curve. */
    static float roadOffset(int level, float distance) {
        int lv = clampLevel(level);
        float d = Math.max(0f, distance);
        float pos = Math.min(ROAD_SAMPLES - 1.001f, d / ROAD_STEP);
        int index = (int) pos;
        float fraction = pos - index;
        float a = ROAD_OFFSETS[lv][index];
        float b = ROAD_OFFSETS[lv][Math.min(ROAD_SAMPLES - 1, index + 1)];
        return a + (b - a) * fraction;
    }

    static Zone zoneAt(int level, float distance) {
        int lv = clampLevel(level);
        if (lv == 2) {
            if (inRange(distance, TUNNEL_3[0], TUNNEL_3[1])) return Zone.TUNNEL;
            if (inRange(distance, BRIDGE_3[0], BRIDGE_3[1])) return Zone.BRIDGE;
        } else if (lv == 3) {
            if (inRange(distance, TUNNEL_4[0], TUNNEL_4[1])
                    || inRange(distance, TUNNEL_4[2], TUNNEL_4[3])) return Zone.TUNNEL;
        }
        return Zone.OPEN;
    }

    private static boolean inRange(float value, float start, float end) {
        return value >= start && value < end;
    }

    static float[] tunnels(int level) {
        int lv = clampLevel(level);
        if (lv == 2) return TUNNEL_3;
        if (lv == 3) return TUNNEL_4;
        return EMPTY;
    }

    static float[] bridge(int level) {
        return clampLevel(level) == 2 ? BRIDGE_3 : EMPTY;
    }

    static boolean hasBridge(int level) {
        return clampLevel(level) == 2;
    }

    // --- lifecycle -------------------------------------------------------

    void start(int levelIndex) {
        level = clampLevel(levelIndex);
        mode = Mode.PLAYING;
        distance = 0f;
        speed = 50f;
        playerX = 0f;
        throttle = 0;
        steer = 0f;
        lateralVelocity = 0f;
        boostHeld = false;
        boosting = false;
        energy = 0f;
        hearts = MAX_HEARTS;
        bonusScore = 0;
        honey = 0;
        combo = 0;
        comboTimer = 0f;
        checkpoints = 0;
        crashes = 0;
        time = 0f;
        invulnerable = 0f;
        crashTimer = 0f;
        wind = 0f;
        stepAccumulator = 0f;
        finished = false;
        failed = false;
        finishBonus = 0f;
        zone = zoneAt(level, 0f);
        obstacles = buildObstacles(level);
        pickups = buildPickups(level);
        nextObstacle = 0;
        nextPickup = 0;
        finishEvents = 0;
        failEvents = 0;
    }

    void update(float dt) {
        if (!Float.isFinite(dt) || dt <= 0f) return;
        if (mode != Mode.PLAYING && mode != Mode.CRASH) return;
        // Fixed step keeps collision and score deterministic at 30 or 120 Hz.
        stepAccumulator = Math.min(.25f, stepAccumulator + dt);
        int steps = 0;
        while (stepAccumulator >= STEP && steps < 24) {
            step(STEP);
            stepAccumulator -= STEP;
            steps++;
        }
    }

    private void step(float dt) {
        if (mode == Mode.CRASH) {
            crashTimer = Math.max(0f, crashTimer - dt);
            invulnerable = Math.max(0f, invulnerable - dt);
            speed = Math.max(MIN_SPEED, speed - 90f * dt);
            distance = Math.min(spec().goal, distance + speed / 3.6f * dt * .35f);
            if (crashTimer <= 0f) {
                if (hearts <= 0) {
                    mode = Mode.FAILED;
                    failed = true;
                    if (failEvents == 0) {
                        failEvents++;
                        listener.onFailed();
                    }
                } else {
                    mode = Mode.PLAYING;
                }
            }
            return;
        }
        // update() can contain several substeps after reaching the finish.
        if (mode != Mode.PLAYING) return;

        time += dt;
        LevelSpec spec = spec();
        updateWind(dt, spec);

        boolean canBoost = boostHeld && energy > .02f && throttle >= 0;
        boosting = canBoost;
        if (throttle < 0) {
            speed -= 88f * dt;
        } else if (boosting) {
            // Boost is a throttle-independent sprint: it must accelerate even
            // when the player is not holding the accelerator.
            speed += (BOOST_TOP - speed) * Math.min(1f, dt * 2.8f);
            energy = Math.max(0f, energy - .48f * dt);
            if (energy <= 0f) boosting = false;
        } else if (throttle > 0) {
            speed += (spec.top - speed) * Math.min(1f, dt * 1.7f);
        } else if (speed > spec.cruise) {
            speed -= 7f * dt;
        } else {
            speed = Math.min(spec.cruise, speed + 16f * dt);
        }

        float speedNorm = clamp01((speed - MIN_SPEED) / (BOOST_TOP - MIN_SPEED));
        float curve = curveAt(level, distance);
        float windForce = wind * (zone == Zone.TUNNEL ? 0f : 1f);
        float drift = curve * (.34f + .72f * speedNorm * speedNorm) * .92f;
        float steerRate = 1.62f * (1.10f - .46f * speedNorm);
        float previousX = playerX;
        float desiredVelocity = steer * steerRate;
        float response = steer == 0f || desiredVelocity * lateralVelocity < 0f ? 20f : 14f;
        lateralVelocity += (desiredVelocity - lateralVelocity)
                * (1f - (float) Math.exp(-response * dt));
        playerX += (lateralVelocity - drift
                + windForce * (.30f + .30f * speedNorm)) * dt;

        float edge = zone == Zone.BRIDGE ? .86f : 1f;
        float hard = zone == Zone.BRIDGE ? .96f : 1.16f;
        boolean offroad = Math.abs(playerX) > edge;
        if (offroad) {
            speed = Math.max(MIN_SPEED, speed - (zone == Zone.BRIDGE ? 120f : 78f) * dt);
        }
        if (Math.abs(playerX) > hard) {
            playerX = Math.signum(playerX) * hard;
            lateralVelocity = 0f;
            speed = Math.min(speed, zone == Zone.BRIDGE ? 68f : 86f);
            invulnerable = Math.max(invulnerable, .12f);
        }
        if (speed < MIN_SPEED) speed = MIN_SPEED;
        if (speed > BOOST_TOP) speed = BOOST_TOP;

        float previous = distance;
        distance += speed / 3.6f * dt;
        invulnerable = Math.max(0f, invulnerable - dt);
        if (comboTimer > 0f) {
            comboTimer -= dt;
            if (comboTimer <= 0f) combo = 0;
        }

        Zone nextZone = zoneAt(level, distance);
        if (nextZone != zone) {
            Zone old = zone;
            zone = nextZone;
            if (old == Zone.TUNNEL) listener.onZone(Zone.TUNNEL, false);
            if (old == Zone.BRIDGE) listener.onZone(Zone.BRIDGE, false);
            if (nextZone == Zone.TUNNEL) listener.onZone(Zone.TUNNEL, true);
            if (nextZone == Zone.BRIDGE) listener.onZone(Zone.BRIDGE, true);
        }

        collectHoney(previous, previousX);
        if (distance >= spec.goal) {
            finish(spec);
            return;
        }
        collide(previous, previousX);
        awardCheckpoints(spec);
    }

    private void updateWind(float dt, LevelSpec spec) {
        boolean windy = level == 1 || level == 2;
        float target = 0f;
        if (windy && zone != Zone.TUNNEL) {
            float cycle = time % 16f;
            if (cycle > 13f) {
                int phase = (int) (time / 16f);
                float strength = level == 2 ? .92f : .74f;
                target = (phase & 1) == 0 ? strength : -strength;
            }
        }
        wind += (target - wind) * Math.min(1f, dt * 4.2f);
        if (Math.abs(wind) < .01f) wind = 0f;
    }

    private void collectHoney(float previous, float previousX) {
        float rear = previous + PLAYER_DEPTH - CAR_HALF_LENGTH - .4f;
        while (nextPickup < pickups.size() && pickups.get(nextPickup).z < rear) {
            nextPickup++;
        }
        for (int i = nextPickup; i < pickups.size(); i++) {
            Pickup pickup = pickups.get(i);
            if (pickup.z > distance + PLAYER_DEPTH + CAR_HALF_LENGTH + .4f) break;
            if (pickup.taken) continue;
            if (!sweptObject(previous, previousX, pickup.z, pickup.lane,
                    HONEY_HALF_WIDTH, .4f)) continue;
            pickup.taken = true;
            combo = Math.min(MAX_COMBO, combo + 1);
            comboTimer = 4f;
            int points = 50 * Math.max(1, combo);
            bonusScore += points;
            honey++;
            energy = Math.min(1f, energy + .2f);
            listener.onHoney(points, combo);
        }
    }

    private void collide(float previous, float previousX) {
        float rear = previous + PLAYER_DEPTH - CAR_HALF_LENGTH - OBSTACLE_HALF_LENGTH;
        while (nextObstacle < obstacles.size() && obstacles.get(nextObstacle).z < rear) {
            nextObstacle++;
        }
        if (invulnerable > 0f) return;
        for (int i = nextObstacle; i < obstacles.size(); i++) {
            Obstacle obstacle = obstacles.get(i);
            if (obstacle.z > distance + PLAYER_DEPTH + CAR_HALF_LENGTH
                    + OBSTACLE_HALF_LENGTH) break;
            if (obstacle.hit) continue;
            if (!sweptObject(previous, previousX, obstacle.z, obstacle.lane,
                    obstacleHalfWidth(obstacle.type), OBSTACLE_HALF_LENGTH)) continue;
            obstacle.hit = true;
            crash(obstacle);
            break;
        }
    }

    private boolean sweptObject(float previous, float previousX, float z, float lane,
            float halfWidth, float halfLength) {
        float objectX = roadOffset(level, z) + lane * ROAD_HALF_WIDTH;
        float x0 = roadOffset(level, previous + PLAYER_DEPTH)
                + previousX * ROAD_HALF_WIDTH - objectX;
        float x1 = roadOffset(level, distance + PLAYER_DEPTH)
                + playerX * ROAD_HALF_WIDTH - objectX;
        return sweptHit(x0, previous + PLAYER_DEPTH - z, x1,
                distance + PLAYER_DEPTH - z, CAR_HALF_WIDTH + halfWidth,
                CAR_HALF_LENGTH + halfLength);
    }

    /** Segment against an expanded AABB; X and Z must overlap at the SAME time. */
    static boolean sweptHit(float x0, float z0, float x1, float z1,
            float halfWidth, float halfLength) {
        float enter = 0f, exit = 1f;
        float dx = x1 - x0;
        if (Math.abs(dx) < .000001f) {
            if (Math.abs(x0) > halfWidth) return false;
        } else {
            float a = (-halfWidth - x0) / dx, b = (halfWidth - x0) / dx;
            enter = Math.max(enter, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
        }
        float dz = z1 - z0;
        if (Math.abs(dz) < .000001f) {
            if (Math.abs(z0) > halfLength) return false;
        } else {
            float a = (-halfLength - z0) / dz, b = (halfLength - z0) / dz;
            enter = Math.max(enter, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
        }
        return enter <= exit;
    }

    private void crash(Obstacle obstacle) {
        hearts = Math.max(0, hearts - 1);
        crashes++;
        combo = 0;
        comboTimer = 0f;
        boosting = false;
        boostHeld = false;
        speed = Math.max(MIN_SPEED, speed * .35f);
        lateralVelocity = 0f;
        playerX += (obstacle.lane > playerX ? -.10f : .10f);
        invulnerable = 1.6f;
        crashTimer = 1.05f;
        mode = Mode.CRASH;
        listener.onCrash(hearts);
    }

    private void awardCheckpoints(LevelSpec spec) {
        for (int i = checkpoints; i < 2; i++) {
            float at = spec.goal * (i + 1) / 3f;
            if (distance >= at) {
                checkpoints = i + 1;
                bonusScore += 200;
                listener.onCheckpoint(checkpoints);
            }
        }
    }

    private void finish(LevelSpec spec) {
        distance = spec.goal;
        int wholeSeconds = (int) Math.ceil(time);
        finishBonus = hearts * 400f
                + Math.max(0, (int) Math.ceil(spec.par - time)) * 15f;
        bonusScore += (int) finishBonus;
        mode = Mode.CLEAR;
        finished = true;
        if (finishEvents == 0) {
            finishEvents++;
            listener.onFinish();
        }
    }

    // --- deterministic course data --------------------------------------

    private static List<Obstacle> buildObstacles(int level) {
        List<Obstacle> list = new ArrayList<>();
        Random random = new Random(0x42454152 + level * 7919L);
        LevelSpec spec = new LevelSpec(level);
        float d = 105f;
        float lanePositions[] = {-.62f, 0f, .62f};
        while (d < spec.goal - 55f) {
            boolean pair = random.nextFloat() < .22f + level * .07f;
            int type = random.nextInt(4);
            int firstLane = random.nextInt(3);
            list.add(new Obstacle(d, lanePositions[firstLane], type));
            if (pair) {
                int second = (firstLane + 1 + random.nextInt(2)) % 3;
                list.add(new Obstacle(d + 1.5f + random.nextFloat() * 3f,
                        lanePositions[second], type));
            }
            d += spec.gapMin + random.nextFloat() * (spec.gapMax - spec.gapMin);
        }
        return list;
    }

    private static List<Pickup> buildPickups(int level) {
        List<Pickup> list = new ArrayList<>();
        Random random = new Random(0x484F4E45 + level * 6271L);
        LevelSpec spec = new LevelSpec(level);
        float d = 75f;
        while (d < spec.goal - 30f) {
            float lane = (random.nextFloat() * 1.4f - .7f);
            int cluster = random.nextFloat() < .28f ? 3 : 1;
            for (int i = 0; i < cluster; i++) {
                list.add(new Pickup(d + i * 7f, lane));
            }
            d += 58f + random.nextFloat() * 34f + cluster * 5f;
        }
        return list;
    }

    // --- input -----------------------------------------------------------

    void setThrottle(int value) {
        throttle = Math.max(-1, Math.min(1, value));
    }

    void setSteer(float value) {
        if (!Float.isFinite(value)) value = 0f;
        steer = Math.max(-1f, Math.min(1f, value));
    }

    void setBoost(boolean held) {
        boostHeld = held;
    }

    void clearInput() {
        throttle = 0;
        steer = 0f;
        lateralVelocity = 0f;
        boostHeld = false;
        boosting = false;
    }

    // --- getters ---------------------------------------------------------

    Mode mode() { return mode; }
    Zone zone() { return zone; }
    int level() { return level; }
    float distance() { return distance; }
    float goal() { return spec().goal; }
    float speed() { return speed; }
    float playerX() { return playerX; }
    int hearts() { return hearts; }
    int score() { return (int) (distance * 2f) + bonusScore; }
    int honey() { return honey; }
    int combo() { return combo; }
    int checkpoints() { return checkpoints; }
    int crashes() { return crashes; }
    float time() { return time; }
    float energy() { return energy; }
    boolean boosting() { return boosting; }
    boolean boostHeld() { return boostHeld; }
    boolean invulnerable() { return invulnerable > 0f; }
    boolean finished() { return finished; }
    boolean failed() { return failed || mode == Mode.FAILED; }
    float finishBonus() { return finishBonus; }
    float wind() { return wind; }
    float progress() { return clamp01(distance / spec().goal); }
    float curve() { return curveAt(level, distance); }
    float par() { return spec().par; }
    float topSpeed() { return spec().top; }
    boolean offroad() { return Math.abs(playerX) > (zone == Zone.BRIDGE ? .86f : 1f); }
    float crashTimer() { return crashTimer; }
    int throttle() { return throttle; }
    float steer() { return steer; }
    float lateralVelocity() { return lateralVelocity; }

    private LevelSpec spec() {
        return specs[clampLevel(level)];
    }

    int obstacleCount() {
        return obstacles.size();
    }

    float obstacleZ(int index) {
        return obstacles.get(index).z;
    }

    float obstacleLane(int index) {
        return obstacles.get(index).lane;
    }

    int obstacleType(int index) {
        return obstacles.get(index).type;
    }

    boolean obstacleGone(int index) {
        Obstacle obstacle = obstacles.get(index);
        return obstacle.hit || obstacle.z < distance - 3f;
    }

    int pickupCount() {
        return pickups.size();
    }

    float pickupZ(int index) {
        return pickups.get(index).z;
    }

    float pickupLane(int index) {
        return pickups.get(index).lane;
    }

    boolean pickupTaken(int index) {
        Pickup pickup = pickups.get(index);
        return pickup.taken || pickup.z < distance - 2.5f;
    }

    private static float clamp01(float value) {
        return value < 0f ? 0f : value > 1f ? 1f : value;
    }

    // --- persistence -----------------------------------------------------

    String encode() {
        StringBuilder text = new StringBuilder("v1");
        text.append('|').append(level)
                .append('|').append(number(distance))
                .append('|').append(number(speed))
                .append('|').append(number(playerX))
                .append('|').append(throttle)
                .append('|').append(number(steer))
                .append('|').append(boostHeld ? 1 : 0)
                .append('|').append(hearts)
                .append('|').append(bonusScore)
                .append('|').append(honey)
                .append('|').append(combo)
                .append('|').append(number(comboTimer))
                .append('|').append(checkpoints)
                .append('|').append(crashes)
                .append('|').append(number(time))
                .append('|').append(number(invulnerable))
                .append('|').append(number(crashTimer))
                .append('|').append(number(energy))
                .append('|').append(nextObstacle)
                .append('|').append(nextPickup)
                .append('|').append(mode.name())
                .append('|').append(finished ? 1 : 0)
                .append('|').append(failed ? 1 : 0)
                .append('|').append(number(finishBonus))
                .append('|').append(finishEvents)
                .append('|').append(failEvents)
                .append('|');
        for (Obstacle obstacle : obstacles) text.append(obstacle.hit ? '1' : '0');
        text.append('|');
        for (Pickup pickup : pickups) text.append(pickup.taken ? '1' : '0');
        return text.toString();
    }

    boolean restore(String encoded) {
        if (encoded == null || encoded.length() > 4096) return false;
        String[] parts = encoded.split("\\|", -1);
        if (parts.length < 27 || !"v1".equals(parts[0])) return false;
        try {
            int levelValue = Integer.parseInt(parts[1]);
            float distanceValue = Float.parseFloat(parts[2]);
            float speedValue = Float.parseFloat(parts[3]);
            float xValue = Float.parseFloat(parts[4]);
            int throttleValue = Integer.parseInt(parts[5]);
            float steerValue = Float.parseFloat(parts[6]);
            int boostValue = Integer.parseInt(parts[7]);
            int heartsValue = Integer.parseInt(parts[8]);
            int bonusValue = Integer.parseInt(parts[9]);
            int honeyValue = Integer.parseInt(parts[10]);
            int comboValue = Integer.parseInt(parts[11]);
            float comboTimerValue = Float.parseFloat(parts[12]);
            int checkpointsValue = Integer.parseInt(parts[13]);
            int crashesValue = Integer.parseInt(parts[14]);
            float timeValue = Float.parseFloat(parts[15]);
            float invulnerableValue = Float.parseFloat(parts[16]);
            float crashTimerValue = Float.parseFloat(parts[17]);
            float energyValue = Float.parseFloat(parts[18]);
            int nextObstacleValue = Integer.parseInt(parts[19]);
            int nextPickupValue = Integer.parseInt(parts[20]);
            Mode modeValue = Mode.valueOf(parts[21]);
            int finishedValue = Integer.parseInt(parts[22]);
            int failedValue = Integer.parseInt(parts[23]);
            float finishBonusValue = Float.parseFloat(parts[24]);
            int finishEventsValue = Integer.parseInt(parts[25]);
            int failEventsValue = Integer.parseInt(parts[26]);
            if (levelValue < 0 || levelValue >= LEVEL_COUNT
                    || !Float.isFinite(distanceValue) || !Float.isFinite(speedValue)
                    || !Float.isFinite(xValue) || !Float.isFinite(steerValue)
                    || !Float.isFinite(comboTimerValue) || !Float.isFinite(timeValue)
                    || !Float.isFinite(invulnerableValue) || !Float.isFinite(energyValue)
                    || !Float.isFinite(finishBonusValue) || !Float.isFinite(crashTimerValue)
                    || distanceValue < 0f || distanceValue > GOALS[levelValue] + 1f
                    || speedValue < 0f || speedValue > BOOST_TOP + 1f
                    || Math.abs(xValue) > 2f || throttleValue < -1 || throttleValue > 1
                    || Math.abs(steerValue) > 1f || heartsValue < 0 || heartsValue > MAX_HEARTS
                    || honeyValue < 0 || comboValue < 0 || comboValue > MAX_COMBO
                    || checkpointsValue < 0 || checkpointsValue > 2 || crashesValue < 0
                    || timeValue < 0f || timeValue > 36000f
                    || energyValue < 0f || energyValue > 1f
                    || (modeValue != Mode.IDLE && modeValue != Mode.PLAYING
                    && modeValue != Mode.CRASH && modeValue != Mode.CLEAR
                    && modeValue != Mode.FAILED)) {
                return false;
            }
            List<Obstacle> restoredObstacles = buildObstacles(levelValue);
            List<Pickup> restoredPickups = buildPickups(levelValue);
            if (parts.length > 27 && !validFlags(parts[27], restoredObstacles.size())) return false;
            if (parts.length > 28 && !validFlags(parts[28], restoredPickups.size())) return false;
            level = levelValue;
            mode = modeValue;
            distance = distanceValue;
            speed = speedValue;
            playerX = xValue;
            throttle = throttleValue;
            steer = steerValue;
            lateralVelocity = 0f;
            boostHeld = boostValue != 0;
            hearts = heartsValue;
            bonusScore = Math.max(0, bonusValue);
            this.honey = honeyValue;
            combo = comboValue;
            comboTimer = Math.max(0f, comboTimerValue);
            checkpoints = checkpointsValue;
            crashes = crashesValue;
            time = timeValue;
            invulnerable = Math.max(0f, invulnerableValue);
            crashTimer = Math.max(0f, crashTimerValue);
            energy = energyValue;
            finished = finishedValue != 0;
            failed = failedValue != 0;
            finishBonus = Math.max(0f, finishBonusValue);
            finishEvents = finishEventsValue;
            failEvents = failEventsValue;
            obstacles = restoredObstacles;
            pickups = restoredPickups;
            nextObstacle = Math.max(0, Math.min(obstacles.size(), nextObstacleValue));
            nextPickup = Math.max(0, Math.min(pickups.size(), nextPickupValue));
            for (int i = 0; i < nextObstacle; i++) obstacles.get(i).hit = true;
            for (int i = 0; i < nextPickup; i++) pickups.get(i).taken = true;
            if (parts.length > 27) {
                for (int i = 0; i < obstacles.size(); i++) {
                    obstacles.get(i).hit |= parts[27].charAt(i) == '1';
                }
            }
            if (parts.length > 28) {
                for (int i = 0; i < pickups.size(); i++) {
                    pickups.get(i).taken |= parts[28].charAt(i) == '1';
                }
            }
            zone = zoneAt(level, distance);
            stepAccumulator = 0f;
            wind = 0f;
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean validFlags(String flags, int count) {
        if (flags.length() != count) return false;
        for (int i = 0; i < count; i++) {
            if (flags.charAt(i) != '0' && flags.charAt(i) != '1') return false;
        }
        return true;
    }

    private static String number(float value) {
        if (!Float.isFinite(value)) return "0";
        return String.format(Locale.ROOT, "%.4f", value);
    }
}
