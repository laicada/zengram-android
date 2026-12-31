package org.telegram.zengram;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Cells.ChatMessageCell;

import java.util.ArrayList;

/** The rain between the background of a chat and its messages. Draws only itself, nothing else is redrawn with it. */
public final class ZRainView extends View implements ZBackground, NotificationCenter.NotificationCenterDelegate {

    /** The number of characters in the message field. */
    public interface Typed {
        int length();
    }

    private static final long MIN_STEP = 12; // not more often on fast screens
    private static final long MAX_STEP = 100;
    private static final long TYPED_HOLD = 1500;
    private static final long BOLT_INTERVAL = 7000;
    private static final long SURE_BOLT_INTERVAL = 1500; // mentions, replies
    private static final float COVERED_BELOW = 14f; // nothing falls into smaller gaps
    private static final float CALM = 0.65f;
    private static final int COLOR = 0xffcdd4dd;

    private final int account;
    private final long dialogId;
    private final ViewGroup messages;
    private final Typed typed;
    private final ZRain.Weather weather;
    private final ZRainField field = new ZRainField();
    private final ArrayList<ZRainField.Edge> edges = new ArrayList<>();
    private final Utilities.Callback<Boolean> powerSaver = applied -> invalidate();
    private int edgesCount;
    private long ticked, typedAt, struck;
    private int typedLength = -1;
    private boolean active;
    private String waveformOf;
    private byte[] waveform;
    private int waveformMax;

    public ZRainView(Context context, int account, long dialogId, ViewGroup messages, Typed typed) {
        super(context);
        this.account = account;
        this.dialogId = dialogId;
        this.messages = messages;
        this.typed = typed;
        weather = ZRain.weather(account, dialogId, ChatObject.isChannel(org.telegram.messenger.MessagesController.getInstance(account).getChat(-dialogId)));
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** False while the chat isn't on the screen. */
    public void setActive(boolean active) {
        if (this.active != active) {
            this.active = active;
            ticked = 0;
        }
        invalidate(); // the theme could have changed meanwhile
    }

    /** New messages at the bottom of the chat. */
    public void onMessages(ArrayList<MessageObject> list) {
        if (!active || ticked == 0 || !ZRain.falls() || list == null) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final MessageObject message = list.get(i);
            if (message == null || message.messageOwner == null || message.messageOwner.action != null) {
                continue;
            }
            if (message.isOutOwner()) {
                if (ZRain.on(ZRain.GUST)) {
                    final int length = message.messageOwner.message == null ? 0 : ZRunes.text(account, message.messageOwner).length();
                    field.gust(0.3f + 0.7f * Math.min(1f, length / 110f));
                }
            } else if (strikes(message)) {
                field.strike();
            }
        }
    }

    private boolean strikes(MessageObject message) {
        if (!ZRain.on(ZRain.BOLT)) {
            return false;
        }
        final long now = SystemClock.elapsedRealtime();
        final boolean sure = message.messageOwner.mentioned || message.replyMessageObject != null && message.replyMessageObject.isOutOwner();
        if (struck != 0 && now - struck < (sure ? SURE_BOLT_INTERVAL : BOLT_INTERVAL)
                || !sure && Utilities.random.nextInt(100) >= ZRain.boltChance()) {
            return false;
        }
        struck = now;
        return true;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        LiteMode.addOnPowerSaverAppliedListener(powerSaver);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        LiteMode.removeOnPowerSaverAppliedListener(powerSaver);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        invalidate(); // the rain starts with its theme, while the chat is open too
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || !ZRain.falls()) {
            if (!field.isEmpty() || ticked != 0) {
                field.clear();
                ticked = 0;
            }
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        if (ticked == 0 || now - ticked >= MIN_STEP) {
            tick(now);
        }
        field.draw(canvas, COLOR);
        postInvalidateOnAnimation();
    }

