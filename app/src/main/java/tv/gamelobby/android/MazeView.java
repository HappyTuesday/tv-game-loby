package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import tv.gamelobby.android.MazeBoard.Direction;

/** Draw in cell units so the whole map, including both endpoints, fits any TV viewport. */
@SuppressLint("ViewConstructor") // This view is created by the session with its input-cancellation hook.
final class MazeView extends View {
    static final int MINT = 0xff9bffbf, AMBER = 0xffffb46c;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path walls = new Path();
    private final Drawable rover, gem;
    private final Shader gemGlow = new RadialGradient(0, 0, .5f,
            new int[]{0xbfffbc45, 0x66ffb744, 0x00ffac28}, null, Shader.TileMode.CLAMP);
    private final Path glint = new Path();

    private final Runnable lostFocus;
    private MazeBoard board;
    private Shader floor;
    private boolean active, preview;
    private int from, to;
    private Direction heading = Direction.RIGHT;
    private long began, dockedAt;
    private int duration;
    private boolean bump;

    MazeView(Context context, Runnable lostFocus) {
        super(context);
        this.lostFocus = lostFocus;
        rover = context.getDrawable(R.drawable.maze_rover).mutate();
        rover.setBounds(-48, -48, 48, 48);
        gem = context.getDrawable(R.drawable.maze_gem).mutate();
        gem.setBounds(-50, -50, 50, 50);
        glint.moveTo(0, -1);
        glint.lineTo(.18f, -.2f);
        glint.lineTo(.8f, 0);
        glint.lineTo(.18f, .2f);
        glint.lineTo(0, 1);
        glint.lineTo(-.18f, .2f);
        glint.lineTo(-.8f, 0);
        glint.lineTo(-.18f, -.2f);
        glint.close();
        setFocusable(true);
    }

    void setBoard(MazeBoard board, boolean preview) {
        this.board = board;
        this.preview = preview;
        dockedAt = 0;
        finishMotion();
        int w = board.level.columns, h = board.level.rows;
        floor = new LinearGradient(0, 0, w, h, 0xff1089ca, 0xff079b93, Shader.TileMode.CLAMP);
        walls.reset();
        for (int i = 0; i <= board.goal; i++) {
            int x = i % w, y = i / w;
            if (!board.open(i, Direction.UP)) segment(x, y, x + 1, y);
            if (!board.open(i, Direction.LEFT)) segment(x, y, x, y + 1);
        }
        segment(w, 0, w, h);
        segment(0, h, w, h);
        invalidate();
    }

    private void segment(int x, int y, int endX, int endY) {
        walls.moveTo(x, y);
        walls.lineTo(endX, endY);
    }

    void setActive(boolean active) {
        this.active = active;
        if (!active) {
            finishMotion();
            dockedAt = 0;
        }
        invalidate();
    }

    int animateMove(int origin, Direction direction, int count) {
        from = origin;
        to = board.position();
        heading = direction;
        bump = count == 0;
        duration = bump ? 145 : Math.min(440, 110 + (count - 1) * 48);
        began = SystemClock.uptimeMillis();
        invalidate();
        return duration;
    }

    void signalArrival() {
        dockedAt = SystemClock.uptimeMillis();
        invalidate();
    }

