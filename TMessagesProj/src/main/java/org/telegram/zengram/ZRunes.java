package org.telegram.zengram;

import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Base64;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Chat;
import org.telegram.tlgen.TLGen_InputPeer;
import org.telegram.tlgen.TLGen_InputReplyTo;
import org.telegram.tlgen.TLGen_InputSingleMedia;
import org.telegram.tlgen.TLGen_User;
import org.telegram.tlgen.TLMethod_messages_editMessage;
import org.telegram.tlgen.TLMethod_messages_saveDraft;
import org.telegram.tlgen.TLMethod_messages_sendMultiMedia;
import org.telegram.zengram.runes.RunesCodec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Messages written as runes, the same as in Zengram for desktop. {@code messageOwner.message} always stays in runes, so
 * nothing that goes to the server can take the text from it; what is shown comes from {@link #text}. Texts are turned
 * into runes when they are sent, and {@link #prepare} checks every request once more.
 */
public final class ZRunes {

    private static final int MAX_WORDS = 5;
    private static final int MIN_PART = 256;
    private static final int MAX_LINK = 2048;
    private static final int MAX_LANGUAGE = 64;

    private static final String LOCKED = "runes_on";
    private static final String KEYS = "runes_keys";

    /** Messages of ours that were read as runes: they must stay runes after an edit, even with the lock open. */
    private static final Set<String> found = Collections.synchronizedSet(new HashSet<>());

    private static volatile int keysVersion;

    private ZRunes() {}

    // The lock and the secret word

    public static boolean available(int account, long dialogId) {
        if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId) || UserObject.isService(dialogId) || UserObject.isReplyUser(dialogId) || dialogId == UserObject.VERIFY) {
            return false;
        }
        if (dialogId > 0) {
            final TLGen_User user = MessagesController.getInstance(account).getUser(dialogId);
            return user != null && !UserObject.isBot(user);
        }
        final TLGen_Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
        return !ChatObject.isMonoForum(chat);
    }

    public static boolean isLocked(int account, long dialogId) {
        return ZSettings.is(ZSettings.RUNES)
                && ZSettings.preferences().getBoolean(ZSettings.accountKey(account, LOCKED) + "_" + dialogId, false)
                && available(account, dialogId);
    }

    public static void setLocked(int account, long dialogId, boolean locked) {
        final String key = ZSettings.accountKey(account, LOCKED) + "_" + dialogId;
        final SharedPreferences.Editor editor = ZSettings.preferences().edit();
        if (locked) {
            editor.putBoolean(key, true);
        } else {
            editor.remove(key);
        }
        editor.apply();
    }

    private static String keysName(int account, long dialogId) {
        return ZSettings.accountKey(account, KEYS) + "_" + dialogId;
    }

    private static ArrayList<byte[]> parseKeys(String value) {
        final ArrayList<byte[]> result = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isEmpty()) {
                try {
                    result.add(Base64.decode(part, Base64.NO_WRAP));
                } catch (IllegalArgumentException ignore) {
                }
            }
        }
        return result;
    }

    /** The newest first. */
    private static ArrayList<byte[]> chatKeys(int account, long dialogId) {
        final SharedPreferences preferences = ZSettings.preferences();
        final ArrayList<byte[]> result = parseKeys(preferences.getString(keysName(account, dialogId), ""));
        if (result.isEmpty() && dialogId < 0) {
            // the group became a supergroup, the word is still the same
            final org.telegram.tlgen.TLGen_ChatFull full = MessagesController.getInstance(account).getChatFull(-dialogId);
            if (full != null && full.migrated_from_chat_id != 0) {
                return parseKeys(preferences.getString(keysName(account, -full.migrated_from_chat_id), ""));
            }
        }
        return result;
    }

    /** This chat first, then the others: a message could be forwarded here. */
    private static ArrayList<byte[]> keysForReading(int account, long dialogId) {
        final ArrayList<byte[]> result = chatKeys(account, dialogId);
        final String prefix = ZSettings.accountKey(account, KEYS) + "_";
        for (Map.Entry<String, ?> entry : ZSettings.preferences().getAll().entrySet()) {
            if (entry.getKey().startsWith(prefix) && entry.getValue() instanceof String) {
                result.addAll(parseKeys((String) entry.getValue()));
            }
        }
        return result;
    }

    public static boolean hasWord(int account, long dialogId) {
        return !chatKeys(account, dialogId).isEmpty();
    }

    /** Takes noticeable time. False for an empty word. Only the key is stored, not the word. */
    public static boolean setWord(int account, long dialogId, String word) {
        final byte[] key = RunesCodec.keyFromWord(word, salt(account, dialogId));
        if (key == null) {
            return false;
        }
        final ArrayList<byte[]> keys = chatKeys(account, dialogId);
        for (int i = keys.size() - 1; i >= 0; i--) {
            if (Arrays.equals(keys.get(i), key)) {
                keys.remove(i);
            }
        }
        keys.add(0, key);
        final StringBuilder value = new StringBuilder();
        for (int i = 0; i < Math.min(keys.size(), MAX_WORDS); i++) {
            value.append(i == 0 ? "" : ",").append(Base64.encodeToString(keys.get(i), Base64.NO_WRAP));
        }
        ZSettings.preferences().edit().putString(keysName(account, dialogId), value.toString()).apply();
        keysVersion++;
        return true;
    }

    public static void removeWord(int account, long dialogId) {
        final SharedPreferences.Editor editor = ZSettings.preferences().edit().remove(keysName(account, dialogId));
        final org.telegram.tlgen.TLGen_ChatFull full = dialogId < 0 ? MessagesController.getInstance(account).getChatFull(-dialogId) : null;
        if (full != null && full.migrated_from_chat_id != 0) {
            editor.remove(keysName(account, -full.migrated_from_chat_id));
        }
        editor.apply();
        keysVersion++;
    }

    /** The same for both sides of the chat and on desktop. */
    private static String salt(int account, long dialogId) {
        if (dialogId > 0) {
            final long self = UserConfig.getInstance(account).getClientUserId();
            return "user " + Math.min(self, dialogId) + " " + Math.max(self, dialogId);
        }
        return (ChatObject.isChannel(-dialogId, account) ? "channel " : "chat ") + (-dialogId);
    }

    // Reading

    /** What was read from a message, kept with it. */
    public static final class Reading {
        final String source;
        final int version;
        final String text;
        final ArrayList<TLRPC.MessageEntity> entities;

        Reading(String source, int version, String text, ArrayList<TLRPC.MessageEntity> entities) {
            this.source = source;
            this.version = version;
            this.text = text;
            this.entities = entities;
        }
    }

    private static Reading reading(int account, TLRPC.Message message) {
        final String source = message.message;
        if (RunesCodec.kind(source) == RunesCodec.KIND_NONE) {
            return null;
        }
        Reading result = message.zengramRunes;
        if (result == null || result.version != keysVersion || !source.equals(result.source)) {
            final long dialogId = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
            final RunesCodec.Content content = RunesCodec.decode(source, keysForReading(account, dialogId));
            result = new Reading(source, keysVersion, content == null ? null : content.text, content == null ? null : fromMarks(content.marks));
            message.zengramRunes = result;
            if (message.id > 0 && (content != null || RunesCodec.kind(source) == RunesCodec.KIND_SECRET)) {
                found.add(account + "_" + dialogId + "_" + message.id);
            }
        }
        return result.text == null ? null : result;
    }

    public static boolean isRunes(TLRPC.Message message) {
        return message != null && RunesCodec.kind(message.message) != RunesCodec.KIND_NONE;
    }

    /** Runes that were read, not just someone's text in runes. */
    public static boolean isRead(int account, TLRPC.Message message) {
        return message != null && reading(account, message) != null;
    }

    /** The text to show. */
    public static String text(int account, TLRPC.Message message) {
        final Reading reading = reading(account, message);
        return reading == null ? message.message : reading.text;
    }

    public static ArrayList<TLRPC.MessageEntity> entities(int account, TLRPC.Message message) {
        final Reading reading = reading(account, message);
        return reading == null ? message.entities : reading.entities;
    }

    /** For a text without a message. */
    public static String read(int account, long dialogId, String text) {
        if (RunesCodec.kind(text) == RunesCodec.KIND_NONE) {
            return text;
        }
        final RunesCodec.Content content = RunesCodec.decode(text, keysForReading(account, dialogId));
        return content == null ? text : content.text;
    }

    // Writing

    /** Formatting that has no place in runes is lost; if even so the text is null, it must not be sent. */
    public static String encode(int account, long dialogId, String text, List<TLRPC.MessageEntity> entities, int limit) {
        final ArrayList<byte[]> keys = chatKeys(account, dialogId);
        final byte[] key = keys.isEmpty() ? null : keys.get(0);
        final String result = RunesCodec.encode(new RunesCodec.Content(text, toMarks(entities)), key);
        if (result != null && result.length() > limit) {
            return RunesCodec.encode(new RunesCodec.Content(text, null), key);
        }
        return result;
    }

    /** How much of the text fits into one message in runes: everything or up to a good place to break. */
    public static int partLength(int account, long dialogId, String text, List<TLRPC.MessageEntity> entities, int limit) {
        int length = text.length();
        while (length > MIN_PART) {
            final String runes = encode(account, dialogId, text.substring(0, length), slice(entities, 0, length), limit);
            if (runes == null || runes.length() <= limit) {
                break;
            }
            length = length * 3 / 4;
        }
        if (length >= text.length()) {
            return text.length();
        }
        for (char separator : new char[]{'\n', ' '}) {
            final int position = text.lastIndexOf(separator, length - 1);
            if (position > length / 2) {
                return position + 1;
            }
        }
        return Character.isHighSurrogate(text.charAt(length - 1)) ? length - 1 : length;
    }

    public static ArrayList<TLRPC.MessageEntity> slice(List<TLRPC.MessageEntity> entities, int from, int till) {
        final ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        for (RunesCodec.Mark mark : toMarks(entities)) {
            final int start = Math.max(mark.offset, from);
            final int end = Math.min(mark.offset + mark.length, till);
            if (end > start) {
                result.add(toEntity(new RunesCodec.Mark(mark.type, start - from, end - start, mark.data)));
            }
        }
        return result;
    }

    /**
     * The last check before a request goes to the server: with a closed lock no text may leave the phone in the clear,
     * whatever part of the app sends it. False: the request must not be sent.
     */
    public static boolean prepare(int account, TLMethod<?> request) {
        if (request instanceof TLRPC.TL_messages_sendMessage) {
            final TLRPC.TL_messages_sendMessage send = (TLRPC.TL_messages_sendMessage) request;
            if (send.quick_reply_shortcut != null || !isLocked(account, send.peer)) {
                return true;
            }
            clearQuote(send.reply_to);
            if (send.rich_message != null) {
                return false;
            }
            if (needsRunes(send.message)) {
                send.message = encode(account, dialogId(account, send.peer), send.message, send.entities, maxText(account));
                send.entities = new ArrayList<>();
                send.flags &= ~8;
                send.no_webpage = true;
            }
            return fits(send.message, maxText(account));
        } else if (request instanceof TLRPC.TL_messages_sendMedia) {
            final TLRPC.TL_messages_sendMedia send = (TLRPC.TL_messages_sendMedia) request;
            if (send.quick_reply_shortcut != null || !isLocked(account, send.peer)) {
                return true;
            }
            clearQuote(send.reply_to);
            if (needsRunes(send.message)) {
                send.message = encode(account, dialogId(account, send.peer), send.message, send.entities, maxCaption(account));
                send.entities = new ArrayList<>();
                send.flags &= ~8;
            }
            return TextUtils.isEmpty(send.message) || fits(send.message, maxCaption(account));
        } else if (request instanceof TLMethod_messages_sendMultiMedia) {
            final TLMethod_messages_sendMultiMedia send = (TLMethod_messages_sendMultiMedia) request;
            if (send.quick_reply_shortcut != null || !isLocked(account, send.peer)) {
                return true;
            }
            clearQuote(send.reply_to);
            for (TLGen_InputSingleMedia media : send.multi_media) {
                if (needsRunes(media.message)) {
                    media.message = encode(account, dialogId(account, send.peer), media.message, media.entities, maxCaption(account));
                    media.entities = new ArrayList<>();
                    media.flags &= ~1;
                }
                if (!TextUtils.isEmpty(media.message) && !fits(media.message, maxCaption(account))) {
                    return false;
                }
            }
            return true;
        } else if (request instanceof TLMethod_messages_editMessage) {
            final TLMethod_messages_editMessage edit = (TLMethod_messages_editMessage) request;
            final long dialogId = dialogId(account, edit.peer);
            if (edit.quick_reply_shortcut_id != 0 || !isLocked(account, dialogId) && !found.contains(account + "_" + dialogId + "_" + edit.id)) {
                return true;
            }
            if (edit.rich_message != null) {
                return false;
            }
            if (needsRunes(edit.message)) {
                edit.message = encode(account, dialogId, edit.message, edit.entities, maxText(account));
                edit.entities = new ArrayList<>();
                edit.flags &= ~8;
                edit.no_webpage = true;
            }
            return edit.message == null || fits(edit.message, maxText(account));
        } else if (request instanceof TLMethod_messages_saveDraft) {
            final TLMethod_messages_saveDraft save = (TLMethod_messages_saveDraft) request;
            if (isLocked(account, save.peer)) {
                // what was typed stays on this phone, and what was there before is cleared
                save.message = "";
                save.entities = new ArrayList<>();
                save.flags &= ~8;
                save.rich_message = null;
                save.media = null;
                clearQuote(save.reply_to);
            }
        }
        return true;
    }

    public static TLRPC.TL_error error() {
        final TLRPC.TL_error error = new TLRPC.TL_error();
        error.code = 400;
        error.text = "MESSAGE_TOO_LONG";
        return error;
    }

    private static long dialogId(int account, TLGen_InputPeer peer) {
        return peer instanceof org.telegram.tlgen.TLGen_InputPeer_inputPeerSelf
                ? UserConfig.getInstance(account).getClientUserId()
                : DialogObject.getPeerDialogId(peer);
    }

    private static boolean isLocked(int account, TLGen_InputPeer peer) {
        return isLocked(account, dialogId(account, peer));
    }

    public static boolean needsRunes(String text) {
        return !TextUtils.isEmpty(text) && RunesCodec.kind(text) == RunesCodec.KIND_NONE;
    }

    private static boolean fits(String text, int limit) {
        return text != null && text.length() <= limit;
    }

    public static int maxText(int account) {
        return MessagesController.getInstance(account).getMaxMessageLength();
    }

    public static int maxCaption(int account) {
        return MessagesController.getInstance(account).getCaptionMaxLengthLimit();
    }

    private static void clearQuote(TLGen_InputReplyTo reply) {
        if (reply != null && (reply.quote_text != null || reply.quote_rich != null)) {
            reply.quote_text = null;
            reply.quote_entities = new ArrayList<>();
            reply.quote_rich = null;
            reply.quote_offset = 0;
            reply.flags &= ~(4 | 8 | 16);
        }
    }

    // Formatting

    private static boolean goodLink(String url) {
        if (url == null || url.length() > MAX_LINK) {
            return false;
        }
        final String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("tg://");
    }

    private static List<RunesCodec.Mark> toMarks(List<TLRPC.MessageEntity> entities) {
        final ArrayList<RunesCodec.Mark> result = new ArrayList<>();
        if (entities == null) {
            return result;
        }
        for (TLRPC.MessageEntity entity : entities) {
            final int type;
            String data = "";
            if (entity instanceof TLRPC.TL_messageEntityBold) {
                type = RunesCodec.BOLD;
            } else if (entity instanceof TLRPC.TL_messageEntityItalic) {
                type = RunesCodec.ITALIC;
            } else if (entity instanceof TLRPC.TL_messageEntityUnderline) {
                type = RunesCodec.UNDERLINE;
            } else if (entity instanceof TLRPC.TL_messageEntityStrike) {
                type = RunesCodec.STRIKE;
            } else if (entity instanceof TLRPC.TL_messageEntityCode) {
                type = RunesCodec.CODE;
            } else if (entity instanceof TLRPC.TL_messageEntityPre) {
                type = RunesCodec.PRE;
                data = entity.language == null ? "" : entity.language.substring(0, Math.min(MAX_LANGUAGE, entity.language.length()));
            } else if (entity instanceof TLRPC.TL_messageEntityBlockquote) {
                type = RunesCodec.QUOTE;
                data = entity.collapsed ? "1" : "";
            } else if (entity instanceof TLRPC.TL_messageEntitySpoiler) {
                type = RunesCodec.SPOILER;
            } else if (entity instanceof TLRPC.TL_messageEntityTextUrl && goodLink(entity.url)) {
                type = RunesCodec.LINK;
                data = entity.url;
            } else {
                continue;
            }
            result.add(new RunesCodec.Mark(type, entity.offset, entity.length, data));
        }
        // the reader wants outer marks before inner ones
        Collections.sort(result, (a, b) -> a.offset != b.offset ? Integer.compare(a.offset, b.offset) : Integer.compare(b.length, a.length));
        return result;
    }

    private static ArrayList<TLRPC.MessageEntity> fromMarks(List<RunesCodec.Mark> marks) {
        final ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        for (RunesCodec.Mark mark : marks) {
            if (mark.type != RunesCodec.LINK || goodLink(mark.data)) {
                result.add(toEntity(mark));
            }
        }
        return result;
    }

    private static TLRPC.MessageEntity toEntity(RunesCodec.Mark mark) {
        final TLRPC.MessageEntity result;
        switch (mark.type) {
            case RunesCodec.BOLD: result = new TLRPC.TL_messageEntityBold(); break;
            case RunesCodec.ITALIC: result = new TLRPC.TL_messageEntityItalic(); break;
            case RunesCodec.UNDERLINE: result = new TLRPC.TL_messageEntityUnderline(); break;
            case RunesCodec.STRIKE: result = new TLRPC.TL_messageEntityStrike(); break;
            case RunesCodec.CODE: result = new TLRPC.TL_messageEntityCode(); break;
            case RunesCodec.PRE:
                result = new TLRPC.TL_messageEntityPre();
                result.language = mark.data;
                break;
            case RunesCodec.QUOTE:
                result = new TLRPC.TL_messageEntityBlockquote();
                result.collapsed = !mark.data.isEmpty();
                break;
            case RunesCodec.LINK:
                result = new TLRPC.TL_messageEntityTextUrl();
                result.url = mark.data;
                break;
            default: result = new TLRPC.TL_messageEntitySpoiler(); break;
        }
        result.offset = mark.offset;
        result.length = mark.length;
        return result;
    }
}
