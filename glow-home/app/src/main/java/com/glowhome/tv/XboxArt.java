package com.glowhome.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * Banner art for the Xbox tile (an original design in the same mood as the console's look):
 * a glassy lime-green orb with a bold X, glowing on black, with green light pooling at the bottom.
 * Rendered once per size.
 */
final class XboxArt extends View {
    private Bitmap art;

    XboxArt(Context c) { super(c); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (w > 0 && h > 0) art = render(w, h);
    }

    @Override protected void onDraw(Canvas c) {
        if (art != null) c.drawBitmap(art, 0, 0, null);
    }

    private static Bitmap render(int w, int h) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF050605);

        // Green light pooling at the bottom.
        Paint pool = new Paint(Paint.ANTI_ALIAS_FLAG);
        pool.setShader(new RadialGradient(w / 2f, h * 1.05f, h * 0.75f, new int[]{0x8C5FAF1C, 0x225FAF1C, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, pool);

        float r = h * 0.30f, cx = w / 2f, cy = h * 0.47f;

        // Soft halo around the orb.
        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setColor(0x998BD622);
        halo.setMaskFilter(new BlurMaskFilter(r * 0.45f, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(cx, cy, r * 0.95f, halo);

        // Glassy orb: dark green core, brighter towards the edge.
        Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
        orb.setShader(new RadialGradient(cx, cy - r * 0.15f, r, new int[]{0xFF0E2A06, 0xFF1F5A0B, 0xFF6FBF1F},
                new float[]{0f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, orb);

        // Bright lime rim, strongest at the top.
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1.5f, r * 0.07f));
        rim.setShader(new LinearGradient(cx, cy - r, cx, cy + r, new int[]{0xFFD9FF7A, 0xFF9BE22D, 0xFF4C9A14}, null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, rim);

        // Bold X in the middle, with its own glow.
        Paint x = new Paint(Paint.ANTI_ALIAS_FLAG);
        x.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        x.setTextAlign(Paint.Align.CENTER);
        x.setTextSize(r * 1.25f);
        float base = cy - (x.descent() + x.ascent()) / 2f;
        Paint xGlow = new Paint(x);
        xGlow.setColor(0xCCB8F040);
        xGlow.setMaskFilter(new BlurMaskFilter(r * 0.18f, BlurMaskFilter.Blur.NORMAL));
        c.drawText("X", cx, base, xGlow);
        x.setShader(new LinearGradient(cx, cy - r * 0.6f, cx, cy + r * 0.6f, new int[]{0xFFF2FFD0, 0xFFB5F04A}, null, Shader.TileMode.CLAMP));
        c.drawText("X", cx, base, x);
        return out;
    }
}
