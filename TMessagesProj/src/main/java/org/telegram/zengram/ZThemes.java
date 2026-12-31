package org.telegram.zengram;

import android.app.Activity;
import android.view.View;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.EmojiThemes;
import org.telegram.ui.ActionBar.Theme;

/** Zengram's own themes: the black one, which a new install starts with, ZEN and the rain. Colors: tools/zengram_themes.py. */
public final class ZThemes {

    public static final String BLACK = "Zengram Black";
    public static final String ZEN = "ZEN";
    public static final String OBSIDIAN = "ZEN Obsidian";
    public static final String DEPTH = "ZEN Depth";
    public static final String RAIN = "Zengram Rain";

    public static final String[] NAMES = {BLACK, ZEN, OBSIDIAN, DEPTH, RAIN};

    private ZThemes() {}

    public static boolean isZengram(String name) {
        return BLACK.equals(name) || ZEN.equals(name) || OBSIDIAN.equals(name) || DEPTH.equals(name) || RAIN.equals(name);
    }

    public static String title(String name) {
        switch (name) {
            case BLACK: return ZText.get("Black", "Чёрная");
            case OBSIDIAN: return ZText.get("ZEN: Obsidian", "ZEN: Обсидиан");
            case DEPTH: return ZText.get("ZEN: Depth", "ZEN: Глубина");
            case RAIN: return ZText.get("Rain", "Дождь");
            default: return "ZEN";
        }
    }

    public static boolean isCurrent(String name) {
        final Theme.ThemeInfo current = Theme.getCurrentTheme();
        return current != null && name.equals(current.name);
    }

    /** One of the ZEN themes is on the screen now, the automatic night one included. */
    public static boolean isZenActive() {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        return theme != null && (ZEN.equals(theme.name) || OBSIDIAN.equals(theme.name) || DEPTH.equals(theme.name));
    }

    public static void select(BaseFragment fragment, String name, View from) {
        final Theme.ThemeInfo info = Theme.getTheme(name);
        if (info == null || isCurrent(name)) {
            return;
        }
        ApplicationLoader.applicationContext.getSharedPreferences("themeconfig", Activity.MODE_PRIVATE)
                .edit().putString("lastDarkTheme", info.getKey()).commit();
        Theme.switchThemeWithReveal(info, false, -1, from);
        EmojiThemes.saveCustomTheme(info, info.currentAccentId);
        Theme.turnOffAutoNight(fragment);
    }
}
