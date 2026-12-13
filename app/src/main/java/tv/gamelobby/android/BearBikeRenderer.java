package tv.gamelobby.android;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import tv.gamelobby.android.BearBikeScores.Entry;

/**
 * All vector drawing for Bear Bike, rasterised directly at buffer resolution.
 * The four photographic backdrops are drawn without upscaling; the road, bike,
 * bridge, tunnel, obstacles, particles and HUD are drawn per frame.
 */
final class BearBikeRenderer {
    interface Host {
        String text(int id);
        String text(int id, Object... args);
        BearBikeBoard board();
        int phase();
        int selectedLevel();
        boolean levelUnlocked(int level);
        int unlockedLevels();
        boolean levelCleared(int level);
        int bestScore(int level);
        int bestSeconds(int level);
        List<Entry> ranking();
        Entry currentEntry();
        int currentRank();
        int selectedAction();
        boolean newBest();
        boolean stored();
        boolean clearConfirm();
        int clearChoice();
        boolean resultRowCleared();
        boolean resultCompleted();
        int resultLevel();
        boolean campaignComplete();
        float intro();
        float resultAge();
        float titleClock();
        String levelName(int level);
        String levelSubtitle(int level);
        String levelEnglish(int level);
        String formatSeconds(int seconds);
    }

    private static final int W = 1920, H = 1080;
    private static final int LEVELS = BearBikeBoard.LEVEL_COUNT;
    private static final int[] PHOTO_IDS = {
            R.drawable.bear_bike_desert,
            R.drawable.bear_bike_beach,
            R.drawable.bear_bike_huajiang,
            R.drawable.bear_bike_bund
    };
    // Horizon ratio of each background photograph, measured from its top.
    private static final float[] HORIZON = {.450f, .585f, .270f, .620f};
    private static final float[] ROAD_SCALE = {.370f, .360f, .255f, .340f};
    private static final float[] SHOULDER_SCALE = {1.62f, 1.62f, 1.10f, 1.55f};
    private static final int[] PHOTO_TINT = {
            0x222a1606, 0x14223a40, 0x1c1c2c3a, 0x30101b34
    };
    private static final int[] FOG = {0xffe4c18a, 0xffd5e7ee, 0xffb9c9d4, 0xff627a9c};
    private static final int[] SHOULDER = {0xffc69a5f, 0xffd2bb92, 0xff6c7177, 0xff494d55};
    private static final int[] ROAD = {0xff37342f, 0xff3d4246, 0xff55585c, 0xff262a30};
    private static final int[] ACCENT = {0xffffcf6a, 0xff6fe1d2, 0xff9cdeff, 0xffff7e9d};
    private static final int[] SHOULDER_DARK = {0xffa97b45, 0xffb49c76, 0xff4b5056, 0xff30343a};

    private static final int TEXT = 0xfff7fafc;
    private static final int MUTED = 0xffb8c7d8;
    private static final int GOLD = 0xffffd166;
    private static final int MINT = 0xff63e6d2;
    private static final int CORAL = 0xffff6b6b;
    private static final int PANEL = 0xe616202b;
    private static final int BORDER = 0x554e6884;
    private static final int INK = 0xff0d1218;

    private static final float ROAD_HALF_WORLD = 6f;
    private static final float CAMERA_DEPTH = 18f;
    private static final int MAX_SAMPLES = 150;

    private final Host host;
    private final BearBikeBoard board;
    private final Resources resources;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Path path2 = new Path();
    private final Random random = new Random(20261213L);

    private final float[] sampleDist = new float[MAX_SAMPLES];
    private final float[] sampleX = new float[MAX_SAMPLES];
    private final float[] sampleY = new float[MAX_SAMPLES];
    private final float[] sampleHalf = new float[MAX_SAMPLES];
    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Floater> floaters = new ArrayList<>();
    private final ArrayList<Ring> rings = new ArrayList<>();
    private static final int SPECKLES = 90;
    private final float[][] speckleD = new float[LEVELS][SPECKLES];
    private final float[][] speckleLane = new float[LEVELS][SPECKLES];
    private final float[][] speckleSize = new float[LEVELS][SPECKLES];
    private final int[][] speckleColor = new int[LEVELS][SPECKLES];

    private Bitmap photo;
    private Bitmap rider;
    private boolean riderFailed;
    private int photoLevel = -1;
    private int bufferWidth, bufferHeight;
    private final boolean[] photoFailed = new boolean[LEVELS];
    private Bitmap[] thumbs;
    private final boolean[] thumbFailed = new boolean[LEVELS];
    private final Shader[] fogShaders = new Shader[LEVELS];
    private final Shader[] hazeShaders = new Shader[LEVELS];
    private final Shader titleShade;
    private final Shader titleGlow;
    private final Shader tunnelGlow;
    private final Shader vignette;
    private final Shader tunnelShade;

    private float clock;
    private float shake, flash;
    private int flashColor;
    private float calloutLife;
    private String calloutTitle = "";
    private String calloutSub = "";
    private int calloutColor = GOLD;
    private Callout pendingCallout;
    private float displaySpeed = 50f;
    private float playerScreenX = W / 2f;
    private float playerGroundY = H * .90f;
    private float wheelAngle;
    private float dustTimer;
    private float bellPulse;
    private float titlePulse;

    private static final class Particle {
        float x, y, vx, vy, gravity, life, maxLife, size, spin, angle;
        int color;
    }

    private static final class Floater {
        float x, y, life, maxLife;
        String text;
        int color;
        float size;
    }

    private static final class Ring {
        float x, y, life, maxLife, radius, width;
        int color;
    }

    private static final class Callout {
        String title;
        String sub;
        int color;
    }

