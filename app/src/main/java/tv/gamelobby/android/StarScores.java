package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local, offline leaderboard for the star-fighter game. */
final class StarScores {
    private static final String PREFS = "star-fighter-scores";
    private static final String KEY = "ranking";
    private static final int KEEP = 100;

    static final class Entry {
        final int score, wave, kills, shotsFired, shotsHit;
        final long time;
        final String runId;

        Entry(int score, int wave, int kills, int shotsFired, int shotsHit, long time, String runId) {
            this.score = score;
            this.wave = wave;
            this.kills = kills;
            this.shotsFired = shotsFired;
            this.shotsHit = shotsHit;
            this.time = time;
            this.runId = runId;
        }

        int accuracy() {
            return shotsFired == 0 ? 0 : Math.round(shotsHit * 100f / shotsFired);
        }
    }

    private final SharedPreferences prefs;

    StarScores(Context context) {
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
                    entries.add(new Entry(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                            Integer.parseInt(parts[4]), Long.parseLong(parts[5]), parts[6]));
                } catch (NumberFormatException ignored) {
                    // A partially written row should not break the rest of the board.
                }
            }
        }
        sort(entries);
        return entries;
    }

    /** Adds a run once, returns its one-based rank among stored runs (1 is best). */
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
            rows.append(row.score).append(',').append(row.wave).append(',')
                    .append(row.kills).append(',').append(row.shotsFired).append(',')
                    .append(row.shotsHit).append(',').append(row.time).append(',')
                    .append(row.runId);
        }
        prefs.edit().putString(KEY, rows.toString()).commit();
        return rank;
    }

    Entry best() {
        List<Entry> entries = read();
        return entries.isEmpty() ? null : entries.get(0);
    }

    /** Permanently removes every local star-fighter result. */
    @SuppressLint("ApplySharedPref") // Clearing must be durable before leaving the result screen.
    void clear() {
        prefs.edit().remove(KEY).commit();
    }

    boolean contains(String runId) {
        if (runId == null) return false;
        for (Entry entry : read()) {
            if (entry.runId.equals(runId)) return true;
        }
        return false;
    }

    private static void sort(List<Entry> entries) {
        Collections.sort(entries, (a, b) -> {
            int order = Integer.compare(b.score, a.score);
            if (order == 0) order = Integer.compare(b.wave, a.wave);
            if (order == 0) order = Integer.compare(b.kills, a.kills);
            if (order == 0) order = Long.compare(a.time, b.time);
            if (order == 0) order = a.runId.compareTo(b.runId);
            return order;
        });
    }
}
