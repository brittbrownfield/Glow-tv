package com.glowhome.tv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Trending Now page (design/trending-page/SPEC.md).
 * A big frosted panel over a heavily frosted wallpaper: header with streamer icon, title,
 * Shows/Movies tabs and clock; an info column for the focused title; and a cover-flow
 * carousel of tall posters. The accent colour follows the focused title's streamer.
 */
class TrendingPanel extends FrameLayout {

    interface Host { void onTrendingClosed(); }

    private static final long AUTO_CLOSE_MS = 30 * 60_000;   // 30 minutes (spec said 30 s; changed by request)
    private static final long MOVE_MS = 380;
    /** One smooth ease-out for every poster, so they move together. */
    private static final android.view.animation.Interpolator MOVE_EASE = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final long ACCENT_MS = 600;

    private final Trending data;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // backdrop + panel
    private final ImageView wallpaper;
    private final Runnable wallpaperRefresh;
    private final FrameLayout panel;
    private final PanelGlow panelGlow;

    // header
    private final ImageView headerIcon;
    private final GradientDrawable headerRing = new GradientDrawable();
    private final TextView tabShows, tabMovies, tabKids;
    private final GradientDrawable tabShowsBg = new GradientDrawable(), tabMoviesBg = new GradientDrawable(), tabKidsBg = new GradientDrawable();

    // info column
    private final LinearLayout info;
    private final TextView badge, onStreamer, title, facts, rtChip, audChip, desc, cast, emptyNote;
    private final LinearLayout chips, genres;

    // carousel
    private final FrameLayout carousel;
    private final List<GlowTile> cards = new ArrayList<>();
    private final List<Watch> watchButtons = new ArrayList<>();
    private List<Trending.Title> items = new ArrayList<>();

    private boolean open;
    private int accent = 0xFF3F8BFF;
    private ValueAnimator accentAnim;
    private String openedFromPkg;

    private final Runnable autoClose = this::close;

    TrendingPanel(Context c, Trending data, Host host) {
        super(c);
        this.data = data;
        this.host = host;
        setVisibility(GONE);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClipChildren(false);

        // Heavily frosted wallpaper: blurred, slightly darkened, slightly more saturated.
        wallpaper = new ImageView(c);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ColorMatrix sat = new ColorMatrix();
        sat.setSaturation(1.3f);
        wallpaper.setRenderEffect(RenderEffect.createChainEffect(
                RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(sat)),
                RenderEffect.createBlurEffect(dp(34), dp(34), Shader.TileMode.CLAMP)));
        wallpaper.setScaleX(1.08f);
        wallpaper.setScaleY(1.08f);
        addView(wallpaper, match());
        View darken = new View(c);
        darken.setBackgroundColor(0x5C05060A);
        addView(darken, match());
        wallpaperRefresh = () -> { Bitmap b = Frost.soft(); if (b != null) wallpaper.setImageBitmap(b); };
        Frost.onChange(wallpaperRefresh);
        wallpaperRefresh.run();

        // The big frosted glass panel (~94% x 90%, centred) with a glow in the streamer colour.
        int pw = Math.round(getResources().getDisplayMetrics().widthPixels * 0.94f);
        int ph = Math.round(getResources().getDisplayMetrics().heightPixels * 0.90f);
        panelGlow = new PanelGlow(c, pw, ph, dp(30));
        addView(panelGlow, new LayoutParams(pw + 2 * panelGlow.margin, ph + 2 * panelGlow.margin, Gravity.CENTER));

