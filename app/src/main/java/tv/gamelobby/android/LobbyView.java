package tv.gamelobby.android;

import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class LobbyView {
    enum Focus { PLAY, GAME, DEVICES }

    interface Listener {
        void select(GameCatalog.Entry game);
        void play(GameCatalog.Entry game, Focus origin);
        void showDevices();
    }

    private static final int COLUMNS = 3;
    private static final int CARD_HEIGHT_DP = 184;
    private static final int CARD_GAP_DP = 12;
    private static final int DETAILS_WIDTH_DP = 312;

    private final TvUi ui;
    private final Listener listener;
    private final List<GameCatalog.Entry> games;
    private final LinearLayout layout;
    private final ImageView preview;
    private final TextView title;
    private final TextView description;
    private final Button devices;
    private final Button play;
    private final List<View> tiles = new ArrayList<>();
    private GameCatalog.Entry selected;

    LobbyView(TvUi ui, GameCatalog.Entry selected, GameUsage usage, Listener listener) {
        this.ui = ui;
        this.listener = listener;
        this.selected = selected;
        this.games = usage.orderedGames();
        if (this.selected == null) {
            this.selected = games.get(0);
        }
        layout = ui.column();
        ui.inset(layout, 28, 17);
        layout.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff172340, 0xff101a2e, 0xff0b1324}));

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        layout.addView(header, new LinearLayout.LayoutParams(-1, ui.dp(48)));
        ImageView logo = new ImageView(ui.context);
        logo.setImageResource(R.drawable.app_icon);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(logo, new LinearLayout.LayoutParams(ui.dp(43), ui.dp(43)));

        TextView brand = ui.text(text(R.string.app_name), 25, TvUi.TEXT, true);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(-2, -2);
        brandParams.setMarginStart(ui.dp(9));
        header.addView(brand, brandParams);

        TextView tagline = ui.text(text(R.string.lobby_tagline), 13, TvUi.MUTED, false);
        tagline.setMaxLines(1);
        tagline.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams taglineParams = new LinearLayout.LayoutParams(-2, -2);
        taglineParams.setMarginStart(ui.dp(13));
        header.addView(tagline, taglineParams);

        header.addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
        devices = ui.button(R.string.device_tools, 15, false, listener::showDevices);
        header.addView(devices, new LinearLayout.LayoutParams(ui.dp(145), ui.dp(37)));

        LinearLayout body = ui.row();
        body.setBaselineAligned(false);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, 0, 1);
        bodyParams.topMargin = ui.dp(12);
        bodyParams.bottomMargin = ui.dp(6);
        layout.addView(body, bodyParams);

        LinearLayout left = ui.column();
        body.addView(left, new LinearLayout.LayoutParams(0, -1, 1));

        LinearLayout section = ui.row();
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setMinimumHeight(ui.dp(28));
        left.addView(section, new LinearLayout.LayoutParams(-1, -2));
        TextView heading = ui.text(text(R.string.all_games), 20, TvUi.TEXT, true);
        section.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        String countLabel = ui.context.getString(R.string.lobby_game_count, games.size());
        if ((games.size() + COLUMNS - 1) / COLUMNS > 2) {
            countLabel += " · " + text(R.string.lobby_scroll_hint);
        }
        section.addView(ui.text(countLabel, 13, TvUi.MUTED, false),
                new LinearLayout.LayoutParams(-2, -2));

        ScrollView shelf = new ScrollView(ui.context);
        shelf.setVerticalScrollBarEnabled(false);
        shelf.setFocusable(false);
        shelf.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        shelf.setClipToPadding(false);
        LinearLayout.LayoutParams shelfParams = new LinearLayout.LayoutParams(-1, 0, 1);
        shelfParams.topMargin = ui.dp(8);
        left.addView(shelf, shelfParams);
        LinearLayout grid = ui.column();
        grid.setClipChildren(false);
        shelf.addView(grid, new ScrollView.LayoutParams(-1, -2));
        buildGrid(grid);

        LinearLayout details = ui.column();
        details.setBackground(ui.rounded(TvUi.PANEL, 22, TvUi.BORDER));
        ui.inset(details, 16, 16);
        LinearLayout.LayoutParams detailsParams =
                new LinearLayout.LayoutParams(ui.dp(DETAILS_WIDTH_DP), -1);
        detailsParams.setMarginStart(ui.dp(16));
        body.addView(details, detailsParams);

        FrameLayout art = new FrameLayout(ui.context);
        art.setBackground(ui.rounded(0xff0b1528, 16, 0));
        art.setClipToOutline(true);
        details.addView(art, new LinearLayout.LayoutParams(-1, ui.dp(180)));
        preview = new ImageView(ui.context);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        art.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        title = ui.text("", 26, TvUi.TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = ui.dp(12);
        details.addView(title, titleParams);

        description = ui.text("", 14, TvUi.MUTED, false);
        description.setMaxLines(3);
        description.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = ui.dp(4);
        details.addView(description, descriptionParams);

        details.addView(new View(ui.context), new LinearLayout.LayoutParams(1, 0, 1));
        play = ui.button(R.string.play_game, 18, true,
                () -> listener.play(this.selected, Focus.PLAY));
        details.addView(play, new LinearLayout.LayoutParams(-1, ui.dp(48)));

        TextView inputHelp = ui.text(text(R.string.lobby_help), 13, TvUi.MUTED, false);
        layout.addView(inputHelp, new LinearLayout.LayoutParams(-1, -2));

        bindFocus();
        select(this.selected);
    }

    View view() {
        return layout;
    }

    void requestFocus(Focus focus) {
        View target;
        switch (focus) {
            case GAME:
                target = selectedTile();
                break;
            case DEVICES:
                target = devices;
                break;
            default:
                target = play;
                break;
        }
        target.requestFocus();
        layout.post(() -> {
            if (target.isAttachedToWindow() && target.hasFocus()) {
                target.requestRectangleOnScreen(
                        new Rect(0, 0, target.getWidth(), target.getHeight()), false);
            }
        });
    }

    Focus focusedArea() {
        if (devices.hasFocus()) {
            return Focus.DEVICES;
        }
        for (View tile : tiles) {
            if (tile.hasFocus()) {
                return Focus.GAME;
            }
        }
        return Focus.PLAY;
    }

    private void buildGrid(LinearLayout grid) {
        int count = games.size();
        int rows = (count + COLUMNS - 1) / COLUMNS;
        for (int row = 0; row < rows; row++) {
            LinearLayout line = ui.row();
            line.setBaselineAligned(false);
            line.setClipChildren(false);
            LinearLayout.LayoutParams lineParams =
                    new LinearLayout.LayoutParams(-1, ui.dp(CARD_HEIGHT_DP));
            if (row < rows - 1) {
                lineParams.bottomMargin = ui.dp(CARD_GAP_DP);
            }
            grid.addView(line, lineParams);
            for (int column = 0; column < COLUMNS; column++) {
                int index = row * COLUMNS + column;
                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0, -1, 1);
                if (column < COLUMNS - 1) {
                    cardParams.setMarginEnd(ui.dp(CARD_GAP_DP));
                }
                if (index < count) {
                    View card = card(games.get(index));
                    tiles.add(card);
                    line.addView(card, cardParams);
                } else {
                    line.addView(new View(ui.context), cardParams);
                }
            }
        }
    }

    private View card(GameCatalog.Entry game) {
        LinearLayout card = new LinearLayout(ui.context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClickable(true);
        card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        card.setBackground(cardBackground());
        ui.inset(card, 7, 7);

        FrameLayout art = new FrameLayout(ui.context);
        art.setBackground(ui.rounded(0xff0b1528, 12, 0));
        art.setClipToOutline(true);
        ImageView image = new ImageView(ui.context);
        image.setImageResource(game.preview);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        art.addView(image, new FrameLayout.LayoutParams(-1, -1));
        card.addView(art, new LinearLayout.LayoutParams(-1, ui.dp(100)));

        String gameTitle = text(game.title);
        TextView name = ui.text(gameTitle, 16, TvUi.TEXT, true);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
        nameParams.topMargin = ui.dp(7);
        card.addView(name, nameParams);

        TextView note = ui.text(text(game.description), 12, TvUi.MUTED, false);
        note.setMaxLines(ui.context.getResources().getConfiguration().fontScale > 1.15f ? 1 : 2);
        note.setEllipsize(TextUtils.TruncateAt.END);
        note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
        noteParams.topMargin = ui.dp(3);
        card.addView(note, noteParams);

        card.setContentDescription(ui.context.getString(R.string.lobby_game_card_description,
                gameTitle, text(game.description)));
        card.setOnClickListener(view -> {
            select(game);
            listener.play(game, Focus.GAME);
        });
        card.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                select(game);
            }
        });
        return card;
    }

    private StateListDrawable cardBackground() {
        int[] focused = {android.R.attr.state_focused};
        int[] selectedState = {android.R.attr.state_selected};
        int[] normal = {};
        GradientDrawable focusedFill = ui.rounded(0xff2d4466, 16, 0);
        focusedFill.setStroke(ui.dp(2), TvUi.GOLD);
        GradientDrawable selectedFill = ui.rounded(TvUi.PANEL, 16, 0);
        selectedFill.setStroke(ui.dp(2), TvUi.MINT);
        StateListDrawable background = new StateListDrawable();
        background.addState(focused, focusedFill);
        background.addState(selectedState, selectedFill);
        background.addState(normal, ui.rounded(TvUi.PANEL, 16, TvUi.BORDER));
        return background;
    }

    private void bindFocus() {
        int count = tiles.size();
        int rows = (count + COLUMNS - 1) / COLUMNS;
        for (int i = 0; i < count; i++) {
            View tile = tiles.get(i);
            int row = i / COLUMNS;
            int column = i % COLUMNS;
            tile.setNextFocusUpId(row > 0 ? tiles.get(i - COLUMNS).getId() : devices.getId());
            int nextRow;
            if (i + COLUMNS < count) {
                nextRow = i + COLUMNS;
            } else if (row + 1 < rows) {
                nextRow = count - 1;
            } else {
                nextRow = i;
            }
            tile.setNextFocusDownId(tiles.get(nextRow).getId());
            tile.setNextFocusLeftId(column > 0 ? tiles.get(i - 1).getId() : tile.getId());
            tile.setNextFocusRightId(column < COLUMNS - 1 && i + 1 < count
                    ? tiles.get(i + 1).getId() : play.getId());
        }
        devices.setNextFocusUpId(devices.getId());
        devices.setNextFocusRightId(devices.getId());
        devices.setNextFocusDownId(play.getId());
        devices.setNextFocusLeftId(selectedTile().getId());
        play.setNextFocusUpId(devices.getId());
        play.setNextFocusDownId(play.getId());
        play.setNextFocusRightId(play.getId());
        play.setNextFocusLeftId(selectedTile().getId());
    }

    private void select(GameCatalog.Entry game) {
        selected = game;
        title.setText(game.title);
        description.setText(game.description);
        preview.setImageResource(game.preview);
        play.setContentDescription(ui.context.getString(R.string.play_game_description, text(game.title)));
        for (int i = 0; i < tiles.size(); i++) {
            tiles.get(i).setSelected(games.get(i) == game);
        }
        play.setNextFocusLeftId(selectedTile().getId());
        devices.setNextFocusLeftId(selectedTile().getId());
        listener.select(game);
    }

    private View selectedTile() {
        return tiles.get(games.indexOf(selected));
    }

    private String text(int id) {
        return ui.context.getString(id);
    }
}
