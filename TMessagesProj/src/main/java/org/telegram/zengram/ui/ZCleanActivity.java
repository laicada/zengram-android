package org.telegram.zengram.ui;

import android.view.View;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.zengram.ZClean;
import org.telegram.zengram.ZSettings;
import org.telegram.zengram.ZText;

import java.util.ArrayList;

/** Settings > Zengram > Clean Telegram: a check mark means that the thing is shown. */
public class ZCleanActivity extends UniversalFragment {

    private static final int ALL = 1;
    private static final int FIRST = 10;

    private boolean changed, rebuild;

    @Override
    protected CharSequence getTitle() {
        return ZText.get("Clean Telegram", "Чистый Telegram");
    }

    private static String title(String key) {
        switch (key) {
            case ZClean.STORIES: return ZText.get("Stories", "Истории");
            case ZClean.REACTIONS: return ZText.get("Reactions", "Реакции");
            case ZClean.ADS: return ZText.get("Ads in channels", "Реклама в каналах");
            case ZClean.OFFERS: return ZText.get("Premium, gifts and stars", "Premium, подарки и звёзды");
            case ZClean.SIMILAR: return ZText.get("Similar channels", "Похожие каналы");
            case ZClean.HINTS: return ZText.get("Tips above the chat list", "Советы над списком чатов");
            case ZClean.NEWS: return ZText.get("News tab", "Вкладка «Новости»");
            default: return ZText.get("AI buttons", "Кнопки ИИ");
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(ZText.get("What to show", "Что показывать")));
        for (int i = 0; i < ZClean.ALL.length; i++) {
            items.add(UItem.asCheck(FIRST + i, title(ZClean.ALL[i])).setChecked(!ZSettings.is(ZClean.ALL[i])));
        }
        items.add(UItem.asShadow(ZText.get(
                "Uncheck what you don't need. It only disappears from the screen: other people see your chats as before, and you can bring everything back at any time.",
                "Снимите галочку с лишнего. Оно пропадает только с вашего экрана: у собеседников ничего не меняется, и всё можно вернуть в любой момент.")));
        items.add(UItem.asButton(ALL, ZClean.count() == 0 ? ZText.get("Hide everything", "Скрыть всё") : ZText.get("Show everything", "Показать всё")));
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ALL) {
            final boolean hide = ZClean.count() == 0;
            for (String key : ZClean.ALL) {
                ZClean.set(key, hide);
            }
        } else if (item.id >= FIRST && item.id < FIRST + ZClean.ALL.length) {
            final String key = ZClean.ALL[item.id - FIRST];
            ZClean.set(key, !ZSettings.is(key));
        } else {
            return;
        }
        changed = true;
        listView.adapter.update(true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    /** The open screens were made with the old choice. */
    private void apply() {
        if (!changed) {
            return;
        }
        changed = false;
        rebuild = true;
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            if (UserConfig.getInstance(i).isClientActivated()) {
                final NotificationCenter center = NotificationCenter.getInstance(i);
                center.postNotificationName(NotificationCenter.storiesEnabledUpdate);
                center.postNotificationName(NotificationCenter.storiesUpdated);
                center.postNotificationName(NotificationCenter.premiumPromoUpdated);
                center.postNotificationName(NotificationCenter.appConfigUpdated);
                center.postNotificationName(NotificationCenter.dialogsNeedReload);
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        apply();
    }

    @Override
    public void onFragmentDestroy() {
        apply();
        if (rebuild && parentLayout != null) {
            parentLayout.rebuildAllFragmentViews(false, false);
        }
        super.onFragmentDestroy();
    }
}
