package tv.gamelobby.android;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Dependency-free JVM checks for the 2048 Planet leaderboard comparator.
 *
 * <p>The test only touches the pure {@code Entry} data and the static sort
 * method; it never calls Android APIs. Compile and run it against the platform
 * {@code android.jar} so the class can be linked:</p>
 *
 * <pre>
 * javac -cp "$ANDROID_HOME/platforms/android-35/android.jar" -d /tmp/merge-scores-check \
 *   app/src/main/java/tv/gamelobby/android/Merge2048Board.java \
 *   app/src/main/java/tv/gamelobby/android/Merge2048Scores.java \
 *   tools/Merge2048ScoresCheck.java
 * java -cp "/tmp/merge-scores-check:$ANDROID_HOME/platforms/android-35/android.jar" \
 *   tv.gamelobby.android.Merge2048ScoresCheck
 * </pre>
 */
public final class Merge2048ScoresCheck {
    private static int passed;
    private static int failures;

    public static void main(String[] args) throws Exception {
        entryWinsAndTargets();
        sortOrderAndTieBreakers();
        if (failures > 0) {
            System.err.println(failures + " check(s) failed, " + passed + " passed");
            System.exit(1);
        }
        System.out.println("All " + passed + " Merge2048 leaderboard checks passed");
    }

    private static void entryWinsAndTargets() {
        Merge2048Scores.Entry roamWin = new Merge2048Scores.Entry(
                20000, 2048, Merge2048Scores.MODE_ROAM, 80, 120, 1L, "roam-win");
        Merge2048Scores.Entry roamLoss = new Merge2048Scores.Entry(
                20000, 1024, Merge2048Scores.MODE_ROAM, 80, 120, 1L, "roam-loss");
        Merge2048Scores.Entry stormLoss = new Merge2048Scores.Entry(
                20000, 2048, Merge2048Scores.MODE_STORM, 80, 120, 1L, "storm-loss");
        Merge2048Scores.Entry stormWin = new Merge2048Scores.Entry(
                30000, 4096, Merge2048Scores.MODE_STORM, 90, 150, 1L, "storm-win");
        check("roam target", roamWin.target() == 2048 && roamWin.won());
        check("roam loss", roamLoss.target() == 2048 && !roamLoss.won());
        check("storm target differs", stormLoss.target() == 4096 && !stormLoss.won());
        check("storm 4096 wins", stormWin.target() == 4096 && stormWin.won());
        check("storm flag", stormWin.storm() && !roamWin.storm());
    }

    private static void sortOrderAndTieBreakers() throws Exception {
        List<Merge2048Scores.Entry> entries = new ArrayList<>(Arrays.asList(
                new Merge2048Scores.Entry(100, 2048, "roam", 50, 100, 1L, "a"),
                new Merge2048Scores.Entry(100, 2048, "roam", 50, 100, 1L, "b"),
                new Merge2048Scores.Entry(100, 4096, "storm", 60, 100, 1L, "c"),
                new Merge2048Scores.Entry(100, 2048, "storm", 40, 100, 1L, "d"),
                new Merge2048Scores.Entry(100, 2048, "roam", 50, 90, 2L, "e"),
                new Merge2048Scores.Entry(100, 2048, "roam", 50, 100, 0L, "f"),
                new Merge2048Scores.Entry(100, 2048, "roam", 40, 200, 5L, "g"),
                new Merge2048Scores.Entry(101, 2, "roam", 500, 999, 9L, "h"),
                new Merge2048Scores.Entry(99, 4096, "storm", 1, 1, 1L, "i"),
                new Merge2048Scores.Entry(100, 1024, "roam", 1, 1, 1L, "j")));
        Method sort = Merge2048Scores.class.getDeclaredMethod("sort", List.class);
        sort.setAccessible(true);
        sort.invoke(null, entries);
        String[] expected = {"h", "c", "g", "e", "f", "a", "b", "d", "j", "i"};
        boolean order = entries.size() == expected.length;
        for (int i = 0; i < expected.length && order; i++) {
            order = entries.get(i).runId.equals(expected[i]);
        }
        check("score, win, highest, moves, seconds, time, runId order", order);
        if (!order) {
            StringBuilder actual = new StringBuilder();
            for (Merge2048Scores.Entry entry : entries) {
                if (actual.length() > 0) actual.append(',');
                actual.append(entry.runId);
            }
            System.err.println("actual order: " + actual);
        }
        // Sorting must be stable and repeatable for the same input.
        List<Merge2048Scores.Entry> reversed = new ArrayList<>(entries);
        java.util.Collections.reverse(reversed);
        sort.invoke(null, reversed);
        boolean stable = true;
        for (int i = 0; i < expected.length && stable; i++) {
            stable = reversed.get(i).runId.equals(expected[i]);
        }
        check("sort is deterministic from reversed input", stable);
    }

    private static void check(String label, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failures++;
            System.err.println("FAIL: " + label);
        }
    }
}
