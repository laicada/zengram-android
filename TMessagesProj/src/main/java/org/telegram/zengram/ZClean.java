package org.telegram.zengram;

import android.content.SharedPreferences;

/** «Чистый Telegram»: what is hidden from the interface. Everything is shown until it is switched off. Asked while things draw, so the values are kept here. */
public final class ZClean {

    public static final String STORIES = "clean_stories";
    public static final String REACTIONS = "clean_reactions";
    public static final String ADS = "clean_ads";
    public static final String OFFERS = "clean_offers";
    public static final String SIMILAR = "clean_similar";
    public static final String HINTS = "clean_hints";
    public static final String NEWS = "clean_news";
    public static final String AI = "clean_ai";

    public static final String[] ALL = {STORIES, REACTIONS, ADS, OFFERS, SIMILAR, HINTS, NEWS, AI};

    private static volatile int hidden = -1;

    private ZClean() {}

    public static boolean stories() { return is(0); }
    public static boolean reactions() { return is(1); }
    public static boolean ads() { return is(2); }
    public static boolean offers() { return is(3); }
    public static boolean similar() { return is(4); }
    public static boolean hints() { return is(5); }
    public static boolean news() { return is(6); }
    public static boolean ai() { return is(7); }

    private static boolean is(int index) {
        int value = hidden;
        if (value < 0) {
            value = 0;
            final SharedPreferences preferences = ZSettings.preferences();
            for (int i = 0; i < ALL.length; i++) {
                if (preferences.getBoolean(ALL[i], false)) {
                    value |= 1 << i;
                }
            }
            hidden = value;
        }
        return (value & 1 << index) != 0;
    }

    public static int count() {
        is(0);
        return Integer.bitCount(hidden);
    }

    public static void set(String key, boolean hide) {
        ZSettings.set(key, hide);
        hidden = -1;
    }
}
