package tv.gamelobby.android;

/** Static scene, level and difficulty definitions for the jigsaw game. */
final class PuzzleCatalog {
    enum Difficulty {
        EASY(R.string.puzzle_difficulty_easy, 3, 2),
        NORMAL(R.string.puzzle_difficulty_normal, 4, 3),
        HARD(R.string.puzzle_difficulty_hard, 6, 4),
        MASTER(R.string.puzzle_difficulty_master, 8, 5);

        final int label;
        final int cols, rows;

        Difficulty(int label, int cols, int rows) {
            this.label = label;
            this.cols = cols;
            this.rows = rows;
        }

        int pieces() {
            return cols * rows;
        }
    }

    static final class Level {
        final int title;
        final String asset;
        final String thumb;

        Level(int title, String asset, String thumb) {
            this.title = title;
            this.asset = asset;
            this.thumb = thumb;
        }
    }

    static final class Scene {
        final String id;
        final int title;
        final int subtitle;
        final int accent;
        final Level[] levels;

        Scene(String id, int title, int subtitle, int accent, Level[] levels) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.accent = accent;
            this.levels = levels;
        }

        int index() {
            return indexOf(id);
        }
    }

    static final Scene PAW_PATROL = new Scene("paw-patrol",
            R.string.puzzle_scene_paw, R.string.puzzle_scene_paw_sub, 0xff56b7ff,
            levels("paw_patrol", new int[]{
                    R.string.puzzle_paw_1, R.string.puzzle_paw_2, R.string.puzzle_paw_3,
                    R.string.puzzle_paw_4, R.string.puzzle_paw_5}));

    static final Scene ANIMAL_WORLD = new Scene("animal-world",
            R.string.puzzle_scene_animal, R.string.puzzle_scene_animal_sub, 0xff8be28b,
            levels("animal_world", new int[]{
                    R.string.puzzle_animal_1, R.string.puzzle_animal_2,
                    R.string.puzzle_animal_3, R.string.puzzle_animal_4,
                    R.string.puzzle_animal_5, R.string.puzzle_animal_6,
                    R.string.puzzle_animal_7, R.string.puzzle_animal_8,
                    R.string.puzzle_animal_9}));

    static final Scene[] SCENES = {PAW_PATROL, ANIMAL_WORLD};

    private PuzzleCatalog() {}

    private static Level[] levels(String dir, int[] titles) {
        Level[] levels = new Level[titles.length];
        for (int i = 0; i < titles.length; i++) {
            String number = String.format(java.util.Locale.ROOT, "%02d", i + 1);
            levels[i] = new Level(titles[i], "puzzles/" + dir + "/" + number + ".jpg",
                    "puzzles/" + dir + "/" + number + "_thumb.jpg");
        }
        return levels;
    }

    static Scene byId(String id) {
        for (Scene scene : SCENES) {
            if (scene.id.equals(id)) return scene;
        }
        return SCENES[0];
    }

    static int indexOf(String id) {
        for (int i = 0; i < SCENES.length; i++) {
            if (SCENES[i].id.equals(id)) return i;
        }
        return 0;
    }

    static Difficulty difficulty(int ordinal) {
        Difficulty[] values = Difficulty.values();
        return values[Math.max(0, Math.min(values.length - 1, ordinal))];
    }
}
