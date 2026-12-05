package tv.gamelobby.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/** The engine Activity lives in its own process. The lobby owns the launch and return focus. */
final class RobotGame implements GameSession {
    static final int REQUEST = 301;
    private final Activity activity;
    private final TextView message;
    private final boolean supported;
    private boolean launched;

    RobotGame(TvUi ui, Bundle state) {
        activity = (Activity) ui.context;
        ActivityManager manager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        supported = manager.getDeviceConfigurationInfo().reqGlEsVersion >= 0x30000;
        message = ui.text(activity.getText(supported ? R.string.robot_loading : R.string.robot_gl_required),
                23, TvUi.TEXT, true);
        message.setGravity(Gravity.CENTER);
        message.setFocusable(true);
        launched = state != null && state.getBoolean("launched");
    }

    public View view() { return message; }

    public void resume() {
        message.requestFocus();
        if (supported && !launched) {
            launched = true;
            activity.startActivityForResult(new Intent(activity, RobotActivity.class), REQUEST);
        }
    }

    public void pause() {}

    public Bundle saveState() {
        Bundle state = new Bundle();
        state.putBoolean("launched", launched);
        return state;
    }
}
