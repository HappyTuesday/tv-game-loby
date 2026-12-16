package tv.gamelobby.android;

import android.os.Bundle;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class GameCatalog {
    static final List<Entry> GAMES = Collections.unmodifiableList(Arrays.asList(
            new Entry("memory-match", R.string.memory_title, R.string.memory_description,
                    R.drawable.memory_preview, MemoryGame::new),
            new Entry("remote-maze", R.string.maze_title, R.string.maze_description,
                    R.drawable.maze_preview, MazeGame::new),
            new Entry("maze-race", R.string.race_title, R.string.race_description,
                    R.drawable.race_preview, MazeRaceGame::new),
            new Entry("star-fighter", R.string.star_title, R.string.star_description,
                    R.drawable.star_preview, StarFighterGame::new),
            new Entry("tetris-neon", R.string.tetris_title, R.string.tetris_description,
                    R.drawable.tetris_preview, TetrisGame::new),
            new Entry("puzzle-park", R.string.puzzle_title, R.string.puzzle_description,
                    R.drawable.puzzle_preview, PuzzleGame::new),
            new Entry("snake-garden", R.string.snake_title, R.string.snake_description,
                    R.drawable.snake_preview, SnakeGame::new),
            new Entry("bear-racer", R.string.bear_racer_title, R.string.bear_racer_description,
                    R.drawable.bear_racer_preview, BearRacerGame::new),
            new Entry("merge-2048", R.string.merge_title, R.string.merge_description,
                    R.drawable.merge_preview, Merge2048Game::new)));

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
