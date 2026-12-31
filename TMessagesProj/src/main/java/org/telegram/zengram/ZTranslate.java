package org.telegram.zengram;

import android.text.TextUtils;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.TranslateAlert2;

import java.util.ArrayList;

/** Translation of whole chats without Premium: Telegram refuses it, so the texts go to Google. */
public final class ZTranslate {

    private static final String TOLD = "translate_told";

    private ZTranslate() {}

    /** Says once where the texts go. True when the question is shown: the action continues from its button. */
    public static boolean ask(BaseFragment fragment, long dialogId, Runnable go) {
        if (fragment.getMessagesController().getTranslateController().hasServerAccess(dialogId) || ZSettings.is(TOLD) || fragment.getParentActivity() == null) {
            return false;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity());
        builder.setTitle(ZText.get("Translate with Google?", "Переводить через Google?"));
        builder.setMessage(ZText.get(
                "Telegram translates whole chats only with Premium, so Zengram sends the messages you see here to Google Translate. Secret chats and runes are never sent.",
                "Telegram переводит чаты целиком только с Premium, поэтому Zengram отправляет сообщения, которые вы здесь видите, в Google Переводчик. Секретные чаты и руны туда не попадают."));
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), (dialog, which) -> {
            ZSettings.set(TOLD, true);
            go.run();
        });
        fragment.showDialog(builder.create());
        return true;
    }

    /** Each text comes back by its index. After the first failure only failed is called, once. */
    public static void translate(ArrayList<TLRPC.TL_textWithEntities> texts, String language, Utilities.Callback2<Integer, TLRPC.TL_textWithEntities> done, Utilities.Callback<Boolean> failed) {
        final boolean[] stopped = new boolean[1];
        final String to = google(language);
        for (int i = 0; i < texts.size(); i++) {
            final int index = i;
            final String text = texts.get(i).text;
            if (TextUtils.isEmpty(text)) {
                continue;
            }
            TranslateAlert2.alternativeTranslate(text, "auto", to, (result, rateLimit) -> {
                if (stopped[0]) {
                    return;
                }
                if (result == null) {
                    stopped[0] = true;
                    failed.run(rateLimit);
                    return;
                }
                final TLRPC.TL_textWithEntities translated = new TLRPC.TL_textWithEntities();
                translated.text = result;
                done.run(index, translated);
            });
        }
    }

    private static String google(String language) {
        if (language == null) {
            return "en";
        }
        final String[] parts = language.replace('_', '-').split("-", 2);
        final String base = parts[0].toLowerCase();
        if ("nb".equals(base)) {
            return "no";
        }
        return "zh".equals(base) && parts.length > 1 ? base + "-" + parts[1].toUpperCase() : base;
    }
}
