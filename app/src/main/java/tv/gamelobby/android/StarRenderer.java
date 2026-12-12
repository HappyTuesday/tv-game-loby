package tv.gamelobby.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.List;
import java.util.Random;

import tv.gamelobby.android.StarScores.Entry;
import tv.gamelobby.android.StarWorld.Enemy;
import tv.gamelobby.android.StarWorld.Floater;
import tv.gamelobby.android.StarWorld.Particle;
import tv.gamelobby.android.StarWorld.Pickup;
import tv.gamelobby.android.StarWorld.Ring;
import tv.gamelobby.android.StarWorld.Shot;

/** All vector drawing for the star-fighter game, rasterized directly at buffer resolution. */
final class StarRenderer {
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
    }

    private static final int W = 1920, H = 1080;
    private static final int INK = 0xff071224;
    private static final int NAVY = 0xff0b1730;
    private static final int MINT = 0xff7cf6ff;
    private static final int MINT_DEEP = 0xff25b6ce;
    private static final int GOLD = 0xffffd463;
    private static final int CORAL = 0xffff6d5b;
    private static final int AMBER = 0xffffb45e;
    private static final int TEXT = 0xffeef8ff;
    private static final int MUTED = 0xff8fa9c9;
    private static final float[] TITLE_CONTROL_X = {485, 1435, 485, 1435};
    private static final float[] TITLE_CONTROL_Y = {620, 620, 686, 686};
    private static final int[] TITLE_CONTROL_LABELS = {
            R.string.star_control_move, R.string.star_control_fire,
            R.string.star_control_bomb, R.string.star_control_pause
    };

    private final Context context;
    private final Host host;
    private final StarWorld world;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Typeface regular, bold, condensed;
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Path flame = new Path();

    private final Path playerHull = new Path();
    private final Path playerWing = new Path();
    private final Path playerWingLine = new Path();
    private final Path playerCanopy = new Path();
    private final Path playerTail = new Path();
    private final Path scout = new Path();
    private final Path scoutLine = new Path();
    private final Path dart = new Path();
    private final Path gunner = new Path();
    private final Path heavy = new Path();
    private final Path boss = new Path();
    private final Path bossWing = new Path();

    private final Shader background;
    private final Shader nebulaA, nebulaB, nebulaC;
    private final Shader planetGlow, planetBody;
    private final Shader vignette;
    private final Shader titleGold;
    private final Shader hudShade;
    private final Shader panelShade;
    private final Shader playerBodyShader;
    private final Shader playerWingShader;
    private final Shader bossBodyShader;
    private final Shader heroGlow;
    private final Shader titleShade;

    private final Star[] stars = new Star[240];
    private Bitmap backdrop;
    private int backdropWidth, backdropHeight;
    private boolean backdropFailed;
    private float clock;
    private float displayScore;
    private int shownScore = -1;
    private String scoreText = "0";
    private String bestText = "";
    private int bestShown = -1;

    StarRenderer(Context context, Host host, StarWorld world) {
        this.context = context;
        this.host = host;
        this.world = world;
        regular = Typeface.create("sans-serif", Typeface.NORMAL);
        bold = Typeface.create("sans-serif", Typeface.BOLD);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        background = new LinearGradient(0, 0, 0, H,
                new int[]{0xff030817, 0xff08142d, 0xff10213d, 0xff050b1c},
                new float[]{0f, .42f, .78f, 1f}, Shader.TileMode.CLAMP);
        nebulaA = new RadialGradient(0, 0, 760,
                new int[]{0x383b7dff, 0x1b5368ff, 0x003a4f9e}, null, Shader.TileMode.CLAMP);
        nebulaB = new RadialGradient(0, 0, 600,
                new int[]{0x2e5f35c8, 0x155d39c5, 0x002d1b66}, null, Shader.TileMode.CLAMP);
        nebulaC = new RadialGradient(0, 0, 540,
                new int[]{0x2445e6d1, 0x1030a9ac, 0x000c505a}, null, Shader.TileMode.CLAMP);
        planetGlow = new RadialGradient(0, 0, 260,
                new int[]{0x6678d8ff, 0x2b5fa8e8, 0x00385d9e}, null, Shader.TileMode.CLAMP);
        planetBody = new RadialGradient(-58, -72, 230,
                new int[]{0xff9dcbd6, 0xff477d91, 0xff1c3e5d, 0xff0a1a33},
                new float[]{0f, .38f, .72f, 1f}, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(W / 2f, H / 2f, 420,
                new int[]{0x00040a17, 0x00040a17, 0x8a02060f, 0xd602050c},
                new float[]{0f, .58f, .88f, 1f}, Shader.TileMode.CLAMP);
        titleGold = new LinearGradient(0, 190, 0, 370,
                new int[]{0xfffff4cc, 0xffffd463, 0xffffa942, 0xffffe7a6},
                null, Shader.TileMode.CLAMP);
        hudShade = new LinearGradient(0, 0, 0, 240,
                new int[]{0xa8030a17, 0x5c030a17, 0x00030a17}, null, Shader.TileMode.CLAMP);
        panelShade = new LinearGradient(0, 0, 0, 920,
                new int[]{0xf20d1b34, 0xf20a152a, 0xf2071123}, null, Shader.TileMode.CLAMP);
        playerBodyShader = new LinearGradient(-14, 0, 14, 0,
                new int[]{0xffa8d4e8, 0xfff5fcff, 0xffc7e9f5, 0xff6797b6},
                null, Shader.TileMode.CLAMP);
        playerWingShader = new LinearGradient(-48, 0, 48, 0,
                new int[]{0xff2d8ca7, 0xff9befff, 0xff5dbbd2, 0xff1b5977},
                null, Shader.TileMode.CLAMP);
        bossBodyShader = new LinearGradient(-140, 0, 140, 0,
                new int[]{0xff6b203a, 0xffb4404f, 0xffe56a4c, 0xff7e263c},
                null, Shader.TileMode.CLAMP);
        heroGlow = new RadialGradient(0, 0, 230,
                new int[]{0x665ff3ff, 0x2250d5f5, 0x001a6b91}, null, Shader.TileMode.CLAMP);
        titleShade = new LinearGradient(0, 0, 0, 640,
                new int[]{0x00040b1c, 0xaa040b1c, 0x00040b1c}, null, Shader.TileMode.CLAMP);

        buildPlayer();
        buildEnemies();
        Random random = new Random(0x5f13a7L);
        for (int i = 0; i < stars.length; i++) {
            Star star = new Star();
            star.x = random.nextFloat() * W;
            star.y = random.nextFloat() * H;
            star.layer = i < 120 ? 0 : i < 195 ? 1 : 2;
            star.size = star.layer == 0 ? .6f + random.nextFloat() * .8f
                    : star.layer == 1 ? .9f + random.nextFloat() * 1.1f
                    : 1.3f + random.nextFloat() * 1.3f;
            star.speed = star.layer == 0 ? 22 + random.nextFloat() * 25
                    : star.layer == 1 ? 58 + random.nextFloat() * 44
                    : 135 + random.nextFloat() * 105;
            star.phase = random.nextFloat() * 6.283f;
            star.tint = random.nextInt(5) == 0 ? 0xffb9d9ff : 0xfffff5df;
            stars[i] = star;
        }
    }

    private void buildPlayer() {
        playerHull.moveTo(0, -50);
        playerHull.lineTo(5, -28);
        playerHull.lineTo(8, -2);
        playerHull.lineTo(13, 18);
        playerHull.lineTo(8, 27);
        playerHull.lineTo(8, 40);
        playerHull.lineTo(3, 44);
        playerHull.lineTo(-3, 44);
        playerHull.lineTo(-8, 40);
        playerHull.lineTo(-8, 27);
        playerHull.lineTo(-13, 18);
        playerHull.lineTo(-8, -2);
        playerHull.lineTo(-5, -28);
        playerHull.close();
        playerWing.moveTo(-7, -1);
        playerWing.lineTo(-48, 20);
        playerWing.lineTo(-45, 30);
        playerWing.lineTo(-10, 26);
        playerWing.lineTo(-9, 7);
        playerWing.close();
        playerWing.moveTo(7, -1);
        playerWing.lineTo(48, 20);
        playerWing.lineTo(45, 30);
        playerWing.lineTo(10, 26);
        playerWing.lineTo(9, 7);
        playerWing.close();
        playerWingLine.moveTo(-8, 3);
        playerWingLine.lineTo(-42, 22);
        playerWingLine.moveTo(8, 3);
        playerWingLine.lineTo(42, 22);
        playerCanopy.moveTo(0, -31);
        playerCanopy.cubicTo(5, -25, 7, -15, 0, -6);
        playerCanopy.cubicTo(-7, -15, -5, -25, 0, -31);
        playerCanopy.close();
        playerTail.moveTo(-13, 22);
        playerTail.lineTo(-18, 40);
        playerTail.lineTo(-9, 36);
        playerTail.lineTo(-5, 27);
        playerTail.close();
        playerTail.moveTo(13, 22);
        playerTail.lineTo(18, 40);
        playerTail.lineTo(9, 36);
        playerTail.lineTo(5, 27);
        playerTail.close();
    }

    private void buildEnemies() {
        scout.moveTo(0, 43);
        scout.lineTo(12, 18);
        scout.lineTo(43, 5);
        scout.lineTo(32, -12);
        scout.lineTo(12, -7);
        scout.lineTo(9, -33);
        scout.lineTo(-9, -33);
        scout.lineTo(-12, -7);
        scout.lineTo(-32, -12);
        scout.lineTo(-43, 5);
        scout.lineTo(-12, 18);
        scout.close();
        scoutLine.moveTo(-35, 5);
        scoutLine.lineTo(-13, 6);
        scoutLine.moveTo(35, 5);
        scoutLine.lineTo(13, 6);
        dart.moveTo(0, 52);
        dart.lineTo(9, 18);
        dart.lineTo(27, -17);
        dart.lineTo(8, -8);
        dart.lineTo(6, -36);
        dart.lineTo(-6, -36);
        dart.lineTo(-8, -8);
        dart.lineTo(-27, -17);
        dart.lineTo(-9, 18);
        dart.close();
        gunner.moveTo(0, 44);
        gunner.lineTo(15, 21);
        gunner.lineTo(41, 15);
        gunner.lineTo(50, -3);
        gunner.lineTo(28, -15);
        gunner.lineTo(12, -10);
        gunner.lineTo(9, -35);
        gunner.lineTo(-9, -35);
        gunner.lineTo(-12, -10);
        gunner.lineTo(-28, -15);
        gunner.lineTo(-50, -3);
        gunner.lineTo(-41, 15);
        gunner.lineTo(-15, 21);
        gunner.close();
        heavy.moveTo(0, 58);
        heavy.lineTo(18, 30);
        heavy.lineTo(55, 23);
        heavy.lineTo(72, 4);
        heavy.lineTo(45, -15);
        heavy.lineTo(17, -10);
        heavy.lineTo(12, -42);
        heavy.lineTo(-12, -42);
        heavy.lineTo(-17, -10);
        heavy.lineTo(-45, -15);
        heavy.lineTo(-72, 4);
        heavy.lineTo(-55, 23);
        heavy.lineTo(-18, 30);
        heavy.close();
        boss.moveTo(0, 112);
        boss.lineTo(36, 60);
        boss.lineTo(92, 46);
        boss.lineTo(142, 8);
        boss.lineTo(130, -52);
        boss.lineTo(70, -75);
        boss.lineTo(34, -42);
        boss.lineTo(0, -96);
        boss.lineTo(-34, -42);
        boss.lineTo(-70, -75);
        boss.lineTo(-130, -52);
        boss.lineTo(-142, 8);
        boss.lineTo(-92, 46);
        boss.lineTo(-36, 60);
        boss.close();
        bossWing.moveTo(-140, 5);
        bossWing.lineTo(-75, 34);
        bossWing.lineTo(-55, 12);
        bossWing.lineTo(-100, -18);
        bossWing.close();
        bossWing.moveTo(140, 5);
        bossWing.lineTo(75, 34);
        bossWing.lineTo(55, 12);
        bossWing.lineTo(100, -18);
        bossWing.close();
    }

    void update(float dt) {
        clock += dt;
        for (Star star : stars) {
            star.y += star.speed * dt * (world.mode == StarWorld.Mode.PLAYING ? 1.35f : 1f);
            if (star.y > H + 8) {
                star.y = -8;
                star.x = (star.x * 1.618f + 173f) % W;
            }
        }
        displayScore += (world.score - displayScore) * Math.min(1f, dt * 9f);
        if (Math.abs(displayScore - world.score) < 1f) displayScore = world.score;
        int shown = Math.round(displayScore);
        if (shown != shownScore) {
            shownScore = shown;
            scoreText = StarWorld.formatScore(shown);
        }
        List<Entry> ranking = host.ranking();
        if (ranking.isEmpty()) {
            bestShown = -1;
            bestText = "";
        } else {
            int best = ranking.get(0).score;
            if (best != bestShown) {
                bestShown = best;
                bestText = StarWorld.formatScore(best);
            }
        }
    }

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        ensureBackdrop(width, height);
        if (backdrop != null) {
            canvas.drawBitmap(backdrop, 0, 0, null);
        } else {
            canvas.drawColor(0xff02050d);
        }
        float scale = Math.min(width / (float) W, height / (float) H);
        float ox = (width - W * scale) / 2f;
        float oy = (height - H * scale) / 2f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);
        if (backdrop == null) drawStaticBackground(canvas);
        drawStars(canvas);
        if (world.mode == StarWorld.Mode.TITLE) {
            drawTitleScene(canvas);
        } else {
            drawGame(canvas);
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

    private void ensureBackdrop(int width, int height) {
        if (backdrop != null && backdropWidth == width && backdropHeight == height) return;
        if (backdropFailed) return;
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xff02050d);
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

    private void drawStaticBackground(Canvas c) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(background);
        c.drawRect(0, 0, W, H, paint);
        paint.setShader(null);

        c.save();
        c.translate(330, 260);
        paint.setShader(nebulaA);
        c.drawCircle(0, 0, 760, paint);
        c.restore();
        c.save();
        c.translate(1580, 760);
        paint.setShader(nebulaB);
        c.drawCircle(0, 0, 600, paint);
        c.restore();
        c.save();
        c.translate(1080, 280);
        paint.setShader(nebulaC);
        c.drawCircle(0, 0, 540, paint);
        c.restore();
        paint.setShader(null);

        drawPlanet(c);
        // Vignette is baked into the backdrop. Gameplay stays crisp above it while the
        // expensive full-screen radial fill is paid only once.
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(vignette);
        c.drawRect(0, 0, W, H, paint);
        paint.setShader(null);
    }

    private void drawStars(Canvas c) {
        for (Star star : stars) {
            float twinkle = .55f + .45f * (float) Math.sin(star.phase + clock * (1.1f + star.layer * .6f));
            int alpha = (int) ((star.layer == 2 ? 165 : star.layer == 1 ? 118 : 82) * twinkle);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(star.tint);
            paint.setAlpha(alpha);
            float size = star.size * (star.layer == 2 ? 1.05f : 1f);
            c.drawCircle(star.x, star.y, size, paint);
            if (star.layer == 2) {
                paint.setAlpha((int) (alpha * .14f));
                c.drawCircle(star.x, star.y, size * 1.9f, paint);
                if (star.speed > 180) {
                    paint.setStrokeWidth(size * .55f);
                    paint.setColor(star.tint);
                    paint.setAlpha((int) (alpha * .26f));
                    c.drawLine(star.x, star.y - star.speed * .035f, star.x, star.y, paint);
                }
            }
        }
        paint.setAlpha(255);
        drawShootingStar(c, 1660, 150, 310, 0.0f);
        drawShootingStar(c, 420, 760, 250, .46f);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawPlanet(Canvas c) {
        c.save();
        c.translate(1575, 172);
        c.rotate(-16);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(planetGlow);
        c.drawCircle(0, 0, 260, paint);
        paint.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.2f);
        stroke.setColor(0x5578b9df);
        c.drawOval(-228, -49, 228, 49, stroke);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x2e9acbea);
        c.drawOval(-270, -67, 270, 67, stroke);
        paint.setShader(planetBody);
        c.drawCircle(0, 0, 148, paint);
        paint.setShader(null);
        // A soft terminator and a thin atmosphere rim keep the planet from looking flat.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.2f);
        paint.setColor(0x447be4ff);
        c.drawCircle(0, 0, 149, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x70030b1a);
        c.drawCircle(39, 34, 136, paint);
        c.restore();
    }

    private void drawShootingStar(Canvas c, float x, float y, float length, float offset) {
        float phase = (clock * .055f + offset) % 1f;
        if (phase > .18f) return;
        float p = phase / .18f;
        float alpha = (float) Math.sin(p * Math.PI) * .48f;
        int color = 0xffdff7ff;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.8f);
        paint.setColor(color);
        paint.setAlpha((int) (alpha * 255));
        c.drawLine(x, y, x - length * .38f, y + length * .24f, paint);
        paint.setStrokeWidth(.8f);
        c.drawLine(x - length * .38f, y + length * .24f,
                x - length, y + length * .62f, paint);
    }

    private void drawGame(Canvas c) {
        float shake = world.shake;
        c.save();
        if (shake > .1f) {
            c.translate((float) Math.sin(clock * 91.3f) * shake * .55f,
                    (float) Math.cos(clock * 77.7f) * shake * .45f);
        }
        drawPickups(c);
        drawEnemies(c);
        drawShots(c);
        if (world.mode == StarWorld.Mode.PLAYING) drawPlayer(c, world.playerX, world.playerY, 1f, false);
        drawEffects(c);
        drawFloaters(c);
        c.restore();

        if (world.mode == StarWorld.Mode.PLAYING) {
            drawHud(c);
            drawBanners(c);
        } else if (world.mode == StarWorld.Mode.OVER) {
            drawGameOver(c);
        }
    }

    private void drawTitleScene(Canvas c) {
        // Faint silhouettes drifting through the distance make the title screen feel alive.
        float t = clock;
        drawDistantJet(c, 410, ((t * 33 + 180) % 1200) - 80, 1.25f, .16f, 0);
        drawDistantJet(c, 1520, ((t * 25 + 680) % 1200) - 80, 1.65f, .12f, 1);
        drawDistantJet(c, 1170, ((t * 19 + 1030) % 1200) - 80, .95f, .1f, 2);

        drawTitlePanel(c);
        float bob = (float) Math.sin(t * 1.7f) * 10f;
        c.save();
        c.translate(960, 845 + bob);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(heroGlow);
        c.drawCircle(0, 24, 230, paint);
        paint.setShader(null);
        c.restore();
        drawPlayer(c, 960, 842 + bob, 2.15f, true);
        drawTitleText(c);
    }

    private void drawDistantJet(Canvas c, float x, float y, float scale, float alpha, int type) {
        c.save();
        c.translate(x, y);
        c.scale(scale, scale);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(type == 0 ? 0xff9c463f : type == 1 ? 0xff6e3c65 : 0xff37566d);
        paint.setAlpha((int) (alpha * 255));
        if (type == 2) c.drawPath(gunner, paint);
        else if (type == 1) c.drawPath(dart, paint);
        else c.drawPath(scout, paint);
        c.restore();
    }

    private void drawTitlePanel(Canvas c) {
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x38020a16);
        c.drawRect(0, 0, W, H, paint);
        paint.setShader(titleShade);
        c.drawRect(0, 80, W, 650, paint);
        paint.setShader(null);
    }

    private void drawTitleText(Canvas c) {
        paint.setAlpha(255);
        drawSpaced(c, "STAR FIGHTER", 960, 166, 21, 7.2f, 0xff80dcea);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(bold);
        paint.setTextSize(126);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setShader(titleGold);
        paint.setColor(0xffffffff);
        c.drawText(host.text(R.string.star_title), 960, 300, paint);
        paint.setShader(null);
        paint.setTextSize(22);
        paint.setTypeface(regular);
        paint.setColor(0xffd7e7fb);
        paint.setTextAlign(Paint.Align.CENTER);
        c.drawText(host.text(R.string.star_subtitle), 960, 354, paint);

        String best = bestText.isEmpty() ? host.text(R.string.star_no_record) : bestText;
        drawChip(c, 960, 420, 360, 48, 0x44122543, 0x665d82a8,
                host.text(R.string.star_best) + "  " + best, 18, MUTED);

        float pulse = .78f + .22f * (float) Math.sin(clock * 4f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xcc0a1a32);
        c.drawRoundRect(700, 485, 1220, 553, 20, 20, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(0x99ffd463);
        paint.setAlpha((int) (pulse * 153));
        c.drawRoundRect(700, 485, 1220, 553, 20, 20, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        drawCentered(c, host.text(R.string.star_press_start), 960, 519, 23, GOLD, bold);

        drawTitleControls(c);
    }

    private void drawTitleControls(Canvas c) {
        for (int i = 0; i < TITLE_CONTROL_LABELS.length; i++) {
            drawChip(c, TITLE_CONTROL_X[i], TITLE_CONTROL_Y[i], 610, 48, 0x6610223c, 0x33597ba1,
                    host.text(TITLE_CONTROL_LABELS[i]), 17, 0xffbfd8f5);
        }
        drawCentered(c, host.text(R.string.star_hint), 960, 1005, 15, 0xff7892b3, regular);
    }

    private void drawPlayer(Canvas c, float x, float y, float size, boolean title) {
        boolean blink = !title && world.invulnerable > 0 && ((int) (clock * 15f) & 1) == 0;
        if (blink) return;
        c.save();
        c.translate(x, y);
        float tilt = title ? (float) Math.sin(clock * .75f) * 5.5f : world.tilt * 9f;
        c.rotate(tilt);
        c.scale(size, size);

        // Engine flare is drawn first so it sits behind the airframe.
        float flicker = 1f + .26f * (float) Math.sin(clock * 31f)
                + .12f * (float) Math.sin(clock * 53f);
        flame.reset();
        flame.moveTo(-7, 37);
        flame.lineTo(-4.2f, 38 + 24 * flicker);
        flame.lineTo(-1.4f, 37);
        flame.lineTo(0, 41 + 34 * flicker);
        flame.lineTo(1.4f, 37);
        flame.lineTo(4.2f, 38 + 24 * flicker);
        flame.lineTo(7, 37);
        flame.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff3bdcff);
        paint.setAlpha(145);
        c.drawPath(flame, paint);
        paint.setColor(0xfffff6c9);
        paint.setAlpha(220);
        c.save();
        c.scale(.48f, .74f);
        c.drawPath(flame, paint);
        c.restore();
        paint.setAlpha(255);
        paint.setColor(0x6658e7ff);
        c.drawCircle(-11, 28, 12, paint);
        c.drawCircle(11, 28, 12, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(INK);
        c.drawPath(playerWing, paint);
        c.drawPath(playerTail, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2.2f);
        paint.setColor(0xff0b203a);
        c.drawPath(playerWing, paint);
        c.drawPath(playerTail, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(playerWingShader);
        c.drawPath(playerWing, paint);
        paint.setShader(playerBodyShader);
        c.drawPath(playerHull, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.4f);
        paint.setColor(0xffffffff);
        paint.setAlpha(150);
        c.drawPath(playerWingLine, paint);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff2b9bc4);
        c.drawPath(playerCanopy, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(0xffbffaff);
        c.drawPath(playerCanopy, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff1a4c73);
        c.drawRoundRect(-4.5f, -24, 4.5f, -12, 3, 3, paint);
        paint.setColor(MINT);
        c.drawRect(-10, 12, 10, 14, paint);
        c.restore();

        if (!title) drawShield(c, x, y, size);
    }

    private void drawShield(Canvas c, float x, float y, float size) {
        if (world.shield <= 0) return;
        c.save();
        c.translate(x, y);
        c.scale(size, size);
        float spin = clock * 22f;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.1f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < world.shield; i++) {
            stroke.setColor(0xff7fffe0);
            stroke.setAlpha(105 + i * 35);
            float start = -104 + spin + i * 120;
            rect.set(-57, -57, 57, 57);
            c.drawArc(rect, start, 68, false, stroke);
        }
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x337fffe0);
        c.drawCircle(0, 0, 57, stroke);
        c.restore();
    }

    private void drawEnemies(Canvas c) {
        for (Enemy enemy : world.enemies) {
            if (!enemy.active || enemy.type == StarWorld.BOSS) continue;
            drawEnemy(c, enemy);
        }
        Enemy boss = world.boss();
        if (boss != null) drawBoss(c, boss);
    }

    private void drawEnemy(Canvas c, Enemy enemy) {
        paint.setAlpha(255);
        c.save();
        c.translate(enemy.x, enemy.y);
        int type = enemy.type;
        float scale = enemy.radius / 43f;
        if (type == StarWorld.DART) scale = enemy.radius / 36f;
        if (type == StarWorld.HEAVY) scale = enemy.radius / 60f;
        c.scale(scale, scale);
        if (type == StarWorld.SCOUT) c.rotate((float) Math.sin(enemy.time * 2.2f + enemy.phase) * 7f);
        else if (type == StarWorld.DART) c.rotate((float) Math.toDegrees(Math.atan2(enemy.vx, -enemy.vy)) * .4f);

        int body = type == StarWorld.SCOUT ? 0xffd94f48 : type == StarWorld.DART ? 0xffc94a8b
                : type == StarWorld.GUNNER ? 0xffc87935 : 0xff9c4134;
        int highlight = type == StarWorld.SCOUT ? 0xffff8b67 : type == StarWorld.DART ? 0xffff7fb4
                : type == StarWorld.GUNNER ? 0xffffc66b : 0xffff9a63;
        Path shape = type == StarWorld.SCOUT ? scout : type == StarWorld.DART ? dart
                : type == StarWorld.GUNNER ? gunner : heavy;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(INK);
        c.drawPath(shape, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(shape, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(body);
        c.drawPath(shape, paint);
        paint.setColor(highlight);
        paint.setAlpha(145);
        if (type == StarWorld.SCOUT) {
            c.drawRect(-23, -2, -9, 6, paint);
            c.drawRect(9, -2, 23, 6, paint);
        } else if (type == StarWorld.DART) {
            c.drawRect(-5, -27, 5, 20, paint);
        } else if (type == StarWorld.GUNNER) {
            c.drawRect(-31, 2, -13, 10, paint);
            c.drawRect(13, 2, 31, 10, paint);
            c.drawCircle(-33, 8, 7, paint);
            c.drawCircle(33, 8, 7, paint);
        } else {
            c.drawRect(-42, -4, -17, 8, paint);
            c.drawRect(17, -4, 42, 8, paint);
            c.drawCircle(-49, 8, 7, paint);
            c.drawCircle(49, 8, 7, paint);
        }
        paint.setAlpha(255);
        // Cockpit and engine glow, pointing toward the top of the screen.
        paint.setColor(0xff341224);
        c.drawOval(-8, 10, 8, 24, paint);
        paint.setColor(0x553dffff);
        c.drawCircle(-10, -31, 9, paint);
        c.drawCircle(10, -31, 9, paint);
        paint.setColor(0x88ffb75e);
        c.drawCircle(-10, -31, 4, paint);
        c.drawCircle(10, -31, 4, paint);
        if (type == StarWorld.SCOUT) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            paint.setColor(0xffffd0a1);
            paint.setAlpha(140);
            c.drawPath(scoutLine, paint);
        }
        paint.setAlpha(255);
        if (enemy.hitFlash > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffffff);
            paint.setAlpha((int) (enemy.hitFlash / .11f * 190));
            c.drawPath(shape, paint);
            paint.setAlpha(255);
        }
        c.restore();
        if (type == StarWorld.HEAVY || type == StarWorld.GUNNER) {
            drawEnemyHealth(c, enemy);
        }
    }

    private void drawEnemyHealth(Canvas c, Enemy enemy) {
        if (enemy.hp >= enemy.maxHp) return;
        float width = enemy.type == StarWorld.HEAVY ? 120 : 74;
        float y = enemy.y + enemy.radius + 18;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xcc071324);
        c.drawRoundRect(enemy.x - width / 2, y, enemy.x + width / 2, y + 5, 2.5f, 2.5f, paint);
        paint.setColor(0xffff9c65);
        c.drawRoundRect(enemy.x - width / 2, y, enemy.x - width / 2
                + width * Math.max(0, enemy.hp) / enemy.maxHp, y + 5, 2.5f, 2.5f, paint);
    }

    private void drawBoss(Canvas c, Enemy bossEnemy) {
        c.save();
        c.translate(bossEnemy.x, bossEnemy.y);
        c.scale(1.02f, 1.02f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff1c0c23);
        c.drawPath(this.boss, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(6f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(this.boss, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(bossBodyShader);
        c.drawPath(this.boss, paint);
        paint.setShader(null);
        paint.setColor(0xff2b0c22);
        c.drawPath(bossWing, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setColor(0xffffc06f);
        paint.setAlpha(170);
        c.drawPath(bossWing, paint);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff50152b);
        c.drawCircle(-67, -22, 20, paint);
        c.drawCircle(67, -22, 20, paint);
        c.drawCircle(-67, -22, 9, paint);
        c.drawCircle(67, -22, 9, paint);
        paint.setColor(0xffffb35e);
        c.drawCircle(-67, -22, 5, paint);
        c.drawCircle(67, -22, 5, paint);
        float pulse = .5f + .5f * (float) Math.sin(clock * 4.6f);
        paint.setColor(0xffffd069);
        paint.setAlpha((int) (130 + pulse * 90));
        c.drawCircle(0, 20, 30 + pulse * 4, paint);
        paint.setColor(0xffffffff);
        c.drawCircle(0, 20, 13, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f);
        paint.setColor(0xffffd8a0);
        paint.setAlpha(150);
        c.drawCircle(0, 20, 42, paint);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x55241b38);
        c.drawOval(-35, 33, 35, 54, paint);
        paint.setColor(0x663c1733);
        c.drawOval(-118, 4, -72, 40, paint);
        c.drawOval(72, 4, 118, 40, paint);
        if (bossEnemy.hitFlash > 0) {
            paint.setColor(0xffffffff);
            paint.setAlpha((int) (bossEnemy.hitFlash / .12f * 170));
            c.drawPath(this.boss, paint);
            paint.setAlpha(255);
        }
        c.restore();
    }

    private void drawPickups(Canvas c) {
        for (Pickup pickup : world.pickups) {
            if (!pickup.active) continue;
            int color = pickup.kind == StarWorld.PICK_POWER ? 0xff6eeaff
                    : pickup.kind == StarWorld.PICK_SHIELD ? 0xff7dffc5 : 0xffffd36a;
            String label = pickup.kind == StarWorld.PICK_POWER ? "P"
                    : pickup.kind == StarWorld.PICK_SHIELD ? "S" : "B";
            float pulse = 1f + .08f * (float) Math.sin(pickup.time * 5f);
            c.save();
            c.translate(pickup.x, pickup.y);
            c.scale(pulse, pulse);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(35);
            c.drawCircle(0, 0, 42, paint);
            paint.setAlpha(55);
            c.drawCircle(0, 0, 30, paint);
            paint.setAlpha(255);
            c.rotate(pickup.time * 42f);
            path.reset();
            path.moveTo(0, -22);
            path.lineTo(19, -11);
            path.lineTo(19, 11);
            path.lineTo(0, 22);
            path.lineTo(-19, 11);
            path.lineTo(-19, -11);
            path.close();
            paint.setColor(0xff08152a);
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            paint.setColor(color);
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            c.rotate(-pickup.time * 42f);
            drawCentered(c, label, 0, 7.5f, 24, 0xffefffff, condensed);
            c.restore();
            paint.setAlpha(255);
        }
    }

    private void drawShots(Canvas c) {
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (Shot shot : world.shots) {
            if (!shot.active) continue;
            if (shot.friendly) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(shot.radius * 1.7f);
                paint.setColor(0xff39e7ff);
                paint.setAlpha(38);
                c.drawLine(shot.x, shot.y, shot.x - shot.vx * .018f,
                        shot.y - shot.vy * .018f, paint);
                paint.setStrokeWidth(shot.radius * .9f);
                paint.setColor(0xff5eeeff);
                paint.setAlpha(160);
                c.drawLine(shot.x, shot.y, shot.x - shot.vx * .012f,
                        shot.y - shot.vy * .012f, paint);
                paint.setStrokeWidth(shot.radius * .38f);
                paint.setColor(0xffefffff);
                paint.setAlpha(255);
                c.drawLine(shot.x, shot.y, shot.x - shot.vx * .01f,
                        shot.y - shot.vy * .01f, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(shot.color == 0 ? 0xffff805e : shot.color);
                paint.setAlpha(44);
                c.drawCircle(shot.x, shot.y, shot.radius * 3.0f, paint);
                paint.setAlpha(105);
                c.drawCircle(shot.x, shot.y, shot.radius * 1.65f, paint);
                paint.setAlpha(255);
                c.drawCircle(shot.x, shot.y, shot.radius, paint);
                paint.setColor(0xfffff4d4);
                c.drawCircle(shot.x - shot.radius * .18f, shot.y - shot.radius * .18f,
                        Math.max(2f, shot.radius * .5f), paint);
                paint.setStrokeWidth(shot.radius * .55f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(shot.color == 0 ? 0xffff805e : shot.color);
                paint.setAlpha(130);
                c.drawLine(shot.x, shot.y, shot.x - shot.vx * .022f,
                        shot.y - shot.vy * .022f, paint);
            }
        }
        paint.setAlpha(255);
    }

    private void drawEffects(Canvas c) {
        for (Ring ring : world.rings) {
            if (!ring.active) continue;
            float p = ring.life / ring.maxLife;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(ring.width * p + .5f);
            stroke.setColor(ring.color);
            stroke.setAlpha((int) (p * 190));
            c.drawCircle(ring.x, ring.y, ring.radius, stroke);
        }
        for (Particle particle : world.particles) {
            if (!particle.active) continue;
            float p = particle.life / particle.maxLife;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(particle.color);
            if (particle.kind == 2) {
                paint.setAlpha((int) (p * 46));
                c.drawCircle(particle.x, particle.y, particle.size * (1.8f - p * .7f), paint);
            } else if (particle.kind == 1) {
                paint.setAlpha((int) (p * 220));
                c.drawRect(particle.x - particle.size / 2, particle.y - particle.size / 2,
                        particle.x + particle.size / 2, particle.y + particle.size / 2, paint);
            } else {
                paint.setAlpha((int) (p * 235));
                paint.setStrokeWidth(particle.size * .55f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(particle.x, particle.y, particle.x - particle.vx * .014f,
                        particle.y - particle.vy * .014f, paint);
            }
        }
        paint.setAlpha(255);
    }

    private void drawFloaters(Canvas c) {
        for (Floater floater : world.floaters) {
            if (!floater.active) continue;
            float p = floater.life / floater.maxLife;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(floater.color);
            paint.setAlpha((int) (Math.min(1f, p * 2.2f) * 255));
            paint.setTypeface(condensed);
            paint.setTextSize(floater.size);
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(floater.text, floater.x, floater.y, paint);
        }
        paint.setAlpha(255);
    }

    private void drawHud(Canvas c) {
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(hudShade);
        c.drawRect(0, 0, W, 240, paint);
        paint.setShader(null);

        drawLabel(c, host.text(R.string.star_score), 72, 48, 16, MUTED, bold);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(condensed);
        paint.setTextSize(58);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(GOLD);
        c.drawText(scoreText, 70, 111, paint);
        drawLabel(c, host.text(R.string.star_best) + "  "
                        + (bestText.isEmpty() ? host.text(R.string.star_no_record) : bestText),
                74, 144, 15, 0xff7594b7, regular);

        if (world.combo > 0) {
            int mult = world.multiplier();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xcc11223b);
            c.drawRoundRect(70, 166, 300, 228, 14, 14, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(mult >= 4 ? 0xffffd463 : 0x6641cfe1);
            c.drawRoundRect(70, 166, 300, 228, 14, 14, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(condensed);
            paint.setTextSize(32);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setColor(mult >= 4 ? GOLD : MINT);
            c.drawText("x" + mult, 86, 205, paint);
            drawLabel(c, host.text(R.string.star_combo, world.combo), 150, 196, 15, TEXT, regular);
            paint.setColor(0x3349dced);
            c.drawRoundRect(86, 212, 284, 219, 3.5f, 3.5f, paint);
            paint.setColor(mult >= 4 ? GOLD : MINT);
            float fill = Math.max(0, Math.min(1, world.comboTimer / 3.1f));
            c.drawRoundRect(86, 212, 86 + 198 * fill, 219, 3.5f, 3.5f, paint);
        }

        drawWaveChip(c);
        drawStatus(c);

        if (world.elapsed < 9f) {
            float alpha = world.elapsed < 7f ? 1f : (9f - world.elapsed) / 2f;
            paint.setAlpha((int) (alpha * 190));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x99071121);
            c.drawRoundRect(610, 198, 1310, 246, 18, 18, paint);
            paint.setAlpha(255);
            drawCentered(c, host.text(R.string.star_controls_hint), 960, 227, 16, 0xffc2d7ee, regular);
        }
    }

    private void drawWaveChip(Canvas c) {
        String label = host.text(R.string.star_wave, Math.max(1, world.wave));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xb30b1a30);
        c.drawRoundRect(830, 34, 1090, 82, 24, 24, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.6f);
        paint.setColor(0x6676ddea);
        c.drawRoundRect(830, 34, 1090, 82, 24, 24, paint);
        paint.setStyle(Paint.Style.FILL);
        drawCentered(c, label, 960, 66, 21, 0xffdff7ff, bold);
        Enemy boss = world.boss();
        if (boss != null) {
            float fraction = Math.max(0, boss.hp / (float) boss.maxHp);
            paint.setColor(0xcc071322);
            c.drawRoundRect(610, 96, 1310, 115, 6, 6, paint);
            paint.setColor(0xff3a1023);
            c.drawRoundRect(614, 99, 1306, 112, 4, 4, paint);
            paint.setColor(0xffff765f);
            c.drawRoundRect(614, 99, 614 + 692 * fraction, 112, 4, 4, paint);
            paint.setColor(0xffffd5bd);
            c.drawRect(614, 99, 614 + 692 * fraction, 103, paint);
            drawCentered(c, host.text(R.string.star_boss_name), 960, 143, 16, 0xffffc7b4, bold);
        }
    }

    private void drawStatus(Canvas c) {
        float right = 1846;
        drawLabelRight(c, host.text(R.string.star_lives), right, 48, 15, MUTED, regular);
        for (int i = 0; i < 3; i++) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(i < world.lives ? MINT : 0x334d6c86);
            float x = right - 22 - i * 36;
            path.reset();
            path.moveTo(x, 66);
            path.lineTo(x - 13, 92);
            path.lineTo(x, 85);
            path.lineTo(x + 13, 92);
            path.close();
            c.drawPath(path, paint);
        }
        drawLabelRight(c, host.text(R.string.star_shield), right, 122, 15, MUTED, regular);
        for (int i = 0; i < 3; i++) {
            paint.setColor(i < world.shield ? 0xff71f3d3 : 0x334d6c86);
            c.drawRoundRect(right - 142 + i * 45, 134, right - 105 + i * 45, 147, 6, 6, paint);
        }
        drawLabelRight(c, host.text(R.string.star_bombs), right, 174, 15, MUTED, regular);
        for (int i = 0; i < 3; i++) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(i < world.bombs ? GOLD : 0x334d6c86);
            c.drawCircle(right - 20 - i * 36, 188, 8, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f);
            paint.setColor(i < world.bombs ? 0xfffff0b5 : 0x334d6c86);
            c.drawCircle(right - 20 - i * 36, 188, 12, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawBanners(Canvas c) {
        if (world.bossBanner > 0) {
            float alpha = Math.min(1f, world.bossBanner / .4f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xcc2b0916);
            paint.setAlpha((int) (alpha * 210));
            c.drawRect(0, 430, W, 548, paint);
            for (int i = 0; i < 14; i++) {
                paint.setColor(i % 2 == 0 ? 0x55ffb15e : 0x00ffffff);
                c.drawRect(i * 152 - 60, 430, i * 152 + 30, 548, paint);
            }
            paint.setAlpha(255);
            drawCentered(c, host.text(R.string.star_boss_warning), 960, 498, 42, 0xffffd7aa, bold);
            drawCentered(c, host.text(R.string.star_boss_name), 960, 534, 18, 0xffffae89, regular);
        } else if (world.waveBanner > 0) {
            float alpha = Math.min(1f, world.waveBanner / .35f);
            float slide = (1f - Math.min(1f, (2.1f - world.waveBanner) / .35f)) * 18f;
            paint.setAlpha((int) (alpha * 230));
            drawCentered(c, host.text(R.string.star_wave_announce, Math.max(1, world.wave)),
                    960 + slide, 274, 36, 0xffdff7ff, bold);
            paint.setAlpha(255);
        }
    }

    private void drawGameOver(Canvas c) {
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xcc020711);
        c.drawRect(0, 0, W, H, paint);
        c.drawRoundRect(210, 70, 1710, 1000, 34, 34, paint);
        paint.setShader(panelShade);
        c.drawRoundRect(210, 70, 1710, 1000, 34, 34, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.6f);
        paint.setColor(0x6678bcdf);
        c.drawRoundRect(210, 70, 1710, 1000, 34, 34, paint);
        paint.setStyle(Paint.Style.FILL);

        // Divider between the result summary and the ranking.
        paint.setColor(0x334f7ca2);
        c.drawRect(790, 120, 791, 950, paint);

        drawGameOverSummary(c);
        drawGameOverRanking(c);
        drawGameOverActions(c);
    }

    private void drawGameOverSummary(Canvas c) {
        float x = 285;
        drawLabel(c, host.text(R.string.star_game_over), x, 170, 20, 0xff8ec9e1, bold);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(bold);
        paint.setTextSize(54);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(TEXT);
        c.drawText(host.text(R.string.star_game_over_title), x, 236, paint);
        drawLabel(c, host.text(R.string.star_game_over_sub), x, 276, 17, MUTED, regular);

        drawLabel(c, host.text(R.string.star_result_score), x, 348, 18, MUTED, bold);
        paint.setTypeface(condensed);
        paint.setTextSize(76);
        paint.setColor(GOLD);
        c.drawText(scoreText, x - 2, 424, paint);

        Entry current = host.currentEntry();
        int rank = host.currentRank();
        String rankText = rank > 0 ? host.text(R.string.star_current_rank, rank)
                : host.text(R.string.star_current_rank_none);
        drawLabel(c, rankText, x, 478, 25, host.newBest() ? GOLD : MINT, bold);
        if (host.newBest()) {
            drawChip(c, x + 250, 465, 150, 36, 0x44ffd463, 0x77ffd463,
                    host.text(R.string.star_new_best), 16, GOLD);
        }

        int wave = current == null ? world.wave : current.wave;
        int kills = current == null ? world.kills : current.kills;
        int accuracy = current == null ? world.accuracy() : current.accuracy();
        drawStat(c, x, 570, host.text(R.string.star_result_wave), String.valueOf(Math.max(1, wave)));
        drawStat(c, x + 180, 570, host.text(R.string.star_result_kills), String.valueOf(kills));
        drawStat(c, x + 330, 570, host.text(R.string.star_result_accuracy), accuracy + "%");

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(0x33416b8d);
        c.drawRect(x, 640, 710, 641, paint);
        paint.setStyle(Paint.Style.FILL);
        int resultLabel = host.resultCleared() ? R.string.star_result_cleared
                : host.stored() ? R.string.star_result_saved : R.string.star_result_unstored;
        drawLabel(c, host.text(resultLabel), x, 685, 16, 0xff8fa9c9, regular);
    }

    private void drawStat(Canvas c, float x, float y, String label, String value) {
        drawLabel(c, label, x, y, 16, MUTED, regular);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(condensed);
        paint.setTextSize(38);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(TEXT);
        c.drawText(value, x, y + 44, paint);
    }

    private void drawGameOverRanking(Canvas c) {
        float x = 840;
        drawLabel(c, host.text(R.string.star_ranking), x, 170, 24, TEXT, bold);
        drawLabel(c, host.text(R.string.star_rank_header), x, 222, 15, MUTED, regular);
        drawLabel(c, host.text(R.string.star_rank_score_header), x + 110, 222, 15, MUTED, regular);
        drawLabel(c, host.text(R.string.star_rank_wave_header), x + 430, 222, 15, MUTED, regular);

        List<Entry> ranking = host.ranking();
        Entry current = host.currentEntry();
        String runId = host.runId();
        int currentIndex = -1;
        if (current != null && runId != null) {
            for (int i = 0; i < ranking.size(); i++) {
                if (runId.equals(ranking.get(i).runId)) {
                    currentIndex = i;
                    break;
                }
            }
        }
        boolean inTop = currentIndex >= 0 && currentIndex < 10;
        int rows = Math.min(10, ranking.size());
        float y = 248;
        if (rows == 0) {
            drawLabel(c, host.text(R.string.star_ranking_empty), x, 296, 18, MUTED, regular);
        }
        for (int i = 0; i < rows; i++) {
            Entry entry = ranking.get(i);
            drawRankRow(c, x, y, i + 1, entry, runId != null && runId.equals(entry.runId));
            y += 54;
        }
        if (!inTop && current != null) {
            drawLabel(c, "⋯", x + 390, y + 18, 26, 0xff6d89a9, bold);
            drawRankRow(c, x, y + 28, host.currentRank() > 0 ? host.currentRank() : ranking.size() + 1,
                    current, true);
        }
        drawLabel(c, host.text(R.string.star_rank_footer), x, 938, 15, 0xff7994b4, regular);
    }

    private void drawRankRow(Canvas c, float x, float y, int rank, Entry entry, boolean current) {
        float top = y;
        float bottom = y + 46;
        if (current) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33ffd463);
            c.drawRoundRect(x - 12, top - 3, 1670, bottom, 12, 12, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.4f);
            paint.setColor(0x99ffd463);
            c.drawRoundRect(x - 12, top - 3, 1670, bottom, 12, 12, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(GOLD);
            c.drawRoundRect(x - 12, top - 3, x - 6, bottom, 3, 3, paint);
        }
        int color = current ? GOLD : rank <= 3 ? 0xffdff7ff : 0xffb7cce5;
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(condensed);
        paint.setTextSize(25);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(color);
        c.drawText(String.valueOf(rank), x + 12, top + 32, paint);
        paint.setTypeface(condensed);
        paint.setTextSize(24);
        c.drawText(StarWorld.formatScore(entry.score), x + 110, top + 32, paint);
        paint.setTypeface(regular);
        paint.setTextSize(19);
        paint.setColor(current ? 0xffd6b967 : 0xff89a5c5);
        c.drawText(host.text(R.string.star_wave, Math.max(1, entry.wave)), x + 430, top + 31, paint);
        if (current) {
            drawChip(c, x + 590, top + 22, 92, 29, 0x66ffd463, 0x99ffd463,
                    host.text(R.string.star_this_run), 14, GOLD);
        }
    }

    private void drawGameOverActions(Canvas c) {
        drawAction(c, 285, 770, 230, 62, host.text(R.string.star_replay),
                host.selectedAction() == 0);
        drawAction(c, 545, 770, 230, 62, host.text(R.string.star_lobby),
                host.selectedAction() == 1);
        if (!host.ranking().isEmpty()) {
            drawAction(c, 285, 850, 490, 52, host.text(R.string.star_clear_scores),
                    host.selectedAction() == 2);
        }
        if (host.clearConfirm()) drawClearConfirm(c);
    }

    private void drawClearConfirm(Canvas c) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99020711);
        c.drawRect(0, 0, W, H, paint);
        paint.setColor(0xf20d1b34);
        c.drawRoundRect(500, 286, 1420, 748, 26, 26, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setColor(0x99ff8f7a);
        c.drawRoundRect(500, 286, 1420, 748, 26, 26, paint);
        paint.setStyle(Paint.Style.FILL);
        drawCentered(c, host.text(R.string.star_clear_title), 960, 382, 34, TEXT, bold);
        drawCentered(c, host.text(R.string.star_clear_body), 960, 438, 19, 0xffc5d8ee, regular);
        drawCentered(c, host.text(R.string.star_clear_hint), 960, 684, 16, 0xff8fa9c9, regular);
        drawAction(c, 630, 560, 300, 60, host.text(R.string.star_clear_cancel),
                host.clearChoice() == 0);
        drawAction(c, 990, 560, 300, 60, host.text(R.string.star_clear_yes),
                host.clearChoice() == 1);
    }

    private void drawAction(Canvas c, float x, float y, float width, float height,
            String label, boolean selected) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(selected ? GOLD : 0x33112544);
        c.drawRoundRect(x, y, x + width, y + height, 15, 15, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(selected ? 2f : 1.2f);
        paint.setColor(selected ? 0xffffe7a0 : 0x665d82a8);
        c.drawRoundRect(x, y, x + width, y + height, 15, 15, paint);
        paint.setStyle(Paint.Style.FILL);
        drawCentered(c, label, x + width / 2, y + 40, 22, selected ? INK : 0xffdcecff, bold);
    }

    private void drawChip(Canvas c, float centerX, float centerY, float width, float height,
            int fill, int border, String label, float size, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        c.drawRoundRect(centerX - width / 2, centerY - height / 2, centerX + width / 2,
                centerY + height / 2, height / 2, height / 2, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(border);
        c.drawRoundRect(centerX - width / 2, centerY - height / 2, centerX + width / 2,
                centerY + height / 2, height / 2, height / 2, paint);
        paint.setStyle(Paint.Style.FILL);
        drawCentered(c, label, centerX, centerY + size * .35f, size, color, regular);
    }

    private void drawLabel(Canvas c, String label, float x, float y, float size, int color, Typeface face) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(face);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(color);
        paint.setAlpha(255);
        c.drawText(label, x, y, paint);
    }

    private void drawLabelRight(Canvas c, String label, float x, float y, float size,
            int color, Typeface face) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(face);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setColor(color);
        paint.setAlpha(255);
        c.drawText(label, x, y, paint);
    }

    private void drawCentered(Canvas c, String label, float x, float y, float size,
            int color, Typeface face) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(face);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(color);
        paint.setAlpha(255);
        c.drawText(label, x, y, paint);
    }

    private void drawSpaced(Canvas c, String label, float centerX, float y, float size,
            float spacing, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(bold);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(color);
        float width = 0;
        for (int i = 0; i < label.length(); i++) {
            width += paint.measureText(label.substring(i, i + 1)) + (i == 0 ? 0 : spacing);
        }
        float x = centerX - width / 2;
        for (int i = 0; i < label.length(); i++) {
            String ch = label.substring(i, i + 1);
            c.drawText(ch, x, y, paint);
            x += paint.measureText(ch) + spacing;
        }
    }

    String describe(StarWorld world) {
        return context.getString(R.string.star_accessibility, Math.max(1, world.wave), world.score,
                world.lives, world.shield, world.bombs);
    }

    private static final class Star {
        float x, y, size, speed, phase;
        int layer, tint;
    }
}
