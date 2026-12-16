package tv.gamelobby.android;

import android.content.res.Resources;
import android.os.Build;
import android.view.Display;
import android.view.KeyEvent;
import android.view.InputDevice;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

final class RemoteDiagnostics {
    private static final int HISTORY_LIMIT = 5;

    private final Deque<String> history = new ArrayDeque<>();
    private int presses;
    private static int mazeWidth, mazeHeight, drawWidth, drawHeight;
    private static int starWidth, starHeight, starDrawWidth, starDrawHeight;
    private static int tetrisWidth, tetrisHeight, tetrisDrawWidth, tetrisDrawHeight;
    private static int puzzleWidth, puzzleHeight, puzzleDrawWidth, puzzleDrawHeight;
    private static int snakeWidth, snakeHeight, snakeDrawWidth, snakeDrawHeight;
    private static int racerWidth, racerHeight, racerDrawWidth, racerDrawHeight;
    private static int mergeWidth, mergeHeight, mergeDrawWidth, mergeDrawHeight;

    static void recordMazeSize(int width, int height, int pixelsWide, int pixelsHigh) {
        mazeWidth = width;
        mazeHeight = height;
        drawWidth = pixelsWide;
        drawHeight = pixelsHigh;
    }

    static void recordStarSize(int width, int height, int pixelsWide, int pixelsHigh) {
        starWidth = width;
        starHeight = height;
        starDrawWidth = pixelsWide;
        starDrawHeight = pixelsHigh;
    }

    static void recordTetrisSize(int width, int height, int pixelsWide, int pixelsHigh) {
        tetrisWidth = width;
        tetrisHeight = height;
        tetrisDrawWidth = pixelsWide;
        tetrisDrawHeight = pixelsHigh;
    }

    static void recordPuzzleSize(int width, int height, int pixelsWide, int pixelsHigh) {
        puzzleWidth = width;
        puzzleHeight = height;
        puzzleDrawWidth = pixelsWide;
        puzzleDrawHeight = pixelsHigh;
    }

    static void recordSnakeSize(int width, int height, int pixelsWide, int pixelsHigh) {
        snakeWidth = width;
        snakeHeight = height;
        snakeDrawWidth = pixelsWide;
        snakeDrawHeight = pixelsHigh;
    }

    static void recordBearRacerSize(int width, int height, int pixelsWide, int pixelsHigh) {
        racerWidth = width;
        racerHeight = height;
        racerDrawWidth = pixelsWide;
        racerDrawHeight = pixelsHigh;
    }

    static void recordMergeSize(int width, int height, int pixelsWide, int pixelsHigh) {
        mergeWidth = width;
        mergeHeight = height;
        mergeDrawWidth = pixelsWide;
        mergeDrawHeight = pixelsHigh;
    }

    static boolean isConfirm(int code) {
        return code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    static boolean isDirection(int code) {
        return direction(code) != null;
    }

    static MazeBoard.Direction direction(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: return MazeBoard.Direction.UP;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return MazeBoard.Direction.RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN: return MazeBoard.Direction.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return MazeBoard.Direction.LEFT;
            default: return null;
        }
    }

