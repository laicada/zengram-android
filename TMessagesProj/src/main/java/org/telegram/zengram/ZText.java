package org.telegram.zengram;

import org.telegram.messenger.LocaleController;

/** Texts of Zengram's own screens: Russian for Russian-speaking interfaces, English for the rest. */
public final class ZText {

    private ZText() {}

    public static String get(String english, String russian) {
        return isRussian() ? russian : english;
    }

    private static boolean isRussian() {
        try {
            String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
            return "ru".equals(language) || "uk".equals(language) || "be".equals(language);
        } catch (Throwable e) {
            return "ru".equals(java.util.Locale.getDefault().getLanguage());
        }
    }
}
