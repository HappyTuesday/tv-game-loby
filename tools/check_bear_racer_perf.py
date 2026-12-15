"""Host JVM checks for BearRacerPerf Phase 0 diagnostics (no Android device required).

python tools/check_bear_racer_perf.py (JDK 17+, no Python packages required)
"""
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java/tv/gamelobby/android"
OUT = ROOT / ".checks/perf"

CHECK = r"""
package tv.gamelobby.android;

public final class BearRacerPerfCheck {
    private static int passed;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("FAIL: " + message);
        passed++;
    }

    private static void checkNear(float actual, float expected, float eps, String message) {
        if (Math.abs(actual - expected) > eps) {
            throw new AssertionError("FAIL: " + message + " expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    public static void main(String[] args) {
        long ms = 1_000_000L;

        // 1. Nearest-rank percentiles & unsorted input.
        BearRacerPerf p = new BearRacerPerf();
        float[] hundred = new float[100];
        for (int i = 0; i < 100; i++) hundred[i] = 100 - i;
        checkNear(p.nearestRank(hundred, 100, 50), 50f, 0.001f, "p50 of 1..100");
        checkNear(p.nearestRank(hundred, 100, 95), 95f, 0.001f, "p95 of 1..100");
        checkNear(p.nearestRank(hundred, 100, 99), 99f, 0.001f, "p99 of 1..100");
        checkNear(p.nearestRank(new float[]{16.7f}, 1, 99), 16.7f, 0.001f, "single element p99");
        checkNear(p.nearestRank(new float[0], 0, 50), 0f, 0.001f, "empty quantile safe");

        // 2. Miss boundary (20.0ms not miss, 20.1ms miss) & gap exclusion (>250ms).
        p.restart();
        long t = 1_000_000_000L;
        p.frame(t, t + 2 * ms, 2, 1); // anchor first frame
        t += 20 * ms;
        p.frame(t, t + 3 * ms, 2, 1); // 20.0ms -> not a miss
        check(p.missCount() == 0, "20.0ms exact boundary is not a miss");
        t += 20_100_000L;
        p.frame(t, t + 4 * ms, 2, 1); // 20.1ms -> miss #1
        check(p.missCount() == 1, "20.1ms counts as miss");
        t += 250 * ms;
        p.frame(t, t + 5 * ms, 2, 1); // 250.0ms -> boundary active frame & miss #2
        check(p.gapCount() == 0 && p.missCount() == 2, "250.0ms exact boundary is active miss, not gap");
        t += 250_100_000L;
        p.frame(t, t + 6 * ms, 2, 1); // 250.1ms -> gap #1
        t += 600 * ms;
        p.frame(t, t + 7 * ms, 2, 1); // 600.0ms -> gap #2
        check(p.gapCount() == 2, "intervals > 250ms counted as gaps");
        check(p.storedCount() == 3, "gaps excluded from stored samples");
        check(p.poll(t) == null, "poll before 10s returns null");

        long after10s = 1_000_000_000L + BearRacerPerf.WINDOW_NS;
        String report = p.poll(after10s);
        check(report != null, "poll at 10s emits report");
        check(report.startsWith("frames level=2 phase=1 q=L0 n=3 "), "report header level/phase/q/n: " + report);
        check(report.contains("interval p50=20.1 p95=250.0 p99=250.0 ms"), "report interval quantiles: " + report);
        check(report.contains("miss=66.7% gaps=2"), "report miss% and gaps: " + report);
        check(report.contains("cpu p50=4.0 p95=5.0 ms"), "report cpu quantiles: " + report);

        // 3. Cross-window continuity: first frame after poll keeps valid interval from previous lastFrameNs.
        long nextStart = t + 16_700_000L;
        p.frame(nextStart, nextStart + 2_500_000L, 2, 1);
        check(p.storedCount() == 1, "first frame in next window keeps cross-window interval");
        String win2 = p.poll(after10s + BearRacerPerf.WINDOW_NS);
        check(win2 != null && win2.contains("n=1 ") && win2.contains("p50=16.7 ") && win2.contains("gaps=0"),
                "second window single continuous frame: " + win2);

        // 4. Gap-only window returns null and resets cleanly.
        long gapOnly = nextStart + 500 * ms;
        p.frame(gapOnly, gapOnly + 1 * ms, 0, 0);
        check(p.gapCount() == 1 && p.storedCount() == 0, "gap-only window counts gap");
        check(p.poll(after10s + 2 * BearRacerPerf.WINDOW_NS) == null, "gap-only window emits null");
        check(p.gapCount() == 0, "gap count cleared after poll");

        // 5. reset(now) after loadCourse starts fresh window anchored at now.
        long courseNow = 50_000_000_000L;
        p.reset(courseNow);
        p.frame(courseNow + 16 * ms, courseNow + 19 * ms, 3, 1);
        check(p.storedCount() == 1, "reset(now) anchors lastFrameNs for immediate next frame");
        check(p.poll(courseNow + BearRacerPerf.WINDOW_NS - 1) == null, "reset window respects 10s duration");
        String postReset = p.poll(courseNow + BearRacerPerf.WINDOW_NS);
        check(postReset != null && postReset.contains("level=3 phase=1 q=L0 n=1 ") && postReset.contains("p50=16.0 "),
                "post-reset report accurate: " + postReset);

        // 6. Negative delta ignored safely.
        p.reset(courseNow);
        p.frame(courseNow - 5 * ms, courseNow - 4 * ms, 1, 1);
        check(p.storedCount() == 0 && p.gapCount() == 0, "negative clock delta ignored");

        // 7. Ring buffer cap (> 1200 frames in one window never overflows).
        long ringStart = 100_000_000_000L;
        p.reset(ringStart);
        long cur = ringStart;
        for (int i = 0; i < 300; i++) {
            cur += 30 * ms; // first 300 frames overwritten
            p.frame(cur, cur + 8 * ms, 0, 1);
        }
        for (int i = 0; i < 1200; i++) {
            cur += 10 * ms; // latest 1200 frames retained in ring
            p.frame(cur, cur + 2 * ms, 0, 1);
        }
        check(p.storedCount() == BearRacerPerf.CAPACITY, "stored capped at CAPACITY=1200");
        String ringReport = p.poll(cur);
        check(ringReport != null && ringReport.contains("n=1500 ") && ringReport.contains("interval p50=10.0 p95=10.0 p99=10.0 ms"),
                "ring report keeps latest 1200 quantiles and total active n=1500: " + ringReport);
        check(ringReport.contains("miss=20.0%"), "ring miss% reflects all 300/1500 active misses: " + ringReport);

        // 8. Extension exact space-delimited matching & null safety.
        String exts = "GL_OES_texture_half_float_linear GL_EXT_color_buffer_half_float MY_GL_OES_depth_texture GL_OES_compressed_ETC1_RGB8_texture";
        check(!BearRacerPerf.has(exts, "GL_OES_texture_half_float"), "prefix substring must not match");
        check(!BearRacerPerf.has(exts, "GL_OES_depth_texture"), "suffix substring must not match");
        check(BearRacerPerf.has(exts, "GL_OES_texture_half_float_linear"), "start token match");
        check(BearRacerPerf.has(exts, "GL_EXT_color_buffer_half_float"), "middle token match");
        check(BearRacerPerf.has(exts, "GL_OES_compressed_ETC1_RGB8_texture"), "end token match");
        check(!BearRacerPerf.has(null, "GL_OES_depth_texture"), "null ext list safe");
        check(!BearRacerPerf.has(exts, null), "null name safe");
        check(!BearRacerPerf.has(exts, ""), "empty name safe");
        check(!BearRacerPerf.has("   ", "GL_OES_depth_texture"), "blank ext list safe");

        // 9. Capability line formatting & null safety.
        String capsNull = BearRacerPerf.formatCapabilities(null, null, null, null, 0, 0, 0, 0, null);
        check(capsNull.contains("gpu=unknown | unknown | gl=unknown | glsl=unknown")
                && capsNull.contains("ext[msrtt=0 halfFloat=0 colorHalf=0 derivatives=0 depthTex=0 timer=0 etc1=0 aniso=0]"),
                "null capability formatting safe: " + capsNull);
        String fullExts = "GL_EXT_multisampled_render_to_texture GL_OES_texture_half_float "
                + "GL_EXT_color_buffer_half_float GL_OES_standard_derivatives GL_OES_depth_texture "
                + "GL_EXT_disjoint_timer_query GL_OES_compressed_ETC1_RGB8_texture GL_EXT_texture_filter_anisotropic";
        String capsFull = BearRacerPerf.formatCapabilities(
                "ARM", "Mali-G52", "OpenGL ES 3.2", "OpenGL ES GLSL ES 3.20", 4, 8192, 23, 2048, fullExts);
        check(capsFull.equals(
                "caps gpu=ARM | Mali-G52 | gl=OpenGL ES 3.2 | glsl=OpenGL ES GLSL ES 3.20 "
                + "samples=4 maxTex=8192 highp=23 shadow=2048 "
                + "ext[msrtt=1 halfFloat=1 colorHalf=1 derivatives=1 depthTex=1 timer=1 etc1=1 aniso=1]"),
                "full capability formatting exact: " + capsFull);

        // 10. Extension chunking at 900 chars without splitting tokens.
        StringBuilder longExt = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            if (i > 0) longExt.append(' ');
            longExt.append("GL_EXT_sample_extension_name_").append(i < 10 ? "0" : "").append(i);
        }
        String[] chunks = BearRacerPerf.chunkExtensions(longExt.toString(), 900);
        check(chunks.length >= 3, "long extension string splits into >=3 chunks: " + chunks.length);
        StringBuilder rejoined = new StringBuilder();
        for (int i = 0; i < chunks.length; i++) {
            check(chunks[i].length() <= 900 && !chunks[i].isEmpty(), "chunk length within 900: " + chunks[i].length());
            if (i > 0) rejoined.append(' ');
            rejoined.append(chunks[i]);
        }
        check(rejoined.toString().equals(longExt.toString()), "chunked extensions rejoin cleanly without chopping tokens");
        check(BearRacerPerf.chunkExtensions(null, 900).length == 0, "null chunkExtensions returns empty array");
        check(BearRacerPerf.chunkExtensions("   ", 900).length == 0, "blank chunkExtensions returns empty array");

        // 11. Sliding 120-frame auto-quality ladder with hysteresis, cooldown and recovery.
        BearRacerPerf q = new BearRacerPerf();
        long qt = 200_000_000_000L;
        q.reset(qt);
        check(q.qualityLevel() == 0 && q.bloomEnabled() && q.fullDensity() && q.shadowsEnabled() && !q.simpleShading(),
                "L0 starts with all features enabled");
        // 1st bad window (120 frames, 15 misses = 12.5% > 8%) -> still L0 (needs 2 consecutive windows)
        for (int i = 0; i < 120; i++) {
            qt += (i < 15 ? 25 : 16) * ms;
            q.frame(qt, qt + 3 * ms, 0, 1);
        }
        check(q.qualityLevel() == 0, "single bad 120-frame window must not degrade yet");
        // 2nd consecutive bad window -> degrades L0 -> L1 (Bloom off)
        for (int i = 0; i < 120; i++) {
            qt += (i < 15 ? 25 : 16) * ms;
            q.frame(qt, qt + 3 * ms, 0, 1);
        }
        check(q.qualityLevel() == 1 && !q.bloomEnabled() && q.fullDensity(),
                "2 consecutive bad windows degrade L0 -> L1");
        // Immediate bad frames within 5s cooldown must NOT double-degrade
        for (int i = 0; i < 240; i++) {
            qt += (i % 10 == 0 ? 24 : 16) * ms;
            q.frame(qt, qt + 3 * ms, 0, 1);
        }
        check(q.qualityLevel() == 1, "5s degrade cooldown prevents immediate L1 -> L2 oscillation");
        // Advance past cooldown with 2 more bad windows -> degrades L1 -> L2
        for (int i = 0; i < 240; i++) {
            qt += (i % 8 == 0 ? 24 : 16) * ms;
            q.frame(qt, qt + 3 * ms, 0, 1);
        }
        check(q.qualityLevel() == 2 && !q.fullDensity() && q.shadowsEnabled(),
                "degrades L1 -> L2 after cooldown");
        // Clean frames for > 10s (<1% miss rate) -> recovers L2 -> L1
        for (int i = 0; i < 750; i++) {
            qt += 16 * ms;
            q.frame(qt, qt + 2 * ms, 0, 1);
        }
        check(q.qualityLevel() == 1, "10s clean hold recovers L2 -> L1, actual=" + q.qualityLevel());

        System.out.println("All " + passed + " Bear Racer perf diagnostics checks passed");
    }
}
"""


def main():
    src_dir = OUT / "src/tv/gamelobby/android"
    classes_dir = OUT / "classes"
    src_dir.mkdir(parents=True, exist_ok=True)
    classes_dir.mkdir(parents=True, exist_ok=True)

    perf_java = JAVA / "BearRacerPerf.java"
    if perf_java.stat().st_size > 314572800:
        raise ValueError(f"File exceeds 300 MiB: {perf_java}")

    check_java = src_dir / "BearRacerPerfCheck.java"
    check_java.write_text(CHECK, encoding="utf-8")

    java_home = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    javac_exe = java_home / ("javac.exe" if os.name == "nt" else "javac")
    java_exe = java_home / ("java.exe" if os.name == "nt" else "java")
    javac = str(javac_exe) if javac_exe.exists() else "javac"
    java = str(java_exe) if java_exe.exists() else "java"

    subprocess.run(
        [javac, "-encoding", "UTF-8", "-d", str(classes_dir), str(perf_java), str(check_java)],
        check=True,
    )
    subprocess.run(
        [java, "-cp", str(classes_dir), "tv.gamelobby.android.BearRacerPerfCheck"],
        check=True,
    )


if __name__ == "__main__":
    main()
