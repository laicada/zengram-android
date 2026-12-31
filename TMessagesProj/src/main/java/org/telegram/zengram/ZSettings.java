package org.telegram.zengram;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

/** Settings of Zengram. The switches are common for all accounts, lists of chats are kept for each account. */
public final class ZSettings {

    public static final String GHOST_READ = "ghost_read";
    public static final String GHOST_READ_ON_ACTION = "ghost_read_on_action";
    public static final String GHOST_ONLINE = "ghost_online";
    public static final String GHOST_TYPING = "ghost_typing";
    public static final String GHOST_STORIES = "ghost_stories";
    public static final String KEEP_DELETED = "keep_deleted";
    public static final String KEEP_EDITS = "keep_edits";
    public static final String RUNES = "runes";
    /** Off: a voice message recognized on the phone isn't saved in the chat for everyone, as Telegram does. */
    public static final String SHARE_TRANSCRIPTS = "share_transcripts";

    public static final boolean UPDATES_FROM_GITHUB = true;

    private static volatile SharedPreferences preferences;

    private ZSettings() {}

    public static SharedPreferences preferences() {
        SharedPreferences result = preferences;
        if (result == null) {
            result = preferences = ApplicationLoader.applicationContext.getSharedPreferences("zengram", Context.MODE_PRIVATE);
        }
        return result;
    }

    public static boolean is(String key) {
        return preferences().getBoolean(key, KEEP_DELETED.equals(key) || KEEP_EDITS.equals(key));
    }

    public static void set(String key, boolean value) {
        preferences().edit().putBoolean(key, value).apply();
    }

    /** Accounts change places, so their own values are kept by the user, not by the number of the account. */
    public static String accountKey(int account, String name) {
        return name + "_" + UserConfig.getInstance(account).getClientUserId();
    }
}
