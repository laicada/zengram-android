package org.telegram.zengram.ui;

import android.view.View;

import org.telegram.messenger.LiteMode;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.LiteModeSettingsActivity;
import org.telegram.zengram.ZRain;
import org.telegram.zengram.ZText;

import java.util.ArrayList;

/** Settings > Zengram > Rain settings. */
public class ZRainActivity extends UniversalFragment {

    private static final int POWER_SAVING = 1;
    private static final int FIRST = 10;
    private static final String[] EFFECTS = {ZRain.HITS, ZRain.BOLT, ZRain.GUST, ZRain.CALM, ZRain.VOICE, ZRain.TYPING};
    private static final int[] CHANCES = {20, 40, 70, 100};

    @Override
    protected CharSequence getTitle() {
        return ZText.get("Rain", "Дождь");
    }

    private static String title(String effect) {
        switch (effect) {
            case ZRain.HITS: return ZText.get("Drops break on messages", "Капли разбиваются о сообщения");
            case ZRain.BOLT: return ZText.get("Lightning with a new message", "Молния от нового сообщения");
            case ZRain.GUST: return ZText.get("Wind when I send", "Порыв ветра при отправке");
            case ZRain.CALM: return ZText.get("Quieter while I type", "Тише, пока я пишу");
            case ZRain.VOICE: return ZText.get("Follows a voice message", "Слушает голосовые");
            default: return ZText.get("Drops instead of \"typing\" dots", "Капли вместо точек «печатает»");
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (!LiteMode.isEnabled(LiteMode.FLAG_CHAT_BACKGROUND)) {
            items.add(UItem.asButton(POWER_SAVING, ZText.get("Power saving", "Энергосбережение")));
            items.add(UItem.asShadow(ZText.get(
                    "The rain stands still: animation of chat backgrounds is off in power saving.",
                    "Дождь не идёт: в энергосбережении выключена анимация фона чатов.")));
        }
        items.add(UItem.asHeader(ZText.get("Strength", "Сила")));
        items.add(UItem.asSlideView(new String[]{
                ZText.get("By itself", "Сама"), ZText.get("Light", "Слабый"), ZText.get("Medium", "Средний"), ZText.get("Downpour", "Ливень")
        }, ZRain.strengthIndex(), ZRain::setStrengthIndex));
        items.add(UItem.asShadow(ZText.get(
                "By itself: every chat has its own rain, and it slowly changes from rare drops to a downpour.",
                "«Сама»: у каждого чата свой дождь, и он медленно меняется от редких капель до ливня.")));

        items.add(UItem.asHeader(ZText.get("Effects", "Эффекты")));
        for (int i = 0; i < EFFECTS.length; i++) {
            items.add(UItem.asCheck(FIRST + i, title(EFFECTS[i])).setChecked(ZRain.on(EFFECTS[i])));
        }
        items.add(UItem.asShadow(null));

        if (ZRain.on(ZRain.BOLT)) {
            items.add(UItem.asHeader(ZText.get("How often lightning strikes", "Как часто бьёт молния")));
            int chosen = 1;
            final String[] choices = new String[CHANCES.length];
            for (int i = 0; i < CHANCES.length; i++) {
                choices[i] = CHANCES[i] + "%";
                if (CHANCES[i] == ZRain.boltChance()) {
                    chosen = i;
                }
            }
            items.add(UItem.asSlideView(choices, chosen, index -> ZRain.setBoltChance(CHANCES[index])));
            items.add(UItem.asShadow(ZText.get(
                    "A mention or a reply to you always strikes.",
                    "Упоминание или ответ вам всегда приходит с молнией.")));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == POWER_SAVING) {
            presentFragment(new LiteModeSettingsActivity());
        } else if (item.id >= FIRST && item.id < FIRST + EFFECTS.length) {
            ZRain.toggle(EFFECTS[item.id - FIRST]);
            listView.adapter.update(true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(false);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
