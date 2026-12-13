package tv.gamelobby.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Remembers how often each game is opened from the lobby. */
final class GameUsage {
    private static final String PREFS = "game-usage";

    private final SharedPreferences prefs;

    GameUsage(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // A missed usage count would silently change the lobby order, so persist before leaving.
    @SuppressLint("ApplySharedPref")
    void record(String id) {
        int count = count(id);
        if (count < Integer.MAX_VALUE) {
            prefs.edit().putInt(id, count + 1).commit();
        }
    }

    int count(String id) {
        return Math.max(0, prefs.getInt(id, 0));
    }

    List<GameCatalog.Entry> orderedGames() {
        List<GameCatalog.Entry> games = new ArrayList<>(GameCatalog.GAMES);
        Map<String, Integer> counts = new HashMap<>();
        for (GameCatalog.Entry game : games) {
            counts.put(game.id, count(game.id));
        }
        Collections.sort(games, (left, right) ->
                Integer.compare(counts.get(right.id), counts.get(left.id)));
        return games;
    }
}
