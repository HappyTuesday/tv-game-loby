package tv.gamelobby.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class TvUi {
    static final int BACKGROUND = 0xff111a2f;
    static final int PANEL = 0xff192741;
    static final int SURFACE = 0xff263b63;
    static final int BORDER = 0xff455675;
    static final int TEXT = 0xfff5f8ff;
    static final int MUTED = 0xffb6c7e4;
    static final int GOLD = 0xffffd463;
    static final int MINT = 0xff61d6c5;

    final Context context;

    TvUi(Context context) {
        this.context = context;
    }

    int dp(int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setBaselineAligned(false);
        return row;
    }

    void inset(View view, int horizontal, int vertical) {
        view.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical));
    }

    TextView text(CharSequence label, int size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setText(label);
        text.setTextColor(color);
        text.setTextSize(size);
        if (bold) {
            text.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return text;
    }

    TextView line(LinearLayout parent, CharSequence label, int size, int color,
            boolean bold, int marginBottom) {
        TextView text = text(label, size, color, bold);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(marginBottom);
        parent.addView(text, params);
        return text;
    }

    Button button(int label, int size, boolean primary, Runnable action) {
        Button button = new Button(context);
        if (label != 0) {
            button.setText(label);
        }
        button.setId(View.generateViewId());
        button.setTextSize(size);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setStateListAnimator(null);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        inset(button, 14, 0);
        styleButton(button, primary ? MINT : SURFACE, primary ? BACKGROUND : TEXT);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    void styleButton(Button button, int fill, int color) {
        int[] focused = {android.R.attr.state_focused};
        int[] normal = {};
        StateListDrawable background = new StateListDrawable();
        background.addState(focused, rounded(GOLD, 12, GOLD));
        background.addState(normal, rounded(fill, 12, fill == MINT ? 0 : BORDER));
        button.setBackground(background);
        button.setTextColor(new ColorStateList(new int[][]{focused, normal},
                new int[]{BACKGROUND, color}));
    }

    FrameLayout options(int title, int firstLabel, Runnable firstAction,
            int secondLabel, Runnable secondAction) {
        FrameLayout page = new FrameLayout(context);
        LinearLayout panel = column();
        panel.setBackground(rounded(TvUi.PANEL, 23, TvUi.BORDER));
        inset(panel, 24, 22);
        page.addView(panel, new FrameLayout.LayoutParams(dp(350), -2, Gravity.CENTER));
        line(panel, context.getText(title), 26, TvUi.TEXT, true, 13);
        Button first = button(firstLabel, 18, true, firstAction);
        first.setId(R.id.first_option);
        Button second = button(secondLabel, 17, false, secondAction);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, dp(45));
        actionParams.bottomMargin = dp(8);
        panel.addView(first, actionParams);
        panel.addView(second, new LinearLayout.LayoutParams(-1, dp(45)));
        first.setNextFocusDownId(second.getId());
        second.setNextFocusUpId(first.getId());
        page.setBackgroundColor(BACKGROUND);
        first.requestFocus();
        return page;
    }

    GradientDrawable rounded(int fill, int radius, int border) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (border != 0) {
            background.setStroke(dp(1), border);
        }
        return background;
    }
}
