package org.telegram.zengram;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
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

/** The background of a chat in the ZEN themes: a line of light over dark water or waves, as in Zengram for desktop. */
public final class ZWaterView extends View implements ZBackground, NotificationCenter.NotificationCenterDelegate {

    public static final int HORIZON = 0;
    public static final int WAVES = 1;
    public static final int NOTHING = 2;
    private static final String LOOK = "zen_background";

    private static final int WAVES_DOWNSCALE = 6;
    private static final double WAVES_OPACITY = 0.11;
    private static final long WAVES_FRAME = 45;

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
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private Bitmap waves;
    private int[] pixels;
    private double[] columns;
    private int shownWidth, shownColor;
    private boolean active;

    public ZWaterView(Context context) {
        super(context);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public static int look() {
        return Math.max(HORIZON, Math.min(NOTHING, ZSettings.preferences().getInt(LOOK, HORIZON)));
    }

    public static void setLook(int look) {
        ZSettings.preferences().edit().putInt(LOOK, look).apply();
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
        final int width = getWidth(), look = look();
        if (width <= 0 || getHeight() <= 0 || look == NOTHING || !ZThemes.isZenActive() || !isPlainWallpaper()) {
            return;
        }
        final int color = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText6) | 0xff000000;
        final boolean moves = active && !LiteMode.isPowerSaverApplied();
        final double seconds = moves ? SystemClock.elapsedRealtime() / 1000. : 0;
        if (look == WAVES) {
            drawWaves(canvas, color, seconds);
        } else {
            drawHorizon(canvas, color, seconds);
        }
        if (moves) {
            postInvalidateDelayed(look == WAVES ? WAVES_FRAME : FRAME);
        }
    }

    private void drawWaves(Canvas canvas, int color, double seconds) {
        final float step = WAVES_DOWNSCALE * AndroidUtilities.density;
        final int width = Math.max((int) (getWidth() / step), 1), height = Math.max((int) (getHeight() / step), 1);
        if (waves == null || waves.getWidth() != width || waves.getHeight() != height) {
            waves = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            pixels = new int[width * height];
            columns = new double[width * 4];
        }
        // sin(column + row) is computed from the parts, without a sine per pixel.
        for (int x = 0; x < width; x++) {
            final double fx = x / (double) height;
            final double a = fx * 7 + seconds * 0.35, b = Math.sin(fx * 4 + seconds * 0.2);
            columns[x * 4] = Math.sin(a);
            columns[x * 4 + 1] = Math.cos(a);
            columns[x * 4 + 2] = Math.sin(b);
            columns[x * 4 + 3] = Math.cos(b);
        }
        final int rgb = color & 0x00ffffff;
        for (int y = 0, i = 0; y < height; y++) {
            final double fy = y / (double) height;
            final double strength = (0.2 + 0.8 * fy * fy) * WAVES_OPACITY * 255;
            final double a = Math.sin(fy * 11 - seconds * 0.5) * 1.5, b = fy * (24 + fy * 18) - seconds * 0.8;
            final double sinA = Math.sin(a), cosA = Math.cos(a), sinB = Math.sin(b), cosB = Math.cos(b);
            for (int x = 0; x < width; x++) {
                final double value = Math.max(0, (columns[x * 4] * cosA + columns[x * 4 + 1] * sinA)
                        * (columns[x * 4 + 2] * cosB + columns[x * 4 + 3] * sinB));
                pixels[i++] = (int) Math.round(value * value * value * strength) << 24 | rgb;
            }
        }
        waves.setPixels(pixels, 0, width, 0, 0, width, height);
        bounds.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(waves, null, bounds, picture);
    }

    private void drawHorizon(Canvas canvas, int color, double seconds) {
        final int width = getWidth();
        final float radius = width * GLOW_WIDTH;
        if (shownWidth != width || shownColor != color) {
            shownWidth = width;
            shownColor = color;
            final int clear = color & 0x00ffffff;
            glow.setShader(new RadialGradient(0, 0, radius, ColorUtils.setAlphaComponent(color, Math.round(255 * GLOW_OPACITY)), clear, Shader.TileMode.CLAMP));
            line.setShader(new LinearGradient(0, 0, width, 0,
                    new int[]{clear, ColorUtils.setAlphaComponent(color, Math.round(255 * LINE_OPACITY)), clear}, null, Shader.TileMode.CLAMP));
        }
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
