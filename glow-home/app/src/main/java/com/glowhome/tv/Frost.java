package com.glowhome.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Frosted-glass backgrounds for the top bar buttons.
 * Keeps a heavily blurred, tiny copy of the current background photo; each
 * {@link Glass} view draws the part of it that sits behind itself, plus a light
 * tint and edge. When its button is selected it turns solid white instead.
 */
final class Frost {
    private Frost() {}

    private static Bitmap blurred;
    private static Bitmap soft;      // 480×270 copy for big frosted panels (blurred on the GPU)
    private static final List<WeakReference<View>> clients = new ArrayList<>();
    private static final List<WeakReference<Runnable>> listeners = new ArrayList<>();

    /** The current blurred background (tiny; draw it scaled up). May be null. */
    static Bitmap blurred() { return blurred; }

    /** A medium-size copy of the current photo, for panels that blur it smoothly themselves. */
    static Bitmap soft() { return soft; }

    /** Redraw this view whenever the background photo changes. */
    static void watch(View v) { clients.add(new WeakReference<>(v)); }

    /** Run this whenever the background photo changes (keep a reference to it yourself). */
    static void onChange(Runnable r) { listeners.add(new WeakReference<>(r)); }

    /** Called when a new background photo is shown. */
    static void setSource(Bitmap photo) {
        if (photo == null) return;
        soft = Bitmap.createScaledBitmap(photo, 480, 270, true);
        for (Iterator<WeakReference<Runnable>> it = listeners.iterator(); it.hasNext(); ) {
            Runnable r = it.next().get();
            if (r == null) it.remove(); else r.run();
        }
        // Downscale in steps: cheap, smooth blur.
        Bitmap a = Bitmap.createScaledBitmap(photo, 240, 135, true);
        Bitmap b = Bitmap.createScaledBitmap(a, 48, 27, true);
        Bitmap c = Bitmap.createScaledBitmap(b, 96, 54, true);
        if (a != photo) a.recycle();
        b.recycle();
        blurred = c;
        for (Iterator<WeakReference<View>> it = clients.iterator(); it.hasNext(); ) {
            View v = it.next().get();
            if (v == null) it.remove(); else v.invalidate();
        }
    }

    /** The frosted background shape that sits inside a top-bar GlowTile. */
    static final class Glass extends FrameLayout {
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF r = new RectF();
        private final Rect src = new Rect();
        private final int[] loc = new int[2];
        private final boolean circle;
        private final float corner;      // < 0 = pill (fully rounded ends)
        private boolean selected, darker;

        Glass(Context c, boolean circle) { this(c, circle, -1); }

        /** A rounded card of frosted glass (cornerDp), e.g. the forecast panel. */
        Glass(Context c, boolean circle, float cornerDp) {
            super(c);
            this.circle = circle;
            this.corner = cornerDp < 0 ? -1 : Ui.dp(c, cornerDp);
            setWillNotDraw(false);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Ui.dp(c, 1.2f));
            clients.add(new WeakReference<>(this));
        }

        void setSelectedLook(boolean on) { selected = on; invalidate(); }

        /** Extra-dark frost, for panels with lots of text on them. */
        void setDarker(boolean on) { darker = on; invalidate(); }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            r.set(0, 0, w, h);
            float rad = corner < 0 ? h / 2f : corner;
            clip.reset();
            if (circle) clip.addOval(r, Path.Direction.CW);
            else clip.addRoundRect(r, rad, rad, Path.Direction.CW);

            canvas.save();
            canvas.clipPath(clip);
            if (selected) {
                tint.setColor(0xFFF8F9FA);
                canvas.drawRect(r, tint);
            } else {
                if (blurred != null) {
                    getLocationOnScreen(loc);
                    int sw = getRootView().getWidth(), sh = getRootView().getHeight();
                    if (sw > 0 && sh > 0) {
                        float sx = blurred.getWidth() / (float) sw, sy = blurred.getHeight() / (float) sh;
                        src.set((int) (loc[0] * sx), (int) (loc[1] * sy),
                                (int) Math.ceil((loc[0] + w) * sx), (int) Math.ceil((loc[1] + h) * sy));
                        canvas.drawBitmap(blurred, src, r, img);
                    }
                }
                tint.setColor(darker ? 0x8C0B0B10 : 0x38000000); // matches the darkened top of the screen
                canvas.drawRect(r, tint);
                tint.setColor(0x2EFFFFFF);           // milky frost
                canvas.drawRect(r, tint);
            }
            canvas.restore();

            if (!selected) {
                edge.setColor(0x59FFFFFF);           // thin light edge
                r.inset(edge.getStrokeWidth() / 2, edge.getStrokeWidth() / 2);
                if (circle) canvas.drawOval(r, edge);
                else canvas.drawRoundRect(r, rad, rad, edge);
            }
            super.onDraw(canvas);
        }
    }
}
