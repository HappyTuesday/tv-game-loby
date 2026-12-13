package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Offline per-level leaderboard for Bear Racer. */
final class BearRacerScores {
    private static final String PREFS = "bear-racer-scores";
    private static final String KEY = "ranking";
    private static final int KEEP_PER_LEVEL = 100;
    private static final int LEVELS = BearRacerBoard.LEVEL_COUNT;

    static final class Entry {
        final int level;
        final boolean cleared;
        final int score;
        final int distance;
        final int seconds;
        final int honey;
        final int crashes;
        final long time;
        final String runId;

        Entry(int level, boolean cleared, int score, int distance, int seconds,
                int honey, int crashes, long time, String runId) {
            this.level = level;
            this.cleared = cleared;
            this.score = score;
            this.distance = distance;
            this.seconds = seconds;
            this.honey = honey;
            this.crashes = crashes;
            this.time = time;
            this.runId = runId;
        }
    }

    private final SharedPreferences prefs;

    BearRacerScores(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Entry> read() {
        List<Entry> entries = new ArrayList<>();
        String stored = prefs.getString(KEY, "");
        if (stored != null && !stored.isEmpty()) {
            String[] rows = stored.split("\\n");
            for (String row : rows) {
                String[] parts = row.split(",", -1);
                if (parts.length != 9) continue;
                try {
                    int level = Integer.parseInt(parts[0]);
                    if (level < 0 || level >= LEVELS) continue;
                    entries.add(new Entry(level, Integer.parseInt(parts[1]) != 0,
                            Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                            Integer.parseInt(parts[4]), Integer.parseInt(parts[5]),
                            Integer.parseInt(parts[6]), Long.parseLong(parts[7]), parts[8]));
                } catch (NumberFormatException ignored) {
                    // Skip a partially written row without losing the rest.
                }
            }
        }
        sort(entries);
        return entries;
    }

    List<Entry> readForLevel(int level) {
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : read()) {
            if (entry.level == level) entries.add(entry);
        }
        return entries;
    }

    Entry bestForLevel(int level) {
        List<Entry> entries = readForLevel(level);
        return entries.isEmpty() ? null : entries.get(0);
    }

    boolean cleared(int level) {
        List<Entry> entries = readForLevel(level);
        for (Entry entry : entries) {
            if (entry.cleared) return true;
        }
        return false;
    }

    /** Adds a run once and returns its one-based rank within its level. */
    @SuppressLint("ApplySharedPref") // A process death must not lose a finished run.
    int record(Entry entry) {
        List<Entry> entries = read();
        for (Entry row : entries) {
            if (row.runId.equals(entry.runId)) return rank(entries, row);
        }
        entries.add(entry);
        sort(entries);
        int realRank = rank(entries, entry);
        int kept = keep(entries);
        prefs.edit().putString(KEY, encode(entries, kept)).commit();
        return realRank;
    }

    boolean contains(String runId) {
        if (runId == null) return false;
        for (Entry entry : read()) {
            if (entry.runId.equals(runId)) return true;
        }
        return false;
    }

    @SuppressLint("ApplySharedPref")
    void clear() {
        prefs.edit().remove(KEY).commit();
    }

    private static String encode(List<Entry> entries, int count) {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < count; i++) {
            Entry row = entries.get(i);
            if (rows.length() > 0) rows.append('\n');
            rows.append(row.level).append(',').append(row.cleared ? 1 : 0).append(',')
                    .append(row.score).append(',').append(row.distance).append(',')
                    .append(row.seconds).append(',').append(row.honey).append(',')
                    .append(row.crashes).append(',').append(row.time).append(',')
                    .append(row.runId);
        }
        return rows.toString();
    }

    /** Keeps the best rows per level and returns the new list length. */
    private static int keep(List<Entry> entries) {
        int[] seen = new int[LEVELS];
        int write = 0;
        for (int read = 0; read < entries.size(); read++) {
            Entry entry = entries.get(read);
            if (seen[entry.level] >= KEEP_PER_LEVEL) continue;
            seen[entry.level]++;
            entries.set(write++, entry);
        }
        while (entries.size() > write) entries.remove(entries.size() - 1);
        return write;
    }

    private static int rank(List<Entry> entries, Entry target) {
        int rank = 0;
        for (Entry entry : entries) {
            if (entry.level != target.level) continue;
            rank++;
            if (entry.runId.equals(target.runId)) return rank;
        }
        return rank;
    }

    private static void sort(List<Entry> entries) {
        Collections.sort(entries, (a, b) -> {
            int order = Integer.compare(a.level, b.level);
            if (order != 0) return order;
            order = Boolean.compare(b.cleared, a.cleared);
            if (order != 0) return order;
            order = Integer.compare(b.score, a.score);
            if (order != 0) return order;
            order = Integer.compare(a.seconds, b.seconds);
            if (order != 0) return order;
            order = Integer.compare(b.distance, a.distance);
            if (order != 0) return order;
            order = Integer.compare(b.honey, a.honey);
            if (order != 0) return order;
            order = Long.compare(a.time, b.time);
            if (order != 0) return order;
            return a.runId.compareTo(b.runId);
        });
    }
}
