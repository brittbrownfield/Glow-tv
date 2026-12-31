package com.glowhome.tv;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * The All apps drawer: a frosted-glass panel that slides down over the home screen,
 * showing every app as a glowing card in a roomy grid. Back slides it away again.
 */
class AppDrawer extends FrameLayout {

    interface Host { void onDrawerClosed(); void onHomeRowChanged(); }

    private static final int COLS = 5;
    private static final int CARD_DP = 130;    // card width (5 across inside the glass panel)
    private static final int GAP_DP = 34;      // space between cards
    private static final int ROW_GAP_DP = 22;  // extra space between rows

    private final Apps apps;
    private final Host host;
    private final LinearLayout grid;
    private final TextView header;
    private final ScrollView scroll;
    private boolean open;
    private String lastFocusedPkg;
    private final TrendingPanel.PanelGlow panelGlow;
    private final android.graphics.drawable.GradientDrawable iconBg = new android.graphics.drawable.GradientDrawable();
    private int accent = GlowTile.ACCENT;
    private android.animation.ValueAnimator accentAnim;

    AppDrawer(Context c, Apps apps, Host host) {
        super(c);
        this.apps = apps;
        this.host = host;
        setVisibility(GONE);
        setClickable(true);       // swallow touches/keys meant for the home screen behind
        setClipChildren(false);

        // Same look as Trending Now: heavily frosted wallpaper, then one big frosted glass panel
        // with a light rim, a top highlight and a soft outer glow in the selected app's colour.
        addView(new FrostedBackdrop(c), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int pw = Math.round(getResources().getDisplayMetrics().widthPixels * 0.94f);
        int ph = Math.round(getResources().getDisplayMetrics().heightPixels * 0.90f);
        panelGlow = new TrendingPanel.PanelGlow(c, pw, ph, dp(30));
        panelGlow.setColor(accent);
        addView(panelGlow, new LayoutParams(pw + 2 * panelGlow.margin, ph + 2 * panelGlow.margin, android.view.Gravity.CENTER));

        FrameLayout panel = new FrameLayout(c);
        android.graphics.drawable.GradientDrawable glass = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x1AFFFFFF, 0x14FFFFFF});
        glass.setCornerRadius(dp(30));
        glass.setStroke(Math.max(1, dp(1.2f)), 0x52FFFFFF);
        panel.setBackground(glass);
        panel.setClipToOutline(true);
        addView(panel, new LayoutParams(pw, ph, android.view.Gravity.CENTER));

        LinearLayout frame = new LinearLayout(c);
        frame.setOrientation(LinearLayout.VERTICAL);
        panel.addView(frame, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header: grid icon, "All apps · N" with a small-caps hint, and the time.
        FrameLayout headerRow = new FrameLayout(c);
        headerRow.setPadding(dp(38), dp(28), dp(38), 0);
        frame.addView(headerRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout brand = new LinearLayout(c);
        brand.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.ImageView icon = new android.widget.ImageView(c);
        icon.setImageResource(R.drawable.ic_grid);
        int ip = dp(12);
        icon.setPadding(ip, ip, ip, ip);
        iconBg.setCornerRadius(dp(12));
        iconBg.setColor(0x26FFFFFF);
        iconBg.setStroke(dp(2), accent);
        icon.setBackground(iconBg);
        brand.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);
        header = Ui.text(c, "All apps", 26, 0xFFFFFFFF, true);
        titles.addView(header);
        TextView hint = Ui.text(c, "HOLD OK TO ADD OR REMOVE FROM YOUR HOME ROW  ·  BACK TO CLOSE", 11, 0xB3FFFFFF, false);
        hint.setLetterSpacing(0.12f);
        titles.addView(hint);
        brand.addView(titles);
        headerRow.addView(brand);
        android.widget.TextClock clock = new android.widget.TextClock(c);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(22);
        clock.setTextColor(0xE6FFFFFF);
        headerRow.addView(clock, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL));

        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setSmoothScrollingEnabled(true);
        // Android keeps the selected card at least this far from the top/bottom edge,
        // and softly fades the cards that scroll out of view.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(70));
        frame.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(dp(38), dp(4), dp(38), dp(40));
        scroll.addView(col);

        grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gl.leftMargin = -dp(20);   // cancel the first card's glow padding so it lines up
        gl.topMargin = dp(12);
        col.addView(grid, gl);
    }

    boolean isOpen() { return open; }

    /** Slides the drawer down from the top. */
    void open() {
        if (open) return;
        open = true;
        build();
        scroll.scrollTo(0, 0);
        setVisibility(VISIBLE);
        float h = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        animate().cancel();
        setTranslationY(-h);
        setAlpha(0.6f);
        animate().translationY(0).alpha(1f).setDuration(420)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        focusFirstOrLast();
    }

    /** Slides the drawer back up and hands focus back to the home screen. */
    void close() {
        if (!open) return;
        open = false;
        float h = getHeight();
        animate().cancel();
        animate().translationY(-h).alpha(0.6f).setDuration(320)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction(() -> setVisibility(GONE)).start();
        host.onDrawerClosed();
    }

    private void focusFirstOrLast() {
        View target = null;
        for (View t : tiles) if (lastFocusedPkg != null && lastFocusedPkg.equals(t.getTag())) { target = t; break; }
        if (target == null && !tiles.isEmpty()) target = tiles.get(0);
        if (target != null) target.requestFocus();
    }

    private final java.util.List<View> tiles = new java.util.ArrayList<>();

    private void build() {
        grid.removeAllViews();
        tiles.clear();
        List<Apps.App> all = apps.all();
        header.setText("All apps  ·  " + all.size());

        // Group apps into sections (each already alphabetical because all() is sorted).
        java.util.Map<String, List<Apps.App>> groups = new java.util.LinkedHashMap<>();
        for (String s : Apps.SECTIONS) groups.put(s, new java.util.ArrayList<>());
        for (Apps.App a : all) groups.get(apps.section(a)).add(a);

        boolean firstSection = true;
        for (java.util.Map.Entry<String, List<Apps.App>> g : groups.entrySet()) {
            if (g.getValue().isEmpty()) continue;
            TextView title = Ui.text(getContext(), g.getKey(), 18, 0xFFFFFFFF, true);
            title.setShadowLayer(6, 0, 1, 0x99000000);
            title.setLetterSpacing(0.02f);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = dp(20);                       // line up with the cards, not their glow padding
            tl.topMargin = firstSection ? dp(8) : dp(26);
            tl.bottomMargin = -dp(10);
            grid.addView(title, tl);
            firstSection = false;
            addCards(all, g.getValue());
        }
    }

    /** Lays out one section's apps in rows of {@link #COLS}. */
    private void addCards(List<Apps.App> all, List<Apps.App> list) {
        LinearLayout line = null;
        int cellW = dp(CARD_DP + 40);              // card + glow padding on both sides
        for (int i = 0; i < list.size(); i++) {
            Apps.App a = list.get(i);
            if (i % COLS == 0) {
                line = new LinearLayout(getContext());
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setClipChildren(false);
                line.setClipToPadding(false);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) ll.topMargin = dp(ROW_GAP_DP) - dp(20);
                grid.addView(line, ll);
            }
            LinearLayout cell = new LinearLayout(getContext());
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setClipChildren(false);
            cell.setClipToPadding(false);

            GlowTile t = Ui.bannerTile(getContext(), a, CARD_DP);
            t.setTag(a.pkg);
            tiles.add(t);
            t.setOnClickListener(v -> launch(a));
            t.setOnLongClickListener(v -> { menu(all, a); return true; });
            View.OnFocusChangeListener inner = t.getOnFocusChangeListener();
            t.setOnFocusChangeListener((v, has) -> { inner.onFocusChange(v, has); if (has) { lastFocusedPkg = a.pkg; animateAccent(a.glowColor); } });
            cell.addView(t, new LinearLayout.LayoutParams(cellW, ViewGroup.LayoutParams.WRAP_CONTENT));

            boolean onHome = apps.inRow(all, a.pkg);
            TextView label = Ui.text(getContext(), (onHome ? "● " : "") + a.label, 14, 0xFFF1F3F4, false);
            label.setGravity(Gravity.CENTER);
            label.setShadowLayer(6, 0, 1, 0x99000000);
            LinearLayout.LayoutParams lab = new LinearLayout.LayoutParams(dp(CARD_DP), ViewGroup.LayoutParams.WRAP_CONTENT);
            lab.topMargin = -dp(12);
            cell.addView(label, lab);

            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(cellW, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i % COLS != 0) cp.leftMargin = dp(GAP_DP) - dp(40);  // overlap glow padding, keep the gap
            line.addView(cell, cp);
        }
    }

    private void launch(Apps.App a) {
        try {
            getContext().startActivity(a.launchIntent());
        } catch (Exception e) {
            Toast.makeText(getContext(), "Couldn't open that", Toast.LENGTH_SHORT).show();
        }
    }

    private void menu(List<Apps.App> all, Apps.App a) {
        boolean onHome = apps.inRow(all, a.pkg);
        String[] items = {onHome ? "Remove from home row" : "Add to home row", "Open", "App info"};
        new AlertDialog.Builder(getContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (onHome) apps.removeFromRow(all, a.pkg); else apps.addToRow(all, a.pkg);
                        lastFocusedPkg = a.pkg;
                        build();
                        focusFirstOrLast();
                        host.onHomeRowChanged();
                    } else if (which == 1) {
                        launch(a);
                    } else {
                        try {
                            getContext().startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + a.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception e) {
                            Toast.makeText(getContext(), "Couldn't open app info", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    /** The panel's glow and the header icon ring fade to the selected app's colour (~0.6 s). */
    private void animateAccent(int target) {
        if (target == accent) return;
        if (accentAnim != null) accentAnim.cancel();
        accentAnim = android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), accent, target);
        accentAnim.setDuration(600);
        accentAnim.addUpdateListener(a -> {
            accent = (int) a.getAnimatedValue();
            panelGlow.setColor(accent);
            iconBg.setStroke(dp(2), accent);
        });
        accentAnim.start();
    }

    /**
     * Full-screen frosted glass: the current photo, smoothly blurred by the GPU,
     * a dark milky tint, a very fine grain (the "frosted" texture) and a bright bottom edge.
     */
    private static final class FrostedBackdrop extends FrameLayout {
        private final android.widget.ImageView photo;
        private final Runnable refresh;

        FrostedBackdrop(Context c) {
            super(c);
            setBackgroundColor(0xFF15161C);

            photo = new android.widget.ImageView(c);
            photo.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            // Same as Trending Now: blurred, slightly more saturated, slightly darkened.
            android.graphics.ColorMatrix sat = new android.graphics.ColorMatrix();
            sat.setSaturation(1.3f);
            photo.setRenderEffect(android.graphics.RenderEffect.createChainEffect(
                    android.graphics.RenderEffect.createColorFilterEffect(new android.graphics.ColorMatrixColorFilter(sat)),
                    android.graphics.RenderEffect.createBlurEffect(Ui.dp(c, 34), Ui.dp(c, 34), android.graphics.Shader.TileMode.CLAMP)));
            photo.setScaleX(1.08f);
            photo.setScaleY(1.08f);
            addView(photo, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            View tint = new View(c);
            tint.setBackgroundColor(0x5C05060A);
            addView(tint, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            // A whisper of grain keeps the frosted texture.
            View grain = new Grain(c);
            grain.setAlpha(0.6f);
            addView(grain, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            refresh = () -> { Bitmap b = Frost.soft(); if (b != null) photo.setImageBitmap(b); };
            Frost.onChange(refresh);
            refresh.run();
        }
    }

    /** A tiled, very faint noise texture that gives the glass its frosted look. */
    private static final class Grain extends View {
        private final Paint p = new Paint();

        Grain(Context c) {
            super(c);
            int n = 160;
            int[] px = new int[n * n];
            java.util.Random r = new java.util.Random(7);
            for (int i = 0; i < px.length; i++) {
                int v = r.nextInt(256);
                int a = 10 + r.nextInt(14);                   // 4–9% opacity specks
                px[i] = (a << 24) | (v << 16) | (v << 8) | v;
            }
            Bitmap tile = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
            p.setShader(new android.graphics.BitmapShader(tile, android.graphics.Shader.TileMode.REPEAT,
                    android.graphics.Shader.TileMode.REPEAT));
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawRect(0, 0, getWidth(), getHeight(), p);
        }
    }
}
