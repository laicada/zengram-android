package org.telegram.zengram;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.NotificationCenter;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

/** The background of a chat in the ZEN themes: a thin line of light over dark water, as in Zengram for desktop. */
public final class ZHorizonView extends View implements ZBackground, NotificationCenter.NotificationCenterDelegate {

    private static final float LEVEL = 0.2f;
    private static final float LINE_WIDTH = 1.2f;
    private static final float LINE_OPACITY = 0.55f;
    private static final float GLOW_OPACITY = 0.2f;
    private static final float GLOW_WIDTH = 0.54f;
    private static final float GLOW_SQUASH = 0.16f;
    private static final float GLOW_MAX_HEIGHT = 72f;
    private static final long FRAME = 80; // the light changes slowly

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint();
    private int shownWidth, shownColor;
    private boolean active;

    public ZHorizonView(Context context) {
        super(context);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** False while the chat isn't on the screen. */
    public void setActive(boolean active) {
        this.active = active;
        invalidate();
    }

    /** A picture or a pattern chosen as the wallpaper stays as it is. */
    private boolean isPlainWallpaper() {
        if (!(getParent() instanceof SizeNotifierFrameLayout)) {
            return true;
        }
        final Drawable wallpaper = ((SizeNotifierFrameLayout) getParent()).getBackgroundImage();
        return !(wallpaper instanceof BitmapDrawable)
                && !(wallpaper instanceof MotionBackgroundDrawable && ((MotionBackgroundDrawable) wallpaper).hasPattern());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        if (width <= 0 || !ZThemes.isZenActive() || !isPlainWallpaper()) {
            return;
        }
        final float radius = width * GLOW_WIDTH;
        final int color = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText6) | 0xff000000;
        if (shownWidth != width || shownColor != color) {
            shownWidth = width;
            shownColor = color;
            final int clear = color & 0x00ffffff;
            glow.setShader(new RadialGradient(0, 0, radius, ColorUtils.setAlphaComponent(color, Math.round(255 * GLOW_OPACITY)), clear, Shader.TileMode.CLAMP));
            line.setShader(new LinearGradient(0, 0, width, 0,
                    new int[]{clear, ColorUtils.setAlphaComponent(color, Math.round(255 * LINE_OPACITY)), clear}, null, Shader.TileMode.CLAMP));
        }
        final boolean moves = active && !LiteMode.isPowerSaverApplied();
        final double seconds = moves ? SystemClock.elapsedRealtime() / 1000. : 0;
        final int light = (int) Math.round(255 * (0.75 + 0.25 * Math.sin(0.5 * seconds)));
        glow.setAlpha(light);
        line.setAlpha(light);

        final float level = getHeight() * LEVEL;
        canvas.save();
        canvas.translate(width / 2f, level);
        canvas.scale(1f, Math.min(radius * GLOW_SQUASH, GLOW_MAX_HEIGHT * AndroidUtilities.density) / radius);
        canvas.drawCircle(0, 0, radius, glow);
        canvas.restore();
        final float half = LINE_WIDTH * AndroidUtilities.density / 2f;
        canvas.drawRect(0, level - half, width, level + half, line);
        if (moves) {
            postInvalidateDelayed(FRAME);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        invalidate();
    }
}
