package org.telegram.zengram;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.ArrayList;
import java.util.Random;

/** Only the drawing of the rain, it knows nothing about chats. The numbers are the ones of Zengram for desktop. */
final class ZRainField {

    /** The top of a message, drops can break on it. The covered part is right under another message and gets no drops. */
    static final class Edge {
        float left, right, top, bottom, coveredLeft, coveredRight;
    }

    private static final float MARGIN = 60f;
    private static final float AREA_PER_DROP = 720f;
    private static final int MAX_DROPS = 1200;
    private static final int MAX_SPLASHES = 120;
    private static final float MAX_OPACITY = 0.62f;
    private static final int SHADES = 16;
    private static final float BOLT_LIVES = 2.5f;
    private static final float GUST_LIVES = 3.5f;
    // A streak appears from nothing, is the brightest near the tip and melts there.
    private static final float[] PARTS = {0f, 0.25f, 0.5f, 0.75f, 0.94f, 1f};
    private static final float[] BRIGHT = {0.12f, 0.36f, 0.68f, 0.97f, 0.6f};

    private static final class Drop {
        float order, depth, x, y;
        boolean breaks;
    }

    private static final class Splash {
        float x, y, speedX, speedY, opacity, lives, passed;
    }

    private static final class Branch {
        float[] points;
        float width, opacity, starts;
    }

    private static final class Bolt {
        final ArrayList<Branch> branches = new ArrayList<>();
        float passed;
    }

    private static final class Gust {
        float power, passed;
    }

    private static final class Lines {
        float[] points = new float[256];
        int count;

        void add(float x1, float y1, float x2, float y2) {
            if (count + 4 > points.length) {
                points = java.util.Arrays.copyOf(points, points.length * 2);
            }
            points[count++] = x1;
            points[count++] = y1;
            points[count++] = x2;
            points[count++] = y2;
        }
    }

    private final Random random = new Random();
    private final ArrayList<Drop> drops = new ArrayList<>();
    private final ArrayList<Splash> splashes = new ArrayList<>();
    private final ArrayList<Bolt> bolts = new ArrayList<>();
    private final ArrayList<Gust> gusts = new ArrayList<>();
    private final Lines[] lines = new Lines[SHADES];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float width, height, unit = 1f;
    private float slant, density, length, speed, strength;
    private boolean started;

    ZRainField() {
        for (int i = 0; i < SHADES; i++) {
            lines[i] = new Lines();
        }
        paint.setStyle(Paint.Style.STROKE);
    }

    private float random(float from, float till) {
        return from + (till - from) * random.nextFloat();
    }

    boolean isEmpty() {
        return strength < 0.002f && splashes.isEmpty() && bolts.isEmpty();
    }

    void clear() {
        drops.clear();
        splashes.clear();
        bolts.clear();
        gusts.clear();
        width = height = strength = 0;
        started = false;
        for (Lines shade : lines) {
            shade.count = 0;
        }
    }

    void gust(float power) {
        final Gust gust = new Gust();
        gust.power = power;
        gusts.add(gust);
    }

    void strike() {
        if (width <= 0 || height <= 0) {
            return;
        }
        final Bolt bolt = new Bolt();
        final float left = width * random(0.12f, 0.88f);
        final Branch main = new Branch();
        main.points = jagged(left, -6 * unit, left + width * random(-0.16f, 0.16f), height * random(0.42f, 0.66f), Math.min(46 * unit, width * 0.07f));
        main.width = 1.25f;
        main.opacity = 1f;
        bolt.branches.add(main);
        final int points = main.points.length / 2;
        for (int i = 0, count = 2 + random.nextInt(3); i < count; i++) {
            final int index = (int) (random(0.15f, 0.75f) * points);
            final float x = main.points[index * 2], y = main.points[index * 2 + 1];
            final float size = height * random(0.1f, 0.24f);
            final Branch branch = new Branch();
            branch.points = jagged(x, y, x + (random.nextBoolean() ? size : -size) * random(0.5f, 1f), y + size * random(0.6f, 1f), size * 0.13f);
            branch.width = 0.8f;
            branch.opacity = 0.55f;
            branch.starts = index / (float) points;
            bolt.branches.add(branch);
        }
        bolts.add(bolt);
    }

