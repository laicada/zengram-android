package org.telegram.zengram.ui;

import android.content.Context;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.zengram.ZHistory;
import org.telegram.zengram.ZRunes;
import org.telegram.zengram.ZSettings;
import org.telegram.zengram.ZText;

/** Small windows of Zengram. */
public final class ZDialogs {

    private ZDialogs() {}

    public static void askText(BaseFragment fragment, String title, String about, String hint, String value, boolean oneLine, Utilities.Callback<String> done) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final EditTextBoldCursor field = new EditTextBoldCursor(context);
        field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        field.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        field.setHintText(hint);
        field.setCursorColor(Theme.getColor(Theme.key_dialogTextBlue));
        field.setBackground(null);
        field.setSingleLine(oneLine);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | (oneLine ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        field.setText(value);
        field.setSelection(field.length());
        final FrameLayout container = new FrameLayout(context);
        container.addView(field, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 6, 24, 0));
        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);
        builder.setMessage(about);
        builder.setView(container);
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), (dialog, which) -> done.run(field.getText().toString()));
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            field.requestFocus();
            AndroidUtilities.showKeyboard(field);
        });
        fragment.showDialog(dialog);
    }

    public static void showText(BaseFragment fragment, String title, CharSequence text) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        view.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        view.setLinkTextColor(Theme.getColor(Theme.key_dialogTextLink));
        view.setMovementMethod(LinkMovementMethod.getInstance());
        view.setTextIsSelectable(true);
        view.setPadding(AndroidUtilities.dp(24), 0, AndroidUtilities.dp(24), AndroidUtilities.dp(8));
        view.setText(text);
        final ScrollView scroll = new ScrollView(context);
        scroll.addView(view);
        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);
        builder.setView(scroll);
        builder.setNeutralButton(LocaleController.getString(R.string.Copy), (dialog, which) -> AndroidUtilities.addToClipboard(text));
        builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
        fragment.showDialog(builder.create());
    }

    public static void showEdits(BaseFragment fragment, MessageObject message) {
        showText(fragment, ZText.get("Edit history", "История правок"), ZHistory.describeVersions(message));
    }

    /** The secret word of a chat. */
    public static void askWord(BaseFragment fragment, long dialogId, Runnable changed) {
        final int account = fragment.getCurrentAccount();
        final boolean has = ZRunes.hasWord(account, dialogId);
        askText(
                fragment,
                ZText.get("Secret word", "Секретное слово"),
                ZText.get(
                        "Enter the same word on both sides, once. Tell it in person: without it even Zengram shows only runes. A phrase of a few words is harder to guess.",
                        "Введите одно и то же слово с обеих сторон, один раз. Передайте его лично: без него даже Zengram покажет только руны. Фразу из нескольких слов подобрать труднее.")
                        + (has ? ZText.get("\n\nLeave it empty to remove the word.", "\n\nОставьте поле пустым, чтобы убрать слово.") : ""),
                ZText.get("Word or phrase", "Слово или фраза"),
                "",
                true,
                word -> Utilities.globalQueue.postRunnable(() -> {
                    final boolean empty = word.trim().isEmpty();
                    final boolean set = !empty && ZRunes.setWord(account, dialogId, word);
                    if (empty && has) {
                        ZRunes.removeWord(account, dialogId);
                    } else if (set) {
                        ZRunes.setLocked(account, dialogId, true);
                    } else {
                        return;
                    }
                    AndroidUtilities.runOnUIThread(() -> {
                        toast(fragment, set
                                ? ZText.get("The secret word is set.", "Секретное слово задано.")
                                : ZText.get("The secret word is removed.", "Секретное слово убрано."));
                        changed.run();
                    });
                }));
    }

    public static void toast(BaseFragment fragment, String text) {
        final Context context = fragment.getParentActivity();
        if (context != null) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show();
        }
    }

    public static boolean runesEnabled() {
        return ZSettings.is(ZSettings.RUNES);
    }
}
