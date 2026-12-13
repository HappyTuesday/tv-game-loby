package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

/** Unlock progress and the last selected level for Bear Racer. */
final class BearRacerProgress {
    private static final String PREFS = "bear-racer-progress";
    private static final String KEY_UNLOCKED = "unlocked";
    private static final String KEY_LAST = "last_level";
    private static final String KEY_CLEARED = "cleared_mask";

    private final SharedPreferences prefs;

    BearRacerProgress(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    int unlocked() {
        int value = prefs.getInt(KEY_UNLOCKED, 1);
        return Math.max(1, Math.min(BearRacerBoard.LEVEL_COUNT, value));
    }

    boolean isUnlocked(int level) {
        return level >= 0 && level < unlocked();
    }

    boolean cleared(int level) {
        if (level < 0 || level >= BearRacerBoard.LEVEL_COUNT) return false;
        return (prefs.getInt(KEY_CLEARED, 0) & (1 << level)) != 0;
    }

    int lastLevel() {
        int value = prefs.getInt(KEY_LAST, 0);
        return Math.max(0, Math.min(unlocked() - 1, value));
    }

    /** Records the highest completed level and unlocks the following one. */
    @SuppressLint("ApplySharedPref")
    void complete(int level) {
        int next = Math.min(BearRacerBoard.LEVEL_COUNT, level + 2);
        int current = unlocked();
        int mask = prefs.getInt(KEY_CLEARED, 0) | (1 << Math.max(0, level));
        if (next > current || level > lastLevel() || mask != prefs.getInt(KEY_CLEARED, 0)) {
            prefs.edit().putInt(KEY_UNLOCKED, Math.max(current, next))
                    .putInt(KEY_LAST, Math.max(lastLevel(), level))
                    .putInt(KEY_CLEARED, mask).commit();
        }
    }

    @SuppressLint("ApplySharedPref")
    void remember(int level) {
        if (level < 0 || level >= unlocked()) return;
        prefs.edit().putInt(KEY_LAST, level).commit();
    }

    boolean allCleared() {
        int mask = (1 << BearRacerBoard.LEVEL_COUNT) - 1;
        return (prefs.getInt(KEY_CLEARED, 0) & mask) == mask;
    }
}