    private void tick(long now) {
        final float own = ZRain.ownStrength();
        float strength = own >= 0 ? own : weather.strengthAt(System.currentTimeMillis() / 1000.);
        float pace = 1f;
        final float voice = ZRain.on(ZRain.VOICE) ? voiceStrength() : -1;
        if (voice >= 0) {
            strength = voice;
            pace = 7f;
        } else if (isTyping(now)) {
            strength *= CALM;
            pace = 3f;
        }
        if (ZRain.on(ZRain.HITS)) {
            collectEdges();
        } else {
            edgesCount = 0;
        }
        final long passed = ticked == 0 ? MIN_STEP : Math.min(now - ticked, MAX_STEP);
        ticked = now;
        field.advance(getWidth(), getHeight(), AndroidUtilities.density, weather, own >= 0 ? 1f : weather.density, strength, pace, edges, edgesCount, passed / 1000f);
    }

    private boolean isTyping(long now) {
        final int length = typed.length();
        if (length != typedLength) {
            typedAt = typedLength >= 0 && length > 0 ? now : 0; // a draft is not typing
            typedLength = length;
        }
        return typedAt != 0 && now - typedAt < TYPED_HOLD && ZRain.on(ZRain.CALM);
    }

    private void collectEdges() {
        edgesCount = 0;
        final float shiftX = messages.getX() - getX(), shiftY = messages.getY() - getY();
        for (int i = 0, count = messages.getChildCount(); i < count; i++) {
            final View child = messages.getChildAt(i);
            if (!(child instanceof ChatMessageCell) || child.getVisibility() != VISIBLE) {
                continue;
            }
            final ChatMessageCell cell = (ChatMessageCell) child;
            if (edges.size() == edgesCount) {
                edges.add(new ZRainField.Edge());
            }
            final ZRainField.Edge edge = edges.get(edgesCount++);
            edge.left = shiftX + cell.getX() + cell.getBackgroundDrawableLeft();
            edge.right = shiftX + cell.getX() + cell.getBackgroundDrawableRight();
            edge.top = shiftY + cell.getY() + cell.getBackgroundDrawableTop();
            edge.bottom = shiftY + cell.getY() + cell.getBackgroundDrawableBottom();
            edge.coveredLeft = edge.coveredRight = 0;
        }
        // The list keeps its children in any order. Only a few are on the screen.
        final float closer = COVERED_BELOW * AndroidUtilities.density;
        for (int i = 0; i < edgesCount; i++) {
            final ZRainField.Edge edge = edges.get(i);
            for (int j = 0; j < edgesCount; j++) {
                final ZRainField.Edge above = edges.get(j);
                if (j != i && above.top < edge.top && Math.abs(edge.top - above.bottom) < closer) {
                    edge.coveredLeft = above.left;
                    edge.coveredRight = above.right;
                }
            }
        }
    }

    /** Louder: denser, a pause: almost nothing. Below zero when no voice message of this chat is playing. */
    private float voiceStrength() {
        final MessageObject message = MediaController.getInstance().getPlayingMessageObject();
        if (message == null || !message.isVoice() || message.getDialogId() != dialogId || message.currentAccount != account || MediaController.getInstance().isMessagePaused()) {
            return -1;
        }
        final String key = message.getDialogId() + "_" + message.getId();
        if (!key.equals(waveformOf)) {
            waveformOf = key;
            waveform = message.getWaveform();
            waveformMax = 0;
            for (int i = 0; i < levels(); i++) {
                waveformMax = Math.max(waveformMax, level(i));
            }
        }
        if (waveformMax == 0) {
            return -1;
        }
        final float loud = level(Math.max(0, Math.min(levels() - 1, (int) (message.audioProgress * levels())))) / (float) waveformMax;
        return loud < 0.08f ? 0.025f : 0.3f + 0.75f * loud;
    }

    private int levels() {
        return waveform == null ? 0 : waveform.length * 8 / 5;
    }

    /** Five bits each. */
    private int level(int index) {
        final int bit = index * 5, at = bit / 8;
        final int pair = waveform[at] & 0xff | (at + 1 < waveform.length ? (waveform[at + 1] & 0xff) << 8 : 0);
        return pair >> bit % 8 & 31;
    }
}