        panel = new FrameLayout(c);
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x1AFFFFFF, 0x14FFFFFF});   // inner top highlight fading down
        glass.setCornerRadius(dp(30));
        glass.setStroke(Math.max(1, dp(1.2f)), 0x52FFFFFF);       // light white rim
        panel.setBackground(glass);
        panel.setClipToOutline(true);
        panel.setClipToPadding(false);           // glow may use the padding; the rounded outline still clips
        panel.setClipChildren(false);
        panel.setPadding(dp(38), dp(28), dp(38), dp(22));
        addView(panel, new LayoutParams(pw, ph, Gravity.CENTER));

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        panel.addView(column, match());

        // ---- header row
        FrameLayout header = new FrameLayout(c);
        header.setClipChildren(false);          // let the selected tab's glow and grow spill over
        header.setClipToPadding(false);
        column.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        LinearLayout brand = new LinearLayout(c);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        // The streamer's logo as a small rounded card (like the home row), ringed in its colour.
        headerIcon = new ImageView(c);
        headerIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        headerRing.setCornerRadius(dp(10));
        headerRing.setColor(0xFF1C1D24);
        headerIcon.setBackground(headerRing);
        headerIcon.setClipToOutline(true);
        int ip = dp(2);
        headerIcon.setPadding(ip, ip, ip, ip);
        headerIcon.setElevation(dp(8));
        brand.addView(headerIcon, new LinearLayout.LayoutParams(dp(84), dp(48)));
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);
        TextView h1 = Ui.text(c, "Trending now", 26, 0xFFFFFFFF, true);
        TextView h2 = Ui.text(c, "ACROSS ALL YOUR APPS", 11, 0xB3FFFFFF, false);
        h2.setLetterSpacing(0.14f);
        titles.addView(h1);
        titles.addView(h2);
        brand.addView(titles);
        header.addView(brand, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout tabs = new LinearLayout(c);
        tabs.setClipChildren(false);
        tabs.setClipToPadding(false);
        tabs.setPadding(dp(10), dp(10), dp(10), dp(10));
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabShows = tab(c, "◀  Shows", tabShowsBg);
        tabMovies = tab(c, "Movies", tabMoviesBg);
        tabKids = tab(c, "Kids  ▶", tabKidsBg);
        tabs.addView(tabShows);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = dp(12);
        tabs.addView(tabMovies, tl);
        LinearLayout.LayoutParams tl2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl2.leftMargin = dp(12);
        tabs.addView(tabKids, tl2);
        // Centred over the carousel (which starts ~34% across).
        LayoutParams tabsLp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START);
        header.addView(tabs, tabsLp);
        header.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            int carouselCentre = Math.round(w * 0.34f + (w * 0.66f) / 2f);
            tabs.setTranslationX(carouselCentre - tabs.getWidth() / 2f);
        });

        TextClock clock = new TextClock(c);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(22);
        clock.setTextColor(0xE6FFFFFF);
        header.addView(clock, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        // ---- body: info column | divider | carousel
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setClipChildren(false);             // let the focused poster's glow spill evenly top and bottom
        body.setClipToPadding(false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bl.topMargin = dp(10);
        column.addView(body, bl);

        info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setPadding(0, 0, dp(22), dp(24));   // keep clear of the TMDB credit line
        body.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.32f));

        LinearLayout streamerRow = new LinearLayout(c);
        streamerRow.setGravity(Gravity.CENTER_VERTICAL);
        badge = badgeView(c, 12);
        streamerRow.addView(badge);
        onStreamer = Ui.text(c, "", 12, 0xCCFFFFFF, true);
        onStreamer.setLetterSpacing(0.12f);
        onStreamer.setPadding(dp(10), 0, 0, 0);
        streamerRow.addView(onStreamer);
        info.addView(streamerRow);

        title = Ui.text(c, "", 30, 0xFFFFFFFF, false);
        title.setTypeface(Typeface.create("serif", Typeface.BOLD));
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(0, 0.95f);
        info.addView(title, topMargin(8));

        facts = Ui.text(c, "", 14, 0xE6FFFFFF, false);
        facts.setSingleLine(false);
        info.addView(facts, topMargin(8));

        chips = new LinearLayout(c);
        rtChip = chip(c);
        audChip = chip(c);
        chips.addView(rtChip);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.leftMargin = dp(8);
        chips.addView(audChip, cl);
        info.addView(chips, topMargin(12));

        genres = new LinearLayout(c);
        info.addView(genres, topMargin(12));

        desc = Ui.text(c, "", 14, 0xD9FFFFFF, false);
        desc.setSingleLine(false);
        desc.setMaxLines(4);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        desc.setLineSpacing(dp(2), 1f);
        info.addView(desc, topMargin(12));

        cast = Ui.text(c, "", 13, 0xB3FFFFFF, false);
        cast.setSingleLine(false);
        cast.setMaxLines(2);
        info.addView(cast, topMargin(10));

        emptyNote = Ui.text(c, "", 16, 0xCCFFFFFF, false);
        emptyNote.setSingleLine(false);
        emptyNote.setVisibility(GONE);
        info.addView(emptyNote);

        View divider = new View(c);
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT);
        dl.topMargin = dp(10);
        dl.bottomMargin = dp(10);
        body.addView(divider, dl);

        carousel = new FrameLayout(c);
        carousel.setClipChildren(false);
        carousel.setClipToPadding(false);
        // Posters stop at the panel's inner right edge (as before), but the glow gets room above and below.
        carousel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) ->
                v.setClipBounds(new android.graphics.Rect(-(r - l), -dp(40), r - l, (b - t) + dp(40))));
        body.addView(carousel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.68f));

        // TMDB attribution (required by their terms).
        TextView credit = Ui.text(c, "Trending data from TMDB  ·  Scores from OMDb", 10, 0x73FFFFFF, false);
        panel.addView(credit, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));

        applyAccent(accent);
    }

    // ================================================================ open / close

    boolean isOpen() { return open; }

    /** Opens on the Shows tab, starting at the first title from the app that was focused. */
    void open(String fromPkg) {
        openedFromPkg = fromPkg;
        open = true;
        tab = SHOWS;
        tabsFocused = true;           // open on the Shows / Movies / Kids toggle; Down goes into the posters
        setVisibility(VISIBLE);
        wallpaperRefresh.run();
        animate().cancel();
        setAlpha(0f);
        panel.setScaleX(0.96f); panel.setScaleY(0.96f); panelGlow.setScaleX(0.96f); panelGlow.setScaleY(0.96f);
        animate().alpha(1f).setDuration(320).start();
        panel.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new DecelerateInterpolator()).start();
        panelGlow.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new DecelerateInterpolator()).start();
        requestFocus();
        bumpAutoClose();

        for (int t = 0; t < TABS; t++) pos[t] = startIndexFor(listFor(t), fromPkg);
        showTab(SHOWS, 0);
        data.refreshIfStale((s, m) -> {
            if (!open) return;
            if (items.isEmpty() || listFor(tab) != items) {   // data just arrived / refreshed
                for (int t = 0; t < TABS; t++) pos[t] = startIndexFor(listFor(t), openedFromPkg);
                showTab(tab, 0);
            }
        });
    }

    void close() {
        if (!open) return;
        open = false;
        handler.removeCallbacks(autoClose);
        animate().cancel();
        animate().alpha(0f).setDuration(260).withEndAction(() -> {
            setVisibility(GONE);
            carousel.removeAllViews();
            cards.clear();
            watchButtons.clear();
            items = new ArrayList<>();
        }).start();
        host.onTrendingClosed();
    }

    private void bumpAutoClose() {
        handler.removeCallbacks(autoClose);
        handler.postDelayed(autoClose, AUTO_CLOSE_MS);
    }

    private static int startIndexFor(List<Trending.Title> list, String pkg) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).streamer.pkg.equals(pkg)) return i;
        return 0;
    }

    // ================================================================ keys (SPEC §4)

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (!open) return super.onKeyDown(code, e);
        bumpAutoClose();
        if (tabsFocused) {
            // On the Shows / Movies / Kids toggle: ◀ ▶ (or OK) move between tabs, ▼ into the posters, ▲ back home.
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (tab > 0 && oneStep(e)) showTab(tab - 1, -1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (tab < TABS - 1 && oneStep(e)) showTab(tab + 1, +1); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    if (oneStep(e)) showTab((tab + 1) % TABS, tab == TABS - 1 ? -1 : +1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: setTabsFocused(false); return true;
                case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_BACK: close(); return true;
                default: return super.onKeyDown(code, e);
            }
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: move(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: move(+1); return true;
            case KeyEvent.KEYCODE_DPAD_UP: setTabsFocused(true); return true;   // back up to the toggle
            case KeyEvent.KEYCODE_DPAD_DOWN: return true;          // nothing below the posters
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                watch(); return true;
            case KeyEvent.KEYCODE_BACK: close(); return true;
            default: return super.onKeyDown(code, e);
        }
    }

    private boolean tabsFocused;

    /** One tab per press: ignore the remote's key-repeat and double-sends (so Movies is never skipped). */
    private long lastTabSwitch;
    private boolean oneStep(KeyEvent e) {
        long now = android.os.SystemClock.uptimeMillis();
        if (e.getRepeatCount() > 0 || now - lastTabSwitch < 350) return false;
        lastTabSwitch = now;
        return true;
    }

    /** Moves the remote's "cursor" between the tabs row and the posters. */
    private void setTabsFocused(boolean on) {
        tabsFocused = on;
        styleTabs();
        // While the tabs are selected, the focused poster's glow eases off so it's clear where you are.
        int focus = index();
        if (focus < cards.size()) cards.get(focus).setHighlighted(!on);
    }

    static final int SHOWS = 0, MOVIES = 1, KIDS = 2, TABS = 3;
    private int tab = SHOWS;
    private final int[] pos = new int[TABS];   // each tab remembers its own position

    private List<Trending.Title> listFor(int t) {
        return t == MOVIES ? data.movies() : t == KIDS ? data.kids() : data.shows();
    }

    private int index() { return pos[tab]; }

    private void move(int delta) {
        if (items.isEmpty()) return;
        int i = Math.max(0, Math.min(items.size() - 1, index() + delta));
        if (i == index()) return;
        pos[tab] = i;
        layoutCards(true);
        showInfo(true);
    }

    /** Switches tab; the posters slide in from the side you moved towards. dir 0 = no slide. */
    private void showTab(int newTab, int dir) {
        tab = newTab;
        styleTabs();
        items = listFor(tab);
        if (pos[tab] >= items.size()) pos[tab] = 0;
        buildCards();
        layoutCards(false);
        if (tabsFocused) { int f = index(); if (f < cards.size()) cards.get(f).setHighlighted(false); }
        showInfo(dir != 0);
        if (dir != 0) {
            carousel.animate().cancel();
            carousel.setTranslationX(dir * dp(140));         // Movies slides in from the right, Shows from the left
            carousel.setAlpha(0f);
            carousel.animate().translationX(0).alpha(1f).setDuration(320)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        }
    }

    // ================================================================ carousel (SPEC §3, right side)

    private void buildCards() {
        carousel.removeAllViews();
        cards.clear();
        watchButtons.clear();
        int h = Math.round(carouselHeight() * 0.92f), w = Math.round(h * 2f / 3f);
        for (Trending.Title t : items) {
            GlowTile card = new GlowTile(getContext(), false, 16, 1.0f);
            card.setFocusable(false);
            card.setClickable(false);
            card.setCameraDistance(9000 * getResources().getDisplayMetrics().density);
            card.setGlowColor(t.streamer.color);        // each poster glows in its own streamer colour

            FrameLayout face = new FrameLayout(getContext());
            Ui.ClipImage art = new Ui.ClipImage(getContext(), false, 16, 0xFF1C1D24);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            face.addView(art, match());

            TextView b = badgeView(getContext(), 10);
            styleBadge(b, t.streamer);
            LayoutParams bl = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            bl.topMargin = dp(10);
            bl.rightMargin = dp(10);
            face.addView(b, bl);

            // Title + Watch now, shown only on the focused poster.
            LinearLayout bottom = new LinearLayout(getContext());
            bottom.setOrientation(LinearLayout.VERTICAL);
            bottom.setPadding(dp(14), dp(50), dp(14), dp(14));
            GradientDrawable fade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000, 0xF0000000});
            fade.setCornerRadii(new float[]{0, 0, 0, 0, dp(16), dp(16), dp(16), dp(16)});
            bottom.setBackground(fade);
            TextView name = Ui.text(getContext(), t.name, 17, 0xFFFFFFFF, true);
            name.setSingleLine(false);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            bottom.addView(name);
            Watch watch = new Watch(getContext());
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
            wl.topMargin = dp(10);
            bottom.addView(watch, wl);
            bottom.setAlpha(0f);
            face.addView(bottom, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            View dim = new View(getContext());
            GradientDrawable dimBg = new GradientDrawable();
            dimBg.setCornerRadius(dp(16));
            dimBg.setColor(0xFF000000);
            dim.setBackground(dimBg);
            dim.setAlpha(0.5f);
            face.addView(dim, match());

            face.setTag(new View[]{bottom, dim, art});
            card.addView(face, new LayoutParams(w, h));
            card.setTag(t);
            carousel.addView(card, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            cards.add(card);
            watchButtons.add(watch);
            // Posters load lazily in layoutCards(), only near the focused card.
        }
    }

    private int carouselHeight() {
        int h = carousel.getHeight();
        if (h > 0) return h;
        return Math.round(getResources().getDisplayMetrics().heightPixels * 0.90f) - dp(28 + 22 + 56 + 10);
    }

    /** Places each poster: focused centre-front, neighbours smaller, angled ~55° away and dimmed. */
    private void layoutCards(boolean animate) {
        int focus = index();
        int cw = cards.isEmpty() ? 0 : Math.round(carouselHeight() * 0.92f * 2f / 3f);
        for (int i = 0; i < cards.size(); i++) {
            GlowTile card = cards.get(i);
            int d = i - focus, ad = Math.abs(d), sign = Integer.signum(d);
            float tx, scale, rot, alpha, dim;
            if (d == 0) { tx = 0; scale = 1f; rot = 0; alpha = 1f; dim = 0f; }
            else if (ad == 1) { tx = sign * cw * 0.86f; scale = 0.70f; rot = -sign * 55; alpha = 1f; dim = 0.45f; }
            else if (d < -1) {
                // Left side keeps only the poster you just passed. Older ones tuck in behind it and fade,
                // instead of sliding further left into the details.
                tx = -cw * 0.80f; scale = 0.62f; rot = 55; alpha = 0f; dim = 0.6f;
            }
            else if (ad == 2) { tx = sign * cw * 1.30f; scale = 0.62f; rot = -sign * 55; alpha = 0.7f; dim = 0.6f; }
            else { tx = sign * cw * 1.62f; scale = 0.55f; rot = -sign * 55; alpha = 0f; dim = 0.7f; }
            card.setElevation(20 - ad);
            View[] parts = (View[]) ((View) card.getChildAt(0)).getTag();

            // With 50 titles, only keep posters in memory near the focused one.
            Trending.Title t = (Trending.Title) card.getTag();
            Ui.ClipImage art = (Ui.ClipImage) parts[2];
            if (ad <= 4) {
                if (art.getDrawable() == null) data.loadPoster(t, () -> {
                    if (t.poster != null && art.getDrawable() == null) art.setImageBitmap(t.poster);
                });
            } else if (ad > 6 && art.getDrawable() != null) {
                art.setImageDrawable(null);
                data.releasePoster(t);
            }
            // Far-away cards aren't drawn at all; when one comes back into range it appears in place.
            boolean wasHidden = card.getVisibility() != VISIBLE;
            card.setVisibility(ad <= 3 ? VISIBLE : INVISIBLE);
            if (animate && !wasHidden) {
                card.animate().translationX(tx).scaleX(scale).scaleY(scale).rotationY(rot)
                        .setDuration(MOVE_MS).setInterpolator(MOVE_EASE).start();
                // Fading out is quick (so nothing lingers mid-slide); fading in follows the move.
                card.animate().alpha(alpha).setDuration(alpha < card.getAlpha() && alpha == 0f ? 140 : MOVE_MS)
                        .setInterpolator(MOVE_EASE).start();
                parts[0].animate().alpha(d == 0 ? 1f : 0f).setDuration(d == 0 ? 300 : 150).start();
                parts[1].animate().alpha(dim).setDuration(MOVE_MS).start();
            } else {
                card.setTranslationX(tx); card.setScaleX(scale); card.setScaleY(scale);
                card.setRotationY(rot); card.setAlpha(alpha);
                parts[0].setAlpha(d == 0 ? 1f : 0f);
                parts[1].setAlpha(dim);
            }
            card.setHighlighted(d == 0 && !tabsFocused);
        }
    }

    // ================================================================ info column (SPEC §3, left)

    private void showInfo(boolean crossFade) {
        if (items.isEmpty()) {
            info.setAlpha(1f);
            for (int i = 0; i < info.getChildCount(); i++) info.getChildAt(i).setVisibility(GONE);
            emptyNote.setVisibility(VISIBLE);
            emptyNote.setText(data.hasKey() ? "Loading what's trending…" : "Add a TMDB key to see what's trending.");
            return;
        }
        emptyNote.setVisibility(GONE);
        Trending.Title t = items.get(index());
        Runnable fill = () -> {
            for (int i = 0; i < info.getChildCount(); i++) info.getChildAt(i).setVisibility(VISIBLE);
            emptyNote.setVisibility(GONE);
            styleBadge(badge, t.streamer);
            onStreamer.setText("ON " + t.streamer.label.toUpperCase(Locale.US));
            title.setText(t.name);
            StringBuilder f = new StringBuilder();
            if (!t.year.isEmpty()) f.append(t.year);
            if (!t.length.isEmpty()) f.append(f.length() > 0 ? "  ·  " : "").append(t.length);
            if (t.tmdbScore > 0) f.append(f.length() > 0 ? "  ·  " : "").append(String.format(Locale.US, "★ %.1f", t.tmdbScore));
            facts.setText(f);
            if (!t.rating.isEmpty()) {
                facts.setText(new android.text.SpannableStringBuilder()
                        .append(" " + t.rating + " ", new RatingBox(0xE6FFFFFF, dp(1), dp(4)), 0)
                        .append("  ").append(f));
            }
            rtChip.setText("🍅 " + t.rt + "  Critics");
            rtChip.setVisibility(t.rt.isEmpty() ? GONE : VISIBLE);
            audChip.setText("👥 " + t.audience + "  Audience");
            audChip.setVisibility(t.audience.isEmpty() ? GONE : VISIBLE);
            chips.setVisibility(t.rt.isEmpty() && t.audience.isEmpty() ? GONE : VISIBLE);
            ((LinearLayout.LayoutParams) audChip.getLayoutParams()).leftMargin = t.rt.isEmpty() ? 0 : dp(8);
            genres.removeAllViews();
            int chars = 0;
            for (String g : t.genres) {
                if (chars > 0 && chars + g.length() > 30) break;   // only as many pills as fit on one line
                chars += g.length() + 3;
                TextView p = Ui.text(getContext(), g, 12, 0xFFFFFFFF, false);
                p.setPadding(dp(10), dp(4), dp(10), dp(4));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                p.setBackground(bg);
                LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                gl.rightMargin = dp(6);
                genres.addView(p, gl);
            }
            genres.setVisibility(t.genres.isEmpty() ? GONE : VISIBLE);
            desc.setText(t.overview);
            desc.setVisibility(t.overview.isEmpty() ? GONE : VISIBLE);
            cast.setText(t.cast.isEmpty() ? "" : "Starring  " + TextUtils.join(", ", t.cast));
            cast.setVisibility(t.cast.isEmpty() ? GONE : VISIBLE);
            tintGenres();
        };
        if (crossFade) {
            info.animate().cancel();
            info.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                fill.run();
                info.animate().alpha(1f).setDuration(220).start();
            }).start();
        } else {
            info.setAlpha(1f);
            fill.run();
        }
        setHeaderIcon(t.streamer);
        animateAccent(t.streamer.color);
    }

    private void setHeaderIcon(Trending.Streamer s) {
        try {
            // Same wide TV banner the home row uses (crisp logo), falling back to the app icon.
            PackageManager pm = getContext().getPackageManager();
            Intent li = pm.getLeanbackLaunchIntentForPackage(s.pkg);
            Drawable d = li != null ? pm.getActivityBanner(li) : null;
            if (d == null) d = pm.getApplicationBanner(s.pkg);
            boolean banner = d != null;
            if (d == null) d = pm.getApplicationIcon(s.pkg);
            headerIcon.setScaleType(banner ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            headerIcon.setImageDrawable(d);
        } catch (Exception e) {
            headerIcon.setImageDrawable(null);
        }
    }

    // ================================================================ accent colour (SPEC §5)

    private void animateAccent(int target) {
        if (target == accent) return;
        if (accentAnim != null) accentAnim.cancel();
        accentAnim = ValueAnimator.ofObject(new ArgbEvaluator(), accent, target);
        accentAnim.setDuration(ACCENT_MS);
        accentAnim.addUpdateListener(a -> applyAccent((int) a.getAnimatedValue()));
        accentAnim.start();
    }

    private void applyAccent(int color) {
        accent = color;
        panelGlow.setColor(color);
        headerRing.setStroke(dp(2), color);
        headerIcon.setOutlineAmbientShadowColor(color);
        headerIcon.setOutlineSpotShadowColor(color);
        int focus = index();
        // (posters already glow in their own streamer colour)
        for (Watch w : watchButtons) w.setAccent(color);
        styleTabs();
        tintGenres();
    }

    private void tintGenres() {
        for (int i = 0; i < genres.getChildCount(); i++) {
            View v = genres.getChildAt(i);
            if (v.getBackground() instanceof GradientDrawable) {
                GradientDrawable g = (GradientDrawable) v.getBackground();
                g.setColor((accent & 0x00FFFFFF) | 0x38000000);
                g.setStroke(Math.max(1, dp(1)), (accent & 0x00FFFFFF) | 0x80000000);
            }
        }
    }

    private void styleTabs() {
        styleTab(tabShows, tabShowsBg, tab == SHOWS);
        styleTab(tabMovies, tabMoviesBg, tab == MOVIES);
        styleTab(tabKids, tabKidsBg, tab == KIDS);
    }

    private void styleTab(TextView t, GradientDrawable bg, boolean active) {
        // The tab being shown is always lit: solid white with a rim in the streamer colour.
        // When the toggle itself is selected (you're "on" it with the remote), the lit tab grows
        // and glows harder and the other tab brightens, so it's obvious ◀ ▶ will switch.
        boolean onToggle = tabsFocused;
        bg.setColor(active ? 0xFFF8F9FA : (onToggle ? 0x40FFFFFF : 0x1AFFFFFF));
        bg.setStroke(Math.max(1, dp(active ? (onToggle ? 3.5f : 2f) : 1.2f)),
                active ? accent : (onToggle ? 0x99FFFFFF : 0x2EFFFFFF));
        t.setTextColor(active ? 0xFF15161A : (onToggle ? 0xE6FFFFFF : 0x73FFFFFF));
        float s = active ? (onToggle ? 1.14f : 1.0f) : (onToggle ? 1.0f : 0.94f);
        t.animate().scaleX(s).scaleY(s).setDuration(220).start();
        t.setElevation(active ? dp(onToggle ? 24 : 8) : 0);
        t.setOutlineAmbientShadowColor(accent);
        t.setOutlineSpotShadowColor(accent);
    }

    // ================================================================ watch (SPEC §7)

    /** Opens the title's streaming app: its search for the title where supported, else the app. */
    private void watch() {
        if (items.isEmpty()) return;
        Trending.Title t = items.get(index());
        Context c = getContext();
        String q = Uri.encode(t.name);
        String[] links;
        switch (t.streamer.id) {
            case "netflix": links = new String[]{"https://www.netflix.com/search?q=" + q}; break;
            case "disney": links = new String[]{"https://www.disneyplus.com/search?q=" + q}; break;
            case "prime": links = new String[]{"https://www.primevideo.com/search/?phrase=" + q}; break;
            case "apple": links = new String[]{"https://tv.apple.com/search?term=" + q}; break;
            default: links = new String[0];
        }
        for (String link : links) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(t.streamer.pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                close();
                return;
            } catch (Exception ignored) { }
        }
        try {
            Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(t.streamer.pkg);
            if (i == null) i = c.getPackageManager().getLaunchIntentForPackage(t.streamer.pkg);
            if (i != null) {
                c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                close();
                return;
            }
        } catch (Exception ignored) { }
        Toast.makeText(c, "Couldn't open " + t.streamer.label, Toast.LENGTH_SHORT).show();
    }

    // ================================================================ small views

    private TextView tab(Context c, String label, GradientDrawable bg) {
        TextView t = Ui.text(c, label, 15, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(20), dp(8), dp(20), dp(8));
        bg.setCornerRadius(dp(20));
        t.setBackground(bg);
        return t;
    }

    private TextView badgeView(Context c, float sp) {
        TextView b = Ui.text(c, "", sp, 0xFFFFFFFF, true);
        b.setPadding(dp(7), dp(2), dp(7), dp(2));
        b.setBackground(new GradientDrawable());
        return b;
    }

    private void styleBadge(TextView b, Trending.Streamer s) {
        b.setText(s.badge);
        b.setTextColor(s.badgeFg);
        GradientDrawable g = (GradientDrawable) b.getBackground();
        g.setCornerRadius(dp(5));
        g.setColor(s.badgeBg);
        g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
    }

    private TextView chip(Context c) {
        TextView t = Ui.text(c, "", 12, 0xFFFFFFFF, false);
        t.setPadding(dp(8), dp(4), dp(10), dp(4));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(0x26FFFFFF);
        g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        t.setBackground(g);
        return t;
    }

    /** White "▶ Watch now" button with a rim and soft glow in the streamer colour. */
    private final class Watch extends TextView {
        private final GradientDrawable bg = new GradientDrawable();
        Watch(Context c) {
            super(c);
            setText("▶  Watch now");
            setTextSize(15);
            setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            setTextColor(0xFF15161A);
            setGravity(Gravity.CENTER);
            bg.setCornerRadius(dp(19));
            bg.setColor(0xFFF8F9FA);
            setBackground(bg);
            setElevation(dp(12));
            setAccent(accent);
        }
        void setAccent(int color) {
            bg.setStroke(Math.max(1, dp(2)), color);
            setOutlineAmbientShadowColor(color);
            setOutlineSpotShadowColor(color);
        }
    }

    /** Outlined box around the content rating (TV-14, PG-13 …) inside the facts line. */
    private static final class RatingBox extends android.text.style.ReplacementSpan {
        private final int color; private final float stroke, radius;
        RatingBox(int color, float stroke, float radius) { this.color = color; this.stroke = stroke; this.radius = radius; }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return Math.round(p.measureText(text, start, end) + stroke * 4);
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            float w = p.measureText(text, start, end);
            Paint.FontMetrics fm = p.getFontMetrics();
            RectF r = new RectF(x, y + fm.ascent - stroke, x + w + stroke * 4, y + fm.descent + stroke);
            int old = p.getColor(); Paint.Style st = p.getStyle(); float sw = p.getStrokeWidth();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(stroke); p.setColor(color);
            c.drawRoundRect(r, radius, radius, p);
            p.setStyle(st); p.setStrokeWidth(sw); p.setColor(old);
            c.drawText(text, start, end, x + stroke * 2, y, p);
        }
    }

    /** Soft outer glow around the panel, rendered once and tinted to the current streamer colour. */
    static final class PanelGlow extends View {   // shared with the All apps drawer and the screensaver scores panel
        final int margin;
        private final int corner;
        private Bitmap halo;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF dst = new RectF();
        PanelGlow(Context c, int w, int h, int corner) {
            this(c, corner);
            halo = build(w, h);
        }
        /** Sizes itself: the halo is (re)drawn whenever the view changes size (panel height varies). */
        PanelGlow(Context c, int corner) {
            super(c);
            margin = Ui.dp(c, 40);
            this.corner = corner;
        }
        private Bitmap build(int w, int h) {
            // Draw at half size (it's a blur anyway) to keep memory low.
            int bw = Math.max(2, (w + 2 * margin) / 2), bh = Math.max(2, (h + 2 * margin) / 2);
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8);
            Canvas cv = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(getContext(), 12) / 2f);
            p.setMaskFilter(new BlurMaskFilter(Ui.dp(getContext(), 22) / 2f, BlurMaskFilter.Blur.NORMAL));
            RectF r = new RectF(margin / 2f, margin / 2f, bw - margin / 2f, bh - margin / 2f);
            cv.drawRoundRect(r, corner / 2f, corner / 2f, p);
            return b;
        }
        // While the panel is growing / shrinking the old halo is stretched to fit, and redrawn crisply
        // once the size settles (redrawing a blur on every animation frame would stutter).
        private final Runnable rebuild = this::rebuildHalo;
        private void rebuildHalo() {
            int w = getWidth(), h = getHeight();
            if (w > 2 * margin && h > 2 * margin) { halo = build(w - 2 * margin, h - 2 * margin); invalidate(); }
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (w <= 2 * margin || h <= 2 * margin) return;
            if (halo != null && Math.abs(halo.getHeight() * 2 - h) <= 2 && Math.abs(halo.getWidth() * 2 - w) <= 2) return;
            removeCallbacks(rebuild);
            if (halo == null) rebuild.run(); else postDelayed(rebuild, 120);
        }
        void setColor(int color) {
            // The halo is an alpha-only mask, so it's drawn in the paint's own colour.
            paint.setColor(color);
            paint.setAlpha(210);
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            if (halo == null) return;
            dst.set(0, 0, getWidth(), getHeight());
            c.drawBitmap(halo, null, dst, paint);
        }
    }

    // ================================================================ helpers

    private LinearLayout.LayoutParams topMargin(int dpTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(dpTop);
        return lp;
    }

    private static LayoutParams match() {
        return new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    @SuppressWarnings("unused") private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
}
