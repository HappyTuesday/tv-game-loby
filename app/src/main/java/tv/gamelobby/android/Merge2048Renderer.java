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
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import tv.gamelobby.android.Merge2048Board.Action;
import tv.gamelobby.android.Merge2048Board.Cell;
import tv.gamelobby.android.Merge2048Board.Dir;
import tv.gamelobby.android.Merge2048Board.Mode;
import tv.gamelobby.android.Merge2048Board.MoveResult;
import tv.gamelobby.android.Merge2048Board.Phase;
import tv.gamelobby.android.Merge2048Board.TileMove;
import tv.gamelobby.android.Merge2048Scores.Entry;

/**
 * 2048 Planet presentation. Everything is laid out in a 1920 x 1080 logical
 * stage and rasterized directly at the final buffer size (3840 x 2160 on 4K
 * panels). Only the static starfield / nebula / orbit backdrop is cached as a
 * bitmap at buffer resolution; cores, meteors, HUD, text, particles, the title
 * screen and the result / leaderboard screens are all drawn per frame as
 * vectors and text.
 *
 * <p>The renderer never mutates rules. It follows {@link Merge2048Board} by
 * observing {@code actionSerial()} and {@code lastResult()} and animates the
 * immutable {@link MoveResult} snapshot towards the board's final state.</p>
 */
