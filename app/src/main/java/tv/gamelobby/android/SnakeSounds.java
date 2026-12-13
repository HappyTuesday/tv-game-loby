package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;

/** Original synthesized garden effects and a looping marimba bed. */
final class SnakeSounds {
    enum Cue {
        EAT_CARROT(R.raw.snake_eat_carrot, .38f),
        EAT_BERRY(R.raw.snake_eat_berry, .44f),
        EAT_CAKE(R.raw.snake_eat_cake, .50f),
        EAT_RABBIT(R.raw.snake_eat_rabbit, .44f),
        EAT_BUTTERFLY(R.raw.snake_eat_butterfly, .42f),
        DIE(R.raw.snake_die, .50f),
        REVIVE(R.raw.snake_revive, .52f),
        CORRECT(R.raw.snake_correct, .52f),
        WRONG(R.raw.snake_wrong, .44f),
        PREDATOR(R.raw.snake_predator, .38f),
        START(R.raw.snake_start, .46f),
        SPEED(R.raw.snake_speed, .34f),
        GAME_OVER(R.raw.snake_game_over, .48f),
        SHIELD(R.raw.snake_revive, .55f);

        final int resource;
        final float gain;

        Cue(int resource, float gain) {
            this.resource = resource;
            this.gain = gain;
        }
    }

    private final int[] ids = new int[Cue.values().length];
    private SoundPool pool;
    private MediaPlayer music;

    void open(Context context) {
        if (pool != null) return;
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        pool = new SoundPool.Builder().setAudioAttributes(attributes).setMaxStreams(12).build();
        for (Cue cue : Cue.values()) {
            ids[cue.ordinal()] = pool.load(context, cue.resource, 1);
        }
        try {
            music = MediaPlayer.create(context, R.raw.snake_music);
            if (music != null) {
                music.setLooping(true);
                music.setVolume(.22f, .22f);
                music.start();
            }
        } catch (RuntimeException ignored) {
            if (music != null) {
                try {
                    music.release();
                } catch (RuntimeException ignoredRelease) {
                    // Nothing else can be done for a player that failed to start.
                }
                music = null;
            }
        }
    }

    void pause() {
        if (pool != null) pool.autoPause();
        if (music != null) {
            try {
                if (music.isPlaying()) music.pause();
            } catch (IllegalStateException ignored) {
                // The player may already be released by the system.
            }
        }
    }

    void resume() {
        if (pool != null) pool.autoResume();
        if (music != null) {
            try {
                if (!music.isPlaying()) music.start();
            } catch (IllegalStateException ignored) {
                try {
                    music.release();
                } catch (RuntimeException ignoredRelease) {
                    // The player was already unusable.
                }
                music = null;
            }
        }
    }

    void play(Cue cue) {
        if (pool == null) return;
        int id = ids[cue.ordinal()];
        if (id == 0) return;
        pool.play(id, cue.gain, cue.gain, 1, 0, 1f);
    }

    void playEat(SnakeBoard.FoodKind kind) {
        switch (kind) {
            case STRAWBERRY:
                play(Cue.EAT_BERRY);
                break;
            case CUPCAKE:
                play(Cue.EAT_CAKE);
                break;
            case RABBIT:
                play(Cue.EAT_RABBIT);
                break;
            case BUTTERFLY:
                play(Cue.EAT_BUTTERFLY);
                break;
            case BLUEBERRY:
                play(Cue.SHIELD);
                break;
            case APPLE:
            case CARROT:
            default:
                play(Cue.EAT_CARROT);
                break;
        }
    }

    void duckMusic(boolean ducked) {
        if (music != null) {
            float volume = ducked ? .10f : .22f;
            music.setVolume(volume, volume);
        }
    }

    void close() {
        if (pool != null) {
            pool.release();
            pool = null;
        }
        if (music != null) {
            try {
                music.stop();
            } catch (IllegalStateException ignored) {
                // The player may already have been released.
            }
            music.release();
            music = null;
        }
    }
}
