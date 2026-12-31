package org.telegram.zengram.ui;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Dictation.SpeechSettingsActivity;
import org.telegram.ui.LanguageSelectActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ThemeActivity;
import org.telegram.zengram.ZClean;
import org.telegram.zengram.ZGhost;
import org.telegram.zengram.ZHiddenChats;
import org.telegram.zengram.ZHistory;
import org.telegram.zengram.ZSettings;
import org.telegram.zengram.ZText;
import org.telegram.zengram.ZThemes;
import org.telegram.zengram.ZUpdater;
import org.telegram.zengram.ZWaterView;
import org.telegram.zengram.bypass.WsRoute;
import org.telegram.zengram.bypass.ZBypass;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Settings > Zengram. */
public class ZSettingsActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int GHOST_ALL = 1;
    private static final int GHOST_READ = 2;
    private static final int GHOST_READ_ON_ACTION = 3;
    private static final int GHOST_ONLINE = 4;
    private static final int GHOST_TYPING = 5;
    private static final int GHOST_STORIES = 6;
    private static final int KEEP_DELETED = 10;
    private static final int KEEP_EDITS = 11;
    private static final int CLEAR_HISTORY = 12;
    private static final int HIDDEN_CHATS = 20;
    private static final int CLEAN = 21;
    private static final int TRANSLATION = 22;
    private static final int VOICE = 23;
    private static final int BYPASS = 30;
    private static final int BYPASS_DOMAINS = 31;
    private static final int BYPASS_CHECK = 32;
    private static final int RUNES = 40;
    private static final int OTHER_THEMES = 50;
    private static final int THEMES = 51;
    private static final int RAIN = 60;
    private static final int UPDATE = 70;

    private boolean checking;

    @Override
    protected CharSequence getTitle() {
        return "Zengram";
    }

    private static UItem check(int id, String key, String english, String russian) {
        return UItem.asCheck(id, ZText.get(english, russian)).setChecked(ZSettings.is(key));
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(ZText.get("Ghost mode", "Режим призрака")));
        items.add(UItem.asCheck(GHOST_ALL, ZText.get("Turn everything on", "Включить всё сразу")).setChecked(
                ZSettings.is(ZSettings.GHOST_READ) && ZSettings.is(ZSettings.GHOST_ONLINE) && ZSettings.is(ZSettings.GHOST_TYPING) && ZSettings.is(ZSettings.GHOST_STORIES)));
        items.add(check(GHOST_READ, ZSettings.GHOST_READ, "Don't mark as read", "Не отмечать прочитанным"));
        if (ZSettings.is(ZSettings.GHOST_READ)) {
            items.add(check(GHOST_READ_ON_ACTION, ZSettings.GHOST_READ_ON_ACTION, "Mark as read when I reply", "Отмечать, когда я отвечаю"));
        }
        items.add(check(GHOST_ONLINE, ZSettings.GHOST_ONLINE, "Don't show online", "Не показывать «в сети»"));
        items.add(check(GHOST_TYPING, ZSettings.GHOST_TYPING, "Don't show typing", "Не показывать «печатает»"));
        items.add(check(GHOST_STORIES, ZSettings.GHOST_STORIES, "View stories anonymously", "Смотреть истории незаметно"));
        items.add(UItem.asShadow(ZText.get(
                "Sending a message shows you online for a moment, then Zengram goes offline again.",
                "Отправка сообщения на мгновение показывает вас в сети, потом Zengram сразу уходит из неё.")));

        items.add(UItem.asHeader(ZText.get("Messages", "Сообщения")));
        items.add(check(KEEP_DELETED, ZSettings.KEEP_DELETED, "Keep deleted messages", "Сохранять удалённые"));
        items.add(check(KEEP_EDITS, ZSettings.KEEP_EDITS, "Keep the history of edits", "Сохранять историю правок"));
        items.add(UItem.asButton(CLEAR_HISTORY, ZText.get("Forget deleted marks and edits", "Забыть пометки и правки")));
        items.add(UItem.asShadow(ZText.get(
                "A deleted message stays in the chat with the mark \"deleted\". Hold an edited message to see its previous texts. Only messages that this phone has already received are kept. What you delete yourself is deleted.",
                "Удалённое сообщение остаётся в чате с пометкой «удалено». Чтобы увидеть прежний текст изменённого, зажмите его. Сохраняется только то, что телефон успел получить. То, что удаляете вы сами, удаляется.")));

        final int hidden = ZHiddenChats.list(currentAccount).size();
        items.add(UItem.asButton(HIDDEN_CHATS, ZText.get("Hidden chats", "Скрытые чаты"), hidden == 0 ? "" : String.valueOf(hidden)));
        final int cleaned = ZClean.count();
        items.add(UItem.asButton(CLEAN, ZText.get("Clean Telegram", "Чистый Telegram"), cleaned == 0 ? "" : ZText.get("hidden: ", "скрыто: ") + cleaned));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(ZText.get("Translation and voice", "Перевод и голос")));
        items.add(UItem.asButton(TRANSLATION, ZText.get("Translation of messages", "Перевод сообщений")));
        items.add(UItem.asButton(VOICE, ZText.get("Voice to text", "Голосовые в текст")));
        items.add(UItem.asShadow(ZText.get(
                "A bar with a button appears above a chat in another language. Voice messages are recognized on this phone and go nowhere: press \"→A\" next to one. The first time the phone downloads a language.",
                "Над чатом на чужом языке появляется кнопка перевода. Голосовые распознаются на самом телефоне и никуда не уходят: нажмите «→A» рядом с сообщением. В первый раз телефон скачает язык.")));

        items.add(UItem.asHeader(ZText.get("Theme", "Тема")));
        for (int i = 0; i < ZThemes.NAMES.length; i++) {
            items.add(UItem.asRadio(THEMES + i, ZThemes.title(ZThemes.NAMES[i])).setChecked(ZThemes.isCurrent(ZThemes.NAMES[i])));
        }
        if (ZThemes.isCurrent(ZThemes.RAIN)) {
            items.add(UItem.asButton(RAIN, ZText.get("Rain settings", "Настроить дождь")));
        }
        items.add(UItem.asButton(OTHER_THEMES, ZText.get("Telegram's themes", "Темы Telegram")));
        items.add(UItem.asShadow(null));
        if (ZThemes.isZenActive()) {
            items.add(UItem.asHeader(ZText.get("Chat background in ZEN", "Фон чата в ZEN")));
            items.add(UItem.asSlideView(new String[]{
                    ZText.get("Horizon", "Горизонт"), ZText.get("Waves", "Волны"), ZText.get("Nothing", "Ничего")
            }, ZWaterView.look(), ZWaterView::setLook));
            items.add(UItem.asShadow(null));
        }

        items.add(UItem.asHeader(ZText.get("Bypass of blocks", "Обход блокировок")));
        items.add(UItem.asCheck(BYPASS, ZText.get("Look for a way around blocks", "Искать путь в обход")).setChecked(ZBypass.isEnabled()));
        items.add(UItem.asButton(BYPASS_DOMAINS, ZText.get("My domains", "Свои домены")));
        items.add(UItem.asButton(BYPASS_CHECK, checking ? ZText.get("Checking…", "Проверяю…") : ZText.get("Check the bypass", "Проверить обход")));
        items.add(UItem.asShadow(ZText.get(
                "Zengram connects directly and, if the network is silent, goes other ways by itself. Calls can't go this way.",
                "Zengram подключается напрямую, а если сеть молчит, сам идёт другими путями. Звонки этим путём не идут.")));

        items.add(UItem.asHeader(ZText.get("Experimental", "Экспериментальное")));
        items.add(check(RUNES, ZSettings.RUNES, "Rune cipher", "Шифр рунами"));
        items.add(UItem.asShadow(ZText.get(
                "The lock and the secret word appear in the menu of a chat. In ordinary Telegram such messages look like runes, in Zengram on a phone or a computer like usual text. Without a secret word this is only a disguise.",
                "В меню чата появятся замок и секретное слово. В обычном Telegram такие сообщения выглядят рунами, а в Zengram на телефоне и компьютере обычным текстом. Без секретного слова это только маскировка.")));
        items.add(UItem.asShadow("Zengram " + ZUpdater.version()));

        items.add(UItem.asButton(UPDATE, ZText.get("Check for updates", "Проверить обновления"), ZUpdater.version()));
        items.add(UItem.asShadow(null));
    }

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true); // a theme is applied a moment after the tap and has settings of its own
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(false); // the counters of the inner pages
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case GHOST_ALL:
                ZGhost.setAll(!item.checked);
                break;
            case GHOST_READ: toggle(ZSettings.GHOST_READ); break;
            case GHOST_READ_ON_ACTION: toggle(ZSettings.GHOST_READ_ON_ACTION); break;
            case GHOST_ONLINE:
                toggle(ZSettings.GHOST_ONLINE);
                ZGhost.applyOnline();
                break;
            case GHOST_TYPING: toggle(ZSettings.GHOST_TYPING); break;
            case GHOST_STORIES: toggle(ZSettings.GHOST_STORIES); break;
            case KEEP_DELETED: toggle(ZSettings.KEEP_DELETED); break;
            case KEEP_EDITS: toggle(ZSettings.KEEP_EDITS); break;
            case RUNES: toggle(ZSettings.RUNES); break;
            case CLEAR_HISTORY: askClear(); return;
            case HIDDEN_CHATS: presentFragment(new ZHiddenChatsActivity()); return;
            case UPDATE:
                if (getParentActivity() instanceof LaunchActivity) {
                    ((LaunchActivity) getParentActivity()).checkAppUpdate(true, null);
                }
                return;
            case RAIN: presentFragment(new ZRainActivity()); return;
            case CLEAN: presentFragment(new ZCleanActivity()); return;
            case TRANSLATION: presentFragment(new LanguageSelectActivity()); return;
            case VOICE: presentFragment(new SpeechSettingsActivity()); return;
            case BYPASS: ZBypass.setEnabled(!ZBypass.isEnabled()); break;
            case BYPASS_DOMAINS: askDomains(); return;
            case BYPASS_CHECK: checkBypass(); break;
            case OTHER_THEMES: presentFragment(new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC)); return;
            default:
                if (item.id >= THEMES && item.id < THEMES + ZThemes.NAMES.length) {
                    ZThemes.select(this, ZThemes.NAMES[item.id - THEMES], view);
                    break;
                }
                return;
        }
        listView.adapter.update(true);
    }

    private static void toggle(String key) {
        ZSettings.set(key, !ZSettings.is(key));
    }

    private void askClear() {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(ZText.get("Forget marks and edits?", "Забыть пометки и правки?"));
        builder.setMessage(ZText.get(
                "The marks \"deleted\" and previous texts of messages will be removed from this phone.",
                "Пометки «удалено» и прежние тексты сообщений исчезнут с этого телефона."));
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), (dialog, which) -> ZHistory.clear());
        showDialog(builder.create());
    }

    private void askDomains() {
        ZDialogs.askText(
                this,
                ZText.get("My domains", "Свои домены"),
                ZText.get(
                        "Your own domain on Cloudflare or a Worker. Several are separated by spaces. Leave it empty to use only the ways of Zengram.",
                        "Ваш домен на Cloudflare или Worker. Несколько пишутся через пробел. Оставьте пустым, чтобы ходить только путями Zengram."),
                "example.com",
                ZBypass.getDomains(),
                true,
                value -> {
                    ZBypass.setDomains(value.trim());
                    listView.adapter.update(true);
                });
    }

    private void checkBypass() {
        if (checking) {
            return;
        }
        checking = true;
        new Thread(() -> {
            final int[] servers = {1, 2, 3, 4, 5};
            final String[] lines = new String[servers.length];
            final CountDownLatch left = new CountDownLatch(servers.length);
            for (int i = 0; i < servers.length; i++) {
                final int index = i;
                new Thread(() -> {
                    try {
                        lines[index] = checkServer(servers[index]);
                    } finally {
                        left.countDown();
                    }
                }, "ZengramCheck").start();
            }
            try {
                left.await();
            } catch (InterruptedException ignore) {
            }
            final StringBuilder text = new StringBuilder("Zengram Android ").append(ZUpdater.version());
            for (String line : lines) {
                text.append('\n').append(line);
            }
            AndroidUtilities.runOnUIThread(() -> {
                checking = false;
                if (isFinished || getParentActivity() == null) {
                    return;
                }
                listView.adapter.update(true);
                ZDialogs.showText(this, ZText.get("Check of the bypass", "Проверка обхода"), text);
            });
        }, "ZengramCheck").start();
    }

    private static String checkServer(int dc) {
        final StringBuilder line = new StringBuilder("DC").append(dc).append(':');
        final List<WsRoute> routes = ZBypass.routes(dc, false);
        for (WsRoute route : routes) {
            line.append(route == routes.get(0) ? " " : ", ").append(route.id).append(' ');
            try {
                line.append(ZBypass.probe(route, dc, false)).append(" ms");
            } catch (Exception e) {
                line.append(e.getMessage());
            }
            final int speed = ZBypass.speed(route, dc);
            if (speed > 0) {
                line.append(' ').append(speed).append(" KB/s");
            }
        }
        return line.append(", first ").append(ZBypass.firstRoute(dc)).toString();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
