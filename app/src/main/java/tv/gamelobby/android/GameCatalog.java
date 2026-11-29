package tv.gamelobby.android;

import android.os.Bundle;

import java.util.Collections;
import java.util.List;

final class GameCatalog {
    static final List<Entry> GAMES = Collections.singletonList(
            new Entry("memory-match", R.string.memory_title, R.string.memory_description,
                    R.drawable.memory_preview, MemoryGame::new));

    private GameCatalog() {}

    interface Factory {
        GameSession create(TvUi ui, Bundle savedState);
    }

    static final class Entry {
        final String id;
        final int title;
        final int description;
        final int preview;
        final Factory factory;

        Entry(String id, int title, int description, int preview, Factory factory) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.preview = preview;
            this.factory = factory;
        }
    }

    static Entry select(String id) {
        for (Entry game : GAMES) {
            if (game.id.equals(id)) {
                return game;
            }
        }
        return GAMES.get(0);
    }
}
