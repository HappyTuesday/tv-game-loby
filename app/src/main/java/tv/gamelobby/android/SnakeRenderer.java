package tv.gamelobby.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import tv.gamelobby.android.SnakeScores.Entry;

/** All vector drawing for Snake Garden, rasterized directly at buffer resolution. */
final class SnakeRenderer {
    interface Host {
        String text(int id);
        String text(int id, Object... args);
        List<Entry> ranking();
        Entry currentEntry();
        int currentRank();
        int selectedAction();
        boolean newBest();
        boolean stored();
        boolean clearConfirm();
        int clearChoice();
        boolean resultCleared();
        boolean titleChallenge();
    }

    private static final int W = 1920, H = 1080;
    private static final float BX = 192, BY = 132, CELL = 64;
    private static final float BW = SnakeBoard.COLS * CELL;
    private static final float BH = SnakeBoard.ROWS * CELL;
    private static final int INK = 0xff244d3a;
    private static final int INK_SOFT = 0xff3c6f58;
    private static final int CREAM = 0xfffff8e7;
    private static final int CREAM_DEEP = 0xffffefc9;
    private static final int GOLD = 0xffffc94d;
    private static final int SHIELD_BLUE = 0xff4f9be8;
    private static final int GOLD_DEEP = 0xffe8a93c;
    private static final int MINT = 0xff61d6c5;
    private static final int MINT_SOFT = 0xffa9efe0;
    private static final int CORAL = 0xffe96b5b;
    private static final int GRASS_LIGHT = 0xffb2e8a1;
    private static final int GRASS_DARK = 0xff96d487;
    private static final int WOOD = 0xffd9a45e;
    private static final int WOOD_DARK = 0xffb57c3e;
    private static final int SHADOW = 0x330d2a1e;
    private static final int DARK_PANEL = 0xf01a3a2e;
    private static final int WHITE = 0xffffffff;

    private final Host host;
    private final SnakeBoard board;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface rounded = Typeface.create("sans-serif-rounded", Typeface.BOLD);
    private final RectF rect = new RectF();
    private final RectF rect2 = new RectF();
    private final Path path = new Path();
    private final Path clip = new Path();
    private final Random decor = new Random(20260613);

    private final float[] headX = new float[SnakeBoard.MAX_LENGTH];
    private final float[] headY = new float[SnakeBoard.MAX_LENGTH];

    private final Shader sky;
    private final Shader grass;
    private final Shader hudShade;
    private final Shader bodyShade;
    private final Shader vignette;

    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Floater> floaters = new ArrayList<>();
    private Callout callout;

    private Bitmap backdrop;
    private int backdropWidth, backdropHeight;
    private boolean backdropFailed;
    private float clock;
    private float shake, flash;
    private int flashColor;
    private float headPulse;
    private float displayScore;
    private int shownScore = -1;
    private String scoreText = "0";
    private String bestText = "";
    private int bestShown = -1;
    private float resultClock;

