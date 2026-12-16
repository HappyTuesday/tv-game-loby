package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.SystemClock;

/**
 * Original synthesized effects and a seamless toy-synth loop for 2048 Planet.
 *
 * <p>Effects are pre-rendered 24 kHz mono WAVs (see
 * {@code tools/generate_merge2048_audio.py}) and played through one limited
 * {@link SoundPool}; the background loop is a single looping {@link MediaPlayer}.
 * Pausing never tears the players down: {@link #pause()} parks the pool and the
 * music player so {@link #resume()} continues from the same position/session.
 * Only {@link #close()} releases everything.</p>
 *
 * <p>Effects are mixed through a single logical channel: starting a cue stops
 * the previous one. Callbacks from the same action/event cluster (within about
 * 100 ms) are resolved by priority, so merge + shatter + ready/target cannot
 * stack; a later independent action always replaces the current effect, so a
 * long target/game-over cue does not swallow result-page clicks or the next
 * run's first moves. Rapid hold-repeat merges also stop the previous stream
 * instead of overlapping. The maximum single-effect peak is
 * {@code .74 * .790 = .585} (star burst / target); with the music loop at
 * {@code .24 * ~.675 = .162} the mix stays below full scale, even before the
 * remaining headroom.</p>
 */
final class Merge2048Sounds {
    enum Cue {
        // (resource, gain, priority, durationMs). Higher priority replaces a
        // lower-priority cue that is still sounding; equal or higher priority
        // stops the current cue before starting. Durations come from the WAV
        // assets and are divided by the playback rate when a merge is pitched.
        SLIDE(R.raw.merge_slide, .30f, 1, 140),
        MERGE(R.raw.merge_merge, .52f, 2, 270),
        BIG_MERGE(R.raw.merge_big, .66f, 4, 520),
        COMBO(R.raw.merge_combo, .56f, 4, 380),
        METEOR(R.raw.merge_meteor, .54f, 1, 520),
        SHATTER(R.raw.merge_shatter, .58f, 3, 470),
        READY(R.raw.merge_ready, .56f, 3, 520),
        NOVA(R.raw.merge_nova, .74f, 4, 950),
        UNDO(R.raw.merge_undo, .44f, 2, 340),
        TARGET(R.raw.merge_target, .74f, 5, 1850),
        GAME_OVER(R.raw.merge_game_over, .62f, 5, 1240),
        START(R.raw.merge_start, .62f, 4, 720),
        SELECT(R.raw.merge_select, .36f, 1, 85),
        DENY(R.raw.merge_deny, .42f, 2, 180);

        final int resource;
        final float gain;
        final int priority;
        final float durationMs;

        Cue(int resource, float gain, int priority, float durationMs) {
            this.resource = resource;
            this.gain = gain;
            this.priority = priority;
            this.durationMs = durationMs;
        }
    }

    private static final float MUSIC_VOLUME = .24f;
    private static final float MUSIC_DUCKED = .12f;
    /** One effect sounds at a time; the extra streams are headroom for stop/play. */
    private static final int MAX_STREAMS = 4;
    private static final long SLIDE_INTERVAL_MS = 45L;
    /** Safety margin for the duration window used to drop lower-priority cues. */
    private static final long DURATION_MARGIN_MS = 15L;
    /**
     * Only cues arriving this soon after the current effect started are treated
     * as part of the same action/event cluster and may be dropped by priority.
     * A later, independent user action always stops the previous effect and
     * plays, so a long target/game-over/start cue cannot swallow button presses,
     * the next slide or the next run's first few moves.
     */
    private static final long SAME_ACTION_WINDOW_MS = 100L;

    /** SoundPool playback-rate window for pitch-shifted merges. */
    private static final float MIN_RATE = .85f;
    private static final float MAX_RATE = 1.65f;
    /** Semitone-ish pitch step per doubling of the merged star core. */
    private static final float TILE_RATE_STEP = .051f;
    /** Extra lift per combo step, capped so the product stays inside the window. */
    private static final float COMBO_RATE_STEP = .035f;
    private static final int MAX_TILE_STEPS = 10;   // tile 4 .. 4096
    private static final int MAX_COMBO_STEPS = 6;   // combo 1 .. 7+

