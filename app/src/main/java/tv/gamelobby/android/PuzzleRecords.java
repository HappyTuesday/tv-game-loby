package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Local progression and per-level best-time tables for the jigsaw game. */
final class PuzzleRecords {
    private static final String PREFS = "puzzle-progress";
    private static final String DIFFICULTY = "difficulty";
    private static final String RECORD_PREFIX = "record-";
    static final int KEEP = 100;

    static final class Entry {
        final long timeMs;
        final long completedAt;
        final String runId;

        Entry(long timeMs, long completedAt, String runId) {
            this.timeMs = timeMs;
            this.completedAt = completedAt;
            this.runId = runId == null ? "" : runId;
        }
    }

    private final SharedPreferences prefs;

    PuzzleRecords(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    int difficulty() {
        return Math.max(0, Math.min(PuzzleCatalog.Difficulty.values().length - 1,
                prefs.getInt(DIFFICULTY, 1)));
    }

    void setDifficulty(int ordinal) {
        prefs.edit().putInt(DIFFICULTY, Math.max(0,
                Math.min(PuzzleCatalog.Difficulty.values().length - 1, ordinal))).apply();
    }

    int unlocked(String scene, int levelCount) {
        return Math.max(1, Math.min(levelCount, prefs.getInt("unlocked-" + scene, 1)));
    }

    boolean cleared(String scene, int level) {
        return prefs.getBoolean("cleared-" + scene + "-" + level, false);
    }

    /** Marks a level complete and unlocks the next one. */
    @SuppressLint("ApplySharedPref")
    void complete(String scene, int level, int levelCount) {
        SharedPreferences.Editor editor = prefs.edit();
        editor.putBoolean("cleared-" + scene + "-" + level, true);
        int unlocked = Math.min(levelCount, Math.max(unlocked(scene, levelCount), level + 1));
        editor.putInt("unlocked-" + scene, unlocked);
        editor.commit();
    }

    List<Entry> ranking(String scene, int level, int difficulty) {
        List<Entry> entries = new ArrayList<>();
        String stored = prefs.getString(key(scene, level, difficulty), "");
        if (stored != null && !stored.isEmpty()) {
            for (String row : stored.split("\\n")) {
                String[] parts = row.split(",", -1);
                if (parts.length != 3) continue;
                try {
                    long time = Long.parseLong(parts[0]);
                    long completed = Long.parseLong(parts[1]);
                    if (time < 0 || completed < 0 || parts[2].isEmpty()) continue;
                    entries.add(new Entry(time, completed, parts[2]));
                } catch (NumberFormatException ignored) {
                    // Keep the rest of the table readable after a partial write.
                }
            }
        }
        sort(entries);
        return entries;
    }

    long best(String scene, int level, int difficulty) {
        List<Entry> entries = ranking(scene, level, difficulty);
        return entries.isEmpty() ? -1 : entries.get(0).timeMs;
    }

    /**
     * Adds a run once and returns its one-based rank. Runs beyond the stored
     * top 100 are not persisted and return 101.
     */
    @SuppressLint("ApplySharedPref")
    int record(String scene, int level, int difficulty, Entry entry) {
        List<Entry> entries = ranking(scene, level, difficulty);
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).runId.equals(entry.runId)) return i + 1;
        }
        entries.add(entry);
        sort(entries);
        int rank = entries.indexOf(entry) + 1;
        if (rank > KEEP) return rank;
        StringBuilder stored = new StringBuilder();
        for (int i = 0; i < Math.min(KEEP, entries.size()); i++) {
            Entry row = entries.get(i);
            if (stored.length() > 0) stored.append('\n');
            stored.append(row.timeMs).append(',').append(row.completedAt).append(',')
                    .append(row.runId);
        }
        prefs.edit().putString(key(scene, level, difficulty), stored.toString()).commit();
        return rank;
    }

    boolean contains(String scene, int level, int difficulty, String runId) {
        if (runId == null) return false;
        for (Entry entry : ranking(scene, level, difficulty)) {
            if (entry.runId.equals(runId)) return true;
        }
        return false;
    }

    /** Removes only puzzle score keys; difficulty and unlocked levels stay intact. */
    @SuppressLint("ApplySharedPref")
    void clearScores() {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(RECORD_PREFIX)) editor.remove(key);
        }
        editor.commit();
    }

    private static String key(String scene, int level, int difficulty) {
        return RECORD_PREFIX + scene + "-" + level + "-" + difficulty;
    }

    private static void sort(List<Entry> entries) {
        Collections.sort(entries, (a, b) -> {
            int order = Long.compare(a.timeMs, b.timeMs);
            if (order == 0) order = Long.compare(a.completedAt, b.completedAt);
            if (order == 0) order = a.runId.compareTo(b.runId);
            return order;
        });
    }

    static String format(long millis) {
        long safe = Math.max(0, millis);
        return String.format(Locale.ROOT, "%d:%02d.%d", safe / 60000,
                safe / 1000 % 60, safe / 100 % 10);
    }
}
