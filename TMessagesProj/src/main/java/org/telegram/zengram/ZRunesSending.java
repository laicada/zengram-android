package org.telegram.zengram;

import android.text.TextUtils;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/** Turns texts into runes before a message appears in the chat, long ones become several messages. */
public final class ZRunesSending {

    private ZRunesSending() {}

    public static boolean locked(int account, SendMessagesHelper.SendMessageParams params) {
        return params != null
                && params.retryMessageObject == null
                && params.quick_reply_shortcut == null
                && params.quick_reply_shortcut_id == 0
                && (params.sendMessageChatArguments == null
                    || params.sendMessageChatArguments.quickReplyShortcut == null
                    && params.sendMessageChatArguments.quickReplyShortcutId == 0
                    && params.sendMessageChatArguments.welcomeMessageChatId == 0)
                && ZRunes.isLocked(account, params.peer);
    }

    public static void send(int account, SendMessagesHelper.SendMessageParams params, Utilities.Callback<SendMessagesHelper.SendMessageParams> send) {
        if (params.richMessage != null) {
            toast(ZText.get(
                    "This message can't be written in runes. Open the lock to send it.",
                    "Такое сообщение рунами не записать. Откройте замок, чтобы отправить его."));
            return;
        }
        params.replyQuote = null;
        if (ZRunes.needsRunes(params.caption)) {
            final int limit = ZRunes.maxCaption(account);
            final String runes = ZRunes.encode(account, params.peer, params.caption, params.entities, limit);
            final String caption = params.caption;
            final ArrayList<TLRPC.MessageEntity> entities = params.entities;
            params.entities = null;
            if (runes != null && runes.length() <= limit) {
                params.caption = runes;
                send.run(params);
            } else {
                // the caption goes after the file as a message of its own
                params.caption = null;
                send.run(params);
                final SendMessagesHelper.SendMessageParams text = SendMessagesHelper.SendMessageParams.of(caption, params.peer);
                text.entities = entities;
                text.notify = params.notify;
                text.scheduleDate = params.scheduleDate;
                text.replyToTopMsg = params.replyToTopMsg;
                text.monoForumPeer = params.monoForumPeer;
                sendText(account, text, send);
            }
        } else if (ZRunes.needsRunes(params.message)) {
            sendText(account, params, send);
        } else {
            send.run(params);
        }
    }

    private static void sendText(int account, SendMessagesHelper.SendMessageParams params, Utilities.Callback<SendMessagesHelper.SendMessageParams> send) {
        final int limit = ZRunes.maxText(account);
        final ArrayList<TLRPC.MessageEntity> entities = params.entities;
        final ArrayList<String> parts = new ArrayList<>();
        for (int from = 0; from < params.message.length(); ) {
            final String rest = params.message.substring(from);
            final int length = ZRunes.partLength(account, params.peer, rest, ZRunes.slice(entities, from, params.message.length()), limit);
            final String part = rest.substring(0, length);
            if (!TextUtils.isEmpty(part.trim())) {
                final String runes = ZRunes.encode(account, params.peer, part, ZRunes.slice(entities, from, from + length), limit);
                if (runes == null || runes.length() > limit) {
                    toast(ZText.get("This text can't be written in runes.", "Этот текст рунами не записать."));
                    return;
                }
                parts.add(runes);
            }
            from += length;
        }
        params.entities = null;
        params.searchLinks = false;
        params.webPage = null;
        params.mediaWebPage = null;
        for (String part : parts) {
            params.message = part;
            send.run(params);
            params.effect_id = 0;
        }
    }

    private static void toast(String text) {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_LONG).show());
    }
}
