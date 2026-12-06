package tv.gamelobby.android;

import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

interface GameSession {
    View view();

    // Called with the game attached and the activity in the foreground.
    void resume();

    // Called before detaching the game or when the activity leaves the foreground.
    void pause();

    Bundle saveState();

    default boolean onMotionEvent(MotionEvent event) {
        return false;
    }

    // Real-time games may handle D-pad and confirm events before default focus navigation.
    default boolean onKeyEvent(KeyEvent event) {
        return false;
    }
}