final class Merge2048Renderer {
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
    }

    static final int BACKGROUND = 0xff060a1e;

    private static final int W = 1920, H = 1080;

    // --- board geometry (logical 1920 x 1080) ------------------------------
    private static final int CELL = 170;
    private static final int GAP = 12;
    private static final int BOARD_SIZE = CELL * 4 + GAP * 3; // 716
    private static final float BOARD_X = 128f, BOARD_Y = 164f;
    private static final float BOARD_CX = BOARD_X + BOARD_SIZE / 2f; // 486
    private static final float BOARD_CY = BOARD_Y + BOARD_SIZE / 2f; // 522
    private static final float FRAME_X = 112f, FRAME_Y = 148f;
    private static final float FRAME_W = 748f, FRAME_H = 748f;

    // --- right HUD geometry -------------------------------------------------
    private static final float HUD_X = 902f;
    private static final float HUD_W = 906f;
    private static final float HUD_RIGHT = HUD_X + HUD_W; // 1808
    private static final float ROW_A_Y = 148f, ROW_A_H = 92f;
    private static final float ROW_B_Y = 262f, ROW_B_H = 180f;
    private static final float ROW_C_Y = 464f, ROW_C_H = 182f;
    private static final float ROW_D_Y = 668f, ROW_D_H = 228f;

    // --- title geometry -----------------------------------------------------
    private static final float CARD_W = 600f, CARD_H = 208f, CARD_BASE_Y = 540f;
    private static final float TITLE_FRAME_X = 92f, TITLE_FRAME_Y = 44f;
    private static final float TITLE_FRAME_W = 1736f, TITLE_FRAME_H = 992f;

    // --- animation timings --------------------------------------------------
    private static final float SLIDE_T = .14f;
    private static final float MERGE_START_T = .13f;
    private static final float POP_T = .20f;
    private static final float SPAWN_START_T = .08f;
    private static final float SPAWN_T = .18f;
    private static final float METEOR_FALL_START_T = .12f;
    private static final float METEOR_LAND_T = .30f;
    private static final float NOVA_DELAY_T = .17f;
    private static final float EXPIRE_END_T = .40f;
    private static final float SLIDE_END_T = .42f;
    private static final float START_T = .48f;
    private static final float INVALID_T = .34f;
    private static final float UNDO_T = .42f;
    private static final float RESULT_FADE_START = .34f;
    private static final int MAX_PARTICLES = 420;
    private static final float TAU = (float) (Math.PI * 2);

    // --- palette ------------------------------------------------------------
    private static final int TEXT = 0xfff4f8ff;
    private static final int MUTED = 0xff93a8cf;
    private static final int MUTED_DIM = 0xff7388b0;
    private static final int CYAN = 0xff35d7ff;
    private static final int MINT = 0xff61f2e0;
    private static final int GOLD = 0xffffd66b;
    private static final int GOLD_SOFT = 0xffffe8a8;
    private static final int CORAL = 0xffff6b7e;
    private static final int ROSE = 0xffff8ab8;
    private static final int VIOLET = 0xffb28bff;
    private static final int WARM = 0xffffa06b;
    private static final int WHITE = 0xffffffff;
    private static final int PANEL = 0xe60c1430;
    private static final int BORDER = 0x554e6f9f;

    // --- star core palettes, indexed by exponent - 1 (2 .. 2^20) ------------
    private static final int[] TILE_TOP = {
            0xffa6ecff, 0xffa8ffe8, 0xfffff0a0, 0xffffd096, 0xffffad9a, 0xffffaee2,
            0xffaa86ff, 0xff8298ff, 0xff8af8ff, 0xfffff6d6, 0xfffffef4, 0xffffc0e8,
            0xffffc4f2, 0xffa8ffe0, 0xffb8e4ff, 0xffffe8a8, 0xfffffef0, 0xffc8b0ff,
            0xff9af4ff, 0xfffff4d0
    };
    private static final int[] TILE_BOTTOM = {
            0xff45c2ff, 0xff44e2bc, 0xffffc53a, 0xffff8a3a, 0xffff5f66, 0xfff44fa2,
            0xff5c30d8, 0xff2c3fd6, 0xff0fb2de, 0xffe6bf62, 0xffffe290, 0xffa0e0ff,
            0xffb07bff, 0xff38d6c2, 0xff5c8cff, 0xffff9a54, 0xffffe0a0, 0xff7a5cff,
            0xff20a8d8, 0xffffc060
    };
    private static final int[] TILE_INK = {
            0xff05283f, 0xff03342a, 0xff3a2600, 0xff3d1900, 0xff3d0707, 0xff3a0522,
            0xffffffff, 0xffffffff, 0xff032b38, 0xff3a2600, 0xff3a2200, 0xff1c0b33,
            0xff22063a, 0xff03332e, 0xff071a3a, 0xff3a1d00, 0xff3a2200, 0xffffffff,
            0xff032b38, 0xff3a2200
    };
    private static final int[] TILE_BORDER = {
            0xffd2f7ff, 0xffd0fff4, 0xfffff8cc, 0xffffe4c2, 0xffffd0ca, 0xffffd0f2,
            0xffdaccff, 0xffc8d2ff, 0xffd0fcff, 0xfffffbe8, 0xfffffff8, 0xfffff4dc,
            0xffffe6fa, 0xffe0fff6, 0xffe0f2ff, 0xfffff4d8, 0xfffffff4, 0xffe6dcff,
            0xffd8fbff, 0xfffffff0
    };
    private static final int[] TILE_GLOW = {
            0xff5fd0ff, 0xff5ff0cc, 0xffffd25c, 0xffffa054, 0xffff7a7e, 0xffff7ac2,
            0xffb08cff, 0xff8098ff, 0xff4de8ff, 0xffffe08a, 0xffffe28a, 0xffffb0e0,
            0xffe0a0ff, 0xff80ffe8, 0xff90c8ff, 0xffffb070, 0xffffe8a8, 0xffb8a0ff,
            0xff70e8ff, 0xffffe0a0
    };

    private static final float[] FLOAT_CORE_X = {468f, 1404f, 566f, 1368f, 786f, 1134f, 1712f, 186f};
    private static final float[] FLOAT_CORE_Y = {188f, 174f, 436f, 444f, 124f, 126f, 528f, 468f};
    private static final int[] FLOAT_CORE_V = {2, 4, 8, 16, 32, 64, 128, 256};
    private static final float[] FLOAT_CORE_SIZE = {48f, 48f, 52f, 52f, 40f, 40f, 46f, 42f};

    private final Context context;
    private final Host host;
    private final Merge2048Board board;

    // Paints and typefaces are reused every frame.
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG
            | Paint.SUBPIXEL_TEXT_FLAG);
    private final Typeface regular, bold, condensed, rounded, black;
    private final RectF rect = new RectF();
    private final RectF rect2 = new RectF();
    private final Path path = new Path();
    private final Path clip = new Path();
    private final Path sparklePath = new Path();
    private final Path rockPath = new Path();
    private final Path rockFacetPath = new Path();
    private final Path crackA = new Path();
    private final Path crackB = new Path();
    private final Path crackC = new Path();
    private final Random random = new Random(0x20482048L);
    private final SparseArray<String> stringCache = new SparseArray<>();

    // Cached shaders. Normalized ones use local coordinates so they can be
    // reused for any size without allocating per frame.
    private final Shader titleShade;
    private final Shader winShade;
    private final Shader scoreShade;
    private final Shader boardShade;
    private final Shader cellShade;
    private final Shader energyShade;
    private final Shader progressShade;
    private final Shader footerFade;
    private final Shader cardWarmShade;
    private final Shader cardCoolShade;
    private final Shader warmPlanetShade;
    private final Shader coolPlanetShade;
    private final Shader vignette;
    private final Shader meteorShade;
    private final Shader meteorGlowShade;
    private final Shader meteorCoreShade;
    private final Shader[] tileShades = new Shader[20];
    private final Shader[] tileGlowShades = new Shader[20];

    // Static backdrop cache.
    private Bitmap backdrop;
    private int backdropWidth, backdropHeight;
    private boolean backdropFailed;

    // Ambient / feedback state.
    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Floater> floaters = new ArrayList<>();
    private final ArrayList<Callout> callouts = new ArrayList<>();
    private final ArrayList<Shockwave> waves = new ArrayList<>();

    private float clock;
    private float shake, flash;
    private int flashColor = WHITE;

    // Action tracking.
    private int seenSerial;
    private Phase lastPhase;
    private Mode trackedMode;
    private SlideAnim slide;
    private NovaFx novaFx;
    private Dir invalidDir;
    private float invalidTime, undoTime, startFx, meteorWarn, energyReadyPulse;

    // HUD rolling values.
    private float displayScore, displayEnergy;
    private int shownScore = -1, shownEnergy;
    private int prevEnergy;
    private int emptyCells = 16, liveMeteors;

    // Title animation.
    private float modeBlend;
    private float modeSwitch;

    // Cached text / values.
    private String roamName, stormName, roamSub, stormSub, roamMultText, stormMultText,
            stormBonusText;
    private String[] roamChips = new String[0];
    private String[] stormChips = new String[0];
    private Mode cachedMode;
    private String modeNameText = "", modeSubText = "", modeDetailText = "", modeHudMultText = "";
    private String scoreText = "0", timeText = "0:00", bestScoreText = "", bestTileText = "";
    private String movesText = "0", highestText = "", undoLeftText = "", meteorCountText = "",
            comboText = "", maxComboText = "", energyValueText = "0 / 100",
            progressPercentText = "0%";
    private float progressRatio;
    private int cachedMoves = -1, cachedHighest = -1, cachedTarget = -1, cachedUndos = -999,
            cachedMeteors = -999, cachedMaxMeteors = -1, cachedCombo = -1, cachedMaxCombo = -1,
            cachedShattered = -1, cachedEnergyShown = -1, cachedGoalKey = -1, cachedRankKey = -999,
            cachedSaveKey = -1, bestScoreShown = -1, bestTileShown = -1, shownTime = -1;

    // Result caches.
    private String resultModeText = "", resultGoalText = "", resultRankText = "",
            resultSaveText = "", resultScoreText = "0", resultTimeText = "0:00",
            resultHighestText = "", resultMovesText = "", resultComboText = "",
            resultMeteorsText = "";
    private int resultSecondsShown = -1, resultScoreShown = -1;
    private List<Entry> rankListRef;
    private int rankSize = -1, rankRankRef = -999;
    private Entry rankCurrentRef;
    private boolean rankClearedRef;
    private String[] rankScores = new String[16];
    private String[] rankHighest = new String[16];
    private String[] rankMoves = new String[16];
    private boolean[] rankStorm = new boolean[16];
    private String currentScoreText = "0", currentHighestText = "", currentMovesText = "";
    private boolean currentStorm;

    Merge2048Renderer(Context context, Host host, Merge2048Board board) {
        this.context = context;
        this.host = host;
        this.board = board;
        regular = Typeface.create("sans-serif", Typeface.NORMAL);
        bold = Typeface.create("sans-serif", Typeface.BOLD);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        rounded = Typeface.create("sans-serif-rounded", Typeface.BOLD);
        black = Typeface.create("sans-serif-black", Typeface.BOLD);

        buildPaths();

        titleShade = new LinearGradient(0, 160, 0, 300,
                new int[]{0xffffffff, 0xfffff3c8, 0xffffd66b, 0xffff9a5c},
                new float[]{0f, .36f, .72f, 1f}, Shader.TileMode.CLAMP);
        winShade = new LinearGradient(0, 154, 0, 216,
                new int[]{0xfffffff8, 0xffffe9a0, 0xffffb45c},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        scoreShade = new LinearGradient(0, 318, 0, 398,
                new int[]{0xfffffff4, 0xffffe08a, 0xffffb347},
                new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP);
        boardShade = new LinearGradient(FRAME_X, FRAME_Y, FRAME_X + FRAME_W, FRAME_Y + FRAME_H,
                new int[]{0xf20c1636, 0xf2080e22, 0xf20a1230}, null, Shader.TileMode.CLAMP);
        cellShade = new LinearGradient(0, -0.5f, 0, 0.5f,
                new int[]{0xff0a1024, 0xff131d40}, null, Shader.TileMode.CLAMP);
        energyShade = new LinearGradient(HUD_X + 32f, 0, HUD_RIGHT - 32f, 0,
                new int[]{0xff35d7ff, 0xff61f2e0, 0xffffd66b, 0xfffff2b0},
                new float[]{0f, .42f, .82f, 1f}, Shader.TileMode.CLAMP);
        progressShade = new LinearGradient(HUD_X + 424f, 0, HUD_RIGHT - 28f, 0,
                new int[]{0xff35d7ff, 0xffb28bff, 0xffffd66b},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        footerFade = new LinearGradient(220, 0, 1700, 0,
                new int[]{0x00000000, 0x3a5f7fb0, 0x00000000},
                new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
        cardWarmShade = new LinearGradient(0, CARD_BASE_Y - 20f, 0, CARD_BASE_Y + CARD_H + 12f,
                new int[]{0xff31285c, 0xff221b46, 0xff171334}, null, Shader.TileMode.CLAMP);
        cardCoolShade = new LinearGradient(0, CARD_BASE_Y - 20f, 0, CARD_BASE_Y + CARD_H + 12f,
                new int[]{0xff121d40, 0xff0d1632, 0xff0a1028}, null, Shader.TileMode.CLAMP);
        warmPlanetShade = new LinearGradient(0, -1, 0, 1,
                new int[]{0xfffff4d0, 0xffffc27a, 0xffff8a5c, 0xffb8426a},
                new float[]{0f, .35f, .7f, 1f}, Shader.TileMode.CLAMP);
        coolPlanetShade = new LinearGradient(0, -1, 0, 1,
                new int[]{0xffe0f8ff, 0xff8fd8ff, 0xff4a7de8, 0xff2a3a9a},
                new float[]{0f, .35f, .7f, 1f}, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(W / 2f, H / 2f, 800f,
                new int[]{0x00050a18, 0x00050a18, 0x66030810, 0xd602050c},
                new float[]{0f, .56f, .86f, 1f}, Shader.TileMode.CLAMP);
        meteorShade = new LinearGradient(0, -0.5f, 0, 0.5f,
                new int[]{0xff7a5676, 0xff4a3352, 0xff241830}, null, Shader.TileMode.CLAMP);
        meteorGlowShade = new RadialGradient(0, 0, 0.9f,
                new int[]{0xccff8a4d, 0x66ff5f6b, 0x00ff5f6b},
                new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
        meteorCoreShade = new RadialGradient(-0.02f, 0.02f, 0.26f,
                new int[]{0xfffff0c8, 0xffffb060, 0x00ff8a4d},
                new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP);

        for (int i = 0; i < 20; i++) {
            if (i == 11) {
                tileShades[i] = new LinearGradient(-0.5f, -0.5f, 0.5f, 0.5f,
                        new int[]{0xffff8ad2, 0xffffd66b, 0xff8bffd0, 0xff7fd0ff, 0xffc49aff},
                        new float[]{0f, .25f, .5f, .75f, 1f}, Shader.TileMode.CLAMP);
            } else {
                tileShades[i] = new LinearGradient(0, -0.5f, 0, 0.5f,
                        new int[]{TILE_TOP[i], TILE_BOTTOM[i]}, null, Shader.TileMode.CLAMP);
            }
            tileGlowShades[i] = new RadialGradient(0, 0, 1.0f,
                    new int[]{withAlpha(TILE_GLOW[i], 124), withAlpha(TILE_GLOW[i], 44),
                            withAlpha(TILE_GLOW[i], 0)},
                    new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP);
        }

        seenSerial = board.actionSerial();
        lastPhase = board.phase();
        trackedMode = board.mode();
        modeBlend = trackedMode == Mode.STORM ? 1f : 0f;
        displayScore = board.score();
        displayEnergy = board.energy();
        shownEnergy = board.energy();
        prevEnergy = board.energy();
        emptyCells = countEmpty();
        liveMeteors = board.meteorCount();
        ensureModeTexts();
        applyModeTexts(board.mode());
        updateBestTexts();
    }

    private void buildPaths() {
        sparklePath.moveTo(0f, -1f);
        sparklePath.quadTo(.17f, -.17f, 1f, 0f);
        sparklePath.quadTo(.17f, .17f, 0f, 1f);
        sparklePath.quadTo(-.17f, .17f, -1f, 0f);
        sparklePath.quadTo(-.17f, -.17f, 0f, -1f);
        sparklePath.close();

        rockPath.moveTo(-0.30f, -0.36f);
        rockPath.lineTo(-0.06f, -0.44f);
        rockPath.lineTo(0.20f, -0.38f);
        rockPath.lineTo(0.38f, -0.18f);
        rockPath.lineTo(0.42f, 0.06f);
        rockPath.lineTo(0.30f, 0.28f);
        rockPath.lineTo(0.10f, 0.40f);
        rockPath.lineTo(-0.16f, 0.38f);
        rockPath.lineTo(-0.36f, 0.24f);
        rockPath.lineTo(-0.44f, 0.02f);
        rockPath.lineTo(-0.40f, -0.20f);
        rockPath.close();

        rockFacetPath.moveTo(0.16f, -0.10f);
        rockFacetPath.lineTo(0.38f, -0.18f);
        rockFacetPath.lineTo(0.42f, 0.06f);
        rockFacetPath.lineTo(0.30f, 0.28f);
        rockFacetPath.lineTo(0.10f, 0.40f);
        rockFacetPath.lineTo(0.16f, 0.12f);
        rockFacetPath.close();

        crackA.moveTo(-0.24f, -0.16f);
        crackA.lineTo(-0.08f, -0.05f);
        crackA.lineTo(-0.13f, 0.08f);
        crackA.lineTo(0.01f, 0.17f);

        crackB.moveTo(0.13f, -0.30f);
        crackB.lineTo(0.07f, -0.12f);
        crackB.lineTo(0.19f, 0.01f);
        crackB.lineTo(0.11f, 0.19f);

        crackC.moveTo(0.28f, 0.12f);
        crackC.lineTo(0.18f, 0.21f);
        crackC.lineTo(0.22f, 0.33f);
    }

    // =======================================================================
    // Frame update
    // =======================================================================

    void update(float dt) {
        if (!(dt > 0f)) return;
        if (dt > .12f) dt = .12f;
        clock += dt;

        shake = Math.max(0f, shake - dt * 4.4f);
        flash = Math.max(0f, flash - dt * 5.6f);
        invalidTime = Math.max(0f, invalidTime - dt);
        undoTime = Math.max(0f, undoTime - dt);
        startFx = Math.max(0f, startFx - dt);
        meteorWarn = Math.max(0f, meteorWarn - dt);
        energyReadyPulse = Math.max(0f, energyReadyPulse - dt);
        modeSwitch = Math.max(0f, modeSwitch - dt);

        ensureModeTexts();
        Mode modeNow = board.mode();
        if (modeNow != cachedMode) {
            if (board.phase() == Phase.IDLE) modeSwitch = .65f;
            applyModeTexts(modeNow);
        } else if (board.phase() == Phase.IDLE && modeNow != trackedMode) {
            modeSwitch = .65f;
        }
        trackedMode = modeNow;

        float targetBlend = modeNow == Mode.STORM ? 1f : 0f;
        modeBlend += (targetBlend - modeBlend) * Math.min(1f, dt * 11f);
        if (Math.abs(targetBlend - modeBlend) < .002f) modeBlend = targetBlend;

        updateBestTexts();

        Phase phase = board.phase();
        boolean acted = false;
        if (board.actionSerial() != seenSerial) {
            acted = true;
            handleAction(board.lastResult(), board.actionSerial());
        }
        if (!acted && phase != lastPhase) {
            // Restored state or an external transition: snap to the board.
            slide = null;
            novaFx = null;
            startFx = 0f;
            displayScore = board.score();
            shownScore = -1;
            scoreText = formatScore(board.score());
            displayEnergy = board.energy();
            shownEnergy = board.energy();
            prevEnergy = board.energy();
            if (phase == Phase.OVER) {
                callouts.clear();
                floaters.clear();
                waves.clear();
                particles.clear();
            }
        }
        lastPhase = phase;

        advanceSlide(dt);
        advanceNova(dt);
        advanceAmbient(dt);

        // Rolling score.
        float scoreTarget = board.score();
        if (Math.abs(displayScore - scoreTarget) > .05f) {
            float k = Math.min(1f, dt * (displayScore > scoreTarget ? 13f : 9f));
            displayScore += (scoreTarget - displayScore) * k;
            if (Math.abs(displayScore - scoreTarget) < .7f) displayScore = scoreTarget;
        } else {
            displayScore = scoreTarget;
        }
        int shown = Math.max(0, Math.round(displayScore));
        if (shown != shownScore) {
            shownScore = shown;
            scoreText = formatScore(shown);
        }

        // Rolling star energy (a pending rescue nova holds at 100 until it fires).
        float energyTarget = board.energy();
        if (slide != null && slide.rescue && !slide.novaFired) energyTarget = Merge2048Board.ENERGY_MAX;
        if (Math.abs(displayEnergy - energyTarget) > .05f) {
            displayEnergy += (energyTarget - displayEnergy) * Math.min(1f, dt * 8.5f);
            if (Math.abs(displayEnergy - energyTarget) < .4f) displayEnergy = energyTarget;
        } else {
            displayEnergy = energyTarget;
        }
        shownEnergy = Math.max(0, Math.min(Merge2048Board.ENERGY_MAX, Math.round(displayEnergy)));

        int secs = Math.max(0, Math.round(board.elapsed()));
        if (secs != shownTime) {
            shownTime = secs;
            timeText = formatTime(secs);
        }
        emptyCells = countEmpty();
        liveMeteors = board.meteorCount();
        refreshDynamicTexts();

        prevEnergy = board.energy();
    }

    private void refreshDynamicTexts() {
        int moves = board.moves();
        if (moves != cachedMoves) {
            cachedMoves = moves;
            movesText = String.valueOf(moves);
            resultMovesText = movesText;
        }
        int highest = board.highestTile();
        int target = board.target();
        if (highest != cachedHighest || target != cachedTarget) {
            cachedHighest = highest;
            cachedTarget = target;
            highestText = s(R.string.merge_highest) + " " + highest;
            resultHighestText = String.valueOf(highest);
            progressRatio = progressRatio(highest, target);
            progressPercentText = Math.round(progressRatio * 100f) + "%";
        }
        int undos = board.undosLeft();
        if (undos != cachedUndos) {
            cachedUndos = undos;
            undoLeftText = host.text(R.string.merge_undo_left, undos);
        }
        int mc = board.meteorCount();
        int mm = board.maxMeteors();
        if (mc != cachedMeteors || mm != cachedMaxMeteors) {
            cachedMeteors = mc;
            cachedMaxMeteors = mm;
            meteorCountText = host.text(R.string.merge_meteor_count, mc, mm);
        }
        int combo = board.combo();
        if (combo != cachedCombo) {
            cachedCombo = combo;
            comboText = host.text(R.string.merge_combo, combo);
        }
        int maxCombo = board.maxCombo();
        if (maxCombo != cachedMaxCombo) {
            cachedMaxCombo = maxCombo;
            maxComboText = s(R.string.merge_max_combo) + " " + maxCombo;
            resultComboText = String.valueOf(maxCombo);
        }
        int shattered = board.meteorsShattered();
        if (shattered != cachedShattered) {
            cachedShattered = shattered;
            resultMeteorsText = String.valueOf(shattered);
        }
        if (shownEnergy != cachedEnergyShown) {
            cachedEnergyShown = shownEnergy;
            energyValueText = shownEnergy + " / " + Merge2048Board.ENERGY_MAX;
        }
        int goalKey = (target << 1) | (board.won() ? 1 : 0);
        if (goalKey != cachedGoalKey) {
            cachedGoalKey = goalKey;
            resultGoalText = target + " · "
                    + s(board.won() ? R.string.merge_result_goal_done : R.string.merge_result_goal_miss);
        }
        int rank = host.currentRank();
        int rankKey = (rank > 0 && host.currentEntry() != null) ? rank : -1;
        if (rankKey != cachedRankKey) {
            cachedRankKey = rankKey;
            resultRankText = rankKey > 0 ? host.text(R.string.merge_current_rank, rankKey)
                    : s(R.string.merge_current_rank_none);
        }
        int saveKey = host.resultCleared() ? 2 : (host.stored() ? 1 : 0);
        if (saveKey != cachedSaveKey) {
            cachedSaveKey = saveKey;
            resultSaveText = s(saveKey == 2 ? R.string.merge_result_cleared
                    : saveKey == 1 ? R.string.merge_result_saved : R.string.merge_result_unstored);
        }
        int secs = resultSeconds();
        if (secs != resultSecondsShown) {
            resultSecondsShown = secs;
            resultTimeText = formatTime(secs);
        }
        int score = board.score();
        if (score != resultScoreShown) {
            resultScoreShown = score;
            resultScoreText = formatScore(score);
        }
    }

    private void updateBestTexts() {
        List<Entry> ranking = host.ranking();
        int bestScore = -1;
        int bestTile = 0;
        for (int i = 0; i < ranking.size(); i++) {
            Entry entry = ranking.get(i);
            if (entry.score > bestScore) bestScore = entry.score;
            if (entry.highest > bestTile) bestTile = entry.highest;
        }
        if (bestScore != bestScoreShown) {
            bestScoreShown = bestScore;
            bestScoreText = bestScore < 0 ? "" : formatScore(bestScore);
        }
        if (bestTile != bestTileShown) {
            bestTileShown = bestTile;
            bestTileText = bestTile <= 0 ? "" : String.valueOf(bestTile);
        }
    }

    private void ensureModeTexts() {
        if (roamName != null) return;
        roamName = s(R.string.merge_mode_roam);
        stormName = s(R.string.merge_mode_storm);
        roamSub = s(R.string.merge_mode_roam_sub);
        stormSub = s(R.string.merge_mode_storm_sub);
        roamMultText = s(R.string.merge_score) + " "
                + String.format(Locale.ROOT, "×%.2f", Mode.ROAM.scorePercent / 100f);
        stormMultText = s(R.string.merge_score) + " "
                + String.format(Locale.ROOT, "×%.2f", Mode.STORM.scorePercent / 100f);
        stormBonusText = s(R.string.merge_storm_bonus);
        roamChips = buildChips(roamSub, roamMultText);
        stormChips = buildChips(stormSub, stormMultText);
    }

    private void applyModeTexts(Mode mode) {
        cachedMode = mode;
        boolean storm = mode == Mode.STORM;
        modeNameText = storm ? stormName : roamName;
        modeSubText = storm ? stormSub : roamSub;
        modeDetailText = s(R.string.merge_goal) + " " + mode.target;
        modeHudMultText = storm ? stormBonusText : roamMultText;
        resultModeText = modeNameText;
        cachedUndos = -999;
        cachedMeteors = -999;
        cachedMaxMeteors = -1;
        cachedTarget = -1;
        cachedGoalKey = -1;
    }

    private static String[] buildChips(String sub, String multText) {
        if (sub == null || sub.isEmpty()) return new String[]{multText};
        String[] parts = sub.split(" · ");
        if (sub.indexOf('×') >= 0 || parts.length == 0) return parts;
        String[] out = new String[parts.length + 1];
        System.arraycopy(parts, 0, out, 0, parts.length);
        out[parts.length] = multText;
        return out;
    }

    // =======================================================================
    // Action tracking
    // =======================================================================

    private void handleAction(MoveResult result, int serial) {
        seenSerial = serial;
        if (result == null || result.action == null || result.action == Action.NONE) return;
        ensureModeTexts();
        if (board.mode() != cachedMode) applyModeTexts(board.mode());
        switch (result.action) {
            case START:
                beginStart();
                break;
            case SLIDE:
                beginSlide(result);
                break;
            case INVALID:
                beginInvalid(result);
                break;
            case UNDO:
                beginUndo(result);
                break;
            case NOVA:
                beginNova(result);
                break;
            default:
                break;
        }
    }

    private void beginStart() {
        particles.clear();
        floaters.clear();
        callouts.clear();
        waves.clear();
        slide = null;
        novaFx = null;
        shake = 0f;
        flash = 0f;
        invalidDir = null;
        invalidTime = 0f;
        undoTime = 0f;
        meteorWarn = 0f;
        energyReadyPulse = 0f;
        displayScore = 0f;
        shownScore = -1;
        scoreText = "0";
        displayEnergy = 0f;
        shownEnergy = 0;
        prevEnergy = 0;
        startFx = START_T;
        lastPhase = Phase.PLAYING;
        trackedMode = board.mode();
        if (board.mode() != cachedMode) applyModeTexts(board.mode());
        waves.add(new Shockwave(BOARD_CX, BOARD_CY, MINT, 18f, .58f, 660f, 6f));
        waves.add(new Shockwave(BOARD_CX, BOARD_CY, GOLD, 10f, .72f, 440f, 4f));
        for (int i = 0; i < 30; i++) {
            float a = random.nextFloat() * TAU;
            float r = 80f + random.nextFloat() * 280f;
            burst(BOARD_CX + (float) Math.cos(a) * r, BOARD_CY + (float) Math.sin(a) * r,
                    i % 3 == 0 ? GOLD : i % 3 == 1 ? MINT : 0xfffff2c0, 1, 170f, .78f, 4.2f,
                    i % 3 == 0 ? 1 : 0);
        }
        flash = .26f;
        flashColor = MINT;
        shake = .16f;
    }

    private void beginSlide(MoveResult r) {
        if (slide != null) flushSlide(slide);
        slide = null;

        int hiddenMask = 0;
        int adjMask = 0;
        int novaMask = 0;
        int expiredMask = 0;
        int[] mergeDest = new int[16];
        int firstMergeX = -1, firstMergeY = -1;
        for (int i = 0; i < r.moves.size(); i++) {
            TileMove m = r.moves.get(i);
            int fi = m.fromY * 4 + m.fromX;
            int ti = m.toY * 4 + m.toX;
            hiddenMask |= (1 << fi) | (1 << ti);
            if (m.merged && mergeDest[ti] == 0) {
                mergeDest[ti] = m.value * 2;
                if (firstMergeX < 0) {
                    firstMergeX = m.toX;
                    firstMergeY = m.toY;
                }
            }
        }
        int adjGain = 0;
        for (int i = 0; i < r.shattered.size(); i++) {
            Cell c = r.shattered.get(i);
            int idx = c.y * 4 + c.x;
            boolean adjacent = !r.rescue;
            if (r.rescue) {
                for (int d = 0; d < 16; d++) {
                    if (mergeDest[d] == 0) continue;
                    int dx = d % 4, dy = d / 4;
                    if ((dx == c.x && Math.abs(dy - c.y) == 1)
                            || (dy == c.y && Math.abs(dx - c.x) == 1)) {
                        adjacent = true;
                        break;
                    }
                }
            }
            if (adjacent) {
                adjMask |= 1 << idx;
                adjGain += Merge2048Board.METEOR_BONUS;
            } else {
                novaMask |= 1 << idx;
            }
        }
        for (int i = 0; i < r.expired.size(); i++) {
            Cell c = r.expired.get(i);
            expiredMask |= 1 << (c.y * 4 + c.x);
        }
        if (r.spawnX >= 0) hiddenMask |= 1 << (r.spawnY * 4 + r.spawnX);
        if (r.meteorSpawnX >= 0) hiddenMask |= 1 << (r.meteorSpawnY * 4 + r.meteorSpawnX);

        SlideAnim s = new SlideAnim();
        s.time = 0f;
        s.fromGrid = r.fromGrid;
        s.fromMeteors = r.fromMeteors;
        s.moves = r.moves;
        s.hiddenMask = hiddenMask;
        s.adjMask = adjMask;
        s.novaMask = novaMask;
        s.expiredMask = expiredMask;
        s.mergeDest = mergeDest;
        s.spawnX = r.spawnX;
        s.spawnY = r.spawnY;
        s.spawnValue = r.spawnValue;
        s.meteorSpawnX = r.meteorSpawnX;
        s.meteorSpawnY = r.meteorSpawnY;
        s.rescue = r.rescue;
        s.novaX = r.novaX;
        s.novaY = r.novaY;
        s.novaOld = r.novaOldValue;
        s.novaNew = r.novaNewValue;
        s.targetNow = r.targetReachedNow;
        s.gameOver = r.gameOver;
        s.adjGain = adjGain;
        slide = s;

        // Merge feedback: particles, rings, floating values and combo callouts.
        if (r.mergeCount > 0) {
            for (int d = 0; d < 16; d++) {
                if (mergeDest[d] == 0) continue;
                float cx = cellX(d % 4), cy = cellY(d / 4);
                int value = mergeDest[d];
                int color = tileAccent(value);
                int count = 8 + 4 * r.mergeCount + (value >= 256 ? 10 : 0) + (value >= 1024 ? 12 : 0);
                for (int i = 0; i < count; i++) {
                    burst(cx, cy, i % 4 == 0 ? 0xfffff2c0 : color, 1,
                            180f + Math.min(220f, value * .16f), .56f, 4.4f, i % 5 == 0 ? 1 : 0);
                }
                if (value >= 128 || r.mergeCount >= 2) {
                    waves.add(new Shockwave(cx, cy, color, 16f, .32f,
                            170f + Math.min(200f, value * .12f), 4f));
                }
                floaters.add(new Floater(cx, Math.max(BOARD_Y + 20f, cy - CELL * .32f),
                        "+" + value, color, 26f, .82f));
            }
            float shakeAdd = .20f + .09f * Math.min(4, r.mergeCount)
                    + (r.bestMerge >= 256 ? .26f : 0f) + (r.bestMerge >= 1024 ? .28f : 0f);
            shake = Math.max(shake, shakeAdd);
            if (r.bestMerge >= 512) {
                flash = Math.max(flash, .26f);
                flashColor = tileAccent(r.bestMerge);
            }
            if (r.comboGain > 0) {
                if (r.comboAfter >= 2 || r.mergeCount >= 2) {
                    int color = r.comboAfter >= 3 ? GOLD : MINT;
                    addCallout(host.text(R.string.merge_combo, r.comboAfter),
                            host.text(R.string.merge_combo_bonus, r.comboGain),
                            color, 38f, 1.02f, false);
                } else {
                    float fx = firstMergeX >= 0 ? cellX(firstMergeX) : BOARD_CX;
                    float fy = firstMergeY >= 0 ? cellY(firstMergeY) : BOARD_CY;
                    float bx = clamp(fx + CELL * .44f, BOARD_X + 48f, BOARD_X + BOARD_SIZE - 48f);
                    floaters.add(new Floater(bx, Math.max(BOARD_Y + 20f, fy - CELL * .32f),
                            "+" + r.comboGain, GOLD, 23f, .82f));
                }
            }
        }

        // Shatter callout (meteors broken by an adjacent merge).
        if (adjGain > 0) {
            addCallout(host.text(R.string.merge_meteor_shatter, adjGain), "", GOLD, 34f, .95f, false);
        }

        // Meteor incoming warning.
        if (r.meteorSpawnX >= 0) {
            meteorWarn = 1.5f;
            addCallout(host.text(R.string.merge_meteor_spawn),
                    host.text(R.string.merge_meteor_spawn_sub), CORAL, 34f, 1.12f, false);
            shake = Math.max(shake, .40f);
        }

        // Star energy just became ready (not on a rescue, which consumes it).
        boolean energyReady = !r.rescue && !r.gameOver && board.phase() == Phase.PLAYING
                && board.energy() >= Merge2048Board.ENERGY_MAX
                && prevEnergy < Merge2048Board.ENERGY_MAX;
        if (energyReady) {
            energyReadyPulse = 1f;
            addCallout(s(R.string.merge_energy_ready), s(R.string.merge_energy_hint),
                    GOLD, 36f, 1.02f, false);
            waves.add(new Shockwave(energyBarCx(), energyBarCy(), GOLD, 14f, .48f, 280f, 5f));
        }

        // Target reached / game over banners. A rescue nova shows its banner
        // after the burst, so the slide does not announce the end yet.
        if (r.targetReachedNow && !r.rescue) {
            float fx = BOARD_CX, fy = BOARD_CY;
            int[] hc = highestCell();
            if (hc != null) {
                fx = cellX(hc[0]);
                fy = cellY(hc[1]);
            }
            showEndBanner(true, fx, fy);
        } else if (r.gameOver && !r.rescue) {
            showEndBanner(false, BOARD_CX, BOARD_CY);
        }
        s.bannerShown = (r.targetReachedNow || r.gameOver) && !r.rescue;
    }

    private void beginInvalid(MoveResult r) {
        invalidDir = r.dir == null ? Dir.LEFT : r.dir;
        invalidTime = INVALID_T;
        shake = Math.max(shake, .22f);
        addCallout(s(R.string.merge_slide_blocked), "", GOLD, 32f, .82f, false);
    }

    private void beginUndo(MoveResult r) {
        slide = null;
        novaFx = null;
        invalidTime = 0f;
        addCallout(s(R.string.merge_undo_done), s(R.string.merge_undo_done_sub), MINT, 38f, 1.05f, true);
        undoTime = UNDO_T;
        shake = Math.max(shake, .22f);
        flash = Math.max(flash, .30f);
        flashColor = MINT;
        waves.add(new Shockwave(BOARD_CX, BOARD_CY, MINT, 24f, .52f, 560f, 5f));
        waves.add(new Shockwave(BOARD_CX, BOARD_CY, CYAN, 12f, .64f, 380f, 3f));
        for (int i = 0; i < 26; i++) {
            float a = random.nextFloat() * TAU;
            float rr = 120f + random.nextFloat() * 280f;
            burst(BOARD_CX + (float) Math.cos(a) * rr, BOARD_CY + (float) Math.sin(a) * rr,
                    i % 2 == 0 ? MINT : CYAN, 1, 150f, .72f, 3.8f, 1);
        }
    }

    private void beginNova(MoveResult r) {
        if (slide != null) {
            flushSlide(slide);
            slide = null;
        }
        int[] cells = new int[r.shattered.size()];
        for (int i = 0; i < cells.length; i++) {
            Cell c = r.shattered.get(i);
            cells[i] = c.y * 4 + c.x;
        }
        fireNovaCore(false, r.novaX, r.novaY, r.novaOldValue, r.novaNewValue, cells,
                r.targetReachedNow, r.gameOver, .17f);
    }

    private void flushSlide(SlideAnim s) {
        if (s == null) return;
        if (!s.shatterDone) {
            s.shatterDone = true;
            spawnShatterFx(s);
        }
        if (s.rescue && !s.novaFired) {
            s.novaFired = true;
            fireNovaForSlide(s);
        }
    }

    private void advanceSlide(float dt) {
        SlideAnim s = slide;
        if (s == null) return;
        s.time += dt;
        if (!s.shatterDone && s.time >= MERGE_START_T) {
            s.shatterDone = true;
            spawnShatterFx(s);
        }
        if (!s.meteorLandDone && s.meteorSpawnX >= 0 && s.time >= METEOR_LAND_T) {
            s.meteorLandDone = true;
            spawnMeteorLandingFx(s);
        }
        if (s.rescue && !s.novaFired && s.time >= NOVA_DELAY_T) {
            s.novaFired = true;
            fireNovaForSlide(s);
        }
        if (s.time >= SLIDE_END_T) {
            if (!s.shatterDone) {
                s.shatterDone = true;
                spawnShatterFx(s);
            }
            if (s.rescue && !s.novaFired) {
                s.novaFired = true;
                fireNovaForSlide(s);
            }
            slide = null;
        }
    }

    private void spawnShatterFx(SlideAnim s) {
        for (int i = 0; i < 16; i++) {
            int bit = 1 << i;
            boolean adj = (s.adjMask & bit) != 0;
            boolean exp = (s.expiredMask & bit) != 0;
            if (!adj && !exp) continue;
            float cx = cellX(i % 4), cy = cellY(i / 4);
            if (adj) {
                for (int k = 0; k < 9; k++) {
                    burst(cx, cy, k < 6 ? 0xff5a3a55 : 0xffc08aa8, 1, 330f, .62f, 6.2f,
                            k < 7 ? 2 : 0);
                }
                for (int k = 0; k < 7; k++) {
                    burst(cx, cy, k % 2 == 0 ? GOLD : 0xfffff2c0, 1, 300f, .72f, 4.4f, 1);
                }
                waves.add(new Shockwave(cx, cy, GOLD, 12f, .34f, 280f, 4.5f));
                floaters.add(new Floater(cx, cy - CELL * .24f,
                        "+" + Merge2048Board.METEOR_BONUS, GOLD, 25f, .86f));
                shake = Math.max(shake, .32f);
            } else {
                for (int k = 0; k < 6; k++) {
                    burst(cx, cy, k < 4 ? 0xff3a2c4a : 0xff8a6a8a, 1, 120f, .56f, 7f, 0);
                }
                for (int k = 0; k < 5; k++) {
                    burst(cx, cy, 0xffffb070, 1, 90f, .52f, 3.2f, 0);
                }
                waves.add(new Shockwave(cx, cy, 0xff8a7aa8, 10f, .32f, 140f, 3f));
            }
        }
    }

    private void spawnMeteorLandingFx(SlideAnim s) {
        float cx = cellX(s.meteorSpawnX), cy = cellY(s.meteorSpawnY);
        for (int k = 0; k < 12; k++) {
            burst(cx, cy + 30f, k < 8 ? 0xff5a3a55 : 0xffc08aa8, 1, 260f, .56f, 5.6f,
                    k < 9 ? 2 : 0);
        }
        for (int k = 0; k < 6; k++) {
            burst(cx, cy + 24f, 0xffffb070, 1, 200f, .62f, 3.8f, 0);
        }
        waves.add(new Shockwave(cx, cy, CORAL, 16f, .38f, 300f, 5f));
        shake = Math.max(shake, .32f);
    }

    private void fireNovaForSlide(SlideAnim s) {
        int count = Integer.bitCount(s.novaMask);
        int[] cells = new int[count];
        int n = 0;
        for (int i = 0; i < 16; i++) {
            if ((s.novaMask & (1 << i)) != 0) cells[n++] = i;
        }
        fireNovaCore(true, s.novaX, s.novaY, s.novaOld, s.novaNew, cells,
                s.targetNow, s.gameOver, .07f);
    }

    private void fireNovaCore(boolean rescue, int novaX, int novaY, int oldVal, int newVal,
            int[] meteorCells, boolean targetNow, boolean gameOver, float bannerDelay) {
        float cx = BOARD_CX, cy = BOARD_CY;
        float tx = novaX >= 0 ? cellX(novaX) : cx;
        float ty = novaY >= 0 ? cellY(novaY) : cy;
        addCallout(rescue ? s(R.string.merge_nova_rescue) : s(R.string.merge_nova_title),
                rescue ? s(R.string.merge_nova_rescue_sub) : s(R.string.merge_nova_sub),
                GOLD, 46f, 1.16f, true);
        flash = Math.max(flash, .68f);
        flashColor = 0xfffff2d0;
        shake = Math.max(shake, 1.05f);
        waves.add(new Shockwave(cx, cy, GOLD, 36f, .60f, 980f, 8f));
        waves.add(new Shockwave(cx, cy, MINT, 22f, .72f, 700f, 5f));
        waves.add(new Shockwave(cx, cy, WHITE, 12f, .42f, 1280f, 4f));
        for (int i = 0; i < 46; i++) {
            int color = i % 4 == 0 ? 0xfffff6d8 : i % 4 == 1 ? GOLD : i % 4 == 2 ? MINT : VIOLET;
            burst(cx, cy, color, 1, 520f, .86f, 5.2f, i % 3 == 0 ? 1 : 0);
        }
        for (int cell : meteorCells) {
            float mx = cellX(cell % 4), my = cellY(cell / 4);
            for (int i = 0; i < 8; i++) {
                burst(mx, my, i < 5 ? 0xff5a3a55 : 0xffc08aa8, 1, 330f, .66f, 6.2f,
                        i < 6 ? 2 : 0);
            }
            for (int i = 0; i < 4; i++) {
                burst(mx, my, i % 2 == 0 ? GOLD : 0xfffff2c0, 1, 300f, .72f, 4.4f, 1);
            }
            waves.add(new Shockwave(mx, my, GOLD, 10f, .34f, 260f, 4f));
            floaters.add(new Floater(mx, my - CELL * .26f,
                    "+" + Merge2048Board.METEOR_BONUS, GOLD, 24f, .92f));
        }
        if (newVal > 0) {
            for (int i = 0; i < 16; i++) {
                burst(tx, ty, i % 3 == 0 ? GOLD : i % 3 == 1 ? 0xfffff6d8 : MINT, 1,
                        300f, .82f, 4.8f, i % 2 == 0 ? 1 : 0);
            }
            waves.add(new Shockwave(tx, ty, GOLD, 12f, .44f, 380f, 5f));
            floaters.add(new Floater(tx, Math.max(BOARD_Y - 2f, ty - CELL * .62f),
                    "+" + newVal, GOLD, 30f, 1.02f));
        }
        if (targetNow) {
            for (int i = 0; i < 22; i++) {
                burst(tx, ty, i % 2 == 0 ? GOLD : 0xfffff6d8, 1, 380f, .92f, 5.2f, 1);
            }
        }
        NovaFx fx = new NovaFx();
        fx.time = 0f;
        fx.targetX = novaX;
        fx.targetY = novaY;
        fx.oldValue = oldVal;
        fx.newValue = newVal;
        fx.rescue = rescue;
        fx.bannerKind = targetNow ? 1 : (gameOver ? 2 : 0);
        fx.bannerDelay = bannerDelay;
        novaFx = fx;
    }

    private void advanceNova(float dt) {
        NovaFx fx = novaFx;
        if (fx == null) return;
        fx.time += dt;
        if (fx.bannerKind != 0) {
            fx.bannerDelay -= dt;
            if (fx.bannerDelay <= 0f) {
                int kind = fx.bannerKind;
                fx.bannerKind = 0;
                float fxX = fx.targetX >= 0 ? cellX(fx.targetX) : BOARD_CX;
                float fxY = fx.targetY >= 0 ? cellY(fx.targetY) : BOARD_CY;
                showEndBanner(kind == 1, fxX, fxY);
            }
        }
        if (fx.time > 1.25f && fx.bannerKind == 0) novaFx = null;
    }

    private void showEndBanner(boolean target, float focusX, float focusY) {
        if (target) {
            addCallout(s(R.string.merge_target_banner),
                    host.text(R.string.merge_target_banner_sub, board.target()),
                    GOLD, 46f, 1.25f, true);
            waves.add(new Shockwave(BOARD_CX, BOARD_CY, GOLD, 46f, .58f, 440f, 7f));
            waves.add(new Shockwave(focusX, focusY, 0xfffff6d8, 16f, .48f, 460f, 5f));
            for (int i = 0; i < 30; i++) {
                burst(focusX, focusY, i % 2 == 0 ? GOLD : 0xfffff2c0, 1, 430f, .86f, 4.8f, 1);
            }
            for (int i = 0; i < 14; i++) {
                burst(BOARD_CX, BOARD_CY, i % 2 == 0 ? GOLD : MINT, 1, 360f, .8f, 4.2f, 1);
            }
            flash = Math.max(flash, .44f);
            flashColor = GOLD;
            shake = Math.max(shake, .78f);
        } else {
            addCallout(s(R.string.merge_game_over_banner), s(R.string.merge_game_over_sub),
                    CORAL, 42f, 1.3f, true);
            flash = Math.max(flash, .28f);
            flashColor = CORAL;
            shake = Math.max(shake, .55f);
            for (int i = 0; i < 16; i++) {
                burst(BOARD_CX, BOARD_CY, i % 2 == 0 ? CORAL : 0xffffb0a0, 1, 260f, .8f, 4f, 0);
            }
        }
    }

    private void advanceAmbient(float dt) {
        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle p = particles.get(i);
            p.life -= dt;
            if (p.life <= 0) {
                particles.remove(i);
                continue;
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vy += p.gravity * dt;
            float damp = Math.max(0f, 1f - p.drag * dt);
            p.vx *= damp;
            p.vy *= damp;
            p.rotation += p.spin * dt;
        }
        for (int i = waves.size() - 1; i >= 0; i--) {
            Shockwave w = waves.get(i);
            w.life -= dt;
            if (w.life <= 0) {
                waves.remove(i);
                continue;
            }
            w.radius += w.speed * dt;
        }
        for (int i = floaters.size() - 1; i >= 0; i--) {
            Floater f = floaters.get(i);
            f.life -= dt;
            if (f.life <= 0) {
                floaters.remove(i);
                continue;
            }
            f.x += f.vx * dt;
            f.y += f.vy * dt;
            f.vy *= Math.max(0f, 1f - 1.6f * dt);
        }
        for (int i = callouts.size() - 1; i >= 0; i--) {
            Callout c = callouts.get(i);
            c.life -= dt;
            if (c.life <= 0) callouts.remove(i);
        }
    }

    private void addCallout(String title, String sub, int color, float size, float life,
            boolean clearFirst) {
        if (title == null || title.isEmpty()) return;
        if (clearFirst) callouts.clear();
        if (callouts.size() >= 2) callouts.remove(0);
        callouts.add(new Callout(title, sub == null ? "" : sub, color, size, life));
    }

    private void burst(float x, float y, int color, int count, float speed, float life,
            float size, int shape) {
        if (particles.size() >= MAX_PARTICLES) return;
        for (int i = 0; i < count && particles.size() < MAX_PARTICLES; i++) {
            float angle = random.nextFloat() * TAU;
            float v = speed * (.26f + random.nextFloat() * .74f);
            Particle p = new Particle();
            p.x = x + (random.nextFloat() - .5f) * 10f;
            p.y = y + (random.nextFloat() - .5f) * 10f;
            p.vx = (float) Math.cos(angle) * v;
            p.vy = (float) Math.sin(angle) * v - speed * .14f;
            p.life = p.maxLife = life * (.62f + random.nextFloat() * .52f);
            p.size = size * (.55f + random.nextFloat() * .9f);
            p.color = color;
            p.shape = shape;
            p.gravity = shape == 2 ? 540f : shape == 1 ? 150f : 240f;
            p.drag = shape == 2 ? 1.0f : 1.9f;
            p.rotation = random.nextFloat() * TAU;
            p.spin = (random.nextFloat() - .5f) * 8f;
            particles.add(p);
        }
    }

    void fxDenied(int messageRes) {
        if (messageRes == 0) return;
        addCallout(host.text(messageRes), "", GOLD, 34f, .92f, false);
        shake = Math.max(shake, .30f);
    }

    // =======================================================================
    // Lifecycle
    // =======================================================================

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
        callouts.clear();
        waves.clear();
        slide = null;
        novaFx = null;
        shake = 0f;
        flash = 0f;
        invalidDir = null;
        invalidTime = 0f;
        undoTime = 0f;
        startFx = 0f;
        meteorWarn = 0f;
        energyReadyPulse = 0f;
        modeSwitch = 0f;
        displayScore = board.score();
        shownScore = -1;
        scoreText = formatScore(Math.max(0, board.score()));
        displayEnergy = board.energy();
        shownEnergy = board.energy();
        prevEnergy = board.energy();
        emptyCells = countEmpty();
        liveMeteors = board.meteorCount();
        modeBlend = board.mode() == Mode.STORM ? 1f : 0f;
        trackedMode = board.mode();
        cachedMode = null;
        ensureModeTexts();
        applyModeTexts(board.mode());
        bestScoreShown = -1;
        bestTileShown = -1;
        updateBestTexts();
        cachedMoves = -1;
        cachedHighest = -1;
        cachedTarget = -1;
        cachedUndos = -999;
        cachedMeteors = -999;
        cachedMaxMeteors = -1;
        cachedCombo = -1;
        cachedMaxCombo = -1;
        cachedShattered = -1;
        cachedEnergyShown = -1;
        cachedGoalKey = -1;
        cachedRankKey = -999;
        cachedSaveKey = -1;
        shownTime = -1;
        resultSecondsShown = -1;
        resultScoreShown = -1;
        resultScoreText = formatScore(Math.max(0, board.score()));
        rankListRef = null;
        rankSize = -1;
        rankCurrentRef = null;
        rankRankRef = -999;
        rankClearedRef = !host.resultCleared();
        lastPhase = board.phase();
        // Sync the seen serial so history is never replayed. If resetEffects is
        // called after board.start() (instead of before), keep START pending so
        // the new run still plays its entrance.
        MoveResult last = board.lastResult();
        int serial = board.actionSerial();
        if (board.phase() == Phase.PLAYING && last != null && last.action == Action.START
                && board.moves() == 0) {
            seenSerial = serial - 1;
        } else {
            seenSerial = serial;
        }
    }

    String describe() {
        if (board.phase() == Phase.IDLE) {
            String mode = host.text(board.mode() == Mode.STORM
                    ? R.string.merge_mode_storm : R.string.merge_mode_roam);
            List<Entry> ranking = host.ranking();
            String best = host.text(R.string.merge_no_record);
            if (!ranking.isEmpty()) {
                int bestScore = 0;
                for (int i = 0; i < ranking.size(); i++) {
                    if (ranking.get(i).score > bestScore) bestScore = ranking.get(i).score;
                }
                best = formatScore(bestScore);
            }
            return host.text(R.string.merge_title_accessibility, mode, best);
        }
        if (board.phase() == Phase.OVER) {
            if (host.clearConfirm()) {
                String choice = host.text(host.clearChoice() == 0
                        ? R.string.merge_clear_cancel : R.string.merge_clear_yes);
                return host.text(R.string.merge_clear_accessibility, choice);
            }
            int action = host.selectedAction();
            if (action == 2 && host.ranking().isEmpty()) action = 1;
            String label = host.text(action == 0 ? R.string.merge_replay
                    : action == 1 ? R.string.merge_lobby : R.string.merge_clear_scores);
            int rank = host.currentRank();
            String rankText = rank > 0 && host.currentEntry() != null
                    ? host.text(R.string.merge_current_rank, rank)
                    : host.text(R.string.merge_current_rank_none);
            return host.text(R.string.merge_result_accessibility, board.score(),
                    board.highestTile(), rankText, label);
        }
        String mode = host.text(board.mode() == Mode.STORM
                ? R.string.merge_mode_storm : R.string.merge_mode_roam);
        return host.text(R.string.merge_accessibility, mode, board.score(),
                board.highestTile(), board.energy(), board.undosLeft(), board.meteorCount());
    }

    // =======================================================================
    // Top-level draw
    // =======================================================================

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        ensureModeTexts();
        if (board.mode() != cachedMode) applyModeTexts(board.mode());
        ensureBackdrop(width, height);
        if (backdrop != null) {
            canvas.drawBitmap(backdrop, 0, 0, null);
        } else {
            canvas.drawColor(BACKGROUND);
        }
        float scale = Math.min(width / (float) W, height / (float) H);
        float ox = (width - W * scale) / 2f;
        float oy = (height - H * scale) / 2f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);
        if (backdrop == null) drawBackdropDesign(canvas);
        Phase phase = board.phase();
        if (shake > 0f && phase != Phase.IDLE) {
            float amp = shake * 9f;
            canvas.translate((float) Math.sin(clock * 71f) * amp,
                    (float) Math.cos(clock * 59f) * amp * .65f);
        }
        drawTwinkles(canvas);
        if (phase == Phase.IDLE) {
            drawTitle(canvas);
        } else {
            drawGame(canvas);
            if (phase == Phase.OVER) drawResultTransition(canvas);
        }
        canvas.restore();
    }

    private void ensureBackdrop(int width, int height) {
        if (backdrop != null && backdropWidth == width && backdropHeight == height) return;
        if (backdropFailed) return;
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(BACKGROUND);
            float scale = Math.min(width / (float) W, height / (float) H);
            float ox = (width - W * scale) / 2f;
            float oy = (height - H * scale) / 2f;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);
            canvas.clipRect(0, 0, W, H);
            drawBackdropDesign(canvas);
            canvas.restore();
            releaseBackdrop();
            backdrop = bitmap;
            backdropWidth = width;
            backdropHeight = height;
        } catch (OutOfMemoryError | RuntimeException error) {
            if (bitmap != null) {
                try {
                    bitmap.recycle();
                } catch (RuntimeException ignored) {
                    // Nothing else to release.
                }
            }
            backdropFailed = true;
            releaseBackdrop();
        }
    }

    private void drawBackdropDesign(Canvas canvas) {
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setStyle(Paint.Style.FILL);
        bg.setShader(new LinearGradient(0, 0, W, H,
                new int[]{0xff050817, 0xff0a1130, 0xff1a103c, 0xff070a1c},
                new float[]{0f, .38f, .72f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H, bg);

        // Warm nebula upper right, cool nebula lower left, soft band across.
        bg.setShader(new RadialGradient(1560, 170, 650,
                new int[]{0x55ff8a5c, 0x33d24a72, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(1560, 170, 650, bg);
        bg.setShader(new RadialGradient(260, 830, 660,
                new int[]{0x3a7b4dff, 0x1c5a34c8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(260, 830, 660, bg);
        bg.setShader(new RadialGradient(960, 540, 780,
                new int[]{0x1f3b6dff, 0x102a4ab8, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(960, 540, 780, bg);
        bg.setShader(new RadialGradient(1720, 900, 540,
                new int[]{0x33ff6b8a, 0x1a8a3a6a, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(1720, 900, 540, bg);
        bg.setShader(new LinearGradient(0, 240, W, 820,
                new int[]{0x00000000, 0x12a8b8ff, 0x0effb0c8, 0x00000000},
                new float[]{0f, .35f, .7f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H, bg);

        // Large, quiet orbital arcs.
        Paint orbit = new Paint(Paint.ANTI_ALIAS_FLAG);
        orbit.setStyle(Paint.Style.STROKE);
        orbit.setStrokeWidth(2f);
        orbit.setColor(0x2286c8ff);
        canvas.save();
        canvas.rotate(-16f, 1660f, 210f);
        canvas.drawOval(new RectF(1190, 40, 2140, 470), orbit);
        orbit.setStrokeWidth(1.6f);
        orbit.setColor(0x1cffb0c8);
        canvas.drawOval(new RectF(1080, 100, 2240, 520), orbit);
        canvas.restore();
        orbit.setStrokeWidth(1.8f);
        orbit.setColor(0x1f86c8ff);
        canvas.save();
        canvas.rotate(14f, 250f, 300f);
        canvas.drawOval(new RectF(-90, 130, 640, 470), orbit);
        orbit.setColor(0x18b28bff);
        canvas.drawOval(new RectF(-40, 180, 700, 540), orbit);
        canvas.restore();
        orbit.setStrokeWidth(1.4f);
        orbit.setColor(0x144d7bff);
        canvas.save();
        canvas.rotate(-9f, 960f, 560f);
        canvas.drawOval(new RectF(320, 180, 1600, 940), orbit);
        canvas.restore();

        // Distant little planets.
        drawDistantPlanet(canvas, 1548f, 842f, 34f, 0xff7a5cff, 0xffc8a8ff);
        drawDistantPlanet(canvas, 424f, 168f, 19f, 0xff4a8de8, 0xffa8e0ff);
        drawDistantPlanet(canvas, 1782f, 456f, 12f, 0xffff9a7a, 0xffffe0c8);
        drawDistantPlanet(canvas, 92f, 610f, 14f, 0xff5ce0c8, 0xffc8fff2);
        drawDistantPlanet(canvas, 1338f, 96f, 10f, 0xffffc46b, 0xfffff2cc);

        // Static starfield.
        Random stars = new Random(0x2048L);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 230; i++) {
            float x = stars.nextFloat() * W;
            float y = stars.nextFloat() * H;
            float r = .6f + stars.nextFloat() * 1.8f;
            int alpha = 22 + stars.nextInt(104);
            int color = i % 9 == 0 ? 0xffffe0a8 : 0xffcfe8ff;
            if (i % 19 == 0) {
                dot.setColor(withAlpha(color, 20));
                canvas.drawCircle(x, y, r * 4.2f, dot);
            }
            dot.setColor(withAlpha(color, alpha));
            canvas.drawCircle(x, y, r, dot);
        }

        // Vignette and subtle frame.
        Paint vig = new Paint(Paint.ANTI_ALIAS_FLAG);
        vig.setShader(vignette);
        canvas.drawRect(0, 0, W, H, vig);
        Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        frame.setStyle(Paint.Style.STROKE);
        frame.setStrokeWidth(2f);
        frame.setColor(0x2276dcff);
        canvas.drawRoundRect(new RectF(22, 22, W - 22, H - 22), 30, 30, frame);
    }

    private void drawDistantPlanet(Canvas canvas, float cx, float cy, float r, int dark, int light) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(light, 26));
        canvas.drawCircle(cx, cy, r * 2.0f, paint);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(r, r);
        paint.setShader(new RadialGradient(-.35f, -.38f, 1.4f,
                new int[]{light, dark, 0xff160f2c},
                new float[]{0f, .62f, 1f}, Shader.TileMode.CLAMP));
        paint.setColor(WHITE);
        canvas.drawCircle(0f, 0f, 1f, paint);
        paint.setShader(null);
        canvas.restore();
    }

    private void drawTwinkles(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 38; i++) {
            float bx = (i * 173.3f + 41f) % W;
            float by = (i * 97.7f + 29f) % H;
            float x = bx + (float) Math.sin(clock * .26f + i * 1.7f) * 15f;
            float y = by + (float) Math.cos(clock * .21f + i * 1.3f) * 11f;
            float tw = .35f + .65f * (.5f + .5f * (float) Math.sin(clock * (.9f + (i % 5) * .22f) + i * 2.1f));
            int alpha = Math.round((i % 6 == 0 ? 160 : 100) * tw);
            paint.setColor(withAlpha(i % 6 == 0 ? 0xffffe6a8 : 0xffbfe8ff, alpha));
            canvas.drawCircle(x, y, (i % 7 == 0 ? 2.4f : 1.4f) + (i % 3) * .35f, paint);
            if (i % 13 == 0) {
                drawSparkle(canvas, x, y, 7f * (.6f + .8f * tw),
                        withAlpha(0xfffff2d0, Math.round(150 * tw)));
            }
        }
    }

    // =======================================================================
    // Title screen
    // =======================================================================

    private void drawTitle(Canvas canvas) {
        drawTitleOrbits(canvas);
        float bob1 = (float) Math.sin(clock * .55f) * 9f;
        float bob2 = (float) Math.cos(clock * .42f) * 7f;
        drawRingedPlanet(canvas, 256f + (float) Math.cos(clock * .31f) * 5f, 286f + bob1,
                86f, true, -.32f);
        drawRingedPlanet(canvas, 1674f + (float) Math.cos(clock * .27f + 1.2f) * 4f,
                246f + bob2, 42f, false, .36f);
        drawFloatingCores(canvas);
        drawRecordPanel(canvas);

        neonText(canvas, s(R.string.merge_title), 960f, 286f, 118f, titleShade, 0xffff9a5c);
        spacedCenter(canvas, s(R.string.merge_english), 960f, 348f, 30f, MINT, .22f);
        text(canvas, s(R.string.merge_subtitle), 960f, 400f, 24f, 0xffd2dcf4, regular,
                Paint.Align.CENTER);

        float pulse = .5f + .5f * (float) Math.sin(clock * 3.2f) + .45f * modeSwitch;
        float roamSel = clamp(1f - modeBlend, 0f, 1f);
        float stormSel = clamp(modeBlend, 0f, 1f);
        drawModeCard(canvas, 338f, CARD_BASE_Y, CARD_W, CARD_H, false, roamSel, pulse);
        drawModeCard(canvas, 982f, CARD_BASE_Y, CARD_W, CARD_H, true, stormSel, pulse);

        text(canvas, s(R.string.merge_mode_hint), 960f, 806f, 18f, 0xaab9d4f2, regular,
                Paint.Align.CENTER);
        float pressPulse = .5f + .5f * (float) Math.sin(clock * 3.8f);
        text(canvas, s(R.string.merge_press_start), 960f, 872f, 34f,
                withAlpha(GOLD, 150 + Math.round(pressPulse * 100)), bold, Paint.Align.CENTER);
        text(canvas, s(R.string.merge_controls_title), 960f, 922f, 14f, 0xff8fa6c8, bold,
                Paint.Align.CENTER);
        drawControlChips(canvas, 938f);
    }

    private void drawTitleOrbits(Canvas canvas) {
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        canvas.save();
        canvas.rotate(-8f, 960f, 340f);
        stroke.setStrokeWidth(1.8f);
        stroke.setColor(0x24a6d8ff);
        rect.set(300, 190, 1620, 520);
        canvas.drawOval(rect, stroke);
        stroke.setStrokeWidth(1.4f);
        stroke.setColor(0x1cffb0c8);
        rect.set(430, 235, 1490, 480);
        canvas.drawOval(rect, stroke);
        float a1 = clock * .32f;
        drawSatellite(canvas, 960f + (float) Math.cos(a1) * 660f,
                355f + (float) Math.sin(a1) * 165f, 5.5f, MINT);
        float a2 = clock * -.24f + 1.4f;
        drawSatellite(canvas, 960f + (float) Math.cos(a2) * 530f,
                357f + (float) Math.sin(a2) * 122f, 4.2f, GOLD);
        canvas.restore();
    }

    private void drawSatellite(Canvas canvas, float x, float y, float r, int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(color, 40));
        canvas.drawCircle(x, y, r * 3f, paint);
        paint.setColor(withAlpha(color, 230));
        canvas.drawCircle(x, y, r, paint);
        paint.setColor(withAlpha(WHITE, 180));
        canvas.drawCircle(x - r * .3f, y - r * .3f, r * .36f, paint);
    }

    private void drawFloatingCores(Canvas canvas) {
        for (int i = 0; i < FLOAT_CORE_V.length; i++) {
            float x = FLOAT_CORE_X[i] + (float) Math.sin(clock * .6f + i * 1.3f) * 11f;
            float y = FLOAT_CORE_Y[i] + (float) Math.cos(clock * .5f + i * 1.7f) * 9f;
            float alpha = .82f + .12f * (float) Math.sin(clock * .9f + i * 1.9f);
            drawStarCore(canvas, x, y, FLOAT_CORE_SIZE[i], FLOAT_CORE_V[i], alpha, 1f, 1f, .34f);
        }
    }

    private void drawRecordPanel(Canvas canvas) {
        float x = 1444f, y = 40f, w = 364f, h = 118f;
        panel(canvas, x, y, w, h, 20f, 0xd90d1736, 0x44607fb0, 0x6680c8ff);
        boolean empty = bestScoreText.isEmpty();
        text(canvas, s(R.string.merge_best), x + 24f, y + 42f, 14f, MUTED, bold,
                Paint.Align.LEFT);
        float scoreSize = empty ? 20f : fitSize(bestScoreText, 32f, 18f, 150f, condensed);
        text(canvas, empty ? s(R.string.merge_no_record) : bestScoreText, x + 24f, y + 90f,
                scoreSize, empty ? MUTED : GOLD, empty ? regular : condensed, Paint.Align.LEFT);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x335b7fae);
        canvas.drawLine(x + 184f, y + 24f, x + 184f, y + h - 24f, stroke);
        text(canvas, s(R.string.merge_best_tile), x + 204f, y + 42f, 14f, MUTED, bold,
                Paint.Align.LEFT);
        float tileSize = empty ? 20f : fitSize(bestTileText, 32f, 18f, 140f, condensed);
        text(canvas, empty ? s(R.string.merge_no_record) : bestTileText, x + 204f, y + 90f,
                tileSize, empty ? MUTED : MINT, empty ? regular : condensed, Paint.Align.LEFT);
    }

    private void drawRingedPlanet(Canvas canvas, float cx, float cy, float r, boolean warm,
            float tilt) {
        int glowColor = warm ? 0xffffb070 : 0xff70c8ff;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(glowColor, 18));
        canvas.drawCircle(cx, cy, r * 2.2f, paint);
        paint.setColor(withAlpha(glowColor, 26));
        canvas.drawCircle(cx, cy, r * 1.6f, paint);
        paint.setColor(withAlpha(glowColor, 40));
        canvas.drawCircle(cx, cy, r * 1.2f, paint);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        float deg = (float) Math.toDegrees(tilt);

        // Back half of the rings.
        canvas.save();
        canvas.rotate(deg, cx, cy);
        rect.set(cx - r * 1.95f, cy - r * .52f, cx + r * 1.95f, cy + r * .52f);
        ring.setStrokeWidth(r * .11f);
        ring.setColor(warm ? 0x99ffe0b0 : 0x9980dcff);
        canvas.drawOval(rect, ring);
        rect.set(cx - r * 1.62f, cy - r * .40f, cx + r * 1.62f, cy + r * .40f);
        ring.setStrokeWidth(r * .052f);
        ring.setColor(warm ? 0x66fff0d0 : 0x66c0f0ff);
        canvas.drawOval(rect, ring);
        canvas.restore();

        // Planet body with bands and highlight.
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(r, r);
        paint.setShader(warm ? warmPlanetShade : coolPlanetShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawCircle(0f, 0f, 1f, paint);
        paint.setShader(null);
        clip.reset();
        clip.addCircle(0f, 0f, 1f, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        paint.setColor(withAlpha(warm ? 0xfffff2d8 : 0xffe8fbff, 34));
        rect.set(-1.4f, -.56f, 1.4f, -.28f);
        canvas.drawOval(rect, paint);
        paint.setColor(withAlpha(warm ? 0xffb8426a : 0xff2a3a9a, 48));
        rect.set(-1.4f, .26f, 1.4f, .62f);
        canvas.drawOval(rect, paint);
        paint.setColor(0x55ffffff);
        canvas.drawCircle(-.36f, -.40f, .34f, paint);
        paint.setColor(0x66000000);
        canvas.drawCircle(.58f, .58f, .98f, paint);
        canvas.restore();
        canvas.restore();

        // Front arc of the rings.
        canvas.save();
        canvas.rotate(deg, cx, cy);
        rect.set(cx - r * 1.95f, cy - r * .52f, cx + r * 1.95f, cy + r * .52f);
        ring.setStrokeWidth(r * .11f);
        ring.setColor(warm ? 0xd9ffe6bc : 0xd990e4ff);
        canvas.drawArc(rect, 8f, 164f, false, ring);
        rect.set(cx - r * 1.62f, cy - r * .40f, cx + r * 1.62f, cy + r * .40f);
        ring.setStrokeWidth(r * .052f);
        ring.setColor(warm ? 0x99fff4dc : 0x99c8f4ff);
        canvas.drawArc(rect, 8f, 164f, false, ring);
        canvas.restore();

        // Moon on the tilted ring plane.
        float a = clock * .5f + (warm ? 0f : 2.1f);
        float dx = (float) Math.cos(a) * r * 1.95f;
        float dy = (float) Math.sin(a) * r * .52f;
        float ct = (float) Math.cos(tilt);
        float st = (float) Math.sin(tilt);
        float mx = cx + dx * ct - dy * st;
        float my = cy + dx * st + dy * ct;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(glowColor, 70));
        canvas.drawCircle(mx, my, r * .27f, paint);
        paint.setColor(warm ? 0xfffff0d0 : 0xffd0f4ff);
        canvas.drawCircle(mx, my, r * .14f, paint);
    }

    private void drawModeCard(Canvas canvas, float x, float baseTop, float w, float h,
            boolean storm, float sel, float pulse) {
        sel = clamp(sel, 0f, 1f);
        float y = baseTop - 14f * sel;
        int accent = storm ? ROSE : MINT;
        int ink = storm ? 0xffffd0e0 : 0xffd2fff8;
        if (sel > .02f) {
            for (int i = 3; i >= 1; i--) {
                float e = i * 7f;
                stroke.setShader(null);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(2.2f + i * 1.4f);
                stroke.setColor(withAlpha(accent, Math.round(42 * sel * (0.55f + 0.45f * pulse))));
                rect.set(x - e, y - e, x + w + e, y + h + e);
                canvas.drawRoundRect(rect, 26 + e * .5f, 26 + e * .5f, stroke);
            }
        }
        rect.set(x, y, x + w, y + h);
        paint.setShader(cardCoolShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(238);
        canvas.drawRoundRect(rect, 24, 24, paint);
        if (sel > .01f) {
            paint.setShader(cardWarmShade);
            paint.setAlpha(Math.round(234 * sel));
            canvas.drawRoundRect(rect, 24, 24, paint);
        }
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setColor(withAlpha(WHITE, Math.round(12 + 10 * sel)));
        rect2.set(x + 5f, y + 5f, x + w - 5f, y + h * .42f);
        canvas.drawRoundRect(rect2, 20, 20, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f + 2.2f * sel);
        stroke.setColor(blend(0x4a6f93c2, GOLD, sel));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 24, 24, stroke);
        if (sel > .02f) {
            paint.setColor(withAlpha(accent, Math.round(215 * sel)));
            rect.set(x + 42f, y + h - 7f, x + w - 42f, y + h - 3f);
            canvas.drawRoundRect(rect, 2, 2, paint);
        }

        // Target star core as the card's emblem.
        float pulseScale = 1f + .022f * sel * pulse;
        drawStarCore(canvas, x + 92f, y + h * .5f, 112f, storm ? 4096 : 2048,
                .68f + .32f * sel, pulseScale, pulseScale, .32f + .58f * sel);

        float textX = x + 178f;
        text(canvas, storm ? stormName : roamName, textX, y + 68f, 36f,
                blend(0xffc4d4ee, ink, sel), black, Paint.Align.LEFT);
        drawSelectBadge(canvas, x + w - 42f, y + 44f, sel, accent);
        drawChipRows(canvas, storm ? stormChips : roamChips, textX, y + 90f,
                w - 178f - 30f, sel, accent);
    }

    private void drawSelectBadge(Canvas canvas, float cx, float cy, float sel, int accent) {
        sel = clamp(sel, 0f, 1f);
        float pulse = .5f + .5f * (float) Math.sin(clock * 3.4f);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        if (sel > .05f) {
            paint.setColor(withAlpha(GOLD, Math.round((38 + 28 * pulse) * sel)));
            canvas.drawCircle(cx, cy, 25f, paint);
        }
        paint.setColor(blend(0x33182446, GOLD, sel));
        canvas.drawCircle(cx, cy, 17f, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.8f);
        stroke.setColor(blend(0x55708fb8, 0xfffff4c8, sel));
        canvas.drawCircle(cx, cy, 17f, stroke);
        float k = clamp((sel - .35f) / .45f, 0f, 1f);
        if (k > 0f) {
            drawSparkle(canvas, cx, cy, 10.5f * (.8f + .2f * k),
                    withAlpha(0xff231a05, Math.round(255 * k)));
        }
        if (k < 1f) {
            paint.setColor(withAlpha(0xff9fb4d6, Math.round(150 * (1f - k))));
            canvas.drawCircle(cx, cy, 5f, paint);
        }
    }

    private void drawChipRows(Canvas canvas, String[] chips, float x, float y, float maxW,
            float sel, int accent) {
        if (chips == null || chips.length == 0) return;
        float size = 15.5f;
        float gap = 7f;
        float rowX = x, rowY = y;
        for (String chip : chips) {
            float w = measure(chip, size, bold) + 22f;
            if (rowX > x && rowX + w > x + maxW) {
                rowX = x;
                rowY += 42f;
            }
            rect.set(rowX, rowY, rowX + w, rowY + 34f);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(blend(0x2e18234a, 0x3cffd66b, sel * .85f));
            canvas.drawRoundRect(rect, 17, 17, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.2f);
            stroke.setColor(blend(0x445b7fae, 0xa6ffd66b, sel));
            canvas.drawRoundRect(rect, 17, 17, stroke);
            text(canvas, chip, rowX + w / 2f, rowY + 23f, size,
                    blend(0xffa9bcdc, 0xfffae9b8, sel), bold, Paint.Align.CENTER);
            rowX += w + gap;
        }
    }

    private void drawControlChips(Canvas canvas, float topY) {
        String[] labels = {
                s(R.string.merge_control_slide), s(R.string.merge_control_nova),
                s(R.string.merge_control_undo), s(R.string.merge_control_pause)
        };
        int[] colors = {MINT, GOLD, VIOLET, CYAN};
        float gap = 18f;
        float[] widths = new float[4];
        float total = 0f;
        for (int i = 0; i < 4; i++) {
            widths[i] = measure(labels[i], 15f, regular) + 36f;
            total += widths[i];
        }
        total += gap * 3f;
        float x = (W - total) / 2f;
        for (int i = 0; i < 4; i++) {
            rect.set(x, topY, x + widths[i], topY + 38f);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xcc0e1734);
            canvas.drawRoundRect(rect, 19, 19, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.2f);
            stroke.setColor(withAlpha(colors[i], 86));
            canvas.drawRoundRect(rect, 19, 19, stroke);
            text(canvas, labels[i], x + widths[i] / 2f, topY + 25f, 15f,
                    withAlpha(colors[i], 225), regular, Paint.Align.CENTER);
            x += widths[i] + gap;
        }
    }

    // =======================================================================
    // Gameplay screen
    // =======================================================================

    private void drawGame(Canvas canvas) {
        drawHeader(canvas);
        drawBoard(canvas);
        drawHud(canvas);
        drawFooter(canvas);
        drawGameEffects(canvas);
        if (flash > 0f) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            int alpha = Math.min(96, Math.round(flash * 96f));
            paint.setColor(withAlpha(flashColor, alpha));
            canvas.drawRect(0, 0, W, H, paint);
        }
    }

    private void drawHeader(Canvas canvas) {
        boolean storm = board.mode() == Mode.STORM;
        drawMiniPlanet(canvas, 134f, 60f, 17f, storm);
        text(canvas, s(R.string.merge_title), 174f, 66f, 32f, TEXT, black, Paint.Align.LEFT);
        spacedTextLeft(canvas, s(R.string.merge_english), 176f, 94f, 13f, MINT, condensed, .18f);
        text(canvas, s(R.string.merge_best), HUD_RIGHT, 48f, 14f, MUTED, bold, Paint.Align.RIGHT);
        if (bestScoreText.isEmpty()) {
            text(canvas, s(R.string.merge_no_record), HUD_RIGHT, 86f, 20f, MUTED, regular,
                    Paint.Align.RIGHT);
        } else {
            float size = fitSize(bestScoreText, 30f, 18f, 230f, condensed);
            text(canvas, bestScoreText, HUD_RIGHT, 86f, size, GOLD, condensed, Paint.Align.RIGHT);
        }
    }

    private void drawMiniPlanet(Canvas canvas, float cx, float cy, float r, boolean storm) {
        int accent = storm ? ROSE : MINT;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(accent, 42));
        canvas.drawCircle(cx, cy, r * 1.7f, paint);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(r, r);
        paint.setShader(storm ? warmPlanetShade : coolPlanetShade);
        paint.setColor(WHITE);
        canvas.drawCircle(0f, 0f, 1f, paint);
        paint.setShader(null);
        paint.setColor(0x55ffffff);
        canvas.drawCircle(-.35f, -.38f, .32f, paint);
        canvas.restore();
        canvas.save();
        canvas.rotate(storm ? 24f : -24f, cx, cy);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(r * .24f);
        stroke.setColor(withAlpha(accent, 225));
        rect.set(cx - r * 1.8f, cy - r * .5f, cx + r * 1.8f, cy + r * .5f);
        canvas.drawArc(rect, 10f, 160f, false, stroke);
        canvas.restore();
    }

    private void drawFooter(Canvas canvas) {
        paint.setShader(footerFade);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(220f, 946f, 1700f, 947.6f, paint);
        paint.setShader(null);
        text(canvas, s(R.string.merge_game_footer), 960f, 1004f, 17f, 0xa8bdd6f2, regular,
                Paint.Align.CENTER);
    }

    private void drawBoard(Canvas canvas) {
        float push = invalidTime > 0f
                ? (float) Math.sin(Math.PI * (1f - invalidTime / INVALID_T)) * 20f : 0f;
        float px = 0f, py = 0f;
        if (invalidDir == Dir.UP) py = -push;
        else if (invalidDir == Dir.DOWN) py = push;
        else if (invalidDir == Dir.LEFT) px = -push;
        else if (invalidDir == Dir.RIGHT) px = push;

        float startElapsed = START_T - startFx;
        float boardScale = 1f;
        if (startFx > 0f) {
            float u = clamp(startElapsed / START_T, 0f, 1f);
            boardScale = .90f + .10f * easeOutBack(u);
        }
        float undoScale = 1f;
        if (undoTime > 0f) {
            float u = 1f - undoTime / UNDO_T;
            undoScale = 1f + .012f * (float) Math.sin(Math.PI * u);
        }
        canvas.save();
        if (boardScale != 1f || undoScale != 1f) {
            canvas.scale(boardScale * undoScale, boardScale * undoScale, BOARD_CX, BOARD_CY);
        }
        if (px != 0f || py != 0f) canvas.translate(px, py);
        drawBoardFrame(canvas);
        if (slide != null) drawSlideBoard(canvas);
        else drawFinalBoard(canvas, startElapsed);
        canvas.restore();
    }

    private void drawBoardFrame(Canvas canvas) {
        boolean over = board.phase() == Phase.OVER;
        boolean tight = !over && emptyCells <= 3;
        boolean meteor = !over && liveMeteors > 0;
        float pulse = .5f + .5f * (float) Math.sin(clock * 4.2f);
        int accent = over ? 0xff6f86b8
                : tight ? blend(CORAL, GOLD, pulse)
                : meteor ? blend(WARM, GOLD, pulse) : CYAN;
        for (int i = 4; i >= 1; i--) {
            float expand = i * 7f;
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2.4f + i * 1.6f);
            float base = tight ? 36f : meteor ? 28f : 20f;
            stroke.setColor(withAlpha(accent, Math.round(base * (1f - i * .14f)
                    * (0.6f + 0.4f * pulse) * (over ? .5f : 1f))));
            rect.set(FRAME_X - expand, FRAME_Y - expand,
                    FRAME_X + FRAME_W + expand, FRAME_Y + FRAME_H + expand);
            canvas.drawRoundRect(rect, 34 + expand * .5f, 34 + expand * .5f, stroke);
        }
        rect.set(FRAME_X, FRAME_Y, FRAME_X + FRAME_W, FRAME_Y + FRAME_H);
        paint.setShader(boardShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawRoundRect(rect, 34, 34, paint);
        paint.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.2f);
        stroke.setColor(withAlpha(accent, 165));
        canvas.drawRoundRect(rect, 34, 34, stroke);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(0x334a6aa0);
        rect.set(FRAME_X + 8f, FRAME_Y + 8f, FRAME_X + FRAME_W - 8f, FRAME_Y + FRAME_H - 8f);
        canvas.drawRoundRect(rect, 28, 28, stroke);

        // Recessed board well.
        paint.setColor(0xaa060b1c);
        rect.set(BOARD_X - 9f, BOARD_Y - 9f, BOARD_X + BOARD_SIZE + 9f, BOARD_Y + BOARD_SIZE + 9f);
        canvas.drawRoundRect(rect, 26, 26, paint);

        // Soft orbital lines inside the well, clipped to the well.
        canvas.save();
        clip.reset();
        rect2.set(BOARD_X - 6f, BOARD_Y - 6f, BOARD_X + BOARD_SIZE + 6f, BOARD_Y + BOARD_SIZE + 6f);
        clip.addRoundRect(rect2, 24, 24, Path.Direction.CW);
        canvas.clipPath(clip);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f);
        stroke.setColor(0x2686c8ff);
        canvas.drawCircle(BOARD_CX, BOARD_CY, 360f, stroke);
        stroke.setColor(0x1effb0c8);
        canvas.drawCircle(BOARD_CX, BOARD_CY, 432f, stroke);
        stroke.setColor(0x18b28bff);
        canvas.save();
        canvas.rotate(-22f, BOARD_CX, BOARD_CY);
        rect.set(BOARD_CX - 520f, BOARD_CY - 210f, BOARD_CX + 520f, BOARD_CY + 210f);
        canvas.drawOval(rect, stroke);
        canvas.restore();
        canvas.restore();

        // 16 recessed cells.
        for (int i = 0; i < 16; i++) drawCell(canvas, i % 4, i / 4);

        // Warning brackets when the board is nearly full.
        if (tight) {
            float p2 = .5f + .5f * (float) Math.sin(clock * 5.4f);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(4f);
            stroke.setColor(withAlpha(CORAL, Math.round(120 + 100 * p2)));
            float inset = 12f, len = 46f;
            float l = FRAME_X + inset, t = FRAME_Y + inset;
            float r = FRAME_X + FRAME_W - inset, b = FRAME_Y + FRAME_H - inset;
            canvas.drawLine(l, t + len, l, t, stroke);
            canvas.drawLine(l, t, l + len, t, stroke);
            canvas.drawLine(r - len, t, r, t, stroke);
            canvas.drawLine(r, t, r, t + len, stroke);
            canvas.drawLine(l, b - len, l, b, stroke);
            canvas.drawLine(l, b, l + len, b, stroke);
            canvas.drawLine(r - len, b, r, b, stroke);
            canvas.drawLine(r, b, r, b - len, stroke);
        }
    }

    private void drawCell(Canvas canvas, int gx, int gy) {
        float cx = cellX(gx), cy = cellY(gy);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(CELL, CELL);
        rect.set(-.5f, -.5f, .5f, .5f);
        paint.setShader(cellShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(WHITE);
        canvas.drawRoundRect(rect, .135f, .135f, paint);
        paint.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(.014f);
        stroke.setColor(0x3a4a6aa0);
        canvas.drawRoundRect(rect, .135f, .135f, stroke);
        // Inner top shadow + lower lip make the slot read as recessed.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33000000);
        rect.set(-.40f, -.43f, .40f, -.36f);
        canvas.drawRoundRect(rect, .05f, .05f, paint);
        paint.setColor(0x14ffffff);
        rect.set(-.40f, .40f, .40f, .43f);
        canvas.drawRoundRect(rect, .04f, .04f, paint);
        paint.setColor(0x228fd8ff);
        canvas.drawCircle(0f, 0f, .026f, paint);
        stroke.setStrokeWidth(.012f);
        stroke.setColor(0x1e8fd8ff);
        canvas.drawCircle(0f, 0f, .09f, stroke);
        canvas.restore();
    }

    private void drawFinalBoard(Canvas canvas, float startElapsed) {
        for (int i = 0; i < 16; i++) {
            int gx = i % 4, gy = i / 4;
            int value = board.grid(gx, gy);
            int fuse = board.meteorLife(gx, gy);
            float cx = cellX(gx), cy = cellY(gy);
            if (value > 0) {
                float scale = 1f;
                float alpha = 1f;
                if (startFx > 0f) {
                    float dist = Math.min(1f,
                            (Math.abs(cx - BOARD_CX) + Math.abs(cy - BOARD_CY)) / 716f);
                    float delay = .03f + .16f * dist;
                    float u = clamp((startElapsed - delay) / .22f, 0f, 1f);
                    if (u <= 0f) continue;
                    scale = .45f + .55f * easeOutBack(u);
                    alpha = Math.min(1f, u * 3.2f);
                }
                drawStarCore(canvas, cx, cy, CELL, value, alpha, scale, scale, 0f);
            } else if (fuse > 0) {
                drawMeteor(canvas, cx, cy, CELL, fuse, 1f, 1f, 1f);
            }
        }
    }

    private void drawSlideBoard(Canvas canvas) {
        SlideAnim s = slide;
        float t = s.time;
        float p = clamp(t / SLIDE_T, 0f, 1f);
        float pe = 1f - (1f - p) * (1f - p) * (1f - p);
        boolean arrived = t >= MERGE_START_T;

        // Static tiles from the pre-slide snapshot.
        for (int i = 0; i < 16; i++) {
            int v = s.fromGrid[i];
            if (v <= 0 || (s.hiddenMask & (1 << i)) != 0) continue;
            int val = v;
            if (s.novaFired && (i % 4) == s.novaX && (i / 4) == s.novaY) val = s.novaNew;
            drawStarCore(canvas, cellX(i % 4), cellY(i / 4), CELL, val, 1f, 1f, 1f, 0f);
        }

        // Meteors: survivors show the decremented fuse; cleared ones are
        // replaced by debris / nova effects.
        for (int i = 0; i < 16; i++) {
            int fromM = s.fromMeteors[i];
            if (fromM <= 0) continue;
            int bit = 1 << i;
            float cx = cellX(i % 4), cy = cellY(i / 4);
            if ((s.adjMask & bit) != 0) {
                if (!arrived) drawMeteor(canvas, cx, cy, CELL, fromM, 1f, 1f, 1f);
            } else if ((s.novaMask & bit) != 0) {
                if (!s.novaFired) drawMeteor(canvas, cx, cy, CELL, fromM, 1f, 1f, 1f);
            } else if ((s.expiredMask & bit) != 0) {
                if (!arrived) {
                    drawMeteor(canvas, cx, cy, CELL, 1, 1f, 1f, 0f);
                } else if (t < EXPIRE_END_T) {
                    float u = clamp((t - MERGE_START_T) / (EXPIRE_END_T - MERGE_START_T), 0f, 1f);
                    drawMeteor(canvas, cx, cy, CELL * (1f - .45f * u), 1, 1f - u, 1f, 0f);
                }
            } else {
                drawMeteor(canvas, cx, cy, CELL, Math.max(1, fromM - 1), 1f, 1f, 1f);
            }
        }

        // Incoming meteor: warning ring, then fall and impact.
        if (s.meteorSpawnX >= 0) {
            float tx = cellX(s.meteorSpawnX), ty = cellY(s.meteorSpawnY);
            if (t >= .06f && t < METEOR_LAND_T) {
                float wp = .5f + .5f * (float) Math.sin(clock * 11f);
                stroke.setShader(null);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(3f + 2f * wp);
                stroke.setColor(withAlpha(CORAL, Math.round(150 + 90 * wp)));
                rect.set(tx - CELL * .46f, ty - CELL * .46f, tx + CELL * .46f, ty + CELL * .46f);
                canvas.drawRoundRect(rect, 26, 26, stroke);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(CORAL, Math.round(24 + 22 * wp)));
                canvas.drawRoundRect(rect, 26, 26, paint);
            }
            if (t >= METEOR_FALL_START_T) {
                float u = clamp((t - METEOR_FALL_START_T) / (METEOR_LAND_T - METEOR_FALL_START_T),
                        0f, 1f);
                float fall = u * u;
                float fy = ty - (1f - fall) * 330f;
                if (u < 1f) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    for (int k = 3; k >= 1; k--) {
                        paint.setColor(withAlpha(0xffff9a6b, Math.max(0, 36 - k * 8)));
                        canvas.drawCircle(tx, fy - k * 22f, CELL * .30f * (1f - k * .16f), paint);
                    }
                }
                drawMeteor(canvas, tx, fy, CELL, board.meteorFuse(), Math.min(1f, u * 3f + .25f),
                        1f, 1f);
            }
        }

        // Sliding tiles: non-merged first, then the two halves of each merge.
        for (int pass = 0; pass < 2; pass++) {
            for (int mi = 0; mi < s.moves.size(); mi++) {
                TileMove m = s.moves.get(mi);
                if ((pass == 0) == m.merged) continue;
                if (m.merged && arrived) continue;
                float x, y;
                float tx = cellX(m.toX), ty = cellY(m.toY);
                if (t >= SLIDE_T) {
                    x = tx;
                    y = ty;
                } else {
                    x = lerp(cellX(m.fromX), tx, pe);
                    y = lerp(cellY(m.fromY), ty, pe);
                }
                int val = m.value;
                if (!m.merged && s.novaFired && arrived
                        && m.toX == s.novaX && m.toY == s.novaY) {
                    val = s.novaNew;
                }
                float sx = 1f, sy = 1f;
                if (!m.merged && p < 1f) {
                    float stretch = (float) Math.sin(Math.PI * p);
                    if (m.fromY == m.toY) {
                        sx = 1f + .05f * stretch;
                        sy = 1f - .035f * stretch;
                    } else {
                        sy = 1f + .05f * stretch;
                        sx = 1f - .035f * stretch;
                    }
                }
                drawStarCore(canvas, x, y, CELL, val, 1f, sx, sy, 0f);
            }
        }

        // Merge results squash on impact and rebound.
        for (int i = 0; i < 16; i++) {
            int merged = s.mergeDest[i];
            if (merged == 0 || !arrived) continue;
            float u = clamp((t - MERGE_START_T) / POP_T, 0f, 1f);
            float sx, sy;
            if (u < .30f) {
                float k = u / .30f;
                sx = 1f + .20f * k;
                sy = 1f - .20f * k;
            } else if (u < .64f) {
                float k = (u - .30f) / .34f;
                sx = 1.20f - .30f * k;
                sy = .80f + .32f * k;
            } else {
                float k = (u - .64f) / .36f;
                sx = .90f + .10f * k;
                sy = 1.12f - .12f * k;
            }
            int val = merged;
            if (s.novaFired && (i % 4) == s.novaX && (i / 4) == s.novaY) val = s.novaNew;
            float boost = u < .5f ? .55f * (1f - u * 2f) : 0f;
            drawStarCore(canvas, cellX(i % 4), cellY(i / 4), CELL, val, 1f, sx, sy, boost);
        }

        // Newly spawned core pops in.
        if (s.spawnX >= 0 && t >= SPAWN_START_T) {
            float u = clamp((t - SPAWN_START_T) / SPAWN_T, 0f, 1f);
            float sc = .34f + .66f * easeOutBack(u);
            int val = s.spawnValue;
            if (s.novaFired && s.spawnX == s.novaX && s.spawnY == s.novaY) val = s.novaNew;
            float boost = u < .6f ? .5f * (1f - u / .6f) : 0f;
            drawStarCore(canvas, cellX(s.spawnX), cellY(s.spawnY), CELL, val,
                    Math.min(1f, .35f + u * 2.4f), sc, sc, boost);
        }
    }

    // --- star core ----------------------------------------------------------

    private void drawStarCore(Canvas canvas, float cx, float cy, float size, int value,
            float alpha, float scaleX, float scaleY, float glowBoost) {
        if (value <= 0 || alpha <= .001f || scaleX <= .001f || scaleY <= .001f) return;
        int idx = tileIndex(value);
        int glowColor = TILE_GLOW[idx];
        float baseGlow = value >= 2048 ? 1f : value >= 1024 ? .82f : value >= 512 ? .58f
                : value >= 128 ? .36f : 0f;
        float glow = baseGlow + glowBoost;
        float pulse = .72f + .28f * (float) Math.sin(clock * 2.6f + idx);
        if (glow > .01f) {
            paint.setShader(tileGlowShades[idx]);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round(Math.min(255f, 150f * glow * pulse) * alpha));
            canvas.save();
            canvas.translate(cx, cy);
            canvas.scale(scaleX, scaleY);
            canvas.drawCircle(0f, 0f, size * (.96f + .10f * glow), paint);
            canvas.restore();
            paint.setShader(null);
            paint.setAlpha(255);
        }

        // Body / shadow / gloss in a normalized local transform.
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(size * scaleX, size * scaleY);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0x000000, Math.round(118 * alpha)));
        rect.set(-.47f, -.43f, .47f, .55f);
        canvas.drawRoundRect(rect, .16f, .16f, paint);
        paint.setShader(tileShades[idx]);
        paint.setColor(WHITE);
        paint.setAlpha(Math.round(255 * alpha));
        rect.set(-.5f, -.5f, .5f, .5f);
        canvas.drawRoundRect(rect, .15f, .15f, paint);
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setColor(withAlpha(WHITE, Math.round(34 * alpha)));
        rect.set(-.43f, -.43f, .43f, -.03f);
        canvas.drawRoundRect(rect, .12f, .12f, paint);
        paint.setColor(withAlpha(WHITE, Math.round(58 * alpha)));
        canvas.drawCircle(-.29f, -.30f, .075f, paint);
        paint.setColor(withAlpha(0x000000, Math.round(26 * alpha)));
        rect.set(-.44f, .26f, .44f, .44f);
        canvas.drawRoundRect(rect, .12f, .12f, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(value >= 1024 ? .034f : .024f);
        stroke.setColor(withAlpha(TILE_BORDER[idx], Math.round((value >= 1024 ? 235 : 165) * alpha)));
        rect.set(-.485f, -.485f, .485f, .485f);
        canvas.drawRoundRect(rect, .145f, .145f, stroke);
        if (value >= 1024) {
            stroke.setStrokeWidth(.012f);
            stroke.setColor(withAlpha(glowColor, Math.round(90 * alpha)));
            rect.set(-.56f, -.56f, .56f, .56f);
            canvas.drawRoundRect(rect, .18f, .18f, stroke);
        }
        canvas.restore();

        if (value >= 1024) {
            float tw = .6f + .4f * (float) Math.sin(clock * 3.1f + idx * 1.3f);
            drawSparkle(canvas, cx + size * .34f * scaleX, cy - size * .34f * scaleY,
                    size * .11f * tw, withAlpha(0xfffffff2, Math.round(230 * alpha)));
            drawSparkle(canvas, cx - size * .36f * scaleX, cy + size * .30f * scaleY,
                    size * .075f * tw, withAlpha(glowColor, Math.round(210 * alpha)));
        }

        // Number, scaled with the core so squash/rebound feels tactile.
        String label = Integer.toString(value);
        int digits = label.length();
        float start = digits <= 2 ? size * .58f : digits == 3 ? size * .46f
                : digits == 4 ? size * .37f : digits == 5 ? size * .30f
                : digits == 6 ? size * .25f : size * .21f;
        float fsize = fitSize(label, start, size * .15f, size * .84f, rounded);
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(rounded);
        textPaint.setTextSize(fsize);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(withAlpha(TILE_INK[idx], Math.round(255 * alpha)));
        boolean lightInk = TILE_INK[idx] == 0xffffffff;
        if (lightInk) {
            textPaint.setShadowLayer(fsize * .07f, 0f, fsize * .045f,
                    withAlpha(0x000000, Math.round(120 * alpha)));
        } else {
            textPaint.setShadowLayer(fsize * .045f, 0f, fsize * .03f,
                    withAlpha(0xffffffff, Math.round(48 * alpha)));
        }
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scaleX, scaleY);
        float baseline = -(textPaint.ascent() + textPaint.descent()) / 2f;
        canvas.drawText(label, 0f, baseline, textPaint);
        canvas.restore();
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void drawSparkle(Canvas canvas, float x, float y, float radius, int color) {
        drawSparkle(canvas, x, y, radius, color, 0f);
    }

    private void drawSparkle(Canvas canvas, float x, float y, float radius, int color,
            float rotation) {
        if (radius <= .1f) return;
        canvas.save();
        canvas.translate(x, y);
        if (rotation != 0f) canvas.rotate((float) Math.toDegrees(rotation));
        canvas.scale(radius, radius);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(sparklePath, paint);
        canvas.restore();
    }

    // --- meteor -------------------------------------------------------------

    private void drawMeteor(Canvas canvas, float cx, float cy, float size, int fuse,
            float alpha, float scale, float glow) {
        if (alpha <= .001f || scale <= .001f || size <= .5f) return;
        float a = clamp(alpha, 0f, 1f);
        int f = Math.max(0, Math.min(6, fuse));
        boolean urgent = f <= 1;
        float pulse = .5f + .5f * (float) Math.sin(clock * 9f);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(size * scale, size * scale);

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0x000000, Math.round(110 * a)));
        rect.set(-.36f, .36f, .36f, .50f);
        canvas.drawOval(rect, paint);

        if (glow > 0f || urgent) {
            paint.setShader(meteorGlowShade);
            paint.setAlpha(Math.round(Math.min(255f,
                    (urgent ? 120f + 70f * pulse : 70f) * glow) * a));
            canvas.drawCircle(0f, -.02f, .84f, paint);
            paint.setShader(null);
            paint.setAlpha(255);
        }

        paint.setShader(meteorShade);
        paint.setColor(WHITE);
        paint.setAlpha(Math.round(255 * a));
        canvas.drawPath(rockPath, paint);
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setColor(withAlpha(0xff1e1228, Math.round(118 * a)));
        canvas.drawPath(rockFacetPath, paint);

        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(.035f);
        stroke.setColor(withAlpha(0xffc79ab8, Math.round(150 * a)));
        canvas.drawPath(rockPath, stroke);

        stroke.setStrokeWidth(.075f);
        stroke.setColor(withAlpha(0xffff8a4d, Math.round((urgent ? 140 : 84) * a)));
        canvas.drawPath(crackA, stroke);
        canvas.drawPath(crackB, stroke);
        canvas.drawPath(crackC, stroke);
        stroke.setStrokeWidth(.032f);
        stroke.setColor(withAlpha(urgent ? 0xffffd0a0 : 0xffffb060,
                Math.round((urgent ? 255 : 220) * a)));
        canvas.drawPath(crackA, stroke);
        canvas.drawPath(crackB, stroke);
        canvas.drawPath(crackC, stroke);

        paint.setShader(meteorCoreShade);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(Math.round((urgent ? 230 : 170) * a));
        canvas.drawCircle(-.02f, .02f, .24f, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        // Fuse pill: six lead dots.
        paint.setColor(withAlpha(0xff140d20, Math.round(216 * a)));
        rect.set(-.35f, .20f, .35f, .43f);
        canvas.drawRoundRect(rect, .10f, .10f, paint);
        stroke.setStrokeWidth(.018f);
        stroke.setColor(withAlpha(urgent ? 0xffff8a6b : 0xffb07a9a, Math.round((urgent ? 210 : 160) * a)));
        canvas.drawRoundRect(rect, .10f, .10f, stroke);
        for (int i = 0; i < 6; i++) {
            float px = (i - 2.5f) * .098f;
            float py = .315f;
            if (i < f) {
                paint.setColor(withAlpha(urgent ? 0xffff6b5c : 0xffffc46b,
                        Math.round((urgent ? 150 + 100 * pulse : 236) * a)));
                canvas.drawCircle(px, py, .052f, paint);
                paint.setColor(withAlpha(0xfffff2d0, Math.round(230 * a)));
                canvas.drawCircle(px, py, .026f, paint);
            } else {
                paint.setColor(withAlpha(0xff3a2c52, Math.round(200 * a)));
                canvas.drawCircle(px, py, .036f, paint);
            }
        }
        canvas.restore();
    }

    // --- HUD ----------------------------------------------------------------

    private void drawHud(Canvas canvas) {
        boolean storm = board.mode() == Mode.STORM;
        boolean over = board.phase() == Phase.OVER;
        boolean tight = !over && emptyCells <= 3;
        boolean meteor = !over && liveMeteors > 0;
        float pulse = .5f + .5f * (float) Math.sin(clock * 4.2f);

        // Row A: mode badge + steps / time.
        float ax = HUD_X, ay = ROW_A_Y, aw = 400f, ah = ROW_A_H;
        int modeAccent = storm ? ROSE : MINT;
        panel(canvas, ax, ay, aw, ah, 20f, storm ? 0xe62a1436 : 0xe60c1a3a,
                withAlpha(modeAccent, 110), withAlpha(modeAccent, 175));
        drawMiniPlanet(canvas, ax + 42f, ay + ah / 2f, 17f, storm);
        text(canvas, modeNameText, ax + 74f, ay + 42f, 27f, TEXT, black, Paint.Align.LEFT);
        text(canvas, modeDetailText, ax + 76f, ay + 72f, 14f, 0xffb8c8e6, bold, Paint.Align.LEFT);
        String pillText = modeHudMultText;
        float pillW = measure(pillText, 13.5f, bold) + 24f;
        pill(canvas, ax + aw - 20f - pillW, ay + 29f, pillW, 32f, pillText,
                withAlpha(modeAccent, 46), withAlpha(modeAccent, 238), 13.5f);

        float sx = HUD_X + 422f, sy = ROW_A_Y, sw = 484f, sh = ROW_A_H;
        panel(canvas, sx, sy, sw, sh, 20f, PANEL, BORDER, 0x6680c8ff);
        text(canvas, s(R.string.merge_moves), sx + 32f, sy + 34f, 14f, MUTED, bold,
                Paint.Align.LEFT);
        text(canvas, movesText, sx + 32f, sy + 74f, 32f, TEXT, condensed, Paint.Align.LEFT);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x335b7fae);
        canvas.drawLine(sx + sw / 2f, sy + 22f, sx + sw / 2f, sy + sh - 22f, stroke);
        text(canvas, s(R.string.merge_time), sx + sw / 2f + 32f, sy + 34f, 14f, MUTED, bold,
                Paint.Align.LEFT);
        text(canvas, timeText, sx + sw / 2f + 32f, sy + 74f, 32f, TEXT, condensed,
                Paint.Align.LEFT);

        // Row B: score + target progress.
        float bx = HUD_X, by = ROW_B_Y, bw = HUD_W, bh = ROW_B_H;
        panel(canvas, bx, by, bw, bh, 22f, PANEL,
                tight ? withAlpha(CORAL, Math.round(130 + 80 * pulse)) : BORDER,
                tight ? withAlpha(CORAL, 210) : 0x6680c8ff);
        text(canvas, s(R.string.merge_score), bx + 32f, by + 40f, 16f, MUTED, bold,
                Paint.Align.LEFT);
        float scoreSize = fitSize(scoreText, 68f, 36f, 336f, rounded);
        drawGoldText(canvas, scoreText, bx + 30f, by + 134f, scoreSize, Paint.Align.LEFT);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x2b5f7fb0);
        canvas.drawLine(bx + 392f, by + 26f, bx + 392f, by + bh - 26f, stroke);
        float tx = bx + 424f, tw = bw - 424f - 28f;
        text(canvas, s(R.string.merge_target_progress), tx, by + 40f, 15f, MUTED, bold,
                Paint.Align.LEFT);
        text(canvas, highestText, tx + tw, by + 40f, 16f,
                tight ? blend(CORAL, 0xffffe8a8, pulse) : 0xffd6e4ff, bold, Paint.Align.RIGHT);
        drawProgressBar(canvas, tx, by + 58f, tw, 26f, tight, pulse);
        text(canvas, s(R.string.merge_goal) + " " + board.target(), tx, by + 116f, 15f, MUTED,
                bold, Paint.Align.LEFT);
        text(canvas, progressPercentText, tx + tw, by + 116f, 15f, 0xffcfe0ff, bold,
                Paint.Align.RIGHT);
        if (tight) {
            drawWarningIcon(canvas, tx + 10f, by + 150f, 9f,
                    withAlpha(CORAL, Math.round(190 + 60 * pulse)));
            text(canvas, s(R.string.merge_board_tight), tx + 30f, by + 156f, 16f,
                    withAlpha(0xffffc2a8, Math.round(210 + 45 * pulse)), bold, Paint.Align.LEFT);
        }

        // Row C: star energy.
        float ex = HUD_X, ey = ROW_C_Y, ew = HUD_W, eh = ROW_C_H;
        boolean full = shownEnergy >= Merge2048Board.ENERGY_MAX;
        boolean justReady = energyReadyPulse > 0f;
        panel(canvas, ex, ey, ew, eh, 22f, PANEL,
                full ? withAlpha(GOLD, Math.round(140 + 80 * pulse)) : BORDER,
                full ? GOLD : 0x6680c8ff);
        text(canvas, s(R.string.merge_energy), ex + 32f, ey + 44f, 18f, TEXT, bold,
                Paint.Align.LEFT);
        text(canvas, energyValueText, ex + 102f, ey + 44f, 22f, full ? GOLD : MINT, condensed,
                Paint.Align.LEFT);
        if (full) {
            float pp = .5f + .5f * (float) Math.sin(clock * 5.4f);
            String ready = s(R.string.merge_energy_ready);
            float rw = measure(ready, 18f, black) + 42f;
            float rx = ex + ew - 30f - rw;
            for (int i = 2; i >= 1; i--) {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(2.5f + i * 2f);
                stroke.setColor(withAlpha(GOLD, Math.round(34 * pp * (1f - i * .2f))));
                rect.set(rx - i * 5f, ey + 20f - i * 5f, rx + rw + i * 5f, ey + 58f + i * 5f);
                canvas.drawRoundRect(rect, 19 + i * 5f, 19 + i * 5f, stroke);
            }
            pill(canvas, rx, ey + 20f, rw, 38f, ready,
                    withAlpha(GOLD, 76 + Math.round(40 * pp)), 0xff231a05, 18f);
        } else {
            text(canvas, s(R.string.merge_energy_hint), ex + ew - 30f, ey + 42f, 15f,
                    0xff8fa5c8, regular, Paint.Align.RIGHT);
        }
        drawEnergyBar(canvas, ex + 32f, ey + 62f, ew - 64f, 34f, full, pulse, justReady);
        String hint;
        int hintColor;
        boolean hintBold = false;
        if (full) {
            hint = s(R.string.merge_energy_hint);
            hintColor = withAlpha(GOLD, 200 + Math.round(45 * pulse));
        } else {
            hint = s(R.string.merge_energy_auto);
            hintColor = tight ? 0xffffb3a8 : 0xff8fa5c8;
            hintBold = tight;
        }
        text(canvas, hint, ex + 32f, ey + 154f, 15f, hintColor, hintBold ? bold : regular,
                Paint.Align.LEFT);

        // Row D: undo / meteor / combo cards.
        drawUndoCard(canvas, HUD_X, ROW_D_Y, 278f, ROW_D_H);
        drawMeteorCard(canvas, HUD_X + 300f, ROW_D_Y, 292f, ROW_D_H, meteor, pulse);
        drawComboCard(canvas, HUD_X + 614f, ROW_D_Y, 292f, ROW_D_H, over);
    }

    private void drawProgressBar(Canvas canvas, float x, float y, float w, float h,
            boolean tight, float pulse) {
        float fill = clamp(progressRatio, 0f, 1f);
        rect.set(x, y, x + w, y + h);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xcc0a1228);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.4f);
        stroke.setColor(tight ? withAlpha(CORAL, Math.round(150 + 70 * pulse)) : 0x555b7fae);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, stroke);
        if (fill > .004f) {
            float fw = Math.max(h, w * fill);
            canvas.save();
            rect.set(x, y, x + fw, y + h);
            clip.reset();
            clip.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW);
            canvas.clipPath(clip);
            paint.setShader(progressShade);
            paint.setColor(WHITE);
            canvas.drawRect(x, y, x + fw, y + h, paint);
            paint.setShader(null);
            paint.setColor(0x2effffff);
            rect.set(x + 5f, y + 3f, x + fw - 5f, y + h * .46f);
            canvas.drawRoundRect(rect, h * .28f, h * .28f, paint);
            canvas.restore();
        }
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(0x2e081430);
        for (int i = 1; i < 10; i++) {
            float tx = x + w * i / 10f;
            canvas.drawLine(tx, y + 6f, tx, y + h - 6f, stroke);
        }
        if (fill > .01f) {
            float kx = x + w * fill;
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(WHITE, 235));
            canvas.drawCircle(Math.min(x + w - h * .5f, Math.max(x + h * .5f, kx)), y + h / 2f,
                    h * .2f, paint);
        }
        if (fill >= .999f) {
            float tw = .5f + .5f * (float) Math.sin(clock * 4.6f);
            drawSparkle(canvas, x + w - 5f, y + 2f, 9f + 4f * tw,
                    withAlpha(0xfffff6d8, Math.round(190 + 60 * tw)));
        }
    }

    private void drawEnergyBar(Canvas canvas, float x, float y, float w, float h,
            boolean full, float pulse, boolean justReady) {
        float fill = clamp(displayEnergy / Merge2048Board.ENERGY_MAX, 0f, 1f);
        rect.set(x, y, x + w, y + h);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xcc0a1228);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.4f);
        stroke.setColor(0x555b7fae);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, stroke);
        if (full || justReady) {
            float g = (full ? .42f + .58f * pulse : 1f) * (.72f + .28f * Math.min(1f, energyReadyPulse));
            for (int i = 2; i >= 1; i--) {
                stroke.setStrokeWidth(2.5f + i * 2.5f);
                stroke.setColor(withAlpha(GOLD, Math.round(46 * g * (1f - i * .22f))));
                rect.set(x - i * 6f, y - i * 6f, x + w + i * 6f, y + h + i * 6f);
                canvas.drawRoundRect(rect, h / 2f + i * 6f, h / 2f + i * 6f, stroke);
            }
        }
        if (fill > .004f) {
            float fw = Math.max(h, w * fill);
            canvas.save();
            rect.set(x, y, x + fw, y + h);
            clip.reset();
            clip.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW);
            canvas.clipPath(clip);
            paint.setShader(energyShade);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(WHITE);
            canvas.drawRect(x, y, x + fw, y + h, paint);
            paint.setShader(null);
            paint.setColor(0x2effffff);
            rect.set(x + 5f, y + 4f, x + fw - 5f, y + h * .46f);
            canvas.drawRoundRect(rect, h * .28f, h * .28f, paint);
            canvas.restore();
        }
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(0x33081430);
        for (int i = 1; i < 10; i++) {
            float tx = x + w * i / 10f;
            canvas.drawLine(tx, y + 7f, tx, y + h - 7f, stroke);
        }
        if (fill > .01f && fill < .999f) {
            float kx = x + w * fill;
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(WHITE, 235));
            canvas.drawCircle(kx - h * .5f, y + h / 2f, h * .21f, paint);
        }
        if (full) {
            float tw = .5f + .5f * (float) Math.sin(clock * 5f);
            drawSparkle(canvas, x + w - 4f, y + 2f, 10f + 4f * tw,
                    withAlpha(0xfffff6d8, Math.round(190 + 65 * tw)));
        }
    }

    private void drawUndoCard(Canvas canvas, float x, float y, float w, float h) {
        int left = board.undosLeft();
        int limit = board.undoLimit();
        boolean hasHistory = board.canUndo();
        boolean any = left > 0;
        boolean usable = any && hasHistory;
        int accent = usable ? MINT : 0xff5b7fae;
        panel(canvas, x, y, w, h, 20f, PANEL, any ? 0x446f93c2 : 0x2e4a6a90,
                usable ? withAlpha(MINT, 175) : 0x334a6a90);
        text(canvas, undoLeftText, x + 28f, y + 56f, 26f,
                usable ? TEXT : (any ? 0xffb9c8e6 : 0xff8194b6), black, Paint.Align.LEFT);
        float pipY = y + 104f;
        for (int i = 0; i < limit; i++) {
            float px = x + 44f + i * 46f;
            boolean on = i < left;
            if (on) {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(MINT, hasHistory ? 58 : 26));
                canvas.drawCircle(px, pipY, 22f, paint);
                paint.setColor(hasHistory ? MINT : 0xff55708f);
                canvas.drawCircle(px, pipY, 13f, paint);
                paint.setColor(withAlpha(WHITE, hasHistory ? 200 : 70));
                canvas.drawCircle(px - 4f, pipY - 4f, 5f, paint);
            } else {
                paint.setColor(0x33131d3c);
                canvas.drawCircle(px, pipY, 13f, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(1.6f);
                stroke.setColor(0x55708fb8);
                canvas.drawCircle(px, pipY, 13f, stroke);
            }
        }
        String hint = any ? s(R.string.merge_control_undo) : s(R.string.merge_undo_none);
        text(canvas, hint, x + 28f, y + 170f, 13.5f, usable ? 0xffa8bcdc : 0xffc7a6b4,
                regular, Paint.Align.LEFT);
    }

    private void drawMeteorCard(Canvas canvas, float x, float y, float w, float h,
            boolean meteor, float pulse) {
        boolean warn = meteor || meteorWarn > 0f;
        float mp = .5f + .5f * (float) Math.sin(clock * 4.6f);
        panel(canvas, x, y, w, h, 20f, warn ? 0xe62a172a : PANEL,
                warn ? withAlpha(CORAL, Math.round(110 + 90 * mp)) : 0x3c55759f,
                warn ? withAlpha(CORAL, 205) : 0x335b7fae);
        text(canvas, meteorCountText, x + 28f, y + 56f, 24f,
                warn ? blend(CORAL, 0xffffe8a8, mp) : 0xffc2d2ea, black, Paint.Align.LEFT);
        int maxM = board.maxMeteors();
        int slot = 0;
        for (int gy = 0; gy < 4 && slot < maxM; gy++) {
            for (int gx = 0; gx < 4 && slot < maxM; gx++) {
                int life = board.meteorLife(gx, gy);
                if (life <= 0) continue;
                drawMeteor(canvas, x + 54f + slot * 64f, y + 116f, 66f, life, 1f, .80f, 1f);
                slot++;
            }
        }
        for (int i = slot; i < maxM; i++) {
            float ix = x + 54f + i * 64f;
            float iy = y + 116f;
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x22131d3c);
            canvas.drawCircle(ix, iy, 21f, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.6f);
            stroke.setColor(0x3a5b7fae);
            canvas.drawCircle(ix, iy, 21f, stroke);
            paint.setColor(0x335b7fae);
            canvas.drawCircle(ix, iy, 4f, paint);
        }
        text(canvas, s(R.string.merge_meteor_hint), x + 28f, y + 184f, 13.5f,
                warn ? 0xffffc8b8 : 0xff8fa5c8, warn ? bold : regular, Paint.Align.LEFT);
    }

    private void drawComboCard(Canvas canvas, float x, float y, float w, float h, boolean over) {
        int combo = board.combo();
        boolean hot = combo >= 2 && !over;
        float cp = .5f + .5f * (float) Math.sin(clock * 5.8f);
        panel(canvas, x, y, w, h, 20f, hot ? 0xe62c1a2e : PANEL,
                hot ? withAlpha(GOLD, Math.round(120 + 90 * cp)) : 0x3c55759f,
                hot ? GOLD : 0x335b7fae);
        float badgeX = x + 28f, badgeY = y + 28f, badgeW = w - 56f, badgeH = 68f;
        rect.set(badgeX, badgeY, badgeX + badgeW, badgeY + badgeH);
        if (hot) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(blend(0xff3a2440, 0xff6a3a2e, cp));
            canvas.drawRoundRect(rect, 18, 18, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2f);
            stroke.setColor(withAlpha(GOLD, Math.round(190 + 55 * cp)));
            canvas.drawRoundRect(rect, 18, 18, stroke);
            drawSparkle(canvas, badgeX + badgeW - 18f, badgeY + 16f, 9f + 4f * cp,
                    withAlpha(0xfffff6d8, Math.round(180 + 70 * cp)));
        } else {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33131d3c);
            canvas.drawRoundRect(rect, 18, 18, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.2f);
            stroke.setColor(0x3c55759f);
            canvas.drawRoundRect(rect, 18, 18, stroke);
        }
        text(canvas, comboText, badgeX + badgeW / 2f, badgeY + 44f, hot ? 32f : 27f,
                hot ? withAlpha(GOLD, Math.round(235 + 20 * cp)) : (combo > 0 ? 0xffd6c49a : 0xffa8bcdc),
                black, Paint.Align.CENTER);
        text(canvas, maxComboText, x + w / 2f, y + 142f, 16f, 0xffa8bcdc, bold,
                Paint.Align.CENTER);
        int shownPips = Math.min(6, combo);
        float gap = 22f;
        float startX = x + w / 2f - (5 * gap) / 2f;
        for (int i = 0; i < 6; i++) {
            float px = startX + i * gap;
            float py = y + 180f;
            if (i < shownPips) {
                drawSparkle(canvas, px, py, 7.5f + (hot ? 2f * cp : 0f),
                        withAlpha(hot ? GOLD : 0xffb8a478, 235));
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x3a55759f);
                canvas.drawCircle(px, py, 3f, paint);
            }
        }
    }

    // --- board effects ------------------------------------------------------

    private void drawGameEffects(Canvas canvas) {
        // Nova target pulse.
        NovaFx fx = novaFx;
        if (fx != null && fx.targetX >= 0) {
            float t = fx.time;
            float a = clamp(1f - t / .72f, 0f, 1f);
            if (a > 0f) {
                float cx = cellX(fx.targetX), cy = cellY(fx.targetY);
                float p2 = .5f + .5f * (float) Math.sin(t * 16f);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(0xfffff2c8, Math.round((52 + 70 * p2) * a)));
                rect.set(cx - 96f, cy - 96f, cx + 96f, cy + 96f);
                canvas.drawRoundRect(rect, 30, 30, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(3f + 2f * p2);
                stroke.setColor(withAlpha(0xfffff2c8, Math.round(205 * a)));
                canvas.drawCircle(cx, cy, 88f + 26f * clamp(t / .5f, 0f, 1f), stroke);
                drawSparkle(canvas, cx + 66f, cy - 70f, 14f * (.6f + .4f * p2),
                        withAlpha(0xfffffff2, Math.round(225 * a)));
                drawSparkle(canvas, cx - 70f, cy + 62f, 10f * (.6f + .4f * p2),
                        withAlpha(GOLD, Math.round(200 * a)));
            }
        }
        // Shockwaves.
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < waves.size(); i++) {
            Shockwave w = waves.get(i);
            float life = Math.max(0f, w.life / w.maxLife);
            stroke.setStrokeWidth(Math.max(1.2f, w.width * (.35f + .65f * life)));
            stroke.setColor(withAlpha(w.color, Math.round(190 * life * life)));
            canvas.drawCircle(w.x, w.y, w.radius, stroke);
        }
        // Particles.
        for (int i = 0; i < particles.size(); i++) {
            Particle p = particles.get(i);
            float life = Math.max(0f, p.life / p.maxLife);
            int color = withAlpha(p.color, Math.round(238 * Math.min(1f, life * 1.9f)));
            if (p.shape == 1) {
                drawSparkle(canvas, p.x, p.y, p.size * (.5f + .5f * life), color, p.rotation);
            } else if (p.shape == 2) {
                canvas.save();
                canvas.translate(p.x, p.y);
                canvas.rotate((float) Math.toDegrees(p.rotation));
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                rect2.set(-p.size, -p.size * .6f, p.size, p.size * .6f);
                canvas.drawRoundRect(rect2, p.size * .32f, p.size * .32f, paint);
                canvas.restore();
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawCircle(p.x, p.y, p.size * (.45f + .55f * life), paint);
            }
        }
        // Floating scores.
        for (int i = 0; i < floaters.size(); i++) {
            Floater f = floaters.get(i);
            float alpha = Math.min(1f, f.life / .28f) * Math.min(1f, (f.maxLife - f.life) / .07f);
            if (alpha <= 0f) continue;
            drawFloater(canvas, f, alpha);
        }
        // Callouts.
        drawCallouts(canvas);
    }

    private void drawFloater(Canvas canvas, Floater f, float alpha) {
        textPaint.setShader(null);
        textPaint.setTypeface(black);
        textPaint.setTextSize(f.size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeWidth(6f);
        textPaint.setColor(withAlpha(0xff040712, Math.round(215 * alpha)));
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        canvas.drawText(f.text, f.x, f.y, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(withAlpha(f.color, Math.round(255 * alpha)));
        canvas.drawText(f.text, f.x, f.y, textPaint);
    }

    private void drawCallouts(Canvas canvas) {
        int n = callouts.size();
        if (n == 0) return;
        for (int i = 0; i < n; i++) {
            Callout c = callouts.get(i);
            float in = clamp((c.maxLife - c.life) / .13f, 0f, 1f);
            float out = clamp(c.life / .22f, 0f, 1f);
            float alpha = Math.min(1f, in * 1.6f) * out;
            if (alpha <= 0f) continue;
            float pop = .86f + .14f * easeOutBack(in);
            float cy = 520f + (i - (n - 1) * .5f) * 96f;
            drawCallout(canvas, c, BOARD_CX, cy, pop, alpha);
        }
    }

    private void drawCallout(Canvas canvas, Callout c, float cx, float cy, float pop,
            float alpha) {
        boolean hasSub = c.sub != null && !c.sub.isEmpty();
        float titleW = measure(c.title, c.size, black);
        float subW = hasSub ? measure(c.sub, 16f, regular) : 0f;
        float w = Math.max(titleW, subW) + 76f;
        float h = hasSub ? 88f : 66f;
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(pop, pop);
        float top = -h / 2f;
        // glow + pill
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(6f);
        stroke.setColor(withAlpha(c.color, Math.round(34 * alpha)));
        rect.set(-w / 2f - 4f, top - 4f, w / 2f + 4f, top + h + 4f);
        canvas.drawRoundRect(rect, 28, 28, stroke);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff0a1026, Math.round(232 * alpha)));
        rect.set(-w / 2f, top, w / 2f, top + h);
        canvas.drawRoundRect(rect, 24, 24, paint);
        paint.setColor(withAlpha(WHITE, Math.round(22 * alpha)));
        rect2.set(-w / 2f + 6f, top + 3f, w / 2f - 6f, top + h * .44f);
        canvas.drawRoundRect(rect2, 20, 20, paint);
        stroke.setStrokeWidth(2.6f);
        stroke.setColor(withAlpha(c.color, Math.round(205 * alpha)));
        rect.set(-w / 2f, top, w / 2f, top + h);
        canvas.drawRoundRect(rect, 24, 24, stroke);

        float baseline = top + h / 2f + c.size * .34f - (hasSub ? 12f : 0f);
        textPaint.setShader(null);
        textPaint.setTypeface(black);
        textPaint.setTextSize(c.size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeWidth(7f);
        textPaint.setColor(withAlpha(0xff040712, Math.round(225 * alpha)));
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        canvas.drawText(c.title, 0f, baseline, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(withAlpha(c.color, Math.round(255 * alpha)));
        canvas.drawText(c.title, 0f, baseline, textPaint);
        if (hasSub) {
            textPaint.setTypeface(regular);
            textPaint.setTextSize(16f);
            textPaint.setColor(withAlpha(0xffe6eefc, Math.round(228 * alpha)));
            canvas.drawText(c.sub, 0f, top + h - 18f, textPaint);
        }
        canvas.restore();
    }

    // =======================================================================
    // Result / leaderboard / clear confirm
    // =======================================================================

    private void drawResultTransition(Canvas canvas) {
        float ease;
        if (host.clearConfirm()) {
            ease = 1f;
        } else {
            ease = clamp((board.overTime() - RESULT_FADE_START)
                    / (Merge2048Board.RESULT_READY_TIME - RESULT_FADE_START), 0f, 1f);
        }
        if (ease <= 0f) return;
        float smooth = ease * ease * (3f - 2f * ease);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff040714, Math.round(214 * smooth)));
        canvas.drawRect(0, 0, W, H, paint);
        canvas.save();
        float sc = .955f + .045f * smooth;
        canvas.scale(sc, sc, 960f, 540f);
        canvas.translate(0f, (1f - smooth) * 26f);
        drawResultPanel(canvas, ease);
        canvas.restore();
        if (host.clearConfirm()) drawClearConfirm(canvas);
    }

    private void drawResultPanel(Canvas canvas, float ease) {
        float x = TITLE_FRAME_X, y = TITLE_FRAME_Y, w = TITLE_FRAME_W, h = TITLE_FRAME_H;
        boolean won = board.won();
        boolean storm = board.mode() == Mode.STORM;
        int accent = won ? GOLD : CYAN;
        // Panel body.
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xff070d22, Math.round(150 * ease)));
        rect.set(x + 8f, y + 14f, x + w + 8f, y + h + 14f);
        canvas.drawRoundRect(rect, 32, 32, paint);
        paint.setColor(withAlpha(0xff0a1230, Math.round(250 * ease)));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 30, 30, paint);
        paint.setColor(withAlpha(WHITE, Math.round(22 * ease)));
        rect.set(x + 6f, y + 6f, x + w - 6f, y + 130f);
        canvas.drawRoundRect(rect, 26, 26, paint);
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2.2f);
        stroke.setColor(withAlpha(0xff78a8e0, Math.round(0x66 * ease)));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 30, 30, stroke);
        paint.setColor(withAlpha(accent, Math.round(225 * ease)));
        rect.set(x + 44f, y + 2f, x + w - 44f, y + 6f);
        canvas.drawRoundRect(rect, 2, 2, paint);

        float lx = 144f;
        float rx = 880f;
        float rw = 896f;
        // Vertical divider.
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(withAlpha(0xff5f7fb0, Math.round(0x2b * ease)));
        canvas.drawLine(858f, y + 110f, 858f, y + 848f, stroke);

        // --- left column ---
        text(canvas, s(R.string.merge_result_title), lx, y + 74f, 40f, TEXT, black,
                Paint.Align.LEFT);
        float titleW = measure(s(R.string.merge_result_title), 40f, black);
        float badgeX = lx + titleW + 24f;
        if (host.newBest()) {
            String nb = s(R.string.merge_new_best);
            float nw = measure(nb, 17f, black) + 36f;
            pill(canvas, badgeX, y + 38f, nw, 36f, nb, GOLD, 0xff241a04, 17f);
            badgeX += nw + 12f;
        }
        if (storm) {
            String sb = s(R.string.merge_storm_bonus);
            float sw = measure(sb, 15f, bold) + 30f;
            pill(canvas, badgeX, y + 40f, sw, 32f, sb, 0x44ff8ab8, 0xffffd6e6, 15f);
        }

        if (won) {
            drawGoldText(canvas, s(R.string.merge_result_win_title), lx, y + 160f, 60f,
                    Paint.Align.LEFT, winShade);
        } else {
            text(canvas, s(R.string.merge_result_fail_title), lx, y + 160f, 60f, 0xffff9aa8,
                    black, Paint.Align.LEFT);
        }
        text(canvas, s(won ? R.string.merge_result_sub_win : R.string.merge_result_sub_fail),
                lx, y + 200f, 18f, MUTED, regular, Paint.Align.LEFT);
        divider(canvas, lx, y + 224f, 690f);

        text(canvas, s(R.string.merge_result_score), lx, y + 268f, 17f, MUTED, bold,
                Paint.Align.LEFT);
        float scoreSize = fitSize(resultScoreText, 70f, 36f, 680f, rounded);
        drawGoldText(canvas, resultScoreText, lx - 2f, y + 344f, scoreSize, Paint.Align.LEFT);

        boolean ranked = host.currentRank() > 0 && host.currentEntry() != null;
        text(canvas, resultRankText, lx, y + 388f, 22f, ranked ? GOLD : MUTED, bold,
                Paint.Align.LEFT);
        text(canvas, resultSaveText, lx + 690f, y + 388f, 16f,
                host.resultCleared() ? CORAL : (host.stored() ? 0xff9fe8d8 : 0xffd6b6a8),
                regular, Paint.Align.RIGHT);
        divider(canvas, lx, y + 412f, 690f);

        // Stats grid: 3 columns x 2 rows.
        float[] colX = {lx, lx + 220f, lx + 440f};
        String[] labels1 = {s(R.string.merge_result_mode), s(R.string.merge_result_highest),
                s(R.string.merge_result_moves)};
        String[] values1 = {resultModeText, resultHighestText, resultMovesText};
        int[] colors1 = {storm ? ROSE : MINT, CYAN, TEXT};
        String[] labels2 = {s(R.string.merge_result_time), s(R.string.merge_result_combo),
                s(R.string.merge_result_meteors)};
        String[] values2 = {resultTimeText, resultComboText, resultMeteorsText};
        int[] colors2 = {CYAN, GOLD, WARM};
        for (int i = 0; i < 3; i++) {
            drawResultStat(canvas, colX[i], y + 454f, labels1[i], values1[i], colors1[i]);
            drawResultStat(canvas, colX[i], y + 546f, labels2[i], values2[i], colors2[i]);
        }

        // Goal showcase with the target star core.
        float gy = y + 660f, gh = 152f;
        panel(canvas, lx, gy, 690f, gh, 22f, 0x55132044, 0x3c6088b8,
                won ? GOLD : (storm ? ROSE : MINT));
        drawStarCore(canvas, lx + 84f, gy + gh / 2f, 96f, board.target(), won ? 1f : .66f,
                1f, 1f, won ? .9f : .12f);
        text(canvas, s(R.string.merge_result_goal), lx + 164f, gy + 52f, 14f, MUTED, bold,
                Paint.Align.LEFT);
        text(canvas, resultGoalText, lx + 164f, gy + 100f, 28f,
                won ? GOLD : 0xffb9c8e6, black, Paint.Align.LEFT);

        // --- right column: leaderboard ---
        text(canvas, s(R.string.merge_ranking), rx, y + 72f, 28f, TEXT, black, Paint.Align.LEFT);
        drawSparkle(canvas, rx - 14f, y + 62f, 8f, withAlpha(GOLD, 210));
        float rankC = rx + 40f, scoreR = rx + 280f, highR = rx + 460f, modeC = rx + 560f,
                movesR = rx + 730f;
        text(canvas, s(R.string.merge_rank_header), rankC, y + 122f, 13f, 0xff8fa3c4, bold,
                Paint.Align.CENTER);
        text(canvas, s(R.string.merge_rank_score_header), scoreR, y + 122f, 13f, 0xff8fa3c4, bold,
                Paint.Align.RIGHT);
        text(canvas, s(R.string.merge_rank_highest_header), highR, y + 122f, 13f, 0xff8fa3c4,
                bold, Paint.Align.RIGHT);
        text(canvas, s(R.string.merge_rank_mode_header), modeC, y + 122f, 13f, 0xff8fa3c4, bold,
                Paint.Align.CENTER);
        text(canvas, s(R.string.merge_rank_moves_header), movesR, y + 122f, 13f, 0xff8fa3c4, bold,
                Paint.Align.RIGHT);
        divider(canvas, rx, y + 138f, rw);
        drawRanking(canvas, rx, y + 148f, rw);

        drawResultActions(canvas, x, y, w, h);
    }

    private void drawResultStat(Canvas canvas, float x, float labelY, String label, String value,
            int color) {
        text(canvas, label, x, labelY, 14f, MUTED, bold, Paint.Align.LEFT);
        float size = fitSize(value, 32f, 18f, 200f, condensed);
        text(canvas, value, x, labelY + 40f, size, color, condensed, Paint.Align.LEFT);
    }

    private void drawRanking(Canvas canvas, float x, float top, float w) {
        ensureRankCache();
        List<Entry> ranking = host.ranking();
        if (ranking.isEmpty()) {
            float cx = x + w / 2f;
            drawSparkle(canvas, cx - 42f, top + 124f, 13f, withAlpha(GOLD, 170));
            drawSparkle(canvas, cx, top + 96f, 20f, withAlpha(MINT, 200));
            drawSparkle(canvas, cx + 44f, top + 126f, 11f, withAlpha(VIOLET, 170));
            text(canvas, s(R.string.merge_ranking_empty), cx, top + 190f, 20f, 0xffa8bcdc,
                    regular, Paint.Align.CENTER);
            return;
        }
        Entry current = host.currentEntry();
        int currentRank = host.currentRank();
        int shown = Math.min(10, ranking.size());
        float rowH = 46f;
        for (int i = 0; i < shown; i++) {
            Entry e = ranking.get(i);
            boolean highlight = current != null && same(e, current);
            drawRankRow(canvas, x, top + i * rowH, w, i + 1, rankScores[i], rankHighest[i],
                    rankMoves[i], rankStorm[i], highlight);
        }
        float endY = top + shown * rowH;
        if (current != null && currentRank > 10) {
            text(canvas, "· · ·", x + w / 2f, endY + 26f, 18f, 0x8f85a0c4, bold,
                    Paint.Align.CENTER);
            drawRankRow(canvas, x, endY + 36f, w, currentRank, currentScoreText,
                    currentHighestText, currentMovesText, currentStorm, true);
            endY += 36f + rowH;
        }
        if (current != null && !host.stored() && !host.resultCleared()) {
            float noteY = endY + 34f;
            drawWarningIcon(canvas, x + 14f, noteY - 5f, 9f, withAlpha(CORAL, 230));
            text(canvas, s(R.string.merge_result_unstored), x + 34f, noteY, 16f, 0xffffb3a8,
                    bold, Paint.Align.LEFT);
        }
    }

    private void drawRankRow(Canvas canvas, float x, float rowTop, float w, int rank,
            String score, String highest, String moves, boolean storm, boolean highlight) {
        float rowH = 46f;
        if (highlight) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x3affd66b);
            rect.set(x + 2f, rowTop + 2f, x + w - 2f, rowTop + rowH - 4f);
            canvas.drawRoundRect(rect, 12, 12, paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.5f);
            stroke.setColor(0x88ffd66b);
            canvas.drawRoundRect(rect, 12, 12, stroke);
            paint.setColor(GOLD);
            rect.set(x + 2f, rowTop + 7f, x + 9f, rowTop + rowH - 9f);
            canvas.drawRoundRect(rect, 3, 3, paint);
        } else if ((rank & 1) == 0) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x0fffffff);
            rect.set(x + 2f, rowTop + 3f, x + w - 2f, rowTop + rowH - 3f);
            canvas.drawRoundRect(rect, 10, 10, paint);
        }
        int ink = highlight ? 0xffffe8a8 : 0xffe4ecfb;
        int soft = highlight ? 0xfffff0c0 : 0xffa8bcdc;
        float baseline = rowTop + 30f;
        text(canvas, String.valueOf(rank), x + 40f, baseline, 17f, ink, condensed,
                Paint.Align.CENTER);
        text(canvas, score, x + 280f, baseline, 19f, highlight ? GOLD : TEXT, condensed,
                Paint.Align.RIGHT);
        text(canvas, highest, x + 460f, baseline, 17f, soft, condensed, Paint.Align.RIGHT);
        text(canvas, storm ? s(R.string.merge_rank_storm_short) : s(R.string.merge_rank_roam_short),
                x + 560f, baseline, 16f, soft, bold, Paint.Align.CENTER);
        text(canvas, moves, x + 730f, baseline, 17f, soft, condensed, Paint.Align.RIGHT);
        if (highlight) {
            pill(canvas, x + w - 78f, rowTop + 10f, 64f, 26f, s(R.string.merge_this_run), GOLD,
                    0xff231a05, 13f);
        }
    }

    private void drawResultActions(Canvas canvas, float panelX, float panelY, float panelW,
            float panelH) {
        List<Entry> ranking = host.ranking();
        int count = ranking.isEmpty() ? 2 : 3;
        String[] labels = {s(R.string.merge_replay), s(R.string.merge_lobby),
                s(R.string.merge_clear_scores)};
        float bw = count == 3 ? 300f : 330f;
        float gap = 26f;
        float total = count * bw + (count - 1) * gap;
        float start = panelX + (panelW - total) / 2f;
        float by = panelY + panelH - 124f;
        float bh = 58f;
        int selected = host.selectedAction();
        if (selected < 0 || selected >= count) selected = 0;
        float pulse = .5f + .5f * (float) Math.sin(clock * 3.6f);
        for (int i = 0; i < count; i++) {
            boolean sel = selected == i;
            float bx = start + i * (bw + gap);
            rect.set(bx, by, bx + bw, by + bh);
            if (sel) {
                for (int g = 2; g >= 1; g--) {
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setStrokeWidth(3f + g * 3f);
                    stroke.setColor(withAlpha(GOLD, Math.round(32 * (0.6f + 0.4f * pulse))));
                    rect2.set(bx - g * 4f, by - g * 4f, bx + bw + g * 4f, by + bh + g * 4f);
                    canvas.drawRoundRect(rect2, 18 + g * 4f, 18 + g * 4f, stroke);
                }
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(GOLD);
                canvas.drawRoundRect(rect, 16, 16, paint);
                paint.setColor(0x33ffffff);
                rect2.set(bx + 5f, by + 4f, bx + bw - 5f, by + bh * .48f);
                canvas.drawRoundRect(rect2, 13, 13, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(2f);
                stroke.setColor(0xfffff4c8);
                canvas.drawRoundRect(rect, 16, 16, stroke);
                text(canvas, labels[i], bx + bw / 2f, by + 38f, 22f, 0xff211704, black,
                        Paint.Align.CENTER);
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x331a2b4d);
                canvas.drawRoundRect(rect, 16, 16, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(1.4f);
                stroke.setColor(0x66708fb8);
                canvas.drawRoundRect(rect, 16, 16, stroke);
                text(canvas, labels[i], bx + bw / 2f, by + 38f, 21f, 0xffc8d6ee, bold,
                        Paint.Align.CENTER);
            }
        }
        text(canvas, s(R.string.merge_rank_footer), panelX + panelW / 2f, panelY + panelH - 26f,
                15f, 0xff8fa6c8, regular, Paint.Align.CENTER);
    }

    private void drawClearConfirm(Canvas canvas) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xb002040a);
        canvas.drawRect(0, 0, W, H, paint);
        float x = 580f, y = 374f, w = 760f, h = 330f;
        for (int i = 3; i >= 1; i--) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2.5f + i * 2f);
            stroke.setColor(withAlpha(CORAL, Math.round(34 * (1f - i * .2f))));
            rect.set(x - i * 7f, y - i * 7f, x + w + i * 7f, y + h + i * 7f);
            canvas.drawRoundRect(rect, 26 + i * 6f, 26 + i * 6f, stroke);
        }
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x66000000);
        rect.set(x + 6f, y + 10f, x + w + 6f, y + h + 10f);
        canvas.drawRoundRect(rect, 26, 26, paint);
        paint.setColor(0xff0c1634);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 24, 24, paint);
        paint.setColor(0x14ffffff);
        rect.set(x + 6f, y + 6f, x + w - 6f, y + h * .46f);
        canvas.drawRoundRect(rect, 20, 20, paint);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f);
        stroke.setColor(withAlpha(CORAL, 190));
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, 24, 24, stroke);
        paint.setColor(withAlpha(CORAL, 220));
        rect.set(x + 36f, y + 2f, x + w - 36f, y + 6f);
        canvas.drawRoundRect(rect, 2, 2, paint);

        String title = s(R.string.merge_clear_title);
        float titleW = measure(title, 34f, black);
        drawWarningIcon(canvas, W / 2f - titleW / 2f - 28f, y + 70f, 14f, CORAL);
        text(canvas, title, W / 2f, y + 82f, 34f, TEXT, black, Paint.Align.CENTER);
        text(canvas, s(R.string.merge_clear_body), W / 2f, y + 132f, 18f, MUTED, regular,
                Paint.Align.CENTER);

        String[] labels = {s(R.string.merge_clear_cancel), s(R.string.merge_clear_yes)};
        float bw = 250f, bh = 62f, gap = 28f;
        float total = bw * 2 + gap;
        float start = W / 2f - total / 2f;
        float by = y + 170f;
        float pulse = .5f + .5f * (float) Math.sin(clock * 3.8f);
        for (int i = 0; i < 2; i++) {
            boolean sel = host.clearChoice() == i;
            float bx = start + i * (bw + gap);
            rect.set(bx, by, bx + bw, by + bh);
            if (sel) {
                for (int g = 2; g >= 1; g--) {
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setStrokeWidth(3f + g * 3f);
                    stroke.setColor(withAlpha(i == 1 ? CORAL : GOLD,
                            Math.round(34 * (0.6f + 0.4f * pulse))));
                    rect2.set(bx - g * 4f, by - g * 4f, bx + bw + g * 4f, by + bh + g * 4f);
                    canvas.drawRoundRect(rect2, 18 + g * 4f, 18 + g * 4f, stroke);
                }
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(i == 1 ? 0xffffb070 : GOLD);
                canvas.drawRoundRect(rect, 16, 16, paint);
                paint.setColor(0x33ffffff);
                rect2.set(bx + 5f, by + 4f, bx + bw - 5f, by + bh * .46f);
                canvas.drawRoundRect(rect2, 13, 13, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(2f);
                stroke.setColor(0xfffff4c8);
                canvas.drawRoundRect(rect, 16, 16, stroke);
                text(canvas, labels[i], bx + bw / 2f, by + 40f, 22f, 0xff211704, black,
                        Paint.Align.CENTER);
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x331a2b4d);
                canvas.drawRoundRect(rect, 16, 16, paint);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(1.4f);
                stroke.setColor(0x66708fb8);
                canvas.drawRoundRect(rect, 16, 16, stroke);
                text(canvas, labels[i], bx + bw / 2f, by + 40f, 21f, 0xffc8d6ee, bold,
                        Paint.Align.CENTER);
            }
        }
        text(canvas, s(R.string.merge_clear_hint), W / 2f, y + 288f, 15f, 0xff9fb4d4, regular,
                Paint.Align.CENTER);
    }

    private void ensureRankCache() {
        List<Entry> ranking = host.ranking();
        Entry current = host.currentEntry();
        int rank = host.currentRank();
        boolean cleared = host.resultCleared();
        if (ranking == rankListRef && ranking.size() == rankSize && current == rankCurrentRef
                && rank == rankRankRef && cleared == rankClearedRef) {
            return;
        }
        rankListRef = ranking;
        rankSize = ranking.size();
        rankCurrentRef = current;
        rankRankRef = rank;
        rankClearedRef = cleared;
        if (rankScores.length < rankSize) {
            int n = Math.max(16, rankSize + 4);
            rankScores = new String[n];
            rankHighest = new String[n];
            rankMoves = new String[n];
            rankStorm = new boolean[n];
        }
        for (int i = 0; i < rankSize; i++) {
            Entry e = ranking.get(i);
            rankScores[i] = formatScore(e.score);
            rankHighest[i] = String.valueOf(e.highest);
            rankMoves[i] = String.valueOf(e.moves);
            rankStorm[i] = e.storm();
        }
        if (current != null) {
            currentScoreText = formatScore(current.score);
            currentHighestText = String.valueOf(current.highest);
            currentMovesText = String.valueOf(current.moves);
            currentStorm = current.storm();
        }
    }

    // =======================================================================
    // Shared drawing helpers
    // =======================================================================

    private void panel(Canvas canvas, float x, float y, float w, float h, float radius,
            int fill, int border, int accent) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setColor(0x0dffffff);
        rect2.set(x + 4f, y + 4f, x + w - 4f, y + h * .44f);
        canvas.drawRoundRect(rect2, Math.max(2f, radius - 3f), Math.max(2f, radius - 3f), paint);
        if (border != 0) {
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.4f);
            stroke.setColor(border);
            rect.set(x, y, x + w, y + h);
            canvas.drawRoundRect(rect, radius, radius, stroke);
        }
        if (accent != 0) {
            paint.setColor(accent);
            rect.set(x + radius * .9f, y + 1f, x + w - radius * .9f, y + 4f);
            canvas.drawRoundRect(rect, 2, 2, paint);
        }
    }

    private void pill(Canvas canvas, float x, float y, float w, float h, String label,
            int fill, int ink, float size) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);
        text(canvas, label, x + w / 2f, y + h * .67f, size, ink, bold, Paint.Align.CENTER);
    }

    private void divider(Canvas canvas, float x, float y, float w) {
        stroke.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        stroke.setColor(0x666d8fc0);
        canvas.drawLine(x, y, x + w, y, stroke);
    }

    private void text(Canvas canvas, String value, float x, float y, float size, int color,
            Typeface typeface, Paint.Align align) {
        if (value == null || value.isEmpty()) return;
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(align);
        textPaint.setColor(color);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        textPaint.setLetterSpacing(0f);
        canvas.drawText(value, x, y, textPaint);
    }

    private void drawGoldText(Canvas canvas, String value, float x, float baseline, float size,
            Paint.Align align) {
        if (value == null || value.isEmpty()) return;
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(rounded);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(align);
        textPaint.setColor(WHITE);
        textPaint.setLetterSpacing(0f);
        textPaint.setShadowLayer(size * .06f, 0f, size * .04f, 0x99000000);
        textPaint.setShader(scoreShade);
        canvas.drawText(value, x, baseline, textPaint);
        textPaint.setShader(null);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void drawGoldText(Canvas canvas, String value, float x, float baseline, float size,
            Paint.Align align, Shader shade) {
        if (value == null || value.isEmpty()) return;
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(rounded);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(align);
        textPaint.setColor(WHITE);
        textPaint.setLetterSpacing(0f);
        textPaint.setShadowLayer(size * .06f, 0f, size * .04f, 0x99000000);
        textPaint.setShader(shade);
        canvas.drawText(value, x, baseline, textPaint);
        textPaint.setShader(null);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void neonText(Canvas canvas, String value, float x, float y, float size, Shader shade,
            int glowColor) {
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setTypeface(black);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setLetterSpacing(0f);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        textPaint.setStrokeWidth(14f);
        textPaint.setColor(withAlpha(glowColor, 46));
        canvas.drawText(value, x, y, textPaint);
        textPaint.setStrokeWidth(8f);
        textPaint.setColor(withAlpha(glowColor, 74));
        canvas.drawText(value, x, y, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(WHITE);
        textPaint.setShader(shade);
        canvas.drawText(value, x, y, textPaint);
        textPaint.setShader(null);
    }

    private void spacedTextLeft(Canvas canvas, String value, float x, float y, float size,
            int color, Typeface typeface, float spacing) {
        if (value == null || value.isEmpty()) return;
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(color);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        textPaint.setLetterSpacing(spacing);
        canvas.drawText(value, x, y, textPaint);
        textPaint.setLetterSpacing(0f);
    }

    private void spacedCenter(Canvas canvas, String value, float cx, float y, float size,
            int color, float spacing) {
        if (value == null || value.isEmpty()) return;
        textPaint.setShader(null);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(condensed);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(color);
        textPaint.setShadowLayer(0f, 0f, 0f, 0);
        textPaint.setLetterSpacing(spacing);
        canvas.drawText(value, cx, y, textPaint);
        textPaint.setLetterSpacing(0f);
    }

    private void drawWarningIcon(Canvas canvas, float cx, float cy, float r, int color) {
        if (r <= .2f) return;
        path.reset();
        path.moveTo(cx, cy - r);
        path.lineTo(cx + r * .95f, cy + r * .82f);
        path.lineTo(cx - r * .95f, cy + r * .82f);
        path.close();
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
        paint.setColor(0xff20140a);
        rect.set(cx - r * .12f, cy - r * .42f, cx + r * .12f, cy + r * .24f);
        canvas.drawRoundRect(rect, r * .1f, r * .1f, paint);
        canvas.drawCircle(cx, cy + r * .52f, r * .14f, paint);
    }

    private float measure(String value, float size, Typeface typeface) {
        if (value == null || value.isEmpty()) return 0f;
        textPaint.setTypeface(typeface);
        textPaint.setTextSize(size);
        textPaint.setLetterSpacing(0f);
        return textPaint.measureText(value);
    }

    private float fitSize(String value, float start, float min, float maxWidth,
            Typeface typeface) {
        if (value == null || value.isEmpty()) return start;
        float size = start;
        textPaint.setTypeface(typeface);
        textPaint.setLetterSpacing(0f);
        while (size > min) {
            textPaint.setTextSize(size);
            if (textPaint.measureText(value) <= maxWidth) break;
            size -= 2f;
        }
        return Math.max(min, size);
    }

    private String s(int id) {
        String value = stringCache.get(id);
        if (value == null) {
            value = host.text(id);
            if (value == null) value = "";
            stringCache.put(id, value);
        }
        return value;
    }

    private String formatScore(int value) {
        return String.format(Locale.ROOT, "%,d", Math.max(0, value));
    }

    private String formatTime(int seconds) {
        int safe = Math.max(0, seconds);
        return host.text(R.string.merge_seconds, safe / 60, safe % 60);
    }

    // --- geometry / queries -------------------------------------------------

    private static float cellX(int gx) {
        return BOARD_X + gx * (CELL + GAP) + CELL * .5f;
    }

    private static float cellY(int gy) {
        return BOARD_Y + gy * (CELL + GAP) + CELL * .5f;
    }

    private static float energyBarCx() {
        return HUD_X + 32f + (HUD_W - 64f) / 2f;
    }

    private static float energyBarCy() {
        return ROW_C_Y + 62f + 17f;
    }

    private int countEmpty() {
        int count = 0;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (board.grid(x, y) == 0 && board.meteorLife(x, y) == 0) count++;
            }
        }
        return count;
    }

    private int[] highestCell() {
        int best = 0;
        int bx = -1, by = -1;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int v = board.grid(x, y);
                if (v > best) {
                    best = v;
                    bx = x;
                    by = y;
                }
            }
        }
        return bx < 0 ? null : new int[]{bx, by};
    }

    private int resultSeconds() {
        Entry e = host.currentEntry();
        return e != null ? e.seconds : Math.max(0, Math.round(board.elapsed()));
    }

    private static float progressRatio(int highest, int target) {
        if (highest >= target) return 1f;
        if (highest <= 2) return 0f;
        int hiTier = 31 - Integer.numberOfLeadingZeros(highest);
        int targetTier = 31 - Integer.numberOfLeadingZeros(target);
        if (targetTier <= 1) return 1f;
        return clamp((hiTier - 1f) / (targetTier - 1f), 0f, 1f);
    }

    private static int tileIndex(int value) {
        if (value <= 2) return 0;
        int tier = 31 - Integer.numberOfLeadingZeros(value);
        return Math.max(0, Math.min(19, tier - 1));
    }

    private static int tileAccent(int value) {
        return TILE_GLOW[tileIndex(value)];
    }

    private static boolean same(Entry a, Entry b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.runId != null && a.runId.equals(b.runId);
    }

    private static float clamp(float value, float low, float high) {
        return value < low ? low : Math.min(value, high);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeOutBack(float u) {
        float t = clamp(u, 0f, 1f);
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        return 1f + c3 * (t - 1f) * (t - 1f) * (t - 1f) + c1 * (t - 1f) * (t - 1f);
    }

    private static int blend(int a, int b, float amount) {
        float t = clamp(amount, 0f, 1f);
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        return Color.rgb(Math.round(ar + (br - ar) * t), Math.round(ag + (bg - ag) * t),
                Math.round(ab + (bb - ab) * t));
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (color & 0x00ffffff);
    }

    // =======================================================================
    // Data holders
    // =======================================================================

    private static final class Particle {
        float x, y, vx, vy, life, maxLife, size, gravity, drag, rotation, spin;
        int color, shape;
    }

    private static final class Floater {
        final String text;
        final int color;
        final float maxLife;
        final float size;
        float x, y, vx, vy, life;

        Floater(float x, float y, String text, int color, float size, float life) {
            this.x = x;
            this.y = y;
            this.text = text;
            this.color = color;
            this.size = size;
            this.life = life;
            this.maxLife = life;
            this.vx = 0f;
            this.vy = -58f;
        }
    }

    private static final class Callout {
        final String title, sub;
        final int color;
        final float size, maxLife;
        float life;

        Callout(String title, String sub, int color, float size, float life) {
            this.title = title;
            this.sub = sub;
            this.color = color;
            this.size = size;
            this.life = life;
            this.maxLife = life;
        }
    }

    private static final class Shockwave {
        final float x, y, speed, width;
        final int color;
        final float maxLife;
        float radius, life;

        Shockwave(float x, float y, int color, float radius, float life, float speed,
                float width) {
            this.x = x;
            this.y = y;
            this.color = color;
            this.radius = radius;
            this.life = life;
            this.maxLife = life;
            this.speed = speed;
            this.width = width;
        }
    }

    private static final class SlideAnim {
        float time;
        int[] fromGrid;
        int[] fromMeteors;
        List<TileMove> moves;
        int[] mergeDest;
        int hiddenMask, adjMask, novaMask, expiredMask;
        int spawnX = -1, spawnY = -1, spawnValue;
        int meteorSpawnX = -1, meteorSpawnY = -1;
        boolean rescue;
        int novaX = -1, novaY = -1, novaOld, novaNew;
        boolean targetNow, gameOver;
        int adjGain;
        boolean shatterDone, meteorLandDone, novaFired, bannerShown;
    }

    private static final class NovaFx {
        float time;
        int targetX = -1, targetY = -1;
        int oldValue, newValue;
        boolean rescue;
        int bannerKind;
        float bannerDelay;
    }
}
