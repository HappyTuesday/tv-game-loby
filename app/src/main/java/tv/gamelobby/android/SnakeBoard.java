package tv.gamelobby.android;

import java.util.Random;

/**
 * Pure-Java rules and state for "Snake Garden". Android-free so the whole game
 * can be exercised on the JVM. Rendering interpolates one logical step ahead
 * using {@link #stepProgress()} and the current direction.
 */
final class SnakeBoard {
    static final int COLS = 24;
    static final int ROWS = 14;
    static final int FOODS = 3;
    static final int MAX_PREDATORS = 6;
    static final int MAX_LENGTH = COLS * ROWS;

    enum Mode { TITLE, PLAYING, DYING, QUESTION, QUESTION_RESULT, REVIVING, OVER, LEVEL_CLEAR }

    enum FoodKind {
        CARROT(10, 1, false),
        APPLE(15, 1, false),
        STRAWBERRY(20, 2, false),
        CUPCAKE(50, 2, false),
        RABBIT(35, 2, true),
        BUTTERFLY(60, 1, true),
        BLUEBERRY(25, 1, false);

        final int points;
        final int growth;
        final boolean moving;

        FoodKind(int points, int growth, boolean moving) {
            this.points = points;
            this.growth = growth;
            this.moving = moving;
        }

        boolean grantsShield() {
            return this == BLUEBERRY;
        }
    }

    enum PredatorKind {
        FOX(.42f), HEDGEHOG(.62f), OWL(.30f);

        final float interval;

        PredatorKind(float interval) {
            this.interval = interval;
        }
    }

    enum Cause { WALL, SELF, FOX, HEDGEHOG, OWL }

    interface Listener {
        void onEat(FoodKind kind, int points, int combo, int length);
        void onDeath(Cause cause);
        void onQuestion();
        void onAnswer(boolean correct, int chosenIndex, int answer);
        void onRevive();
        void onPredator(PredatorKind kind);
        void onSpeedLevel(int level);
        void onLevelStart(int level);
        void onLevelClear(int level, boolean finalLevel);
        void onGameOver();
    }

    static final class Food {
        FoodKind kind;
        int x, y;
        float respawn;
        float moveTimer;
        float phase;
        boolean alive;
    }

    static final class Predator {
        PredatorKind kind;
        int x, y;
        MazeBoard.Direction dir;
        float timer;
        float phase;
    }

    private static final float BOOST = 1.55f;
    private static final float COMBO_WINDOW = 3f;
    private static final float SPAWN_DELAY = .55f;
    private static final float DEATH_TIME = 1.1f;
    private static final float REVIVE_TIME = .9f;
    private static final float ANSWER_TIME = 1.8f;
    private static final float SHIELD_TIME = 3f;
    static final float SHIELD_FOOD_TIME = 6f;
    private static final float LEVEL_CLEAR_TIME = 2.2f;
    private static final float LEVEL_START_SHIELD = 2.5f;
    static final int MAX_LEVEL = 8;
    private static final int[] LEVEL_TARGETS = {4, 5, 6, 7, 8, 9, 10, 12};
    private static final float[][] LEVEL_PREDATORS = {
            {},
            {6f},
            {5f, 12f},
            {5f, 10f, 18f},
            {4f, 9f, 15f, 22f},
            {4f, 8f, 13f, 18f, 24f},
            {3f, 7f, 11f, 16f, 21f, 27f},
            {3f, 6f, 9f, 13f, 17f, 22f}
    };
    private static final int[] WEIGHTS_EARLY = {40, 22, 24, 0, 0, 0, 0};
    private static final int[] WEIGHTS_LATE = {26, 14, 18, 7, 16, 10, 9};

    private final Random random;
    private final Listener listener;
    private final int[] bodyX = new int[MAX_LENGTH];
    private final int[] bodyY = new int[MAX_LENGTH];
    private final Food[] foods = new Food[FOODS];
    private final Predator[] predators = new Predator[MAX_PREDATORS];
    private final int[] options = new int[4];

    private Mode mode = Mode.TITLE;
    private float modeTime;
    private boolean challenge;
    private int score;
    private float elapsed;
    private int foodsEaten;
    private int combo = 1;
    private float comboTimer;
    private int revivesUsed;
    private float invincible;
    private int length;
    private MazeBoard.Direction dir = MazeBoard.Direction.RIGHT;
    private float moveTimer;
    private int pendingGrowth;
    private int predatorsSpawned;
    private int level = 1;
    private int clearedLevels;
    private int levelFoods;
    private int levelTarget = LEVEL_TARGETS[0];
    private float levelTime;
    private int maxLength = 4;
    private boolean foodShield;
    private Cause lastCause = Cause.WALL;
    private int lastSpeedLevel = 1;
    private boolean boostHeld;
    private final MazeBoard.Direction[] pending = new MazeBoard.Direction[2];
    private int pendingCount;

    private int questionA, questionB, questionAnswer;
    private boolean questionSubtract;
    private int selectedOption;
    private boolean answered;
    private boolean answerCorrect;
    private String questionText = "";

    SnakeBoard(Listener listener) {
        this(listener, new Random());
    }

    SnakeBoard(Listener listener, Random random) {
        this.listener = listener;
        this.random = random;
        for (int i = 0; i < foods.length; i++) {
            foods[i] = new Food();
        }
        resetToTitle();
        generateQuestion();
    }

    // --- lifecycle ---------------------------------------------------------

    private void resetToTitle() {
        mode = Mode.TITLE;
        modeTime = 0;
        challenge = false;
        score = 0;
        elapsed = 0;
        foodsEaten = 0;
        combo = 1;
        comboTimer = 0;
        revivesUsed = 0;
        invincible = 0;
        boostHeld = false;
        pendingCount = 0;
        predatorsSpawned = 0;
        lastSpeedLevel = 1;
        lastCause = Cause.WALL;
        for (int i = 0; i < predators.length; i++) {
            predators[i] = null;
        }
        for (Food food : foods) {
            food.alive = false;
            food.respawn = 0;
        }
        placeStartingSnake(4);
        moveTimer = 0;
        pendingGrowth = 0;
        level = 1;
        clearedLevels = 0;
        levelFoods = 0;
        levelTarget = LEVEL_TARGETS[0];
        levelTime = 0;
        maxLength = 4;
        foodShield = false;
        questionA = 1;
        questionB = 1;
        questionSubtract = false;
        questionAnswer = 2;
        options[0] = 2;
        options[1] = 0;
        options[2] = 1;
        options[3] = 3;
        selectedOption = 0;
        answered = false;
        answerCorrect = false;
        questionText = "";
    }

