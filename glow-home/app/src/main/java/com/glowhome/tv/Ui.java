package com.glowhome.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Small helpers for building the launcher's views in code. */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, String s, float sp, int colour, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(colour);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    /** ImageView that clips itself to a circle or rounded rect (works with software layers). */
    static final class ClipImage extends ImageView {
        // Rounded corners via the view outline: clipped by the GPU, much cheaper than clipPath.
        private final GradientDrawable bg = new GradientDrawable();

        ClipImage(Context c, boolean circle, float cornerDp, int bgColour) {
            super(c);
            if (circle) bg.setShape(GradientDrawable.OVAL);
            else bg.setCornerRadius(dp(c, cornerDp));
            bg.setColor(bgColour);
            setBackground(bg);
            setClipToOutline(true);
        }

        void setBg(int colour) { bg.setColor(colour); }
    }

    /** Round app tile like the stock "Your apps" row. */
    static GlowTile roundAppTile(Context c, Apps.App app, int sizeDp) {
        GlowTile tile = new GlowTile(c, true, 0, 1.12f);
        ClipImage img = new ClipImage(c, true, 0, 0xFF2A2B30);
        int size = dp(c, sizeDp);
        if (Apps.hasAdaptiveIcon(app) && app.banner == null) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageDrawable(app.icon);
        } else if (app.banner != null) {
            img.setBg(app.bannerBg);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int p = Math.round(size * 0.04f);
            img.setPadding(p, p, p, p);
            img.setImageDrawable(app.banner);
        } else {
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int p = Math.round(size * 0.18f);
            img.setPadding(p, p, p, p);
            img.setImageDrawable(app.icon);
        }
        tile.addView(img, new FrameLayout.LayoutParams(size, size));
        tile.setContentDescription(app.label);
        return tile;
    }

    /** Round tile holding a white icon, e.g. All apps or Settings. */
    static GlowTile roundIconTile(Context c, int iconRes, int sizeDp, float iconFraction, String desc) {
        GlowTile tile = new GlowTile(c, true, 0, 1.12f);
        ClipImage img = new ClipImage(c, true, 0, 0xFF2A2B30);
        int size = dp(c, sizeDp);
        int p = Math.round(size * (1f - iconFraction) / 2f);
        img.setPadding(p, p, p, p);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImageResource(iconRes);
        tile.addView(img, new FrameLayout.LayoutParams(size, size));
        tile.setContentDescription(desc);
        return tile;
    }

    /** 16:9 rounded banner tile, used in the All apps grid. */
    static GlowTile bannerTile(Context c, Apps.App app, int widthDp) {
        GlowTile tile = new GlowTile(c, false, 12, 1.08f);
        tile.setGlowColor(app.glowColor);
        int w = dp(c, widthDp), h = Math.round(w * 9f / 16f);
        ClipImage img = new ClipImage(c, false, 12, app.banner != null ? app.bannerBg : 0xFF2A2B30);
        if (app.banner != null) {
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setImageDrawable(app.banner);
        } else {
            int p = Math.round(h * 0.2f);
            img.setPadding(p, p, p, p);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setImageDrawable(app.icon);
        }
        tile.addView(img, new FrameLayout.LayoutParams(w, h));
        tile.setContentDescription(app.label);
        return tile;
    }

    /** 16:9 rounded tile holding a white icon, e.g. the All apps tile in the home row. */
    static GlowTile iconCardTile(Context c, int iconRes, int widthDp, String desc) {
        GlowTile tile = new GlowTile(c, false, 12, 1.08f);
        int w = dp(c, widthDp), h = Math.round(w * 9f / 16f);
        ClipImage img = new ClipImage(c, false, 12, 0xFF2A2B30);
        int p = Math.round(h * 0.3f);
        img.setPadding(p, p, p, p);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImageResource(iconRes);
        tile.addView(img, new FrameLayout.LayoutParams(w, h));
        tile.setContentDescription(desc);
        return tile;
    }

    /** Frosted-glass pill for the top bar: see-through frost until selected, then solid white. */
    static GlowTile frostPill(Context c, String label) {
        GlowTile tile = new GlowTile(c, false, 22, 1.06f);
        tile.setGlowColor(0xFFFFFFFF);
        Frost.Glass glass = new Frost.Glass(c, false);
        TextView t = text(c, label, 17, 0xFFFFFFFF, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 24), 0, dp(c, 24), 0);
        t.setShadowLayer(4, 0, 1, 0x66000000);
        glass.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 44)));
        tile.addView(glass, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 44)));
        android.view.View.OnFocusChangeListener inner = tile.getOnFocusChangeListener();
        tile.setOnFocusChangeListener((v, has) -> {
            inner.onFocusChange(v, has);
            glass.setSelectedLook(has);
            t.setTextColor(has ? 0xFF15161A : 0xFFFFFFFF);
            t.setShadowLayer(has ? 0 : 4, 0, 1, 0x66000000);
        });
        tile.setContentDescription(label);
        return tile;
    }

    /** The label inside a frostPill, so it can be updated later (e.g. the weather). */
    static TextView pillText(GlowTile pill) {
        return (TextView) ((ViewGroup) pill.getChildAt(0)).getChildAt(0);
    }

    /** Frosted-glass round icon button (Settings). */
    static GlowTile frostIcon(Context c, int iconRes, int sizeDp, String desc) {
        GlowTile tile = new GlowTile(c, true, 0, 1.08f);
        tile.setGlowColor(0xFFFFFFFF);
        Frost.Glass glass = new Frost.Glass(c, true);
        ImageView img = new ImageView(c);
        int size = dp(c, sizeDp), p = Math.round(size * 0.23f);
        img.setPadding(p, p, p, p);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImageResource(iconRes);
        glass.addView(img, new FrameLayout.LayoutParams(size, size));
        tile.addView(glass, new FrameLayout.LayoutParams(size, size));
        android.view.View.OnFocusChangeListener inner = tile.getOnFocusChangeListener();
        tile.setOnFocusChangeListener((v, has) -> {
            inner.onFocusChange(v, has);
            glass.setSelectedLook(has);
            if (has) img.setColorFilter(0xFF15161A); else img.clearColorFilter();
        });
        tile.setContentDescription(desc);
        return tile;
    }

    /** Pill-shaped text button for the top bar. */
    static GlowTile pill(Context c, String label, boolean selected) {
        GlowTile tile = new GlowTile(c, false, 22, 1.06f);
        TextView t = text(c, label, 17, selected ? 0xFF15161A : 0xFFE8EAED, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 22), 0, dp(c, 22), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 22));
        bg.setColor(selected ? 0xFFD3E3FD : 0xFF2A2B30);
        t.setBackground(bg);
        tile.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 44)));
        return tile;
    }
}
