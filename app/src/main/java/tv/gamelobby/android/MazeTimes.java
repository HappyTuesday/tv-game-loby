package tv.gamelobby.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class MazeTimes {
    private static final int LIMIT = 5;
    private final SharedPreferences prefs;

    static final class Result {
        final long millis;
        final String runId;

        Result(long millis, String runId) {
            this.millis = millis;
            this.runId = runId;
        }
    }

    MazeTimes(Context context) {
        prefs = context.getSharedPreferences("maze-times", Context.MODE_PRIVATE);
    }

    // Use the displayed level number as a stable storage key.
    List<Result> read(int level) {
        List<Result> results = new ArrayList<>();
        for (String entry : prefs.getStringSet("level-" + level, Collections.emptySet())) {
            int split = entry.indexOf('/');
            results.add(new Result(Long.parseLong(entry.substring(0, split)), entry.substring(split + 1)));
        }
        Collections.sort(results, (a, b) -> {
            int timeOrder = Long.compare(a.millis, b.millis);
            return timeOrder == 0 ? a.runId.compareTo(b.runId) : timeOrder;
        });
        return results;
    }

    void record(int level, long millis, String runId) {
        List<Result> results = read(level);
        for (Result entry : results) {
            if (entry.runId.equals(runId)) return;
        }
        int index = 0;
        while (index < results.size() && results.get(index).millis <= millis) index++;
        if (index >= LIMIT) return;
        results.add(index, new Result(millis, runId));
        Set<String> stored = new HashSet<>();
        for (Result entry : results.subList(0, Math.min(results.size(), LIMIT))) {
            stored.add(entry.millis + "/" + entry.runId);
        }
        prefs.edit().putStringSet("level-" + level, stored).apply();
    }

    static String format(long millis) {
        return String.format(Locale.ROOT, "%d:%02d.%d", millis / 60000,
                millis / 1000 % 60, millis / 100 % 10);
    }
}
