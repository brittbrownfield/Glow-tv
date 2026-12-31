package com.glowhome.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * The screensaver's frosted "Your teams" panel (far right). Hidden unless one of your teams
 * has a game today, is playing now, or played in the last day. Live games sit on top with a
 * breathing glow in the team's colour; upcoming games show kickoff time and channel; finals
 * show the score with W / L.
 */
class ScoresPanel extends FrameLayout {

    private final Sports sports;
    private final ImageView frost;
    private final LinearLayout list;
    private final Runnable frostRefresh;

    ScoresPanel(Context c, Sports sports) {
        super(c);
        this.sports = sports;
        setVisibility(GONE);
        setClipChildren(false);

        // Frosted glass: the photo behind the panel, blurred, plus a milky tint, rim and highlight.
        FrameLayout glass = new FrameLayout(c);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(22));
        shape.setColor(0x00000000);
        glass.setBackground(shape);
        glass.setClipToOutline(true);
        frost = new ImageView(c);
        frost.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frost.setRenderEffect(RenderEffect.createBlurEffect(dp(26), dp(26), Shader.TileMode.CLAMP));
        glass.addView(frost, new LayoutParams(0, 0));      // sized/positioned to line up with the screen in onLayout
        View tint = new View(c);
        GradientDrawable t = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x47FFFFFF, 0x24FFFFFF, 0x1FFFFFFF});
        tint.setBackground(t);
        glass.addView(tint, match());
        View dark = new View(c);
        dark.setBackgroundColor(0x33000000);
        glass.addView(dark, match());
        View rim = new View(c);
        GradientDrawable r = new GradientDrawable();
        r.setCornerRadius(dp(22));
        r.setStroke(Math.max(1, dp(1.2f)), 0x59FFFFFF);
        rim.setBackground(r);
        glass.addView(rim, match());
        addView(glass, match());

        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18), dp(12), dp(18), dp(12));
        list.setClipChildren(false);
        list.setClipToPadding(false);
        addView(list, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        frostRefresh = () -> { Bitmap b = Frost.soft(); if (b != null) frost.setImageBitmap(b); };
        Frost.onChange(frostRefresh);
        frostRefresh.run();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        // Size to the cards only; the glass layers then fill exactly that (instead of the whole screen).
        View list = this.list, glass = getChildAt(0);
        list.measure(wSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(hSpec), MeasureSpec.AT_MOST));
        int w = list.getMeasuredWidth(), h = list.getMeasuredHeight();
        glass.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // Make the blurred photo inside the panel line up with the real photo behind it.
        View root = getRootView();
        int[] me = new int[2];
        getLocationOnScreen(me);
        int sw = root.getWidth(), sh = root.getHeight();
        if (sw > 0 && (frost.getWidth() != sw || frost.getLeft() != -me[0])) {
            frost.layout(-me[0], -me[1], -me[0] + sw, -me[1] + sh);
        }
    }

    // One game at a time (so the panel stays about as tall as the clock); several games rotate every 8 s.
    private List<Sports.Game> games = new java.util.ArrayList<>();
    private int index;
    private long holdUntil;
    private final android.os.Handler rotHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            if (games.size() > 1 && System.currentTimeMillis() >= holdUntil && !statsOpen) {
                index = (index + 1) % games.size();
                list.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                    render();
                    list.animate().alpha(1f).setDuration(320).start();
                }).start();
            }
            rotHandler.postDelayed(this, 8000);
        }
    };

    void stop() {
        rotHandler.removeCallbacks(rotate);
        statsHandler.removeCallbacksAndMessages(null);
        statsOpen = false;
        statsEvent = null;
        if (statsBox != null && statsBox.getLayoutParams() != null) { statsBox.getLayoutParams().height = 0; statsBox.requestLayout(); statsContent.setAlpha(0f); }
    }

    /** The Trending-style halo behind this panel (set by the screensaver); the panel and halo show / hide together. */
    private TrendingPanel.PanelGlow glow;
    void setGlow(TrendingPanel.PanelGlow g) { glow = g; }
    private View host() { return glow != null && getParent() instanceof View ? (View) getParent() : this; }

    /**
     * New scores. While a game is live, only live games show (several live games rotate).
     * Otherwise one card: today's game, or else your latest result. Nothing for tomorrow.
     */
    void show(List<Sports.Game> all) {
        String current = index < games.size() ? games.get(index).eventId : null;
        List<Sports.Game> pick = new java.util.ArrayList<>();
        for (Sports.Game g : all) if ("in".equals(g.state)) pick.add(g);
        if (pick.isEmpty()) {
            java.util.Calendar today = java.util.Calendar.getInstance(), c = java.util.Calendar.getInstance();
            for (Sports.Game g : all) {
                c.setTimeInMillis(g.start);
                boolean isToday = c.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR)
                        && c.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR);
                if ("pre".equals(g.state) && isToday) { pick.add(g); break; }   // games are sorted by kickoff
            }
            if (pick.isEmpty()) for (Sports.Game g : all) if ("post".equals(g.state)) { pick.add(g); break; }   // newest final first
        }
        games = pick;
        rotHandler.removeCallbacks(rotate);
        View host = host();
        if (host != this) setVisibility(VISIBLE);   // the frame around it shows / hides instead
        if (games.isEmpty()) { list.removeAllViews(); host.animate().alpha(0f).setDuration(400).withEndAction(() -> host.setVisibility(GONE)).start(); return; }
        // A team just scored? Jump to that game and hold it for 30 s.
        long now = System.currentTimeMillis();
        Sports.Game newest = null;
        for (Sports.Game g : games) if (now - g.lastScoredAt < 60_000 && (newest == null || g.lastScoredAt > newest.lastScoredAt)) newest = g;
        index = 0;
        if (newest != null) { index = games.indexOf(newest); holdUntil = now + 30_000; }
        else for (int i = 0; i < games.size(); i++) if (games.get(i).eventId.equals(current)) index = i;
        render();
        if (games.size() > 1) rotHandler.postDelayed(rotate, 8000);
        ensureStatsBox();
        boolean freshScore = newest != null && "in".equals(newest.state) && newest.lastScoredAt > statsScoreSeen;
        if (freshScore) statsScoreSeen = newest.lastScoredAt;
        updateStatsCycle(games.get(index), freshScore);
        if (host.getVisibility() != VISIBLE) {
            host.setAlpha(0f);
            host.setVisibility(VISIBLE);
            host.animate().alpha(1f).setDuration(600).start();
        }
    }

    private void render() {
        list.removeAllViews();
        if (games.isEmpty()) return;
        Sports.Game g = games.get(Math.min(index, games.size() - 1));
        if (glow != null) {
            glow.setColor(g.team.color);   // glows in your team's colour while the game is live
            glow.animate().alpha("in".equals(g.state) ? 1f : 0f).setDuration(500).start();
        }
        LinearLayout head = new LinearLayout(getContext());
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(getContext(), "🏈  Your teams", 16, 0xFFFFFFFF, true);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (games.size() > 1) for (int k = 0; k < games.size(); k++) {
            View d = new View(getContext());
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(k == index ? 0xFFFFFFFF : 0x59FFFFFF);
            d.setBackground(dot);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(6), dp(6));
            dl.leftMargin = dp(5);
            head.addView(d, dl);
        } else if ("in".equals(g.state)) head.addView(Ui.text(getContext(), "Updated live", 12, 0xB3FFFFFF, false));
        list.addView(head);

        View card = "in".equals(g.state) ? liveCard(g) : "pre".equals(g.state) ? upcomingCard(g) : finalCard(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = "in".equals(g.state) ? dp(2) : dp(10);
        list.addView(card, lp);
        if ("in".equals(g.state)) {
            ensureStatsBox();
            if (statsBox.getParent() != null) ((ViewGroup) statsBox.getParent()).removeView(statsBox);
            list.addView(statsBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, g.eventId.equals(statsEvent) ? (statsBox.getLayoutParams() == null ? 0 : Math.max(0, statsBox.getLayoutParams().height)) : 0));
        }
    }

    // ---------------------------------------------------------------- live stats (grows upward)
    // While a game is live the panel opens for 45 s to show stats, closes for 2 min, and repeats.
    // A new score opens it straight away.

    private static final long OPEN_MS = 45_000, CLOSED_MS = 120_000, FIRST_OPEN_MS = 15_000;
    private final android.os.Handler statsHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private FrameLayout statsBox;          // height animates 0 ↔ content height
    private LinearLayout statsContent;
    private boolean statsOpen;
    private long statsScoreSeen;          // last score that already opened the stats
    private String statsEvent;             // game the cycle is running for
    private Sports.Stats stats;
    private android.animation.ValueAnimator heightAnim;

    private final Runnable openStats = () -> setStatsOpen(true);
    private final Runnable closeStats = () -> setStatsOpen(false);

    private void ensureStatsBox() {
        if (statsBox != null) return;
        statsBox = new FrameLayout(getContext());
        statsBox.setClipChildren(true);
        statsContent = new LinearLayout(getContext());
        statsContent.setOrientation(LinearLayout.VERTICAL);
        statsContent.setAlpha(0f);
        statsBox.addView(statsContent, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
    }

    /** Called after each render: starts / keeps / stops the open-close cycle for the game on show. */
    private void updateStatsCycle(Sports.Game g, boolean justScored) {
        boolean statsOn = getContext().getSharedPreferences("glowhome", Context.MODE_PRIVATE).getBoolean("dream_stats", true);   // Glow Settings
        boolean live = statsOn && g != null && "in".equals(g.state);
        if (!live) { statsHandler.removeCallbacksAndMessages(null); statsEvent = null; if (statsOpen) setStatsOpen(false); return; }
        if (!g.eventId.equals(statsEvent)) {
            // New game on show: start closed, open after a short moment.
            statsHandler.removeCallbacksAndMessages(null);
            statsEvent = g.eventId;
            stats = null;
            if (statsOpen) setStatsOpen(false);
            statsHandler.postDelayed(openStats, FIRST_OPEN_MS);
        }
        if (justScored) { statsHandler.removeCallbacksAndMessages(null); setStatsOpen(true); }
        else if (statsOpen) loadStats(g);   // keep the numbers fresh while open (scores poll every 30 s)
    }

    private void setStatsOpen(boolean open) {
        statsHandler.removeCallbacksAndMessages(null);
        Sports.Game g = games.isEmpty() ? null : games.get(Math.min(index, games.size() - 1));
        if (open && (g == null || !"in".equals(g.state))) return;
        statsOpen = open;
        if (open) {
            loadStats(g);
            statsHandler.postDelayed(closeStats, OPEN_MS);
        } else {
            statsContent.animate().alpha(0f).setDuration(200).withEndAction(() -> animateHeight(0)).start();
            if (g != null && "in".equals(g.state)) statsHandler.postDelayed(openStats, CLOSED_MS);
        }
    }

    private void loadStats(Sports.Game g) {
        if (stats != null && g.eventId.equals(statsEvent)) fillStats(g);   // show what we have right away
        sports.stats(g, s -> {
            if (!statsOpen || !g.eventId.equals(statsEvent)) return;
            stats = s;
            fillStats(g);
        });
    }

    private void fillStats(Sports.Game g) {
        if (stats == null) return;
        Context c = getContext();
        statsContent.removeAllViews();
        int us = g.team.color, them = stats.themColor;

        if (stats.usWinPct >= 0) {
            LinearLayout r = row();
            r.addView(Ui.text(c, g.usAbbr + " " + stats.usWinPct + "%", 12, 0xFFFFFFFF, true));
            r.addView(spacer());
            r.addView(Ui.text(c, "Win probability", 11, 0x99FFFFFF, false));
            r.addView(spacer());
            r.addView(Ui.text(c, (100 - stats.usWinPct) + "% " + g.themAbbr, 12, 0xFFFFFFFF, true));
            statsContent.addView(r, topMargin(12));
            statsContent.addView(splitBar(stats.usWinPct, 100 - stats.usWinPct, us, them, 6, 4));
        }
        if (!stats.lastPlay.isEmpty()) {
            statsContent.addView(Ui.text(c, "LAST PLAY", 10, 0x99FFFFFF, true), topMargin(12));
            TextView lp = Ui.text(c, stats.lastPlay, 12, 0xF2FFFFFF, false);
            lp.setSingleLine(false);
            lp.setMaxLines(2);
            lp.setEllipsize(android.text.TextUtils.TruncateAt.END);
            statsContent.addView(lp, topMargin(2));
        }
        int shown = 0;
        for (String[] row : stats.rows) {
            if (!(row[0].equals("Total yards") || row[0].equals("Turnovers") || row[0].equals("Possession"))) continue;
            LinearLayout r = row();
            TextView a = Ui.text(c, row[1], 13, 0xFFFFFFFF, true);
            r.addView(a, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView label = Ui.text(c, row[0], 11, 0xB3FFFFFF, false);
            label.setGravity(Gravity.CENTER);
            r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView b = Ui.text(c, row[2], 13, 0xFFFFFFFF, true);
            b.setGravity(Gravity.END);
            r.addView(b, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
            statsContent.addView(r, topMargin(shown == 0 ? 12 : 6));
            double x = number(row[1]), y = number(row[2]);
            if (x + y > 0) statsContent.addView(splitBar(x, y, us, them, 3, 2));
            shown++;
        }
        statsContent.addView(new View(c), new LinearLayout.LayoutParams(1, dp(8)));   // breathing room above the panel edge

        // Grow to fit, then fade the stats in.
        int w = list.getWidth() - list.getPaddingLeft() - list.getPaddingRight();
        statsContent.measure(MeasureSpec.makeMeasureSpec(Math.max(w, 1), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int target = statsContent.getMeasuredHeight();
        if (statsBox.getLayoutParams() == null || statsBox.getLayoutParams().height != target) {
            animateHeight(target);
            statsContent.animate().alpha(1f).setStartDelay(350).setDuration(350).start();
        } else statsContent.animate().alpha(1f).setStartDelay(0).setDuration(250).start();
    }

    private int statsHeight() { ViewGroup.LayoutParams lp = statsBox.getLayoutParams(); return lp == null ? 0 : Math.max(0, lp.height); }

    private void animateHeight(int to) {
        if (heightAnim != null) heightAnim.cancel();
        int from = statsHeight();
        if (from == to) return;
        heightAnim = android.animation.ValueAnimator.ofInt(from, to);
        heightAnim.setDuration(520);
        heightAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        heightAnim.addUpdateListener(a -> {
            ViewGroup.LayoutParams lp = statsBox.getLayoutParams();
            if (lp == null) return;
            lp.height = (int) a.getAnimatedValue();
            statsBox.setLayoutParams(lp);
        });
        heightAnim.start();
    }

    /** Thin bar split in two team colours (left = you). */
    private View splitBar(double a, double b, int ca, int cb, int heightDp, int topDp) {
        LinearLayout bar = new LinearLayout(getContext());
        GradientDrawable clip = new GradientDrawable();
        clip.setCornerRadius(dp(heightDp));
        clip.setColor(0x26FFFFFF);
        bar.setBackground(clip);
        bar.setClipToOutline(true);
        View l = new View(getContext()), r = new View(getContext());
        l.setBackgroundColor(ca);
        r.setBackgroundColor(cb);
        bar.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) Math.max(a, 0.001)));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) Math.max(b, 0.001));
        rp.leftMargin = dp(2);
        bar.addView(r, rp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        blp.topMargin = dp(topDp);
        bar.setLayoutParams(blp);
        return bar;
    }

    /** "340" → 340, "30:22" → minutes. */
    private static double number(String v) {
        try {
            if (v.contains(":")) { String[] p = v.split(":"); return Integer.parseInt(p[0]) + Integer.parseInt(p[1]) / 60.0; }
            return Double.parseDouble(v);
        } catch (Exception e) { return 0; }
    }

    // ---------------------------------------------------------------- cards

    private View liveCard(Sports.Game g) {
        LinearLayout c = cardBox(true, g.team.color);
        LinearLayout top = row();
        TextView live = Ui.text(getContext(), "LIVE", 11, 0xFFFFFFFF, true);
        live.setPadding(dp(7), dp(1), dp(7), dp(1));
        GradientDrawable lb = new GradientDrawable();
        lb.setCornerRadius(dp(6));
        lb.setColor(0xFFD93025);
        live.setBackground(lb);
        top.addView(live);
        top.addView(spacer());
        top.addView(Ui.text(getContext(), g.detail, 13, 0xE6FFFFFF, false));
        c.addView(top);
        c.addView(teamRow(g.usLogo, g.usName, g.usScore, true, g.usHasBall), topMargin(8));
        c.addView(teamRow(g.themLogo, g.themName, g.themScore, false, g.themHasBall), topMargin(4));
        String sit = (g.usHasBall ? g.usAbbr + " ball" : g.themHasBall ? g.themAbbr + " ball" : "")
                + (g.down.isEmpty() ? "" : (g.usHasBall || g.themHasBall ? " · " : "") + g.down);
        if (!sit.isEmpty()) c.addView(Ui.text(getContext(), sit, 12, 0xC7FFFFFF, false), topMargin(6));
        return c;
    }

    private View upcomingCard(Sports.Game g) {
        LinearLayout c = cardBox(false, g.team.color);
        LinearLayout top = row();
        top.addView(Ui.text(getContext(), Sports.when(g.start), 12, 0xE6FFFFFF, false));
        top.addView(spacer());
        if (!g.broadcast.isEmpty()) top.addView(Ui.text(getContext(), g.broadcast, 12, 0xB3FFFFFF, false));
        c.addView(top);
        LinearLayout r = row();
        r.addView(logo(g.usLogo));
        r.addView(Ui.text(getContext(), g.usName + (g.home ? "  vs  " : "  @  ") + g.themName, 15, 0xFFFFFFFF, false));
        c.addView(r, topMargin(6));
        return c;
    }

    private View finalCard(Sports.Game g) {
        LinearLayout c = cardBox(false, g.team.color);
        LinearLayout top = row();
        top.addView(Ui.text(getContext(), g.detail + (isToday(g.start) ? "" : " · " + dayName(g.start)), 12, 0xE6FFFFFF, false));
        top.addView(spacer());
        boolean tie = g.usScore == g.themScore;
        TextView wl = Ui.text(getContext(), tie ? "T" : g.usWon || g.usScore > g.themScore ? "W" : "L", 13,
                tie ? 0xFFFFFFFF : g.usWon || g.usScore > g.themScore ? 0xFF7DDBA8 : 0xFFFF8A80, true);
        top.addView(wl);
        c.addView(top);
        c.addView(teamRow(g.usLogo, g.usName, g.usScore, true, false), topMargin(6));
        c.addView(teamRow(g.themLogo, g.themName, g.themScore, false, false), topMargin(2));
        return c;
    }

    private LinearLayout teamRow(String logoUrl, String name, int score, boolean us, boolean ball) {
        LinearLayout r = row();
        r.addView(logo(logoUrl));
        TextView n = Ui.text(getContext(), name + (ball ? "  •" : ""), us ? 16 : 15, us ? 0xFFFFFFFF : 0xD9FFFFFF, us);
        r.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(Ui.text(getContext(), String.valueOf(score), us ? 18 : 17, us ? 0xFFFFFFFF : 0xD9FFFFFF, us));
        return r;
    }

    private ImageView logo(String url) {
        ImageView v = new ImageView(getContext());
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
        lp.rightMargin = dp(8);
        v.setLayoutParams(lp);
        sports.logo(url, v::setImageBitmap);
        return v;
    }

    private LinearLayout cardBox(boolean live, int teamColor) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(10), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(live ? 0x8C080C14 : 0x5C080C14);
        bg.setStroke(Math.max(1, dp(live ? 1.6f : 1f)), live ? teamColor : 0x33FFFFFF);
        c.setBackground(bg);
        return c;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private View spacer() {
        View v = new View(getContext());
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    private static boolean isToday(long t) {
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        b.setTimeInMillis(t);
        return a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR) && a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR);
    }

    private static String dayName(long t) {
        long d = System.currentTimeMillis() - t;
        return d < 36 * 3600_000L && !isToday(t) ? "yesterday" : new java.text.SimpleDateFormat("EEE", java.util.Locale.US).format(new java.util.Date(t));
    }

    private LinearLayout.LayoutParams topMargin(int dpTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(dpTop);
        return lp;
    }

    private static LayoutParams match() { return new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); }

    private int dp(float v) { return Ui.dp(getContext(), v); }
}