    void start(boolean challengeRun) {
        challenge = challengeRun;
        score = 0;
        elapsed = 0;
        foodsEaten = 0;
        revivesUsed = 0;
        maxLength = 4;
        clearedLevels = 0;
        lastCause = Cause.WALL;
        lastSpeedLevel = 1;
        generateQuestion();
        selectedOption = 0;
        answered = false;
        answerCorrect = false;
        beginLevel(1);
    }

    private void beginLevel(int nextLevel) {
        level = Math.max(1, Math.min(MAX_LEVEL, nextLevel));
        clearedLevels = Math.max(clearedLevels, level - 1);
        levelFoods = 0;
        levelTarget = targetForLevel(level);
        levelTime = 0;
        mode = Mode.PLAYING;
        modeTime = 0;
        combo = 1;
        comboTimer = 0;
        pendingGrowth = 0;
        moveTimer = 0;
        boostHeld = false;
        pendingCount = 0;
        pending[0] = pending[1] = null;
        invincible = LEVEL_START_SHIELD;
        foodShield = false;
        predatorsSpawned = 0;
        for (int i = 0; i < predators.length; i++) {
            predators[i] = null;
        }
        placeStartingSnake(4);
        for (Food food : foods) {
            food.alive = false;
            food.respawn = 0;
            food.moveTimer = 0;
            food.phase = random.nextFloat() * 6.28f;
        }
        for (Food food : foods) {
            spawnFood(food);
        }
        lastSpeedLevel = speedLevel();
        listener.onLevelStart(level);
    }

    static int targetForLevel(int level) {
        int index = Math.max(0, Math.min(MAX_LEVEL - 1, level - 1));
        return LEVEL_TARGETS[index];
    }

    private void placeStartingSnake(int size) {
        length = size;
        int headX = COLS / 2 + 1;
        int headY = ROWS / 2;
        for (int i = 0; i < size; i++) {
            bodyX[i] = Math.max(0, headX - i);
            bodyY[i] = headY;
        }
        dir = MazeBoard.Direction.RIGHT;
        pendingCount = 0;
    }

    /** Called once for every fixed simulation step (the view uses 1/120 s). */
    void update(float dt) {
        if (dt <= 0 || mode == Mode.TITLE || mode == Mode.OVER) return;
        modeTime += dt;
        switch (mode) {
            case PLAYING:
                updatePlaying(dt);
                break;
            case DYING:
                if (modeTime >= DEATH_TIME) {
                    if (revivesLeft() > 0) beginQuestion();
                    else finishGame();
                }
                break;
            case QUESTION_RESULT:
                if (modeTime >= ANSWER_TIME) finishGame();
                break;
            case REVIVING:
                if (modeTime >= REVIVE_TIME) {
                    mode = Mode.PLAYING;
                    modeTime = 0;
                    moveTimer = 0;
                }
                break;
            case LEVEL_CLEAR:
                if (modeTime >= LEVEL_CLEAR_TIME) {
                    if (level >= MAX_LEVEL) finishGame();
                    else beginLevel(level + 1);
                }
                break;
            default:
                break;
        }
    }

    private void updatePlaying(float dt) {
        elapsed += dt;
        levelTime += dt;
        if (invincible > 0) {
            invincible = Math.max(0, invincible - dt);
            if (invincible <= 0) foodShield = false;
        }
        if (comboTimer > 0) {
            comboTimer -= dt;
            if (comboTimer <= 0) {
                comboTimer = 0;
                combo = 1;
            }
        }
        moveTimer += dt * (boostHeld ? BOOST : 1f);
        int guard = 0;
        while (mode == Mode.PLAYING && moveTimer >= stepInterval() && guard < 4) {
            moveTimer -= stepInterval();
            step();
            guard++;
        }
        if (moveTimer > 1f) moveTimer = 1f;
        if (mode != Mode.PLAYING) return;
        updateFoods(dt);
        updatePredators(dt);
        spawnPredators();
        checkPredatorCollision();
    }

    // --- movement ----------------------------------------------------------

    void turn(MazeBoard.Direction direction) {
        if (mode != Mode.PLAYING || direction == null) return;
        MazeBoard.Direction reference = pendingCount > 0 ? pending[pendingCount - 1] : dir;
        if (direction == reference || direction == reference.opposite()) return;
        if (pendingCount < pending.length) {
            pending[pendingCount++] = direction;
        }
    }

    private void applyPendingDirection() {
        if (pendingCount > 0) {
            dir = pending[0];
            pending[0] = pending[1];
            pending[1] = null;
            pendingCount--;
        }
    }

    private void step() {
        int nextX = bodyX[0] + dir.dx;
        int nextY = bodyY[0] + dir.dy;
        if (!valid(nextX, nextY)) {
            die(Cause.WALL);
            return;
        }
        Food food = foodAt(nextX, nextY);
        int availableGrowth = pendingGrowth + (food == null ? 0 : food.kind.growth);
        int growth = availableGrowth > 0 && length < MAX_LENGTH ? 1 : 0;
        int selfLimit = growth > 0 ? length : length - 1;
        for (int i = 0; i < selfLimit; i++) {
            if (bodyX[i] == nextX && bodyY[i] == nextY) {
                die(Cause.SELF);
                return;
            }
        }
        int tailX = bodyX[length - 1];
        int tailY = bodyY[length - 1];
        for (int i = length - 1; i > 0; i--) {
            bodyX[i] = bodyX[i - 1];
            bodyY[i] = bodyY[i - 1];
        }
        bodyX[0] = nextX;
        bodyY[0] = nextY;
        if (growth > 0 && length < MAX_LENGTH) {
            // Grow one segment per logical step. A +2 food queues the second
            // segment for the next step, so the body never contains duplicate
            // cells that its own save format would reject.
            bodyX[length] = tailX;
            bodyY[length] = tailY;
            length++;
        }
        pendingGrowth = length >= MAX_LENGTH ? 0 : Math.max(0, availableGrowth - growth);
        maxLength = Math.max(maxLength, length);
        applyPendingDirection();
        if (food != null) {
            eat(food);
            if (levelFoods >= levelTarget) {
                clearLevel();
                return;
            }
        }
        int speed = speedLevel();
        if (speed > lastSpeedLevel) {
            lastSpeedLevel = speed;
            listener.onSpeedLevel(speed);
        } else {
            lastSpeedLevel = speed;
        }
        Predator predator = predatorAt(nextX, nextY);
        if (predator != null && invincible <= 0) die(causeFor(predator.kind));
    }

