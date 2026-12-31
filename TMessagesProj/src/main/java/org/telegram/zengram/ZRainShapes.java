package org.telegram.zengram;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;

/** Small things that look like rain in the rain theme. False: draw the usual ones. */
public final class ZRainShapes {

    private static final long PERIOD = 1500;
    private static final long DELAY = 300;

    private static final Paint tail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF rect = new RectF();
    private static final Matrix matrix = new Matrix();
    private static LinearGradient gradient;
    private static int gradientColor;

    private ZRainShapes() {}

    /** Three drops fall in turn, instead of the dots of "typing". The place is the one of the dots: x is their left, y is their middle. */
    public static boolean drawTyping(Canvas canvas, float x, float y, Paint paint) {
        if (!ZRain.isTheme() || !ZRain.on(ZRain.TYPING)) {
            return false;
        }
        final float unit = AndroidUtilities.density * 0.6f;
        final float length = 8 * unit, top = y - 8 * unit, bottom = y + 6 * unit;
        final int color = paint.getColor(), alpha = paint.getAlpha();
        if (gradient == null || gradientColor != color) {
            gradientColor = color;
            gradient = new LinearGradient(0, 0, 0, 1, color & 0xffffff, color | 0xff000000, Shader.TileMode.CLAMP);
        }
        for (int i = 0; i < 3; i++) {
            final float part = (SystemClock.elapsedRealtime() + PERIOD - i * DELAY) % PERIOD / (float) PERIOD;
            final float center = x + AndroidUtilities.density * (3 + i * 6);
            if (part < 0.48f) {
                final float fall = Math.min(part / 0.45f, 1);
                final float tip = top + length + fall * fall * (bottom - top - length);
                matrix.setScale(1, length);
                matrix.postTranslate(0, tip - length);
                gradient.setLocalMatrix(matrix);
                tail.setShader(gradient);
                tail.setAlpha((int) (alpha * Math.min(part / 0.15f, 1)));
                rect.set(center - unit, tip - length, center + unit, tip);
                canvas.drawRoundRect(rect, unit, unit, tail);
            } else if (part < 0.8f) {
                final float spread = (part - 0.48f) / 0.32f;
                final float width = (2.5f + 5.5f * spread) * unit;
                paint.setAlpha((int) (alpha * 0.8f * (1 - spread)));
                rect.set(center - width / 2, bottom - unit, center + width / 2, bottom + unit);
                canvas.drawOval(rect, paint);
                paint.setAlpha(alpha);
            }
        }
        return true;
    }

    /** A slanted streak with a sharp top, a piece of a voice message. The height goes up and down from the middle. */
    public static boolean addStreak(Path path, float x, float middle, float height) {
        if (!ZRain.isTheme()) {
            return false;
        }
        final float unit = AndroidUtilities.density;
        final float width = 2 * unit, half = height + unit, lean = half * 2 * 0.12f;
        path.moveTo(x + lean + width * 0.35f, middle - half);
        path.lineTo(x + width, middle + half);
        path.lineTo(x, middle + half);
        path.close();
        return true;
    }
}
