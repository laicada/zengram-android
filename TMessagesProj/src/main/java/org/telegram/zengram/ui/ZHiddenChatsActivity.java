package org.telegram.zengram.ui;

import android.os.Bundle;
import android.view.View;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.zengram.ZHiddenChats;
import org.telegram.zengram.ZText;

import java.util.ArrayList;

/** The list of hidden chats: a tap opens a chat, a long tap returns it to the list. */
public class ZHiddenChatsActivity extends UniversalFragment {

    private ArrayList<Long> chats = new ArrayList<>();

    @Override
    protected CharSequence getTitle() {
        return ZText.get("Hidden chats", "Скрытые чаты");
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        chats = ZHiddenChats.list(currentAccount);
        for (int i = 0; i < chats.size(); i++) {
            String name = DialogObject.getName(currentAccount, chats.get(i));
            if (name == null || name.isEmpty()) {
                name = ZText.get("Chat", "Чат");
            }
            items.add(UItem.asButton(i + 1, name));
        }
        items.add(UItem.asShadow(chats.isEmpty()
                ? ZText.get(
                        "No hidden chats. To hide one, hold it in the chat list and choose \"Hide from the list\" in the menu.",
                        "Скрытых чатов нет. Чтобы скрыть чат, зажмите его в списке и выберите в меню «Скрыть из списка».")
                : ZText.get(
                        "A private chat returns by itself with a new message, a group with a mention, a reply or your own message, a channel only from here.",
                        "Личный чат вернётся сам с новым сообщением, группа с упоминанием, ответом или вашим сообщением, канал только отсюда.")));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id < 1 || item.id > chats.size() || getParentActivity() == null) {
            return;
        }
        final long dialogId = chats.get(item.id - 1);
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(item.text);
        builder.setItems(new CharSequence[]{
                ZText.get("Return to the list", "Вернуть в список"),
                ZText.get("Open", "Открыть")
        }, (dialog, which) -> {
            if (which == 0) {
                ZHiddenChats.show(currentAccount, dialogId);
                listView.adapter.update(true);
            } else {
                open(dialogId);
            }
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void open(long dialogId) {
        final Bundle args = new Bundle();
        if (DialogObject.isEncryptedDialog(dialogId)) {
            args.putInt("enc_id", DialogObject.getEncryptedChatId(dialogId));
        } else if (dialogId > 0) {
            args.putLong("user_id", dialogId);
        } else {
            args.putLong("chat_id", -dialogId);
        }
        presentFragment(new ChatActivity(args));
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
