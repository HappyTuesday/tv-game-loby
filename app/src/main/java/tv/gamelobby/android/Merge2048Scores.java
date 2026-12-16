package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Local offline leaderboard for 2048 Planet.
 *
 * <p>Rows are stored as {@code score,highest,mode,moves,seconds,time,runId}. A
 * run counts as a win when its highest tile reaches the target of its mode, so
 * the win flag does not need its own column.</p>
 */
final class Merge2048Scores {
    private static final String PREFS = "merge-2048-scores";
    private static final String KEY = "ranking";
    private static final int KEEP = 100;

    static final String MODE_ROAM = "roam";
    static final String MODE_STORM = "storm";

    static final class Entry {
        final int score;
        final int highest;
        final String mode;
        final int moves;
        final int seconds;
        final long time;
        final String runId;

        Entry(int score, int highest, String mode, int moves, int seconds, long time,
                String runId) {
            this.score = score;
            this.highest = highest;
            this.mode = mode;
            this.moves = moves;
            this.seconds = seconds;
            this.time = time;
            this.runId = runId;
        }

        boolean storm() {
            return MODE_STORM.equals(mode);
        }

        int target() {
            return storm() ? 4096 : 2048;
        }

        boolean won() {
            return highest >= target();
        }
    }

    private final SharedPreferences prefs;

    Merge2048Scores(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Entry> read() {
        List<Entry> entries = new ArrayList<>();
        String stored = prefs.getString(KEY, "");
        if (stored != null && !stored.isEmpty()) {
            String[] rows = stored.split("\\n");
            for (String row : rows) {
                String[] parts = row.split(",", -1);
                if (parts.length != 7) continue;
                try {
                    int score = Integer.parseInt(parts[0]);
                    int highest = Integer.parseInt(parts[1]);
                    String mode = parts[2];
                    int moves = Integer.parseInt(parts[3]);
                    int seconds = Integer.parseInt(parts[4]);
                    long time = Long.parseLong(parts[5]);
                    String runId = parts[6];
                    if (score < 0 || score > Merge2048Board.MAX_SCORE) continue;
                    if (moves < 0 || seconds < 0 || time < 0 || runId.isEmpty()) continue;
                    if (!MODE_ROAM.equals(mode) && !MODE_STORM.equals(mode)) continue;
                    if (highest < 2 || highest > Merge2048Board.MAX_TILE) continue;
                    if ((highest & (highest - 1)) != 0) continue;
                    entries.add(new Entry(score, highest, mode, moves, seconds, time, runId));
                } catch (NumberFormatException ignored) {
                    // A partially written row must not break the rest of the board.
                }
            }
        }
        sort(entries);
        return entries;
    }

    /** Adds a run once and returns its one-based rank among all stored runs. */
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
            rows.append(row.score).append(',').append(row.highest).append(',')
                    .append(row.mode).append(',').append(row.moves).append(',')
                    .append(row.seconds).append(',').append(row.time).append(',')
                    .append(row.runId);
        }
        prefs.edit().putString(KEY, rows.toString()).commit();
        return rank;
    }

    Entry best() {
        List<Entry> entries = read();
        return entries.isEmpty() ? null : entries.get(0);
    }

    boolean contains(String runId) {
        if (runId == null) return false;
        for (Entry entry : read()) {
            if (entry.runId.equals(runId)) return true;
        }
        return false;
    }

    /** Permanently removes every local 2048 Planet result. */
    @SuppressLint("ApplySharedPref")
    void clear() {
        prefs.edit().remove(KEY).commit();
    }

    private static void sort(List<Entry> entries) {
        Collections.sort(entries, (a, b) -> {
            int order = Integer.compare(b.score, a.score);
            if (order == 0) order = Boolean.compare(b.won(), a.won());
            if (order == 0) order = Integer.compare(b.highest, a.highest);
            if (order == 0) order = Integer.compare(a.moves, b.moves);
            if (order == 0) order = Integer.compare(a.seconds, b.seconds);
            if (order == 0) order = Long.compare(a.time, b.time);
            if (order == 0) order = a.runId.compareTo(b.runId);
            return order;
        });
    }
}
