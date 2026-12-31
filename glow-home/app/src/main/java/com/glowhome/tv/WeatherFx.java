package com.glowhome.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * Animated weather drawn over the background photo (under the buttons and apps):
 * rain streaks, falling snow, storm flashes, drifting fog, a soft sun shimmer on clear
 * days and twinkling stars on clear nights. Kept light so it never gets in the way.
 */
class WeatherFx extends View {

    enum Kind { NONE, SUN, NIGHT, CLOUDS, FOG, RAIN, STORM, SNOW }

    private static final int MAX = 160;

    private final Random rnd = new Random();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] x = new float[MAX], y = new float[MAX], v = new float[MAX], s = new float[MAX], ph = new float[MAX];
    private Kind kind = Kind.NONE;
    private int count;
    private long last;
    private float t;           // seconds since start
    private float flash;       // lightning brightness 0..1
    private float nextFlash = 6f;
    private boolean running;
    private int frames;

    WeatherFx(Context c) {
        super(c);
        setWillNotDraw(false);
        // Keep the drawn effect in a GPU texture: between redraws it costs a single quad.
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** Maps an Open-Meteo/WMO weather code to an effect. */
    static Kind fromCode(int code, boolean day) {
        if (code == 0) return day ? Kind.SUN : Kind.NIGHT;
        if (code <= 2) return day ? Kind.SUN : Kind.NIGHT;
        if (code == 3) return Kind.CLOUDS;
        if (code == 45 || code == 48) return Kind.FOG;
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return Kind.RAIN;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return Kind.SNOW;
        if (code >= 95) return Kind.STORM;
        return Kind.NONE;
    }

    void setKind(Kind k) {
        if (k == kind) return;
        kind = k;
        seeded = false;
        invalidate();
    }

    void setRunning(boolean on) {
        running = on;
        last = 0;
        if (on) postInvalidateOnAnimation();
    }

    private boolean seeded;

    private void seed() {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        switch (kind) {
            case RAIN: count = 110; break;
            case STORM: count = 150; break;
            case SNOW: count = 90; break;
            case NIGHT: count = 70; break;
            case FOG: count = 6; break;
            case CLOUDS: count = 5; break;
            default: count = 0;
        }
        for (int i = 0; i < count; i++) {
            x[i] = rnd.nextFloat() * w;
            y[i] = rnd.nextFloat() * h;
            ph[i] = rnd.nextFloat() * 6.28f;
            switch (kind) {
                case RAIN: case STORM:
                    v[i] = h * (0.9f + rnd.nextFloat() * 0.6f);      // px per second
                    s[i] = Ui.dp(getContext(), 14 + rnd.nextFloat() * 16); // streak length
                    break;
                case SNOW:
                    v[i] = h * (0.04f + rnd.nextFloat() * 0.06f);
                    s[i] = Ui.dp(getContext(), 1.5f + rnd.nextFloat() * 2.5f);
                    break;
                case NIGHT:
                    y[i] = rnd.nextFloat() * h * 0.55f;                  // stars stay in the sky
                    s[i] = Ui.dp(getContext(), 0.8f + rnd.nextFloat() * 1.2f);
                    v[i] = 0.6f + rnd.nextFloat() * 1.4f;                // twinkle speed
                    break;
                case FOG: case CLOUDS:
                    y[i] = h * (kind == Kind.FOG ? 0.35f + rnd.nextFloat() * 0.5f : rnd.nextFloat() * 0.4f);
                    s[i] = w * (0.35f + rnd.nextFloat() * 0.35f);       // blob radius
                    v[i] = w * (0.004f + rnd.nextFloat() * 0.008f);     // drift
                    break;
                default:
            }
        }
        seeded = true;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (kind == Kind.NONE) return;
        if (!seeded) seed();
        long now = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        t += dt;
        int w = getWidth(), h = getHeight();

        switch (kind) {
            case SUN: drawSun(c, w, h); break;
            case NIGHT: drawStars(c); break;
            case CLOUDS: case FOG: drawHaze(c, w, h, dt); break;
            case RAIN: drawRain(c, w, h, dt, 0x55FFFFFF); break;
            case STORM: drawRain(c, w, h, dt, 0x66FFFFFF); drawLightning(c, w, h, dt); break;
            case SNOW: drawSnow(c, w, h, dt); break;
            default:
        }
        if (running) {
            boolean slow = kind == Kind.SUN || kind == Kind.NIGHT || kind == Kind.CLOUDS || kind == Kind.FOG;
            if (slow) postInvalidateDelayed(50); else postInvalidateOnAnimation();
        }
    }

    private void drawSun(Canvas c, int w, int h) {
        // A warm glow from the top-right corner that slowly breathes, plus a few soft light rays.
        // "Screen" blending brightens the photo like real light instead of painting over it.
        // Gradients are built once per screen size and reused; each frame only changes
        // brightness (paint alpha) and ray angles, so nothing is allocated while animating.
        if (sunW != w || sunH != h) buildSun(w, h);
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 0.6f);
        p.setColor(0xFFFFFFFF);
        p.setStyle(Paint.Style.FILL);

        // Wide warm wash.
        p.setShader(sunWash);
        p.setAlpha((int) (60 + 25 * pulse));
        c.drawCircle(sunCx, sunCy, sunR, p);

        // Bright core.
        p.setShader(sunCore);
        p.setAlpha(255);
        c.drawCircle(sunCx, sunCy + h * 0.02f, sunCoreR, p);

        // Slowly swaying rays: one cached gradient along +x, rotated per ray.
        p.setShader(sunRay);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 7; i++) {
            float ang = 100 + i * 11 + 4 * (float) Math.sin(t * 0.22f + i);
            p.setAlpha((int) (14 + 16 * (0.5f + 0.5f * Math.sin(t * 0.45f + i * 1.7f))));
            p.setStrokeWidth(rayWidth[i % 3]);
            c.save();
            c.translate(sunCx, sunCy);
            c.rotate(ang);
            c.drawLine(0, 0, sunRayLen, 0, p);
            c.restore();
        }

        // Soft lens-flare discs.
        p.setStyle(Paint.Style.FILL);
        p.setAlpha((int) (16 + 10 * pulse));
        for (int i = 0; i < flares.length; i++) {
            p.setShader(flares[i]);
            c.drawCircle(flareX[i], flareY[i], flareR[i], p);
        }
        p.setShader(null);
        p.setAlpha(255);
    }

    // ---- cached sun graphics ----
    private int sunW = -1, sunH = -1;
    private float sunCx, sunCy, sunR, sunCoreR, sunRayLen;
    private Shader sunWash, sunCore, sunRay;
    private final float[] rayWidth = new float[3];
    private final Shader[] flares = new Shader[3];
    private final float[] flareX = new float[3], flareY = new float[3], flareR = new float[3];

    private void buildSun(int w, int h) {
        sunW = w; sunH = h;
        sunCx = w * 0.985f; sunCy = -h * 0.03f;         // just off the top-right corner
        sunR = h * 1.08f;
        sunCoreR = h * 0.17f;
        sunRayLen = h * 1.25f;
        sunWash = new RadialGradient(sunCx, sunCy, sunR, new int[]{0xFFFFC56A, 0x55FFB050, 0x00FFB050},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        sunCore = new RadialGradient(sunCx, sunCy + h * 0.02f, sunCoreR, new int[]{0x80FFF4D6, 0x30FFE0A0, 0x00FFE0A0},
                new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP);
        sunRay = new LinearGradient(0, 0, sunRayLen, 0, 0xFFFFE3A8, 0x00FFE3A8, Shader.TileMode.CLAMP);
        for (int i = 0; i < 3; i++) rayWidth[i] = Ui.dp(getContext(), 34 + i * 14);
        float[] pos = {0.35f, 0.55f, 0.8f};
        float[] size = {0.05f, 0.025f, 0.07f};
        for (int i = 0; i < 3; i++) {
            flareX[i] = sunCx + (w * 0.5f - sunCx) * pos[i] * 2f;
            flareY[i] = sunCy + (h * 0.55f - sunCy) * pos[i] * 2f;
            flareR[i] = h * size[i];
            flares[i] = new RadialGradient(flareX[i], flareY[i], flareR[i], 0xFFFFE9C0, 0x00FFE9C0, Shader.TileMode.CLAMP);
        }
    }

    /** One soft blob gradient of radius 100 at the origin; scaled/moved per blob. */
    private Shader haze;

    private void drawStars(Canvas c) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < count; i++) {
            float tw = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * v[i] + ph[i]));
            p.setColor(((int) (200 * tw) << 24) | 0xFFFFFF);
            c.drawCircle(x[i], y[i], s[i], p);
        }
    }

    private void drawHaze(Canvas c, int w, int h, float dt) {
        if (haze == null) haze = new RadialGradient(0, 0, 100, 0xFFE8ECF0, 0x00E8ECF0, Shader.TileMode.CLAMP);
        p.setColor(0xFFFFFFFF);
        p.setStyle(Paint.Style.FILL);
        p.setShader(haze);
        p.setAlpha(kind == Kind.FOG ? 46 : 30);
        for (int i = 0; i < count; i++) {
            x[i] += v[i] * dt;
            if (x[i] - s[i] > w) x[i] = -s[i];
            float k = s[i] / 100f;
            c.save();
            c.translate(x[i], y[i]);
            c.scale(k, k);
            c.drawCircle(0, 0, 100, p);
            c.restore();
        }
        p.setShader(null);
        p.setAlpha(255);
    }

    private void drawRain(Canvas c, int w, int h, float dt, int colour) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Ui.dp(getContext(), 1.3f));
        p.setColor(colour);
        float slant = 0.18f;
        for (int i = 0; i < count; i++) {
            y[i] += v[i] * dt;
            x[i] += v[i] * dt * slant;
            if (y[i] > h + s[i]) { y[i] = -s[i]; x[i] = rnd.nextFloat() * (w + h * slant) - h * slant; }
            c.drawLine(x[i], y[i], x[i] - s[i] * slant, y[i] - s[i], p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void drawLightning(Canvas c, int w, int h, float dt) {
        nextFlash -= dt;
        if (nextFlash <= 0) { flash = 1f; nextFlash = 5f + rnd.nextFloat() * 9f; }
        if (flash > 0) {
            // Double-blink flash that fades quickly.
            float f = flash > 0.7f ? flash : (flash > 0.45f ? 0.25f : flash * 0.9f);
            p.setShader(null);
            p.setColor(((int) (110 * f) << 24) | 0xEEF2FF);
            c.drawRect(0, 0, w, h, p);
            flash -= dt * 2.2f;
        }
    }

    private void drawSnow(Canvas c, int w, int h, float dt) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xD9FFFFFF);
        float sway = Ui.dp(getContext(), 12);
        for (int i = 0; i < count; i++) {
            y[i] += v[i] * dt;
            x[i] += (float) Math.sin(t * 0.8f + ph[i]) * sway * dt;
            if (y[i] > h + 10) { y[i] = -10; x[i] = rnd.nextFloat() * w; }
            c.drawCircle(x[i], y[i], s[i], p);
        }
    }
}
