package tv.gamelobby.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

final class MazeSounds {
    enum Cue {
        STEP(R.raw.maze_step), GLIDE(R.raw.maze_glide), BUMP(R.raw.maze_bump), DOCK(R.raw.maze_dock);
        final int resource;
        Cue(int resource) { this.resource = resource; }
    }

    private final int[] ids = new int[Cue.values().length];
    private SoundPool pool;

    void open(Context context) {
        if (pool != null) return;
        AudioAttributes audio = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        pool = new SoundPool.Builder().setAudioAttributes(audio).setMaxStreams(3).build();
        for (Cue cue : Cue.values()) ids[cue.ordinal()] = pool.load(context, cue.resource, 1);
    }

    void play(Cue cue) {
        if (pool != null) pool.play(ids[cue.ordinal()], .56f, .56f, 1, 0, 1);
    }

    void close() {
        if (pool != null) {
            pool.release();
            pool = null;
        }
    }
}