    static boolean isGamepad(InputDevice device) {
        return device != null && !device.isVirtual() && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                || device.supportsSource(InputDevice.SOURCE_JOYSTICK));
    }

    static boolean isDiagnosticKey(int code) {
        return isConfirm(code) || isDirection(code) || code == KeyEvent.KEYCODE_BACK
                || KeyEvent.isGamepadButton(code);
    }

    boolean record(KeyEvent event, boolean testingGamepad) {
        if (!testingGamepad && !isDiagnosticKey(event.getKeyCode())) return false;
        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return false;
        }
        int repeats = event.getRepeatCount();
        if (action == KeyEvent.ACTION_DOWN && repeats == 0) {
            presses++;
        }

        history.addFirst("#" + event.getDeviceId() + " " + keyDetail(event));
        if (history.size() > HISTORY_LIMIT) {
            history.removeLast();
        }
        return true;
    }

    static String keyDetail(KeyEvent event) {
        int code = event.getKeyCode();
        String key = KeyEvent.keyCodeToString(code);
        if (key.startsWith("KEYCODE_")) key = key.substring(8);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        String detail = down ? "r=" + event.getRepeatCount()
                : (event.getEventTime() - event.getDownTime()) + "ms";
        return (down ? "DOWN " : "UP ") + key + " " + code + " " + detail;
    }

    String getEventText() {
        StringBuilder text = new StringBuilder("按下次数 ").append(presses);
        if (history.isEmpty()) {
            return text.append("\n按方向键、确定键或返回键").toString();
        }
        for (String row : history) {
            text.append('\n').append(row);
        }
        return text.toString();
    }

    static String deviceText(Resources resources, Display display, int width, int height) {
        StringBuilder text = new StringBuilder(Build.MANUFACTURER).append("  ").append(Build.MODEL)
                .append("\nAndroid ").append(Build.VERSION.RELEASE).append(" / API ")
                .append(Build.VERSION.SDK_INT)
                .append("\n系统版本 ").append(Build.DISPLAY);
        if (Build.VERSION.SDK_INT >= 23 && display != null) {
            Display.Mode mode = display.getMode();
            text.append(String.format(Locale.ROOT, "\n显示模式 %d × %d / %.1f Hz",
                    mode.getPhysicalWidth(), mode.getPhysicalHeight(), mode.getRefreshRate()));
        }
        text.append("\n应用区域 ").append(width).append(" × ").append(height)
                .append(" px / ").append(resources.getDisplayMetrics().densityDpi).append(" dpi")
                .append("\nABI ").append(android.text.TextUtils.join(", ", Build.SUPPORTED_ABIS));
        if (drawWidth > 0) {
            text.append("\n迷宫布局 ").append(mazeWidth).append(" × ").append(mazeHeight)
                    .append(" px\n迷宫绘图 ").append(drawWidth).append(" × ").append(drawHeight).append(" px");
        }
        if (starDrawWidth > 0) {
            text.append("\n战机布局 ").append(starWidth).append(" × ").append(starHeight)
                    .append(" px\n战机绘图 ").append(starDrawWidth).append(" × ").append(starDrawHeight)
                    .append(" px");
        }
        if (tetrisDrawWidth > 0) {
            text.append("\n方块布局 ").append(tetrisWidth).append(" × ").append(tetrisHeight)
                    .append(" px\n方块绘图 ").append(tetrisDrawWidth).append(" × ").append(tetrisDrawHeight)
                    .append(" px");
        }
        if (puzzleDrawWidth > 0) {
            text.append("\n拼图布局 ").append(puzzleWidth).append(" × ").append(puzzleHeight)
                    .append(" px\n拼图绘图 ").append(puzzleDrawWidth).append(" × ").append(puzzleDrawHeight)
                    .append(" px");
        }
        if (snakeDrawWidth > 0) {
            text.append("\n贪吃蛇布局 ").append(snakeWidth).append(" × ").append(snakeHeight)
                    .append(" px\n贪吃蛇绘图 ").append(snakeDrawWidth).append(" × ").append(snakeDrawHeight)
                    .append(" px");
        }
        if (racerDrawWidth > 0) {
            text.append("\n小熊赛车布局 ").append(racerWidth).append(" × ").append(racerHeight)
                    .append(" px\n小熊赛车绘图 ").append(racerDrawWidth).append(" × ").append(racerDrawHeight)
                    .append(" px");
        }
        if (mergeDrawWidth > 0) {
            text.append("\n2048 布局 ").append(mergeWidth).append(" × ").append(mergeHeight)
                    .append(" px\n2048 绘图 ").append(mergeDrawWidth).append(" × ").append(mergeDrawHeight)
                    .append(" px");
        }
        return text.toString();
    }
}