    private void eat(Food food) {
        combo = comboTimer > 0 ? Math.min(5, combo + 1) : 1;
        comboTimer = COMBO_WINDOW;
        int points = Math.round(food.kind.points * combo * (challenge ? 1.2f : 1f));
        score = Math.min(999999, score + points);
        foodsEaten++;
        levelFoods++;
        maxLength = Math.max(maxLength, length);
        if (food.kind.grantsShield()) {
            invincible = Math.max(invincible, SHIELD_FOOD_TIME);
            foodShield = true;
        }
        food.alive = false;
        food.respawn = SPAWN_DELAY;
        listener.onEat(food.kind, points, combo, length);
    }

    private void clearLevel() {
        if (mode != Mode.PLAYING) return;
        clearedLevels = level;
        mode = Mode.LEVEL_CLEAR;
        modeTime = 0;
        boostHeld = false;
        pendingCount = 0;
        pending[0] = pending[1] = null;
        listener.onLevelClear(level, level >= MAX_LEVEL);
    }

    private void die(Cause cause) {
        if (mode != Mode.PLAYING) return;
        mode = Mode.DYING;
        modeTime = 0;
        lastCause = cause;
        boostHeld = false;
        pendingCount = 0;
        pending[0] = pending[1] = null;
        listener.onDeath(cause);
    }

    // --- food --------------------------------------------------------------

    private void updateFoods(float dt) {
        for (Food food : foods) {
            if (!food.alive) {
                food.respawn -= dt;
                if (food.respawn <= 0) {
                    food.respawn = 0;
                    spawnFood(food);
                }
            } else if (food.kind.moving) {
                food.moveTimer -= dt;
                if (food.moveTimer <= 0) {
                    food.moveTimer = food.kind == FoodKind.RABBIT ? .55f : .32f;
                    moveFood(food);
                }
            }
        }
    }

