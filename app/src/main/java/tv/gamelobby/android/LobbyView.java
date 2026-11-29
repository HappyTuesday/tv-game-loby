package tv.gamelobby.android;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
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

    private final TvUi ui;
    private final Listener listener;
    private final LinearLayout layout;
    private final ImageView preview;
    private final TextView title;
    private final TextView description;
    private final Button devices;
    private final Button play;
    private final List<Button> tiles = new ArrayList<>();
    private GameCatalog.Entry selected;

    LobbyView(TvUi ui, GameCatalog.Entry selected, Listener listener) {
        this.ui = ui;
        this.listener = listener;
        this.selected = selected;
        layout = ui.column();
        ui.inset(layout, 31, 17);

        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        layout.addView(header, new LinearLayout.LayoutParams(-1, ui.dp(48)));
        ImageView logo = new ImageView(ui.context);
        logo.setImageResource(R.drawable.app_icon);
        header.addView(logo, new LinearLayout.LayoutParams(ui.dp(43), ui.dp(43)));

        TextView brand = ui.text(text(R.string.app_name), 25, TvUi.TEXT, true);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0, -2, 1);
        brandParams.setMarginStart(ui.dp(8));
        header.addView(brand, brandParams);
        devices = ui.button(R.string.device_tools, 15, false, listener::showDevices);
        header.addView(devices, new LinearLayout.LayoutParams(ui.dp(145), ui.dp(37)));

        LinearLayout hero = ui.row();
        hero.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable heroBackground = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff263656, 0xff192a45, 0xff21444e});
        heroBackground.setCornerRadius(ui.dp(23));
        heroBackground.setStroke(ui.dp(1), 0xff405375);
        hero.setBackground(heroBackground);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, 0, 1);
        heroParams.topMargin = ui.dp(12);
        heroParams.bottomMargin = ui.dp(16);
        layout.addView(hero, heroParams);

        LinearLayout copy = ui.column();
        copy.setGravity(Gravity.CENTER_VERTICAL);
        ui.inset(copy, 24, 13);
        hero.addView(copy, new LinearLayout.LayoutParams(0, -1, 5));
        title = ui.line(copy, "", 37, TvUi.TEXT, true, 4);
        description = ui.line(copy, "", 17, TvUi.MUTED, false, 15);

        play = ui.button(R.string.play_game, 19, true, () -> listener.play(this.selected, Focus.PLAY));
        copy.addView(play, new LinearLayout.LayoutParams(ui.dp(140), ui.dp(47)));

        FrameLayout art = new FrameLayout(ui.context);
        hero.addView(art, new LinearLayout.LayoutParams(0, -1, 6));
        preview = new ImageView(ui.context);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.inset(preview, 12, 3);
        art.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        ui.line(layout, text(R.string.all_games), 21, TvUi.TEXT, true, 7);
        HorizontalScrollView shelf = new HorizontalScrollView(ui.context);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setFocusable(false);
        shelf.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        layout.addView(shelf, new LinearLayout.LayoutParams(-1, ui.dp(58)));
        LinearLayout games = ui.row();
        shelf.addView(games, new FrameLayout.LayoutParams(-2, -1));
        for (GameCatalog.Entry game : GameCatalog.GAMES) {
            Button tile = ui.button(game.title, 18, false, () -> {
                select(game);
                listener.play(game, Focus.GAME);
            });
            LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(ui.dp(182), -1);
            tileParams.setMarginEnd(ui.dp(10));
            games.addView(tile, tileParams);
            tiles.add(tile);
            tile.setOnFocusChangeListener((view, focused) -> {
                if (focused) {
                    select(game);
                }
            });
        }
        for (int i = 0; i < tiles.size(); i++) {
            Button tile = tiles.get(i);
            tile.setNextFocusUpId(play.getId());
            tile.setNextFocusDownId(tile.getId());
            tile.setNextFocusLeftId(tiles.get(Math.max(0, i - 1)).getId());
            tile.setNextFocusRightId(tiles.get(Math.min(tiles.size() - 1, i + 1)).getId());
        }
        play.setNextFocusUpId(devices.getId());
        play.setNextFocusLeftId(play.getId());
        play.setNextFocusRightId(play.getId());
        devices.setNextFocusDownId(play.getId());

        TextView inputHelp = ui.text(text(R.string.lobby_help), 13, TvUi.MUTED, false);
        LinearLayout.LayoutParams helpParams = new LinearLayout.LayoutParams(-1, -2);
        helpParams.topMargin = ui.dp(8);
        layout.addView(inputHelp, helpParams);
        select(selected);
    }

    View view() {
        return layout;
    }

    void requestFocus(Focus focus) {
        switch (focus) {
            case GAME:
                selectedTile().requestFocus();
                break;
            case DEVICES:
                devices.requestFocus();
                break;
            case PLAY:
                play.requestFocus();
                break;
        }
    }

    Focus focusedArea() {
        if (devices.hasFocus()) {
            return Focus.DEVICES;
        }
        for (Button tile : tiles) {
            if (tile.hasFocus()) {
                return Focus.GAME;
            }
        }
        return Focus.PLAY;
    }

    private void select(GameCatalog.Entry game) {
        selected = game;
        title.setText(game.title);
        description.setText(game.description);
        preview.setImageResource(game.preview);
        play.setContentDescription(ui.context.getString(R.string.play_game_description, text(game.title)));
        play.setNextFocusDownId(selectedTile().getId());
        listener.select(game);
    }

    private Button selectedTile() {
        return tiles.get(GameCatalog.GAMES.indexOf(selected));
    }

    private String text(int id) {
        return ui.context.getString(id);
    }
}
