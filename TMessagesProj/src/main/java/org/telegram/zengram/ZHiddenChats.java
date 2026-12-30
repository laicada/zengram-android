package org.telegram.zengram;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tlgen.TLGen_Dialog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Chats hidden from the list, only on this phone. Nothing is deleted or archived. A private chat returns with any new
 * message, a group with a mention, a reply or an own message, a channel only by hand.
 */
public final class ZHiddenChats {

    private static final class State {
        final int date;
        final int mentions;

        State(int date, int mentions) {
            this.date = date;
            this.mentions = mentions;
        }
    }

    private static final HashMap<String, LinkedHashMap<Long, State>> cache = new HashMap<>();

    private ZHiddenChats() {}

    /** "dialog date mentions" in each line. */
    private static LinkedHashMap<Long, State> chats(int account) {
        final String key = ZSettings.accountKey(account, "hidden_chats");
        LinkedHashMap<Long, State> result = cache.get(key);
        if (result == null) {
            result = new LinkedHashMap<>();
            for (String line : ZSettings.preferences().getString(key, "").split("\n")) {
                final String[] parts = line.split(" ");
                if (parts.length == 3) {
                    try {
                        result.put(Long.parseLong(parts[0]), new State(Integer.parseInt(parts[1]), Integer.parseInt(parts[2])));
                    } catch (NumberFormatException ignore) {
                    }
                }
            }
            cache.put(key, result);
        }
        return result;
    }

    private static void save(int account) {
        final StringBuilder text = new StringBuilder();
        for (Map.Entry<Long, State> chat : chats(account).entrySet()) {
            text.append(chat.getKey()).append(' ').append(chat.getValue().date).append(' ').append(chat.getValue().mentions).append('\n');
        }
        ZSettings.preferences().edit().putString(ZSettings.accountKey(account, "hidden_chats"), text.toString()).apply();
    }

    public static synchronized void hide(int account, long dialogId) {
        final TLGen_Dialog dialog = MessagesController.getInstance(account).dialogs_dict.get(dialogId);
        if (dialog == null) {
            return;
        }
        chats(account).put(dialogId, new State(dialog.last_message_date, dialog.unread_mentions_count));
        save(account);
        reload(account);
    }

    public static synchronized void show(int account, long dialogId) {
        if (chats(account).remove(dialogId) != null) {
            save(account);
            reload(account);
        }
    }

    public static synchronized ArrayList<Long> list(int account) {
        return new ArrayList<>(chats(account).keySet());
    }

    /** Called for every chat when the lists are built. */
    public static synchronized boolean isHidden(int account, TLGen_Dialog dialog) {
        final LinkedHashMap<Long, State> chats = chats(account);
        final State state = chats.isEmpty() ? null : chats.get(dialog.id);
        if (state == null) {
            return false;
        }
        final boolean single = DialogObject.isUserDialog(dialog.id) || DialogObject.isEncryptedDialog(dialog.id);
        final boolean returns = single
                ? dialog.last_message_date > state.date
                : dialog.unread_mentions_count > state.mentions;
        if (returns) {
            chats.remove(dialog.id);
            save(account);
        } else if (!single && dialog.unread_mentions_count < state.mentions) {
            chats.put(dialog.id, new State(state.date, dialog.unread_mentions_count));
            save(account);
        }
        return !returns;
    }

    /** New messages came or were sent while the app works. */
    public static synchronized void received(int account, long dialogId, ArrayList<MessageObject> messages) {
        if (!chats(account).containsKey(dialogId)) {
            return;
        }
        for (MessageObject message : messages) {
            if (message.isOut() || message.messageOwner != null && message.messageOwner.mentioned) {
                chats(account).remove(dialogId);
                save(account);
                return;
            }
        }
    }

    private static void reload(int account) {
        AndroidUtilities.runOnUIThread(() -> {
            MessagesController.getInstance(account).sortDialogs(null);
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload);
        });
    }
}
