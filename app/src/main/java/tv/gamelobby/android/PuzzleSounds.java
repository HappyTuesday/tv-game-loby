package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.SystemClock;

/** Original synthesized effects and a looping music bed for the jigsaw game. */
final class PuzzleSounds {
    private static final float MUSIC_VOLUME = .12f;
    private static final float MUSIC_DUCKED = .06f;

    enum Cue {
        MOVE(R.raw.puzzle_move, .16f),
        SELECT(R.raw.puzzle_select, .38f),
        SWAP(R.raw.puzzle_swap, .42f),
        PLACE(R.raw.puzzle_place, .48f),
        COMPLETE(R.raw.puzzle_complete, .56f),
        UNLOCK(R.raw.puzzle_unlock, .42f),
        START(R.raw.puzzle_start, .40f);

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

    void open(Context context, boolean ducked) {
        if (pool != null) return;
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        pool = new SoundPool.Builder().setAudioAttributes(attributes).setMaxStreams(8).build();
        for (Cue cue : Cue.values()) {
            ids[cue.ordinal()] = pool.load(context, cue.resource, 1);
        }
        try {
            music = MediaPlayer.create(context, R.raw.puzzle_music);
            if (music != null) {
                music.setLooping(true);
                float volume = ducked ? MUSIC_DUCKED : MUSIC_VOLUME;
                music.setVolume(volume, volume);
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
        if (now - lastMove < 45) return;
        lastMove = now;
        play(Cue.MOVE);
    }

    void duckMusic(boolean ducked) {
        if (music != null) {
            float volume = ducked ? MUSIC_DUCKED : MUSIC_VOLUME;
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