    private void finishMotion() {
        if (board != null) from = to = board.position();
        bump = false;
        duration = 0;
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && lostFocus != null) lostFocus.run();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (board == null) return;
        int w = board.level.columns, h = board.level.rows;
        float availableX = getWidth() / (w + .54f);
        float availableY = getHeight() / (h + .54f);
        float unit = Math.min(availableX, availableY);
        // Let corridors use the landscape viewport while keeping the robot and gem proportional.
        float cellWidth = Math.min(availableX, unit * 1.4f);
        float cellHeight = Math.min(availableY, unit * 1.18f);
        if (unit <= 0) return;
        long now = SystemClock.uptimeMillis();
        float t = duration == 0 ? 1 : Math.min(1f, (now - began) / (float) duration);
        float eased = t * t * (3 - 2 * t);
        float x = .5f + from % w + (to % w - from % w) * eased;
        float y = .5f + from / w + (to / w - from / w) * eased;
        if (bump) {
            float nudge = .10f * (float) Math.sin(t * Math.PI);
            x += heading.dx * nudge;
            y += heading.dy * nudge;
        }
        canvas.save();
        canvas.translate((getWidth() - w * cellWidth) / 2, (getHeight() - h * cellHeight) / 2);
        canvas.scale(cellWidth, cellHeight);
        drawDeck(canvas, w, h);
        int sy = board.start / w;
        color(0xff0b625b);
        canvas.drawCircle(.5f, sy + .5f, .22f, paint);
        line(canvas, .42f, sy + .4f, .54f, sy + .5f, .04f, MINT);
        line(canvas, .54f, sy + .5f, .42f, sy + .6f, .04f, MINT);
        float pulse = active ? (now % 1800L) / 1800f : .35f;
        if (!board.won() || t < 1) {
            canvas.save();
            canvas.translate(w - .5f, h - .5f);
            canvas.scale(unit / cellWidth, unit / cellHeight);
            drawGem(canvas, pulse);
            canvas.restore();
        }
        if (t < 1 && !bump) {
            line(canvas, from % w + .5f, from / w + .5f, x, y, .11f, 0x885af2d0);
        }
        boolean arriving = dockedAt != 0 && now - dockedAt < 820;
        if (arriving) drawArrival(canvas, x, y, (now - dockedAt) / 820f);
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(unit / cellWidth, unit / cellHeight);
        color(0x81051018);
        canvas.drawOval(-.39f, .18f, .39f, .4f, paint);
        float tilt = (float) Math.sin(t * Math.PI) * heading.dx * (bump ? -7 : 6);
        canvas.rotate(tilt);
        canvas.scale(.0104f, .0104f);
        rover.draw(canvas);
        canvas.restore();
        canvas.restore();
        if (active && isShown()) {
            if (t < 1 || arriving) postInvalidateOnAnimation();
            else if (!board.won()) postInvalidateDelayed(preview ? 90 : 55);
        }
    }

    private void drawDeck(Canvas c, int w, int h) {
        color(0xff398299);
        c.drawRoundRect(-.235f, -.16f, w + .235f, h + .26f, .30f, .30f, paint);
        color(0xff1d8895);
        c.drawRoundRect(-.235f, -.225f, w + .235f, h + .215f, .30f, .30f, paint);
        color(0xff6fd7c7);
        c.drawRoundRect(-.20f, -.195f, w + .20f, h + .18f, .28f, .28f, paint);
        paint.setShader(floor);
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        color(0xff58b2b5);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) c.drawCircle(x + .5f, y + .5f, .033f, paint);
        }
        for (int x = 1; x < w; x++) {
            line(c, x, -.15f, x, x % 3 == 0 ? -.055f : -.095f, .025f, 0xff2d9b95);
        }
        for (int i = 0; i < 4; i++) {
            float x = i % 2 == 0 ? -.117f : w + .117f;
            float y = i < 2 ? -.117f : h + .10f;
            color(0xff389e9a);
            c.drawCircle(x, y, .054f, paint);
            line(c, x - .028f, y + .02f, x + .028f, y - .02f, .022f, 0xffcbfff0);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(.117f);
        color(0xff086773);
        c.save();
        c.translate(0, .055f);
        c.drawPath(walls, paint);
        c.restore();
        paint.setStrokeWidth(.069f);
        color(0xfffff4cb);
        c.drawPath(walls, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawGem(Canvas c, float phase) {
        double angle = phase * 2 * Math.PI;
        float wave = (float) Math.cos(angle);
        c.save();
        color(0xffffffff);
        paint.setShader(gemGlow);
        paint.setAlpha((int) (210 + 42 * wave));
        c.drawCircle(0, 0, .5f, paint);
        paint.setShader(null);
        color(0x77382113);
        c.drawOval(-.21f, .29f, .21f, .36f, paint);
        c.translate(0, -.025f + .029f * wave);
        c.save();
        c.scale(.01f, .01f);
        gem.draw(c);
        c.restore();

        // Follow the crown edge with a soft glint, then let the other edge catch the light.
        float sweep = .5f - .5f * wave;
        drawGlint(c, -.20f + .39f * sweep, -.32f, .065f + .07f * sweep);
        drawGlint(c, -.35f, -.12f, .045f + .065f * (1 - sweep));
        c.restore();
    }

    private void drawGlint(Canvas c, float x, float y, float size) {
        c.save();
        c.translate(x, y);
        c.scale(size, size);
        color(0xfffffce1);
        c.drawPath(glint, paint);
        c.restore();
    }

    private void drawArrival(Canvas c, float x, float y, float progress) {
        c.save();
        c.translate(x, y);
        float fade = (1 - progress) * (1 - progress);
        color(AMBER);
        paint.setAlpha((int) (160 * fade));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.065f);
        c.drawCircle(0, 0, .32f + progress * .8f, paint);
        paint.setStyle(Paint.Style.FILL);
        float inner = .38f + progress * .58f;
        for (int i = 0; i < 8; i++) {
            c.drawLine(0, -inner, 0, -inner - .17f * fade, paint);
            c.rotate(45);
        }
        c.restore();
    }

    private void color(int color) { paint.setColor(color); }

    private void line(Canvas c, float x, float y, float endX, float endY, float width, int color) {
        color(color);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(x, y, endX, endY, paint);
    }
}
