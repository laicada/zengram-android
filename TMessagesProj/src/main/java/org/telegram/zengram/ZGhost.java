package org.telegram.zengram;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Dialog;
import org.telegram.tlgen.TLGen_InputPeer;
import org.telegram.tlgen.TLGen_messages_AffectedMessages;
import org.telegram.tlgen.TLMethod_account_updateStatus;
import org.telegram.tlgen.TLMethod_channels_readHistory;
import org.telegram.tlgen.TLMethod_channels_readMessageContents;
import org.telegram.tlgen.TLMethod_messages_forwardMessages;
import org.telegram.tlgen.TLMethod_messages_readDiscussion;
import org.telegram.tlgen.TLMethod_messages_readEncryptedHistory;
import org.telegram.tlgen.TLMethod_messages_readHistory;
import org.telegram.tlgen.TLMethod_messages_readMentions;
import org.telegram.tlgen.TLMethod_messages_readMessageContents;
import org.telegram.tlgen.TLMethod_messages_readPollVotes;
import org.telegram.tlgen.TLMethod_messages_readReactions;
import org.telegram.tlgen.TLMethod_messages_readSavedHistory;
import org.telegram.tlgen.TLMethod_messages_sendMultiMedia;
import org.telegram.tlgen.TLMethod_messages_sendReaction;
import org.telegram.tlgen.TLMethod_messages_setEncryptedTyping;
import org.telegram.tlgen.TLMethod_messages_setTyping;
import org.telegram.tlgen.TLMethod_stories_incrementStoryViews;
import org.telegram.tlgen.TLMethod_stories_readStories;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Ghost mode. Every request of the app passes {@link #swallows}, so nothing is told to the server from a place that was
 * forgotten: the app itself still marks chats as read, only on this phone.
 */
public final class ZGhost {

    /** The answer to a request that was not sent. */
    public static final String ERROR = "ZENGRAM_GHOST";

    private static final Set<TLObject> allowed = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private ZGhost() {}

    public static boolean anyEnabled() {
        return ZSettings.is(ZSettings.GHOST_READ) || ZSettings.is(ZSettings.GHOST_ONLINE)
                || ZSettings.is(ZSettings.GHOST_TYPING) || ZSettings.is(ZSettings.GHOST_STORIES);
    }

    public static void setAll(boolean enabled) {
        ZSettings.set(ZSettings.GHOST_READ, enabled);
        ZSettings.set(ZSettings.GHOST_ONLINE, enabled);
        ZSettings.set(ZSettings.GHOST_TYPING, enabled);
        ZSettings.set(ZSettings.GHOST_STORIES, enabled);
        applyOnline();
    }

    /** Goes offline at once when "don't show online" is turned on. */
    public static void applyOnline() {
        if (ZSettings.is(ZSettings.GHOST_ONLINE)) {
            for (int account = 0; account < org.telegram.messenger.UserConfig.MAX_ACCOUNT_COUNT; account++) {
                if (org.telegram.messenger.UserConfig.getInstance(account).isClientActivated()) {
                    goOffline(account);
                }
            }
        }
    }

    public static boolean swallows(TLMethod<?> request) {
        if (request instanceof TLMethod_account_updateStatus) {
            return !((TLMethod_account_updateStatus) request).offline && ZSettings.is(ZSettings.GHOST_ONLINE);
        } else if (request instanceof TLMethod_messages_setTyping || request instanceof TLMethod_messages_setEncryptedTyping) {
            return ZSettings.is(ZSettings.GHOST_TYPING);
        } else if (request instanceof TLMethod_stories_readStories || request instanceof TLMethod_stories_incrementStoryViews) {
            return ZSettings.is(ZSettings.GHOST_STORIES);
        } else if (request instanceof TLMethod_messages_readHistory
                || request instanceof TLMethod_channels_readHistory
                || request instanceof TLMethod_messages_readDiscussion
                || request instanceof TLMethod_messages_readSavedHistory
                || request instanceof TLMethod_messages_readEncryptedHistory
                || request instanceof TLMethod_messages_readMessageContents
                || request instanceof TLMethod_channels_readMessageContents
                || request instanceof TLMethod_messages_readMentions
                || request instanceof TLMethod_messages_readReactions
                || request instanceof TLMethod_messages_readPollVotes) {
            return ZSettings.is(ZSettings.GHOST_READ) && !allowed.remove(request);
        }
        return false;
    }

    public static TLRPC.TL_error error() {
        final TLRPC.TL_error error = new TLRPC.TL_error();
        error.code = 400;
        error.text = ERROR;
        return error;
    }

    /** Called when the server accepted a request: sending and reading show us online without our own status. */
    public static void done(int account, TLMethod<?> request) {
        final TLGen_InputPeer peer;
        if (request instanceof TLRPC.TL_messages_sendMessage) {
            peer = ((TLRPC.TL_messages_sendMessage) request).peer;
        } else if (request instanceof TLRPC.TL_messages_sendMedia) {
            peer = ((TLRPC.TL_messages_sendMedia) request).peer;
        } else if (request instanceof TLMethod_messages_sendMultiMedia) {
            peer = ((TLMethod_messages_sendMultiMedia) request).peer;
        } else if (request instanceof TLMethod_messages_forwardMessages) {
            peer = ((TLMethod_messages_forwardMessages) request).to_peer;
        } else if (request instanceof TLMethod_messages_sendReaction) {
            peer = ((TLMethod_messages_sendReaction) request).peer;
        } else {
            if ((request instanceof TLMethod_messages_readHistory || request instanceof TLMethod_channels_readHistory)
                    && ZSettings.is(ZSettings.GHOST_ONLINE)) {
                goOffline(account);
            }
            return;
        }
        final long dialogId = DialogObject.getPeerDialogId(peer);
        if (dialogId != 0 && ZSettings.is(ZSettings.GHOST_READ) && ZSettings.is(ZSettings.GHOST_READ_ON_ACTION)) {
            AndroidUtilities.runOnUIThread(() -> readNow(account, dialogId));
        } else if (ZSettings.is(ZSettings.GHOST_ONLINE)) {
            goOffline(account);
        }
    }

    private static void goOffline(int account) {
        final TLMethod_account_updateStatus request = new TLMethod_account_updateStatus();
        request.offline = true;
        ConnectionsManager.getInstance(account).sendRequest(request, (response, error) -> {});
    }

    private static void readNow(int account, long dialogId) {
        final MessagesController controller = MessagesController.getInstance(account);
        final TLGen_Dialog dialog = controller.dialogs_dict.get(dialogId);
        final int maxId = dialog == null ? 0 : Math.max(dialog.top_message, dialog.read_inbox_max_id);
        if (maxId <= 0 || controller.isForum(dialogId)) {
            if (ZSettings.is(ZSettings.GHOST_ONLINE)) {
                goOffline(account);
            }
            return;
        }
        final TLMethod<?> request;
        if (org.telegram.messenger.ChatObject.isChannel(-dialogId, account)) {
            final TLMethod_channels_readHistory read = new TLMethod_channels_readHistory();
            read.channel = controller.getInputChannel(-dialogId);
            read.max_id = maxId;
            request = read;
        } else {
            final TLMethod_messages_readHistory read = new TLMethod_messages_readHistory();
            read.peer = controller.getInputPeer(dialogId);
            read.max_id = maxId;
            request = read;
        }
        allowed.add(request);
        ConnectionsManager.getInstance(account).sendRequest(request, (response, error) -> {
            if (response instanceof TLGen_messages_AffectedMessages) {
                final TLGen_messages_AffectedMessages affected = (TLGen_messages_AffectedMessages) response;
                controller.processNewDifferenceParams(-1, affected.pts, -1, affected.pts_count);
            }
        });
    }
}
