package tv.gamelobby.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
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

import tv.gamelobby.android.TetrisScores.Entry;

/** Neon arcade presentation for the Tetris game, rasterized at buffer resolution. */
final class TetrisRenderer {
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

        String runId();

        int startLevel();
    }

    private static final int W = 1920, H = 1080;
    private static final float CELL = 43f;
    private static final float BOARD_X = 745f;
    private static final float BOARD_Y = 112f;
    private static final float BOARD_W = CELL * TetrisBoard.COLS;
    private static final float BOARD_H = CELL * TetrisBoard.ROWS;

    private static final int INK = 0xff050817;
    private static final int PANEL = 0xe60b1330;
    private static final int PANEL_LIGHT = 0x1a79d7ff;
    private static final int BORDER = 0x554e6f9f;
    private static final int TEXT = 0xfff4f8ff;
    private static final int MUTED = 0xff91a6cc;
    private static final int MINT = 0xff67f7ff;
    private static final int CYAN = 0xff35d7ff;
    private static final int GOLD = 0xffffd66b;
    private static final int CORAL = 0xffff6b7e;
    private static final int LIME = 0xff7cffb2;
    private static final int MAGENTA = 0xffff5bd6;

    private static final int[] PIECE_COLORS = {
            0xff54e8ff, // I
            0xff5b7cff, // J
            0xffffa45b, // L
            0xffffe066, // O
            0xff6bf7a6, // S
            0xffc78bff, // T
            0xffff6b7e  // Z
    };

    private static final int[] FLOAT_TYPES = {5, 0, 6, 4, 2, 1, 3, 5};
    private static final float[] FLOAT_X = {150, 360, 1580, 1760, 240, 1680, 1160, 790};
    private static final float[] FLOAT_Y = {220, 470, 300, 610, 760, 820, 170, 640};

    private final Context context;
    private final Host host;
    private final TetrisBoard board;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Typeface regular, bold, condensed, black;
    private final RectF rect = new RectF();
    private final RectF rect2 = new RectF();
    private final Path path = new Path();
    private final Path clip = new Path();
    private final Random random = new Random(0x7e7215L);
    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Callout> callouts = new ArrayList<>();
    private final ArrayList<Shockwave> waves = new ArrayList<>();
    private final ArrayList<DropTrail> trails = new ArrayList<>();

    private final Shader titleShade;
    private final Shader goldShade;
    private final Shader boardShade;
    private final Shader vignette;

    private Bitmap backdrop;
    private int backdropWidth, backdropHeight;
    private boolean backdropFailed;

    private float clock;
    private float shake;
    private float flash;
    private int flashColor = 0xffffffff;
    private float rotatePulse;
    private float lockPulse;
    private int visualSpawn = -1;
    private int visualType = -1;
    private int visualRotation;
    private float visualX, visualY;
    private float displayScore;
    private int shownScore = -1;
    private String scoreText = "0";
    private int bestShown = -1;
    private String bestText = "";
    private int shownTime = -1;
    private String timeText = "0:00";

    TetrisRenderer(Context context, Host host, TetrisBoard board) {
        this.context = context;
        this.host = host;
        this.board = board;
        regular = Typeface.create("sans-serif", Typeface.NORMAL);
        bold = Typeface.create("sans-serif", Typeface.BOLD);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        black = Typeface.create("sans-serif-black", Typeface.BOLD);
        titleShade = new LinearGradient(0, 150, 0, 360,
                new int[]{0xffffffff, 0xffc8fdff, 0xff67e9ff, 0xffd3b5ff},
                new float[]{0f, .38f, .72f, 1f}, Shader.TileMode.CLAMP);
        goldShade = new LinearGradient(0, 0, 0, 90,
                new int[]{0xfffff6d0, 0xffffd66b, 0xffffa94f},
                null, Shader.TileMode.CLAMP);
        boardShade = new LinearGradient(BOARD_X, BOARD_Y, BOARD_X + BOARD_W, BOARD_Y + BOARD_H,
                new int[]{0xee0a1228, 0xee060b1b, 0xf2091022},
                null, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(W / 2f, H / 2f, 520,
                new int[]{0x00060b17, 0x00060b17, 0x76030810, 0xd6010309},
                new float[]{0f, .58f, .88f, 1f}, Shader.TileMode.CLAMP);
    }

    void update(float dt) {
        clock += dt;
        if (board.mode() == TetrisBoard.Mode.PLAYING || board.mode() == TetrisBoard.Mode.CLEARING) {
            if (board.activeType() >= 0) {
                if (board.spawnSerial() != visualSpawn) {
                    visualSpawn = board.spawnSerial();
                    visualType = board.activeType();
                    visualRotation = board.activeRotation();
                    visualX = board.activeX();
                    visualY = board.activeY();
                } else {
                    float k = Math.min(1f, dt * 28f);
                    visualX += (board.activeX() - visualX) * k;
                    visualY += (board.activeY() - visualY) * k;
                    visualRotation = board.activeRotation();
                    visualType = board.activeType();
                }
            } else {
                visualType = -1;
            }
        } else {
            visualType = -1;
        }

        float target = board.score();
        if (displayScore > target) displayScore = target;
        displayScore += (target - displayScore) * Math.min(1f, dt * 8.5f);
        if (Math.abs(displayScore - target) < .8f) displayScore = target;
        int shown = Math.round(displayScore);
        if (shown != shownScore) {
            shownScore = shown;
            scoreText = formatScore(shown);
        }
        List<Entry> ranking = host.ranking();
        int best = ranking.isEmpty() ? -1 : ranking.get(0).score;
        if (best != bestShown) {
            bestShown = best;
            bestText = best < 0 ? "" : formatScore(best);
        }
        int seconds = (int) board.elapsed();
        if (seconds != shownTime) {
            shownTime = seconds;
            timeText = timeText(seconds);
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
            particle.vx *= Math.max(0, 1f - particle.drag * dt);
            particle.vy *= Math.max(0, 1f - particle.drag * dt);
        }
        for (int i = waves.size() - 1; i >= 0; i--) {
            Shockwave wave = waves.get(i);
            wave.life -= dt;
            wave.radius += wave.speed * dt;
            if (wave.life <= 0) waves.remove(i);
        }
        for (int i = trails.size() - 1; i >= 0; i--) {
            DropTrail trail = trails.get(i);
            trail.life -= dt;
            if (trail.life <= 0) trails.remove(i);
        }
        for (int i = callouts.size() - 1; i >= 0; i--) {
            Callout callout = callouts.get(i);
            callout.life -= dt;
            if (callout.life <= 0) callouts.remove(i);
        }
        shake = Math.max(0, shake - dt * 4.2f);
        flash = Math.max(0, flash - dt * 6f);
        rotatePulse = Math.max(0, rotatePulse - dt * 5.5f);
        lockPulse = Math.max(0, lockPulse - dt * 6f);

    }

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        ensureBackdrop(width, height);
        if (backdrop != null) {
            canvas.drawBitmap(backdrop, 0, 0, null);
        } else {
            canvas.drawColor(INK);
        }
        float scale = Math.min(width / (float) W, height / (float) H);
        float ox = (width - W * scale) / 2f;
        float oy = (height - H * scale) / 2f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);
        if (shake > 0) {
            float amplitude = shake * 7f;
            canvas.translate((float) Math.sin(clock * 71f) * amplitude,
                    (float) Math.cos(clock * 59f) * amplitude * .65f);
        }
        drawDynamicBackdrop(canvas);
        if (board.mode() == TetrisBoard.Mode.IDLE) {
            drawTitle(canvas);
        } else {
            drawGame(canvas);
            if (board.mode() == TetrisBoard.Mode.OVER) {
                drawResultTransition(canvas);
            }
        }
        if (flash > 0) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(flashColor, Math.min(84, Math.round(flash * 84))));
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

    String describe() {
        if (board.mode() == TetrisBoard.Mode.IDLE) {
            String mode = host.text(host.startLevel() >= 8
                    ? R.string.tetris_mode_expert : R.string.tetris_mode_standard);
            return host.text(R.string.tetris_title_accessibility, mode);
        }
        if (board.mode() == TetrisBoard.Mode.OVER) {
            if (host.clearConfirm()) {
                String choice = host.text(host.clearChoice() == 0
                        ? R.string.tetris_clear_cancel : R.string.tetris_clear_yes);
                return host.text(R.string.tetris_clear_accessibility, choice);
            }
            int action = host.selectedAction();
            String label = host.text(action == 0 ? R.string.tetris_replay
                    : action == 1 ? R.string.tetris_lobby : R.string.tetris_clear_scores);
            String rank = host.currentRank() > 0
                    ? host.text(R.string.tetris_current_rank, host.currentRank())
                    : host.text(R.string.tetris_current_rank_none);
            return host.text(R.string.tetris_result_accessibility, board.score(), rank, label);
        }
        return host.text(R.string.tetris_accessibility, board.score(), board.lines(), board.level());
    }

    void resetEffects() {
        particles.clear();
        callouts.clear();
        waves.clear();
        trails.clear();
        shake = flash = rotatePulse = lockPulse = 0;
        displayScore = board.score();
        shownScore = -1;
        shownTime = -1;
        visualSpawn = -1;
        visualType = -1;
    }

    // --- effects -----------------------------------------------------------

    void fxRotate() {
        rotatePulse = 1f;
        if (board.activeType() >= 0) {
            float cx = BOARD_X + (board.activeX() + 1.5f) * CELL;
            float cy = BOARD_Y + (board.activeY() + 1.5f) * CELL;
            waves.add(new Shockwave(cx, cy, PIECE_COLORS[board.activeType()], 18f, .32f, 6f));
        }
    }

    void fxLock() {
        lockPulse = 1f;
        shake = Math.max(shake, .32f);
        int type = board.lastLockType();
        if (type < 0) return;
        int color = PIECE_COLORS[type];
        for (int i = 0; i < TetrisBoard.cellCount(type); i++) {
            int x = board.lastLockX() + TetrisBoard.cellXAt(type, board.lastLockRotation(), i);
            int y = board.lastLockY() + TetrisBoard.cellYAt(type, board.lastLockRotation(), i);
            if (y < 0) continue;
            for (int n = 0; n < 2; n++) {
                burst(BOARD_X + (x + .5f) * CELL, BOARD_Y + (y + .5f) * CELL,
                        color, 1, 55f, .35f, 2.5f);
            }
        }
    }

    void fxHardDrop(int distance) {
        if (distance <= 0 || board.activeType() < 0) return;
        int type = board.activeType();
        float x = BOARD_X + (board.activeX() + 1.5f) * CELL;
        trails.add(new DropTrail(x, BOARD_Y + (board.activeY() - distance) * CELL,
                BOARD_Y + board.activeY() * CELL, PIECE_COLORS[type], .34f));
        shake = Math.max(shake, .75f);
        for (int n = 0; n < 10; n++) {
            burst(BOARD_X + (board.activeX() + 1f + random.nextFloat() * 2f) * CELL,
                    BOARD_Y + (board.activeY() + 2f) * CELL,
                    PIECE_COLORS[type], 1, 150f, .45f, 3.5f);
        }
    }

    void fxHold() {
        if (board.holdType() >= 0) {
            float cx = 410, cy = 255;
            waves.add(new Shockwave(cx, cy, PIECE_COLORS[board.holdType()], 20f, .28f, 4f));
        }
    }

    void fxClear(int count, boolean tspin, boolean tetris, int combo, int points, int b2b) {
        flash = .9f;
        flashColor = tetris || tspin ? GOLD : MINT;
        shake = Math.max(shake, tetris || tspin ? 1.1f : .55f);
        for (int y = 0; y < TetrisBoard.ROWS; y++) {
            if (!board.isClearingRow(y)) continue;
            for (int x = 0; x < TetrisBoard.COLS; x++) {
                int type = board.cell(x, y);
                if (type == 0) continue;
                burst(BOARD_X + (x + .5f) * CELL, BOARD_Y + (y + .5f) * CELL,
                        PIECE_COLORS[type - 1], 3, 230f, .6f, 4.5f);
            }
        }
        String title;
        int color = tetris || tspin ? GOLD : MINT;
        if (tspin) title = host.text(R.string.tetris_clear_tspin);
        else if (count == 4) title = host.text(R.string.tetris_clear_tetris);
        else if (count == 3) title = host.text(R.string.tetris_clear_triple);
        else if (count == 2) title = host.text(R.string.tetris_clear_double);
        else title = host.text(R.string.tetris_clear_single);
        String sub = host.text(R.string.tetris_points, points);
        if (b2b > 0) sub += "  ·  " + host.text(R.string.tetris_back_to_back);
        if (combo > 0) sub += "  ·  " + host.text(R.string.tetris_combo, combo);
        addCallout(title, sub, color);
        waves.add(new Shockwave(BOARD_X + BOARD_W / 2f, BOARD_Y + BOARD_H / 2f,
                color, 60f, .55f, 330f));
        for (int i = 0; i < 24; i++) {
            burst(BOARD_X + BOARD_W / 2f, BOARD_Y + BOARD_H / 2f, color, 1, 420f, .7f, 3.2f);
        }
    }

    void fxLevel(int level) {
        flash = .55f;
        flashColor = MAGENTA;
        addCallout(host.text(R.string.tetris_level) + " " + level,
                host.text(R.string.tetris_next_level), MAGENTA);
        soundsStyleWave();
    }

    void fxGameOver() {
        shake = 1.4f;
        flash = .7f;
        flashColor = CORAL;
        addCallout(host.text(R.string.tetris_danger), host.text(R.string.tetris_result_sub), CORAL);
    }

    private void soundsStyleWave() {
        waves.add(new Shockwave(W / 2f, H / 2f, MAGENTA, 40f, .5f, 560f));
    }

    private void addCallout(String title, String sub, int color) {
        if (callouts.size() >= 2) callouts.remove(0);
        callouts.add(new Callout(title, sub, color, 1.15f, 1.15f));
    }

    private void burst(float x, float y, int color, int count, float speed,
            float life, float size) {
        if (particles.size() > 420) return;
        for (int i = 0; i < count; i++) {
            float angle = random.nextFloat() * 6.2832f;
            float velocity = speed * (.28f + random.nextFloat() * .72f);
            particles.add(new Particle(x, y, (float) Math.cos(angle) * velocity,
                    (float) Math.sin(angle) * velocity - speed * .18f,
                    life * (.65f + random.nextFloat() * .45f), size * (.5f + random.nextFloat()),
                    color, 320f, 1.5f));
        }
    }

    // --- game scene --------------------------------------------------------

    private void drawGame(Canvas canvas) {
        drawHeader(canvas);
        drawBoard(canvas);
        drawHoldPanel(canvas);
        drawControlsPanel(canvas);
        drawComboPanel(canvas);
        drawNextPanel(canvas);
        drawScorePanel(canvas);
        drawFooter(canvas);
        drawParticles(canvas);
        drawTrails(canvas);
        drawWaves(canvas);
        drawCallouts(canvas);
        if (board.mode() == TetrisBoard.Mode.PLAYING && board.stackHeight() >= 14) {
            drawDanger(canvas);
        }
    }

    private void drawHeader(Canvas canvas) {
        text(canvas, host.text(R.string.tetris_title), 78, 45, 29, TEXT, black,
                Paint.Align.LEFT);
        text(canvas, host.text(R.string.tetris_english), 80, 76, 15, MINT, condensed,
                Paint.Align.LEFT);
        text(canvas, host.text(R.string.tetris_best), 1740, 35, 14, MUTED, bold,
                Paint.Align.RIGHT);
        text(canvas, bestText.isEmpty() ? host.text(R.string.tetris_no_record) : bestText,
                1840, 70, 28, GOLD, condensed, Paint.Align.RIGHT);
        text(canvas, timeText, 960, 48, 20, MUTED, condensed, Paint.Align.CENTER);
    }

    private void drawBoard(Canvas canvas) {
        float pulse = (float) Math.sin(clock * 2.4f) * .5f + .5f;
        boolean danger = board.stackHeight() >= 14 && board.mode() != TetrisBoard.Mode.OVER;
        int edge = danger ? blend(CORAL, GOLD, pulse * .5f) : 0x664bdfff;
        // Layered outer glow.
        for (int i = 4; i >= 1; i--) {
            float expand = i * 6f;
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3f + i * 2f);
            paint.setColor(withAlpha(danger ? CORAL : CYAN,
                    danger ? 12 + i * 4 : 9 + i * 3));
            rect.set(BOARD_X - 12 - expand, BOARD_Y - 12 - expand,
                    BOARD_X + BOARD_W + 12 + expand, BOARD_Y + BOARD_H + 12 + expand);
            canvas.drawRoundRect(rect, 24 + expand, 24 + expand, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xd90a1024);
        rect.set(BOARD_X - 12, BOARD_Y - 12, BOARD_X + BOARD_W + 12, BOARD_Y + BOARD_H + 12);
        canvas.drawRoundRect(rect, 22, 22, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f);
        paint.setColor(edge);
        canvas.drawRoundRect(rect, 22, 22, paint);
        paint.setStyle(Paint.Style.FILL);

        clip.reset();
        rect2.set(BOARD_X, BOARD_Y, BOARD_X + BOARD_W, BOARD_Y + BOARD_H);
        clip.addRoundRect(rect2, 12, 12, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        paint.setShader(boardShade);
        canvas.drawRect(BOARD_X, BOARD_Y, BOARD_X + BOARD_W, BOARD_Y + BOARD_H, paint);
        paint.setShader(null);
        drawGrid(canvas);
        for (int y = 0; y < TetrisBoard.ROWS; y++) {
            if (board.isClearingRow(y)) continue;
            for (int x = 0; x < TetrisBoard.COLS; x++) {
                int value = board.cell(x, y);
                if (value == 0) continue;
                drawBlock(canvas, BOARD_X + x * CELL, BOARD_Y + y * CELL, CELL,
                        PIECE_COLORS[value - 1], 1f, false);
            }
        }
        if (visualType >= 0 && board.mode() != TetrisBoard.Mode.OVER) {
            drawGhost(canvas);
            drawActive(canvas);
        }
        drawClearingRows(canvas);
        if (lockPulse > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xffffffff, Math.round(lockPulse * 18)));
            canvas.drawRect(BOARD_X, BOARD_Y, BOARD_X + BOARD_W, BOARD_Y + BOARD_H, paint);
        }
        canvas.restore();

        // Corner brackets make the playfield feel like an arcade cabinet.
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(4f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(edge);
        float inset = 8;
        float len = 34;
        canvas.drawLine(BOARD_X - inset, BOARD_Y - inset, BOARD_X - inset + len,
                BOARD_Y - inset, stroke);
        canvas.drawLine(BOARD_X - inset, BOARD_Y - inset, BOARD_X - inset,
                BOARD_Y - inset + len, stroke);
        canvas.drawLine(BOARD_X + BOARD_W + inset, BOARD_Y - inset,
                BOARD_X + BOARD_W + inset - len, BOARD_Y - inset, stroke);
        canvas.drawLine(BOARD_X + BOARD_W + inset, BOARD_Y - inset,
                BOARD_X + BOARD_W + inset, BOARD_Y - inset + len, stroke);
        canvas.drawLine(BOARD_X - inset, BOARD_Y + BOARD_H + inset,
                BOARD_X - inset + len, BOARD_Y + BOARD_H + inset, stroke);
        canvas.drawLine(BOARD_X - inset, BOARD_Y + BOARD_H + inset,
                BOARD_X - inset, BOARD_Y + BOARD_H + inset - len, stroke);
        canvas.drawLine(BOARD_X + BOARD_W + inset, BOARD_Y + BOARD_H + inset,
                BOARD_X + BOARD_W + inset - len, BOARD_Y + BOARD_H + inset, stroke);
        canvas.drawLine(BOARD_X + BOARD_W + inset, BOARD_Y + BOARD_H + inset,
                BOARD_X + BOARD_W + inset, BOARD_Y + BOARD_H + inset - len, stroke);
    }

    private void drawGrid(Canvas canvas) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x1b5f7fb8);
        for (int x = 1; x < TetrisBoard.COLS; x++) {
            float px = BOARD_X + x * CELL;
            canvas.drawLine(px, BOARD_Y, px, BOARD_Y + BOARD_H, stroke);
        }
        for (int y = 1; y < TetrisBoard.ROWS; y++) {
            float py = BOARD_Y + y * CELL;
            canvas.drawLine(BOARD_X, py, BOARD_X + BOARD_W, py, stroke);
        }
        // Every fifth row gets a slightly stronger guide.
        stroke.setColor(0x305f8fd8);
        for (int y = 5; y < TetrisBoard.ROWS; y += 5) {
            float py = BOARD_Y + y * CELL;
            canvas.drawLine(BOARD_X, py, BOARD_X + BOARD_W, py, stroke);
        }
    }

    private void drawBlock(Canvas canvas, float x, float y, float size, int color,
            float alpha, boolean glow) {
        float pad = size * .045f;
        float left = x + pad;
        float top = y + pad;
        float right = x + size - pad;
        float bottom = y + size - pad;
        float radius = size * .18f;
        if (glow) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(color, Math.round(44 * alpha)));
            rect.set(left - size * .10f, top - size * .10f,
                    right + size * .10f, bottom + size * .10f);
            canvas.drawRoundRect(rect, radius * 1.5f, radius * 1.5f, paint);
        }
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(blend(color, 0xff000000, .30f), Math.round(255 * alpha)));
        rect.set(left, top, right, bottom);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setColor(withAlpha(color, Math.round(255 * alpha)));
        rect.set(left + size * .04f, top + size * .04f, right - size * .04f,
                bottom - size * .07f);
        canvas.drawRoundRect(rect, radius * .8f, radius * .8f, paint);
        paint.setColor(withAlpha(blend(color, 0xffffffff, .62f), Math.round(120 * alpha)));
        rect.set(left + size * .10f, top + size * .09f, right - size * .10f,
                top + size * .30f);
        canvas.drawRoundRect(rect, radius * .45f, radius * .45f, paint);
        paint.setColor(withAlpha(blend(color, 0xffffffff, .86f), Math.round(180 * alpha)));
        rect.set(left + size * .14f, top + size * .13f, right - size * .58f,
                top + size * .22f);
        canvas.drawRoundRect(rect, radius * .3f, radius * .3f, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, size * .035f));
        stroke.setColor(withAlpha(blend(color, 0xff000000, .55f), Math.round(150 * alpha)));
        rect.set(left, top, right, bottom);
        canvas.drawRoundRect(rect, radius, radius, stroke);
    }

    private void drawGhost(Canvas canvas) {
        if (board.mode() != TetrisBoard.Mode.PLAYING) return;
        int ghost = board.ghostY();
        int type = visualType;
        if (type < 0) return;
        int color = PIECE_COLORS[type];
        int rotation = board.activeRotation();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(color, 18));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f);
        stroke.setColor(withAlpha(color, 88));
        for (int i = 0; i < TetrisBoard.cellCount(type); i++) {
            int x = board.activeX() + TetrisBoard.cellXAt(type, rotation, i);
            int y = ghost + TetrisBoard.cellYAt(type, rotation, i);
            if (y < 0) continue;
            rect.set(BOARD_X + x * CELL + 3, BOARD_Y + y * CELL + 3,
                    BOARD_X + (x + 1) * CELL - 3, BOARD_Y + (y + 1) * CELL - 3);
            canvas.drawRoundRect(rect, CELL * .15f, CELL * .15f, paint);
            canvas.drawRoundRect(rect, CELL * .15f, CELL * .15f, stroke);
        }
    }

    private void drawActive(Canvas canvas) {
        int type = visualType;
        if (type < 0) return;
        int color = PIECE_COLORS[type];
        float left = BOARD_X + visualX * CELL;
        float top = BOARD_Y + visualY * CELL;
        float scale = 1f + rotatePulse * .025f;
        float centerX = left + 2 * CELL;
        float centerY = top + 1.5f * CELL;
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(scale, scale);
        canvas.translate(-centerX, -centerY);
        for (int i = 0; i < TetrisBoard.cellCount(type); i++) {
            int x = TetrisBoard.cellXAt(type, visualRotation, i);
            int y = TetrisBoard.cellYAt(type, visualRotation, i);
            float px = left + x * CELL;
            float py = top + y * CELL;
            if (py + CELL < BOARD_Y || py > BOARD_Y + BOARD_H) continue;
            drawBlock(canvas, px, py, CELL, color, 1f, true);
        }
        canvas.restore();
    }

    private void drawClearingRows(Canvas canvas) {
        int clearRows = board.visibleClearingCount();
        if (clearRows == 0) return;
        float progress = board.clearProgress();
        float eased = 1f - (1f - progress) * (1f - progress);
        for (int y = 0; y < TetrisBoard.ROWS; y++) {
            if (!board.isClearingRow(y)) continue;
            float rowY = BOARD_Y + y * CELL;
            float shrink = Math.max(0f, 1f - eased);
            float centerY = rowY + CELL / 2f;
            for (int x = 0; x < TetrisBoard.COLS; x++) {
                int value = board.cell(x, y);
                if (value == 0) continue;
                float cellCenter = BOARD_X + (x + .5f) * CELL;
                float width = CELL * (.35f + .65f * shrink);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(blend(PIECE_COLORS[value - 1], 0xffffffff, .55f),
                        Math.round(230 * shrink)));
                rect.set(cellCenter - width / 2f, centerY - CELL * .44f,
                        cellCenter + width / 2f, centerY + CELL * .44f);
                canvas.drawRoundRect(rect, CELL * .16f, CELL * .16f, paint);
            }
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xffffffff, Math.round(120 * (1f - progress))));
            canvas.drawRect(BOARD_X, rowY + CELL * .42f, BOARD_X + BOARD_W,
                    rowY + CELL * .58f, paint);
            float scan = BOARD_X + BOARD_W * eased;
            paint.setShader(new LinearGradient(scan - 90, 0, scan + 40, 0,
                    new int[]{0x00ffffff, 0xd9ffffff, 0x00ffffff},
                    new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(scan - 90, rowY, scan + 40, rowY + CELL, paint);
            paint.setShader(null);
        }
    }

    private void drawHoldPanel(Canvas canvas) {
        panel(canvas, 148, 150, 520, 190, MINT);
        text(canvas, host.text(R.string.tetris_hold), 178, 190, 19, MUTED, bold,
                Paint.Align.LEFT);
        if (board.holdType() >= 0) {
            drawMiniPiece(canvas, board.holdType(), 0, 408, 265, 27,
                    board.canHold() ? 1f : .34f);
        } else {
            text(canvas, "—", 408, 275, 40, 0x406b81a8, condensed, Paint.Align.CENTER);
        }
        if (!board.canHold() && board.holdType() >= 0) {
            text(canvas, host.text(R.string.tetris_hold_locked), 628, 190, 12, CORAL,
                    condensed, Paint.Align.RIGHT);
        }
    }

    private void drawNextPanel(Canvas canvas) {
        panel(canvas, 1252, 150, 520, 470, CYAN);
        text(canvas, host.text(R.string.tetris_next), 1282, 190, 19, MUTED, bold,
                Paint.Align.LEFT);
        int count = Math.min(5, board.previewCount());
        for (int i = 0; i < count; i++) {
            int type = board.nextType(i);
            if (type < 0) continue;
            float slotY = 226 + i * 75f;
            if (i > 0) {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(1f);
                stroke.setColor(0x225b7fb8);
                canvas.drawLine(1288, slotY - 9, 1736, slotY - 9, stroke);
            }
            text(canvas, String.valueOf(i + 1), 1286, slotY + 34, 13, 0x5f7c9ec9,
                    condensed, Paint.Align.LEFT);
            drawMiniPiece(canvas, type, 0, 1500, slotY + 31, i == 0 ? 21 : 17,
                    i == 0 ? 1f : .75f);
        }
    }

    private void drawScorePanel(Canvas canvas) {
        panel(canvas, 1252, 640, 520, 340, GOLD);
        text(canvas, host.text(R.string.tetris_score), 1282, 680, 18, MUTED, bold,
                Paint.Align.LEFT);
        textPaint.setShader(goldShade);
        textPaint.setTypeface(condensed);
        textPaint.setTextSize(48);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(scoreText, 1280, 747, textPaint);
        textPaint.setShader(null);

        levelChip(canvas, 1282, 790, 220, 70, host.text(R.string.tetris_level),
                String.valueOf(board.level()), MAGENTA);
        levelChip(canvas, 1522, 790, 220, 70, host.text(R.string.tetris_lines),
                String.valueOf(board.lines()), MINT);

        text(canvas, host.text(R.string.tetris_next_level), 1282, 895, 13, MUTED,
                bold, Paint.Align.LEFT);
        int progress = board.lines() % 10;
        if (board.level() >= TetrisBoard.MAX_LEVEL) progress = 10;
        float barX = 1282, barY = 916, barW = 460, barH = 12;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x334d6f9e);
        rect.set(barX, barY, barX + barW, barY + barH);
        canvas.drawRoundRect(rect, 6, 6, paint);
        paint.setShader(new LinearGradient(barX, 0, barX + barW, 0,
                new int[]{MINT, CYAN, MAGENTA}, null, Shader.TileMode.CLAMP));
        rect.set(barX, barY, barX + barW * Math.max(.02f, progress / 10f), barY + barH);
        canvas.drawRoundRect(rect, 6, 6, paint);
        paint.setShader(null);
        text(canvas, progress + " / 10", 1742, 946, 13, MUTED, condensed,
                Paint.Align.RIGHT);
    }

    private void levelChip(Canvas canvas, float x, float y, float w, float h,
            String label, String value, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x40121d3a);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 12, 12, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f);
        stroke.setColor(withAlpha(color, 110));
        canvas.drawRoundRect(rect, 12, 12, stroke);
        text(canvas, label, x + 16, y + 25, 13, MUTED, bold, Paint.Align.LEFT);
        text(canvas, value, x + w - 16, y + 50, 28, color, condensed, Paint.Align.RIGHT);
    }

    private void drawControlsPanel(Canvas canvas) {
        panel(canvas, 148, 362, 520, 400, 0xff8ba8d8);
        text(canvas, host.text(R.string.tetris_controls), 178, 402, 19, MUTED, bold,
                Paint.Align.LEFT);
        String[] lines = {
                host.text(R.string.tetris_control_move),
                host.text(R.string.tetris_control_rotate),
                host.text(R.string.tetris_control_soft),
                host.text(R.string.tetris_control_hard),
                host.text(R.string.tetris_control_hold),
                host.text(R.string.tetris_control_pause)
        };
        int[] colors = {TEXT, MINT, TEXT, GOLD, MAGENTA, MUTED};
        for (int i = 0; i < lines.length; i++) {
            float y = 446 + i * 48;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(colors[i], 140));
            canvas.drawCircle(188, y - 6, 3.5f, paint);
            text(canvas, lines[i], 204, y, 17, colors[i], regular, Paint.Align.LEFT);
        }
    }

    private void drawComboPanel(Canvas canvas) {
        panel(canvas, 148, 784, 520, 196, MAGENTA);
        if (board.combo() > 0) {
            text(canvas, host.text(R.string.tetris_combo, board.combo()), 408, 842, 34,
                    MAGENTA, condensed, Paint.Align.CENTER);
            if (board.backToBack()) {
                text(canvas, host.text(R.string.tetris_back_to_back), 408, 890, 17,
                        GOLD, bold, Paint.Align.CENTER);
            } else {
                text(canvas, host.text(R.string.tetris_subtitle), 408, 890, 16,
                        MUTED, regular, Paint.Align.CENTER);
            }
            float alpha = .45f + .35f * (float) Math.sin(clock * 4f);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(MAGENTA, Math.round(alpha * 80)));
            rect.set(182, 916, 634, 950);
            canvas.drawRoundRect(rect, 10, 10, paint);
        } else {
            text(canvas, host.text(R.string.tetris_ready), 408, 862, 24, 0x8f9bb4d6,
                    bold, Paint.Align.CENTER);
            text(canvas, host.text(R.string.tetris_subtitle), 408, 902, 15, MUTED,
                    regular, Paint.Align.CENTER);
        }
    }

    private void drawFooter(Canvas canvas) {
        text(canvas, host.text(R.string.tetris_game_footer), 960, 1026, 14, 0x6f8fa9c9,
                regular, Paint.Align.CENTER);
    }

    private void drawDanger(Canvas canvas) {
        float pulse = (float) (Math.sin(clock * 5.5f) * .5 + .5);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f + pulse * 4f);
        paint.setColor(withAlpha(CORAL, 70 + Math.round(pulse * 100)));
        rect.set(BOARD_X - 18, BOARD_Y - 18, BOARD_X + BOARD_W + 18,
                BOARD_Y + BOARD_H + 18);
        canvas.drawRoundRect(rect, 26, 26, paint);
        text(canvas, host.text(R.string.tetris_danger), 960, 96, 16, CORAL, bold,
                Paint.Align.CENTER);
    }

    private void drawMiniPiece(Canvas canvas, int type, int rotation, float cx, float cy,
            float cell, float alpha) {
        int minX = 9, maxX = -9, minY = 9, maxY = -9;
        for (int i = 0; i < TetrisBoard.cellCount(type); i++) {
            int x = TetrisBoard.cellXAt(type, rotation, i);
            int y = TetrisBoard.cellYAt(type, rotation, i);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        float width = (maxX - minX + 1) * cell;
        float height = (maxY - minY + 1) * cell;
        float left = cx - width / 2f - minX * cell;
        float top = cy - height / 2f - minY * cell;
        for (int i = 0; i < TetrisBoard.cellCount(type); i++) {
            int x = TetrisBoard.cellXAt(type, rotation, i);
            int y = TetrisBoard.cellYAt(type, rotation, i);
            drawBlock(canvas, left + x * cell, top + y * cell, cell,
                    PIECE_COLORS[type], alpha, false);
        }
    }

    // --- title -------------------------------------------------------------

    private void drawTitle(Canvas canvas) {
        text(canvas, host.text(R.string.tetris_best), 1740, 36, 14, MUTED, bold,
                Paint.Align.RIGHT);
        text(canvas, bestText.isEmpty() ? host.text(R.string.tetris_no_record) : bestText,
                1840, 72, 29, GOLD, condensed, Paint.Align.RIGHT);

        for (int i = 0; i < FLOAT_TYPES.length; i++) {
            float x = FLOAT_X[i] + (float) Math.sin(clock * .55f + i * 1.7f) * 20f;
            float y = FLOAT_Y[i] + (float) Math.cos(clock * .48f + i * 1.3f) * 16f;
            float alpha = .22f + .16f * (float) (Math.sin(clock * .9f + i) * .5 + .5);
            drawMiniPiece(canvas, FLOAT_TYPES[i], (int) ((clock * .24f + i) % 4),
                    x, y, 22, alpha);
        }

        // A soft stage light makes the title read as a marquee.
        paint.setShader(new RadialGradient(960, 270, 460,
                new int[]{0x3376e9ff, 0x146d5bff, 0x00000000}, null, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(960, 270, 460, paint);
        paint.setShader(null);

        neonText(canvas, host.text(R.string.tetris_title), 960, 292, 88, titleShade,
                Paint.Align.CENTER);
        drawSpacedText(canvas, host.text(R.string.tetris_english), 960, 366, 24, MINT);
        text(canvas, host.text(R.string.tetris_subtitle), 960, 420, 22, MUTED, regular,
                Paint.Align.CENTER);

        boolean expert = host.startLevel() >= 8;
        modeCard(canvas, 402, 610, 506, 150, host.text(R.string.tetris_mode_standard),
                host.text(R.string.tetris_mode_standard_sub), !expert, 1);
        modeCard(canvas, 1012, 610, 506, 150, host.text(R.string.tetris_mode_expert),
                host.text(R.string.tetris_mode_expert_sub), expert, 8);
        text(canvas, host.text(R.string.tetris_mode_hint), 960, 802, 17, 0x9fb3d3f2,
                regular, Paint.Align.CENTER);

        float pulse = (float) (Math.sin(clock * 3.6f) * .5 + .5);
        text(canvas, host.text(R.string.tetris_press_start), 960, 886, 30,
                withAlpha(GOLD, 150 + Math.round(pulse * 105)), bold, Paint.Align.CENTER);

        controlChip(canvas, 356, 944, host.text(R.string.tetris_control_move), MINT);
        controlChip(canvas, 706, 944, host.text(R.string.tetris_control_rotate), CYAN);
        controlChip(canvas, 1056, 944, host.text(R.string.tetris_control_hard), GOLD);
        controlChip(canvas, 1406, 944, host.text(R.string.tetris_control_hold), MAGENTA);
    }

    private void modeCard(Canvas canvas, float x, float y, float w, float h,
            String title, String sub, boolean selected, int level) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(selected ? 0x3a2a2450 : 0x25101a36);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 18, 18, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(selected ? 3f : 1.4f);
        stroke.setColor(selected ? GOLD : 0x3c5f86b5);
        canvas.drawRoundRect(rect, 18, 18, stroke);
        if (selected) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(GOLD, 55));
            rect.set(x + 2, y + 2, x + 8, y + h - 2);
            canvas.drawRoundRect(rect, 3, 3, paint);
        }
        text(canvas, "0" + level, x + 26, y + 48, 22, selected ? GOLD : 0x6f8fb3d8,
                condensed, Paint.Align.LEFT);
        text(canvas, title, x + 26, y + 88, 29, selected ? TEXT : 0xc9d7eef5,
                bold, Paint.Align.LEFT);
        text(canvas, sub, x + 26, y + 120, 16, selected ? 0xffb9ccec : 0xff778eb6,
                regular, Paint.Align.LEFT);
        if (selected) {
            text(canvas, host.text(R.string.tetris_selected), x + w - 24, y + 48, 13, GOLD,
                    condensed, Paint.Align.RIGHT);
        }
    }

    private void controlChip(Canvas canvas, float cx, float y, String label, int color) {
        float width = measure(label, 14, regular) + 34;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x26101a34);
        rect.set(cx - width / 2, y, cx + width / 2, y + 34);
        canvas.drawRoundRect(rect, 17, 17, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(withAlpha(color, 70));
        canvas.drawRoundRect(rect, 17, 17, stroke);
        text(canvas, label, cx, y + 22, 14, withAlpha(color, 190), regular,
                Paint.Align.CENTER);
    }

    // --- result ------------------------------------------------------------

    private void drawResultTransition(Canvas canvas) {
        float t = clamp((board.overTime() - .30f) / .45f, 0f, 1f);
        if (t <= 0) return;
        float ease = 1f - (1f - t) * (1f - t);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff050914, Math.round(190 * ease)));
        canvas.drawRect(0, 0, W, H, paint);

        float scale = .955f + .045f * ease;
        canvas.save();
        canvas.scale(scale, scale, 960, 540);
        drawResultPanel(canvas, ease);
        canvas.restore();
        if (host.clearConfirm()) {
            drawClearConfirm(canvas, ease);
        }
    }

    private void drawResultPanel(Canvas canvas, float alpha) {
        float x = 430, y = 62, w = 1060, h = 956;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff0a1228, Math.round(248 * alpha)));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 26, 26, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.2f);
        stroke.setColor(withAlpha(0x6669e6ff, Math.round(160 * alpha)));
        canvas.drawRoundRect(rect, 26, 26, stroke);
        // Top accent.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(CYAN, Math.round(210 * alpha)));
        rect.set(x + 32, y + 2, x + w - 32, y + 5);
        canvas.drawRoundRect(rect, 2, 2, paint);

        text(canvas, host.text(R.string.tetris_result_title), x + 46, y + 68, 42, TEXT,
                black, Paint.Align.LEFT);
        text(canvas, host.text(R.string.tetris_result_sub), x + 48, y + 103, 17, MUTED,
                regular, Paint.Align.LEFT);
        if (host.newBest()) {
            pill(canvas, x + w - 170, y + 40, 124, 34, host.text(R.string.tetris_new_best),
                    GOLD, 0xff1a1330, 15);
        }

        text(canvas, host.text(R.string.tetris_result_score), x + 48, y + 153, 17,
                MUTED, bold, Paint.Align.LEFT);
        textPaint.setShader(goldShade);
        textPaint.setTypeface(condensed);
        textPaint.setTextSize(58);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(formatScore(board.score()), x + 44, y + 216, textPaint);
        textPaint.setShader(null);

        Entry resultEntry = host.currentEntry();
        int resultSeconds = resultEntry != null ? resultEntry.seconds : seconds();
        resultStat(canvas, x + 520, y + 155, host.text(R.string.tetris_result_lines),
                String.valueOf(board.lines()), MINT);
        resultStat(canvas, x + 700, y + 155, host.text(R.string.tetris_result_level),
                String.valueOf(board.level()), MAGENTA);
        resultStat(canvas, x + 880, y + 155, host.text(R.string.tetris_result_time),
                timeText(resultSeconds), GOLD);

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(withAlpha(0x666d8fc0, Math.round(130 * alpha)));
        canvas.drawLine(x + 46, y + 246, x + w - 46, y + 246, stroke);

        int rank = host.currentRank();
        String rankText = rank > 0
                ? host.text(R.string.tetris_current_rank, rank)
                : host.text(R.string.tetris_current_rank_none);
        text(canvas, rankText, x + 48, y + 282, 19, rank > 0 ? GOLD : MUTED,
                bold, Paint.Align.LEFT);
        if (host.resultCleared()) {
            text(canvas, host.text(R.string.tetris_result_cleared), x + w - 48, y + 282,
                    15, MINT, regular, Paint.Align.RIGHT);
        } else if (host.stored()) {
            text(canvas, host.text(R.string.tetris_result_saved), x + w - 48, y + 282,
                    15, 0xff89a5c8, regular, Paint.Align.RIGHT);
        } else {
            text(canvas, host.text(R.string.tetris_result_unstored), x + w - 48, y + 282,
                    15, 0xff89a5c8, regular, Paint.Align.RIGHT);
        }

        text(canvas, host.text(R.string.tetris_ranking), x + 48, y + 334, 23, TEXT,
                bold, Paint.Align.LEFT);
        drawRanking(canvas, x + 46, y + 354, w - 92, alpha);

        drawResultActions(canvas, x, y + h - 124, w);
        text(canvas, host.text(R.string.tetris_rank_footer), x + w / 2f, y + h - 22,
                14, 0x7f91a9c9, regular, Paint.Align.CENTER);
    }

    private void resultStat(Canvas canvas, float x, float y, String label, String value,
            int color) {
        text(canvas, label, x, y, 14, MUTED, bold, Paint.Align.LEFT);
        text(canvas, value, x, y + 44, 31, color, condensed, Paint.Align.LEFT);
    }

    private void drawRanking(Canvas canvas, float x, float y, float w, float alpha) {
        List<Entry> ranking = host.ranking();
        if (ranking.isEmpty()) {
            text(canvas, host.text(R.string.tetris_ranking_empty), x + w / 2, y + 100,
                    18, MUTED, regular, Paint.Align.CENTER);
            return;
        }
        float[] columns = {x + 50, x + 210, x + 514, x + 660, x + 820, x + w - 18};
        String[] headers = {
                host.text(R.string.tetris_rank_header),
                host.text(R.string.tetris_rank_score_header),
                host.text(R.string.tetris_rank_lines_header),
                host.text(R.string.tetris_rank_level_header),
                host.text(R.string.tetris_rank_time_header)
        };
        Paint.Align[] align = {Paint.Align.CENTER, Paint.Align.RIGHT, Paint.Align.LEFT,
                Paint.Align.LEFT, Paint.Align.RIGHT};
        for (int i = 0; i < headers.length; i++) {
            text(canvas, headers[i], columns[i], y + 22, 13, 0x7f8299ba, bold, align[i]);
        }
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x2b5f7fb0);
        canvas.drawLine(x + 10, y + 34, x + w - 10, y + 34, stroke);

        Entry current = host.currentEntry();
        int currentRank = host.currentRank();
        int shown = Math.min(10, ranking.size());
        float rowHeight = 31f;
        float rowY = y + 46;
        for (int i = 0; i < shown; i++) {
            Entry entry = ranking.get(i);
            boolean highlight = current != null && same(entry, current);
            drawRankRow(canvas, x, rowY + i * rowHeight, w, i + 1, entry, highlight);
        }
        if (current != null && currentRank > 10) {
            float moreY = rowY + shown * rowHeight + 6;
            text(canvas, "· · ·", x + w / 2, moreY + 10, 16, 0x6685a0c4, bold,
                    Paint.Align.CENTER);
            drawRankRow(canvas, x, moreY + 20, w, currentRank, current, true);
        }
    }

    private void drawRankRow(Canvas canvas, float x, float y, float w, int rank,
            Entry entry, boolean highlight) {
        float h = 30f;
        if (highlight) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x38ffd66b);
            rect.set(x + 4, y, x + w - 4, y + h);
            canvas.drawRoundRect(rect, 8, 8, paint);
            paint.setColor(GOLD);
            rect.set(x + 4, y + 2, x + 9, y + h - 2);
            canvas.drawRoundRect(rect, 3, 3, paint);
        }
        int ink = highlight ? GOLD : TEXT;
        int soft = highlight ? 0xffffe8a8 : 0xffa1b4d2;
        text(canvas, String.valueOf(rank), x + 50, y + 22, 16, ink, condensed,
                Paint.Align.CENTER);
        text(canvas, formatScore(entry.score), x + 210, y + 22, 17, ink, condensed,
                Paint.Align.RIGHT);
        text(canvas, String.valueOf(entry.lines), x + 514, y + 22, 15, soft, condensed,
                Paint.Align.LEFT);
        text(canvas, String.valueOf(entry.level), x + 660, y + 22, 15, soft, condensed,
                Paint.Align.LEFT);
        text(canvas, timeText(entry.seconds), x + 820, y + 22, 15, soft, condensed,
                Paint.Align.RIGHT);
        if (highlight) {
            pill(canvas, x + 880, y + 4, 78, 22, host.text(R.string.tetris_this_run),
                    GOLD, 0xff191229, 12);
        }
    }

    private void drawResultActions(Canvas canvas, float x, float y, float w) {
        List<Entry> ranking = host.ranking();
        int count = ranking.isEmpty() ? 2 : 3;
        String[] labels = {
                host.text(R.string.tetris_replay),
                host.text(R.string.tetris_lobby),
                host.text(R.string.tetris_clear_scores)
        };
        float buttonW = count == 3 ? 300 : 330;
        float gap = 24;
        float total = count * buttonW + (count - 1) * gap;
        float start = x + (w - total) / 2f;
        for (int i = 0; i < count; i++) {
            boolean selected = host.selectedAction() == i;
            float bx = start + i * (buttonW + gap);
            paint.setShader(selected ? goldShade : null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(selected ? GOLD : 0x301a2b4d);
            rect.set(bx, y, bx + buttonW, y + 56);
            canvas.drawRoundRect(rect, 14, 14, paint);
            paint.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(selected ? 2.4f : 1.2f);
            stroke.setColor(selected ? GOLD : 0x55708fb8);
            canvas.drawRoundRect(rect, 14, 14, stroke);
            text(canvas, labels[i], bx + buttonW / 2, y + 36, 19,
                    selected ? 0xff17112a : 0xffc2d2ea, bold, Paint.Align.CENTER);
        }
    }

    private void drawClearConfirm(Canvas canvas, float alpha) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff03060e, Math.round(160 * alpha)));
        canvas.drawRect(0, 0, W, H, paint);
        float x = 610, y = 342, w = 700, h = 388;
        paint.setColor(withAlpha(0xff0c1730, Math.round(252 * alpha)));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 22, 22, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f);
        stroke.setColor(withAlpha(GOLD, Math.round(150 * alpha)));
        canvas.drawRoundRect(rect, 22, 22, stroke);
        text(canvas, host.text(R.string.tetris_clear_title), x + 38, y + 64, 30, TEXT,
                bold, Paint.Align.LEFT);
        String body = host.text(R.string.tetris_clear_body);
        text(canvas, body, x + 38, y + 108, 17, MUTED, regular, Paint.Align.LEFT);
        text(canvas, host.text(R.string.tetris_clear_hint), x + 38, y + 140, 14,
                0x7f91a9c9, regular, Paint.Align.LEFT);

        String[] labels = {host.text(R.string.tetris_clear_cancel),
                host.text(R.string.tetris_clear_yes)};
        float bw = 270, gap = 30;
        float start = x + (w - (bw * 2 + gap)) / 2f;
        for (int i = 0; i < 2; i++) {
            boolean selected = host.clearChoice() == i;
            float bx = start + i * (bw + gap);
            float by = y + h - 104;
            paint.setShader(selected ? goldShade : null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(selected ? GOLD : 0x30223c66);
            rect.set(bx, by, bx + bw, by + 58);
            canvas.drawRoundRect(rect, 14, 14, paint);
            paint.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.5f);
            stroke.setColor(selected ? GOLD : 0x55708fb8);
            canvas.drawRoundRect(rect, 14, 14, stroke);
            text(canvas, labels[i], bx + bw / 2, by + 37, 19,
                    selected ? 0xff17112a : 0xffc2d2ea, bold, Paint.Align.CENTER);
        }
    }

    // --- particles / callouts ---------------------------------------------

    private void drawParticles(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (Particle particle : particles) {
            float life = Math.max(0, particle.life / particle.maxLife);
            paint.setColor(withAlpha(particle.color, Math.round(235 * life)));
            canvas.drawCircle(particle.x, particle.y,
                    particle.size * (.4f + .6f * life), paint);
        }
    }

    private void drawTrails(Canvas canvas) {
        for (DropTrail trail : trails) {
            float life = Math.max(0, trail.life / trail.maxLife);
            paint.setShader(new LinearGradient(0, trail.top, 0, trail.bottom,
                    new int[]{0x00ffffff, withAlpha(trail.color, Math.round(125 * life)),
                            withAlpha(trail.color, 0)},
                    new float[]{0f, .65f, 1f}, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRect(trail.x - 15, trail.top, trail.x + 15, trail.bottom, paint);
            paint.setShader(null);
        }
    }

    private void drawWaves(Canvas canvas) {
        stroke.setStyle(Paint.Style.STROKE);
        for (Shockwave wave : waves) {
            float life = Math.max(0, wave.life / wave.maxLife);
            stroke.setStrokeWidth(2f + 3f * life);
            stroke.setColor(withAlpha(wave.color, Math.round(150 * life)));
            canvas.drawCircle(wave.x, wave.y, wave.radius, stroke);
        }
    }

    private void drawCallouts(Canvas canvas) {
        for (int i = 0; i < callouts.size(); i++) {
            Callout callout = callouts.get(i);
            float p = 1f - Math.max(0, callout.life / callout.maxLife);
            float y = 520 - p * 34 + i * 84;
            float alpha = Math.min(1f, (1f - p) * 3f) * Math.min(1f, p * 8f);
            textPaint.setTypeface(black);
            textPaint.setTextSize(48);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(withAlpha(callout.color, Math.round(230 * alpha)));
            textPaint.setStyle(Paint.Style.STROKE);
            textPaint.setStrokeWidth(7f);
            canvas.drawText(callout.title, 960, y, textPaint);
            textPaint.setStyle(Paint.Style.FILL);
            textPaint.setShader(null);
            canvas.drawText(callout.title, 960, y, textPaint);
            textPaint.setTypeface(regular);
            textPaint.setTextSize(17);
            textPaint.setColor(withAlpha(TEXT, Math.round(210 * alpha)));
            canvas.drawText(callout.sub, 960, y + 31, textPaint);
        }
    }

    // --- background --------------------------------------------------------

    private void ensureBackdrop(int width, int height) {
        if (backdrop != null && backdropWidth == width && backdropHeight == height) return;
        if (backdropFailed) return;
        releaseBackdrop();
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            float scale = Math.min(width / (float) W, height / (float) H);
            float ox = (width - W * scale) / 2f;
            float oy = (height - H * scale) / 2f;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);
            drawBackdropDesign(canvas);
            canvas.restore();
            backdrop = bitmap;
            backdropWidth = width;
            backdropHeight = height;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            backdropFailed = true;
        }
    }

    private void drawBackdropDesign(Canvas canvas) {
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(0, 0, W, H,
                new int[]{0xff050817, 0xff0b1332, 0xff171039, 0xff040713},
                new float[]{0f, .42f, .75f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H, bg);
        bg.setShader(new RadialGradient(260, 300, 760,
                new int[]{0x405b2aff, 0x1d4726b8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(260, 300, 760, bg);
        bg.setShader(new RadialGradient(1710, 820, 700,
                new int[]{0x2e1ce0c0, 0x1220a6b8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(1710, 820, 700, bg);
        bg.setShader(new RadialGradient(1040, 110, 620,
                new int[]{0x263b6dff, 0x0d2b47b8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(1040, 110, 620, bg);

        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(1f);
        grid.setColor(0x175d8cff);
        for (int x = -200; x < W + 200; x += 96) {
            canvas.drawLine(x, 0, x + 320, H, grid);
        }
        for (int y = 0; y < H; y += 96) {
            canvas.drawLine(0, y, W, y, grid);
        }
        Paint horizon = new Paint(Paint.ANTI_ALIAS_FLAG);
        horizon.setShader(new LinearGradient(0, 600, 0, 1080,
                new int[]{0x00000000, 0x2616b5d8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 600, W, 1080, horizon);

        Random stars = new Random(0x5f13a7L);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 150; i++) {
            float x = stars.nextFloat() * W;
            float y = stars.nextFloat() * H;
            int alpha = 22 + stars.nextInt(90);
            dot.setColor((alpha << 24) | 0x00d8f8ff);
            canvas.drawCircle(x, y, .6f + stars.nextFloat() * 1.6f, dot);
        }
        Paint vig = new Paint(Paint.ANTI_ALIAS_FLAG);
        vig.setShader(vignette);
        canvas.drawRect(0, 0, W, H, vig);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(2f);
        glow.setColor(0x2876dcff);
        canvas.drawRoundRect(new RectF(26, 26, W - 26, H - 26), 28, 28, glow);
    }

    private void drawDynamicBackdrop(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 46; i++) {
            float speed = 7f + (i % 5) * 3.2f;
            float x = (i * 137.53f + clock * speed) % W;
            float y = (i * 83.17f + clock * (3.4f + (i % 3))) % H;
            int alpha = 18 + (i % 4) * 12;
            paint.setColor(withAlpha(i % 7 == 0 ? GOLD : MINT, alpha));
            canvas.drawCircle(x, y, .8f + (i % 3) * .55f, paint);
        }
        float scanY = (clock * 26f) % (H + 300) - 150;
        paint.setShader(new LinearGradient(0, scanY, 0, scanY + 180,
                new int[]{0x00000000, 0x0c42d9ff, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, scanY, W, scanY + 180, paint);
        paint.setShader(null);
    }

    // --- small helpers -----------------------------------------------------

    private void panel(Canvas canvas, float x, float y, float w, float h, int accent) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(PANEL);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 18, 18, paint);
        paint.setColor(0x12000000);
        rect.set(x + 4, y + 4, x + w - 4, y + h - 4);
        canvas.drawRoundRect(rect, 15, 15, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(BORDER);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 18, 18, stroke);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(accent, 150));
        rect.set(x + 18, y + 1, x + w - 18, y + 4);
        canvas.drawRoundRect(rect, 2, 2, paint);
    }

    private void pill(Canvas canvas, float x, float y, float w, float h, String label,
            int fill, int ink, float size) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);
        text(canvas, label, x + w / 2, y + h * .67f, size, ink, bold, Paint.Align.CENTER);
    }

    private void text(Canvas canvas, String value, float x, float y, float size,
            int color, Typeface typeface, Paint.Align align) {
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(align);
        textPaint.setColor(color);
        canvas.drawText(value, x, y, textPaint);
    }

    private void neonText(Canvas canvas, String value, float x, float y, float size,
            Shader shade, Paint.Align align) {
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeWidth(10f);
        textPaint.setTypeface(black);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(align);
        textPaint.setColor(0x333bd9ff);
        canvas.drawText(value, x, y, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(0xffffffff);
        textPaint.setShader(shade);
        canvas.drawText(value, x, y, textPaint);
        textPaint.setShader(null);
    }

    private void drawSpacedText(Canvas canvas, String value, float cx, float y, float size,
            int color) {
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(condensed);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(color);
        float spacing = 9f;
        float width = 0;
        for (int i = 0; i < value.length(); i++) {
            width += textPaint.measureText(value.substring(i, i + 1));
            if (i < value.length() - 1) width += spacing;
        }
        float x = cx - width / 2;
        for (int i = 0; i < value.length(); i++) {
            String ch = value.substring(i, i + 1);
            canvas.drawText(ch, x, y, textPaint);
            x += textPaint.measureText(ch) + spacing;
        }
    }

    private float measure(String value, float size, Typeface typeface) {
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(size);
        return textPaint.measureText(value);
    }

    private String formatScore(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private String timeText(int seconds) {
        int safe = Math.max(0, seconds);
        return host.text(R.string.tetris_seconds, safe / 60, safe % 60);
    }

    private int seconds() {
        return Math.max(0, Math.round(board.elapsed()));
    }

    private static boolean same(Entry a, Entry b) {
        if (a == b) return true;
        return a.runId != null && a.runId.equals(b.runId);
    }

    private static float clamp(float value, float low, float high) {
        return value < low ? low : Math.min(value, high);
    }

    private static int blend(int a, int b, float amount) {
        float t = clamp(amount, 0, 1);
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        return Color.rgb(Math.round(ar + (br - ar) * t), Math.round(ag + (bg - ag) * t),
                Math.round(ab + (bb - ab) * t));
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00ffffff);
    }

    private static final class Particle {
        float x, y, vx, vy, life, maxLife, size, gravity, drag;
        int color;

        Particle(float x, float y, float vx, float vy, float life, float size,
                int color, float gravity, float drag) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.life = life;
            this.maxLife = life;
            this.size = size;
            this.color = color;
            this.gravity = gravity;
            this.drag = drag;
        }
    }

    private static final class Callout {
        final String title, sub;
        final int color;
        final float maxLife;
        float life;

        Callout(String title, String sub, int color, float life, float maxLife) {
            this.title = title;
            this.sub = sub;
            this.color = color;
            this.life = life;
            this.maxLife = maxLife;
        }
    }

    private static final class Shockwave {
        final float x, y, maxLife, speed;
        final int color;
        float radius, life;

        Shockwave(float x, float y, int color, float radius, float life, float speed) {
            this.x = x;
            this.y = y;
            this.color = color;
            this.radius = radius;
            this.life = life;
            this.maxLife = life;
            this.speed = speed;
        }
    }

    private static final class DropTrail {
        final float x, top, bottom, maxLife;
        final int color;
        float life;

        DropTrail(float x, float top, float bottom, int color, float life) {
            this.x = x;
            this.top = top;
            this.bottom = bottom;
            this.color = color;
            this.life = life;
            this.maxLife = life;
        }
    }
}
