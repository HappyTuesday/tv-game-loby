package tv.gamelobby.android;

import java.lang.reflect.Field;
import java.util.Random;

/**
 * Dependency-free JVM checks for the Snake Garden rules. Run with:
 * javac -d /tmp/snake-check app/src/main/java/tv/gamelobby/android/MazeBoard.java \
 *   app/src/main/java/tv/gamelobby/android/SnakeBoard.java tools/SnakeBoardCheck.java
 * java -cp /tmp/snake-check tv.gamelobby.android.SnakeBoardCheck
 */
public final class SnakeBoardCheck {
    private static int passed;
    private static int failures;

    private static final class Events implements SnakeBoard.Listener {
        int eats, deaths, questions, answers, revives, predators, levels, games;
        int levelStarts, levelClears;
        boolean lastFinal, lastCorrect;
        int lastPoints, lastCombo, lastAnswer, lastChosen;
        SnakeBoard.FoodKind lastFood;
        SnakeBoard.Cause lastCause;

        public void onEat(SnakeBoard.FoodKind kind, int points, int combo, int length) {
            eats++;
            lastFood = kind;
            lastPoints = points;
            lastCombo = combo;
        }
        public void onDeath(SnakeBoard.Cause cause) { deaths++; lastCause = cause; }
        public void onQuestion() { questions++; }
        public void onAnswer(boolean correct, int chosenIndex, int answer) {
            answers++;
            lastCorrect = correct;
            lastChosen = chosenIndex;
            lastAnswer = answer;
        }
        public void onRevive() { revives++; }
        public void onPredator(SnakeBoard.PredatorKind kind) { predators++; }
        public void onSpeedLevel(int level) { levels = level; }
        public void onLevelStart(int level) { levelStarts++; }
        public void onLevelClear(int level, boolean finalLevel) {
            levelClears++;
            lastFinal = finalLevel;
        }
        public void onGameOver() { games++; }
    }

    public static void main(String[] args) throws Exception {
        startsReady();
        movesOneCellPerStep();
        ignoresReverseAndQueuesTurns();
        crashesIntoWallAndShowsQuestion();
        bitesItself();
        eatsFoodGrowsAndScores();
        comboWindowResets();
        boostMovesSooner();
        invincibilityProtectsThenExpires();
        questionGenerationIsValid();
        correctAnswerRevives();
        wrongAnswerEndsRun();
        reviveLimitEndsRunWithoutQuestion();
        encodeRestoreRoundTrip();
        rejectsBadSaves();
        foodsNeverOverlapSnake();
        speedLevelMaxesOut();
        longSnakeReviveStaysPlaceable();
        butterflyMayCrossTheBodyOnRestore();
        growthTwoIsSplitAcrossSteps();
        boostIsAboutOneAndAHalfTimes();
        shieldBlocksHeadOnPredator();
        nanSaveIsRejected();
        foodTableMatchesRules();
        levelClearAdvances();
        finalLevelClear();
        levelPredatorSchedule();
        blueberryGrantsShield();
        onlyTheHeadIsVulnerable();
        oldSaveDefaultsToLevelOne();
        if (failures > 0) {
            System.err.println(failures + " check(s) failed, " + passed + " passed");
            System.exit(1);
        }
        System.out.println("All " + passed + " Snake Garden board checks passed");
    }