    BearBikeRenderer(Context context, Host host, BearBikeBoard board) {
        this.host = host;
        this.board = board;
        resources = context.getResources();
        vignette = new RadialGradient(W / 2f, H * .52f, 1180f,
                new int[]{0x00000000, 0x00000000, 0x66060a10, 0xaa05080d},
                new float[]{0f, .58f, .86f, 1f}, Shader.TileMode.CLAMP);
        tunnelShade = new RadialGradient(W / 2f, H * .64f, 920f,
                new int[]{0x00000000, 0x88000000, 0xee020304},
                new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP);
        titleShade = new LinearGradient(0, 0, 0, H,
                new int[]{0x88000000, 0x22000000, 0xcc080d14},
                new float[]{0f, .48f, 1f}, Shader.TileMode.CLAMP);
        titleGlow = new RadialGradient(330, 190, 640,
                new int[]{0x33ffd166, 0x00000000}, new float[]{0f, 1f},
                Shader.TileMode.CLAMP);
        tunnelGlow = new RadialGradient(W / 2f, H * .68f, 900f,
                new int[]{0x33ffd18a, 0x0affd18a, 0x00000000},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        Random speckle = new Random(0x42425244L);
        for (int level = 0; level < LEVELS; level++) {
            for (int i = 0; i < SPECKLES; i++) {
                speckleD[level][i] = 7f + speckle.nextFloat() * 190f;
                speckleLane[level][i] = speckle.nextFloat() * 1.82f - .91f;
                speckleSize[level][i] = .003f + speckle.nextFloat() * .009f;
                speckleColor[level][i] = i % 3 == 0 ? 0x28000000
                        : i % 3 == 1 ? 0x22ffffff : 0x20000000;
            }
        }
    }

    // --- per-frame -------------------------------------------------------

    void update(float dt) {
        clock += dt;
        int phase = host.phase();
        shake = Math.max(0f, shake - dt * 3.4f);
        flash = Math.max(0f, flash - dt * 2.8f);
        bellPulse = Math.max(0f, bellPulse - dt * 3.2f);
        titlePulse += dt;
        if (calloutLife > 0f) {
            calloutLife = Math.max(0f, calloutLife - dt);
        } else if (pendingCallout != null) {
            calloutTitle = pendingCallout.title;
            calloutSub = pendingCallout.sub;
            calloutColor = pendingCallout.color;
            calloutLife = 2.2f;
            pendingCallout = null;
        }
        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle particle = particles.get(i);
            particle.life -= dt;
            if (particle.life <= 0f) {
                particles.remove(i);
                continue;
            }
            particle.x += particle.vx * dt;
            particle.y += particle.vy * dt;
            particle.vy += particle.gravity * dt;
            particle.angle += particle.spin * dt;
        }
        for (int i = floaters.size() - 1; i >= 0; i--) {
            Floater floater = floaters.get(i);
            floater.life -= dt;
            if (floater.life <= 0f) {
                floaters.remove(i);
                continue;
            }
            floater.y -= 38f * dt;
        }
        for (int i = rings.size() - 1; i >= 0; i--) {
            Ring ring = rings.get(i);
            ring.life -= dt;
            if (ring.life <= 0f) rings.remove(i);
        }
        float target = board.mode() == BearBikeBoard.Mode.IDLE
                ? 50f : board.speed();
        displaySpeed += (target - displaySpeed) * Math.min(1f, dt * 8f);
        wheelAngle += board.speed() / 3.6f * dt * .95f;
        if (phase == 1 && host.intro() <= 0f && board.mode() == BearBikeBoard.Mode.PLAYING) {
            dustTimer -= dt;
            if (dustTimer <= 0f && board.speed() > 85f) {
                dustTimer = .045f;
                spawnDust();
            }
        }
    }

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        bufferWidth = width;
        bufferHeight = height;
        float scale = Math.min(width / (float) W, height / (float) H);
        float ox = (width - W * scale) / 2f;
        float oy = (height - H * scale) / 2f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);
        int phase = host.phase();
        if (phase == 0) {
            drawTitle(canvas);
        } else {
            drawPlayScene(canvas);
            if (phase == 1) {
                drawHud(canvas);
                drawCallout(canvas);
                if (host.intro() > 0f) drawIntro(canvas);
            } else {
                drawResult(canvas);
            }
            drawEffects(canvas);
        }
        canvas.restore();
    }

    void releaseBackdrop() {
        if (photo != null) {
            photo.recycle();
            photo = null;
        }
        if (rider != null) {
            rider.recycle();
            rider = null;
        }
        photoLevel = -1;
        if (thumbs != null) {
            for (Bitmap thumb : thumbs) {
                if (thumb != null) thumb.recycle();
            }
            thumbs = null;
        }
    }

    void resetEffects() {
        particles.clear();
        floaters.clear();
        rings.clear();
        pendingCallout = null;
        calloutLife = 0f;
        shake = flash = bellPulse = 0f;
        displaySpeed = 50f;
        wheelAngle = 0f;
        dustTimer = 0f;
        titlePulse = 0f;
    }

    String describe() {
        if (host.phase() == 0) {
            int level = host.selectedLevel();
            String status = host.levelUnlocked(level)
                    ? host.text(R.string.bear_bike_press_start)
                    : host.text(R.string.bear_bike_locked_hint, level);
            return host.text(R.string.bear_bike_title_accessibility,
                    host.unlockedLevels(), level + 1, host.levelName(level), status);
        }
        if (host.phase() == 2) {
            if (host.clearConfirm()) {
                String choice = host.text(host.clearChoice() == 0
                        ? R.string.bear_bike_clear_cancel : R.string.bear_bike_clear_yes);
                return host.text(R.string.bear_bike_clear_accessibility, choice);
            }
            String rank = host.currentRank() > 0
                    ? host.text(R.string.bear_bike_rank_value, host.currentRank())
                    : host.text(R.string.bear_bike_rank_none);
            String action = actionLabel(host.selectedAction());
            return host.text(R.string.bear_bike_result_accessibility,
                    host.resultLevel() + 1, board.score(), host.formatSeconds(
                            Math.max(1, (int) Math.ceil(board.time()))), rank, action);
        }
        return host.text(R.string.bear_bike_accessibility, board.level() + 1,
                host.levelName(board.level()), Math.round(board.speed()), board.score(),
                board.hearts(), board.honey(), Math.round(board.progress() * 100f));
    }

    // --- photographic backdrop ------------------------------------------

    private void ensurePhoto(int level) {
        if (photoLevel == level && photo != null) return;
        if (level < 0 || level >= LEVELS || photoFailed[level]) return;
        if (photo != null) {
            photo.recycle();
            photo = null;
        }
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            photo = BitmapFactory.decodeResource(resources, PHOTO_IDS[level], options);
            photoLevel = level;
        } catch (OutOfMemoryError | RuntimeException error) {
            photo = null;
            photoLevel = -1;
            photoFailed[level] = true;
        }
    }

    private void ensureThumbs() {
        if (thumbs != null) return;
        thumbs = new Bitmap[LEVELS];
        for (int level = 0; level < LEVELS; level++) {
            if (thumbFailed[level]) continue;
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inScaled = false;
                options.inSampleSize = 8;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                thumbs[level] = BitmapFactory.decodeResource(resources, PHOTO_IDS[level], options);
            } catch (OutOfMemoryError | RuntimeException error) {
                thumbFailed[level] = true;
            }
        }
    }

    private void ensureRider() {
        if (rider != null || riderFailed) return;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            rider = BitmapFactory.decodeResource(resources, R.drawable.bear_bike_rider, options);
        } catch (OutOfMemoryError | RuntimeException error) {
            rider = null;
            riderFailed = true;
        }
    }

    private void drawBackdrop(Canvas canvas, int level, boolean title) {
        ensurePhoto(level);
        if (photo != null && photoLevel == level) {
            // The 4K path draws the source at 1:1 in its full 16:9 frame. The
            // 1080p path may crop 6% horizontally for parallax because it is
            // downscaling anyway; neither path ever upscales the photo.
            boolean fullResolution = bufferWidth >= 3840;
            float cropW = fullResolution ? photo.getWidth() : photo.getWidth() * .94f;
            float shift = 0f;
            if (!fullResolution) {
                shift = board.playerX() * photo.getWidth() * .025f
                        + board.curve() * photo.getWidth() * .012f
                        + (float) Math.sin(clock * .35f) * photo.getWidth() * .004f;
                float maxShift = (photo.getWidth() - cropW) / 2f;
                shift = Math.max(-maxShift, Math.min(maxShift, shift));
            }
            float left = (photo.getWidth() - cropW) / 2f + shift;
            src.set(Math.round(left), 0, Math.round(left + cropW), photo.getHeight());
            dst.set(0, 0, W, H);
            canvas.drawBitmap(photo, src, dst, photoPaint);
        } else {
            int[] colors = {0xff8a6a3f, 0xff506f7a, 0xff41535f, 0xff16243c};
            paint.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{lighten(colors[level], .30f), lighten(colors[level], .08f),
                            darken(colors[level], .34f)},
                    new float[]{0f, HORIZON[level], 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, W, H, paint);
            paint.setShader(null);
        }
        if (title) {
            canvas.drawColor(0xb80a0f18);
            paint.setShader(titleShade);
            canvas.drawRect(0, 0, W, H, paint);
            paint.setShader(null);
        } else {
            canvas.drawColor(PHOTO_TINT[level]);
            if (fogShaders[level] == null) {
                fogShaders[level] = new LinearGradient(0, HORIZON[level] - 150f,
                        0, HORIZON[level] + 60f,
                        new int[]{alpha(FOG[level], 0), alpha(FOG[level], 120),
                                alpha(FOG[level], 0)},
                        new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
            }
            paint.setShader(fogShaders[level]);
            canvas.drawRect(0, HORIZON[level] - 150f, W, HORIZON[level] + 60f, paint);
            paint.setShader(null);
            paint.setShader(vignette);
            canvas.drawRect(0, 0, W, H, paint);
            paint.setShader(null);
        }
    }

    // --- play scene ------------------------------------------------------

    private void drawPlayScene(Canvas canvas) {
        int level = board.level();
        canvas.save();
        if (shake > 0f && host.phase() == 1) {
            float amplitude = shake * 13f;
            canvas.translate((float) Math.sin(clock * 71f) * amplitude,
                    (float) Math.cos(clock * 57f) * amplitude * .8f);
        }
        drawBackdrop(canvas, level, false);
        buildRoadSamples(level);
        drawRoad(canvas, level);
        drawDistanceHaze(canvas, level);
        if (level == 3 && board.zone() != BearBikeBoard.Zone.TUNNEL) drawBundWall(canvas, level);
        if (level <= 1 && board.zone() != BearBikeBoard.Zone.TUNNEL) drawGuardrail(canvas, level);
        drawRoadside(canvas, level);
        drawBridge(canvas, level);
        drawTunnel(canvas, level);
        drawTrackObjects(canvas, level);
        drawPlayer(canvas, level);
        canvas.restore();
        drawSpeedLines(canvas, level);
        drawParticles(canvas);
        drawFloaters(canvas);
    }

    private void buildRoadSamples(int level) {
        float camX = board.playerX() * ROAD_HALF_WORLD * .52f;
        float base = board.distance();
        float d = 1.4f;
        int count = 0;
        while (count < MAX_SAMPLES && d < 300f) {
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + d);
            sampleDist[count] = d;
            sampleHalf[count] = W * ROAD_SCALE[Math.max(0, Math.min(LEVELS - 1, level))] * p;
            sampleY[count] = horizon(level) + (H * 1.045f - horizon(level)) * p;
            sampleX[count] = W / 2f
                    + (BearBikeBoard.roadOffset(level, base + d) - camX)
                    * (sampleHalf[count] / ROAD_HALF_WORLD);
            count++;
            if (d < 38f) d += 2.1f;
            else if (d < 95f) d += 4.2f;
            else if (d < 175f) d += 7.5f;
            else d += 13f;
        }
        sampleCount = count;
    }

    private int sampleCount;

    private float horizon(int level) {
        return H * HORIZON[Math.max(0, Math.min(LEVELS - 1, level))];
    }

    private void drawRoad(Canvas canvas, int level) {
        if (sampleCount < 2) return;
        int road = ROAD[level];
        int shoulder = SHOULDER[level];
        paint.setShader(null);
        // One continuous shoulder and one continuous road polygon avoid the
        // one-pixel seams that per-segment quads leave on large TV surfaces.
        drawRoadStrip(canvas, shoulder, SHOULDER_SCALE[level]);
        paint.setColor(road);
        drawRoadStrip(canvas, road, 1f);
        // Dark tyre-worn bands.
        drawLaneBand(canvas, level, -.42f, .13f, 0x1e000000);
        drawLaneBand(canvas, level, .42f, .13f, 0x1e000000);
        // Edge lines.
        drawEdgeLine(canvas, level, -1f, .048f, 0xeaf5efe0);
        drawEdgeLine(canvas, level, 1f, .048f, 0xeaf5efe0);
        // Dashed centre line.
        for (int i = sampleCount - 1; i >= 1; i--) {
            if (((int) ((sampleDist[i] + 2f) / 6.5f) & 1) != 0) continue;
            float farDash = sampleHalf[i] * .022f + .9f;
            float nearDash = sampleHalf[i - 1] * .022f + .9f;
            paint.setColor(0xafe6d4a2);
            drawQuad(canvas, sampleX[i] - farDash, sampleY[i],
                    sampleX[i] + farDash, sampleY[i],
                    sampleX[i - 1] + nearDash, sampleY[i - 1],
                    sampleX[i - 1] - nearDash, sampleY[i - 1]);
        }
        // Fine aggregate and tar repairs.
        for (int i = 0; i < SPECKLES; i++) {
            float z = speckleD[level][i] - (board.distance() % 250f);
            if (z < 5f) z += 250f;
            if (z > 155f) continue;
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
            float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
            float half = W * ROAD_SCALE[level] * p;
            float x = W / 2f + (BearBikeBoard.roadOffset(level, board.distance() + z)
                    - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD)
                    + speckleLane[level][i] * half;
            float radius = Math.max(.6f, half * speckleSize[level][i]);
            paint.setColor(speckleColor[level][i]);
            canvas.drawOval(x - radius, y - radius * .38f,
                    x + radius, y + radius * .38f, paint);
        }
        // A few cracks near the camera.
        for (int i = 2; i < sampleCount && sampleDist[i] < 105f; i += 7) {
            line.setColor(0x33000000);
            line.setStrokeWidth(Math.max(1f, sampleHalf[i] * .004f));
            float x = sampleX[i] + (float) Math.sin(i * 2.7f + level) * sampleHalf[i] * .42f;
            float y = sampleY[i];
            canvas.drawLine(x, y, x + sampleHalf[i] * .20f,
                    y - sampleHalf[i] * .032f, line);
        }
        if (level == 2) {
            // Steel deck expansion joints and longitudinal seams.
            for (int i = 2; i < sampleCount && sampleDist[i] < 140f; i++) {
                int joint = (int) ((sampleDist[i] + board.distance()) / 21f);
                int previous = (int) ((sampleDist[i - 1] + board.distance()) / 21f);
                if (joint == previous) continue;
                line.setColor(0x660f1419);
                line.setStrokeWidth(Math.max(1.2f, sampleHalf[i] * .010f));
                canvas.drawLine(sampleX[i] - sampleHalf[i] * .98f, sampleY[i],
                        sampleX[i] + sampleHalf[i] * .98f, sampleY[i], line);
            }
            line.setColor(0x1e000000);
            line.setStrokeWidth(1.2f);
            for (int i = 2; i < sampleCount && sampleDist[i] < 110f; i += 2) {
                canvas.drawLine(sampleX[i] - sampleHalf[i] * .62f, sampleY[i],
                        sampleX[i] + sampleHalf[i] * .62f, sampleY[i], line);
            }
        }
        // Loose gravel on the shoulders.
        for (int i = 0; i < 50; i++) {
            float z = 8f + ((i * 41.7f + level * 19.3f) % 145f)
                    - (board.distance() % 150f);
            if (z < 5f) z += 150f;
            if (z > 155f) continue;
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
            float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
            float half = W * ROAD_SCALE[level] * p;
            float side = i % 2 == 0 ? -1f : 1f;
            float lane = side * (1.06f + (i % 5) * .075f);
            float x = W / 2f + (BearBikeBoard.roadOffset(level, board.distance() + z)
                    - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD)
                    + lane * half;
            float radius = Math.max(.5f, half * (.004f + (i % 4) * .0015f));
            paint.setColor(0x55362a1d);
            canvas.drawOval(x - radius, y - radius * .45f,
                    x + radius, y + radius * .45f, paint);
        }
    }

    private void drawRoadStrip(Canvas canvas, int color, float widthFactor) {
        path.reset();
        int far = sampleCount - 1;
        path.moveTo(sampleX[far] - sampleHalf[far] * widthFactor, sampleY[far]);
        for (int i = far; i >= 0; i--) {
            path.lineTo(sampleX[i] - sampleHalf[i] * widthFactor, sampleY[i]);
        }
        for (int i = 0; i <= far; i++) {
            path.lineTo(sampleX[i] + sampleHalf[i] * widthFactor, sampleY[i]);
        }
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawLaneBand(Canvas canvas, int level, float lane, float width,
            int color) {
        path.reset();
        int far = sampleCount - 1;
        path.moveTo(sampleX[far] + (lane - width) * sampleHalf[far], sampleY[far]);
        for (int i = far; i >= 0; i--) {
            path.lineTo(sampleX[i] + (lane - width) * sampleHalf[i], sampleY[i]);
        }
        for (int i = 0; i <= far; i++) {
            path.lineTo(sampleX[i] + (lane + width) * sampleHalf[i], sampleY[i]);
        }
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawEdgeLine(Canvas canvas, int level, float side, float width,
            int color) {
        path.reset();
        int far = sampleCount - 1;
        float inner = side > 0 ? -1f : 1f;
        path.moveTo(sampleX[far] + side * sampleHalf[far], sampleY[far]);
        for (int i = far; i >= 0; i--) {
            path.lineTo(sampleX[i] + side * sampleHalf[i], sampleY[i]);
        }
        for (int i = 0; i <= far; i++) {
            path.lineTo(sampleX[i] + (side + inner * width) * sampleHalf[i], sampleY[i]);
        }
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawGuardrail(Canvas canvas, int level) {
        float base = board.distance();
        int rail = level == 0 ? 0xffb7c4cd : 0xffeaf2f4;
        int post = level == 0 ? 0xff8b9aa4 : 0xfff3f6f5;
        for (int i = sampleCount - 2; i >= 1; i--) {
            if (sampleDist[i] > 150f) continue;
            float fog = clamp01((sampleDist[i] - 90f) / 180f) * .55f;
            float xL0 = sampleX[i] - sampleHalf[i] * 1.12f;
            float xL1 = sampleX[i - 1] - sampleHalf[i - 1] * 1.12f;
            float xR0 = sampleX[i] + sampleHalf[i] * 1.12f;
            float xR1 = sampleX[i - 1] + sampleHalf[i - 1] * 1.12f;
            float h0 = sampleHalf[i] * .075f + 1.5f;
            float h1 = sampleHalf[i - 1] * .075f + 1.5f;
            line.setStrokeWidth(Math.max(1f, sampleHalf[i] * .008f));
            line.setColor(alpha(blend(rail, FOG[level], fog), 220));
            canvas.drawLine(xL0, sampleY[i] - h0, xL1, sampleY[i - 1] - h1, line);
            canvas.drawLine(xR0, sampleY[i] - h0, xR1, sampleY[i - 1] - h1, line);
            if ((i & 5) == 0) {
                line.setStrokeWidth(Math.max(1.2f, sampleHalf[i] * .012f));
                line.setColor(alpha(blend(post, FOG[level], fog), 230));
                canvas.drawLine(xL0, sampleY[i], xL0, sampleY[i] - h0 * 1.55f, line);
                canvas.drawLine(xR0, sampleY[i], xR0, sampleY[i] - h0 * 1.55f, line);
                paint.setColor(alpha(0xffffa93d, (int) (240 * (1f - fog))));
                canvas.drawCircle(xL0, sampleY[i] - h0 * 1.35f,
                        Math.max(1.2f, sampleHalf[i] * .009f), paint);
                canvas.drawCircle(xR0, sampleY[i] - h0 * 1.35f,
                        Math.max(1.2f, sampleHalf[i] * .009f), paint);
            }
        }
    }

    private void drawRoadside(Canvas canvas, int level) {
        if (board.zone() == BearBikeBoard.Zone.TUNNEL) return;
        float base = board.distance();
        float start = (float) Math.floor(base / 13.2f) * 13.2f - 13f;
        for (int i = 0; i < 30; i++) {
            float worldD = start + i * 13.2f;
            float z = worldD - base;
            if (z < 6f || z > 185f) continue;
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
            float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
            float half = W * ROAD_SCALE[level] * p;
            float center = W / 2f + (BearBikeBoard.roadOffset(level, worldD)
                    - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD);
            float side = (i & 1) == 0 ? -1f : 1f;
            float x = center + side * half * (1.30f + (i % 3) * .13f);
            float size = Math.max(4f, half * .24f);
            float fog = clamp01((z - 80f) / 150f) * .6f;
            if (level == 0) {
                drawCactus(canvas, x, y, size, side, fog);
            } else if (level == 1) {
                drawBeachProp(canvas, x, y, size * .85f, side, fog, i);
            } else if (level == 2) {
                drawBridgeLamp(canvas, x, y, size, side, fog);
            } else {
                drawStreetLamp(canvas, x, y, size, side, fog);
            }
        }
    }

    private void drawCactus(Canvas canvas, float x, float y, float size, float side,
            float fog) {
        int green = blend(0xff3c6b3a, FOG[0], fog);
        paint.setColor(alpha(0x55000000, (int) (130 * (1f - fog))));
        canvas.drawOval(x - size * .38f, y - size * .10f,
                x + size * .38f, y + size * .10f, paint);
        paint.setColor(green);
        rect.set(x - size * .10f, y - size * 1.95f,
                x + size * .10f, y + size * .02f);
        canvas.drawRoundRect(rect, size * .08f, size * .08f, paint);
        rect.set(x + side * size * .06f, y - size * 1.38f,
                x + side * size * .50f, y - size * 1.20f);
        canvas.drawRoundRect(rect, size * .08f, size * .08f, paint);
        rect.set(x + side * size * .32f, y - size * 1.72f,
                x + side * size * .48f, y - size * .82f);
        canvas.drawRoundRect(rect, size * .08f, size * .08f, paint);
        paint.setColor(alpha(0xff76a45c, (int) (220 * (1f - fog))));
        canvas.drawRect(x - size * .045f, y - size * 1.86f,
                x + size * .015f, y - size * 1.20f, paint);
    }

    private void drawBeachProp(Canvas canvas, float x, float y, float size, float side,
            float fog, int index) {
        if (index % 3 == 0) {
            // Beach umbrella with a pale canvas canopy.
            int fabric = index % 2 == 0 ? 0xfff1e2c7 : 0xffe7a06d;
            paint.setColor(alpha(0x55000000, (int) (110 * (1f - fog))));
            canvas.drawOval(x - size * .45f, y - size * .08f,
                    x + size * .45f, y + size * .10f, paint);
            line.setColor(blend(0xff8b755d, FOG[1], fog));
            line.setStrokeWidth(Math.max(1f, size * .035f));
            canvas.drawLine(x, y, x, y - size * 1.15f, line);
            paint.setColor(blend(fabric, FOG[1], fog));
            path.reset();
            path.moveTo(x - size * .72f, y - size * 1.05f);
            path.quadTo(x, y - size * 1.55f, x + size * .72f, y - size * 1.05f);
            path.quadTo(x, y - size * 1.18f, x - size * .72f, y - size * 1.05f);
            path.close();
            canvas.drawPath(path, paint);
            line.setColor(alpha(0xfffff4dd, (int) (160 * (1f - fog))));
            line.setStrokeWidth(1.2f);
            canvas.drawLine(x, y - size * 1.12f, x - size * .68f, y - size * 1.06f, line);
            canvas.drawLine(x, y - size * 1.12f, x + size * .68f, y - size * 1.06f, line);
        } else {
            // Rounded beach rock / driftwood.
            int color = blend(index % 2 == 0 ? 0xff8b7b64 : 0xffc8b28e, FOG[1], fog);
            paint.setColor(color);
            path.reset();
            path.moveTo(x - size * .42f, y);
            path.quadTo(x - size * .50f, y - size * .42f, x - size * .12f, y - size * .52f);
            path.quadTo(x + size * .32f, y - size * .62f, x + size * .48f, y - size * .18f);
            path.quadTo(x + size * .54f, y, x, y);
            path.close();
            canvas.drawPath(path, paint);
            paint.setColor(alpha(0x55ffffff, (int) (80 * (1f - fog))));
            canvas.drawOval(x - size * .22f, y - size * .44f,
                    x + size * .08f, y - size * .30f, paint);
        }
    }

    private void drawBridgeLamp(Canvas canvas, float x, float y, float size, float side,
            float fog) {
        int metal = blend(0xffc8d9e5, FOG[2], fog);
        line.setStrokeWidth(Math.max(1.2f, size * .035f));
        line.setColor(metal);
        canvas.drawLine(x, y, x, y - size * 1.55f, line);
        paint.setColor(alpha(0x88ffe6ad, (int) (180 * (1f - fog))));
        canvas.drawCircle(x, y - size * 1.58f, size * .12f, paint);
        paint.setColor(alpha(0xffffd77a, (int) (230 * (1f - fog))));
        canvas.drawCircle(x, y - size * 1.58f, size * .055f, paint);
    }

    private void drawStreetLamp(Canvas canvas, float x, float y, float size, float side,
            float fog) {
        int metal = blend(0xff4e5a66, FOG[3], fog);
        line.setStrokeWidth(Math.max(1.2f, size * .04f));
        line.setColor(metal);
        canvas.drawLine(x, y, x + side * size * .10f, y - size * 1.8f, line);
        paint.setColor(alpha(0xffffd58a, (int) (180 * (1f - fog))));
        canvas.drawCircle(x + side * size * .10f, y - size * 1.82f,
                size * .16f, paint);
        paint.setColor(alpha(0xffffecc2, (int) (240 * (1f - fog))));
        canvas.drawCircle(x + side * size * .10f, y - size * 1.82f,
                size * .065f, paint);
        paint.setColor(alpha(0x22ffd58a, (int) (70 * (1f - fog))));
        canvas.drawOval(x + side * size * .10f - size * .45f,
                y - size * 1.80f, x + side * size * .10f + size * .45f,
                y - size * .55f, paint);
    }

    private void drawDistanceHaze(Canvas canvas, int level) {
        float top = horizon(level) - 20f;
        if (hazeShaders[level] == null) {
            hazeShaders[level] = new LinearGradient(0, top, 0, top + 330f,
                    new int[]{alpha(FOG[level], 15), alpha(FOG[level], 115),
                            alpha(FOG[level], 0)},
                    new float[]{0f, .28f, 1f}, Shader.TileMode.CLAMP);
        }
        paint.setShader(hazeShaders[level]);
        canvas.drawRect(0, top, W, top + 330f, paint);
        paint.setShader(null);
    }

    private void drawQuad(Canvas canvas, float x1, float y1, float x2, float y2,
            float x3, float y3, float x4, float y4) {
        path.reset();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.lineTo(x4, y4);
        path.close();
        boolean antialias = paint.isAntiAlias();
        paint.setAntiAlias(false);
        canvas.drawPath(path, paint);
        paint.setAntiAlias(antialias);
    }

    private void drawBridge(Canvas canvas, int level) {
        if (level != 2) return;
        float[] bridge = BearBikeBoard.bridge(level);
        float base = board.distance();
        for (int i = sampleCount - 1; i >= 1; i--) {
            float d = base + sampleDist[i];
            if (d < bridge[0] || d > bridge[1]) continue;
            if (BearBikeBoard.zoneAt(level, d) == BearBikeBoard.Zone.TUNNEL) continue;
            float fog = clamp01((sampleDist[i] - 70f) / 240f) * .8f;
            int rail = blend(0xffd9e5ef, FOG[level], fog);
            int fascia = blend(0xff394047, FOG[level], fog);
            float hFar = sampleHalf[i] * .13f + 2f;
            float hNear = sampleHalf[i - 1] * .13f + 2f;
            // Deck edge fascia.
            paint.setColor(alpha(fascia, 240));
            drawQuad(canvas, sampleX[i] - sampleHalf[i] * 1.04f, sampleY[i],
                    sampleX[i] - sampleHalf[i] * 1.04f, sampleY[i] + sampleHalf[i] * .055f,
                    sampleX[i - 1] - sampleHalf[i - 1] * 1.04f,
                    sampleY[i - 1] + sampleHalf[i - 1] * .055f,
                    sampleX[i - 1] - sampleHalf[i - 1] * 1.04f, sampleY[i - 1]);
            drawQuad(canvas, sampleX[i] + sampleHalf[i] * 1.04f, sampleY[i],
                    sampleX[i] + sampleHalf[i] * 1.04f, sampleY[i] + sampleHalf[i] * .055f,
                    sampleX[i - 1] + sampleHalf[i - 1] * 1.04f,
                    sampleY[i - 1] + sampleHalf[i - 1] * .055f,
                    sampleX[i - 1] + sampleHalf[i - 1] * 1.04f, sampleY[i - 1]);
            // Steel handrail.
            paint.setColor(alpha(rail, 230));
            drawQuad(canvas, sampleX[i] - sampleHalf[i] * 1.03f, sampleY[i] - hFar,
                    sampleX[i] - sampleHalf[i] * .965f, sampleY[i] - hFar,
                    sampleX[i - 1] - sampleHalf[i - 1] * .965f, sampleY[i - 1] - hNear,
                    sampleX[i - 1] - sampleHalf[i - 1] * 1.03f, sampleY[i - 1] - hNear);
            drawQuad(canvas, sampleX[i] + sampleHalf[i] * .965f, sampleY[i] - hFar,
                    sampleX[i] + sampleHalf[i] * 1.03f, sampleY[i] - hFar,
                    sampleX[i - 1] + sampleHalf[i - 1] * 1.03f, sampleY[i - 1] - hNear,
                    sampleX[i - 1] + sampleHalf[i - 1] * .965f, sampleY[i - 1] - hNear);
            if ((i & 3) == 0) {
                line.setColor(alpha(0xff9fb1c2, (int) (210 * (1f - fog))));
                line.setStrokeWidth(Math.max(1f, sampleHalf[i] * .012f));
                canvas.drawLine(sampleX[i] - sampleHalf[i], sampleY[i],
                        sampleX[i] - sampleHalf[i], sampleY[i] - hFar * 1.4f, line);
                canvas.drawLine(sampleX[i] + sampleHalf[i], sampleY[i],
                        sampleX[i] + sampleHalf[i], sampleY[i] - hFar * 1.4f, line);
            }
            // Suspension cables seen from the deck edge.
            if ((i & 7) == 0) {
                line.setColor(alpha(0xffb7c9d6, (int) (135 * (1f - fog))));
                line.setStrokeWidth(Math.max(.8f, sampleHalf[i] * .005f));
                canvas.drawLine(sampleX[i] - sampleHalf[i] * 1.06f, sampleY[i] - hFar * .15f,
                        sampleX[i] - sampleHalf[i] * 1.55f, sampleY[i] - hFar * 2.2f, line);
                canvas.drawLine(sampleX[i] + sampleHalf[i] * 1.06f, sampleY[i] - hFar * .15f,
                        sampleX[i] + sampleHalf[i] * 1.55f, sampleY[i] - hFar * 2.2f, line);
            }
        }
    }

    private void drawBundWall(Canvas canvas, int level) {
        float base = board.distance();
        int far = sampleCount - 1;
        for (int side = -1; side <= 1; side += 2) {
            float farX = sampleX[far] + side * sampleHalf[far] * 1.03f;
            float farY = sampleY[far];
            float nearX = sampleX[0] + side * sampleHalf[0] * 1.03f;
            float nearY = sampleY[0];
            path.reset();
            path.moveTo(farX, farY);
            path.lineTo(nearX, nearY);
            path.lineTo(side < 0 ? 0f : W, H);
            path.close();
            paint.setColor(0xff2f363f);
            canvas.drawPath(path, paint);
            // Faint horizontal stone courses.
            line.setStrokeWidth(1.1f);
            for (int k = 1; k < 4; k++) {
                float f = k / 4f;
                line.setColor(0x22161c23);
                canvas.drawLine(farX, farY + (H - farY) * f,
                        nearX, nearY + (H - nearY) * f, line);
            }
            // Solid parapet face and its top cap.
            for (int i = sampleCount - 2; i >= 1; i--) {
                if (BearBikeBoard.zoneAt(level, base + sampleDist[i])
                        == BearBikeBoard.Zone.TUNNEL) continue;
                float fog = clamp01((sampleDist[i] - 80f) / 220f) * .5f;
                float x0 = sampleX[i] + side * sampleHalf[i] * 1.01f;
                float x1 = sampleX[i] + side * sampleHalf[i] * 1.06f;
                float y = sampleY[i];
                float drop = sampleHalf[i] * .045f + 1f;
                paint.setColor(blend(0xffaab0b6, FOG[level], fog));
                drawQuad(canvas, x0, y, x1, y, x1, y - drop * 2.4f, x0, y - drop * 2.4f);
                paint.setColor(blend(0xffd3d7da, FOG[level], fog));
                drawQuad(canvas, x0, y - drop * 2.4f, x1, y - drop * 2.4f,
                        x1, y - drop * 2.8f, x0, y - drop * 2.8f);
                if ((i & 4) == 0 && sampleDist[i] > 9f) {
                    float post = Math.min(drop * 1.1f, 12f);
                    paint.setColor(blend(0xffe1e3e4, FOG[level], fog));
                    rect.set(x0 - post * .45f, y - drop * 3.8f,
                            x1 + post * .45f, y - drop * 2.2f);
                    canvas.drawRoundRect(rect, post * .35f, post * .35f, paint);
                }
            }
        }
    }

    private void drawTunnel(Canvas canvas, int level) {
        float[] ranges = BearBikeBoard.tunnels(level);
        if (ranges.length == 0) return;
        float base = board.distance();
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            float start = ranges[i], end = ranges[i + 1];
            float zEnter = start - base;
            if (zEnter > 5f && zEnter < 145f) drawPortal(canvas, level, zEnter, false);
            float zExit = end - base;
            if (zExit > 4f && zExit < 125f) drawPortal(canvas, level, zExit, true);
        }
        if (board.zone() == BearBikeBoard.Zone.TUNNEL) {
            float intensity = 1f;
            for (int i = 0; i + 1 < ranges.length; i += 2) {
                float start = ranges[i], end = ranges[i + 1];
                if (board.distance() >= start && board.distance() < end) {
                    intensity = Math.min(1f, Math.min((board.distance() - start) / 9f,
                            (end - board.distance()) / 9f));
                }
            }
            intensity = Math.max(.45f, intensity);
            int far = sampleCount - 1;
            float nearL = sampleX[0] - sampleHalf[0] * 1.02f;
            float nearR = sampleX[0] + sampleHalf[0] * 1.02f;
            float farL = sampleX[far] - sampleHalf[far] * 1.02f;
            float farR = sampleX[far] + sampleHalf[far] * 1.02f;
            float nearTop = sampleY[0] - sampleHalf[0] * 1.55f;
            float farTop = sampleY[far] - sampleHalf[far] * 1.55f;
            // Dim the outside world, then close the tunnel with opaque walls.
            paint.setColor(alpha(0x66030609, (int) (235 * intensity)));
            canvas.drawRect(0, 0, W, H, paint);
            paint.setColor(alpha(0xff14191e, (int) (250 * intensity)));
            path.reset();
            path.moveTo(0, 0);
            path.lineTo(W, 0);
            path.lineTo(farR, farTop);
            path.lineTo(farL, farTop);
            path.close();
            canvas.drawPath(path, paint);
            path.reset();
            path.moveTo(nearL, sampleY[0]);
            path.lineTo(nearL, nearTop);
            path.lineTo(farL, farTop);
            path.lineTo(farL, sampleY[far]);
            path.lineTo(0, H);
            path.close();
            canvas.drawPath(path, paint);
            path.reset();
            path.moveTo(nearR, sampleY[0]);
            path.lineTo(nearR, nearTop);
            path.lineTo(farR, farTop);
            path.lineTo(farR, sampleY[far]);
            path.lineTo(W, H);
            path.close();
            canvas.drawPath(path, paint);
            // Amber light spill on the deck.
            paint.setShader(tunnelGlow);
            canvas.drawRect(0, 0, W, H, paint);
            paint.setShader(null);
            // Ceiling lamps follow the road and perspective.
            for (int i = far; i >= 2; i -= 4) {
                if (sampleDist[i] > 145f) continue;
                float radius = Math.max(1.5f, sampleHalf[i] * .055f);
                float lx = (sampleX[i] - sampleHalf[i] + sampleX[i] + sampleHalf[i]) / 2f;
                float ly = sampleY[i] - sampleHalf[i] * 1.52f;
                paint.setColor(alpha(0xffffc46a, (int) (210 * intensity)));
                canvas.drawOval(lx - radius * 1.5f, ly - radius * .45f,
                        lx + radius * 1.5f, ly + radius * .45f, paint);
                paint.setColor(alpha(0xfffff0c0, (int) (240 * intensity)));
                canvas.drawOval(lx - radius * .55f, ly - radius * .22f,
                        lx + radius * .55f, ly + radius * .22f, paint);
            }
            // Two long reflective strips guide the eye out of the tunnel.
            line.setStrokeWidth(Math.max(1.2f, sampleHalf[0] * .006f));
            line.setColor(alpha(0x66ffd18a, (int) (140 * intensity)));
            canvas.drawLine(nearL, sampleY[0] - sampleHalf[0] * .22f,
                    farL, sampleY[far] - sampleHalf[far] * .22f, line);
            canvas.drawLine(nearR, sampleY[0] - sampleHalf[0] * .22f,
                    farR, sampleY[far] - sampleHalf[far] * .22f, line);
            // Concrete joints on both tunnel walls.
            line.setStrokeWidth(1.0f);
            line.setColor(alpha(0xff323b43, (int) (180 * intensity)));
            for (int i = far; i >= 4; i -= 6) {
                if (sampleDist[i] > 120f) continue;
                canvas.drawLine(sampleX[i] - sampleHalf[i] * 1.02f,
                        sampleY[i] - sampleHalf[i] * 1.50f,
                        sampleX[i] - sampleHalf[i] * 1.02f,
                        sampleY[i] - sampleHalf[i] * .04f, line);
                canvas.drawLine(sampleX[i] + sampleHalf[i] * 1.02f,
                        sampleY[i] - sampleHalf[i] * 1.50f,
                        sampleX[i] + sampleHalf[i] * 1.02f,
                        sampleY[i] - sampleHalf[i] * .04f, line);
            }
            // Headlight cone on the deck.
            float cx = (nearL + nearR) / 2f;
            paint.setShader(new RadialGradient(cx, sampleY[0] - 80f,
                    Math.max(260f, sampleHalf[0] * 1.35f),
                    new int[]{0x44fff0cf, 0x18ffe2a8, 0x00000000},
                    new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, W, H, paint);
            paint.setShader(null);
        }
    }

    private void drawPortal(Canvas canvas, int level, float z, boolean exit) {
        float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
        float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
        float half = W * ROAD_SCALE[level] * p;
        float x = W / 2f + (BearBikeBoard.roadOffset(level, board.distance() + z)
                - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD);
        float top = y - half * 1.42f;
        float width = half * 1.18f;
        path.reset();
        path.moveTo(x - width, y + 2f);
        path.lineTo(x - width, top + half * .52f);
        path.quadTo(x - width, top, x, top);
        path.quadTo(x + width, top, x + width, top + half * .52f);
        path.lineTo(x + width, y + 2f);
        path.close();
        if (exit) {
            paint.setShader(new RadialGradient(x, y - half * .35f, half * 1.7f,
                    new int[]{0xfffff4d8, 0xccffe3a0, 0x12000000},
                    new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawPath(path, paint);
            paint.setShader(null);
        } else {
            paint.setColor(0xff0a0d11);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, half * .07f));
            paint.setColor(0xff7a776e);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeWidth(Math.max(1.2f, half * .022f));
            paint.setColor(0xffffc94d);
            path2.reset();
            path2.moveTo(x - width * .94f, y - half * .06f);
            path2.lineTo(x - width * .94f, top + half * .54f);
            path2.quadTo(x - width * .94f, top + half * .08f, x, top + half * .08f);
            path2.quadTo(x + width * .94f, top + half * .08f,
                    x + width * .94f, top + half * .54f);
            path2.lineTo(x + width * .94f, y - half * .06f);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawPath(path2, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawTrackObjects(Canvas canvas, int level) {
        float base = board.distance();
        for (int i = board.obstacleCount() - 1; i >= 0; i--) {
            if (board.obstacleGone(i)) continue;
            float z = board.obstacleZ(i) - base;
            if (z < 3f || z > 195f) continue;
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
            float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
            float half = W * ROAD_SCALE[level] * p;
            float x = W / 2f + (BearBikeBoard.roadOffset(level, board.obstacleZ(i))
                    - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD)
                    + board.obstacleLane(i) * half;
            float size = Math.max(7f, 155f * half / (W * ROAD_SCALE[level] * .92f));
            float fog = clamp01((z - 60f) / 170f) * .55f;
            drawObstacle(canvas, level, board.obstacleType(i), x, y, size, fog);
        }
        for (int i = board.pickupCount() - 1; i >= 0; i--) {
            if (board.pickupTaken(i)) continue;
            float z = board.pickupZ(i) - base;
            if (z < 3f || z > 175f) continue;
            float p = CAMERA_DEPTH / (CAMERA_DEPTH + z);
            float y = horizon(level) + (H * 1.045f - horizon(level)) * p;
            float half = W * ROAD_SCALE[level] * p;
            float x = W / 2f + (BearBikeBoard.roadOffset(level, board.pickupZ(i))
                    - board.playerX() * ROAD_HALF_WORLD * .52f) * (half / ROAD_HALF_WORLD)
                    + board.pickupLane(i) * half;
            float size = Math.max(5f, 46f * half / (W * ROAD_SCALE[level] * .92f));
            float bob = (float) Math.sin(clock * 4f + i) * size * .18f;
            paint.setColor(0x66ffd166);
            canvas.drawCircle(x, y - size * 1.4f + bob, size * 1.45f, paint);
            drawHoney(canvas, x, y - size * 1.1f + bob, size,
                    clamp01((z - 50f) / 180f) * .4f);
        }
    }

    private void drawObstacle(Canvas canvas, int level, int type, float x, float y,
            float size, float fog) {
        paint.setColor(alpha(0x66000000, (int) (150 * (1f - fog))));
        canvas.drawOval(x - size * .58f, y - size * .11f,
                x + size * .58f, y + size * .11f, paint);
        int main = blend(obstacleColor(level, type), FOG[level], fog);
        int dark = darken(main, .32f);
        int light = lighten(main, .20f);
        switch (level) {
            case 0:
                if (type == 1) {
                    paint.setColor(blend(0xff3f7d48, FOG[level], fog));
                    rect.set(x - size * .16f, y - size * 1.35f,
                            x + size * .16f, y - size * .05f);
                    canvas.drawRoundRect(rect, size * .14f, size * .14f, paint);
                    paint.setColor(blend(0xff2f6339, FOG[level], fog));
                    rect.set(x - size * .38f, y - size * 1.10f, x - size * .10f,
                            y - size * .86f);
                    canvas.drawRoundRect(rect, size * .10f, size * .10f, paint);
                    rect.set(x + size * .10f, y - size * 1.18f, x + size * .38f,
                            y - size * .94f);
                    canvas.drawRoundRect(rect, size * .10f, size * .10f, paint);
                } else if (type == 2) {
                    paint.setColor(main);
                    rect.set(x - size * .40f, y - size * .90f,
                            x + size * .40f, y);
                    canvas.drawRoundRect(rect, size * .05f, size * .05f, paint);
                    paint.setColor(dark);
                    canvas.drawRect(x - size * .40f, y - size * .22f,
                            x + size * .40f, y, paint);
                    line.setColor(alpha(light, 160));
                    line.setStrokeWidth(size * .04f);
                    canvas.drawLine(x - size * .40f, y - size * .64f,
                            x + size * .40f, y - size * .64f, line);
                } else {
                    paint.setColor(main);
                    path.reset();
                    path.moveTo(x - size * .50f, y);
                    path.lineTo(x - size * .34f, y - size * .52f);
                    path.lineTo(x - size * .05f, y - size * .78f);
                    path.lineTo(x + size * .34f, y - size * .56f);
                    path.lineTo(x + size * .50f, y);
                    path.close();
                    canvas.drawPath(path, paint);
                    paint.setColor(light);
                    path.reset();
                    path.moveTo(x - size * .24f, y - size * .42f);
                    path.lineTo(x - size * .04f, y - size * .62f);
                    path.lineTo(x + size * .17f, y - size * .47f);
                    path.close();
                    canvas.drawPath(path, paint);
                }
                break;
            case 1:
                if (type == 1) {
                    paint.setColor(main);
                    canvas.drawCircle(x, y - size * .55f, size * .45f, paint);
                    paint.setColor(light);
                    canvas.drawCircle(x - size * .14f, y - size * .70f,
                            size * .17f, paint);
                    paint.setColor(blend(0xfff5f1e6, FOG[level], fog));
                    canvas.drawCircle(x + size * .14f, y - size * .55f,
                            size * .13f, paint);
                    paint.setColor(blend(0xffe8604c, FOG[level], fog));
                    canvas.drawCircle(x + size * .14f, y - size * .55f,
                            size * .07f, paint);
                } else if (type == 2) {
                    paint.setColor(main);
                    canvas.drawCircle(x - size * .18f, y - size * .20f,
                            size * .26f, paint);
                    canvas.drawCircle(x + size * .24f, y - size * .20f,
                            size * .26f, paint);
                    canvas.drawCircle(x + size * .03f, y - size * .42f,
                            size * .26f, paint);
                } else if (type == 3) {
                    paint.setColor(main);
                    canvas.drawOval(x - size * .45f, y - size * .42f,
                            x + size * .45f, y - size * .06f, paint);
                    line.setColor(dark);
                    line.setStrokeWidth(size * .06f);
                    for (int leg = -1; leg <= 1; leg += 2) {
                        canvas.drawLine(x + leg * size * .30f, y - size * .18f,
                                x + leg * size * .55f, y - size * .02f, line);
                    }
                    paint.setColor(blend(0xff1a1c20, FOG[level], fog));
                    canvas.drawCircle(x - size * .17f, y - size * .32f,
                            size * .07f, paint);
                    canvas.drawCircle(x + size * .17f, y - size * .32f,
                            size * .07f, paint);
                } else {
                    paint.setColor(main);
                    path.reset();
                    path.moveTo(x - size * .30f, y - size * .82f);
                    path.lineTo(x + size * .30f, y - size * .82f);
                    path.lineTo(x + size * .18f, y);
                    path.lineTo(x - size * .18f, y);
                    path.close();
                    canvas.drawPath(path, paint);
                    paint.setColor(blend(0xfffff3dd, FOG[level], fog));
                    canvas.drawRect(x - size * .31f, y - size * .82f,
                            x + size * .31f, y - size * .72f, paint);
                }
                break;
            case 2:
                if (type == 2) {
                    paint.setColor(main);
                    rect.set(x - size * .34f, y - size * .95f,
                            x + size * .34f, y - size * .04f);
                    canvas.drawRoundRect(rect, size * .07f, size * .07f, paint);
                    paint.setColor(blend(0xffffc94d, FOG[level], fog));
                    canvas.drawRect(x - size * .34f, y - size * .56f,
                            x + size * .34f, y - size * .46f, paint);
                } else if (type == 1) {
                    paint.setColor(main);
                    path.reset();
                    path.moveTo(x - size * .28f, y - size * .82f);
                    path.lineTo(x + size * .28f, y - size * .82f);
                    path.lineTo(x + size * .18f, y);
                    path.lineTo(x - size * .18f, y);
                    path.close();
                    canvas.drawPath(path, paint);
                    paint.setColor(blend(0xfffff3dd, FOG[level], fog));
                    canvas.drawRect(x - size * .29f, y - size * .82f,
                            x + size * .29f, y - size * .70f, paint);
                } else {
                    paint.setColor(main);
                    rect.set(x - size * .52f, y - size * .72f,
                            x + size * .52f, y - size * .10f);
                    canvas.drawRoundRect(rect, size * .06f, size * .06f, paint);
                    paint.setColor(blend(0xffe94f4f, FOG[level], fog));
                    for (int stripe = -2; stripe <= 2; stripe++) {
                        float sx = x + stripe * size * .18f;
                        canvas.drawRect(sx - size * .04f, y - size * .70f,
                                sx + size * .04f, y - size * .12f, paint);
                    }
                }
                break;
            default:
                if (type == 1) {
                    paint.setColor(main);
                    rect.set(x - size * .32f, y - size * .86f,
                            x + size * .32f, y - size * .04f);
                    canvas.drawRoundRect(rect, size * .06f, size * .06f, paint);
                    paint.setColor(blend(0xff4a4f58, FOG[level], fog));
                    canvas.drawRect(x - size * .38f, y - size * .94f,
                            x + size * .38f, y - size * .84f, paint);
                } else if (type == 2) {
                    paint.setColor(main);
                    path.reset();
                    path.moveTo(x - size * .27f, y - size * .82f);
                    path.lineTo(x + size * .27f, y - size * .82f);
                    path.lineTo(x + size * .17f, y);
                    path.lineTo(x - size * .17f, y);
                    path.close();
                    canvas.drawPath(path, paint);
                    paint.setColor(blend(0xfffff3dd, FOG[level], fog));
                    canvas.drawRect(x - size * .28f, y - size * .82f,
                            x + size * .28f, y - size * .70f, paint);
                } else {
                    paint.setColor(main);
                    rect.set(x - size * .50f, y - size * .68f,
                            x + size * .50f, y - size * .10f);
                    canvas.drawRoundRect(rect, size * .05f, size * .05f, paint);
                    paint.setColor(blend(0xffffd166, FOG[level], fog));
                    canvas.drawRect(x - size * .50f, y - size * .68f,
                            x + size * .50f, y - size * .58f, paint);
                    paint.setColor(blend(0xffe7edf3, FOG[level], fog));
                    canvas.drawRect(x - size * .36f, y - size * .45f,
                            x + size * .36f, y - size * .22f, paint);
                }
                break;
        }
    }

    private int obstacleColor(int level, int type) {
        switch (level) {
            case 0:
                return type == 1 ? 0xff3f7d48 : type == 2 ? 0xffb6814d : 0xff8b7762;
            case 1:
                return type == 1 ? 0xffe94f4f : type == 2 ? 0xffd8a45c : 0xffe67b45;
            case 2:
                return type == 2 ? 0xff8b6f4a : type == 1 ? 0xffe8763f : 0xffd9a94c;
            default:
                return type == 1 ? 0xff4d5662 : type == 2 ? 0xffe8763f : 0xff58616e;
        }
    }

    private void drawHoney(Canvas canvas, float x, float y, float size, float fog) {
        int gold = blend(0xfff2b53c, FOG[0], fog);
        paint.setColor(alpha(0xffffe9a8, 150));
        canvas.drawCircle(x, y, size * 1.05f, paint);
        paint.setColor(gold);
        path.reset();
        path.moveTo(x - size * .50f, y - size * .72f);
        path.lineTo(x + size * .50f, y - size * .72f);
        path.lineTo(x + size * .42f, y + size * .55f);
        path.quadTo(x + size * .38f, y + size * .80f, x, y + size * .80f);
        path.quadTo(x - size * .38f, y + size * .80f, x - size * .42f, y + size * .55f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xfffff3c9);
        rect.set(x - size * .50f, y - size * .96f, x + size * .50f, y - size * .66f);
        canvas.drawRoundRect(rect, size * .08f, size * .08f, paint);
        paint.setColor(0xffffe08a);
        canvas.drawRect(x - size * .27f, y - size * .35f,
                x + size * .27f, y + size * .20f, paint);
        paint.setColor(0xff9c5b18);
        canvas.drawCircle(x, y - size * .08f, size * .10f, paint);
        line.setColor(0xffffffff);
        line.setStrokeWidth(size * .06f);
        canvas.drawLine(x - size * .36f, y - size * .55f,
                x - size * .36f, y - size * .15f, line);
    }

    // --- player ----------------------------------------------------------

    private void drawPlayer(Canvas canvas, int level) {
        float camX = board.playerX() * ROAD_HALF_WORLD * .52f;
        float d = 2.2f;
        float p = CAMERA_DEPTH / (CAMERA_DEPTH + d);
        float half = W * ROAD_SCALE[level] * p;
        float x = W / 2f + (board.playerX() * ROAD_HALF_WORLD - camX)
                * (half / ROAD_HALF_WORLD);
        float ground = H * .912f + (float) Math.sin(wheelAngle * 1.7f) * 1.4f
                + shake * 8f;
        playerScreenX = x;
        playerGroundY = ground;
        float speedNorm = clamp01((board.speed() - 30f) / 190f);
        float tilt = board.steer() * .16f + board.curve() * .10f;
        ensureRider();
        if (rider != null) {
            float spriteH = 640f + (board.boosting() ? 6f : 0f);
            float spriteW = spriteH * rider.getWidth() / rider.getHeight();
            float anchorX = .46973056f;
            float anchorTop = (1f - .09321319f) * spriteH;
            paint.setColor(0x66060a0e);
            canvas.drawOval(x - 132f, ground - 10f, x + 132f, ground + 42f, paint);
            canvas.save();
            canvas.translate(x, ground);
            canvas.rotate(tilt * 10f);
            dst.set(-anchorX * spriteW, -anchorTop,
                    -anchorX * spriteW + spriteW, -anchorTop + spriteH);
            canvas.drawBitmap(rider, null, dst, photoPaint);
            canvas.restore();
        } else {
            drawBearBike(canvas, x, ground, .66f, tilt, wheelAngle, speedNorm,
                    board.boosting(), board.throttle() < 0);
        }
        if (bellPulse > 0f) {
            line.setColor(alpha(0xffffe08a, (int) (200 * bellPulse)));
            line.setStrokeWidth(3f);
            float pulse = (1f - bellPulse) * 100f + 28f;
            canvas.drawCircle(x + 58f, ground - 470f, pulse, line);
        }
    }

    private void drawBearBike(Canvas canvas, float x, float ground, float scale,
            float tilt, float wheel, float speedNorm, boolean boosting, boolean brake) {
        canvas.save();
        canvas.translate(x, ground);
        canvas.scale(scale, scale);
        canvas.rotate(tilt * 12f);
        // Shadow.
        paint.setColor(0x66060a0e);
        canvas.drawOval(-125f, -5f, 125f, 44f, paint);
        // Speed streaks.
        if (speedNorm > .25f || boosting) {
            line.setColor(alpha(0xfffff4d2, (int) ((boosting ? 150 : 55) * speedNorm)));
            line.setStrokeWidth(2.2f);
            for (int i = 0; i < 6; i++) {
                float sx = -145f - i * 14f;
                float sy = -190f + i * 38f;
                canvas.drawLine(sx, sy, sx - 45f - speedNorm * 55f, sy - 4f, line);
            }
        }
        // Rear wheel.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(24f);
        paint.setColor(0xff161b1f);
        canvas.drawCircle(0f, -82f, 77f, paint);
        paint.setStrokeWidth(8f);
        paint.setColor(0xffb8c3c9);
        canvas.drawCircle(0f, -82f, 60f, paint);
        canvas.save();
        canvas.translate(0f, -82f);
        canvas.rotate((float) Math.toDegrees(wheel) * 1.9f);
        line.setColor(0xff8e9aa1);
        line.setStrokeWidth(2.4f);
        for (int i = 0; i < 8; i++) {
            float angle = (float) (i * Math.PI / 4);
            canvas.drawLine(0f, 0f, (float) Math.cos(angle) * 55f,
                    (float) Math.sin(angle) * 55f, line);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff39464d);
        canvas.drawCircle(0f, 0f, 12f, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
        // Frame.
        paint.setColor(0xff2c7b73);
        rect.set(-12f, -250f, 12f, -80f);
        canvas.drawRoundRect(rect, 10f, 10f, paint);
        line.setColor(0xff3fa99d);
        line.setStrokeWidth(13f);
        line.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(0f, -240f, -58f, -120f, line);
        canvas.drawLine(0f, -240f, 58f, -120f, line);
        canvas.drawLine(-58f, -120f, 0f, -82f, line);
        canvas.drawLine(58f, -120f, 0f, -82f, line);
        // Pedals and feet.
        line.setColor(0xffd8a052);
        line.setStrokeWidth(15f);
        canvas.drawLine(-35f, -118f, -48f, -92f, line);
        canvas.drawLine(35f, -118f, 48f, -92f, line);
        paint.setColor(0xff6d4024);
        canvas.drawOval(-62f, -102f, -30f, -80f, paint);
        canvas.drawOval(30f, -102f, 62f, -80f, paint);
        // Seat.
        paint.setColor(0xff171d22);
        rect.set(-55f, -274f, 55f, -246f);
        canvas.drawRoundRect(rect, 14f, 14f, paint);
        // Bear torso.
        paint.setColor(0xff9a5f35);
        path.reset();
        path.moveTo(-88f, -390f);
        path.quadTo(-100f, -280f, -60f, -250f);
        path.lineTo(60f, -250f);
        path.quadTo(100f, -280f, 88f, -390f);
        path.quadTo(0f, -440f, -88f, -390f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xffb87b4a);
        path.reset();
        path.moveTo(-52f, -376f);
        path.quadTo(-58f, -298f, -34f, -268f);
        path.lineTo(34f, -268f);
        path.quadTo(58f, -298f, 52f, -376f);
        path.quadTo(0f, -402f, -52f, -376f);
        path.close();
        canvas.drawPath(path, paint);
        // Reflective vest.
        paint.setColor(0xffe3b34a);
        path.reset();
        path.moveTo(-72f, -370f);
        path.lineTo(-58f, -290f);
        path.lineTo(58f, -290f);
        path.lineTo(72f, -370f);
        path.quadTo(0f, -404f, -72f, -370f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xfff6df9a);
        canvas.drawRect(-62f, -344f, 62f, -330f, paint);
        // Arms to handlebars.
        line.setColor(0xff9a5f35);
        line.setStrokeWidth(30f);
        line.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(-70f, -358f, -108f, -300f, line);
        canvas.drawLine(70f, -358f, 108f, -300f, line);
        paint.setColor(0xff6d4024);
        canvas.drawCircle(-110f, -298f, 17f, paint);
        canvas.drawCircle(110f, -298f, 17f, paint);
        // Handlebar.
        line.setColor(0xff20282d);
        line.setStrokeWidth(12f);
        canvas.drawLine(-128f, -300f, 128f, -300f, line);
        paint.setColor(0xff151a1e);
        rect.set(-144f, -310f, -112f, -292f);
        canvas.drawRoundRect(rect, 8f, 8f, paint);
        rect.set(112f, -310f, 144f, -292f);
        canvas.drawRoundRect(rect, 8f, 8f, paint);
        // Tail and rear light.
        paint.setColor(0xff8a512b);
        canvas.drawCircle(-76f, -286f, 22f, paint);
        paint.setColor(brake ? 0xffff3b30 : 0xffb52720);
        canvas.drawCircle(0f, -262f, 10f, paint);
        if (brake) {
            paint.setColor(0x55ff4b3b);
            canvas.drawCircle(0f, -262f, 24f, paint);
        }
        // Head.
        paint.setColor(0xff9a5f35);
        canvas.drawCircle(0f, -492f, 78f, paint);
        canvas.drawCircle(-63f, -554f, 31f, paint);
        canvas.drawCircle(63f, -554f, 31f, paint);
        paint.setColor(0xffb87b4a);
        canvas.drawCircle(-63f, -554f, 17f, paint);
        canvas.drawCircle(63f, -554f, 17f, paint);
        // Helmet.
        paint.setColor(0xff4fc9b8);
        path.reset();
        path.moveTo(-82f, -505f);
        path.quadTo(-78f, -584f, 0f, -592f);
        path.quadTo(78f, -584f, 82f, -505f);
        path.quadTo(0f, -530f, -82f, -505f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xffeaf7f2);
        rect.set(-7f, -588f, 7f, -512f);
        canvas.drawRect(rect, paint);
        paint.setColor(0xff2e8f85);
        rect.set(-84f, -510f, 84f, -498f);
        canvas.drawRoundRect(rect, 5f, 5f, paint);
        // Scarf.
        paint.setColor(0xffe7b33d);
        rect.set(-54f, -438f, 54f, -410f);
        canvas.drawRoundRect(rect, 12f, 12f, paint);
        path.reset();
        if (boosting) {
            path.moveTo(-50f, -430f);
            path.quadTo(-130f, -470f, -200f, -438f);
            path.lineTo(-192f, -420f);
            path.quadTo(-120f, -440f, -52f, -410f);
        } else {
            path.moveTo(-50f, -432f);
            path.quadTo(-105f, -452f, -142f, -420f);
            path.lineTo(-134f, -404f);
            path.quadTo(-96f, -424f, -52f, -412f);
        }
        path.close();
        canvas.drawPath(path, paint);
        // Ears highlight and helmet sheen.
        paint.setColor(0x55ffffff);
        canvas.drawOval(-62f, -584f, -8f, -552f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    // --- speed lines, particles, effects ---------------------------------

    private void drawSpeedLines(Canvas canvas, int level) {
        if (host.phase() != 1 || board.speed() < 120f) return;
        float intensity = clamp01((board.speed() - 110f) / 110f);
        if (board.boosting()) intensity = Math.min(1f, intensity + .5f);
        int count = (int) (10 + intensity * 18);
        line.setStrokeWidth(1.5f + intensity * 2f);
        for (int i = 0; i < count; i++) {
            double angle = (i * 2.399 + clock * .22) % (Math.PI * 2);
            float radius = 380f + (i % 5) * 95f + intensity * 80f;
            float x1 = W / 2f + (float) Math.cos(angle) * radius;
            float y1 = horizon(level) + (float) Math.sin(angle) * radius * .55f;
            float x2 = W / 2f + (float) Math.cos(angle) * (radius + 70f * intensity);
            float y2 = horizon(level) + (float) Math.sin(angle)
                    * (radius + 70f * intensity) * .55f;
            line.setColor(alpha(0xffeaf6ff, (int) (22 + 36 * intensity)));
            canvas.drawLine(x1, y1, x2, y2, line);
        }
    }

    private void spawnDust() {
        Particle particle = new Particle();
        particle.x = playerScreenX + (random.nextFloat() - .5f) * 80f;
        particle.y = playerGroundY - 50f + random.nextFloat() * 30f;
        particle.vx = (random.nextFloat() - .5f) * 90f;
        particle.vy = -20f - random.nextFloat() * 40f;
        particle.gravity = 30f;
        particle.life = particle.maxLife = .45f + random.nextFloat() * .3f;
        particle.size = 5f + random.nextFloat() * 9f;
        particle.color = 0x88c8a46e;
        particles.add(particle);
    }

    void fxHoney(int points, int combo) {
        for (int i = 0; i < 14; i++) {
            Particle particle = new Particle();
            double angle = random.nextDouble() * Math.PI * 2;
            float speed = 80f + random.nextFloat() * 150f;
            particle.x = playerScreenX + (float) Math.cos(angle) * 60f;
            particle.y = playerGroundY - 320f + (float) Math.sin(angle) * 60f;
            particle.vx = (float) Math.cos(angle) * speed;
            particle.vy = (float) Math.sin(angle) * speed - 80f;
            particle.gravity = 330f;
            particle.life = particle.maxLife = .55f + random.nextFloat() * .35f;
            particle.size = 4f + random.nextFloat() * 7f;
            particle.color = i % 3 == 0 ? 0xfffff1b8 : 0xffffc94d;
            particles.add(particle);
        }
        Floater floater = new Floater();
        floater.text = "+" + points;
        floater.x = playerScreenX + 80f;
        floater.y = playerGroundY - 390f;
        floater.life = floater.maxLife = 1.1f;
        floater.color = GOLD;
        floater.size = 34f;
        floaters.add(floater);
        if (combo >= 2) {
            Floater comboText = new Floater();
            comboText.text = host.text(R.string.bear_bike_combo, combo);
            comboText.x = playerScreenX;
            comboText.y = playerGroundY - 455f;
            comboText.life = comboText.maxLife = 1.2f;
            comboText.color = 0xffffe08a;
            comboText.size = 26f;
            floaters.add(comboText);
        }
    }

    void fxCrash(int heartsLeft) {
        shake = 1f;
        flash = 1f;
        flashColor = 0xffff4b3b;
        for (int i = 0; i < 26; i++) {
            Particle particle = new Particle();
            double angle = random.nextDouble() * Math.PI * 2;
            float speed = 120f + random.nextFloat() * 320f;
            particle.x = playerScreenX + (random.nextFloat() - .5f) * 100f;
            particle.y = playerGroundY - 150f;
            particle.vx = (float) Math.cos(angle) * speed;
            particle.vy = (float) Math.sin(angle) * speed - 120f;
            particle.gravity = 560f;
            particle.life = particle.maxLife = .5f + random.nextFloat() * .5f;
            particle.size = 3f + random.nextFloat() * 8f;
            particle.color = i % 4 == 0 ? 0xfffff0cf : 0xffff6b4f;
            particles.add(particle);
        }
        Ring ring = new Ring();
        ring.x = playerScreenX;
        ring.y = playerGroundY - 120f;
        ring.life = ring.maxLife = .55f;
        ring.radius = 50f;
        ring.width = 8f;
        ring.color = 0xffff6b4f;
        rings.add(ring);
    }

    void fxCheckpoint(int index) {
        Ring ring = new Ring();
        ring.x = W / 2f;
        ring.y = H * .58f;
        ring.life = ring.maxLife = .8f;
        ring.radius = 80f;
        ring.width = 7f;
        ring.color = GOLD;
        rings.add(ring);
        postCallout(host.text(R.string.bear_bike_checkpoint, index), "", GOLD);
    }

    void fxZone(BearBikeBoard.Zone zone, boolean entered) {
        if (zone == BearBikeBoard.Zone.TUNNEL) {
            postCallout(host.text(entered ? R.string.bear_bike_zone_tunnel
                    : R.string.bear_bike_zone_tunnel_exit), "", 0xffffc46a);
        } else if (zone == BearBikeBoard.Zone.BRIDGE) {
            postCallout(host.text(entered ? R.string.bear_bike_zone_bridge
                    : R.string.bear_bike_zone_bridge_exit), "", 0xff9cdeff);
        }
    }

    void fxFinish() {
        flash = 1f;
        flashColor = 0xffffd166;
        for (int i = 0; i < 60; i++) {
            Particle particle = new Particle();
            particle.x = random.nextFloat() * W;
            particle.y = -40f - random.nextFloat() * 260f;
            particle.vx = (random.nextFloat() - .5f) * 80f;
            particle.vy = 90f + random.nextFloat() * 170f;
            particle.gravity = 75f;
            particle.life = particle.maxLife = 1.2f + random.nextFloat() * 1.1f;
            particle.size = 5f + random.nextFloat() * 8f;
            particle.spin = (random.nextFloat() - .5f) * 8f;
            particle.color = i % 3 == 0 ? 0xffff7e9d
                    : i % 3 == 1 ? 0xff63e6d2 : 0xffffd166;
            particles.add(particle);
        }
    }

    void fxFail() {
        flash = 1f;
        flashColor = 0xffb52b3a;
        shake = .8f;
    }

    void fxBell() {
        bellPulse = 1f;
    }

    void fxTitleSelection() {
        titlePulse = 0f;
    }

    private void postCallout(String title, String sub, int color) {
        Callout callout = new Callout();
        callout.title = title;
        callout.sub = sub;
        callout.color = color;
        if (calloutLife > .7f) {
            pendingCallout = callout;
        } else {
            calloutTitle = title;
            calloutSub = sub;
            calloutColor = color;
            calloutLife = 2.2f;
        }
    }

    private void drawParticles(Canvas canvas) {
        for (Particle particle : particles) {
            float alpha = clamp01(particle.life / particle.maxLife);
            paint.setColor(alpha(particle.color, (int) (255 * alpha)));
            canvas.drawCircle(particle.x, particle.y, particle.size * (.5f + alpha * .6f),
                    paint);
        }
        for (Ring ring : rings) {
            float alpha = clamp01(ring.life / ring.maxLife);
            line.setColor(alpha(ring.color, (int) (240 * alpha)));
            line.setStrokeWidth(ring.width * alpha + .5f);
            float radius = ring.radius + (1f - alpha) * 150f;
            canvas.drawCircle(ring.x, ring.y, radius, line);
        }
    }

    private void drawFloaters(Canvas canvas) {
        for (Floater floater : floaters) {
            float alpha = clamp01(floater.life / floater.maxLife);
            text(canvas, floater.text, floater.x, floater.y, floater.size,
                    alpha(floater.color, (int) (255 * alpha)), true, Paint.Align.CENTER);
        }
    }

    private void drawEffects(Canvas canvas) {
        if (flash > 0f) {
            paint.setShader(null);
            paint.setColor(alpha(flashColor, (int) (Math.min(1f, flash * .55f) * 255)));
            canvas.drawRect(0, 0, W, H, paint);
        }
    }

    // --- HUD -------------------------------------------------------------

    private void drawHud(Canvas canvas) {
        if (host.intro() > .65f) return;
        float alpha = clamp01((1.25f - host.intro()) / .55f);
        alpha = Math.min(1f, alpha);
        int level = board.level();
        // Level badge.
        panel(canvas, 34, 26, 506, 92, 22, alpha(PANEL, (int) (235 * alpha)), BORDER);
        text(canvas, host.text(R.string.bear_bike_level_of, level + 1, LEVELS),
                58, 66, 22, alpha(MUTED, (int) (255 * alpha)), true, Paint.Align.LEFT);
        text(canvas, host.levelName(level), 58, 102, 30,
                alpha(TEXT, (int) (255 * alpha)), true, Paint.Align.LEFT);
        text(canvas, host.levelEnglish(level), 520, 96, 15,
                alpha(ACCENT[level], (int) (230 * alpha)), false, Paint.Align.RIGHT);
        // Progress.
        float px = 604, py = 44, pw = 700, ph = 18;
        panel(canvas, px - 18, 26, pw + 36, 92, 22, alpha(PANEL, (int) (225 * alpha)), BORDER);
        paint.setColor(alpha(0xff273545, (int) (230 * alpha)));
        rect.set(px, py, px + pw, py + ph);
        canvas.drawRoundRect(rect, 9, 9, paint);
        paint.setColor(alpha(GOLD, (int) (245 * alpha)));
        rect.set(px, py, px + pw * board.progress(), py + ph);
        canvas.drawRoundRect(rect, 9, 9, paint);
        for (int i = 1; i <= 2; i++) {
            float mx = px + pw * i / 3f;
            paint.setColor(alpha(0xfff5f8ff, (int) (230 * alpha)));
            canvas.drawRect(mx - 1.5f, py - 5, mx + 1.5f, py + ph + 5, paint);
        }
        text(canvas, host.text(R.string.bear_bike_distance_progress,
                        Math.round(board.distance()), Math.round(board.goal())),
                604, 100, 19, alpha(MUTED, (int) (255 * alpha)), false, Paint.Align.LEFT);
        // Score.
        panel(canvas, 1366, 26, 520, 92, 22, alpha(PANEL, (int) (235 * alpha)), BORDER);
        text(canvas, host.text(R.string.bear_bike_score), 1392, 64, 19,
                alpha(MUTED, (int) (255 * alpha)), false, Paint.Align.LEFT);
        text(canvas, group(board.score()), 1392, 104, 34,
                alpha(TEXT, (int) (255 * alpha)), true, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_time), 1858, 52, 14,
                alpha(MUTED, (int) (225 * alpha)), false, Paint.Align.RIGHT);
        text(canvas, host.formatSeconds((int) board.time()), 1858, 80, 22,
                alpha(TEXT, (int) (255 * alpha)), true, Paint.Align.RIGHT);
        if (board.combo() >= 2) {
            text(canvas, host.text(R.string.bear_bike_combo, board.combo()),
                    1858, 103, 24, alpha(GOLD, (int) (255 * alpha)),
                    true, Paint.Align.RIGHT);
        }
        // Hearts and honey energy.
        panel(canvas, 34, 948, 620, 98, 22, alpha(PANEL, (int) (225 * alpha)), BORDER);
        for (int i = 0; i < BearBikeBoard.MAX_HEARTS; i++) {
            drawHeart(canvas, 74 + i * 48, 986, 17,
                    i < board.hearts() ? CORAL : 0x55343a45);
        }
        text(canvas, host.text(R.string.bear_bike_honey), 232, 986, 19,
                alpha(MUTED, (int) (255 * alpha)), false, Paint.Align.LEFT);
        paint.setColor(alpha(0xff2b3644, (int) (235 * alpha)));
        rect.set(292, 972, 536, 992);
        canvas.drawRoundRect(rect, 10, 10, paint);
        paint.setColor(alpha(0xffffb52e, (int) (250 * alpha)));
        rect.set(292, 972, 292 + 244 * board.energy(), 992);
        canvas.drawRoundRect(rect, 10, 10, paint);
        text(canvas, board.energy() > .55f
                        ? host.text(R.string.bear_bike_boost_ready)
                        : host.text(R.string.bear_bike_boost_charging),
                620, 992, 18, alpha(board.energy() > .55f ? MINT : MUTED,
                        (int) (255 * alpha)), true, Paint.Align.RIGHT);
        // Speedometer.
        float sx = 1716, sy = 918;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(15f);
        paint.setColor(alpha(0xff26323f, (int) (245 * alpha)));
        rect.set(sx - 104, sy - 104, sx + 104, sy + 104);
        canvas.drawArc(rect, 150f, 240f, false, paint);
        float speedFraction = clamp01((displaySpeed - 20f) / 210f);
        paint.setColor(alpha(board.boosting() ? 0xffffb52e : ACCENT[level],
                (int) (255 * alpha)));
        canvas.drawArc(rect, 150f, 240f * speedFraction, false, paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, host.text(R.string.bear_bike_speed, Math.round(displaySpeed)),
                sx, sy + 4, 50, alpha(TEXT, (int) (255 * alpha)), true, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_kmh), sx, sy + 38, 18,
                alpha(MUTED, (int) (255 * alpha)), false, Paint.Align.CENTER);
        // Wind and road warnings.
        if (Math.abs(board.wind()) > .15f && board.zone() != BearBikeBoard.Zone.TUNNEL) {
            text(canvas, host.text(board.wind() < 0
                            ? R.string.bear_bike_wind_left : R.string.bear_bike_wind_right),
                    W / 2f, 176, 26, alpha(0xff9cdeff, (int) (245 * alpha)),
                    true, Paint.Align.CENTER);
        }
        if (board.offroad() && host.phase() == 1) {
            text(canvas, host.text(R.string.bear_bike_offroad), W / 2f, 884, 26,
                    alpha(CORAL, (int) (250 * alpha)), true, Paint.Align.CENTER);
        }
        float remaining = board.goal() - board.distance();
        if (remaining > 0f && remaining < 160f) {
            text(canvas, host.text(R.string.bear_bike_last_meters,
                            Math.round(remaining)), W / 2f, 218, 24,
                    alpha(GOLD, (int) (245 * alpha)), true, Paint.Align.CENTER);
        }
        if (host.intro() <= 0f) {
            text(canvas, host.text(R.string.bear_bike_controls_play), W / 2f, 1040,
                    17, alpha(0xccd8e2ee, (int) (235 * alpha)), false, Paint.Align.CENTER);
        }
    }

    private void drawHeart(Canvas canvas, float x, float y, float size, int color) {
        path.reset();
        path.moveTo(x, y + size * .85f);
        path.cubicTo(x - size * 1.5f, y - size * .15f, x - size * .75f, y - size * 1.2f,
                x, y - size * .45f);
        path.cubicTo(x + size * .75f, y - size * 1.2f, x + size * 1.5f, y - size * .15f,
                x, y + size * .85f);
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawCallout(Canvas canvas) {
        if (calloutLife <= 0f) return;
        float fade = Math.min(1f, calloutLife / .3f);
        if (host.intro() > .2f) return;
        float y = 276f;
        paint.setColor(alpha(0xe6131b24, (int) (235 * fade)));
        rect.set(W / 2f - 280, y - 48, W / 2f + 280, y + (calloutSub.isEmpty() ? 18 : 48));
        canvas.drawRoundRect(rect, 22, 22, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(alpha(calloutColor, (int) (220 * fade)));
        canvas.drawRoundRect(rect, 22, 22, paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, calloutTitle, W / 2f, y - 2, 28,
                alpha(calloutColor, (int) (255 * fade)), true, Paint.Align.CENTER);
        if (!calloutSub.isEmpty()) {
            text(canvas, calloutSub, W / 2f, y + 30, 18,
                    alpha(MUTED, (int) (255 * fade)), false, Paint.Align.CENTER);
        }
    }

    private void drawIntro(Canvas canvas) {
        float intro = host.intro();
        float fade = clamp01(intro / 1.25f);
        float rise = (1f - fade) * 26f;
        int level = board.level();
        paint.setColor(alpha(0xd90e151e, (int) (240 * Math.min(1f, fade * 1.4f))));
        rect.set(W / 2f - 360, H * .32f - rise, W / 2f + 360, H * .32f + 190 - rise);
        canvas.drawRoundRect(rect, 28, 28, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(alpha(ACCENT[level], (int) (230 * fade)));
        canvas.drawRoundRect(rect, 28, 28, paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, host.text(R.string.bear_bike_level_start, level + 1,
                        host.levelName(level)), W / 2f, H * .32f + 62 - rise,
                40, alpha(TEXT, (int) (255 * fade)), true, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_level_start_sub,
                        Math.round(board.goal()), host.levelSubtitle(level)),
                W / 2f, H * .32f + 110 - rise, 22,
                alpha(MUTED, (int) (255 * fade)), false, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_controls_ready),
                W / 2f, H * .32f + 158 - rise, 18,
                alpha(ACCENT[level], (int) (240 * fade)), true, Paint.Align.CENTER);
    }

    // --- title -----------------------------------------------------------

    private void drawTitle(Canvas canvas) {
        int selected = host.selectedLevel();
        ensurePhoto(selected);
        ensureThumbs();
        drawBackdrop(canvas, selected, true);
        // Warm light behind the title.
        paint.setShader(titleGlow);
        canvas.drawCircle(330, 190, 640, paint);
        paint.setShader(null);
        drawBearBadge(canvas, 134, 148);
        text(canvas, host.text(R.string.bear_bike_english), 220, 118, 19,
                0xccffd166, true, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_title), 218, 202, 74,
                TEXT, true, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_subtitle), 222, 248, 25,
                0xd8e4edf5, false, Paint.Align.LEFT);
        String progress = host.campaignComplete() ? host.text(R.string.bear_bike_all_cleared)
                : host.text(R.string.bear_bike_unlocked, host.unlockedLevels());
        text(canvas, progress, 1836, 96, 24, GOLD, true, Paint.Align.RIGHT);
        text(canvas, host.text(R.string.bear_bike_press_start), 1836, 132, 18,
                0xccd8e2ee, false, Paint.Align.RIGHT);

        float cardW = 398, cardH = 452, gap = 22;
        float total = cardW * 4 + gap * 3;
        float startX = (W - total) / 2f;
        float baseY = 330;
        for (int i = 0; i < LEVELS; i++) {
            boolean selectedCard = i == selected;
            float x = startX + i * (cardW + gap);
            float y = baseY - (selectedCard ? 10f : 0f)
                    + (selectedCard ? (float) Math.sin(titlePulse * 2.2f) * 2f : 0f);
            boolean unlocked = host.levelUnlocked(i);
            boolean cleared = host.levelCleared(i);
            paint.setColor(selectedCard ? 0xee18222f : 0xdd101823);
            rect.set(x, y, x + cardW, y + cardH);
            canvas.drawRoundRect(rect, 24, 24, paint);
            if (selectedCard) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3f);
                paint.setColor(GOLD);
                canvas.drawRoundRect(rect, 24, 24, paint);
                paint.setStyle(Paint.Style.FILL);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(BORDER);
                canvas.drawRoundRect(rect, 24, 24, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            float artX = x + 10, artY = y + 10, artW = cardW - 20, artH = 214;
            drawThumb(canvas, i, artX, artY, artW, artH, selectedCard);
            if (!unlocked) {
                paint.setColor(0xb3060a10);
                rect.set(artX, artY, artX + artW, artY + artH);
                canvas.drawRoundRect(rect, 16, 16, paint);
                drawLock(canvas, x + cardW / 2f, artY + artH / 2f, 38);
            }
            text(canvas, host.text(R.string.bear_bike_level_badge, i + 1),
                    x + 24, y + 262, 18, selectedCard ? GOLD : MUTED, true,
                    Paint.Align.LEFT);
            text(canvas, host.levelName(i), x + 24, y + 304, 30,
                    unlocked ? TEXT : 0x88aab6c4, true, Paint.Align.LEFT);
            text(canvas, host.levelEnglish(i), x + cardW - 24, y + 302, 13,
                    ACCENT[i], false, Paint.Align.RIGHT);
            drawWrapped(canvas, host.levelSubtitle(i), x + 24, y + 338,
                    cardW - 48, 19, unlocked ? 0xd8c6d3e0 : 0x8897a5b5, 2, 24);
            text(canvas, host.text(R.string.bear_bike_level_distance,
                            Math.round(BearBikeBoard.goal(i))),
                    x + 24, y + 406, 17, MUTED, false, Paint.Align.LEFT);
            if (host.bestScore(i) >= 0) {
                text(canvas, host.text(R.string.bear_bike_best_line,
                                host.bestScore(i), host.formatSeconds(host.bestSeconds(i))),
                        x + cardW - 24, y + 406, 17, GOLD, true, Paint.Align.RIGHT);
            } else if (unlocked) {
                text(canvas, host.text(R.string.bear_bike_no_record),
                        x + cardW - 24, y + 406, 16, 0x99aab7c5, false,
                        Paint.Align.RIGHT);
            } else {
                text(canvas, host.text(R.string.bear_bike_locked_hint, i),
                        x + cardW - 24, y + 406, 16, 0xcc9fb0c0, false,
                        Paint.Align.RIGHT);
            }
            if (cleared) {
                drawStamp(canvas, x + cardW - 52, y + 54);
            }
        }
        text(canvas, host.text(R.string.bear_bike_press_start), W / 2f, 882, 25,
                GOLD, true, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_controls_title), W / 2f, 944, 20,
                0xccd8e2ee, false, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_controls_ready), W / 2f, 998, 17,
                0x99b6c5d5, false, Paint.Align.CENTER);
        text(canvas, host.text(R.string.bear_bike_photo_credit), W / 2f, 1048, 12,
                0x88aab8c8, false, Paint.Align.CENTER);
    }

    private void drawThumb(Canvas canvas, int level, float x, float y, float w, float h,
            boolean selected) {
        rect.set(x, y, x + w, y + h);
        paint.setColor(0xff0b1119);
        canvas.drawRoundRect(rect, 16, 16, paint);
        if (thumbs != null && thumbs[level] != null) {
            Bitmap bitmap = thumbs[level];
            float scale = Math.max(w / bitmap.getWidth(), h / bitmap.getHeight());
            float sw = w / scale, sh = h / scale;
            float left = (bitmap.getWidth() - sw) / 2f;
            float top = (bitmap.getHeight() - sh) / 2f;
            src.set(Math.round(left), Math.round(top),
                    Math.round(left + sw), Math.round(top + sh));
            dst.set(x, y, x + w, y + h);
            canvas.save();
            path.reset();
            path.addRoundRect(dst, 16, 16, Path.Direction.CW);
            canvas.clipPath(path);
            canvas.drawBitmap(bitmap, src, dst, photoPaint);
            canvas.restore();
        } else {
            int[] colors = {0xff8a6a3f, 0xff506f7a, 0xff41535f, 0xff16243c};
            paint.setShader(new LinearGradient(x, y, x, y + h,
                    new int[]{lighten(colors[level], .26f),
                            darken(colors[level], .30f)},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, 16, 16, paint);
            paint.setShader(null);
        }
        paint.setColor(0x22000000);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 16, 16, paint);
        if (selected) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3f);
            paint.setColor(alpha(GOLD, 210));
            canvas.drawRoundRect(rect, 16, 16, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawBearBadge(Canvas canvas, float x, float y) {
        paint.setColor(0xffffd166);
        canvas.drawCircle(x, y, 48, paint);
        paint.setColor(0xff8a512b);
        canvas.drawCircle(x - 22, y - 30, 14, paint);
        canvas.drawCircle(x + 22, y - 30, 14, paint);
        paint.setColor(0xffb87b4a);
        canvas.drawCircle(x, y + 2, 30, paint);
        paint.setColor(0xff6d4024);
        canvas.drawCircle(x - 11, y - 2, 4, paint);
        canvas.drawCircle(x + 11, y - 2, 4, paint);
        paint.setColor(0xff3a2113);
        canvas.drawOval(x - 8, y + 8, x + 8, y + 16, paint);
    }

    private void drawLock(Canvas canvas, float x, float y, float size) {
        paint.setColor(0xd9e7eef6);
        rect.set(x - size * .55f, y - size * .15f, x + size * .55f, y + size * .55f);
        canvas.drawRoundRect(rect, size * .12f, size * .12f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * .16f);
        paint.setColor(0xd9e7eef6);
        rect.set(x - size * .35f, y - size * .62f, x + size * .35f, y - size * .02f);
        canvas.drawArc(rect, 180f, 180f, false, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff2b3440);
        canvas.drawCircle(x, y + size * .18f, size * .09f, paint);
    }

    private void drawStamp(Canvas canvas, float x, float y) {
        paint.setColor(0xccffd166);
        canvas.drawCircle(x, y, 26, paint);
        line.setColor(0xff2b3440);
        line.setStrokeWidth(5f);
        line.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(x - 11, y + 1, x - 3, y + 10, line);
        canvas.drawLine(x - 3, y + 10, x + 12, y - 9, line);
        line.setStrokeCap(Paint.Cap.BUTT);
    }

    // --- result ----------------------------------------------------------

    private void drawResult(Canvas canvas) {
        float age = host.resultAge();
        float reveal = clamp01((age - .45f) / .45f);
        if (reveal <= 0f) return;
        canvas.drawColor(alpha(0xcc05090f, (int) (220 * reveal)));
        int level = host.resultLevel();
        boolean completed = host.resultCompleted();
        // Left summary panel.
        float lpX = 72, lpY = 112 + (1f - reveal) * 30f, lpW = 748, lpH = 842;
        panel(canvas, lpX, lpY, lpW, lpH, 26, alpha(0xee141d27, (int) (245 * reveal)),
                0x66536b86);
        text(canvas, host.levelEnglish(level),
                lpX + 38, lpY + 58, 18, alpha(GOLD, (int) (255 * reveal)), true,
                Paint.Align.LEFT);
        String title;
        if (completed && host.campaignComplete() && level == LEVELS - 1) {
            title = host.text(R.string.bear_bike_result_all);
        } else if (completed) {
            title = host.text(R.string.bear_bike_result_clear, level + 1);
        } else {
            title = host.text(R.string.bear_bike_result_fail);
        }
        text(canvas, title, lpX + 38, lpY + 118, 44,
                alpha(TEXT, (int) (255 * reveal)), true, Paint.Align.LEFT);
        String sub = completed
                ? (host.campaignComplete() && level == LEVELS - 1
                ? host.text(R.string.bear_bike_result_all_sub)
                : host.levelName(level))
                : host.text(R.string.bear_bike_result_fail_sub,
                Math.max(0, Math.round(board.goal() - board.distance())));
        text(canvas, sub, lpX + 38, lpY + 160, 21,
                alpha(MUTED, (int) (255 * reveal)), false, Paint.Align.LEFT);
        // Score hero.
        text(canvas, host.text(R.string.bear_bike_result_score), lpX + 38, lpY + 236, 19,
                alpha(MUTED, (int) (255 * reveal)), false, Paint.Align.LEFT);
        text(canvas, group(board.score()), lpX + 38, lpY + 302, 66,
                alpha(GOLD, (int) (255 * reveal)), true, Paint.Align.LEFT);
        String rank = host.currentRank() > 0
                ? host.text(R.string.bear_bike_rank_value, host.currentRank())
                : host.text(R.string.bear_bike_rank_none);
        text(canvas, rank, lpX + lpW - 38, lpY + 292, 26,
                alpha(host.currentRank() == 1 ? MINT : TEXT, (int) (255 * reveal)), true,
                Paint.Align.RIGHT);
        if (host.newBest()) {
            text(canvas, host.text(R.string.bear_bike_new_best), lpX + lpW - 38,
                    lpY + 326, 20, alpha(MINT, (int) (255 * reveal)), true,
                    Paint.Align.RIGHT);
        }
        // Stats grid.
        String[][] stats = {
                {host.text(R.string.bear_bike_result_time),
                        host.formatSeconds(Math.max(1, (int) Math.ceil(board.time())))},
                {host.text(R.string.bear_bike_result_distance),
                        Math.round(board.distance()) + " m"},
                {host.text(R.string.bear_bike_result_honey), String.valueOf(board.honey())},
                {host.text(R.string.bear_bike_result_crash), String.valueOf(board.crashes())},
                {host.text(R.string.bear_bike_result_hearts), String.valueOf(board.hearts())},
                {host.text(R.string.bear_bike_result_rank), rank}
        };
        for (int i = 0; i < stats.length; i++) {
            float sx = lpX + 38 + (i % 3) * 230f;
            float sy = lpY + 372 + (i / 3) * 78f;
            panel(canvas, sx, sy, 210, 62, 12, alpha(0x88223040, (int) (180 * reveal)),
                    0x334f6a86);
            text(canvas, stats[i][0], sx + 14, sy + 24, 15,
                    alpha(MUTED, (int) (255 * reveal)), false, Paint.Align.LEFT);
            text(canvas, stats[i][1], sx + 14, sy + 50, 22,
                    alpha(TEXT, (int) (255 * reveal)), true, Paint.Align.LEFT);
        }
        // Next level / status line.
        String status;
        if (!completed) {
            status = host.text(R.string.bear_bike_result_retry_hint);
        } else if (level < LEVELS - 1) {
            status = host.text(R.string.bear_bike_unlocked_next, level + 2);
        } else {
            status = host.text(R.string.bear_bike_result_all_sub);
        }
        text(canvas, status, lpX + 38, lpY + 588, 19,
                alpha(completed ? MINT : MUTED, (int) (255 * reveal)), true,
                Paint.Align.LEFT);
        if (!host.resultRowCleared()) {
            text(canvas, host.stored() ? host.text(R.string.bear_bike_result_saved)
                            : host.text(R.string.bear_bike_result_unstored),
                    lpX + 38, lpY + 616, 16, alpha(MUTED, (int) (220 * reveal)),
                    false, Paint.Align.LEFT);
        } else {
            text(canvas, host.text(R.string.bear_bike_result_cleared),
                    lpX + 38, lpY + 616, 16, alpha(MUTED, (int) (220 * reveal)),
                    false, Paint.Align.LEFT);
        }
        drawResultButtons(canvas, lpX + 38, lpY + 650, lpW - 76, reveal);
        // Ranking panel.
        drawResultRanking(canvas, 852, lpY, 996, lpH, level, reveal);
        if (host.clearConfirm()) drawClearConfirm(canvas, reveal);
    }

    private void drawResultButtons(Canvas canvas, float x, float y, float width,
            float reveal) {
        int count = resultActionCount();
        float bw = (width - 14f) / 2f;
        for (int i = 0; i < count; i++) {
            float bx = x + (i % 2) * (bw + 14f);
            float by = y + (i / 2) * 64f;
            boolean selected = i == host.selectedAction();
            paint.setColor(selected ? alpha(GOLD, (int) (245 * reveal))
                    : alpha(0xff25313f, (int) (240 * reveal)));
            rect.set(bx, by, bx + bw, by + 52);
            canvas.drawRoundRect(rect, 14, 14, paint);
            text(canvas, actionLabel(i), bx + bw / 2f, by + 34, 20,
                    alpha(selected ? INK : TEXT, (int) (255 * reveal)), true,
                    Paint.Align.CENTER);
        }
        text(canvas, host.text(R.string.bear_bike_rank_footer), x + width / 2f,
                y + 148, 16, alpha(MUTED, (int) (220 * reveal)), false,
                Paint.Align.CENTER);
    }

    private int resultActionCount() {
        int count = 2;
        if (host.resultCompleted() && host.resultLevel() < LEVELS - 1) count++;
        if (!host.ranking().isEmpty() && !host.resultRowCleared()) count++;
        return count;
    }

    private String actionLabel(int index) {
        int level = host.resultLevel();
        boolean next = host.resultCompleted() && level < LEVELS - 1;
        if (index == 0) {
            if (next) return host.text(R.string.bear_bike_next_level);
            return host.text(host.resultCompleted()
                    ? R.string.bear_bike_replay : R.string.bear_bike_retry);
        }
        if (index == 1) {
            if (next) return host.text(R.string.bear_bike_replay);
            return host.text(R.string.bear_bike_lobby);
        }
        if (index == 2) {
            if (next) return host.text(R.string.bear_bike_lobby);
            return host.text(R.string.bear_bike_clear_scores);
        }
        return host.text(R.string.bear_bike_clear_scores);
    }

    private void drawResultRanking(Canvas canvas, float x, float y, float w, float h,
            int level, float reveal) {
        panel(canvas, x, y, w, h, 26, alpha(0xee141d27, (int) (245 * reveal)),
                0x66536b86);
        text(canvas, host.text(R.string.bear_bike_ranking), x + 34, y + 52, 27,
                alpha(TEXT, (int) (255 * reveal)), true, Paint.Align.LEFT);
        text(canvas, host.levelName(level), x + w - 34, y + 51, 18,
                alpha(ACCENT[level], (int) (255 * reveal)), true, Paint.Align.RIGHT);
        float rowY = y + 92;
        float rowH = 44;
        text(canvas, host.text(R.string.bear_bike_rank_header), x + 38, rowY + 25, 16,
                alpha(MUTED, (int) (230 * reveal)), false, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_rank_score_header), x + 300, rowY + 25,
                16, alpha(MUTED, (int) (230 * reveal)), false, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_rank_time_header), x + 540, rowY + 25,
                16, alpha(MUTED, (int) (230 * reveal)), false, Paint.Align.LEFT);
        text(canvas, host.text(R.string.bear_bike_rank_honey_header), x + 740, rowY + 25,
                16, alpha(MUTED, (int) (230 * reveal)), false, Paint.Align.LEFT);
        line.setColor(alpha(0x66536b86, (int) (170 * reveal)));
        line.setStrokeWidth(1f);
        canvas.drawLine(x + 34, rowY + 34, x + w - 34, rowY + 34, line);
        List<Entry> ranking = host.ranking();
        if (ranking.isEmpty()) {
            text(canvas, host.text(R.string.bear_bike_ranking_empty), x + w / 2f,
                    y + 280, 21, alpha(MUTED, (int) (240 * reveal)), false,
                    Paint.Align.CENTER);
            return;
        }
        int shown = 0;
        Entry current = host.currentEntry();
        for (int i = 0; i < ranking.size() && shown < 10; i++, shown++) {
            Entry row = ranking.get(i);
            boolean isCurrent = current != null && current.runId.equals(row.runId);
            drawRankRow(canvas, row, i + 1, x, rowY + 46 + shown * rowH,
                    rowH, x + w - 34, reveal, isCurrent);
        }
        int rank = host.currentRank();
        if (current != null && rank > 10) {
            text(canvas, "…", x + w / 2f, rowY + 46 + shown * rowH + 30, 24,
                    alpha(MUTED, (int) (220 * reveal)), true, Paint.Align.CENTER);
            shown++;
            drawRankRow(canvas, current, rank, x, rowY + 46 + shown * rowH, rowH,
                    x + w - 34, reveal, true);
        }
    }

    private void drawRankRow(Canvas canvas, Entry entry, int rank, float x, float y,
            float h, float right, float reveal, boolean current) {
        if (current) {
            paint.setColor(alpha(0xff5b4a26, (int) (235 * reveal)));
            rect.set(x + 20, y + 3, right, y + h - 3);
            canvas.drawRoundRect(rect, 10, 10, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(alpha(GOLD, (int) (230 * reveal)));
            canvas.drawRoundRect(rect, 10, 10, paint);
            paint.setStyle(Paint.Style.FILL);
        } else if (rank % 2 == 0) {
            paint.setColor(alpha(0x55233140, (int) (120 * reveal)));
            rect.set(x + 20, y + 3, right, y + h - 3);
            canvas.drawRoundRect(rect, 10, 10, paint);
        }
        int color = current ? GOLD : TEXT;
        text(canvas, String.valueOf(rank), x + 44, y + 31, 20,
                alpha(rank <= 3 ? GOLD : color, (int) (255 * reveal)), true,
                Paint.Align.LEFT);
        text(canvas, group(entry.score), x + 300, y + 31, 20,
                alpha(color, (int) (255 * reveal)), true, Paint.Align.LEFT);
        text(canvas, host.formatSeconds(entry.seconds), x + 540, y + 31, 19,
                alpha(color, (int) (255 * reveal)), false, Paint.Align.LEFT);
        text(canvas, String.valueOf(entry.honey), x + 740, y + 31, 19,
                alpha(color, (int) (255 * reveal)), false, Paint.Align.LEFT);
        if (current) {
            text(canvas, host.text(R.string.bear_bike_this_run), right - 20, y + 30, 16,
                    GOLD, true, Paint.Align.RIGHT);
        } else if (!entry.cleared) {
            text(canvas, host.text(R.string.bear_bike_result_fail_short), right - 20,
                    y + 30, 15, alpha(0xaa9fb0c0, (int) (220 * reveal)), false,
                    Paint.Align.RIGHT);
        }
    }

    private void drawClearConfirm(Canvas canvas, float reveal) {
        canvas.drawColor(alpha(0xb0050910, (int) (190 * reveal)));
        float x = W / 2f - 390, y = H / 2f - 190, w = 780, h = 380;
        panel(canvas, x, y, w, h, 26, alpha(0xfa18222e, (int) (255 * reveal)),
                0x99536b86);
        text(canvas, host.text(R.string.bear_bike_clear_title), W / 2f, y + 72, 32,
                TEXT, true, Paint.Align.CENTER);
        drawWrapped(canvas, host.text(R.string.bear_bike_clear_body), W / 2f,
                y + 128, w - 90, 20, MUTED, 2, 30, Paint.Align.CENTER);
        float bw = 300, bh = 60;
        float bx = W / 2f - bw - 16;
        float by = y + h - 100;
        for (int i = 0; i < 2; i++) {
            boolean selected = host.clearChoice() == i;
            paint.setColor(selected ? GOLD : 0xff26323f);
            rect.set(bx + i * (bw + 32), by, bx + i * (bw + 32) + bw, by + bh);
            canvas.drawRoundRect(rect, 14, 14, paint);
            text(canvas, host.text(i == 0 ? R.string.bear_bike_clear_cancel
                            : R.string.bear_bike_clear_yes),
                    bx + i * (bw + 32) + bw / 2f, by + 38, 22,
                    selected ? INK : TEXT, true, Paint.Align.CENTER);
        }
        text(canvas, host.text(R.string.bear_bike_clear_hint), W / 2f, y + h - 22, 16,
                MUTED, false, Paint.Align.CENTER);
    }

    // --- drawing helpers -------------------------------------------------

    private void panel(Canvas canvas, float x, float y, float w, float h, float radius,
            int fill, int border) {
        paint.setColor(fill);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, radius, radius, paint);
        if ((border >>> 24) != 0) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(border);
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void text(Canvas canvas, String value, float x, float y, float size, int color,
            boolean isBold, Paint.Align align) {
        textPaint.setTextSize(size);
        textPaint.setTypeface(isBold ? bold : regular);
        textPaint.setColor(color);
        textPaint.setTextAlign(align);
        canvas.drawText(value, x, y, textPaint);
    }

    private void drawWrapped(Canvas canvas, String value, float x, float y, float maxWidth,
            float size, int color, int maxLines, float lineHeight) {
        drawWrapped(canvas, value, x, y, maxWidth, size, color, maxLines, lineHeight,
                Paint.Align.LEFT);
    }

    private void drawWrapped(Canvas canvas, String value, float x, float y, float maxWidth,
            float size, int color, int maxLines, float lineHeight, Paint.Align align) {
        textPaint.setTextSize(size);
        textPaint.setTypeface(regular);
        textPaint.setColor(color);
        textPaint.setTextAlign(align);
        StringBuilder line = new StringBuilder();
        int lines = 1;
        float drawY = y;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            line.append(c);
            if (textPaint.measureText(line.toString()) > maxWidth && line.length() > 1) {
                line.deleteCharAt(line.length() - 1);
                canvas.drawText(line.toString(), align == Paint.Align.CENTER ? x : x, drawY,
                        textPaint);
                line.setLength(0);
                line.append(c);
                lines++;
                drawY += lineHeight;
                if (lines >= maxLines) {
                    line.append("…");
                    break;
                }
            }
        }
        if (line.length() > 0 && lines <= maxLines) {
            canvas.drawText(line.toString(), align == Paint.Align.CENTER ? x : x, drawY,
                    textPaint);
        }
    }

    private static int alpha(int color, int alpha) {
        return (color & 0x00ffffff) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    private static int blend(int a, int b, float amount) {
        float t = clamp01(amount);
        int aa = (a >>> 24) & 0xff, ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int ba = (b >>> 24) & 0xff, br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        int ca = Math.round(aa + (ba - aa) * t);
        int cr = Math.round(ar + (br - ar) * t);
        int cg = Math.round(ag + (bg - ag) * t);
        int cb = Math.round(ab + (bb - ab) * t);
        return (ca << 24) | (cr << 16) | (cg << 8) | cb;
    }

    private static int lighten(int color, float amount) {
        return blend(color, 0xffffffff, amount);
    }

    private static int darken(int color, float amount) {
        return blend(color, 0xff000000, amount);
    }

    private static float clamp01(float value) {
        return value < 0f ? 0f : value > 1f ? 1f : value;
    }

    private static String group(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