    private float[] jagged(float x1, float y1, float x2, float y2, float shift) {
        float[] result = {x1, y1, x2, y2};
        for (int i = 0; i < 6; i++) {
            final int count = result.length / 2;
            final float[] next = new float[(count * 2 - 1) * 2];
            next[0] = result[0];
            next[1] = result[1];
            for (int j = 1, to = 2; j < count; j++) {
                next[to++] = (result[j * 2 - 2] + result[j * 2]) / 2 + random(-shift, shift);
                next[to++] = (result[j * 2 - 1] + result[j * 2 + 1]) / 2 + random(-shift, shift) * 0.35f;
                next[to++] = result[j * 2];
                next[to++] = result[j * 2 + 1];
            }
            result = next;
            shift *= 0.52f;
        }
        return result;
    }

    private void restart(Drop drop) {
        final float margin = MARGIN * unit;
        drop.depth = random.nextFloat();
        drop.breaks = random.nextFloat() < 0.75f;
        drop.x = random(-margin, width + margin);
        drop.y = -random(0, 90 * unit);
    }

    private void resize(float width, float height, float unit) {
        if (this.width == width && this.height == height && this.unit == unit) {
            return;
        }
        this.width = width;
        this.height = height;
        this.unit = unit;
        final int count = Math.max(0, Math.min(MAX_DROPS, (int) (width * height / (AREA_PER_DROP * unit * unit))));
        while (drops.size() > count) {
            drops.remove(drops.size() - 1);
        }
        while (drops.size() < count) {
            final Drop drop = new Drop();
            restart(drop);
            drop.y = random(-MARGIN * unit, height + MARGIN * unit);
            drops.add(drop);
        }
        for (int i = 0; i < count; i++) {
            drops.get(i).order = (i + 0.5f) / count; // falls while it is less than the strength
        }
    }

    private static float ease(float pace, float seconds) {
        return 1f - (float) Math.exp(-pace * seconds);
    }

    void advance(float width, float height, float unit, ZRain.Weather weather, float density, float strength, float pace, ArrayList<Edge> edges, int edgesCount, float seconds) {
        resize(width, height, unit);
        for (Lines shade : lines) {
            shade.count = 0;
        }
        if (width <= 0 || height <= 0) {
            return;
        }
        final float change = started ? ease(1.8f, seconds) : 1f;
        started = true;
        slant += (weather.slant - slant) * change;
        this.density += (density - this.density) * change;
        length += (weather.length - length) * change;
        speed += (weather.speed - speed) * change;
        this.strength += (strength - this.strength) * ease(pace, seconds);

        float gust = 0;
        for (int i = gusts.size() - 1; i >= 0; i--) {
            final Gust entry = gusts.get(i);
            entry.passed += seconds;
            gust += entry.power * (entry.passed < 0.22f ? entry.passed / 0.22f : (float) Math.exp(-(entry.passed - 0.22f) / 0.55f));
            if (entry.passed >= GUST_LIVES) {
                gusts.remove(i);
            }
        }
        gust = Math.min(gust, 1.15f);
        final float lean = slant + gust;
        final float margin = MARGIN * unit, span = width + 2 * margin;
        final float fast = speed * (0.8f + 0.55f * this.strength) * (1 + gust * 0.35f) * unit;
        final float shownStrength = (float) Math.pow(this.strength, 1.05) * this.density;
        final float shownLength = length * (0.75f + 0.4f * this.strength) * unit;
        for (int i = 0, count = drops.size(); i < count; i++) {
            final Drop drop = drops.get(i);
            final float shown = Math.max(0, Math.min(1, (shownStrength - drop.order) * 50));
            final float path = (95 + drop.depth * 225) * fast * seconds;
            final float wasY = drop.y;
            drop.x -= lean * path;
            drop.y += path;
            if (drop.x < -margin) {
                drop.x += span;
            } else if (drop.x > width + margin) {
                drop.x -= span;
            }
            final float size = (12 + drop.depth * drop.depth * 38) * shownLength;
            if (drop.y - size > height || shown > 0.3f && drop.breaks && drop.depth > 0.2f && breaks(drop, wasY, lean, edges, edgesCount)) {
                restart(drop);
            } else if (shown > 0) {
                addStreak(drop, lean * size, size, shown);
            }
        }
        for (int i = splashes.size() - 1; i >= 0; i--) {
            final Splash splash = splashes.get(i);
            splash.passed += seconds;
            if (splash.passed >= splash.lives) {
                splashes.remove(i);
                continue;
            }
            final float t = splash.passed, fall = 150 * unit;
            final float x = splash.x + splash.speedX * t;
            final float y = Math.min(splash.y, splash.y + splash.speedY * t + fall * t * t);
            add(splash.opacity * (1 - t / splash.lives), x, y, x + splash.speedX * 0.045f, y + (splash.speedY + 2 * fall * t) * 0.045f);
        }
        for (int i = bolts.size() - 1; i >= 0; i--) {
            if ((bolts.get(i).passed += seconds) >= BOLT_LIVES) {
                bolts.remove(i);
            }
        }
    }