    private static void startsReady() {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(1));
        board.start(false);
        check("start length is four", board.length() == 4);
        check("start has three foods", aliveFoods(board) == 3);
        check("start has five revive stars", board.revivesLeft() == 5);
        check("start is level one with a four-food target",
                board.level() == 1 && board.levelTarget() == 4 && board.levelFoods() == 0);
        check("start max length is four", board.maxLength() == 4);
        check("start speed is level one", board.speedLevel() == 1);
        check("start mode is playing", board.mode() == SnakeBoard.Mode.PLAYING);
        check("start heading right", board.direction() == MazeBoard.Direction.RIGHT);
        check("start score is zero", board.score() == 0);
        check("start foods stay in bounds and off the snake",
                foodsValid(board) && nonButterflyFoodsOffSnake(board));
        boolean staticOnly = true;
        for (int i = 0; i < board.foodCount(); i++) {
            if (board.food(i).kind != null && board.food(i).kind.moving) staticOnly = false;
        }
        check("level one starts with static foods only", staticOnly);
    }

    private static void movesOneCellPerStep() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(2));
        board.start(false);
        int x = board.segmentX(0);
        int y = board.segmentY(0);
        advance(board, .25f);
        check("one step moves the head one cell",
                board.segmentX(0) == x + 1 && board.segmentY(0) == y);
        check("the body follows the head", board.segmentX(1) == x && board.segmentY(1) == y);
        check("step progress stays in range",
                board.stepProgress() >= 0f && board.stepProgress() <= 1f);
    }

    private static void ignoresReverseAndQueuesTurns() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(3));
        board.start(false);
        int x = board.segmentX(0);
        int y = board.segmentY(0);
        board.turn(MazeBoard.Direction.LEFT);
        advance(board, .25f);
        check("direct reversal is ignored", board.segmentX(0) == x + 1);
        board.turn(MazeBoard.Direction.UP);
        board.turn(MazeBoard.Direction.LEFT);
        advance(board, .25f);
        check("first buffered turn applies on the next step",
                board.direction() == MazeBoard.Direction.UP);
        advance(board, .25f);
        check("second buffered turn becomes the next heading",
                board.direction() == MazeBoard.Direction.LEFT);
        int afterX = board.segmentX(0);
        int afterY = board.segmentY(0);
        advance(board, .25f);
        check("second buffered turn moves left",
                board.segmentX(0) == afterX - 1 && board.segmentY(0) == afterY);
    }

    private static void crashesIntoWallAndShowsQuestion() {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(4));
        board.start(false);
        crashIntoWall(board);
        check("wall collision kills the snake", board.mode() == SnakeBoard.Mode.DYING);
        check("wall death reports the cause", events.lastCause == SnakeBoard.Cause.WALL);
        advance(board, 1.2f);
        check("death waits then opens the revival question",
                board.mode() == SnakeBoard.Mode.QUESTION);
        check("question event fired once", events.questions == 1);
        check("a question has four unique options", optionsValid(board));
    }

    private static void bitesItself() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(5));
        board.start(false);
        int[] x = (int[]) get(board, "bodyX");
        int[] y = (int[]) get(board, "bodyY");
        int[] loopX = {5, 6, 7, 7, 6};
        int[] loopY = {5, 5, 5, 6, 6};
        for (int i = 0; i < loopX.length; i++) {
            x[i] = loopX[i];
            y[i] = loopY[i];
        }
        set(board, "length", 5);
        set(board, "dir", MazeBoard.Direction.RIGHT);
        set(board, "moveTimer", 0f);
        set(board, "invincible", 0f);
        clearFoods(board);
        advance(board, .25f);
        check("running into the body kills the snake",
                board.mode() == SnakeBoard.Mode.DYING && events.lastCause == SnakeBoard.Cause.SELF);
    }

    private static void eatsFoodGrowsAndScores() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(6));
        board.start(false);
        clearFoods(board);
        int headX = board.segmentX(0);
        int headY = board.segmentY(0);
        placeFood(board, 0, SnakeBoard.FoodKind.CARROT, headX + 1, headY);
        advance(board, .25f);
        check("eating grows the snake", board.length() == 5);
        check("carrot is worth ten", board.score() == 10 && events.lastPoints == 10);
        check("first bite starts combo one", board.combo() == 1);
        check("eating reports the food kind", events.lastFood == SnakeBoard.FoodKind.CARROT);
        headX = board.segmentX(0);
        headY = board.segmentY(0);
        placeFood(board, 0, SnakeBoard.FoodKind.CARROT, headX + 1, headY);
        advance(board, .25f);
        check("second quick bite raises combo", board.combo() == 2);
        check("combo multiplies the score", board.score() == 30 && events.lastPoints == 20);
    }

    private static void comboWindowResets() {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(7));
        board.start(false);
        try {
            clearFoods(board);
            int headX = board.segmentX(0);
            int headY = board.segmentY(0);
            placeFood(board, 0, SnakeBoard.FoodKind.CARROT, headX + 1, headY);
            advance(board, .25f);
            advance(board, 3.1f);
            check("combo drops back after three seconds", board.combo() == 1);
        } catch (Exception error) {
            check("combo reset helper failed: " + error, false);
        }
    }

    private static void boostMovesSooner() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(8));
        board.start(false);
        board.setBoost(true);
        advance(board, .17f);
        check("boost takes a step before the normal interval",
                board.segmentX(0) > 13 && board.boost());
        board.setBoost(false);
        check("releasing boost clears the flag", !board.boost());
    }

    private static void invincibilityProtectsThenExpires() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(9));
        board.start(false);
        SnakeBoard.Predator[] predators = (SnakeBoard.Predator[]) get(board, "predators");
        SnakeBoard.Predator fox = new SnakeBoard.Predator();
        fox.kind = SnakeBoard.PredatorKind.FOX;
        fox.x = board.segmentX(0);
        fox.y = board.segmentY(0);
        fox.dir = MazeBoard.Direction.LEFT;
        fox.timer = 999f;
        predators[0] = fox;
        set(board, "invincible", 2f);
        advance(board, .1f);
        check("shield blocks a predator", board.mode() == SnakeBoard.Mode.PLAYING);
        set(board, "invincible", 0f);
        advance(board, .1f);
        check("predator kills once the shield expires",
                board.mode() == SnakeBoard.Mode.DYING
                        && events.lastCause == SnakeBoard.Cause.FOX);
    }

    private static void questionGenerationIsValid() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(10));
        int addition = 0, subtraction = 0;
        boolean[] correctPosition = new boolean[4];
        boolean ok = true;
        for (int i = 0; i < 20000 && ok; i++) {
            board.generateQuestion();
            int answer = board.questionAnswer();
            int a = board.questionA();
            int b = board.questionB();
            if (board.questionSubtract()) {
                subtraction++;
                ok = a >= 2 && a <= 20 && b >= 1 && b <= a && answer == a - b;
            } else {
                addition++;
                ok = a >= 1 && b >= 1 && a + b <= 20 && answer == a + b;
            }
            ok &= answer >= 0 && answer <= 20;
            boolean[] seen = new boolean[21];
            int matches = 0;
            for (int option = 0; option < 4; option++) {
                int value = board.option(option);
                if (value < 0 || value > 20 || seen[value]) {
                    ok = false;
                    break;
                }
                seen[value] = true;
                if (value == answer) {
                    matches++;
                    correctPosition[option] = true;
                }
            }
            ok &= matches == 1;
            String text = board.questionText();
            ok &= text.startsWith(a + (board.questionSubtract() ? " - " : " + ") + b);
        }
        check("20000 questions are valid 0-20 problems", ok);
        check("both addition and subtraction appear", addition > 0 && subtraction > 0);
        check("correct answer reaches every option slot",
                correctPosition[0] && correctPosition[1] && correctPosition[2] && correctPosition[3]);
    }

    private static void correctAnswerRevives() {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(11));
        board.start(false);
        crashIntoWall(board);
        advance(board, 1.2f);
        int correct = correctOption(board);
        select(board, correct);
        board.submitAnswer();
        check("correct answer enters revive", board.mode() == SnakeBoard.Mode.REVIVING);
        check("correct answer consumes one star", board.revivesLeft() == 4);
        check("correct answer grants a shield", board.invincible() >= 2.9f);
        check("revive puts the snake back at four in bounds",
                board.length() == 4 && snakeInBounds(board));
        check("revive keeps the current level", board.level() == 1 && board.clearedLevels() == 0);
        advance(board, 1f);
        check("snake resumes after the revive animation",
                board.mode() == SnakeBoard.Mode.PLAYING && events.revives == 1);
    }

    private static void wrongAnswerEndsRun() {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(12));
        board.start(false);
        crashIntoWall(board);
        advance(board, 1.2f);
        int wrong = wrongOption(board);
        select(board, wrong);
        board.submitAnswer();
        check("wrong answer shows the correction first",
                board.mode() == SnakeBoard.Mode.QUESTION_RESULT);
        check("wrong answer is reported", events.answers == 1 && !events.lastCorrect);
        advance(board, 1.9f);
        check("wrong answer ends the run", board.mode() == SnakeBoard.Mode.OVER);
        check("game over is reported once", events.games == 1);
    }

    private static void reviveLimitEndsRunWithoutQuestion() {
        for (boolean challenge : new boolean[]{false, true}) {
            Events events = new Events();
            SnakeBoard board = new SnakeBoard(events, new Random(13 + (challenge ? 1 : 0)));
            board.start(challenge);
            int revives = challenge ? 3 : 5;
            for (int i = 0; i < revives; i++) {
                crashIntoWall(board);
                advance(board, 1.2f);
                if (board.mode() != SnakeBoard.Mode.QUESTION) break;
                select(board, correctOption(board));
                board.submitAnswer();
                advance(board, 1f);
            }
            check((challenge ? "challenge" : "relaxed") + " run reaches the last life",
                    board.mode() == SnakeBoard.Mode.PLAYING && board.revivesLeft() == 0);
            int questions = events.questions;
            crashIntoWall(board);
            advance(board, 1.2f);
            check((challenge ? "challenge" : "relaxed")
                    + " run ends without another question",
                    board.mode() == SnakeBoard.Mode.OVER && events.questions == questions);
        }
    }

    private static void encodeRestoreRoundTrip() throws Exception {
        boolean ok = true;
        for (int stage = 0; stage < 4; stage++) {
            SnakeBoard board = new SnakeBoard(new Events(), new Random(20 + stage));
            board.start(stage == 1);
            if (stage == 0) {
                advance(board, .5f);
            } else if (stage == 1) {
                crashIntoWall(board);
                advance(board, 1.2f);
            } else if (stage == 2) {
                crashIntoWall(board);
                advance(board, 1.2f);
                select(board, correctOption(board));
                board.submitAnswer();
                advance(board, 1f);
            } else {
                clearFoods(board);
                for (int i = 0; i < 4; i++) {
                    placeFood(board, 0, SnakeBoard.FoodKind.CARROT,
                            board.segmentX(0) + 1, board.segmentY(0));
                    advance(board, .25f);
                }
            }
            String encoded = board.encode();
            SnakeBoard restored = new SnakeBoard(new Events(), new Random(99));
            boolean accepted = restored.restore(encoded);
            ok &= accepted;
            if (accepted) {
                ok &= encoded.equals(restored.encode());
                ok &= restored.mode() == board.mode();
                ok &= restored.score() == board.score();
                ok &= restored.length() == board.length();
                ok &= restored.revivesLeft() == board.revivesLeft();
                ok &= restored.level() == board.level();
                ok &= restored.clearedLevels() == board.clearedLevels();
                ok &= restored.levelFoods() == board.levelFoods();
                ok &= restored.levelTarget() == board.levelTarget();
                ok &= restored.maxLength() == board.maxLength();
                ok &= restored.questionText().equals(board.questionText());
            }
        }
        check("save states round-trip in play, question, revive and level clear", ok);
    }

    private static void rejectsBadSaves() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(30));
        board.start(false);
        advance(board, .5f);
        String good = board.encode();
        check("null save is rejected", !board.restore(null));
        check("garbage is rejected", !board.restore("not a save"));
        check("truncated save is rejected", !board.restore(good.substring(0, good.length() / 2)));
        check("unknown mode is rejected", !board.restore(good.replaceFirst("^v1;\\d+;", "v1;99;")));
        check("missing snake is rejected", !board.restore(good.replaceAll(";[^;]*;[^;]*;[^;]*$", ";")));
        String[] targetParts = good.split(";", -1);
        String[] levelParts = targetParts[23].split(",", -1);
        levelParts[2] = levelParts[3];
        targetParts[1] = Integer.toString(SnakeBoard.Mode.PLAYING.ordinal());
        targetParts[23] = String.join(",", levelParts);
        check("playing at a completed food target is rejected",
                !board.restore(String.join(";", targetParts)));
    }

    private static void foodsNeverOverlapSnake() {
        boolean ok = true;
        SnakeBoard board = new SnakeBoard(new Events(), new Random(31));
        board.start(false);
        for (int i = 0; i < 600 && ok; i++) {
            advance(board, 1f / 60f);
            ok &= foodsValid(board);
            if (board.mode() != SnakeBoard.Mode.PLAYING) break;
        }
        check("foods stay inside the lawn", ok);
        // Force a fresh respawn on a new run and verify the replacement is still legal.
        try {
            SnakeBoard fresh = new SnakeBoard(new Events(), new Random(33));
            fresh.start(false);
            clearFoods(fresh);
            int headX = fresh.segmentX(0);
            int headY = fresh.segmentY(0);
            placeFood(fresh, 0, SnakeBoard.FoodKind.CARROT, headX + 1, headY);
            advance(fresh, .25f);
            advance(fresh, .7f);
            check("a respawned food stays legal",
                    foodsValid(fresh) && nonButterflyFoodsOffSnake(fresh));
        } catch (Exception error) {
            check("respawn check failed: " + error, false);
        }
    }

    private static void longSnakeReviveStaysPlaceable() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(40));
        board.start(false);
        int[] x = (int[]) get(board, "bodyX");
        int[] y = (int[]) get(board, "bodyY");
        int index = 0;
        for (int col = 5; col >= 0; col--) { x[index] = col; y[index] = 5; index++; }
        for (int col = 0; col <= 11; col++) { x[index] = col; y[index] = 6; index++; }
        for (int col = 11; col >= 0; col--) { x[index] = col; y[index] = 7; index++; }
        set(board, "length", index);
        set(board, "pendingGrowth", 1);
        java.lang.reflect.Method revive = SnakeBoard.class.getDeclaredMethod("revive");
        revive.setAccessible(true);
        revive.invoke(board);
        boolean ok = board.length() == 4;
        for (int i = 0; i < board.length(); i++) {
            if (board.segmentX(i) < 0 || board.segmentX(i) >= SnakeBoard.COLS
                    || board.segmentY(i) < 0 || board.segmentY(i) >= SnakeBoard.ROWS) ok = false;
            if (i > 0 && Math.abs(board.segmentX(i) - board.segmentX(i - 1))
                    + Math.abs(board.segmentY(i) - board.segmentY(i - 1)) != 1) ok = false;
        }
        check("a very long snake revives inside the lawn", ok);
        check("revive drops queued growth", ((Integer) get(board, "pendingGrowth")) == 0);
    }

    private static void shieldBlocksHeadOnPredator() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(47));
        board.start(false);
        clearFoods(board);
        SnakeBoard.Predator[] predators = (SnakeBoard.Predator[]) get(board, "predators");
        SnakeBoard.Predator fox = new SnakeBoard.Predator();
        fox.kind = SnakeBoard.PredatorKind.FOX;
        fox.dir = MazeBoard.Direction.LEFT;
        fox.timer = 999f;
        fox.x = board.segmentX(0) + 1;
        fox.y = board.segmentY(0);
        predators[0] = fox;
        set(board, "invincible", 2f);
        advance(board, .25f);
        check("shield lets the head pass through a predator",
                board.mode() == SnakeBoard.Mode.PLAYING);
        set(board, "invincible", 0f);
        fox.x = board.segmentX(0) + 1;
        fox.y = board.segmentY(0);
        advance(board, .25f);
        check("without a shield the head-on collision kills", board.mode() == SnakeBoard.Mode.DYING);
    }

    private static void levelClearAdvances() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(50));
        board.start(false);
        clearFoods(board);
        for (int i = 0; i < 4; i++) {
            placeFood(board, 0, SnakeBoard.FoodKind.CARROT,
                    board.segmentX(0) + 1, board.segmentY(0));
            advance(board, .25f);
        }
        check("four level-one foods clear the level",
                board.mode() == SnakeBoard.Mode.LEVEL_CLEAR && board.level() == 1
                        && board.clearedLevels() == 1);
        check("level clear is reported", events.levelClears == 1 && !events.lastFinal);
        int maxLength = board.maxLength();
        int scoreBefore = board.score();
        int foodsBefore = board.foodsEaten();
        int revivesBefore = board.revivesLeft();
        float elapsedBefore = board.elapsed();
        check("max length records level-one growth", maxLength >= 5);
        advance(board, 2.3f);
        check("level two starts with a fresh snake and progress",
                board.mode() == SnakeBoard.Mode.PLAYING && board.level() == 2
                        && board.clearedLevels() == 1 && board.levelFoods() == 0
                        && board.levelTarget() == 5 && board.length() == 4);
        check("level two keeps the longest length", board.maxLength() >= maxLength);
        check("level two carries score, foods and revives",
                board.score() == scoreBefore && board.foodsEaten() == foodsBefore
                        && board.revivesLeft() == revivesBefore
                        && board.elapsed() >= elapsedBefore);
        check("level start is reported", events.levelStarts >= 2);
    }

    private static void finalLevelClear() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(51));
        board.start(false);
        clearFoods(board);
        set(board, "level", 8);
        set(board, "clearedLevels", 7);
        set(board, "levelTarget", SnakeBoard.targetForLevel(8));
        set(board, "levelFoods", 11);
        placeFood(board, 0, SnakeBoard.FoodKind.CARROT,
                board.segmentX(0) + 1, board.segmentY(0));
        advance(board, .25f);
        check("the twelfth level-eight food clears the final level",
                board.mode() == SnakeBoard.Mode.LEVEL_CLEAR && board.clearedLevels() == 8);
        check("final level clear is flagged", events.levelClears == 1 && events.lastFinal);
        advance(board, 2.3f);
        check("the final level clear ends the run",
                board.mode() == SnakeBoard.Mode.OVER && events.games == 1);
    }

    private static void levelPredatorSchedule() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(52));
        board.start(false);
        check("level one has no predators", board.nextPredatorIn() == -1);
        set(board, "level", 2);
        set(board, "levelTime", 0f);
        set(board, "predatorsSpawned", 0);
        check("level two schedules its first fox at six seconds", board.nextPredatorIn() == 6);
        set(board, "levelTime", 5.95f);
        advance(board, .1f);
        check("level two spawns the fox on schedule",
                board.predatorsSpawned() >= 1 && events.predators >= 1);
        Events challengeEvents = new Events();
        SnakeBoard challenge = new SnakeBoard(challengeEvents, new Random(55));
        challenge.start(true);
        set(challenge, "level", 2);
        set(challenge, "levelTime", 0f);
        set(challenge, "predatorsSpawned", 0);
        check("challenge advances the first fox to about 4.5 seconds",
                challenge.nextPredatorIn() == 5);
    }

    private static void blueberryGrantsShield() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(57));
        board.start(false);
        clearFoods(board);
        placeFood(board, 0, SnakeBoard.FoodKind.BLUEBERRY,
                board.segmentX(0) + 1, board.segmentY(0));
        advance(board, .25f);
        check("blueberry is eaten and grants a six-second shield",
                board.mode() == SnakeBoard.Mode.PLAYING && board.foodShield()
                        && board.invincible() >= SnakeBoard.SHIELD_FOOD_TIME - .1f);
        SnakeBoard restored = new SnakeBoard(new Events(), new Random(58));
        boolean accepted = restored.restore(board.encode());
        check("the food shield survives save and restore",
                accepted && restored.foodShield()
                        && restored.invincible() >= SnakeBoard.SHIELD_FOOD_TIME - .1f);
        boostShieldBlocksPredator(board);
        set(board, "invincible", .1f);
        advance(board, .2f);
        check("the shield expires and clears", board.invincible() == 0f && !board.foodShield());
    }

    private static void boostShieldBlocksPredator(SnakeBoard board) throws Exception {
        int headX = board.segmentX(0);
        int headY = board.segmentY(0);
        SnakeBoard.Predator[] predators = (SnakeBoard.Predator[]) get(board, "predators");
        SnakeBoard.Predator fox = new SnakeBoard.Predator();
        fox.kind = SnakeBoard.PredatorKind.FOX;
        fox.dir = MazeBoard.Direction.LEFT;
        fox.timer = 999f;
        fox.x = headX + 1;
        fox.y = headY;
        predators[0] = fox;
        advance(board, .25f);
        check("the blueberry shield blocks a predator", board.mode() == SnakeBoard.Mode.PLAYING);
    }

    private static void onlyTheHeadIsVulnerable() throws Exception {
        Events events = new Events();
        SnakeBoard board = new SnakeBoard(events, new Random(59));
        board.start(false);
        clearFoods(board);
        set(board, "invincible", 0f);
        SnakeBoard.Predator[] predators = (SnakeBoard.Predator[]) get(board, "predators");
        SnakeBoard.Predator fox = new SnakeBoard.Predator();
        fox.kind = SnakeBoard.PredatorKind.FOX;
        fox.dir = MazeBoard.Direction.LEFT;
        fox.timer = 999f;
        fox.x = board.segmentX(2);
        fox.y = board.segmentY(2);
        predators[0] = fox;
        advance(board, .25f);
        check("a predator on the body does not eat the snake",
                board.mode() == SnakeBoard.Mode.PLAYING);
        fox.x = board.segmentX(0) + board.direction().dx;
        fox.y = board.segmentY(0) + board.direction().dy;
        advance(board, .25f);
        check("a predator on the next head cell eats the snake",
                board.mode() == SnakeBoard.Mode.DYING);
    }

    private static void oldSaveDefaultsToLevelOne() {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(53));
        board.start(false);
        advance(board, .5f);
        String encoded = board.encode();
        String prev = encoded.substring(0, encoded.lastIndexOf(';'));
        SnakeBoard restoredPrev = new SnakeBoard(new Events(), new Random(54));
        boolean acceptedPrev = restoredPrev.restore(prev);
        check("a 24-part 0.11.0 save still loads",
                acceptedPrev && restoredPrev.level() == 1
                        && restoredPrev.clearedLevels() == 0 && !restoredPrev.foodShield());
        String old = prev.substring(0, prev.lastIndexOf(';'));
        SnakeBoard restored = new SnakeBoard(new Events(), new Random(55));
        boolean accepted = restored.restore(old);
        check("a 23-part 0.10.0 save still loads",
                accepted && restored.level() == 1 && restored.clearedLevels() == 0
                        && restored.levelTarget() == 4);
        String older = old.substring(0, old.lastIndexOf(';'));
        SnakeBoard restored22 = new SnakeBoard(new Events(), new Random(56));
        check("a 22-part 0.9.0 save still loads",
                restored22.restore(older) && restored22.level() == 1
                        && restored22.levelTarget() == 4);
    }

    private static void nanSaveIsRejected() throws Exception {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(48));
        board.start(false);
        advance(board, .5f);
        String good = board.encode();
        boolean ok = !board.restore(nanField(good, 4));
        ok &= !board.restore(nanField(good, 12));
        String[] parts = good.split(";", -1);
        String[] foods = parts[19].split(" ", -1);
        String[] first = foods[0].split(",", -1);
        first[3] = "NaN";
        foods[0] = String.join(",", first);
        parts[19] = String.join(" ", foods);
        ok &= !board.restore(String.join(";", parts));
        check("NaN and infinite floats are rejected", ok);
    }

    private static String nanField(String encoded, int index) {
        String[] parts = encoded.split(";", -1);
        parts[index] = "NaN";
        return String.join(";", parts);
    }

    private static void foodTableMatchesRules() {
        boolean ok = SnakeBoard.FoodKind.CARROT.points == 10
                && SnakeBoard.FoodKind.CARROT.growth == 1
                && SnakeBoard.FoodKind.APPLE.points == 15
                && SnakeBoard.FoodKind.APPLE.growth == 1
                && SnakeBoard.FoodKind.STRAWBERRY.points == 20
                && SnakeBoard.FoodKind.STRAWBERRY.growth == 2
                && SnakeBoard.FoodKind.CUPCAKE.points == 50
                && SnakeBoard.FoodKind.CUPCAKE.growth == 2
                && SnakeBoard.FoodKind.RABBIT.points == 35
                && SnakeBoard.FoodKind.RABBIT.growth == 2
                && SnakeBoard.FoodKind.BUTTERFLY.points == 60
                && SnakeBoard.FoodKind.BUTTERFLY.growth == 1
                && SnakeBoard.FoodKind.BLUEBERRY.points == 25
                && SnakeBoard.FoodKind.BLUEBERRY.growth == 1
                && SnakeBoard.FoodKind.BLUEBERRY.grantsShield()
                && !SnakeBoard.FoodKind.CARROT.grantsShield();
        check("the seven food values match the rules", ok);
    }

    private static void butterflyMayCrossTheBodyOnRestore() throws Exception {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(41));
        board.start(false);
        clearFoods(board);
        SnakeBoard.Food[] foods = (SnakeBoard.Food[]) get(board, "foods");
        for (SnakeBoard.Food food : foods) food.respawn = 0;
        foods[0].alive = true;
        foods[0].kind = SnakeBoard.FoodKind.BUTTERFLY;
        foods[0].x = board.segmentX(1);
        foods[0].y = board.segmentY(1);
        foods[0].respawn = 0;
        foods[0].moveTimer = 0;
        String encoded = board.encode();
        SnakeBoard restored = new SnakeBoard(new Events(), new Random(42));
        check("a butterfly saved over the body restores", restored.restore(encoded));
    }

    private static void growthTwoIsSplitAcrossSteps() throws Exception {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(43));
        board.start(false);
        clearFoods(board);
        SnakeBoard.Food[] foods = (SnakeBoard.Food[]) get(board, "foods");
        for (SnakeBoard.Food food : foods) food.respawn = 0;
        int headX = board.segmentX(0);
        int headY = board.segmentY(0);
        placeFood(board, 0, SnakeBoard.FoodKind.STRAWBERRY, headX + 1, headY);
        advance(board, .25f);
        check("a +2 food grows one segment immediately", board.length() == 5);
        check("the first growth step has no duplicate body cell", bodyIsUnique(board));
        SnakeBoard restored = new SnakeBoard(new Events(), new Random(44));
        check("the split growth state saves and restores", restored.restore(board.encode()));
        advance(board, .25f);
        check("the queued growth completes on the next step", board.length() == 6);
        check("the completed growth has no duplicate body cell", bodyIsUnique(board));
        SnakeBoard restored2 = new SnakeBoard(new Events(), new Random(45));
        check("the completed growth state saves and restores", restored2.restore(board.encode()));
    }

    private static void boostIsAboutOneAndAHalfTimes() throws Exception {
        SnakeBoard normal = new SnakeBoard(new Events(), new Random(46));
        normal.start(false);
        clearFoods(normal);
        int normalX = normal.segmentX(0);
        advance(normal, 1f);
        int normalSteps = normal.segmentX(0) - normalX;
        SnakeBoard boosted = new SnakeBoard(new Events(), new Random(46));
        boosted.start(false);
        clearFoods(boosted);
        int boostedX = boosted.segmentX(0);
        boosted.setBoost(true);
        advance(boosted, 1f);
        int boostedSteps = boosted.segmentX(0) - boostedX;
        check("boost is about 1.5x (" + boostedSteps + " vs " + normalSteps + ")",
                boostedSteps >= normalSteps + 1 && boostedSteps <= Math.round(normalSteps * 1.8f));
    }

    private static boolean bodyIsUnique(SnakeBoard board) {
        boolean[] seen = new boolean[SnakeBoard.COLS * SnakeBoard.ROWS];
        for (int i = 0; i < board.length(); i++) {
            int cell = board.segmentY(i) * SnakeBoard.COLS + board.segmentX(i);
            if (seen[cell]) return false;
            seen[cell] = true;
        }
        return true;
    }

    private static void speedLevelMaxesOut() throws Exception {
        SnakeBoard board = new SnakeBoard(new Events(), new Random(32));
        board.start(false);
        set(board, "length", 34);
        check("long snake reaches speed five", board.speedLevel() == 5);
        set(board, "length", 4);
        check("short snake returns to speed one", board.speedLevel() == 1);
    }

    // --- helpers -----------------------------------------------------------

    private static void advance(SnakeBoard board, float seconds) {
        int frames = Math.max(1, Math.round(seconds * 120f));
        for (int i = 0; i < frames; i++) {
            board.update(1f / 120f);
        }
    }

    private static void crashIntoWall(SnakeBoard board) {
        for (int i = 0; i < 500 && board.mode() == SnakeBoard.Mode.PLAYING; i++) {
            board.update(1f / 120f);
        }
    }

    private static int correctOption(SnakeBoard board) {
        for (int i = 0; i < 4; i++) {
            if (board.option(i) == board.questionAnswer()) return i;
        }
        return 0;
    }

    private static int wrongOption(SnakeBoard board) {
        for (int i = 0; i < 4; i++) {
            if (board.option(i) != board.questionAnswer()) return i;
        }
        return 0;
    }

    private static void select(SnakeBoard board, int index) {
        int current = board.selectedOption();
        if (current / 2 != index / 2) board.selectOption(MazeBoard.Direction.DOWN);
        if (current % 2 != index % 2) board.selectOption(MazeBoard.Direction.RIGHT);
    }

    private static int aliveFoods(SnakeBoard board) {
        int count = 0;
        for (int i = 0; i < board.foodCount(); i++) {
            if (board.food(i).alive) count++;
        }
        return count;
    }

    private static boolean foodsValid(SnakeBoard board) {
        boolean[] seen = new boolean[SnakeBoard.COLS * SnakeBoard.ROWS];
        for (int i = 0; i < board.foodCount(); i++) {
            SnakeBoard.Food food = board.food(i);
            if (!food.alive) continue;
            if (food.x < 0 || food.x >= SnakeBoard.COLS || food.y < 0
                    || food.y >= SnakeBoard.ROWS) return false;
            int cell = food.y * SnakeBoard.COLS + food.x;
            if (seen[cell]) return false;
            seen[cell] = true;
        }
        return true;
    }

    private static boolean nonButterflyFoodsOffSnake(SnakeBoard board) {
        for (int i = 0; i < board.foodCount(); i++) {
            SnakeBoard.Food food = board.food(i);
            if (!food.alive || food.kind == SnakeBoard.FoodKind.BUTTERFLY) continue;
            for (int segment = 0; segment < board.length(); segment++) {
                if (food.x == board.segmentX(segment) && food.y == board.segmentY(segment)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean optionsValid(SnakeBoard board) {
        boolean[] seen = new boolean[21];
        int matches = 0;
        for (int i = 0; i < 4; i++) {
            int value = board.option(i);
            if (value < 0 || value > 20 || seen[value]) return false;
            seen[value] = true;
            if (value == board.questionAnswer()) matches++;
        }
        return matches == 1;
    }

    private static boolean snakeInBounds(SnakeBoard board) {
        for (int i = 0; i < board.length(); i++) {
            if (board.segmentX(i) < 0 || board.segmentX(i) >= SnakeBoard.COLS
                    || board.segmentY(i) < 0 || board.segmentY(i) >= SnakeBoard.ROWS) return false;
        }
        return true;
    }

    private static void clearFoods(SnakeBoard board) throws Exception {
        SnakeBoard.Food[] foods = (SnakeBoard.Food[]) get(board, "foods");
        for (SnakeBoard.Food food : foods) {
            food.alive = false;
            food.respawn = 999f;
        }
    }

    private static void placeFood(SnakeBoard board, int index, SnakeBoard.FoodKind kind,
            int x, int y) throws Exception {
        SnakeBoard.Food[] foods = (SnakeBoard.Food[]) get(board, "foods");
        SnakeBoard.Food food = foods[index];
        food.alive = true;
        food.kind = kind;
        food.x = x;
        food.y = y;
        food.respawn = 0;
        food.moveTimer = 0;
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = SnakeBoard.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = SnakeBoard.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void check(String label, boolean condition) {
        if (condition) {
            passed++;
        } else {
            failures++;
            System.err.println("FAIL: " + label);
        }
    }
}