    private boolean spawnFood(Food food) {
        FoodKind kind = chooseFoodKind();
        for (int attempt = 0; attempt < 90; attempt++) {
            int x = random.nextInt(COLS);
            int y = random.nextInt(ROWS);
            if (!cellFreeForFood(x, y, food, attempt < 60)) continue;
            placeFood(food, kind, x, y);
            return true;
        }
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (!cellFreeForFood(x, y, food, false)) continue;
                placeFood(food, kind, x, y);
                return true;
            }
        }
        food.alive = false;
        food.respawn = .35f;
        return false;
    }

    private void placeFood(Food food, FoodKind kind, int x, int y) {
        food.kind = kind;
        food.x = x;
        food.y = y;
        food.alive = true;
        food.respawn = 0;
        food.moveTimer = kind == FoodKind.RABBIT ? .55f : kind == FoodKind.BUTTERFLY ? .32f : 0;
        food.phase = random.nextFloat() * 6.28f;
    }

    private FoodKind chooseFoodKind() {
        int[] weights = level == 1 ? WEIGHTS_EARLY : WEIGHTS_LATE;
        int total = 0;
        for (int weight : weights) total += weight;
        int pick = random.nextInt(total);
        for (int i = 0; i < weights.length; i++) {
            pick -= weights[i];
            if (pick < 0) return FoodKind.values()[i];
        }
        return FoodKind.CARROT;
    }

    private boolean cellFreeForFood(int x, int y, Food self, boolean keepAwayFromHead) {
        if (!valid(x, y)) return false;
        for (int i = 0; i < length; i++) {
            if (bodyX[i] == x && bodyY[i] == y) return false;
        }
        for (Predator predator : predators) {
            if (predator != null && predator.x == x && predator.y == y) return false;
        }
        for (Food food : foods) {
            if (food != self && food.alive && food.x == x && food.y == y) return false;
        }
        if (keepAwayFromHead) {
            int distance = Math.abs(bodyX[0] - x) + Math.abs(bodyY[0] - y);
            if (distance < 3) return false;
        }
        return true;
    }

    private void moveFood(Food food) {
        int headX = bodyX[0];
        int headY = bodyY[0];
        boolean butterfly = food.kind == FoodKind.BUTTERFLY;
        int bestX = food.x, bestY = food.y, bestDistance = -1;
        int fallbackX = food.x, fallbackY = food.y, fallbackDistance = -1;
        for (int i = 0; i < 8; i++) {
            int index = (i + random.nextInt(8)) & 7;
            int dx = DIR8_X[index];
            int dy = DIR8_Y[index];
            if (!butterfly && dx != 0 && dy != 0) continue;
            int x = food.x + dx;
            int y = food.y + dy;
            if (!valid(x, y)) continue;
            if (x == headX && y == headY) continue;
            if (!butterfly && onSnake(x, y)) continue;
            if (!butterfly && predatorAt(x, y) != null) continue;
            if (otherFoodAt(x, y, food)) continue;
            int distance = Math.abs(headX - x) + Math.abs(headY - y);
            if (distance > bestDistance) {
                bestDistance = distance;
                bestX = x;
                bestY = y;
            }
            if (fallbackDistance < 0) {
                fallbackDistance = distance;
                fallbackX = x;
                fallbackY = y;
            }
        }
        if (bestDistance >= 0 && (random.nextFloat() < .68f || fallbackDistance < 0)) {
            food.x = bestX;
            food.y = bestY;
        } else if (fallbackDistance >= 0) {
            food.x = fallbackX;
            food.y = fallbackY;
        }
    }

    private boolean otherFoodAt(int x, int y, Food self) {
        for (Food food : foods) {
            if (food != self && food.alive && food.x == x && food.y == y) return true;
        }
        return false;
    }

    private Food foodAt(int x, int y) {
        for (Food food : foods) {
            if (food.alive && food.x == x && food.y == y) return food;
        }
        return null;
    }

    // --- predators ---------------------------------------------------------

    private void spawnPredators() {
        int count = predatorScheduleLength();
        while (predatorsSpawned < count && levelTime >= predatorSpawnTime(predatorsSpawned)) {
            if (!spawnPredator(predatorsSpawned)) return;
            predatorsSpawned++;
        }
    }

    private int predatorScheduleLength() {
        return LEVEL_PREDATORS[Math.max(0, Math.min(MAX_LEVEL - 1, level - 1))].length;
    }

    private float predatorSpawnTime(int index) {
        float[] times = LEVEL_PREDATORS[Math.max(0, Math.min(MAX_LEVEL - 1, level - 1))];
        return times[Math.max(0, Math.min(times.length - 1, index))]
                * (challenge ? .75f : 1f);
    }

    private boolean spawnPredator(int index) {
        int slot = -1;
        for (int i = 0; i < predators.length; i++) {
            if (predators[i] == null) {
                slot = i;
                break;
            }
        }
        if (slot < 0) return false;
        PredatorKind kind = PredatorKind.values()[index % 3];
        for (int attempt = 0; attempt < 140; attempt++) {
            int x = random.nextInt(COLS);
            int y = random.nextInt(ROWS);
            if (x != 0 && x != COLS - 1 && y != 0 && y != ROWS - 1) continue;
            if (onSnake(x, y) || foodAt(x, y) != null || predatorAt(x, y) != null) continue;
            if (Math.abs(x - bodyX[0]) + Math.abs(y - bodyY[0]) < 5) continue;
            Predator predator = new Predator();
            predator.kind = kind;
            predator.x = x;
            predator.y = y;
            predator.dir = MazeBoard.Direction.values()[random.nextInt(4)];
            predator.timer = predatorInterval(kind) * (.35f + random.nextFloat() * .8f);
            predator.phase = random.nextFloat() * 6.28f;
            predators[slot] = predator;
            listener.onPredator(kind);
            return true;
        }
        return false;
    }

    private void updatePredators(float dt) {
        for (Predator predator : predators) {
            if (predator == null) continue;
            predator.timer -= dt;
            if (predator.timer > 0) continue;
            predator.timer = predatorInterval(predator.kind);
            MazeBoard.Direction next = choosePredatorDirection(predator);
            if (next == null) continue;
            predator.dir = next;
            predator.x += next.dx;
            predator.y += next.dy;
        }
    }

    private MazeBoard.Direction choosePredatorDirection(Predator predator) {
        switch (predator.kind) {
            case OWL:
                if (canPredatorMove(predator, predator.dir)) return predator.dir;
                return predator.dir.opposite();
            case FOX:
                int dx = bodyX[0] - predator.x;
                int dy = bodyY[0] - predator.y;
                if (Math.abs(dx) + Math.abs(dy) <= 8) {
                    MazeBoard.Direction primary = Math.abs(dx) >= Math.abs(dy)
                            ? (dx >= 0 ? MazeBoard.Direction.RIGHT : MazeBoard.Direction.LEFT)
                            : (dy >= 0 ? MazeBoard.Direction.DOWN : MazeBoard.Direction.UP);
                    if (primary != predator.dir.opposite()
                            && canPredatorMove(predator, primary)) return primary;
                    MazeBoard.Direction secondary = Math.abs(dx) >= Math.abs(dy)
                            ? (dy >= 0 ? MazeBoard.Direction.DOWN : MazeBoard.Direction.UP)
                            : (dx >= 0 ? MazeBoard.Direction.RIGHT : MazeBoard.Direction.LEFT);
                    if (secondary != predator.dir.opposite()
                            && canPredatorMove(predator, secondary)) return secondary;
                }
                if (canPredatorMove(predator, predator.dir)
                        && random.nextFloat() < .62f) return predator.dir;
                return randomPredatorDirection(predator, true);
            case HEDGEHOG:
            default:
                if (canPredatorMove(predator, predator.dir)
                        && random.nextFloat() < .7f) return predator.dir;
                return randomPredatorDirection(predator, true);
        }
    }

    private MazeBoard.Direction randomPredatorDirection(Predator predator, boolean avoidReverse) {
        int start = random.nextInt(4);
        for (int i = 0; i < 4; i++) {
            MazeBoard.Direction candidate = MazeBoard.Direction.values()[(start + i) % 4];
            if (avoidReverse && candidate == predator.dir.opposite()) continue;
            if (canPredatorMove(predator, candidate)) return candidate;
        }
        for (int i = 0; i < 4; i++) {
            MazeBoard.Direction candidate = MazeBoard.Direction.values()[(start + i) % 4];
            if (canPredatorMove(predator, candidate)) return candidate;
        }
        return null;
    }

    private boolean canPredatorMove(Predator predator, MazeBoard.Direction direction) {
        return valid(predator.x + direction.dx, predator.y + direction.dy);
    }

    private float predatorInterval(PredatorKind kind) {
        return kind.interval * (challenge ? .85f : 1f);
    }

    private void checkPredatorCollision() {
        if (invincible > 0) return;
        for (Predator predator : predators) {
            if (predator == null) continue;
            // Only the head is vulnerable; the body may pass under animals.
            if (bodyX[0] == predator.x && bodyY[0] == predator.y) {
                die(causeFor(predator.kind));
                return;
            }
        }
    }

    private Predator predatorAt(int x, int y) {
        for (Predator predator : predators) {
            if (predator != null && predator.x == x && predator.y == y) return predator;
        }
        return null;
    }

    private boolean onSnake(int x, int y) {
        for (int i = 0; i < length; i++) {
            if (bodyX[i] == x && bodyY[i] == y) return true;
        }
        return false;
    }

    private static Cause causeFor(PredatorKind kind) {
        switch (kind) {
            case FOX:
                return Cause.FOX;
            case HEDGEHOG:
                return Cause.HEDGEHOG;
            case OWL:
            default:
                return Cause.OWL;
        }
    }

    // --- question and revive ----------------------------------------------

    private void beginQuestion() {
        generateQuestion();
        answered = false;
        answerCorrect = false;
        selectedOption = 0;
        mode = Mode.QUESTION;
        modeTime = 0;
        listener.onQuestion();
    }

    void selectOption(MazeBoard.Direction direction) {
        if (mode != Mode.QUESTION || answered || direction == null) return;
        int row = selectedOption / 2;
        int column = selectedOption % 2;
        if (direction == MazeBoard.Direction.LEFT || direction == MazeBoard.Direction.RIGHT) {
            column ^= 1;
        } else {
            row ^= 1;
        }
        selectedOption = row * 2 + column;
    }

    void submitAnswer() {
        if (mode != Mode.QUESTION || answered) return;
        answered = true;
        answerCorrect = options[selectedOption] == questionAnswer;
        listener.onAnswer(answerCorrect, selectedOption, questionAnswer);
        if (answerCorrect) {
            mode = Mode.REVIVING;
            modeTime = 0;
            revive();
        } else {
            mode = Mode.QUESTION_RESULT;
            modeTime = 0;
        }
    }

    private void revive() {
        revivesUsed++;
        combo = 1;
        comboTimer = 0;
        boostHeld = false;
        pendingCount = 0;
        pending[0] = pending[1] = null;
        pendingGrowth = 0;
        // Keep the horizontal respawn footprint placeable even after a very long run.
        int newLength = 4;
        findSpawn(newLength);
        invincible = SHIELD_TIME;
        foodShield = false;
        moveTimer = 0;
        lastSpeedLevel = speedLevel();
        listener.onRevive();
    }

    private void findSpawn(int newLength) {
        int[][] preferred = {
                {COLS / 2 + 1, ROWS / 2},
                {COLS / 2, ROWS / 2},
                {COLS - 6, ROWS / 2},
                {6, ROWS / 2},
                {COLS / 2 + 1, 3},
                {COLS / 2 + 1, ROWS - 4}
        };
        for (int[] cell : preferred) {
            if (spawnFits(cell[0], cell[1], newLength)) {
                placeSnake(cell[0], cell[1], newLength);
                return;
            }
        }
        for (int y = 2; y < ROWS - 1; y++) {
            for (int x = newLength - 1; x < COLS - 1; x++) {
                if (spawnFits(x, y, newLength)) {
                    placeSnake(x, y, newLength);
                    return;
                }
            }
        }
        // Crowded board fallback: use the centre and clear anything standing there.
        placeSnake(Math.max(newLength - 1, COLS / 2), ROWS / 2, newLength);
        for (Food food : foods) {
            if (food.alive && onSnake(food.x, food.y)) {
                food.alive = false;
                food.respawn = SPAWN_DELAY;
            }
        }
        for (Predator predator : predators) {
            if (predator != null && onSnake(predator.x, predator.y)) {
                predator.x = predator.x < COLS / 2 ? 1 : COLS - 2;
                predator.y = predator.y < ROWS / 2 ? 1 : ROWS - 2;
            }
        }
    }

    private boolean spawnFits(int headX, int headY, int newLength) {
        if (headX - newLength + 1 < 1 || headX > COLS - 2 || headY < 1 || headY > ROWS - 2) {
            return false;
        }
        for (int i = 0; i < newLength; i++) {
            int x = headX - i;
            if (onSnake(x, headY)) continue;
            Food food = foodAt(x, headY);
            if (food != null) return false;
            for (Predator predator : predators) {
                if (predator == null) continue;
                if (predator.x == x && predator.y == headY) return false;
                if (Math.abs(predator.x - x) + Math.abs(predator.y - headY) < 3) return false;
            }
        }
        return true;
    }

    private void placeSnake(int headX, int headY, int newLength) {
        length = newLength;
        for (int i = 0; i < newLength; i++) {
            bodyX[i] = headX - i;
            bodyY[i] = headY;
        }
        dir = MazeBoard.Direction.RIGHT;
    }

    // Package-private so the JVM rule test can sample question generation directly.
    void generateQuestion() {
        boolean subtract = random.nextBoolean();
        if (subtract) {
            questionA = 2 + random.nextInt(19);
            questionB = 1 + random.nextInt(questionA);
            questionAnswer = questionA - questionB;
        } else {
            questionA = 1 + random.nextInt(18);
            questionB = 1 + random.nextInt(20 - questionA);
            questionAnswer = questionA + questionB;
        }
        questionSubtract = subtract;
        options[0] = questionAnswer;
        int count = 1;
        int guard = 0;
        while (count < 4 && guard++ < 400) {
            int candidate;
            int pick = random.nextInt(3);
            if (pick == 0) {
                candidate = questionAnswer + (random.nextBoolean() ? 1 : -1)
                        * (1 + random.nextInt(3));
            } else {
                candidate = random.nextInt(21);
            }
            if (candidate < 0 || candidate > 20 || candidate == questionAnswer) continue;
            boolean duplicate = false;
            for (int i = 0; i < count; i++) {
                if (options[i] == candidate) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) options[count++] = candidate;
        }
        for (int candidate = 0; count < 4 && candidate <= 20; candidate++) {
            if (candidate == questionAnswer) continue;
            boolean duplicate = false;
            for (int i = 0; i < count; i++) {
                if (options[i] == candidate) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) options[count++] = candidate;
        }
        for (int i = options.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int swap = options[i];
            options[i] = options[j];
            options[j] = swap;
        }
        StringBuilder text = new StringBuilder();
        text.append(questionA).append(questionSubtract ? " - " : " + ").append(questionB)
                .append(" = ?");
        questionText = text.toString();
    }

    private void finishGame() {
        if (mode == Mode.OVER) return;
        mode = Mode.OVER;
        modeTime = 0;
        boostHeld = false;
        pendingCount = 0;
        listener.onGameOver();
    }

    // --- public state for input, rendering and persistence -----------------

    Mode mode() { return mode; }
    float modeTime() { return modeTime; }
    boolean challenge() { return challenge; }
    int score() { return score; }
    float elapsed() { return elapsed; }
    int foodsEaten() { return foodsEaten; }
    int combo() { return combo; }
    float comboTimer() { return comboTimer; }
    int revivesUsed() { return revivesUsed; }
    int maxRevives() { return challenge ? 3 : 5; }
    int revivesLeft() { return Math.max(0, maxRevives() - revivesUsed); }
    float invincible() { return invincible; }
    int length() { return length; }
    int level() { return level; }
    int clearedLevels() { return clearedLevels; }
    int levelFoods() { return levelFoods; }
    int levelTarget() { return levelTarget; }
    int maxLength() { return maxLength; }
    boolean foodShield() { return foodShield; }
    MazeBoard.Direction direction() { return dir; }
    float stepProgress() {
        if (mode != Mode.PLAYING) return 0f;
        return Math.min(1f, Math.max(0f, moveTimer / stepInterval()));
    }
    int segmentX(int index) { return bodyX[Math.max(0, Math.min(length - 1, index))]; }
    int segmentY(int index) { return bodyY[Math.max(0, Math.min(length - 1, index))]; }
    int nextHeadX() { return bodyX[0] + dir.dx; }
    int nextHeadY() { return bodyY[0] + dir.dy; }
    boolean boost() { return boostHeld; }
    void setBoost(boolean held) {
        if (mode == Mode.PLAYING) boostHeld = held;
        else boostHeld = false;
    }
    void clearInput() {
        pendingCount = 0;
        pending[0] = pending[1] = null;
        boostHeld = false;
    }
    int foodCount() { return foods.length; }
    Food food(int index) { return foods[index]; }
    int predatorCount() { return predators.length; }
    Predator predator(int index) { return predators[index]; }
    int predatorsSpawned() { return predatorsSpawned; }
    int nextPredatorIn() {
        if (predatorsSpawned >= predatorScheduleLength()) return -1;
        return Math.max(0, Math.round(predatorSpawnTime(predatorsSpawned) - levelTime));
    }
    int speedLevel() {
        float base = challenge ? .205f : .24f;
        float minimum = challenge ? .09f : .105f;
        float span = base - minimum;
        float t = span <= 0 ? 1f : (base - baseInterval()) / span;
        return 1 + Math.min(4, Math.max(0, (int) (t * 4.0001f)));
    }
    private float baseInterval() {
        float base = (challenge ? .205f : .24f) - (level - 1) * .006f;
        return Math.max(challenge ? .09f : .105f,
                base - (challenge ? .005f : .0045f) * (length - 4));
    }
    private float stepInterval() {
        // Boost is applied once when moveTimer accumulates, not again here.
        return baseInterval();
    }
    String questionText() { return questionText; }
    int questionA() { return questionA; }
    int questionB() { return questionB; }
    boolean questionSubtract() { return questionSubtract; }
    int questionAnswer() { return questionAnswer; }
    int option(int index) { return options[index]; }
    int selectedOption() { return selectedOption; }
    boolean answered() { return answered; }
    boolean answerCorrect() { return answerCorrect; }

    // --- serialization -----------------------------------------------------

    String encode() {
        StringBuilder out = new StringBuilder(600);
        out.append("v1;").append(mode.ordinal()).append(';').append(challenge ? 1 : 0).append(';')
                .append(score).append(';').append(trim(elapsed)).append(';').append(foodsEaten)
                .append(';').append(combo).append(';').append(trim(comboTimer)).append(';')
                .append(revivesUsed).append(';').append(trim(invincible)).append(';')
                .append(length).append(';').append(dir.ordinal()).append(';')
                .append(trim(moveTimer)).append(';').append(predatorsSpawned).append(';')
                .append(lastCause.ordinal()).append(';').append(trim(modeTime)).append(';')
                .append(pendingCount).append(';');
        for (int i = 0; i < pendingCount; i++) {
            if (i > 0) out.append(',');
            out.append(pending[i].ordinal());
        }
        out.append(';');
        for (int i = 0; i < length; i++) {
            if (i > 0) out.append(' ');
            out.append(bodyX[i]).append(',').append(bodyY[i]);
        }
        out.append(';');
        for (int i = 0; i < foods.length; i++) {
            Food food = foods[i];
            if (i > 0) out.append(' ');
            out.append(food.kind == null ? 0 : food.kind.ordinal()).append(',')
                    .append(food.x).append(',').append(food.y).append(',')
                    .append(trim(food.respawn)).append(',').append(trim(food.moveTimer)).append(',')
                    .append(trim(food.phase)).append(',').append(food.alive ? 1 : 0);
        }
        out.append(';');
        for (int i = 0; i < predators.length; i++) {
            Predator predator = predators[i];
            if (i > 0) out.append(' ');
            if (predator == null) {
                out.append('-');
            } else {
                out.append(predator.kind.ordinal()).append(',').append(predator.x).append(',')
                        .append(predator.y).append(',').append(predator.dir.ordinal()).append(',')
                        .append(trim(predator.timer)).append(',').append(trim(predator.phase));
            }
        }
        out.append(';');
        out.append(questionSubtract ? 1 : 0).append(',').append(questionA).append(',')
                .append(questionB).append(',').append(questionAnswer);
        for (int option : options) out.append(',').append(option);
        out.append(',').append(selectedOption).append(',').append(answered ? 1 : 0).append(',')
                .append(answerCorrect ? 1 : 0).append(';').append(pendingGrowth).append(';')
                .append(level).append(',').append(clearedLevels).append(',')
                .append(levelFoods).append(',').append(levelTarget).append(',')
                .append(trim(levelTime)).append(',').append(maxLength).append(';')
                .append(foodShield ? 1 : 0);
        return out.toString();
    }

    /** Returns false for any malformed save; the caller then starts a fresh run. */
    boolean restore(String encoded) {
        if (encoded == null) return false;
        String[] parts = encoded.split(";", -1);
        if (parts.length < 22 || parts.length > 25 || !"v1".equals(parts[0])) return false;
        try {
            Mode nextMode = Mode.values()[Integer.parseInt(parts[1])];
            boolean nextChallenge = Integer.parseInt(parts[2]) != 0;
            int nextScore = Integer.parseInt(parts[3]);
            float nextElapsed = Float.parseFloat(parts[4]);
            int nextEaten = Integer.parseInt(parts[5]);
            int nextCombo = Integer.parseInt(parts[6]);
            float nextComboTimer = Float.parseFloat(parts[7]);
            int nextRevives = Integer.parseInt(parts[8]);
            float nextInvincible = Float.parseFloat(parts[9]);
            int nextLength = Integer.parseInt(parts[10]);
            MazeBoard.Direction nextDir = MazeBoard.Direction.values()[Integer.parseInt(parts[11])];
            float nextMoveTimer = Float.parseFloat(parts[12]);
            int nextSpawned = Integer.parseInt(parts[13]);
            Cause nextCause = Cause.values()[Integer.parseInt(parts[14])];
            float nextModeTime = Float.parseFloat(parts[15]);
            int nextPendingCount = Integer.parseInt(parts[16]);
            if (!finite(nextElapsed) || !finite(nextComboTimer) || !finite(nextInvincible)
                    || !finite(nextMoveTimer) || !finite(nextModeTime)) return false;
            if (nextScore < 0 || nextScore > 999999 || nextElapsed < 0 || nextElapsed > 86400
                    || nextEaten < 0 || nextCombo < 1 || nextCombo > 5
                    || nextComboTimer < 0 || nextComboTimer > COMBO_WINDOW + 1
                    || nextRevives < 0 || nextRevives > (nextChallenge ? 3 : 5)
                    || nextInvincible < 0 || nextInvincible > SHIELD_FOOD_TIME + 1
                    || nextLength < 4 || nextLength > MAX_LENGTH
                    || nextMoveTimer < 0 || nextMoveTimer > 2
                    || nextSpawned < 0 || nextSpawned > MAX_PREDATORS
                    || nextModeTime < 0 || nextModeTime > 86400
                    || nextPendingCount < 0 || nextPendingCount > 2) return false;

            MazeBoard.Direction[] nextPending = new MazeBoard.Direction[2];
            if (!parts[17].isEmpty()) {
                String[] pendingParts = parts[17].split(",", -1);
                if (pendingParts.length != nextPendingCount) return false;
                for (int i = 0; i < pendingParts.length; i++) {
                    nextPending[i] = MazeBoard.Direction.values()[Integer.parseInt(pendingParts[i])];
                }
            } else if (nextPendingCount != 0) {
                return false;
            }

            int[] x = new int[nextLength];
            int[] y = new int[nextLength];
            String[] cells = parts[18].split(" ", -1);
            if (cells.length != nextLength) return false;
            boolean[] used = new boolean[COLS * ROWS];
            for (int i = 0; i < nextLength; i++) {
                String[] xy = cells[i].split(",", -1);
                if (xy.length != 2) return false;
                x[i] = Integer.parseInt(xy[0]);
                y[i] = Integer.parseInt(xy[1]);
                if (!valid(x[i], y[i])) return false;
                int cell = y[i] * COLS + x[i];
                if (used[cell]) return false;
                used[cell] = true;
                if (i > 0 && Math.abs(x[i] - x[i - 1]) + Math.abs(y[i] - y[i - 1]) != 1) {
                    return false;
                }
            }

            String[] foodParts = parts[19].split(" ", -1);
            if (foodParts.length != FOODS) return false;
            Food[] nextFoods = new Food[FOODS];
            boolean[] foodCells = new boolean[COLS * ROWS];
            for (int i = 0; i < FOODS; i++) {
                String[] fields = foodParts[i].split(",", -1);
                if (fields.length != 7) return false;
                Food food = new Food();
                food.kind = FoodKind.values()[Integer.parseInt(fields[0])];
                food.x = Integer.parseInt(fields[1]);
                food.y = Integer.parseInt(fields[2]);
                food.respawn = Float.parseFloat(fields[3]);
                food.moveTimer = Float.parseFloat(fields[4]);
                food.phase = Float.parseFloat(fields[5]);
                food.alive = Integer.parseInt(fields[6]) != 0;
                if (food.alive) {
                    if (!valid(food.x, food.y)) return false;
                    int cell = food.y * COLS + food.x;
                    // A butterfly may be saved while it is crossing the snake body.
                    if (used[cell] && food.kind != FoodKind.BUTTERFLY) return false;
                    if (foodCells[cell]) return false;
                    foodCells[cell] = true;
                }
                if (!finite(food.respawn) || !finite(food.moveTimer) || !finite(food.phase)
                        || food.respawn < 0 || food.respawn > 86400 || food.moveTimer < 0
                        || food.moveTimer > 5) return false;
                if (food.alive && food.respawn > 5) return false;
                nextFoods[i] = food;
            }

            String[] predatorParts = parts[20].split(" ", -1);
            if (predatorParts.length != MAX_PREDATORS) return false;
            Predator[] nextPredators = new Predator[MAX_PREDATORS];
            for (int i = 0; i < MAX_PREDATORS; i++) {
                if ("-".equals(predatorParts[i])) continue;
                String[] fields = predatorParts[i].split(",", -1);
                if (fields.length != 6) return false;
                Predator predator = new Predator();
                predator.kind = PredatorKind.values()[Integer.parseInt(fields[0])];
                predator.x = Integer.parseInt(fields[1]);
                predator.y = Integer.parseInt(fields[2]);
                predator.dir = MazeBoard.Direction.values()[Integer.parseInt(fields[3])];
                predator.timer = Float.parseFloat(fields[4]);
                predator.phase = Float.parseFloat(fields[5]);
                if (!finite(predator.timer) || !finite(predator.phase)
                        || !valid(predator.x, predator.y) || predator.timer < 0
                        || predator.timer > 10) {
                    return false;
                }
                nextPredators[i] = predator;
            }

            String[] question = parts[21].split(",", -1);
            if (question.length != 11) return false;
            boolean nextSubtract = Integer.parseInt(question[0]) != 0;
            int qa = Integer.parseInt(question[1]);
            int qb = Integer.parseInt(question[2]);
            int qAnswer = Integer.parseInt(question[3]);
            int[] qOptions = new int[4];
            boolean[] optionSeen = new boolean[21];
            int optionCount = 0;
            for (int i = 0; i < 4; i++) {
                qOptions[i] = Integer.parseInt(question[4 + i]);
                if (qOptions[i] < 0 || qOptions[i] > 20 || optionSeen[qOptions[i]]) return false;
                optionSeen[qOptions[i]] = true;
                if (qOptions[i] == qAnswer) optionCount++;
            }
            if (optionCount != 1 || qa < 0 || qa > 20 || qb < 0 || qb > 20) return false;
            int expected = nextSubtract ? qa - qb : qa + qb;
            if (expected < 0 || expected > 20 || expected != qAnswer) return false;
            int nextPendingGrowth = parts.length >= 23 ? Integer.parseInt(parts[22]) : 0;
            if (nextPendingGrowth < 0 || nextPendingGrowth > MAX_LENGTH) return false;
            int nextLevel = 1;
            int nextCleared = 0;
            int nextLevelFoods = 0;
            int nextLevelTarget = targetForLevel(1);
            float nextLevelTime = 0;
            int nextMaxLength = nextLength;
            boolean nextFoodShield = false;
            if (parts.length == 25) {
                int shieldFlag = Integer.parseInt(parts[24]);
                if (shieldFlag != 0 && shieldFlag != 1) return false;
                nextFoodShield = shieldFlag != 0;
            }
            if (parts.length >= 24) {
                String[] levelParts = parts[23].split(",", -1);
                if (levelParts.length != 6) return false;
                nextLevel = Integer.parseInt(levelParts[0]);
                nextCleared = Integer.parseInt(levelParts[1]);
                nextLevelFoods = Integer.parseInt(levelParts[2]);
                nextLevelTarget = Integer.parseInt(levelParts[3]);
                nextLevelTime = Float.parseFloat(levelParts[4]);
                nextMaxLength = Integer.parseInt(levelParts[5]);
                if (nextLevel < 1 || nextLevel > MAX_LEVEL
                        || nextCleared < 0 || nextCleared > MAX_LEVEL
                        || nextCleared > nextLevel
                        || nextLevelTarget != targetForLevel(nextLevel)
                        || nextLevelFoods < 0 || nextLevelFoods > nextLevelTarget
                        || !finite(nextLevelTime) || nextLevelTime < 0 || nextLevelTime > 86400
                        || nextMaxLength < nextLength || nextMaxLength > MAX_LENGTH) return false;
                if (nextMode == Mode.LEVEL_CLEAR && nextCleared != nextLevel) return false;
                if (nextMode == Mode.PLAYING && nextLevelFoods >= nextLevelTarget) return false;
                if (nextFoodShield && nextInvincible <= 0) return false;
            }
            int nextSelected = Integer.parseInt(question[8]);
            boolean nextAnswered = Integer.parseInt(question[9]) != 0;
            boolean nextCorrect = Integer.parseInt(question[10]) != 0;
            if (nextSelected < 0 || nextSelected > 3) return false;
            if (nextAnswered && nextCorrect != (qOptions[nextSelected] == qAnswer)) return false;
            if (nextMode == Mode.QUESTION && nextAnswered) return false;
            if (nextMode == Mode.QUESTION_RESULT && (!nextAnswered || nextCorrect)) return false;
            if (nextMode == Mode.REVIVING && (!nextAnswered || !nextCorrect)) return false;
            if (nextSubtract) {
                if (qa < 2 || qb < 1) return false;
            } else if (qa < 1 || qb < 1) {
                return false;
            }

            // Commit only after every field has been validated.
            mode = nextMode;
            modeTime = nextModeTime;
            challenge = nextChallenge;
            score = nextScore;
            elapsed = nextElapsed;
            foodsEaten = nextEaten;
            combo = nextCombo;
            comboTimer = nextComboTimer;
            pendingGrowth = nextPendingGrowth;
            level = nextLevel;
            clearedLevels = nextCleared;
            levelFoods = nextLevelFoods;
            levelTarget = nextLevelTarget;
            levelTime = nextLevelTime;
            maxLength = Math.max(nextLength, nextMaxLength);
            foodShield = nextFoodShield;
            revivesUsed = nextRevives;
            invincible = nextInvincible;
            length = nextLength;
            dir = nextDir;
            moveTimer = nextMoveTimer;
            predatorsSpawned = nextSpawned;
            lastCause = nextCause;
            for (int i = 0; i < length; i++) {
                bodyX[i] = x[i];
                bodyY[i] = y[i];
            }
            for (int i = 0; i < FOODS; i++) foods[i] = nextFoods[i];
            for (int i = 0; i < MAX_PREDATORS; i++) predators[i] = nextPredators[i];
            pendingCount = nextPendingCount;
            pending[0] = nextPending[0];
            pending[1] = nextPending[1];
            boostHeld = false;
            questionSubtract = nextSubtract;
            questionA = qa;
            questionB = qb;
            questionAnswer = qAnswer;
            for (int i = 0; i < 4; i++) options[i] = qOptions[i];
            selectedOption = nextSelected;
            answered = nextAnswered;
            answerCorrect = nextCorrect;
            questionText = qa + (nextSubtract ? " - " : " + ") + qb + " = ?";
            lastSpeedLevel = speedLevel();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static String trim(float value) {
        if (value == Math.round(value)) return Integer.toString(Math.round(value));
        return Float.toString(value);
    }

    private static boolean valid(int x, int y) {
        return x >= 0 && x < COLS && y >= 0 && y < ROWS;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static final int[] DIR8_X = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DIR8_Y = {0, 1, 1, 1, 0, -1, -1, -1};
}
