package tv.gamelobby.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;

/** Renders the jigsaw board, HUD and effects in final buffer coordinates. */
final class PuzzleRenderer {
    interface Host {
        PuzzleBoard board();

        PuzzleCatalog.Scene scene();

        PuzzleCatalog.Level level();

        int levelNumber();

        PuzzleCatalog.Difficulty difficulty();

        long elapsedMs();

        String text(int id);

        String text(int id, Object... args);
    }

    private static final float REF_W = 1920f;
    private static final float REF_H = 1080f;
    private static final float SWAP_SECONDS = .18f;

    private static final int INK = 0xff071426;
    private static final int PANEL = 0xdd0c1c33;
    private static final int PANEL_BORDER = 0x665f7fa8;
    private static final int TEXT = 0xfff5f8ff;
    private static final int MUTED = 0xffa9bcda;
    private static final int GOLD = 0xffffd463;
    private static final int MINT = 0xff61d6c5;
    private static final int BLUE = 0xff65b9ff;
    private static final int CORAL = 0xffff8a8a;

    private static final int[] CONFETTI = {
            0xffffd463, 0xff61d6c5, 0xff65b9ff, 0xffff8a8a, 0xffc8a6ff, 0xff9dff9d
    };

    private final Host host;
    private final PuzzleBoard board;
    private final PuzzleCatalog.Scene scene;
    private final PuzzleCatalog.Level level;
    private final PuzzleCatalog.Difficulty difficulty;
    private final int levelNumber;
    private final Bitmap image;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint grayscalePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint connectorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint confettiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private DashPathEffect connectorDash;
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);

    private final RectF boardRect = new RectF();
    private final RectF sidebarRect = new RectF();
    private final RectF referenceRect = new RectF();
    private final RectF temp = new RectF();
    private final RectF labelRect = new RectF();
    private final RectF cursorRect = new RectF();
    private final RectF movingFrom = new RectF();
    private final RectF movingTo = new RectF();
    private final Rect source = new Rect();
    private final Path clip = new Path();
    private final Path check = new Path();
    private final RectF[] cells = new RectF[PuzzleBoard.MAX_PIECES];
    private final ArrayList<Confetti> confetti = new ArrayList<>();
    private final Random random = new Random(0x50555A5AL);

    private Shader backgroundShade;
    private RadialGradient glowShade;
    private int shadeWidth, shadeHeight;
    private int layoutWidth, layoutHeight;
    private float scale = 1f;

    private int swapA = -1, swapB = -1;
    private float connectorDashScale;
    private long swapStarted;

    private long celebrationStarted = -1;
    private boolean celebrating;

    PuzzleRenderer(Context context, Host host, Bitmap image) {
        this.host = host;
        this.board = host.board();
        this.scene = host.scene();
        this.level = host.level();
        this.difficulty = host.difficulty();
        this.levelNumber = host.levelNumber();
        this.image = image;
        for (int i = 0; i < cells.length; i++) cells[i] = new RectF();
        ColorMatrix grayscale = new ColorMatrix();
        grayscale.setSaturation(0f);
        grayscalePaint.setColorFilter(new ColorMatrixColorFilter(grayscale));
        stroke.setStyle(Paint.Style.STROKE);
        check.setFillType(Path.FillType.WINDING);
    }

    void beginSwap(int a, int b) {
        if (a < 0 || b < 0 || a >= board.count() || b >= board.count() || a == b) return;
        swapA = a;
        swapB = b;
        swapStarted = System.nanoTime();
    }

    void beginCelebration() {
        celebrating = true;
        celebrationStarted = System.nanoTime();
        confetti.clear();
        for (int i = 0; i < 70; i++) {
            confetti.add(new Confetti(
                    random.nextFloat() * boardRect.width(),
                    -random.nextFloat() * boardRect.height() * .5f,
                    (random.nextFloat() - .5f) * 240f,
                    260f + random.nextFloat() * 460f,
                    random.nextFloat() * 360f,
                    (random.nextFloat() - .5f) * 420f,
                    10f + random.nextFloat() * 18f,
                    CONFETTI[random.nextInt(CONFETTI.length)]));
        }
    }

    Bitmap referenceImage() {
        return image;
    }

    void release() {
        PuzzleArt.recycle(image);
        backgroundShade = null;
        glowShade = null;
    }

    void draw(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        if (width != layoutWidth || height != layoutHeight) {
            layoutWidth = width;
            layoutHeight = height;
            layout();
        }
        drawBackground(canvas, width, height);
        drawSidebar(canvas);
        drawBoard(canvas);
        drawEffects(canvas);
    }

    private void layout() {
        scale = layoutWidth / REF_W;
        float s = scale;
        float margin = 26f * s;
        float sidebarWidth = 292f * s;
        float gap = 20f * s;
        sidebarRect.set(margin, margin, margin + sidebarWidth, layoutHeight - margin);

        float left = sidebarRect.right + gap;
        float top = margin;
        float availW = Math.max(1f, layoutWidth - margin - left);
        float availH = Math.max(1f, layoutHeight - margin * 2);
        float boardW = availW;
        float boardH = boardW * 9f / 16f;
        if (boardH > availH) {
            boardH = availH;
            boardW = boardH * 16f / 9f;
        }
        float bx = left + (availW - boardW) / 2f;
        float by = top + (availH - boardH) / 2f;
        boardRect.set(bx, by, bx + boardW, by + boardH);

        float cw = boardRect.width() / board.cols;
        float ch = boardRect.height() / board.rows;
        for (int row = 0; row < board.rows; row++) {
            for (int col = 0; col < board.cols; col++) {
                int index = row * board.cols + col;
                float l = boardRect.left + col * cw;
                float t = boardRect.top + row * ch;
                cells[index].set(l, t, l + cw, t + ch);
            }
        }
        float refW = sidebarRect.width() - 28f * s;
        float refH = refW * 9f / 16f;
        referenceRect.set(sidebarRect.left + 14f * s,
                sidebarRect.bottom - 86f * s - refH, sidebarRect.right - 14f * s,
                sidebarRect.bottom - 86f * s);
    }

    private void drawBackground(Canvas canvas, int width, int height) {
        if (backgroundShade == null || shadeWidth != width || shadeHeight != height) {
            shadeWidth = width;
            shadeHeight = height;
            backgroundShade = new LinearGradient(0, 0, width, height,
                    new int[]{0xff08172c, 0xff102844, 0xff17364e, 0xff0b1d34},
                    new float[]{0f, .42f, .78f, 1f}, Shader.TileMode.CLAMP);
            glowShade = new RadialGradient(width * .82f, height * .12f,
                    Math.max(width, height) * .55f,
                    new int[]{0x3356b7ff, 0x112f7fb8, 0x00000000},
                    new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        }
        paint.setShader(backgroundShade);
        paint.setAlpha(255);
        canvas.drawRect(0, 0, width, height, paint);
        paint.setShader(glowShade);
        canvas.drawRect(0, 0, width, height, paint);
        paint.setShader(null);

        // A few broad, cheap decorative shapes give the dark background depth.
        paint.setColor(0x12ffffff);
        canvas.drawOval(rect(width * .06f, height * .62f, width * .62f,
                height * 1.32f), paint);
        paint.setColor(0x0f61d6c5);
        canvas.drawOval(rect(width * .58f, -height * .28f, width * 1.18f,
                height * .52f), paint);
        paint.setColor(0x0a000000);
        canvas.drawRect(0, 0, width, height * .16f, paint);
    }

    private void drawSidebar(Canvas canvas) {
        float s = scale;
        paint.setColor(PANEL);
        canvas.drawRoundRect(sidebarRect, 22f * s, 22f * s, paint);
        stroke.setColor(PANEL_BORDER);
        stroke.setStrokeWidth(1.5f * s);
        canvas.drawRoundRect(sidebarRect, 22f * s, 22f * s, stroke);

        float x = sidebarRect.left + 18f * s;
        float right = sidebarRect.right - 18f * s;
        float y = sidebarRect.top + 48f * s;

        drawText(canvas, host.text(R.string.puzzle_title), x, y, 54f * s, TEXT, bold,
                Paint.Align.LEFT);
        y += 36f * s;
        drawText(canvas, host.text(scene.title), x, y, 26f * s, MUTED, regular,
                Paint.Align.LEFT);

        y += 58f * s;
        drawText(canvas, host.text(R.string.puzzle_level_number, levelNumber), x, y,
                30f * s, GOLD, bold, Paint.Align.LEFT);
        y += 40f * s;
        drawText(canvas, host.text(level.title), x, y, 46f * s, TEXT, bold,
                Paint.Align.LEFT);

        y += 38f * s;
        drawText(canvas, host.text(difficulty.label) + "  ·  " + difficulty.cols + " × "
                        + difficulty.rows + "  ·  " + host.text(
                        R.string.puzzle_piece_count, difficulty.pieces()),
                x, y, 24f * s, MUTED, regular, Paint.Align.LEFT);

        y += 28f * s;
        paint.setColor(0x3effffff);
        canvas.drawRect(x, y, right, y + 1f * s, paint);

        y += 34f * s;
        drawText(canvas, host.text(R.string.puzzle_elapsed), x, y, 22f * s, MUTED,
                regular, Paint.Align.LEFT);
        y += 46f * s;
        drawTime(canvas, host.elapsedMs(), x, y, 58f * s, TEXT);

        y += 40f * s;
        drawText(canvas, host.text(R.string.puzzle_placed), x, y, 22f * s, MUTED,
                regular, Paint.Align.LEFT);
        y += 36f * s;
        int correct = board.correctCount();
        drawText(canvas, host.text(R.string.puzzle_placed_value, correct, board.count()),
                x, y, 38f * s, MINT, bold, Paint.Align.LEFT);

        y += 22f * s;
        float barW = right - x;
        paint.setColor(0x33ffffff);
        canvas.drawRoundRect(rect(x, y, x + barW, y + 8f * s), 4f * s, 4f * s, paint);
        float fraction = board.count() == 0 ? 0 : correct / (float) board.count();
        paint.setColor(MINT);
        canvas.drawRoundRect(rect(x, y, x + barW * fraction, y + 8f * s),
                4f * s, 4f * s, paint);

        drawReference(canvas);

        drawText(canvas, host.text(R.string.puzzle_control_move), x,
                sidebarRect.bottom - 72f * s, 19f * s, MUTED, regular, Paint.Align.LEFT);
        drawText(canvas, host.text(R.string.puzzle_control_swap), x,
                sidebarRect.bottom - 50f * s, 19f * s, MUTED, regular, Paint.Align.LEFT);
        drawText(canvas, host.text(R.string.puzzle_control_reference), x,
                sidebarRect.bottom - 28f * s, 19f * s, MUTED, regular, Paint.Align.LEFT);
        drawText(canvas, host.text(R.string.puzzle_control_pause), x,
                sidebarRect.bottom - 6f * s, 19f * s, MUTED, regular, Paint.Align.LEFT);
    }

    private void drawReference(Canvas canvas) {
        float s = scale;
        float radius = 12f * s;
        paint.setColor(0x22000000);
        canvas.drawRoundRect(rect(referenceRect.left + 3f * s, referenceRect.top + 4f * s,
                referenceRect.right + 3f * s, referenceRect.bottom + 4f * s), radius, radius,
                paint);
        canvas.save();
        clip.reset();
        clip.addRoundRect(referenceRect, radius, radius, Path.Direction.CW);
        canvas.clipPath(clip);
        if (image != null) {
            paint.setColor(0xffffffff);
            paint.setAlpha(255);
            canvas.drawBitmap(image, null, referenceRect, paint);
        } else {
            paint.setColor(0xff203653);
            canvas.drawRect(referenceRect, paint);
        }
        paint.setColor(0x33000000);
        canvas.drawRect(referenceRect.left, referenceRect.top,
                referenceRect.right, referenceRect.top + 32f * s, paint);
        canvas.restore();
        stroke.setColor(0x88ffffff);
        stroke.setStrokeWidth(1.2f * s);
        canvas.drawRoundRect(referenceRect, radius, radius, stroke);
        drawText(canvas, host.text(R.string.puzzle_reference), referenceRect.left + 9f * s,
                referenceRect.top + 24f * s, 18f * s, TEXT, bold, Paint.Align.LEFT);
    }

    private void drawBoard(Canvas canvas) {
        float s = scale;
        float radius = 18f * s;
        paint.setColor(0x66000000);
        canvas.drawRoundRect(rect(boardRect.left + 8f * s, boardRect.top + 10f * s,
                boardRect.right + 8f * s, boardRect.bottom + 10f * s), radius, radius, paint);
        paint.setColor(0xff0a1729);
        canvas.drawRoundRect(boardRect, radius, radius, paint);
        stroke.setColor(0xffffd463);
        stroke.setStrokeWidth(2.4f * s);
        canvas.drawRoundRect(boardRect, radius, radius, stroke);

        if (image == null) {
            drawText(canvas, host.text(R.string.puzzle_load_failed),
                    boardRect.centerX(), boardRect.centerY(), 34f * s, CORAL, bold,
                    Paint.Align.CENTER);
            return;
        }

        long now = System.nanoTime();
        boolean swapping = swapA >= 0 && swapB >= 0
                && (now - swapStarted) / 1_000_000_000f < SWAP_SECONDS;
        float swapT = swapping
                ? easeOut((now - swapStarted) / 1_000_000_000f / SWAP_SECONDS) : 1f;
        if (!swapping) {
            swapA = -1;
            swapB = -1;
        }

        int selected = board.selected;
        int cursor = board.cursor;
        for (int i = 0; i < board.count(); i++) {
            if (swapping && (i == swapA || i == swapB)) continue;
            if (!swapping && selected >= 0 && (i == selected || i == cursor)) continue;
            drawPiece(canvas, board.pieceAt(i), cells[i], 255, board.pieceAt(i) == i);
        }
        if (!swapping && selected >= 0) {
            drawMutedPiece(canvas, board.pieceAt(selected), cells[selected], true);
            if (cursor != selected) {
                drawMutedPiece(canvas, board.pieceAt(cursor), cells[cursor], false);
                drawConnector(canvas, selected, cursor);
            }
            drawMutedLabel(canvas, cells[selected], true);
            if (cursor != selected) drawMutedLabel(canvas, cells[cursor], false);
        }
        if (swapping) {
            drawMovingPiece(canvas, board.pieceAt(swapA), cells[swapB], cells[swapA], swapT);
            drawMovingPiece(canvas, board.pieceAt(swapB), cells[swapA], cells[swapB], swapT);
        }

        if (!board.solved && selected < 0) drawCursor(canvas);
    }

    private void drawMovingPiece(Canvas canvas, int piece, RectF from, RectF to, float t) {
        movingFrom.set(from.left + (to.left - from.left) * t,
                from.top + (to.top - from.top) * t,
                from.right + (to.right - from.right) * t,
                from.bottom + (to.bottom - from.bottom) * t);
        drawPiece(canvas, piece, movingFrom, 255, false);
        stroke.setColor(0x66ffd463);
        stroke.setStrokeWidth(2f * scale);
        canvas.drawRoundRect(movingFrom, 6f * scale, 6f * scale, stroke);
    }

    private void drawPiece(Canvas canvas, int piece, RectF cell, int alpha, boolean correct) {
        if (image == null) return;
        float s = scale;
        float gap = Math.min(4.2f * s, Math.max(1.6f * s, cell.width() * .018f));
        temp.set(cell);
        temp.inset(gap, gap);
        int col = piece % board.cols;
        int row = piece / board.cols;
        int iw = image.getWidth();
        int ih = image.getHeight();
        source.set(col * iw / board.cols, row * ih / board.rows,
                (col + 1) * iw / board.cols, (row + 1) * ih / board.rows);

        float radius = Math.max(2f * s, Math.min(7f * s, temp.width() * .045f));
        canvas.save();
        clip.reset();
        clip.addRoundRect(temp, radius, radius, Path.Direction.CW);
        canvas.clipPath(clip);
        paint.setAlpha(alpha);
        canvas.drawBitmap(image, source, temp, paint);
        paint.setAlpha(255);
        // Bevel: a light top/left edge and a dark bottom/right edge.
        paint.setColor(0x30ffffff);
        canvas.drawRect(temp.left, temp.top, temp.right, temp.top + 1.6f * s, paint);
        canvas.drawRect(temp.left, temp.top, temp.left + 1.6f * s, temp.bottom, paint);
        paint.setColor(0x3a000000);
        canvas.drawRect(temp.left, temp.bottom - 1.6f * s, temp.right, temp.bottom, paint);
        canvas.drawRect(temp.right - 1.6f * s, temp.top, temp.right, temp.bottom, paint);
        canvas.restore();

        stroke.setColor(0x44ffffff);
        stroke.setStrokeWidth(1f * s);
        canvas.drawRoundRect(temp, radius, radius, stroke);
        if (correct && !celebrating && alpha == 255) {
            drawCorrectBadge(canvas, temp);
        }
    }

    private void drawMutedPiece(Canvas canvas, int piece, RectF cell, boolean selected) {
        if (image == null) return;
        float s = scale;
        float gap = Math.min(4.2f * s, Math.max(1.6f * s, cell.width() * .018f));
        temp.set(cell);
        temp.inset(gap, gap);
        int col = piece % board.cols;
        int row = piece / board.cols;
        int iw = image.getWidth();
        int ih = image.getHeight();
        source.set(col * iw / board.cols, row * ih / board.rows,
                (col + 1) * iw / board.cols, (row + 1) * ih / board.rows);
        float radius = Math.max(2f * s, Math.min(7f * s, temp.width() * .045f));

        canvas.save();
        clip.reset();
        clip.addRoundRect(temp, radius, radius, Path.Direction.CW);
        canvas.clipPath(clip);
        canvas.drawBitmap(image, source, temp, grayscalePaint);
        paint.setColor(selected ? 0x7a000000 : 0x69000000);
        canvas.drawRect(temp, paint);
        canvas.restore();

        stroke.setColor(0xaa000000);
        stroke.setStrokeWidth(6f * s);
        canvas.drawRoundRect(temp, radius, radius, stroke);
        int color = selected ? BLUE : GOLD;
        stroke.setColor(color);
        stroke.setStrokeWidth(4f * s);
        canvas.drawRoundRect(temp, radius, radius, stroke);
    }

    private void drawMutedLabel(Canvas canvas, RectF cell, boolean selected) {
        if (image == null) return;
        float s = scale;
        float gap = Math.min(4.2f * s, Math.max(1.6f * s, cell.width() * .018f));
        temp.set(cell);
        temp.inset(gap, gap);

        String label = host.text(selected
                ? R.string.puzzle_selected_label : R.string.puzzle_target_label);
        float textSize = Math.max(22f * s, Math.min(34f * s, temp.height() * .16f));
        textPaint.setTextSize(textSize);
        textPaint.setTypeface(bold);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(INK);
        float maxWidth = Math.max(1f, temp.width() - 24f * s);
        float textWidth = textPaint.measureText(label);
        if (textWidth > maxWidth) {
            textSize *= maxWidth / textWidth;
            textPaint.setTextSize(textSize);
            textWidth = textPaint.measureText(label);
        }
        float pillWidth = textWidth + 24f * s;
        float pillHeight = textSize + 12f * s;
        float pillBottom = temp.bottom - 8f * s;
        labelRect.set(temp.centerX() - pillWidth / 2f, pillBottom - pillHeight,
                temp.centerX() + pillWidth / 2f, pillBottom);
        paint.setColor(selected ? BLUE : GOLD);
        canvas.drawRoundRect(labelRect, pillHeight / 2f, pillHeight / 2f, paint);
        textPaint.setColor(INK);
        canvas.drawText(label, labelRect.centerX(), labelRect.centerY() + textSize * .35f,
                textPaint);
    }

    private void drawConnector(Canvas canvas, int selected, int cursor) {
        float s = scale;
        float x1 = cells[selected].centerX();
        float y1 = cells[selected].centerY();
        float x2 = cells[cursor].centerX();
        float y2 = cells[cursor].centerY();
        connectorPaint.setStyle(Paint.Style.STROKE);
        connectorPaint.setStrokeWidth(5f * s);
        connectorPaint.setColor(0x99000000);
        connectorPaint.setPathEffect(null);
        canvas.drawLine(x1, y1, x2, y2, connectorPaint);
        connectorPaint.setStrokeWidth(2.6f * s);
        connectorPaint.setColor(0xddffd463);
        if (connectorDash == null || connectorDashScale != s) {
            connectorDash = new DashPathEffect(new float[]{10f * s, 7f * s}, 0f);
            connectorDashScale = s;
        }
        connectorPaint.setPathEffect(connectorDash);
        canvas.drawLine(x1, y1, x2, y2, connectorPaint);
        connectorPaint.setPathEffect(null);

        float cx = (x1 + x2) / 2f;
        float cy = (y1 + y2) / 2f;
        float r = 18f * s;
        paint.setColor(0xee0b1b30);
        canvas.drawCircle(cx, cy, r, paint);
        stroke.setColor(GOLD);
        stroke.setStrokeWidth(2.4f * s);
        canvas.drawCircle(cx, cy, r, stroke);

        float arm = 10f * s;
        float dy = 4.5f * s;
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeWidth(2.4f * s);
        canvas.drawLine(cx - arm, cy - dy, cx + arm, cy - dy, stroke);
        canvas.drawLine(cx + arm, cy - dy, cx + arm - 5f * s, cy - dy - 4f * s, stroke);
        canvas.drawLine(cx + arm, cy - dy, cx + arm - 5f * s, cy - dy + 4f * s, stroke);
        canvas.drawLine(cx + arm, cy + dy, cx - arm, cy + dy, stroke);
        canvas.drawLine(cx - arm, cy + dy, cx - arm + 5f * s, cy + dy - 4f * s, stroke);
        canvas.drawLine(cx - arm, cy + dy, cx - arm + 5f * s, cy + dy + 4f * s, stroke);
        stroke.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawCorrectBadge(Canvas canvas, RectF pieceRect) {
        float s = scale;
        float r = Math.max(7f * s, Math.min(13f * s, pieceRect.width() * .10f));
        float cx = pieceRect.right - r - 4f * s;
        float cy = pieceRect.top + r + 4f * s;
        paint.setColor(0xdd61d6c5);
        canvas.drawCircle(cx, cy, r, paint);
        check.reset();
        check.moveTo(cx - r * .42f, cy + r * .02f);
        check.lineTo(cx - r * .10f, cy + r * .34f);
        check.lineTo(cx + r * .46f, cy - r * .34f);
        stroke.setColor(INK);
        stroke.setStrokeWidth(Math.max(1.6f * s, r * .22f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(check, stroke);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setStrokeJoin(Paint.Join.MITER);
    }

    private void drawCursor(Canvas canvas) {
        float s = scale;
        int cursor = board.cursor;
        if (cursor < 0 || cursor >= board.count()) return;
        float pulse = .5f + .5f * (float) Math.sin(System.nanoTime() / 240_000_000.0);
        float gap = Math.min(4.2f * s, Math.max(1.6f * s, cells[cursor].width() * .018f));
        cursorRect.set(cells[cursor]);
        cursorRect.inset(gap + 2f * s, gap + 2f * s);

        stroke.setColor(GOLD);
        stroke.setStrokeWidth((2.6f + pulse * 2.2f) * s);
        stroke.setAlpha(150 + (int) (105 * pulse));
        canvas.drawRoundRect(cursorRect, 7f * s, 7f * s, stroke);
        stroke.setAlpha(255);
        float bracket = Math.min(cursorRect.width(), cursorRect.height()) * .16f;
        stroke.setStrokeWidth(3.2f * s);
        canvas.drawLine(cursorRect.left, cursorRect.top, cursorRect.left + bracket, cursorRect.top, stroke);
        canvas.drawLine(cursorRect.left, cursorRect.top, cursorRect.left, cursorRect.top + bracket, stroke);
        canvas.drawLine(cursorRect.right, cursorRect.top, cursorRect.right - bracket, cursorRect.top, stroke);
        canvas.drawLine(cursorRect.right, cursorRect.top, cursorRect.right, cursorRect.top + bracket, stroke);
        canvas.drawLine(cursorRect.left, cursorRect.bottom, cursorRect.left + bracket, cursorRect.bottom, stroke);
        canvas.drawLine(cursorRect.left, cursorRect.bottom, cursorRect.left, cursorRect.bottom - bracket, stroke);
        canvas.drawLine(cursorRect.right, cursorRect.bottom, cursorRect.right - bracket, cursorRect.bottom, stroke);
        canvas.drawLine(cursorRect.right, cursorRect.bottom, cursorRect.right, cursorRect.bottom - bracket, stroke);
    }

    private void drawEffects(Canvas canvas) {
        if (!celebrating) return;
        float s = scale;
        float age = (System.nanoTime() - celebrationStarted) / 1_000_000_000f;
        if (age < 1.1f) {
            float p = age / 1.1f;
            float sweepX = boardRect.left + boardRect.width() * p;
            float band = 120f * s;
            paint.setShader(new LinearGradient(sweepX - band, 0, sweepX + band, 0,
                    new int[]{0x00ffd463, 0x88ffd463, 0x00ffd463},
                    new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(boardRect.left, boardRect.top, boardRect.right, boardRect.bottom,
                    paint);
            paint.setShader(null);
        }
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(4f * s);
        glowPaint.setColor(0x88ffd463);
        canvas.drawRoundRect(boardRect, 18f * s, 18f * s, glowPaint);

        for (Confetti piece : confetti) {
            piece.draw(canvas, age, boardRect, s, confettiPaint);
        }

        if (age < 1.4f) {
            float pop = age < .3f ? easeOut(age / .3f) : 1f;
            float alpha = age < 1.0f ? 1f : 1f - (age - 1.0f) / .4f;
            textPaint.setAlpha((int) (255 * Math.max(0f, alpha)));
            textPaint.setTextSize(96f * s * (.8f + .2f * pop));
            textPaint.setTypeface(bold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(GOLD);
            float cy = boardRect.centerY() - 6f * s;
            canvas.drawText(host.text(R.string.puzzle_complete_short), boardRect.centerX(), cy,
                    textPaint);
            textPaint.setAlpha(255);
        }
    }

    private void drawTime(Canvas canvas, long elapsedMs, float x, float y, float size, int color) {
        textPaint.setTextSize(size);
        textPaint.setTypeface(condensed);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(color);
        canvas.drawText(PuzzleRecords.format(elapsedMs), x, y, textPaint);
    }

    private void drawText(Canvas canvas, String text, float x, float y, float size,
            int color, Typeface typeface, Paint.Align align) {
        textPaint.setTextSize(size);
        textPaint.setTypeface(typeface);
        textPaint.setTextAlign(align);
        textPaint.setColor(color);
        canvas.drawText(text, x, y, textPaint);
    }

    private RectF rect(float left, float top, float right, float bottom) {
        temp.set(left, top, right, bottom);
        return temp;
    }

    private static float easeOut(float value) {
        float t = Math.max(0f, Math.min(1f, value));
        float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    String describe() {
        return host.text(scene.title) + "，" + host.text(level.title) + "，"
                + host.text(difficulty.label) + "，" + host.text(
                R.string.puzzle_accessibility, board.correctCount(), board.count(),
                PuzzleRecords.format(host.elapsedMs()));
    }

    private static final class Confetti {
        final float x, y, vx, vy, spin, angle, size;
        final int color;

        Confetti(float x, float y, float vx, float vy, float angle, float spin, float size,
                int color) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.angle = angle;
            this.spin = spin;
            this.size = size;
            this.color = color;
        }

        void draw(Canvas canvas, float age, RectF board, float scale, Paint paint) {
            float gravity = 620f * scale;
            float px = board.left + x + vx * age;
            float py = board.top + y + vy * age + .5f * gravity * age * age;
            if (py > board.bottom + 40f * scale) return;
            canvas.save();
            canvas.rotate(angle + spin * age, px, py);
            paint.setColor(color);
            paint.setAlpha(230);
            canvas.drawRect(px - size * .5f, py - size * .3f, px + size * .5f, py + size * .3f,
                    paint);
            canvas.restore();
        }
    }
}
