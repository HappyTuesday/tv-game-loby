package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.SystemClock;

/** Original synthesized effects and a looping synthwave bed for the Tetris game. */
final class TetrisSounds {
    enum Cue {
        MOVE(R.raw.tetris_move, .18f),
        ROTATE(R.raw.tetris_rotate, .30f),
        LOCK(R.raw.tetris_lock, .42f),
        CLEAR(R.raw.tetris_clear, .52f),
        TETRIS(R.raw.tetris_tetris, .58f),
        HARD_DROP(R.raw.tetris_hard_drop, .46f),
        HOLD(R.raw.tetris_hold, .34f),
        LEVEL(R.raw.tetris_level, .50f),
        START(R.raw.tetris_start, .44f),
        GAME_OVER(R.raw.tetris_game_over, .48f);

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
    private long lastMove;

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
            music = MediaPlayer.create(context, R.raw.tetris_music);
            if (music != null) {
                music.setLooping(true);
                music.setVolume(.26f, .26f);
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

    void playMove() {
        long now = SystemClock.uptimeMillis();
        if (now - lastMove < 28) return;
        lastMove = now;
        play(Cue.MOVE);
    }

    void playClear(int count, boolean tspin) {
        play(count >= 4 || tspin ? Cue.TETRIS : Cue.CLEAR);
    }

    void duckMusic(boolean ducked) {
        if (music != null) {
            float volume = ducked ? .12f : .26f;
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
