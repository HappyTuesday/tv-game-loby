package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local offline leaderboard for Snake Garden. */
final class SnakeScores {
    private static final String PREFS = "snake-garden-scores";
    private static final String KEY = "ranking";
    private static final int KEEP = 100;

    static final class Entry {
        final int score, level, length, seconds, foods;
        final boolean challenge;
        final long time;
        final String runId;

        Entry(int score, int level, int length, int seconds, int foods, boolean challenge,
                long time, String runId) {
            this.score = score;
            this.level = level;
            this.length = length;
            this.seconds = seconds;
            this.foods = foods;
            this.challenge = challenge;
            this.time = time;
            this.runId = runId;
        }
    }

    private final SharedPreferences prefs;

    SnakeScores(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Entry> read() {
        List<Entry> entries = new ArrayList<>();
        String stored = prefs.getString(KEY, "");
        if (stored != null && !stored.isEmpty()) {
            String[] rows = stored.split("\\n");
            for (String row : rows) {
                String[] parts = row.split(",", -1);
                try {
                    if (parts.length == 8) {
                        entries.add(new Entry(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                                Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                                Integer.parseInt(parts[4]), Integer.parseInt(parts[5]) != 0,
                                Long.parseLong(parts[6]), parts[7]));
                    } else if (parts.length == 7) {
                        // 0.10.0 rows have no cleared-level column; treat them as level one.
                        entries.add(new Entry(Integer.parseInt(parts[0]), 1,
                                Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                                Integer.parseInt(parts[3]), Integer.parseInt(parts[4]) != 0,
                                Long.parseLong(parts[5]), parts[6]));
                    }
                } catch (NumberFormatException ignored) {
                    // A partially written row must not break the rest of the board.
                }
            }
        }
        sort(entries);
        return entries;
    }

    /** Adds a run once and returns its one-based rank among stored runs. */
    @SuppressLint("ApplySharedPref") // Write synchronously so a process death cannot lose the result.
    int record(Entry entry) {
        List<Entry> entries = read();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).runId.equals(entry.runId)) return i + 1;
        }
        entries.add(entry);
        sort(entries);
        int rank = entries.indexOf(entry) + 1;
        StringBuilder rows = new StringBuilder();
        int keep = Math.min(KEEP, entries.size());
        for (int i = 0; i < keep; i++) {
            Entry row = entries.get(i);
            if (rows.length() > 0) rows.append('\n');
            rows.append(row.score).append(',').append(row.level).append(',')
                    .append(row.length).append(',').append(row.seconds).append(',')
                    .append(row.foods).append(',').append(row.challenge ? 1 : 0).append(',')
                    .append(row.time).append(',').append(row.runId);
        }
        prefs.edit().putString(KEY, rows.toString()).commit();
        return rank;
    }

    boolean contains(String runId) {
        if (runId == null) return false;
        for (Entry entry : read()) {
            if (entry.runId.equals(runId)) return true;
        }
        return false;
    }

    /** Permanently removes every local Snake Garden result. */
    @SuppressLint("ApplySharedPref")
    void clear() {
        prefs.edit().remove(KEY).commit();
    }

    private static void sort(List<Entry> entries) {
        Collections.sort(entries, (a, b) -> {
            int order = Integer.compare(b.level, a.level);
            if (order == 0) order = Integer.compare(b.score, a.score);
            if (order == 0) order = Integer.compare(b.length, a.length);
            if (order == 0) order = Integer.compare(b.seconds, a.seconds);
            if (order == 0) order = Integer.compare(b.foods, a.foods);
            if (order == 0) order = Long.compare(a.time, b.time);
            if (order == 0) order = a.runId.compareTo(b.runId);
            return order;
        });
    }
}
