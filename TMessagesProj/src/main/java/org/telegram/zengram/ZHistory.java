package org.telegram.zengram;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * Deleted and edited messages. A deleted message just stays in the database of the app, here is only the list of such
 * messages; for edited ones the previous texts are kept.
 *
 * Ids of messages are unique in a channel or supergroup, and in all the other chats together: the "place" is the id of
 * the channel's dialog or 0.
 */
public final class ZHistory {

    public static final class Version {
        public final int date;
        public final String text;

        Version(int date, String text) {
            this.date = date;
            this.text = text;
        }
    }

    private static final class Marks {
        final HashMap<Long, HashSet<Integer>> deleted = new HashMap<>();
        final HashMap<Long, HashSet<Integer>> edited = new HashMap<>();
    }

    private static final class Database extends SQLiteOpenHelper {
        Database(Context context) {
            super(context, "zengram_history.db", null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE deleted(owner INTEGER, place INTEGER, mid INTEGER, date INTEGER, PRIMARY KEY(owner, place, mid))");
            db.execSQL("CREATE TABLE edits(owner INTEGER, place INTEGER, mid INTEGER, date INTEGER, message TEXT, PRIMARY KEY(owner, place, mid, date))");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int from, int to) {}
    }

    private static Database database;
    private static final HashMap<Long, Marks> all = new HashMap<>();

    private ZHistory() {}

    private static SQLiteDatabase db() {
        if (database == null) {
            database = new Database(ApplicationLoader.applicationContext);
        }
        return database.getWritableDatabase();
    }

    private static long owner(int account) {
        return UserConfig.getInstance(account).getClientUserId();
    }

    private static void add(HashMap<Long, HashSet<Integer>> to, long place, int id) {
        HashSet<Integer> ids = to.get(place);
        if (ids == null) {
            to.put(place, ids = new HashSet<>());
        }
        ids.add(id);
    }

    private static boolean has(HashMap<Long, HashSet<Integer>> in, long place, int id) {
        final HashSet<Integer> ids = in.get(place);
        return ids != null && ids.contains(id);
    }

    private static synchronized Marks marks(int account) {
        final long owner = owner(account);
        Marks result = all.get(owner);
        if (result == null) {
            result = new Marks();
            read("SELECT place, mid FROM deleted WHERE owner = " + owner, result.deleted);
            read("SELECT DISTINCT place, mid FROM edits WHERE owner = " + owner, result.edited);
            all.put(owner, result);
        }
        return result;
    }