    private final int[] ids = new int[Cue.values().length];
    private SoundPool pool;
    private MediaPlayer music;
    private boolean opened;
    private boolean ducked;
    private long lastSlide = -SLIDE_INTERVAL_MS;
    private int activeStream;
    private int activePriority;
    private long activeStartMs;
    private long activeUntilMs;

    /**
     * Loads the fourteen effects and starts the loop once.  Repeating the call
     * while open is a no-op; after {@link #close()} a fresh open is allowed.
     */
    void open(Context context) {
        if (opened) return;
        opened = true;
        resetChannel();

        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            pool = new SoundPool.Builder()
                    .setAudioAttributes(attributes)
                    .setMaxStreams(MAX_STREAMS)
                    .build();
            for (Cue cue : Cue.values()) {
                ids[cue.ordinal()] = pool.load(context, cue.resource, 1);
            }
        } catch (RuntimeException ignored) {
            if (pool != null) {
                try {
                    pool.release();
                } catch (RuntimeException ignoredRelease) {
                    // The pool itself failed; nothing else can be done.
                }
                pool = null;
            }
            for (int i = 0; i < ids.length; i++) {
                ids[i] = 0;
            }
        }

        try {
            music = MediaPlayer.create(context, R.raw.merge_music);
            if (music != null) {
                music.setLooping(true);
                float volume = ducked ? MUSIC_DUCKED : MUSIC_VOLUME;
                music.setVolume(volume, volume);
                music.start();
            }
        } catch (RuntimeException ignored) {
            releaseMusic();
        }
    }

    /** Suspends the effects pool and the loop without releasing either. */
    void pause() {
        stopActive();
        if (pool != null) {
            try {
                pool.autoPause();
            } catch (RuntimeException ignored) {
                // A released pool must not break pausing the game.
            }
        }
        if (music != null) {
            try {
                if (music.isPlaying()) music.pause();
            } catch (RuntimeException ignored) {
                // The player may already have been released by the system.
            }
        }
    }

    /** Resumes the parked pool and music player; never recreates the player. */
    void resume() {
        if (pool != null) {
            try {
                pool.autoResume();
            } catch (RuntimeException ignored) {
                // A released pool must not break resuming the game.
            }
        }
        if (music != null) {
            try {
                if (!music.isPlaying()) {
                    float volume = ducked ? MUSIC_DUCKED : MUSIC_VOLUME;
                    music.setVolume(volume, volume);
                    music.start();
                }
            } catch (RuntimeException ignored) {
                // The player was released or failed; drop it rather than crash.
                releaseMusic();
            }
        }
    }

    /** Lowers the loop while the settlement screen is up and restores it after. */
    void duckMusic(boolean ducked) {
        this.ducked = ducked;
        if (music == null) return;
        try {
            float volume = ducked ? MUSIC_DUCKED : MUSIC_VOLUME;
            music.setVolume(volume, volume);
        } catch (RuntimeException ignored) {
            // The player may have been released; the flag still applies on resume.
        }
    }

    /** Plays any effect at its balanced gain and normal rate. */
    void play(Cue cue) {
        play(cue, 1f);
    }

    /**
     * Plays the slide effect with a ~45 ms throttle so held-direction repeats
     * never stack into a buzz.
     */
    void playSlide() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSlide < SLIDE_INTERVAL_MS) return;
        lastSlide = now;
        play(Cue.SLIDE);
    }

    /**
     * Plays the merge effect for one slide.
     *
     * <p>Multi-merges ({@code mergeCount >= 2}) and high-value merges
     * ({@code bestTile >= 256}) use the fuller big-merge cue; everything else
     * uses the crisp single-merge cue.  The playback rate rises with the level
     * of the resulting star core ({@code bestTile} is the merged tile value, so
     * 4 -> 0.85x and 4096 -> 1.36x before combo) and gets a small lift per
     * combo step, clamped to 0.85x-1.65x.  Combo milestones are deliberately
     * not layered here: the game calls {@link #play(Cue)} with
     * {@link Cue#COMBO} separately when it wants the milestone, and the channel's
     * priority replaces the merge cue with the milestone instead of stacking.</p>
     */
    void playMerge(int combo, int bestTile, int mergeCount) {
        Cue cue = (mergeCount >= 2 || bestTile >= 256) ? Cue.BIG_MERGE : Cue.MERGE;
        play(cue, mergeRate(combo, bestTile));
    }

    /** Releases the effects pool and the music player; safe to call twice. */
    void close() {
        opened = false;
        ducked = false;
        lastSlide = -SLIDE_INTERVAL_MS;
        stopActive();
        if (pool != null) {
            try {
                pool.release();
            } catch (RuntimeException ignored) {
                // Already released by the system.
            }
            pool = null;
        }
        for (int i = 0; i < ids.length; i++) {
            ids[i] = 0;
        }
        releaseMusic();
    }

    private void play(Cue cue, float rate) {
        if (pool == null || cue == null) return;
        int id = ids[cue.ordinal()];
        if (id == 0) return;
        long now = SystemClock.uptimeMillis();
        if (activeStream != 0 && now - activeStartMs <= SAME_ACTION_WINDOW_MS
                && now < activeUntilMs && cue.priority < activePriority) {
            // A higher-priority cue from the same action/event cluster (target,
            // game over, nova) is still sounding; drop this lower-priority layer.
            return;
        }
        stopActive();
        float safeRate = clampRate(rate);
        try {
            int stream = pool.play(id, cue.gain, cue.gain, 1, 0, safeRate);
            if (stream != 0) {
                activeStream = stream;
                activePriority = cue.priority;
                activeStartMs = now;
                activeUntilMs = now + Math.round(cue.durationMs / safeRate) + DURATION_MARGIN_MS;
            }
        } catch (RuntimeException ignored) {
            // A released SoundPool must never take the game down.
        }
    }

    /** Stops the single active effect and clears its priority window. */
    private void stopActive() {
        int stream = activeStream;
        activeStream = 0;
        activePriority = 0;
        activeStartMs = 0L;
        activeUntilMs = 0L;
        if (pool == null || stream == 0) return;
        try {
            pool.stop(stream);
        } catch (RuntimeException ignored) {
            // Already released or stopped; the next play starts a fresh stream.
        }
    }

    private void resetChannel() {
        activeStream = 0;
        activePriority = 0;
        activeStartMs = 0L;
        activeUntilMs = 0L;
    }

    private void releaseMusic() {
        MediaPlayer player = music;
        music = null;
        if (player == null) return;
        try {
            player.stop();
        } catch (RuntimeException ignored) {
            // Not started, already stopped or already released.
        }
        try {
            player.release();
        } catch (RuntimeException ignored) {
            // Already released by the system.
        }
    }

    /** Maps a merged tile value to its power-of-two level (2 -> 1, 4 -> 2, ...). */
    private static int tileLevel(int tile) {
        if (tile <= 2) return 1;
        return 31 - Integer.numberOfLeadingZeros(tile);
    }

    /**
     * Rate for a merge: 0.85x at tile 4 / combo 1, 1.36x at tile 4096,
     * multiplied by up to +21% for combo 7+, so the maximum is 1.6456x.
     */
    private static float mergeRate(int combo, int bestTile) {
        int level = tileLevel(bestTile);
        int tileSteps = Math.max(0, Math.min(level - 2, MAX_TILE_STEPS));
        float tileRate = MIN_RATE + TILE_RATE_STEP * tileSteps;
        int comboSteps = Math.max(0, Math.min(combo - 1, MAX_COMBO_STEPS));
        float comboRate = 1f + COMBO_RATE_STEP * comboSteps;
        return clampRate(tileRate * comboRate);
    }

    private static float clampRate(float rate) {
        if (Float.isNaN(rate)) return 1f;
        return Math.max(MIN_RATE, Math.min(MAX_RATE, rate));
    }
}
