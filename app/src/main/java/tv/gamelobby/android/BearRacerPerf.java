package tv.gamelobby.android;

import java.util.Arrays;
import java.util.Locale;

/**
 * Pure-Java frame-time and capability diagnostics for Bear Racer Phase 0 baseline.
 * Keeps pre-allocated ring buffers so per-frame recording allocates zero heap objects.
 */
final class BearRacerPerf {
    static final String TAG = "BearRacerPerf";
    static final int CAPACITY = 1200;
    static final long WINDOW_NS = 10_000_000_000L;
    static final float MISS_THRESHOLD_MS = 20.0f;
    static final float GAP_THRESHOLD_MS = 250.0f;
    static final int LADDER_WINDOW = 120;
    static final int MAX_QUALITY_STEP = 4; // L0 full -> L1 no bloom -> L2 50% foliage/VFX -> L3 no shadow -> L4 simple shading
    static final long DEGRADE_COOLDOWN_NS = 5_000_000_000L;
    static final long RECOVER_HOLD_NS = 10_000_000_000L;

    private final float[] intervalsMs = new float[CAPACITY];
    private final float[] cpuMs = new float[CAPACITY];
    private final float[] scratch = new float[CAPACITY];
    private final byte[] recentMiss = new byte[LADDER_WINDOW];

    private long windowStartNs;
    private long lastFrameNs;
    private int writeIndex;
    private int stored;
    private int activeCount;
    private int misses;
    private int gaps;
    private double sumIntervalMs;
    private int lastLevel;
    private int lastPhase;

    // Auto-quality ladder state (sliding 120-frame window with hysteresis)
    private int qualityLevel;
    private int ladderCursor;
    private int ladderFilled;
    private int ladderMissSum;
    private int ladderWindowFrames;
    private int badWindows;
    private long lastDegradeNs;
    private long cleanSinceNs;

    void restart() {
        windowStartNs = 0L;
        lastFrameNs = 0L;
        clearWindow();
        resetLadderWindow();
    }

    void reset(long nowNs) {
        windowStartNs = nowNs;
        lastFrameNs = nowNs;
        clearWindow();
        resetLadderWindow();
    }

    int qualityLevel() {
        return qualityLevel;
    }

    boolean bloomEnabled() { return qualityLevel == 0; }
    boolean fullDensity() { return qualityLevel <= 1; }
    boolean shadowsEnabled() { return qualityLevel <= 2; }
    boolean simpleShading() { return qualityLevel >= 4; }

    private void resetLadderWindow() {
        Arrays.fill(recentMiss, (byte) 0);
        ladderCursor = 0;
        ladderFilled = 0;
        ladderMissSum = 0;
        ladderWindowFrames = 0;
        badWindows = 0;
        cleanSinceNs = 0L;
    }

    void frame(long startNs, long endNs, int level, int phase) {
        lastLevel = level;
        lastPhase = phase;
        if (windowStartNs == 0L) {
            windowStartNs = startNs;
        }
        if (lastFrameNs == 0L) {
            lastFrameNs = startNs;
            return;
        }
        long deltaNs = startNs - lastFrameNs;
        lastFrameNs = startNs;
        if (deltaNs < 0L) {
            return;
        }
        float intervalMs = deltaNs / 1_000_000.0f;
        if (intervalMs > GAP_THRESHOLD_MS) {
            gaps++;
            return;
        }
        float submitMs = Math.max(0.0f, (endNs - startNs) / 1_000_000.0f);
        intervalsMs[writeIndex] = intervalMs;
        cpuMs[writeIndex] = submitMs;
        writeIndex = (writeIndex + 1) % CAPACITY;
        if (stored < CAPACITY) {
            stored++;
        }
        activeCount++;
        sumIntervalMs += intervalMs;
        boolean missed = intervalMs > MISS_THRESHOLD_MS;
        if (missed) {
            misses++;
        }
        updateLadder(startNs, missed);
    }

    private void updateLadder(long nowNs, boolean missed) {
        int old = recentMiss[ladderCursor];
        int val = missed ? 1 : 0;
        recentMiss[ladderCursor] = (byte) val;
        ladderCursor = (ladderCursor + 1) % LADDER_WINDOW;
        if (ladderFilled < LADDER_WINDOW) {
            ladderFilled++;
        } else {
            ladderMissSum -= old;
        }
        ladderMissSum += val;
        ladderWindowFrames++;

        if (ladderFilled < LADDER_WINDOW) return;
        float missRate = (float) ladderMissSum / LADDER_WINDOW;
        if (ladderWindowFrames >= LADDER_WINDOW) {
            ladderWindowFrames = 0;
            if (missRate > 0.08f) {
                badWindows++;
                cleanSinceNs = 0L;
                if (badWindows >= 2 && qualityLevel < MAX_QUALITY_STEP
                        && (lastDegradeNs == 0L || nowNs - lastDegradeNs >= DEGRADE_COOLDOWN_NS)) {
                    qualityLevel++;
                    lastDegradeNs = nowNs;
                    badWindows = 0;
                }
            } else {
                badWindows = 0;
            }
        }
        if (qualityLevel > 0) {
            if (missRate < 0.01f) {
                if (cleanSinceNs == 0L) {
                    cleanSinceNs = nowNs;
                } else if (nowNs - cleanSinceNs >= RECOVER_HOLD_NS) {
                    qualityLevel--;
                    cleanSinceNs = nowNs;
                    badWindows = 0;
                }
            } else {
                cleanSinceNs = 0L;
            }
        } else {
            cleanSinceNs = 0L;
        }
    }

