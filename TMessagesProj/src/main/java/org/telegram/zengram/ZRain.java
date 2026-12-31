package org.telegram.zengram;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;

/** The rain theme: its switches and the weather of a chat, the same as in Zengram for desktop. */
public final class ZRain {

    // Everything is on until it is switched off.
    public static final String HITS = "rain_hits";
    public static final String BOLT = "rain_bolt";
    public static final String GUST = "rain_gust";
    public static final String CALM = "rain_calm";
    public static final String VOICE = "rain_voice";
    public static final String TYPING = "rain_typing";
    private static final String OFF = "_off";

    private static final String STRENGTH = "rain_strength";
    private static final String CHANCE = "rain_bolt_chance";
    private static final float[] STRENGTHS = {-1f, 0.25f, 0.55f, 0.95f};
    private static final int USUAL_CHANCE = 40;

    private ZRain() {}

    public static boolean isTheme() {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        return theme != null && ZThemes.RAIN.equals(theme.name);
    }

    /**
     * Who chooses this theme wants the rain, so the switch "animated backgrounds" doesn't matter: Telegram turns it off
     * by itself on every phone but the fastest ones. Only power saving at a low battery stops the rain.
     */
    public static boolean falls() {
        return isTheme() && !LiteMode.isPowerSaverApplied();
    }

    public static boolean on(String effect) {
        return !ZSettings.is(effect + OFF);
    }

    public static void toggle(String effect) {
        ZSettings.set(effect + OFF, on(effect));
    }

    /** 0: every chat has its own rain, 1-3: from a light one to a downpour. */
    public static int strengthIndex() {
        return Math.max(0, Math.min(STRENGTHS.length - 1, ZSettings.preferences().getInt(STRENGTH, 0)));
    }

    public static void setStrengthIndex(int index) {
        ZSettings.preferences().edit().putInt(STRENGTH, index).apply();
    }

    static float ownStrength() {
        return STRENGTHS[strengthIndex()];
    }

    /** In percent. */
    public static int boltChance() {
        return ZSettings.preferences().getInt(CHANCE, USUAL_CHANCE);
    }

    public static void setBoltChance(int percent) {
        ZSettings.preferences().edit().putInt(CHANCE, percent).apply();
    }

    static final class Weather {
        float slant, density, length, speed, base, range, phase;

        float strengthAt(double seconds) {
            final double wave = 0.65 * Math.sin(seconds / 80. + phase) + 0.35 * Math.sin(seconds / 33. + phase * 2.3);
            return (float) Math.max(0.04, Math.min(1., base + range * wave));
        }
    }

    /** Both people of a private chat see the same rain, on a phone and on a computer. */
    static Weather weather(int account, long dialogId, boolean channel) {
        final int seed;
        if (DialogObject.isUserDialog(dialogId)) {
            final long own = UserConfig.getInstance(account).getClientUserId();
            seed = mix(Math.min(own, dialogId), Math.max(own, dialogId));
        } else if (dialogId < 0) {
            seed = mix((channel ? 2L : 1L) << 48 | -dialogId, 0);
        } else {
            seed = mix(dialogId, 1);
        }
        final Weather result = new Weather();
        result.slant = value(seed, 1, -0.3f, 0.34f);
        result.density = value(seed, 2, 0.6f, 1.25f);
        result.length = value(seed, 3, 0.6f, 1.6f);
        result.speed = value(seed, 4, 0.75f, 1.25f);
        result.base = value(seed, 5, 0.3f, 0.65f);
        result.range = value(seed, 6, 0.25f, 0.45f);
        result.phase = value(seed, 7, 0f, (float) (2 * Math.PI));
        return result;
    }

    private static int mix(long a, long b) {
        long value = a * 0x9E3779B97F4A7C15L + b;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        return (int) ((value ^ (value >>> 31)) >>> 16);
    }

    private static float value(int seed, int salt, float from, float till) {
        int value = seed * 0x9E3779B1 + salt * 0x85EBCA77;
        value = (value ^ (value >>> 15)) * 0x2C1B3C6D;
        value = (value ^ (value >>> 12)) * 0x297A2D39;
        return (float) (from + (till - from) * (((value ^ (value >>> 15)) & 0xffffffffL) / 4294967296.));
    }
}
