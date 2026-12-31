package com.glowhome.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.HashMap;
import java.util.Map;

/**
 * A focusable container that grows slightly and draws a soft pulsing halo
 * plus a thin bright ring around its content when selected with the remote.
 * The halo is pre-rendered once per tile size into a bitmap, so it stays fast.
 */
class GlowTile extends FrameLayout {

    static final int ACCENT = 0xFF8AB4FF;   // soft blue-lavender, matches the background tint

    private static final Map<String, Bitmap> HALOS = new HashMap<>();

    private final Paint haloPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF haloDst = new RectF();
    private final boolean circle;
    private final float corner;
    private final float scaleFocused;
    private final int pad;
    private final int haloMargin;

    private int glowColor = ACCENT;
    private float glow = 0f;   // 0 = unfocused, 1 = fully focused
    private float pulse = 1f;  // gentle breathing while focused
    private ValueAnimator focusAnim;
    private ValueAnimator pulseAnim;

    GlowTile(Context c, boolean circle, float cornerDp, float scaleFocused) {
        super(c);
        this.circle = circle;
        this.corner = dp(cornerDp);
        this.scaleFocused = scaleFocused;
        this.pad = (int) dp(20);
        this.haloMargin = (int) dp(36);
        setPadding(pad, pad, pad, pad);
        setClipChildren(false);
        setClipToPadding(false);
        setWillNotDraw(false);
        setFocusable(true);
        setClickable(true);
        setOutlineProvider(null);   // no elevation shadow when raised above neighbours

        haloPaint.setColorFilter(new PorterDuffColorFilter(ACCENT, PorterDuff.Mode.SRC_IN));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(2.5f));
        ringPaint.setColor(0xFFFFFFFF);

        setOnFocusChangeListener((v, has) -> animateFocus(has));
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    /** Turns the glow on/off without Android focus (used by the Trending carousel). */
    void setHighlighted(boolean on) { animateFocus(on); }

    /** Glow only, no white focus ring (for things you can't select, like the live score pill). */
    boolean showRing = true;

    /** Colour of the halo, e.g. the app's brand colour. */
    void setGlowColor(int colour) {
        glowColor = colour;
        haloPaint.setColorFilter(new PorterDuffColorFilter(colour, PorterDuff.Mode.SRC_IN));
        invalidate();
    }

    private void animateFocus(boolean focused) {
        if (focusAnim != null) focusAnim.cancel();
        focusAnim = ValueAnimator.ofFloat(glow, focused ? 1f : 0f);
        focusAnim.setDuration(focused ? 220 : 160);
        focusAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        focusAnim.addUpdateListener(a -> {
            glow = (float) a.getAnimatedValue();
            float s = 1f + (scaleFocused - 1f) * glow;
            setScaleX(s);
            setScaleY(s);
            invalidate();
        });
        focusAnim.start();

        if (focused) {
            if (pulseAnim == null) {
                pulseAnim = ValueAnimator.ofFloat(0f, 1f);
                pulseAnim.setDuration(1800); pulseAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
                pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnim.addUpdateListener(a -> { pulse = (float) a.getAnimatedValue(); invalidate(); });
            }
            pulseAnim.start();
        } else if (pulseAnim != null) {
            pulseAnim.cancel();
            pulse = 1f;
        }
        // Draw the focused tile above its neighbours so the halo isn't covered.
        setTranslationZ(focused ? 10f : 0f);
    }

    /** Blurred ring around a w×h shape, rendered once and cached. */
    private Bitmap halo(int w, int h) {
        String key = (circle ? "c" : "r" + corner) + ":" + w + "x" + h;
        Bitmap b = HALOS.get(key);
        if (b != null) return b;
        int m = haloMargin;
        b = Bitmap.createBitmap(w + 2 * m, h + 2 * m, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);   // white mask; tinted to the tile's colour when drawn
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(14));
        p.setMaskFilter(new BlurMaskFilter(dp(16), BlurMaskFilter.Blur.NORMAL));
        RectF r = new RectF(m, m, m + w, m + h);
        r.inset(-dp(2), -dp(2));
        if (circle) c.drawOval(r, p);
        else c.drawRoundRect(r, corner + dp(2), corner + dp(2), p);
        HALOS.put(key, b);
        return b;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        View child = getChildCount() > 0 ? getChildAt(0) : null;
        boolean on = child != null && glow > 0.01f && child.getWidth() > 0;
        if (on) {
            Bitmap b = halo(child.getWidth(), child.getHeight());
            // Breathing: the halo swells outward and brightens, then settles back.
            float spread = dp(8) * pulse;
            haloDst.set(child.getLeft() - haloMargin - spread, child.getTop() - haloMargin - spread,
                    child.getRight() + haloMargin + spread, child.getBottom() + haloMargin + spread);
            haloPaint.setAlpha((int) (255 * glow * (0.55f + 0.45f * pulse)));
            canvas.drawBitmap(b, null, haloDst, haloPaint);
            // Second, tighter pass keeps a bright core right at the card's edge.
            haloPaint.setAlpha((int) (200 * glow));
            canvas.drawBitmap(b, child.getLeft() - haloMargin, child.getTop() - haloMargin, haloPaint);
        }
        super.dispatchDraw(canvas);
        if (on) {
            rect.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
            float inset = dp(1.25f);
            rect.inset(-inset, -inset);
            ringPaint.setAlpha(showRing ? (int) (255 * glow) : 0);
            if (circle) canvas.drawOval(rect, ringPaint);
            else canvas.drawRoundRect(rect, corner + inset, corner + inset, ringPaint);
        }
    }
}