    String poll(long nowNs) {
        if (windowStartNs == 0L || nowNs - windowStartNs < WINDOW_NS) {
            return null;
        }
        String line = null;
        if (stored > 0 && activeCount > 0) {
            float p50 = nearestRank(intervalsMs, stored, 50);
            float p95 = nearestRank(intervalsMs, stored, 95);
            float p99 = nearestRank(intervalsMs, stored, 99);
            float cpuP50 = nearestRank(cpuMs, stored, 50);
            float cpuP95 = nearestRank(cpuMs, stored, 95);
            double fps = sumIntervalMs > 0.0 ? (activeCount * 1000.0) / sumIntervalMs : 0.0;
            double missPct = (misses * 100.0) / activeCount;
            line = String.format(Locale.US,
                    "frames level=%d phase=%d q=L%d n=%d fps=%.1f interval p50=%.1f p95=%.1f p99=%.1f ms miss=%.1f%% gaps=%d cpu p50=%.1f p95=%.1f ms",
                    lastLevel, lastPhase, qualityLevel, activeCount, fps, p50, p95, p99, missPct, gaps, cpuP50, cpuP95);
        }
        // Preserve lastFrameNs so the first frame of the next window keeps a valid interval.
        windowStartNs = nowNs;
        clearWindow();
        return line;
    }

    int storedCount() {
        return stored;
    }

    int gapCount() {
        return gaps;
    }

    int missCount() {
        return misses;
    }

    private void clearWindow() {
        writeIndex = 0;
        stored = 0;
        activeCount = 0;
        misses = 0;
        gaps = 0;
        sumIntervalMs = 0.0;
    }

    float nearestRank(float[] values, int count, int percentile) {
        if (count <= 0) return 0.0f;
        System.arraycopy(values, 0, scratch, 0, count);
        Arrays.sort(scratch, 0, count);
        int rank = (int) Math.ceil((percentile / 100.0) * count);
        int index = Math.max(0, Math.min(count - 1, rank - 1));
        return scratch[index];
    }

    static boolean has(String extensions, String name) {
        if (extensions == null || name == null || name.isEmpty()) {
            return false;
        }
        int extLen = extensions.length();
        int nameLen = name.length();
        int from = 0;
        while (from <= extLen - nameLen) {
            int pos = extensions.indexOf(name, from);
            if (pos < 0) return false;
            boolean leftBoundary = pos == 0 || extensions.charAt(pos - 1) == ' ';
            int end = pos + nameLen;
            boolean rightBoundary = end == extLen || extensions.charAt(end) == ' ';
            if (leftBoundary && rightBoundary) {
                return true;
            }
            from = pos + 1;
        }
        return false;
    }

    static String formatCapabilities(String vendor, String renderer, String glVersion, String glslVersion,
            int samples, int maxTex, int highpBits, int shadowSize, String extensions) {
        return String.format(Locale.US,
                "caps gpu=%s | %s | gl=%s | glsl=%s samples=%d maxTex=%d highp=%d shadow=%d "
                        + "ext[msrtt=%d halfFloat=%d colorHalf=%d derivatives=%d depthTex=%d timer=%d etc1=%d aniso=%d]",
                safe(vendor), safe(renderer), safe(glVersion), safe(glslVersion),
                samples, maxTex, highpBits, shadowSize,
                flag(extensions, "GL_EXT_multisampled_render_to_texture"),
                flag(extensions, "GL_OES_texture_half_float"),
                flag(extensions, "GL_EXT_color_buffer_half_float"),
                flag(extensions, "GL_OES_standard_derivatives"),
                flag(extensions, "GL_OES_depth_texture"),
                flag(extensions, "GL_EXT_disjoint_timer_query"),
                flag(extensions, "GL_OES_compressed_ETC1_RGB8_texture"),
                flag(extensions, "GL_EXT_texture_filter_anisotropic"));
    }

    static String[] chunkExtensions(String extensions, int maxChars) {
        if (extensions == null) return new String[0];
        String trimmed = extensions.trim();
        if (trimmed.isEmpty()) return new String[0];
        int limit = Math.max(1, maxChars);
        int len = trimmed.length();
        int capacity = (len / limit) + 2;
        String[] parts = new String[capacity];
        int count = 0;
        int start = 0;
        while (start < len) {
            int end = Math.min(len, start + limit);
            if (end < len) {
                int space = trimmed.lastIndexOf(' ', end);
                if (space > start) {
                    end = space;
                }
            }
            if (count == parts.length) {
                parts = Arrays.copyOf(parts, parts.length * 2);
            }
            parts[count++] = trimmed.substring(start, end).trim();
            start = end;
            while (start < len && trimmed.charAt(start) == ' ') {
                start++;
            }
        }
        return Arrays.copyOf(parts, count);
    }

    private static int flag(String extensions, String name) {
        return has(extensions, name) ? 1 : 0;
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value;
    }
}
