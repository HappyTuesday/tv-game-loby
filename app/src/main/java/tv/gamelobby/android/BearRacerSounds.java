package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.SystemClock;

/** Original synthesized road-trip effects and a looping acoustic bed. */
final class BearRacerSounds {
    enum Cue {
        MOVE(R.raw.bear_racer_move, .18f),
        SELECT(R.raw.bear_racer_select, .30f),
        HORN(R.raw.bear_racer_horn, .30f),
        HONEY(R.raw.bear_racer_honey, .42f),
        COMBO(R.raw.bear_racer_combo, .44f),
        CHECKPOINT(R.raw.bear_racer_checkpoint, .46f),
        CRASH(R.raw.bear_racer_crash, .52f),
        BOOST(R.raw.bear_racer_boost, .38f),
        TUNNEL(R.raw.bear_racer_tunnel, .34f),
        CLEAR(R.raw.bear_racer_clear, .48f),
        FAIL(R.raw.bear_racer_fail, .46f);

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
            music = MediaPlayer.create(context, R.raw.bear_racer_music);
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

    void playMove() {
        long now = SystemClock.uptimeMillis();
        if (now - lastMove < 45) return;
        lastMove = now;
        play(Cue.MOVE);
    }

    void playHoney(int combo) {
        play(combo >= 4 ? Cue.COMBO : Cue.HONEY);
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