    private boolean breaks(Drop drop, float wasY, float lean, ArrayList<Edge> edges, int count) {
        final float inset = 5 * unit;
        for (int i = 0; i < count; i++) {
            final Edge edge = edges.get(i);
            if (edge.top < 0 || wasY >= edge.top || drop.y < edge.top || drop.x < edge.left + inset || drop.x > edge.right - inset
                    || edge.coveredRight > edge.coveredLeft && drop.x > edge.coveredLeft && drop.x < edge.coveredRight) {
                continue;
            }
            for (int j = drop.depth > 0.6f ? 4 : 3; j > 0 && splashes.size() < MAX_SPLASHES; j--) {
                final Splash splash = new Splash();
                splash.x = drop.x;
                splash.y = edge.top - unit;
                splash.speedX = (random(-40, 40) - lean * 30) * unit;
                splash.speedY = -random(30, 72) * unit;
                splash.opacity = 0.4f + drop.depth * 0.6f;
                splash.lives = random(0.32f, 0.55f);
                splashes.add(splash);
            }
            return true;
        }
        return false;
    }

    private void addStreak(Drop drop, float tailX, float tailY, float shown) {
        final float opacity = (0.065f + (float) Math.pow(drop.depth, 1.6) * 0.34f) * shown;
        for (int i = 0; i < BRIGHT.length; i++) {
            final float from = 1 - PARTS[i], till = 1 - PARTS[i + 1];
            add(opacity * BRIGHT[i], drop.x + tailX * from, drop.y - tailY * from, drop.x + tailX * till, drop.y - tailY * till);
        }
    }

    private void add(float opacity, float x1, float y1, float x2, float y2) {
        if (opacity > 0.012f) {
            lines[Math.min((int) (opacity / MAX_OPACITY * SHADES), SHADES - 1)].add(x1, y1, x2, y2);
        }
    }

    void draw(Canvas canvas, int color) {
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i < bolts.size(); i++) {
            drawBolt(canvas, bolts.get(i));
        }
        paint.setStrokeCap(Paint.Cap.BUTT);
        for (int i = 0; i < SHADES; i++) {
            if (lines[i].count > 0) {
                final float part = (i + 0.6f) / SHADES;
                paint.setColor(color);
                paint.setAlpha(Math.round(Color.alpha(color) * part * MAX_OPACITY));
                paint.setStrokeWidth((0.8f + part * 0.75f) * unit);
                canvas.drawLines(lines[i].points, 0, lines[i].count, paint);
            }
        }
    }

    private void drawBolt(Canvas canvas, Bolt bolt) {
        final float t = bolt.passed; // a bright moment, a short dip, then it fades
        final float light = Math.min(1, t < 0.05f ? t / 0.05f : t < 0.13f ? 1 - (t - 0.05f) * 5 : t < 0.2f ? 0.6f + (t - 0.13f) * 4 : 0.88f * (float) Math.exp(-(t - 0.2f) / 0.42f));
        if (light < 0.004f) {
            return;
        }
        final float grown = Math.min(t / 0.07f, 1);
        for (Branch branch : bolt.branches) {
            final int points = branch.points.length / 2;
            final int count = (int) Math.ceil(points * Math.max(0, Math.min(1, (grown - branch.starts) / (1 - branch.starts))));
            if (count < 2) {
                continue;
            }
            path.rewind();
            path.moveTo(branch.points[0], branch.points[1]);
            for (int i = 1; i < count; i++) {
                path.lineTo(branch.points[i * 2], branch.points[i * 2 + 1]);
            }
            final float opacity = branch.opacity * light;
            paint.setColor(0xffbecee6);
            paint.setAlpha(Math.round(255 * opacity * 0.16f));
            paint.setStrokeWidth(branch.width * 3.5f * unit);
            canvas.drawPath(path, paint);
            paint.setColor(0xffe2e9f3);
            paint.setAlpha(Math.round(255 * opacity * 0.95f));
            paint.setStrokeWidth(branch.width * unit);
            canvas.drawPath(path, paint);
        }
    }
}