    SnakeRenderer(Host host, SnakeBoard board) {
        this.host = host;
        this.board = board;
        sky = new LinearGradient(0, 0, 0, H,
                new int[]{0xfffff3d6, 0xffe7f5d8, 0xffc9ecd7}, new float[]{0f, .16f, 1f},
                Shader.TileMode.CLAMP);
        grass = new LinearGradient(0, BY, 0, H,
                new int[]{0xffb9e8a5, 0xff9bdc8e, 0xff8ed184},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        hudShade = new LinearGradient(0, 20, 0, 114,
                new int[]{0xf0224a3b, 0xf0173329}, null, Shader.TileMode.CLAMP);
        bodyShade = new LinearGradient(0, BY, 0, BY + BH,
                new int[]{0xff79e2b9, 0xff5fd3a8, 0xff43bd92}, null, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(W / 2f, H / 2f, 980,
                new int[]{0x00000000, 0x00000000, 0x2a123524},
                new float[]{0f, .68f, 1f}, Shader.TileMode.CLAMP);
    }

    // --- per-frame ---------------------------------------------------------

    void update(float dt) {
        clock += dt;
        shake = Math.max(0, shake - dt * 3.6f);
        flash = Math.max(0, flash - dt * 3.2f);
        headPulse = Math.max(0, headPulse - dt * 4.5f);
        if (board.mode() == SnakeBoard.Mode.OVER) resultClock += dt;
        else resultClock = 0;
        float target = board.score();
        displayScore += (target - displayScore) * Math.min(1f, dt * 9f);
        if (Math.abs(target - displayScore) < .6f) displayScore = target;
        int shown = Math.round(displayScore);
        if (shown != shownScore) {
            shownScore = shown;
            scoreText = formatScore(shown);
        }
        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle particle = particles.get(i);
            particle.life -= dt;
            if (particle.life <= 0) {
                particles.remove(i);
                continue;
            }
            particle.x += particle.vx * dt;
            particle.y += particle.vy * dt;
            particle.vy += particle.gravity * dt;
            particle.rotation += particle.spin * dt;
        }
        for (int i = floaters.size() - 1; i >= 0; i--) {
            Floater floater = floaters.get(i);
            floater.life -= dt;
            if (floater.life <= 0) {
                floaters.remove(i);
                continue;
            }
            floater.y = Math.max(150f, floater.y - 44f * dt);
        }
        if (callout != null) {
            callout.life -= dt;
            if (callout.life <= 0) callout = null;
        }
        List<Entry> ranking = host.ranking();
        if (ranking.isEmpty()) {
            if (bestShown != -1) {
                bestShown = -1;
                bestText = "";
            }
        } else {
            int best = ranking.get(0).level;
            if (best != bestShown) {
                bestShown = best;
                bestText = best >= SnakeBoard.MAX_LEVEL
                        ? host.text(R.string.snake_level_best_final)
                        : best <= 0 ? host.text(R.string.snake_level_zero)
                        : host.text(R.string.snake_level_best_value, best);
            }
        }
    }

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        ensureBackdrop(width, height);
        if (backdrop != null) {
            canvas.drawBitmap(backdrop, 0, 0, null);
        } else {
            canvas.drawColor(0xffdff3d4);
        }
        float scale = Math.min(width / (float) W, height / (float) H);
        float ox = (width - W * scale) / 2f;
        float oy = (height - H * scale) / 2f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);
        if (backdrop == null) drawStaticBackground(canvas);
        if (shake > 0) {
            float amplitude = shake * 10f;
            canvas.translate((float) Math.sin(clock * 67f) * amplitude,
                    (float) Math.cos(clock * 53f) * amplitude * .7f);
        }
        drawDriftingMotes(canvas);
        if (board.mode() == SnakeBoard.Mode.TITLE) {
            drawTitle(canvas);
        } else {
            drawGame(canvas);
            if (board.mode() == SnakeBoard.Mode.QUESTION
                    || board.mode() == SnakeBoard.Mode.QUESTION_RESULT
                    || (board.mode() == SnakeBoard.Mode.REVIVING && board.answered())) {
                drawQuestion(canvas);
            }
            if (board.mode() == SnakeBoard.Mode.LEVEL_CLEAR) drawLevelClear(canvas);
            if (board.mode() == SnakeBoard.Mode.OVER) drawResult(canvas);
        }
        drawEffects(canvas);
        if (flash > 0) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(flashColor, Math.min(1f, flash * .9f)));
            canvas.drawRect(0, 0, W, H, paint);
        }
        canvas.restore();
    }

    void releaseBackdrop() {
        if (backdrop != null) {
            backdrop.recycle();
            backdrop = null;
        }
        backdropWidth = backdropHeight = 0;
    }

    void resetEffects() {
        particles.clear();
        floaters.clear();
        callout = null;
        shake = flash = headPulse = 0;
        displayScore = board.score();
        shownScore = -1;
        resultClock = 0;
    }

    String describe() {
        if (board.mode() == SnakeBoard.Mode.TITLE) {
            return host.text(R.string.snake_title_accessibility,
                    host.text(host.titleChallenge() ? R.string.snake_mode_challenge
                            : R.string.snake_mode_relaxed));
        }
        if (board.mode() == SnakeBoard.Mode.OVER) {
            if (host.clearConfirm()) {
                String choice = host.text(host.clearChoice() == 0
                        ? R.string.snake_clear_cancel : R.string.snake_clear_yes);
                return host.text(R.string.snake_clear_accessibility, choice);
            }
            String rank = host.currentRank() > 0
                    ? host.text(R.string.snake_current_rank, host.currentRank())
                    : host.text(R.string.snake_rank_none);
            String action = host.text(host.selectedAction() == 0 ? R.string.snake_replay
                    : host.selectedAction() == 1 ? R.string.snake_lobby
                    : R.string.snake_clear_scores);
            return host.text(R.string.snake_result_accessibility, board.clearedLevels(),
                    SnakeBoard.MAX_LEVEL, board.score(), rank, action);
        }
        if (board.mode() == SnakeBoard.Mode.LEVEL_CLEAR) {
            if (board.clearedLevels() >= SnakeBoard.MAX_LEVEL) {
                return host.text(R.string.snake_level_clear_accessibility_final,
                        board.levelFoods(), board.levelTarget());
            }
            return host.text(R.string.snake_level_clear_accessibility, board.level(),
                    board.levelFoods(), board.levelTarget());
        }
        if (board.mode() == SnakeBoard.Mode.QUESTION
                || board.mode() == SnakeBoard.Mode.QUESTION_RESULT
                || board.mode() == SnakeBoard.Mode.REVIVING) {
            String option = optionLetter(board.selectedOption()) + " "
                    + board.option(board.selectedOption());
            return host.text(R.string.snake_question_accessibility, board.questionText(), option);
        }
        String base = host.text(R.string.snake_accessibility, board.level(), board.levelFoods(),
                board.levelTarget(), board.score(), board.length(), board.combo(),
                board.revivesLeft(), board.speedLevel());
        if (board.invincible() > 0) {
            base += "，" + host.text(R.string.snake_shield_status,
                    Math.max(1, (int) Math.ceil(board.invincible())));
        }
        return base;
    }

    // --- effects -----------------------------------------------------------

    void fxEat(SnakeBoard.FoodKind kind, int points, int combo) {
        float cx = BX + (board.segmentX(0) + .5f) * CELL;
        float cy = BY + (board.segmentY(0) + .5f) * CELL;
        int color = foodColor(kind);
        burst(cx, cy, color, 9, 150f, .55f, 5f, 0);
        float floatX = Math.max(250, Math.min(W - 250, cx));
        floaters.add(new Floater(floatX, Math.max(156, cy - 18),
                host.text(R.string.snake_eat_points, points), color, 26));
        if (combo >= 2) {
            floaters.add(new Floater(floatX, Math.max(132, cy - 48),
                    host.text(R.string.snake_combo_callout, combo), GOLD_DEEP, 25));
        }
        headPulse = Math.min(1.2f, headPulse + .9f);
        flash = Math.max(flash, .12f);
        flashColor = color;
        if (kind.grantsShield()) {
            callout = new Callout(host.text(R.string.snake_shield_callout),
                    host.text(R.string.snake_shield_callout_sub), SHIELD_BLUE, 1.8f);
            burst(cx, cy, SHIELD_BLUE, 18, 220f, .9f, 6f, 1);
        }
    }

    void fxDeath() {
        shake = 1f;
        flash = .65f;
        flashColor = CORAL;
        for (int i = 0; i < board.length(); i += 2) {
            float cx = BX + (board.segmentX(i) + .5f) * CELL;
            float cy = BY + (board.segmentY(i) + .5f) * CELL;
            burst(cx, cy, i % 4 == 0 ? 0xffe96b5b : 0xffffb45e, 3, 120f, .7f, 5f, 1);
        }
        burst(BX + (board.segmentX(0) + .5f) * CELL, BY + (board.segmentY(0) + .5f) * CELL,
                0xffff9fb2, 12, 190f, .9f, 7f, 2);
    }

    void fxQuestion() {
        flash = .18f;
        flashColor = 0xfffff1c8;
    }

    void fxAnswer(boolean correct) {
        flash = .45f;
        flashColor = correct ? 0xff7fd6a0 : 0xffe96b5b;
        if (correct) {
            burst(W / 2f, 420, GOLD, 26, 260f, 1.1f, 7f, 1);
        }
    }

    void fxRevive() {
        burst(BX + (board.segmentX(0) + .5f) * CELL, BY + (board.segmentY(0) + .5f) * CELL,
                GOLD, 26, 220f, 1.1f, 7f, 1);
        flash = .35f;
        flashColor = 0xffffe9a8;
        headPulse = 1f;
    }

    void fxPredator(SnakeBoard.PredatorKind kind) {
        callout = new Callout(host.text(R.string.snake_predator_callout, animalName(kind)),
                host.text(R.string.snake_danger), 0xffe96b5b, 2.2f);
        flash = Math.max(flash, .2f);
        flashColor = 0xffffb45e;
    }

    void fxSpeedLevel(int level) {
        callout = new Callout(host.text(R.string.snake_speed_callout),
                host.text(R.string.snake_speed_value, level), GOLD_DEEP, 1.4f);
        burst(BX + (board.segmentX(0) + .5f) * CELL, BY + (board.segmentY(0) + .5f) * CELL,
                GOLD, 10, 150f, .5f, 5f, 0);
    }

    void fxLevelStart(int level, int target) {
        callout = new Callout(host.text(R.string.snake_level_start, level, target),
                host.text(R.string.snake_level_start_sub), MINT, 1.8f);
        burst(W / 2f, 300, MINT, 12, 180f, .7f, 5f, 1);
    }

    void fxLevelClear(boolean finalLevel) {
        callout = null;
        particles.clear();
        floaters.clear();
        shake = 1f;
        flash = .4f;
        flashColor = finalLevel ? 0xfffff1b8 : 0xff7fd6a0;
        burst(W / 2f, 430, GOLD, 36, 300f, 1.2f, 8f, 1);
        burst(W / 2f, 430, MINT, 18, 220f, 1.0f, 6f, 0);
    }

    void fxGameOver() {
        resultClock = 0;
    }

    // --- title -------------------------------------------------------------

    private void drawTitle(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33fff6dc);
        canvas.drawRect(0, 0, W, H, paint);

        drawTitleBunting(canvas);
        drawBestChip(canvas);

        textCenter(canvas, host.text(R.string.snake_english), 960, 196, 22, MINT, bold, 3);
        titleText(canvas, host.text(R.string.snake_title), 960, 286, 92, INK, 5);
        textCenter(canvas, host.text(R.string.snake_subtitle), 960, 350, 24, INK_SOFT, regular, 0);
        drawLevelTrack(canvas, 960, 396, 58, 34, bestShown < 0 ? 0 : bestShown, -1, 1f);
        textCenter(canvas, host.text(R.string.snake_level_path), 960, 382, 13, INK_SOFT, bold, 0);

        drawTitleSnake(canvas);
        drawTitleFoods(canvas);

        boolean challenge = host.titleChallenge();
        modeCard(canvas, 350, 660, 570, 156, false, challenge,
                host.text(R.string.snake_mode_relaxed),
                host.text(R.string.snake_mode_relaxed_sub));
        modeCard(canvas, 1000, 660, 570, 156, true, challenge,
                host.text(R.string.snake_mode_challenge),
                host.text(R.string.snake_mode_challenge_sub));
        textCenter(canvas, host.text(R.string.snake_mode_hint), 960, 846, 17, INK_SOFT, regular, 0);

        float pulse = 1f + .024f * (float) Math.sin(clock * 3.1f);
        canvas.save();
        canvas.translate(960, 914);
        canvas.scale(pulse, pulse);
        rounded(canvas, -250, -30, 500, 60, 30, 0xe8fff8e7, 0x55e8a93c, 2);
        textCenter(canvas, host.text(R.string.snake_press_start), 0, 9, 27, INK, bold, 0);
        canvas.restore();

        controlChip(canvas, 470, 1002, host.text(R.string.snake_control_turn), MINT);
        controlChip(canvas, 960, 1002, host.text(R.string.snake_control_boost), GOLD);
        controlChip(canvas, 1450, 1002, host.text(R.string.snake_control_pause), CORAL);
    }

    private void drawTitleBunting(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3);
        stroke.setColor(0xff7bbf6b);
        path.reset();
        path.moveTo(120, 52);
        path.quadTo(960, 108, 1800, 52);
        canvas.drawPath(path, stroke);
        int[] colors = {0xffe96b5b, 0xffffc94d, 0xff61d6c5, 0xff8ecbff, 0xffff9fb2};
        for (int i = 0; i < 15; i++) {
            float t = i / 14f;
            float x = 120 + (1800 - 120) * t;
            float y = 52 + 56 * (1f - Math.abs(t - .5f) * 2f) + (float) Math.sin(clock * 1.4f + i) * 2;
            paint.setColor(colors[i % colors.length]);
            path.reset();
            path.moveTo(x - 18, y);
            path.lineTo(x + 18, y);
            path.lineTo(x, y + 34);
            path.close();
            canvas.drawPath(path, paint);
        }
    }

    private void drawBestChip(Canvas canvas) {
        rounded(canvas, 1570, 28, 290, 76, 20, 0xcffff8e7, 0x55e8a93c, 2);
        textLeft(canvas, host.text(R.string.snake_best), 1596, 55, 14, INK_SOFT, bold);
        textRight(canvas, bestText.isEmpty() ? host.text(R.string.snake_no_record) : bestText,
                1836, 88, 24, INK, bold);
    }

    private void modeCard(Canvas canvas, float x, float y, float w, float h, boolean challengeCard,
            boolean selected, String title, String sub) {
        boolean active = challengeCard == selected;
        rounded(canvas, x, y, w, h, 24,
                active ? 0xffffefc9 : 0xd8fff8e7, active ? GOLD_DEEP : 0x55b57c3e,
                active ? 5 : 2);
        if (challengeCard) drawSmallFox(canvas, x + 68, y + h / 2f, .95f);
        else drawSmallCarrot(canvas, x + 68, y + h / 2f, 1f);
        textLeft(canvas, title, x + 128, y + 62, 30, INK, bold);
        textLeft(canvas, sub, x + 128, y + 100, 17, INK_SOFT, regular);
        if (active) {
            rounded(canvas, x + w - 118, y + 18, 96, 30, 15, GOLD, 0, 0);
            textCenter(canvas, host.text(R.string.snake_selected), x + w - 70, y + 40, 14,
                    INK, bold, 0);
        }
    }

    private void controlChip(Canvas canvas, float cx, float y, String label, int accent) {
        float width = Math.max(210, measure(label, 14, bold) + 54);
        rounded(canvas, cx - width / 2f, y - 20, width, 38, 19, 0xcffff8e7, 0x44a57a45, 1.5f);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accent);
        canvas.drawCircle(cx - width / 2f + 20, y - 1, 5, paint);
        textCenter(canvas, label, cx + 8, y + 5, 14, INK, bold, 0);
    }

    private void drawTitleSnake(Canvas canvas) {
        int count = 7;
        float[] xs = {520, 650, 790, 930, 1070, 1210, 1360};
        float[] ys = {560, 508, 536, 484, 520, 478, 538};
        for (int i = 0; i < count; i++) {
            xs[i] += (float) Math.sin(clock * 1.6f + i * .85f) * 6f;
            ys[i] += (float) Math.cos(clock * 1.3f + i * .7f) * 5f;
        }
        drawThickSnake(canvas, xs, ys, count, 58, .95f);
        float angle = (float) Math.atan2(ys[count - 1] - ys[count - 2],
                xs[count - 1] - xs[count - 2]);
        drawCuteHead(canvas, xs[count - 1], ys[count - 1], 56, angle, 1f, true);
    }

    private void drawTitleFoods(Canvas canvas) {
        drawFloatingFood(canvas, SnakeBoard.FoodKind.CARROT, 410, 420, 1.15f);
        drawFloatingFood(canvas, SnakeBoard.FoodKind.STRAWBERRY, 1510, 420, 1.1f);
        drawFloatingFood(canvas, SnakeBoard.FoodKind.RABBIT, 300, 612, 1.1f);
        drawFloatingFood(canvas, SnakeBoard.FoodKind.BUTTERFLY, 1630, 606, 1.05f);
        drawFloatingFood(canvas, SnakeBoard.FoodKind.CUPCAKE, 180, 520, 1f);
        drawFloatingFood(canvas, SnakeBoard.FoodKind.BLUEBERRY, 1640, 870, 1.05f);
    }

    private void drawFloatingFood(Canvas canvas, SnakeBoard.FoodKind kind, float x, float y,
            float scale) {
        float bob = (float) Math.sin(clock * 2.2f + kind.ordinal()) * 7f;
        drawFoodShape(canvas, kind, x, y + bob, CELL * .95f * scale, 1f, true);
    }

    // --- game --------------------------------------------------------------

    private void drawGame(Canvas canvas) {
        drawHud(canvas);
        drawLevelBadge(canvas);
        drawBoardEdgeGlow(canvas);
        drawFoods(canvas);
        drawSnake(canvas);
        drawPredators(canvas);
        drawFooter(canvas);
    }

    private void drawLevelBadge(Canvas canvas) {
        rounded(canvas, 16, 20, 160, 94, 20, 0xe8fff8e7, GOLD_DEEP, 2.5f);
        textCenter(canvas, host.text(R.string.snake_level_badge, board.level()), 96, 50, 15,
                INK_SOFT, bold, 0);
        textCenter(canvas, host.text(R.string.snake_level_progress, board.levelFoods(),
                board.levelTarget()), 96, 86, 25, INK, rounded, 0);
        float pct = board.levelTarget() <= 0 ? 0f
                : Math.min(1f, board.levelFoods() / (float) board.levelTarget());
        rounded(canvas, 36, 100, 120, 7, 3.5f, 0x33a57a45, 0, 0);
        if (pct > 0) {
            rounded(canvas, 36, 100, 120 * pct, 7, 3.5f, GOLD, 0, 0);
        }
    }

    private void drawLevelTrack(Canvas canvas, float centerX, float y, float badgeW, float badgeH,
            int cleared, int current, float alpha) {
        float gap = 10;
        float total = SnakeBoard.MAX_LEVEL * badgeW + (SnakeBoard.MAX_LEVEL - 1) * gap;
        float start = centerX - total / 2f;
        for (int i = 0; i < SnakeBoard.MAX_LEVEL; i++) {
            float bx = start + i * (badgeW + gap);
            boolean done = i < cleared;
            boolean active = i == current;
            int fill = done ? GOLD : active ? 0xffdff5e4 : 0xd8fff8e7;
            int border = done ? GOLD_DEEP : active ? 0xff3f9d6a : 0x55b57c3e;
            rounded(canvas, bx, y, badgeW, badgeH, 10, withAlpha(fill, alpha),
                    withAlpha(border, alpha), done || active ? 2.5f : 1.5f);
            textCenter(canvas, Integer.toString(i + 1), bx + badgeW / 2f, y + badgeH * .68f,
                    17, withAlpha(INK, alpha), bold, 0);
        }
    }

    private void drawHud(Canvas canvas) {
        rect.set(BX, 20, BX + BW, 114);
        paint.setShader(hudShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        canvas.drawRoundRect(rect, 24, 24, paint);
        paint.setShader(null);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2);
        stroke.setColor(0x556fe3b0);
        canvas.drawRoundRect(rect, 24, 24, stroke);

        divider(canvas, 500);
        divider(canvas, 760);
        divider(canvas, 1010);
        divider(canvas, 1300);
        divider(canvas, 1552);

        textLeft(canvas, host.text(R.string.snake_score), 224, 52, 13, 0xff9fe0c4, bold);
        textLeft(canvas, scoreText, 224, 98, 38, CREAM, bold);

        textLeft(canvas, host.text(R.string.snake_combo), 530, 52, 13, 0xff9fe0c4, bold);
        boolean hot = board.combo() >= 2;
        textLeft(canvas, "×" + board.combo(), 530, 98, 38, hot ? GOLD : 0x8fb9cbbd, bold);

        textLeft(canvas, host.text(R.string.snake_length), 790, 52, 13, 0xff9fe0c4, bold);
        textLeft(canvas, host.text(R.string.snake_length_value, board.length()), 790, 98, 30,
                CREAM, bold);

        textLeft(canvas, host.text(R.string.snake_revives), 1040, 52, 13, 0xff9fe0c4, bold);
        for (int i = 0; i < board.maxRevives(); i++) {
            star(canvas, 1052 + i * 34, 84, 12, GOLD, i < board.revivesLeft());
        }

        textLeft(canvas, host.text(R.string.snake_speed), 1330, 52, 13, 0xff9fe0c4, bold);
        for (int i = 0; i < 5; i++) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(i < board.speedLevel() ? GOLD : 0x557b9b8c);
            rect.set(1332 + i * 26, 76, 1350 + i * 26, 94);
            canvas.drawRoundRect(rect, 7, 7, paint);
        }

        textLeft(canvas, host.text(R.string.snake_time), 1580, 52, 13, 0xff9fe0c4, bold);
        textLeft(canvas, formatTime(Math.round(board.elapsed())), 1580, 98, 30, CREAM, bold);
    }

    private void divider(Canvas canvas, float x) {
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f);
        stroke.setColor(0x337fd6b8);
        canvas.drawLine(x, 38, x, 98, stroke);
    }

    private void drawFooter(Canvas canvas) {
        textCenter(canvas, host.text(R.string.snake_controls_hint), 960, 1070, 14, 0xff4f3a20,
                bold, 0);
        int next = board.nextPredatorIn();
        String left;
        if (next >= 0) {
            left = host.text(R.string.snake_next_animal, Math.max(0, next));
        } else if (board.predatorsSpawned() > 0) {
            left = host.text(R.string.snake_animals, board.predatorsSpawned());
        } else {
            left = host.text(R.string.snake_no_animals);
        }
        textLeft(canvas, left, 224, 1070, 14, 0xff6b4a28, bold);
        float right = 1696;
        if (board.invincible() > 0) {
            int seconds = Math.max(1, (int) Math.ceil(board.invincible()));
            textRight(canvas, host.text(R.string.snake_shield_status, seconds), right, 1070, 14,
                    board.foodShield() ? 0xff2f5f9e : 0xff8a5a00, bold);
            right -= 130;
        }
        if (board.boost()) {
            textRight(canvas, host.text(R.string.snake_boost_on), right, 1070, 14, 0xffa04a12, bold);
        }
    }

    private void drawBoardEdgeGlow(Canvas canvas) {
        int hx = board.segmentX(0);
        int hy = board.segmentY(0);
        boolean near = hx <= 1 || hx >= SnakeBoard.COLS - 2 || hy <= 1 || hy >= SnakeBoard.ROWS - 2;
        if (!near || board.mode() != SnakeBoard.Mode.PLAYING) return;
        float alpha = .35f + .2f * (float) Math.sin(clock * 7f);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(8);
        stroke.setColor(withAlpha(0xffffb36b, alpha));
        rect.set(BX + 4, BY + 4, BX + BW - 4, BY + BH - 4);
        canvas.drawRoundRect(rect, 16, 16, stroke);
    }

    private void drawFoods(Canvas canvas) {
        for (int i = 0; i < board.foodCount(); i++) {
            SnakeBoard.Food food = board.food(i);
            if (!food.alive) continue;
            float cx = BX + (food.x + .5f) * CELL;
            float cy = BY + (food.y + .5f) * CELL;
            float bob = (float) Math.sin(clock * 2.4f + food.phase) * 2.5f;
            if (food.kind == SnakeBoard.FoodKind.RABBIT) {
                bob += Math.abs((float) Math.sin(clock * 6f + food.phase)) * 7f;
            } else if (food.kind == SnakeBoard.FoodKind.BUTTERFLY) {
                bob += (float) Math.sin(clock * 5f + food.phase) * 4f;
            }
            drawFoodShape(canvas, food.kind, cx, cy + bob, CELL * .78f, 1f, false);
        }
    }

    private void drawSnake(Canvas canvas) {
        int length = board.length();
        if (length <= 0) return;
        float progress = board.stepProgress();
        for (int i = 0; i < length; i++) {
            int sx = board.segmentX(i);
            int sy = board.segmentY(i);
            int nx;
            int ny;
            if (i == 0) {
                nx = board.nextHeadX();
                ny = board.nextHeadY();
                if (nx < 0 || nx >= SnakeBoard.COLS || ny < 0 || ny >= SnakeBoard.ROWS) {
                    progress *= .42f;
                }
            } else {
                nx = board.segmentX(i - 1);
                ny = board.segmentY(i - 1);
            }
            headX[i] = BX + (sx + .5f + (nx - sx) * progress) * CELL;
            headY[i] = BY + (sy + .5f + (ny - sy) * progress) * CELL;
        }
        float pulse = 1f + headPulse * .06f;
        float bodyWidth = CELL * .66f * pulse;

        // Soft shadow under the whole body.
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(bodyWidth + 10);
        paint.setColor(0x33102a1e);
        buildPath(length, 7);
        canvas.drawPath(path, paint);

        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(bodyWidth + 10);
        stroke.setColor(0xff2e6b55);
        buildPath(length, 0);
        canvas.drawPath(path, stroke);

        paint.setShader(bodyShade);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(bodyWidth);
        buildPath(length, 0);
        canvas.drawPath(path, paint);
        paint.setShader(null);

        // Cream spots make the body read as a cute patterned snake.
        paint.setStyle(Paint.Style.FILL);
        for (int i = 2; i < length; i += 2) {
            paint.setColor(0x55fff4cf);
            canvas.drawCircle(headX[i], headY[i], CELL * .115f, paint);
        }

        float angle = (float) Math.atan2(board.direction().dy, board.direction().dx);
        float alpha = 1f;
        if (board.invincible() > 0) {
            alpha = .58f + .42f * (float) Math.abs(Math.sin(clock * 13f));
            drawShield(canvas, headX[0], headY[0], CELL * .86f, alpha,
                    board.foodShield() ? SHIELD_BLUE : GOLD);
        }
        drawCuteHead(canvas, headX[0], headY[0], CELL * .45f, angle, alpha,
                clock % 4.6f > 4.36f);
        if (board.boost()) drawBoostLines(canvas, headX[0], headY[0], angle);
    }

    private void buildPath(int length, float offsetY) {
        path.reset();
        path.moveTo(headX[length - 1], headY[length - 1] + offsetY);
        for (int i = length - 2; i >= 0; i--) {
            path.lineTo(headX[i], headY[i] + offsetY);
        }
    }

    private void drawShield(Canvas canvas, float cx, float cy, float radius, float alpha,
            int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(color, alpha * .22f));
        canvas.drawCircle(cx, cy, radius, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(4);
        stroke.setColor(withAlpha(color, alpha * .9f));
        canvas.drawCircle(cx, cy, radius, stroke);
        for (int i = 0; i < 4; i++) {
            float a = clock * 2.6f + i * (float) Math.PI / 2f;
            star(canvas, cx + (float) Math.cos(a) * radius, cy + (float) Math.sin(a) * radius,
                    5, withAlpha(color == SHIELD_BLUE ? 0xffe8f4ff : 0xfffff1b8, alpha), true);
        }
    }

    private void drawBoostLines(Canvas canvas, float cx, float cy, float angle) {
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate((float) Math.toDegrees(angle));
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(5);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -1; i <= 1; i++) {
            stroke.setColor(withAlpha(0xfffff1b8, .55f - Math.abs(i) * .12f));
            float sway = (float) Math.sin(clock * 18f + i) * 4;
            canvas.drawLine(-CELL * .95f, i * 12 + sway, -CELL * .45f, i * 7 + sway, stroke);
        }
        canvas.restore();
    }

    private void drawCuteHead(Canvas canvas, float cx, float cy, float r, float angle, float alpha,
            boolean blink) {
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate((float) Math.toDegrees(angle));
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0x33102a1e, alpha));
        canvas.drawCircle(2, 5, r * 1.04f, paint);
        paint.setColor(withAlpha(0xff2e6b55, alpha));
        canvas.drawCircle(0, 0, r * 1.05f, paint);
        paint.setColor(withAlpha(0xff5fd3a8, alpha));
        canvas.drawCircle(0, 0, r, paint);
        paint.setColor(withAlpha(0xff7fe4bf, alpha));
        canvas.drawCircle(-r * .12f, -r * .12f, r * .78f, paint);

        // Blush.
        paint.setColor(withAlpha(0x99ff9fb2, alpha));
        canvas.save();
        canvas.rotate(-18);
        canvas.drawOval(oval(-r * .15f, r * .48f, r * .32f, r * .70f), paint);
        canvas.restore();

        if (blink) {
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(r * .09f);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setColor(withAlpha(0xff224d3a, alpha));
            canvas.drawLine(r * .28f, -r * .28f, r * .5f, -r * .28f, stroke);
            canvas.drawLine(r * .28f, r * .28f, r * .5f, r * .28f, stroke);
        } else {
            paint.setColor(withAlpha(WHITE, alpha));
            canvas.drawCircle(r * .38f, -r * .38f, r * .29f, paint);
            canvas.drawCircle(r * .38f, r * .38f, r * .29f, paint);
            paint.setColor(withAlpha(0xff224d3a, alpha));
            canvas.drawCircle(r * .46f, -r * .38f, r * .15f, paint);
            canvas.drawCircle(r * .46f, r * .38f, r * .15f, paint);
            paint.setColor(withAlpha(WHITE, alpha));
            canvas.drawCircle(r * .52f, -r * .44f, r * .055f, paint);
            canvas.drawCircle(r * .52f, r * .32f, r * .055f, paint);
        }

        // Smile and forked tongue.
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(r * .07f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(withAlpha(0xff224d3a, alpha));
        rect.set(r * .52f, -r * .04f, r * .84f, r * .25f);
        canvas.drawArc(rect, 10, 55, false, stroke);
        if (Math.sin(clock * 2.3f) > .72f) {
            stroke.setColor(withAlpha(0xffe96b5b, alpha));
            stroke.setStrokeWidth(r * .06f);
            canvas.drawLine(r * .82f, r * .06f, r * 1.18f, r * .02f, stroke);
            canvas.drawLine(r * 1.18f, r * .02f, r * 1.32f, -r * .12f, stroke);
            canvas.drawLine(r * 1.18f, r * .02f, r * 1.32f, r * .16f, stroke);
        }

        // Leaf hat.
        canvas.save();
        canvas.translate(-r * .08f, -r * .94f);
        canvas.rotate(-28);
        paint.setColor(withAlpha(0xff3f9d6a, alpha));
        path.reset();
        path.moveTo(-r * .18f, 0);
        path.quadTo(0, -r * .42f, r * .52f, 0);
        path.quadTo(0, r * .24f, -r * .18f, 0);
        path.close();
        canvas.drawPath(path, paint);
        stroke.setColor(withAlpha(0xff2e6b55, alpha));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(r * .045f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(-r * .05f, r * .02f, r * .42f, -r * .02f, stroke);
        canvas.restore();
        canvas.restore();
    }

    private void drawPredators(Canvas canvas) {
        for (int i = 0; i < board.predatorCount(); i++) {
            SnakeBoard.Predator predator = board.predator(i);
            if (predator == null) continue;
            float cx = BX + (predator.x + .5f) * CELL;
            float cy = BY + (predator.y + .5f) * CELL;
            float bob = (float) Math.sin(clock * 4f + predator.phase) * 3f;
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x22e96b5b);
            canvas.drawCircle(cx, cy + bob, CELL * .62f, paint);
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2.5f);
            stroke.setColor(0x66e96b5b);
            canvas.drawCircle(cx, cy + bob, CELL * .56f, stroke);
            switch (predator.kind) {
                case HEDGEHOG:
                    drawHedgehog(canvas, cx, cy + bob);
                    break;
                case OWL:
                    drawOwl(canvas, cx, cy + bob);
                    break;
                case FOX:
                default:
                    drawFox(canvas, cx, cy + bob, predator.dir.dx < 0);
                    break;
            }
            int distance = Math.abs(predator.x - board.segmentX(0))
                    + Math.abs(predator.y - board.segmentY(0));
            if (distance <= 4 && board.invincible() <= 0) {
                rounded(canvas, cx - 15, cy + bob - CELL * .85f - 24, 30, 30, 15,
                        0xfffff8e7, 0x66e96b5b, 2);
                textCenter(canvas, "!", cx, cy + bob - CELL * .85f - 2, 22, CORAL, bold, 0);
            }
        }
    }

    private void drawFox(Canvas canvas, float cx, float cy, boolean flip) {
        canvas.save();
        canvas.translate(cx, cy);
        if (flip) canvas.scale(-1, 1);
        float s = CELL * .78f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        // Tail.
        paint.setColor(0xffe8833f);
        path.reset();
        path.moveTo(-s * .38f, s * .05f);
        path.quadTo(-s * .85f, -s * .18f, -s * .66f, s * .34f);
        path.quadTo(-s * .5f, s * .42f, -s * .28f, s * .24f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xfffff1d8);
        canvas.drawCircle(-s * .64f, s * .22f, s * .14f, paint);
        // Ears.
        paint.setColor(0xffd9702f);
        path.reset();
        path.moveTo(-s * .28f, -s * .35f);
        path.lineTo(-s * .36f, -s * .72f);
        path.lineTo(-s * .08f, -s * .45f);
        path.close();
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(s * .22f, -s * .4f);
        path.lineTo(s * .34f, -s * .76f);
        path.lineTo(s * .46f, -s * .34f);
        path.close();
        canvas.drawPath(path, paint);
        // Body and muzzle.
        paint.setColor(0xfff0954a);
        canvas.drawOval(oval(-s * .42f, -s * .38f, s * .46f, s * .34f), paint);
        paint.setColor(0xfffff1d8);
        canvas.drawOval(oval(-s * .04f, -s * .12f, s * .5f, s * .34f), paint);
        paint.setColor(0xff224d3a);
        canvas.drawCircle(s * .14f, -s * .13f, s * .055f, paint);
        canvas.drawCircle(s * .38f, -s * .11f, s * .055f, paint);
        paint.setColor(0xff4a2a1c);
        canvas.drawCircle(s * .5f, s * .12f, s * .07f, paint);
        // White cheek.
        paint.setColor(0x88ffffff);
        canvas.drawCircle(-s * .1f, s * .1f, s * .06f, paint);
        canvas.restore();
    }

    private void drawHedgehog(Canvas canvas, float cx, float cy) {
        canvas.save();
        canvas.translate(cx, cy);
        float s = CELL * .78f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff8a5a3b);
        for (int i = 0; i < 9; i++) {
            float a = (float) Math.PI * (1.05f + i * .115f);
            float x = (float) Math.cos(a) * s * .38f;
            float y = (float) Math.sin(a) * s * .34f;
            path.reset();
            path.moveTo(x - s * .09f, y + s * .03f);
            path.lineTo(x + (float) Math.cos(a) * s * .18f, y + (float) Math.sin(a) * s * .18f);
            path.lineTo(x + s * .09f, y - s * .02f);
            path.close();
            canvas.drawPath(path, paint);
        }
        paint.setColor(0xffa9744f);
        canvas.drawOval(oval(-s * .4f, -s * .3f, s * .4f, s * .34f), paint);
        paint.setColor(0xffffdfb8);
        canvas.drawOval(oval(s * .02f, -s * .16f, s * .46f, s * .3f), paint);
        paint.setColor(0xff224d3a);
        canvas.drawCircle(s * .18f, -s * .04f, s * .05f, paint);
        canvas.drawCircle(s * .36f, -s * .02f, s * .05f, paint);
        paint.setColor(0xff4a2a1c);
        canvas.drawCircle(s * .47f, s * .11f, s * .06f, paint);
        canvas.restore();
    }

    private void drawOwl(Canvas canvas, float cx, float cy) {
        canvas.save();
        canvas.translate(cx, cy);
        float s = CELL * .8f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff8f6ad4);
        canvas.drawOval(oval(-s * .4f, -s * .38f, s * .4f, s * .36f), paint);
        paint.setColor(0xffa98ae6);
        canvas.drawOval(oval(-s * .47f, -s * .2f, -s * .14f, s * .22f), paint);
        canvas.drawOval(oval(s * .14f, -s * .2f, s * .47f, s * .22f), paint);
        paint.setColor(0xfffff1d8);
        canvas.drawCircle(-s * .16f, -s * .1f, s * .14f, paint);
        canvas.drawCircle(s * .16f, -s * .1f, s * .14f, paint);
        paint.setColor(0xff224d3a);
        canvas.drawCircle(-s * .14f, -s * .1f, s * .055f, paint);
        canvas.drawCircle(s * .14f, -s * .1f, s * .055f, paint);
        paint.setColor(0xffffb45e);
        path.reset();
        path.moveTo(-s * .06f, s * .02f);
        path.lineTo(s * .06f, s * .02f);
        path.lineTo(0, s * .16f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xff6f4fb0);
        path.reset();
        path.moveTo(-s * .08f, -s * .34f);
        path.lineTo(0, -s * .52f);
        path.lineTo(s * .08f, -s * .34f);
        path.close();
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    private void drawFoodShape(Canvas canvas, SnakeBoard.FoodKind kind, float cx, float cy,
            float size, float alpha, boolean title) {
        float s = size * .5f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0x33102a1e, alpha));
        canvas.drawOval(oval(cx - s * .7f, cy + s * .55f, cx + s * .7f, cy + s * .78f), paint);
        switch (kind) {
            case CARROT:
                drawCarrot(canvas, cx, cy, s, alpha);
                break;
            case APPLE:
                drawApple(canvas, cx, cy, s, alpha);
                break;
            case STRAWBERRY:
                drawStrawberry(canvas, cx, cy, s, alpha);
                break;
            case CUPCAKE:
                drawCupcake(canvas, cx, cy, s, alpha);
                break;
            case RABBIT:
                drawRabbit(canvas, cx, cy, s, alpha, title);
                break;
            case BUTTERFLY:
                drawButterfly(canvas, cx, cy, s, alpha, title);
                break;
            case BLUEBERRY:
                drawBlueberry(canvas, cx, cy, s, alpha);
                break;
            default:
                break;
        }
    }

    private void drawCarrot(Canvas canvas, float cx, float cy, float s, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xfff28c3c, alpha));
        path.reset();
        path.moveTo(cx - s * .42f, cy - s * .28f);
        path.quadTo(cx, cy - s * .62f, cx + s * .42f, cy - s * .28f);
        path.quadTo(cx + s * .24f, cy + s * .48f, cx, cy + s * .68f);
        path.quadTo(cx - s * .24f, cy + s * .48f, cx - s * .42f, cy - s * .28f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(0xffffb45e, alpha));
        canvas.drawOval(oval(cx - s * .24f, cy - s * .4f, cx + s * .08f, cy + s * .18f), paint);
        paint.setColor(withAlpha(0xff3f9d6a, alpha));
        canvas.save();
        canvas.translate(cx, cy - s * .34f);
        canvas.rotate(-12);
        path.reset();
        path.moveTo(-s * .06f, 0);
        path.quadTo(-s * .34f, -s * .38f, -s * .06f, -s * .5f);
        path.quadTo(s * .08f, -s * .2f, s * .04f, 0);
        path.close();
        canvas.drawPath(path, paint);
        canvas.rotate(30);
        path.reset();
        path.moveTo(-s * .04f, 0);
        path.quadTo(s * .14f, -s * .42f, s * .4f, -s * .38f);
        path.quadTo(s * .24f, -s * .12f, s * .08f, 0);
        path.close();
        canvas.drawPath(path, paint);
        canvas.restore();
        paint.setColor(withAlpha(0xff224d3a, alpha));
        canvas.drawCircle(cx - s * .1f, cy - s * .04f, s * .045f, paint);
        canvas.drawCircle(cx + s * .12f, cy - s * .04f, s * .045f, paint);
    }

    private void drawApple(Canvas canvas, float cx, float cy, float s, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xffe85d5d, alpha));
        canvas.drawCircle(cx - s * .2f, cy + s * .02f, s * .38f, paint);
        canvas.drawCircle(cx + s * .2f, cy + s * .02f, s * .38f, paint);
        canvas.drawCircle(cx, cy + s * .05f, s * .42f, paint);
        paint.setColor(withAlpha(0xffff9a9a, alpha));
        canvas.drawOval(oval(cx - s * .3f, cy - s * .3f, cx - s * .02f, cy + s * .05f), paint);
        paint.setColor(withAlpha(0xff6b4423, alpha));
        rect.set(cx - s * .04f, cy - s * .6f, cx + s * .04f, cy - s * .3f);
        canvas.drawRoundRect(rect, s * .04f, s * .04f, paint);
        paint.setColor(withAlpha(0xff3f9d6a, alpha));
        canvas.save();
        canvas.translate(cx + s * .12f, cy - s * .44f);
        canvas.rotate(30);
        canvas.drawOval(oval(-s * .22f, -s * .09f, s * .22f, s * .09f), paint);
        canvas.restore();
        paint.setColor(withAlpha(0xff224d3a, alpha));
        canvas.drawCircle(cx - s * .12f, cy + s * .3f, s * .035f, paint);
        canvas.drawCircle(cx + s * .12f, cy + s * .3f, s * .035f, paint);
    }

    private void drawStrawberry(Canvas canvas, float cx, float cy, float s, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xfff45b7d, alpha));
        path.reset();
        path.moveTo(cx - s * .44f, cy - s * .22f);
        path.quadTo(cx, cy - s * .5f, cx + s * .44f, cy - s * .22f);
        path.quadTo(cx + s * .3f, cy + s * .34f, cx, cy + s * .66f);
        path.quadTo(cx - s * .3f, cy + s * .34f, cx - s * .44f, cy - s * .22f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(0xffffd9df, alpha));
        for (int i = 0; i < 6; i++) {
            float x = cx - s * .24f + (i % 3) * s * .24f;
            float y = cy - s * .05f + (i / 3) * s * .24f;
            canvas.drawCircle(x, y, s * .035f, paint);
        }
        paint.setColor(withAlpha(0xff4aa36b, alpha));
        for (int i = -1; i <= 1; i++) {
            path.reset();
            path.moveTo(cx + i * s * .16f, cy - s * .24f);
            path.quadTo(cx + i * s * .26f, cy - s * .5f, cx + i * s * .38f, cy - s * .36f);
            path.quadTo(cx + i * s * .22f, cy - s * .26f, cx + i * s * .1f, cy - s * .2f);
            path.close();
            canvas.drawPath(path, paint);
        }
        paint.setColor(withAlpha(0xff224d3a, alpha));
        canvas.drawCircle(cx - s * .1f, cy + s * .12f, s * .035f, paint);
        canvas.drawCircle(cx + s * .1f, cy + s * .12f, s * .035f, paint);
    }

    private void drawBlueberry(Canvas canvas, float cx, float cy, float s, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff3f5fa8, alpha));
        canvas.drawCircle(cx - s * .22f, cy + s * .06f, s * .26f, paint);
        canvas.drawCircle(cx + s * .2f, cy + s * .04f, s * .24f, paint);
        canvas.drawCircle(cx, cy - s * .1f, s * .28f, paint);
        paint.setColor(withAlpha(0xff6f97e8, alpha));
        canvas.drawCircle(cx - s * .25f, cy - s * .02f, s * .18f, paint);
        canvas.drawCircle(cx + s * .16f, cy - s * .04f, s * .16f, paint);
        canvas.drawCircle(cx - s * .02f, cy - s * .18f, s * .19f, paint);
        paint.setColor(withAlpha(0xffc9dcff, alpha));
        canvas.drawCircle(cx - s * .16f, cy - s * .16f, s * .06f, paint);
        canvas.drawCircle(cx + s * .1f, cy - s * .12f, s * .05f, paint);
        paint.setColor(withAlpha(0xff3f9d6a, alpha));
        canvas.save();
        canvas.translate(cx + s * .02f, cy - s * .34f);
        canvas.rotate(-18);
        canvas.drawOval(oval(-s * .2f, -s * .08f, s * .2f, s * .08f), paint);
        canvas.restore();
        // Small shield badge marks this as the protective food.
        int shield = withAlpha(SHIELD_BLUE, alpha);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xffeaf4ff, alpha));
        path.reset();
        path.moveTo(cx + s * .38f, cy - s * .34f);
        path.lineTo(cx + s * .52f, cy - s * .28f);
        path.lineTo(cx + s * .5f, cy - s * .1f);
        path.quadTo(cx + s * .38f, cy + s * .02f, cx + s * .26f, cy - s * .1f);
        path.lineTo(cx + s * .24f, cy - s * .28f);
        path.close();
        canvas.drawPath(path, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.5f);
        stroke.setColor(shield);
        canvas.drawPath(path, stroke);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(shield);
        canvas.drawCircle(cx + s * .38f, cy - s * .22f, s * .055f, paint);
    }

    private void drawCupcake(Canvas canvas, float cx, float cy, float s, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xffc98a4b, alpha));
        path.reset();
        path.moveTo(cx - s * .4f, cy + s * .02f);
        path.lineTo(cx + s * .4f, cy + s * .02f);
        path.lineTo(cx + s * .28f, cy + s * .52f);
        path.lineTo(cx - s * .28f, cy + s * .52f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(0x88a8682f, alpha));
        for (int i = -1; i <= 1; i++) {
            canvas.drawRect(cx + i * s * .18f - s * .02f, cy + s * .06f,
                    cx + i * s * .18f + s * .02f, cy + s * .48f, paint);
        }
        paint.setColor(withAlpha(0xffffb6d9, alpha));
        canvas.drawCircle(cx - s * .2f, cy - s * .06f, s * .25f, paint);
        canvas.drawCircle(cx + s * .2f, cy - s * .06f, s * .25f, paint);
        canvas.drawCircle(cx, cy - s * .2f, s * .28f, paint);
        canvas.drawCircle(cx, cy - s * .02f, s * .3f, paint);
        paint.setColor(withAlpha(0xfffff1f6, alpha));
        canvas.drawCircle(cx - s * .08f, cy - s * .24f, s * .07f, paint);
        paint.setColor(withAlpha(0xffe85d5d, alpha));
        canvas.drawCircle(cx + s * .06f, cy - s * .5f, s * .12f, paint);
        paint.setColor(withAlpha(0xff224d3a, alpha));
        canvas.drawCircle(cx + s * .06f, cy - s * .5f, s * .06f, paint);
    }

    private void drawRabbit(Canvas canvas, float cx, float cy, float s, float alpha, boolean title) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        float hop = title ? 0 : Math.abs((float) Math.sin(clock * 6f)) * s * .12f;
        canvas.save();
        canvas.translate(0, -hop);
        paint.setColor(withAlpha(0xfffff8ee, alpha));
        canvas.drawCircle(cx - s * .22f, cy - s * .3f, s * .15f, paint);
        canvas.drawCircle(cx + s * .22f, cy - s * .3f, s * .15f, paint);
        paint.setColor(withAlpha(0xffffc5d5, alpha));
        canvas.drawCircle(cx - s * .22f, cy - s * .3f, s * .08f, paint);
        canvas.drawCircle(cx + s * .22f, cy - s * .3f, s * .08f, paint);
        paint.setColor(withAlpha(0xfffff8ee, alpha));
        canvas.drawOval(oval(cx - s * .38f, cy - s * .34f, cx + s * .38f, cy + s * .44f), paint);
        paint.setColor(withAlpha(0xff224d3a, alpha));
        canvas.drawCircle(cx - s * .13f, cy - s * .04f, s * .045f, paint);
        canvas.drawCircle(cx + s * .13f, cy - s * .04f, s * .045f, paint);
        paint.setColor(withAlpha(0xffff9fb2, alpha));
        canvas.drawCircle(cx, cy + s * .08f, s * .05f, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(s * .025f);
        stroke.setColor(withAlpha(0xff6b4a3a, alpha));
        canvas.drawLine(cx - s * .04f, cy + s * .12f, cx - s * .12f, cy + s * .16f, stroke);
        canvas.drawLine(cx + s * .04f, cy + s * .12f, cx + s * .12f, cy + s * .16f, stroke);
        paint.setColor(withAlpha(0xffffd9df, alpha));
        canvas.drawCircle(cx - s * .34f, cy - s * .24f, s * .05f, paint);
        canvas.drawCircle(cx + s * .34f, cy - s * .24f, s * .05f, paint);
        canvas.restore();
    }

    private void drawButterfly(Canvas canvas, float cx, float cy, float s, float alpha,
            boolean title) {
        canvas.save();
        canvas.translate(cx, cy);
        float flap = .65f + .35f * (float) Math.abs(Math.sin(clock * 8f));
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff8ecbff, alpha));
        canvas.save();
        canvas.scale(flap, 1);
        canvas.drawOval(oval(-s * .58f, -s * .4f, -s * .06f, s * .04f), paint);
        canvas.drawOval(oval(-s * .5f, s * .02f, -s * .04f, s * .34f), paint);
        canvas.restore();
        paint.setColor(withAlpha(0xffffb6d9, alpha));
        canvas.save();
        canvas.scale(flap, 1);
        canvas.drawOval(oval(s * .06f, -s * .4f, s * .58f, s * .04f), paint);
        canvas.drawOval(oval(s * .04f, s * .02f, s * .5f, s * .34f), paint);
        canvas.restore();
        paint.setColor(withAlpha(0xff5a4a7a, alpha));
        canvas.drawOval(oval(-s * .06f, -s * .34f, s * .06f, s * .34f), paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(s * .025f);
        stroke.setColor(withAlpha(0xff5a4a7a, alpha));
        canvas.drawLine(0, -s * .32f, -s * .12f, -s * .52f, stroke);
        canvas.drawLine(0, -s * .32f, s * .12f, -s * .52f, stroke);
        canvas.drawCircle(-s * .12f, -s * .53f, s * .03f, stroke);
        canvas.drawCircle(s * .12f, -s * .53f, s * .03f, stroke);
        canvas.restore();
    }

    private void drawSmallCarrot(Canvas canvas, float cx, float cy, float scale) {
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);
        drawCarrot(canvas, 0, 0, 34, 1f);
        canvas.restore();
    }

    private void drawSmallFox(Canvas canvas, float cx, float cy, float scale) {
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);
        drawFox(canvas, 0, 0, false);
        canvas.restore();
    }

    // --- question ----------------------------------------------------------

    private void drawQuestion(Canvas canvas) {
        float fade = board.mode() == SnakeBoard.Mode.QUESTION
                ? Math.min(1f, (board.modeTime() + .08f) / .24f) : 1f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xcc0d241b, fade));
        canvas.drawRect(0, 0, W, H, paint);
        canvas.save();
        canvas.translate(0, (1f - fade) * 26f);
        float x = 330, y = 118, w = 1260, h = 844;
        rounded(canvas, x + 10, y + 14, w, h, 38, 0x33102a1e, 0, 0);
        rounded(canvas, x, y, w, h, 38, CREAM, GOLD_DEEP, 4);
        rounded(canvas, x + 16, y + 16, w - 32, h - 32, 30, 0x00ffffff, 0x33e8a93c, 1.5f);

        textCenter(canvas, host.text(R.string.snake_question_title), W / 2f, y + 82, 50, INK,
                rounded, 0);
        textCenter(canvas, host.text(R.string.snake_question_sub), W / 2f, y + 124, 21, INK_SOFT,
                regular, 0);

        textRight(canvas, host.text(R.string.snake_question_stars), x + w - 58, y + 66, 14,
                INK_SOFT, bold);
        for (int i = 0; i < board.maxRevives(); i++) {
            star(canvas, x + w - 190 + i * 32, y + 105, 11, GOLD, i < board.revivesLeft());
        }

        rounded(canvas, W / 2f - 360, y + 158, 720, 112, 28, 0xffffefc9, 0x33e8a93c, 2);
        textCenter(canvas, board.questionText(), W / 2f, y + 238, 78, INK, rounded, 0);

        boolean answered = board.answered();
        int correct = board.questionAnswer();
        for (int i = 0; i < 4; i++) {
            float bx = i % 2 == 0 ? x + 70 : x + 660;
            float by = i < 2 ? y + 320 : y + 478;
            float bw = 530, bh = 126;
            boolean selected = i == board.selectedOption();
            boolean isCorrect = board.option(i) == correct;
            int fill = 0xfffffdf3;
            int border = 0x44b57c3e;
            float borderWidth = 2f;
            if (answered && isCorrect) {
                fill = 0xffdff5e4;
                border = 0xff3f9d6a;
                borderWidth = 5f;
            } else if (answered && selected) {
                fill = 0xffffe0dc;
                border = 0xffe96b5b;
                borderWidth = 5f;
            } else if (!answered && selected) {
                fill = 0xffffefc9;
                border = GOLD_DEEP;
                borderWidth = 5f;
            }
            float inset = selected && !answered ? 4f : 0f;
            rounded(canvas, bx - inset, by - inset, bw + inset * 2, bh + inset * 2, 26, fill,
                    border, borderWidth);
            rounded(canvas, bx + 20, by + 30, 64, 64, 32,
                    answered && isCorrect ? 0xff3f9d6a : (answered && selected ? 0xffe96b5b : GOLD),
                    0, 0);
            textCenter(canvas, optionLetter(i), bx + 52, by + 77, 30, INK, bold, 0);
            textCenter(canvas, Integer.toString(board.option(i)), bx + bw / 2f + 26,
                    by + 82, 52, INK, rounded, 0);
            if (answered && isCorrect) {
                textRight(canvas, "✓", bx + bw - 30, by + 80, 40, 0xff3f9d6a, bold);
            } else if (answered && selected) {
                textRight(canvas, "×", bx + bw - 30, by + 80, 40, 0xffe96b5b, bold);
            }
        }

        String feedback = "";
        int feedbackColor = INK_SOFT;
        if (answered) {
            if (board.answerCorrect()) {
                feedback = host.text(R.string.snake_question_correct);
                feedbackColor = 0xff2f8a5e;
            } else {
                feedback = host.text(R.string.snake_question_wrong, correct);
                feedbackColor = CORAL;
            }
        }
        if (!feedback.isEmpty()) {
            textCenter(canvas, feedback, W / 2f, y + 690, 24, feedbackColor, bold, 0);
        }
        textCenter(canvas, host.text(R.string.snake_question_hint), W / 2f, y + h - 34, 16,
                INK_SOFT, regular, 0);
        canvas.restore();
    }

    // --- result ------------------------------------------------------------

    private void drawLevelClear(Canvas canvas) {
        float fade = Math.min(1f, (board.modeTime() + .06f) / .22f);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xd90d241b, fade));
        canvas.drawRect(0, 0, W, H, paint);
        canvas.save();
        canvas.translate(0, (1f - fade) * 24f);
        float x = 380, y = 190, w = 1160, h = 560;
        rounded(canvas, x + 10, y + 14, w, h, 38, 0x44102a1e, 0, 0);
        rounded(canvas, x, y, w, h, 38, CREAM, GOLD_DEEP, 4);
        rounded(canvas, x + 18, y + 18, w - 36, h - 36, 30, 0x00ffffff, 0x33e8a93c, 1.5f);
        boolean finalLevel = board.clearedLevels() >= SnakeBoard.MAX_LEVEL;
        String title = finalLevel ? host.text(R.string.snake_level_clear_final)
                : host.text(R.string.snake_level_clear_title, board.level());
        textCenter(canvas, title, W / 2f, y + 100, 50, INK, rounded, 0);
        textCenter(canvas, host.text(R.string.snake_level_clear_body, board.levelFoods(),
                board.levelTarget()), W / 2f, y + 158, 22, INK_SOFT, regular, 0);
        drawLevelTrack(canvas, W / 2f, y + 206, 58, 34, board.clearedLevels(), -1, 1f);
        if (finalLevel) {
            textCenter(canvas, host.text(R.string.snake_level_final_body), W / 2f, y + 340, 24,
                    GOLD_DEEP, bold, 0);
        } else {
            textCenter(canvas, host.text(R.string.snake_level_next, board.level() + 1,
                    SnakeBoard.targetForLevel(board.level() + 1)), W / 2f, y + 340, 21,
                    INK_SOFT, bold, 0);
        }
        float pct = Math.min(1f, board.modeTime() / 2.2f);
        rounded(canvas, W / 2f - 200, y + 432, 400, 10, 5, 0x33a57a45, 0, 0);
        if (pct > 0) rounded(canvas, W / 2f - 200, y + 432, 400 * pct, 10, 5, GOLD, 0, 0);
        textCenter(canvas, host.text(R.string.snake_level_auto), W / 2f, y + 486, 15, INK_SOFT,
                regular, 0);
        canvas.restore();
    }

    private void drawResult(Canvas canvas) {
        float fade = Math.min(1f, resultClock / .35f);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xd90d241b, fade));
        canvas.drawRect(0, 0, W, H, paint);
        canvas.save();
        canvas.translate(0, (1f - fade) * 28f);
        float x = 120, y = 90, w = 1680, h = 900;
        rounded(canvas, x + 10, y + 14, w, h, 40, 0x44102a1e, 0, 0);
        rounded(canvas, x, y, w, h, 40, CREAM, GOLD_DEEP, 4);
        rounded(canvas, x + 18, y + 18, w - 36, h - 36, 32, 0x00ffffff, 0x33e8a93c, 1.5f);

        textLeft(canvas, host.text(R.string.snake_result_title), x + 66, y + 86, 44, INK,
                rounded);
        float tagX = x + 330;
        if (board.clearedLevels() >= SnakeBoard.MAX_LEVEL) {
            rounded(canvas, tagX, y + 52, 112, 34, 17, GOLD_DEEP, 0, 0);
            textCenter(canvas, host.text(R.string.snake_result_final_tag), tagX + 56, y + 76, 15,
                    CREAM, bold, 0);
            tagX += 124;
        }
        if (board.challenge()) {
            rounded(canvas, tagX, y + 52, 92, 32, 16, GOLD_DEEP, 0, 0);
            textCenter(canvas, host.text(R.string.snake_challenge_tag), tagX + 46, y + 75, 15,
                    CREAM, bold, 0);
            tagX += 104;
        }
        if (host.newBest()) {
            rounded(canvas, tagX, y + 52, 112, 34, 17, GOLD, 0, 0);
            textCenter(canvas, host.text(R.string.snake_new_best), tagX + 56, y + 76, 16, INK,
                    bold, 0);
        }
        textLeft(canvas, host.text(R.string.snake_result_score), x + 66, y + 190, 17, INK_SOFT, bold);
        textLeft(canvas, formatScore(board.score()), x + 66, y + 266, 72, INK, rounded);
        String rank = host.currentRank() > 0
                ? host.text(R.string.snake_current_rank, host.currentRank())
                : host.text(R.string.snake_rank_none);
        textLeft(canvas, rank, x + 72, y + 306, 17, INK_SOFT, bold);

        resultStat(canvas, x + 66, y + 352, host.text(R.string.snake_result_level),
                host.text(R.string.snake_result_level_value, board.clearedLevels(),
                        SnakeBoard.MAX_LEVEL));
        resultStat(canvas, x + 206, y + 352, host.text(R.string.snake_result_max_length),
                host.text(R.string.snake_length_value, board.maxLength()));
        resultStat(canvas, x + 346, y + 352, host.text(R.string.snake_result_time),
                formatTime(Math.round(board.elapsed())));
        resultStat(canvas, x + 486, y + 352, host.text(R.string.snake_result_foods),
                host.text(R.string.snake_food_count, board.foodsEaten()));

        String stored = host.resultCleared()
                ? host.text(R.string.snake_result_cleared)
                : host.stored() ? host.text(R.string.snake_result_saved)
                : host.text(R.string.snake_result_unstored);
        textLeft(canvas, stored, x + 66, y + 468, 15,
                host.resultCleared() ? CORAL : INK_SOFT, regular);

        if (!host.clearConfirm()) {
            drawResultAction(canvas, x + 66, y + 520, host.text(R.string.snake_replay),
                    host.selectedAction() == 0, 0);
            drawResultAction(canvas, x + 66, y + 602, host.text(R.string.snake_lobby),
                    host.selectedAction() == 1, 1);
            if (!host.ranking().isEmpty()) {
                drawResultAction(canvas, x + 66, y + 684, host.text(R.string.snake_clear_scores),
                        host.selectedAction() == 2, 2);
            }
            textLeft(canvas, host.text(R.string.snake_rank_footer), x + 66, y + 838, 14,
                    INK_SOFT, regular);
        }

        drawRanking(canvas, x + 620, y + 160, w - 690);
        if (host.clearConfirm()) drawClearConfirm(canvas);
        canvas.restore();
    }

    private void resultStat(Canvas canvas, float x, float y, String label, String value) {
        textLeft(canvas, label, x, y, 14, INK_SOFT, bold);
        textLeft(canvas, value, x, y + 34, 26, INK, bold);
    }

    private void drawResultAction(Canvas canvas, float x, float y, String label, boolean selected,
            int index) {
        rounded(canvas, x, y, 430, 68, 20, selected ? GOLD : 0xfffffdf3,
                selected ? GOLD_DEEP : 0x55b57c3e, selected ? 4 : 2);
        textLeft(canvas, label, x + 30, y + 44, 23, INK, bold);
        if (selected) textRight(canvas, "▶", x + 400, y + 42, 18, GOLD_DEEP, bold);
    }

    private void drawRanking(Canvas canvas, float x, float y, float w) {
        textLeft(canvas, host.text(R.string.snake_ranking), x, y, 25, INK, rounded);
        List<Entry> ranking = host.ranking();
        float top = y + 44;
        float rowHeight = 45;
        textLeft(canvas, host.text(R.string.snake_rank_header), x + 8, top + 22, 12, INK_SOFT, bold);
        textLeft(canvas, host.text(R.string.snake_rank_level_header), x + 70, top + 22, 12,
                INK_SOFT, bold);
        textLeft(canvas, host.text(R.string.snake_rank_score_header), x + 160, top + 22, 12,
                INK_SOFT, bold);
        textLeft(canvas, host.text(R.string.snake_rank_length_header), x + 360, top + 22, 12,
                INK_SOFT, bold);
        textLeft(canvas, host.text(R.string.snake_rank_time_header), x + 500, top + 22, 12,
                INK_SOFT, bold);
        textLeft(canvas, host.text(R.string.snake_rank_mode_header), x + 640, top + 22, 12,
                INK_SOFT, bold);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f);
        stroke.setColor(0x33a57a45);
        canvas.drawLine(x, top + 32, x + w, top + 32, stroke);
        if (ranking.isEmpty()) {
            textLeft(canvas, host.text(R.string.snake_ranking_empty), x + 8, top + 84, 17,
                    INK_SOFT, regular);
            return;
        }
        float rowY = top + 40;
        int count = Math.min(10, ranking.size());
        for (int i = 0; i < count; i++) {
            boolean current = i == host.currentRank() - 1 && host.currentEntry() != null;
            drawRankRow(canvas, x, rowY + i * rowHeight, w, i + 1, ranking.get(i), current);
        }
        int rank = host.currentRank();
        Entry entry = host.currentEntry();
        if (rank > 10 && entry != null) {
            textLeft(canvas, "…", x + 8, rowY + count * rowHeight + 24, 20, INK_SOFT, bold);
            drawRankRow(canvas, x, rowY + (count + 1) * rowHeight, w, rank, entry, true);
        }
    }

    private void drawRankRow(Canvas canvas, float x, float y, float w, int rank, Entry entry,
            boolean current) {
        if (current) {
            rounded(canvas, x - 4, y + 2, w, 38, 12, 0xffffe9a8, 0x66e8a93c, 1.5f);
        }
        int color = current ? INK : INK_SOFT;
        textLeft(canvas, Integer.toString(rank), x + 8, y + 28, 16, color, bold);
        String levelText = entry.level <= 0 ? host.text(R.string.snake_level_rank_zero)
                : host.text(R.string.snake_level_value, entry.level);
        textLeft(canvas, levelText, x + 70, y + 28, 14, color, bold);
        textLeft(canvas, formatScore(entry.score), x + 160, y + 28, 16, INK, bold);
        textLeft(canvas, host.text(R.string.snake_length_value, entry.length), x + 360, y + 28, 14,
                color, regular);
        textLeft(canvas, formatTime(entry.seconds), x + 500, y + 28, 14, color, regular);
        if (entry.challenge) {
            rounded(canvas, x + 640, y + 7, 56, 24, 12, 0xffffe9a8, 0x55e8a93c, 1);
            textCenter(canvas, host.text(R.string.snake_challenge_tag), x + 668, y + 24, 11,
                    INK, bold, 0);
        } else {
            textLeft(canvas, host.text(R.string.snake_mode_relaxed), x + 640, y + 26, 12,
                    color, regular);
        }
        if (current) {
            rounded(canvas, x + 850, y + 7, 58, 24, 12, INK, 0, 0);
            textCenter(canvas, host.text(R.string.snake_this_run), x + 879, y + 24, 11,
                    CREAM, bold, 0);
        }
    }

    private void drawClearConfirm(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xaa0d241b);
        canvas.drawRect(0, 0, W, H, paint);
        float x = 560, y = 300, w = 800, h = 420;
        rounded(canvas, x + 8, y + 12, w, h, 30, 0x55102a1e, 0, 0);
        rounded(canvas, x, y, w, h, 30, CREAM, GOLD_DEEP, 4);
        textCenter(canvas, host.text(R.string.snake_clear_title), W / 2f, y + 86, 30, INK, rounded, 0);
        textCenter(canvas, host.text(R.string.snake_clear_body), W / 2f, y + 136, 18, INK_SOFT,
                regular, 0);
        drawConfirmButton(canvas, x + 90, y + 210, 280, 74,
                host.text(R.string.snake_clear_cancel), host.clearChoice() == 0);
        drawConfirmButton(canvas, x + 430, y + 210, 280, 74,
                host.text(R.string.snake_clear_yes), host.clearChoice() == 1);
        textCenter(canvas, host.text(R.string.snake_clear_hint), W / 2f, y + 356, 15, INK_SOFT,
                regular, 0);
    }

    private void drawConfirmButton(Canvas canvas, float x, float y, float w, float h,
            String label, boolean selected) {
        rounded(canvas, x, y, w, h, 20, selected ? GOLD : 0xfffffdf3,
                selected ? GOLD_DEEP : 0x55b57c3e, selected ? 4 : 2);
        textCenter(canvas, label, x + w / 2f, y + h / 2f + 9, 22, INK, bold, 0);
    }

    // --- effects drawing ---------------------------------------------------

    private void drawEffects(Canvas canvas) {
        for (Particle particle : particles) {
            float alpha = Math.min(1f, particle.life / particle.maxLife * 2.2f);
            int color = withAlpha(particle.color, alpha);
            canvas.save();
            canvas.translate(particle.x, particle.y);
            canvas.rotate((float) Math.toDegrees(particle.rotation));
            if (particle.shape == 1) {
                star(canvas, 0, 0, particle.size, color, true);
            } else if (particle.shape == 2) {
                drawHeart(canvas, 0, 0, particle.size, color);
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawCircle(0, 0, particle.size, paint);
            }
            canvas.restore();
        }
        for (Floater floater : floaters) {
            float alpha = Math.min(1f, floater.life / .35f);
            titleText(canvas, floater.text, floater.x, floater.y, floater.size,
                    withAlpha(floater.color, alpha), 2);
        }
        if (callout != null) {
            float alpha = Math.min(1f, callout.life / .35f);
            float pop = .94f + .06f * Math.min(1f, (callout.maxLife - callout.life) / .16f);
            float width = Math.max(340, measure(callout.title, 28, bold) + 90);
            canvas.save();
            canvas.translate(W / 2f, 190);
            canvas.scale(pop, pop);
            rounded(canvas, -width / 2f, -42, width, 84, 26,
                    withAlpha(0xe8fff8e7, alpha), withAlpha(callout.color, alpha), 3);
            textCenter(canvas, callout.title, 0, 4, 28, withAlpha(INK, alpha), bold, 0);
            textCenter(canvas, callout.sub, 0, 31, 14, withAlpha(callout.color, alpha), bold, 0);
            canvas.restore();
        }
    }

    private void drawHeart(Canvas canvas, float cx, float cy, float size, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        path.reset();
        path.moveTo(cx, cy + size * .7f);
        path.cubicTo(cx - size * 1.2f, cy - size * .1f, cx - size * .55f, cy - size * .95f,
                cx, cy - size * .35f);
        path.cubicTo(cx + size * .55f, cy - size * .95f, cx + size * 1.2f, cy - size * .1f,
                cx, cy + size * .7f);
        path.close();
        canvas.drawPath(path, paint);
    }

    // --- static garden -----------------------------------------------------

    private void ensureBackdrop(int width, int height) {
        if (backdrop != null && backdropWidth == width && backdropHeight == height) return;
        if (backdropFailed) return;
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xffdff3d4);
            float scale = Math.min(width / (float) W, height / (float) H);
            float ox = (width - W * scale) / 2f;
            float oy = (height - H * scale) / 2f;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);
            canvas.clipRect(0, 0, W, H);
            drawStaticBackground(canvas);
            canvas.restore();
            releaseBackdrop();
            backdrop = bitmap;
            backdropWidth = width;
            backdropHeight = height;
        } catch (OutOfMemoryError | RuntimeException error) {
            backdropFailed = true;
            releaseBackdrop();
        }
    }

    private void drawStaticBackground(Canvas canvas) {
        paint.setShader(sky);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawRect(0, 0, W, H, paint);
        paint.setShader(null);

        // Sun and soft clouds.
        paint.setColor(0x55ffd463);
        canvas.drawCircle(170, 86, 82, paint);
        paint.setColor(0xffffe9a8);
        canvas.drawCircle(170, 86, 52, paint);
        drawCloud(canvas, 560, 62, 1f, 0x88ffffff);
        drawCloud(canvas, 1240, 84, .82f, 0x66ffffff);
        drawCloud(canvas, 1690, 58, .62f, 0x55ffffff);

        paint.setShader(grass);
        canvas.drawRect(0, BY - 8, W, H, paint);
        paint.setShader(null);

        // Rolling hills behind the board.
        paint.setColor(0x5585c979);
        path.reset();
        path.moveTo(0, 220);
        path.quadTo(220, 120, 440, 250);
        path.quadTo(600, 320, 760, 230);
        path.lineTo(760, H);
        path.lineTo(0, H);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0x4485c979);
        path.reset();
        path.moveTo(W, 190);
        path.quadTo(1700, 100, 1500, 230);
        path.quadTo(1360, 300, 1220, 220);
        path.lineTo(1220, H);
        path.lineTo(W, H);
        path.close();
        canvas.drawPath(path, paint);

        drawFenceAndLawn(canvas);
        drawSign(canvas);
        drawSideGarden(canvas);

        paint.setShader(vignette);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawRect(0, 0, W, H, paint);
        paint.setShader(null);
    }

    private void drawFenceAndLawn(Canvas canvas) {
        float fx = BX - 34, fy = BY - 34;
        float fw = BW + 68, fh = BH + 68;
        rounded(canvas, fx, fy, fw, fh, 30, WOOD, WOOD_DARK, 6);
        // Posts.
        for (int i = 0; i <= SnakeBoard.COLS; i += 3) {
            float px = BX + i * CELL;
            rounded(canvas, px - 11, fy - 22, 22, 54, 10, 0xffe4b476, WOOD_DARK, 2);
            rounded(canvas, px - 11, fy + fh - 32, 22, 54, 10, 0xffe4b476, WOOD_DARK, 2);
        }
        for (int i = 0; i <= SnakeBoard.ROWS; i += 3) {
            float py = BY + i * CELL;
            rounded(canvas, fx - 20, py - 11, 44, 22, 10, 0xffe4b476, WOOD_DARK, 2);
            rounded(canvas, fx + fw - 24, py - 11, 44, 22, 10, 0xffe4b476, WOOD_DARK, 2);
        }
        // Lawn.
        rounded(canvas, BX - 6, BY - 6, BW + 12, BH + 12, 22, 0xff6baa5e, 0xff4f8b47, 4);
        clip.reset();
        rect.set(BX, BY, BX + BW, BY + BH);
        clip.addRoundRect(rect, 18, 18, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int y = 0; y < SnakeBoard.ROWS; y++) {
            for (int x = 0; x < SnakeBoard.COLS; x++) {
                paint.setColor((x + y) % 2 == 0 ? GRASS_LIGHT : GRASS_DARK);
                canvas.drawRect(BX + x * CELL, BY + y * CELL, BX + (x + 1) * CELL,
                        BY + (y + 1) * CELL, paint);
            }
        }
        paint.setColor(0x18ffffff);
        for (int i = 0; i < 70; i++) {
            float x = BX + decor.nextFloat() * BW;
            float y = BY + decor.nextFloat() * BH;
            canvas.drawOval(oval(x, y, x + 8, y + 3), paint);
        }
        canvas.restore();
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3);
        stroke.setColor(0x774f8b47);
        rect.set(BX + 2, BY + 2, BX + BW - 2, BY + BH - 2);
        canvas.drawRoundRect(rect, 17, 17, stroke);

        drawFlowers(canvas);
    }

    private void drawFlowers(Canvas canvas) {
        int[] colors = {0xfffff8e7, 0xffffd1e0, 0xffffd463, 0xffd7c4ff};
        for (int i = 0; i < 26; i++) {
            int x = decor.nextInt(SnakeBoard.COLS);
            int y = decor.nextInt(SnakeBoard.ROWS);
            if (x > 1 && x < SnakeBoard.COLS - 2 && y > 1 && y < SnakeBoard.ROWS - 2) {
                continue;
            }
            float cx = BX + (x + .5f) * CELL;
            float cy = BY + (y + .5f) * CELL;
            drawFlower(canvas, cx, cy, 7, colors[i % colors.length]);
        }
    }

    private void drawFlower(Canvas canvas, float cx, float cy, float r, int color) {
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2);
        stroke.setColor(0xff4f8b47);
        canvas.drawLine(cx, cy + r * .4f, cx, cy + r * 2.4f, stroke);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        for (int i = 0; i < 5; i++) {
            float a = i * (float) Math.PI * .4f;
            canvas.drawCircle(cx + (float) Math.cos(a) * r, cy + (float) Math.sin(a) * r,
                    r * .72f, paint);
        }
        paint.setColor(0xffffc94d);
        canvas.drawCircle(cx, cy, r * .55f, paint);
    }

    private void drawCloud(Canvas canvas, float x, float y, float scale, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(x, y, 30 * scale, paint);
        canvas.drawCircle(x + 34 * scale, y - 10 * scale, 24 * scale, paint);
        canvas.drawCircle(x + 66 * scale, y + 2 * scale, 28 * scale, paint);
        canvas.drawOval(oval(x - 8 * scale, y + 2 * scale, x + 82 * scale, y + 28 * scale),
                paint);
    }

    private void drawSign(Canvas canvas) {
        rounded(canvas, 120, 1038, 1680, 34, 12, 0xf2e0b070, 0x66b57c3e, 2);
    }

    private void drawSideGarden(Canvas canvas) {
        // Tulips and pebbles in the margins so the wide lawn feels tended.
        int[] petals = {0xffff9fb2, 0xffffd463, 0xffd7c4ff};
        for (int i = 0; i < 6; i++) {
            float x = 70 + i * 18;
            float y = 930 - (i % 2) * 36;
            drawTulip(canvas, x, y, petals[i % petals.length]);
        }
        for (int i = 0; i < 6; i++) {
            float x = 1840 - i * 18;
            float y = 930 - (i % 2) * 36;
            drawTulip(canvas, x, y, petals[(i + 1) % petals.length]);
        }
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x55a57a45);
        canvas.drawOval(oval(54, 1000, 94, 1012), paint);
        canvas.drawOval(oval(1822, 1000, 1868, 1012), paint);
        paint.setColor(0x55102a1e);
        canvas.drawOval(oval(1478, 1044, 1494, 1050), paint);
    }

    private void drawTulip(Canvas canvas, float x, float y, int petal) {
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3);
        stroke.setColor(0xff4f8b47);
        canvas.drawLine(x, y + 12, x, y + 46, stroke);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff5fa552);
        canvas.drawOval(oval(x - 14, y + 26, x + 4, y + 36), paint);
        paint.setColor(petal);
        path.reset();
        path.moveTo(x - 12, y + 8);
        path.quadTo(x - 10, y - 18, x, y - 8);
        path.quadTo(x + 10, y - 18, x + 12, y + 8);
        path.quadTo(x, y + 20, x - 12, y + 8);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void drawDriftingMotes(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 18; i++) {
            float x = (i * 211 + clock * (8 + i % 3 * 5)) % (W + 120) - 60;
            float y = 180 + (i * 137) % 820 + (float) Math.sin(clock * .7f + i) * 18;
            paint.setColor(i % 4 == 0 ? 0x44fff1b8 : 0x33ffffff);
            canvas.drawCircle(x, y, 2.4f + i % 3, paint);
        }
    }

    // --- helpers -----------------------------------------------------------

    private void drawThickSnake(Canvas canvas, float[] xs, float[] ys, int count, float width,
            float alpha) {
        if (count < 2) return;
        path.reset();
        path.moveTo(xs[count - 1], ys[count - 1]);
        for (int i = count - 2; i >= 0; i--) path.lineTo(xs[i], ys[i]);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width + 12);
        paint.setColor(withAlpha(0x33102a1e, alpha));
        canvas.drawPath(path, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(width + 10);
        stroke.setColor(withAlpha(0xff2e6b55, alpha));
        canvas.drawPath(path, stroke);
        paint.setShader(bodyShade);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width);
        canvas.drawPath(path, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 2; i < count; i += 2) {
            paint.setColor(withAlpha(0x55fff4cf, alpha));
            canvas.drawCircle(xs[i], ys[i], width * .2f, paint);
        }
    }

    private void titleText(Canvas canvas, String value, float cx, float cy, float size, int color,
            float shadow) {
        textCenter(canvas, value, cx + shadow, cy + shadow * 1.2f, size, 0x44102a1e, rounded, 0);
        textCenter(canvas, value, cx, cy, size, color, rounded, 0);
    }

    private void textCenter(Canvas canvas, String value, float x, float y, float size, int color,
            Typeface face, float letterSpacing) {
        textPaint.setTypeface(face);
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setLetterSpacing(letterSpacing / size);
        canvas.drawText(value, x, y, textPaint);
    }

    private void textLeft(Canvas canvas, String value, float x, float y, float size, int color,
            Typeface face) {
        textPaint.setTypeface(face);
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setLetterSpacing(0);
        canvas.drawText(value, x, y, textPaint);
    }

    private void textRight(Canvas canvas, String value, float x, float y, float size, int color,
            Typeface face) {
        textPaint.setTypeface(face);
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setLetterSpacing(0);
        canvas.drawText(value, x, y, textPaint);
    }

    private float measure(String value, float size, Typeface face) {
        textPaint.setTypeface(face);
        textPaint.setTextSize(size);
        textPaint.setLetterSpacing(0);
        return textPaint.measureText(value);
    }

    private RectF oval(float left, float top, float right, float bottom) {
        rect2.set(left, top, right, bottom);
        return rect2;
    }

    private void rounded(Canvas canvas, float x, float y, float w, float h, float r, int fill,
            int border, float borderWidth) {
        rect.set(x, y, x + w, y + h);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(rect, r, r, paint);
        if (borderWidth > 0) {
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(borderWidth);
            stroke.setColor(border);
            canvas.drawRoundRect(rect, r, r, stroke);
        }
    }

    private void star(Canvas canvas, float cx, float cy, float r, int color, boolean filled) {
        path.reset();
        for (int i = 0; i < 10; i++) {
            double angle = -Math.PI / 2 + i * Math.PI / 5;
            float radius = i % 2 == 0 ? r : r * .45f;
            float x = cx + (float) Math.cos(angle) * radius;
            float y = cy + (float) Math.sin(angle) * radius;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        paint.setShader(null);
        paint.setStyle(filled ? Paint.Style.FILL : Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void burst(float x, float y, int color, int count, float speed, float life,
            float size, int shape) {
        for (int i = 0; i < count; i++) {
            float angle = (float) (Math.PI * 2 * i / count + Math.random() * .5);
            float velocity = speed * (.45f + (float) Math.random() * .7f);
            Particle particle = new Particle();
            particle.x = x;
            particle.y = y;
            particle.vx = (float) Math.cos(angle) * velocity;
            particle.vy = (float) Math.sin(angle) * velocity - 18;
            particle.life = particle.maxLife = life * (.6f + (float) Math.random() * .6f);
            particle.size = size * (.55f + (float) Math.random() * .7f);
            particle.color = color;
            particle.gravity = 210f;
            particle.rotation = (float) (Math.random() * 6.28);
            particle.spin = (float) ((Math.random() - .5) * 10);
            particle.shape = shape;
            particles.add(particle);
        }
    }

    private static String optionLetter(int option) {
        return option == 0 ? "A" : option == 1 ? "B" : option == 2 ? "C" : "D";
    }

    private static int foodColor(SnakeBoard.FoodKind kind) {
        switch (kind) {
            case APPLE:
                return 0xffe85d5d;
            case STRAWBERRY:
                return 0xfff45b7d;
            case CUPCAKE:
                return 0xffffb6d9;
            case RABBIT:
                return 0xfffff1d8;
            case BUTTERFLY:
                return 0xff8ecbff;
            case BLUEBERRY:
                return 0xff5b7fd4;
            case CARROT:
            default:
                return 0xfff28c3c;
        }
    }

    private String animalName(SnakeBoard.PredatorKind kind) {
        switch (kind) {
            case HEDGEHOG:
                return host.text(R.string.snake_hedgehog);
            case OWL:
                return host.text(R.string.snake_owl);
            case FOX:
            default:
                return host.text(R.string.snake_fox);
        }
    }

    private static int withAlpha(int color, float alpha) {
        int base = (color >>> 24) & 0xff;
        int a = Math.max(0, Math.min(255, Math.round(base * alpha)));
        return (color & 0x00ffffff) | (a << 24);
    }

    private static String formatScore(int score) {
        return String.format(Locale.ROOT, "%,d", score);
    }

    private static String formatTime(int seconds) {
        int safe = Math.max(0, seconds);
        return String.format(Locale.ROOT, "%d:%02d", safe / 60, safe % 60);
    }

    private static final class Particle {
        float x, y, vx, vy, life, maxLife, size, gravity, rotation, spin;
        int color, shape;
    }

    private static final class Floater {
        final float x;
        float y;
        final String text;
        final int color;
        final float size;
        float life = 1.05f;

        Floater(float x, float y, String text, int color, float size) {
            this.x = x;
            this.y = y;
            this.text = text;
            this.color = color;
            this.size = size;
        }
    }

    private static final class Callout {
        final String title, sub;
        final int color;
        final float maxLife;
        float life;

        Callout(String title, String sub, int color, float life) {
            this.title = title;
            this.sub = sub;
            this.color = color;
            this.maxLife = life;
            this.life = life;
        }
    }
}
