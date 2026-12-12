package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.SystemClock;

/** Original synthesized effects and a looping music bed for the star-fighter game. */
final class StarSounds {
    enum Cue {
        SHOT(R.raw.star_shot, .20f),
        ENEMY_SHOT(R.raw.star_enemy_shot, .16f),
        HIT(R.raw.star_hit, .24f),
        EXPLODE(R.raw.star_explode, .34f),
        BIG_EXPLODE(R.raw.star_big_explode, .48f),
        PICKUP(R.raw.star_pickup, .38f),
        SHIELD(R.raw.star_shield, .38f),
        BOMB(R.raw.star_bomb, .5f),
        GAME_OVER(R.raw.star_game_over, .42f),
        START(R.raw.star_start, .42f),
        WAVE(R.raw.star_wave, .3f),
        BOSS(R.raw.star_boss, .42f);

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
    private long lastHit, lastEnemyShot;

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
            music = MediaPlayer.create(context, R.raw.star_music);
            if (music != null) {
                music.setLooping(true);
                music.setVolume(.34f, .34f);
                music.start();
            }
        } catch (RuntimeException ignored) {
            music = null;
        }
    }

    void pause() {
        if (pool != null) pool.autoPause();
        if (music != null) {
            try {
                if (music.isPlaying()) music.pause();
            } catch (IllegalStateException ignored) {
                // The player may already be released.
            }
        }
    }

    void resume() {
        if (pool != null) pool.autoResume();
        if (music != null) {
            try {
                if (!music.isPlaying()) music.start();
            } catch (IllegalStateException ignored) {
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

    void playHit() {
        long now = SystemClock.uptimeMillis();
        if (now - lastHit < 42) return;
        lastHit = now;
        play(Cue.HIT);
    }

    void playEnemyShot() {
        long now = SystemClock.uptimeMillis();
        if (now - lastEnemyShot < 130) return;
        lastEnemyShot = now;
        play(Cue.ENEMY_SHOT);
    }

    void duckMusic(boolean ducked) {
        if (music != null) {
            float volume = ducked ? .16f : .34f;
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
                // The player may already have been released by the system.
            }
            music.release();
            music = null;
        }
    }
}