    private static void read(String query, HashMap<Long, HashSet<Integer>> to) {
        try (Cursor cursor = db().rawQuery(query, null)) {
            while (cursor.moveToNext()) {
                add(to, cursor.getLong(0), cursor.getInt(1));
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static long place(TLRPC.Message message) {
        return message.peer_id != null && message.peer_id.channel_id != 0 ? -message.peer_id.channel_id : 0;
    }

    /**
     * The server says that messages were deleted. True: they are kept and must not be deleted.
     * @param place id of the channel's dialog or 0
     */
    public static boolean keepDeleted(int account, long place, Collection<Integer> ids) {
        if (!ZSettings.is(ZSettings.KEEP_DELETED) || ids == null || ids.isEmpty()) {
            return false;
        }
        final ArrayList<Integer> kept = new ArrayList<>(ids);
        synchronized (ZHistory.class) {
            final Marks marks = marks(account);
            final long owner = owner(account);
            try {
                final SQLiteDatabase db = db();
                db.beginTransaction();
                try {
                    for (int id : kept) {
                        add(marks.deleted, place, id);
                        final ContentValues values = new ContentValues();
                        values.put("owner", owner);
                        values.put("place", place);
                        values.put("mid", id);
                        values.put("date", (int) (System.currentTimeMillis() / 1000));
                        db.insertWithOnConflict("deleted", null, values, SQLiteDatabase.CONFLICT_IGNORE);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.zengramMessagesKept, place, kept));
        return true;
    }

    /** The other person cleared the chat. Runs on the storage queue. */
    public static boolean keepDeletedUpTo(int account, long dialogId, int topicId, int maxId) {
        if (!ZSettings.is(ZSettings.KEEP_DELETED) || topicId != 0) {
            return false;
        }
        final ArrayList<Integer> ids = MessagesStorage.getInstance(account).zengramMessagesUpTo(dialogId, maxId);
        final boolean channel = org.telegram.messenger.ChatObject.isChannel(-dialogId, account);
        return ids.isEmpty() || keepDeleted(account, channel ? dialogId : 0, ids);
    }

    public static boolean isDeleted(MessageObject message) {
        if (message == null || message.messageOwner == null || message.getId() <= 0 || message.scheduled) {
            return false;
        }
        final Marks marks = marks(message.currentAccount);
        synchronized (ZHistory.class) {
            return has(marks.deleted, place(message.messageOwner), message.getId());
        }
    }

    public static boolean isEdited(MessageObject message) {
        if (message == null || message.messageOwner == null || message.getId() <= 0 || message.scheduled) {
            return false;
        }
        final Marks marks = marks(message.currentAccount);
        synchronized (ZHistory.class) {
            return has(marks.edited, place(message.messageOwner), message.getId());
        }
    }

    /** Called before new texts are written over the old ones in the database of the app. */
    public static void rememberEdits(int account, long dialogId, List<MessageObject> messages) {
        if (!ZSettings.is(ZSettings.KEEP_EDITS)) {
            return;
        }
        final ArrayList<TLRPC.Message> edited = new ArrayList<>();
        for (MessageObject message : messages) {
            edited.add(message.messageOwner);
        }
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            for (TLRPC.Message now : edited) {
                final TLRPC.Message before = storage.zengramMessage(dialogId, now.id);
                if (before == null || TextUtils.isEmpty(before.message) || TextUtils.equals(before.message, now.message)) {
                    continue;
                }
                rememberVersion(account, now, before);
            }
        });
    }

    private static synchronized void rememberVersion(int account, TLRPC.Message now, TLRPC.Message before) {
        try {
            final long place = place(now);
            final ContentValues values = new ContentValues();
            values.put("owner", owner(account));
            values.put("place", place);
            values.put("mid", now.id);
            values.put("date", before.edit_date != 0 ? before.edit_date : before.date);
            values.put("message", before.message);
            db().insertWithOnConflict("edits", null, values, SQLiteDatabase.CONFLICT_REPLACE);
            add(marks(account).edited, place, now.id);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** Previous texts, the oldest first. */
    public static synchronized ArrayList<Version> versions(MessageObject message) {
        final ArrayList<Version> result = new ArrayList<>();
        try (Cursor cursor = db().rawQuery("SELECT date, message FROM edits WHERE owner = " + owner(message.currentAccount)
                + " AND place = " + place(message.messageOwner) + " AND mid = " + message.getId() + " ORDER BY date", null)) {
            while (cursor.moveToNext()) {
                result.add(new Version(cursor.getInt(0), cursor.getString(1)));
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return result;
    }

    /** All the texts of a message for the "Edit history" window. */
    public static CharSequence describeVersions(MessageObject message) {
        final StringBuilder result = new StringBuilder();
        for (Version version : versions(message)) {
            append(result, version.date, ZRunes.read(message.currentAccount, message.getDialogId(), version.text));
        }
        final TLRPC.Message now = message.messageOwner;
        append(result, now.edit_date != 0 ? now.edit_date : now.date, ZRunes.text(message.currentAccount, now));
        return result;
    }

    private static void append(StringBuilder to, int date, String text) {
        if (to.length() > 0) {
            to.append("\n\n");
        }
        to.append(LocaleController.formatDateAudio(date, false)).append('\n').append(text);
    }

    /** Forgets everything, the messages themselves go away as usual when the cache is cleared. */
    public static synchronized void clear() {
        try {
            db().delete("deleted", null, null);
            db().delete("edits", null, null);
        } catch (Exception e) {
            FileLog.e(e);
        }
        all.clear();
    }
}
