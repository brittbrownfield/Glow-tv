package com.glowhome.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Frosted live-game card that drops down from the home screen's score pill (like the forecast):
 * score + win probability, the current drive and last play, your team's leaders, and the
 * team stats side by side. Refreshes every 30 s while open.
 */
class StatsPanel extends FrameLayout {

    private final Sports sports;
    private final LinearLayout body;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Sports.Game game;
    private Sports.Stats stats;
    private boolean open;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!open || game == null) return;
            Sports.Game g = game;
            sports.stats(g, s -> { if (open && game == g) { stats = s; fill(); } });
            handler.postDelayed(this, 30_000);
        }
    };

    StatsPanel(Context c, Sports sports) {
        super(c);
        this.sports = sports;
        setVisibility(GONE);
        setClipChildren(false);
        Frost.Glass card = new Frost.Glass(c, false, 22);
        card.setDarker(true);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(14), dp(24), dp(16));
        card.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(card, new FrameLayout.LayoutParams(dp(620), ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    boolean isOpen() { return open; }
    Sports.Game game() { return game; }

    void open(Sports.Game g) {
        boolean wasOpen = open;
        if (!wasOpen || game == null || !game.eventId.equals(g.eventId)) stats = null;
        game = g;
        open = true;
        fill();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
        if (wasOpen) return;
        setVisibility(VISIBLE);
        animate().cancel();
        setAlpha(0f);
        setTranslationY(-dp(24));
        animate().alpha(1f).translationY(0).setDuration(300)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    /** New scoreboard numbers for the game on show (score / clock update instantly). */
    void update(Sports.Game g) {
        if (open && game != null && game.eventId.equals(g.eventId)) { game = g; fill(); }
    }

    void close() {
        if (!open) return;
        open = false;
        handler.removeCallbacks(refresh);
        animate().cancel();
        animate().alpha(0f).translationY(-dp(16)).setDuration(200)
                .withEndAction(() -> setVisibility(GONE)).start();
    }

    // ---------------------------------------------------------------- layout

    private void fill() {
        body.removeAllViews();
        Sports.Game g = game;
        Context c = getContext();
        int usColor = g.team.color, themColor = stats == null ? 0xFF9AA0A6 : stats.themColor;

        // Score line:  [logo] DAL 21      Q3 · 8:42      17 WSH [logo]
        LinearLayout score = new LinearLayout(c);
        score.setGravity(Gravity.CENTER_VERTICAL);
        score.addView(logo(g.usLogo, 34));
        score.addView(text(g.usAbbr + "  " + g.usScore, 28, 0xFFFFFFFF, true), lpMargins(10, 0));
        TextView mid = text(g.detail, 15, 0xE6FFFFFF, false);
        mid.setGravity(Gravity.CENTER);
        score.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        score.addView(text(g.themScore + "  " + g.themAbbr, 28, 0xFFFFFFFF, true), lpMargins(0, 10));
        score.addView(logo(g.themLogo, 34));
        body.addView(score);

        // Who has the ball · down & distance · channel
        StringBuilder sit = new StringBuilder();
        if (g.usHasBall) sit.append("🏈 ").append(g.usAbbr).append(" ball");
        else if (g.themHasBall) sit.append("🏈 ").append(g.themAbbr).append(" ball");
        if (!g.down.isEmpty()) sit.append(sit.length() > 0 ? "  ·  " : "").append(g.down);
        if (!g.broadcast.isEmpty()) sit.append(sit.length() > 0 ? "  ·  " : "").append(g.broadcast);
        if (sit.length() > 0) {
            TextView s = text(sit.toString(), 13, 0xB3FFFFFF, false);
            s.setGravity(Gravity.CENTER);
            body.addView(s, matchTop(4));
        }

        if (stats == null) {
            TextView l = text("Loading game stats…", 14, 0x99FFFFFF, false);
            l.setGravity(Gravity.CENTER);
            body.addView(l, matchTop(18));
            return;
        }

        // Win probability bar
        if (stats.usWinPct >= 0) {
            LinearLayout wpRow = new LinearLayout(c);
            wpRow.setGravity(Gravity.CENTER_VERTICAL);
            wpRow.addView(text(stats.usWinPct + "%", 13, 0xFFFFFFFF, true), new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView lbl = text("Win probability", 12, 0x99FFFFFF, false);
            lbl.setGravity(Gravity.CENTER);
            wpRow.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView them = text((100 - stats.usWinPct) + "%", 13, 0xFFFFFFFF, true);
            them.setGravity(Gravity.END);
            wpRow.addView(them, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(wpRow, matchTop(8));
            body.addView(splitBar(stats.usWinPct, 100 - stats.usWinPct, usColor, themColor, 8, 4));
        }

        divider();

        // Two columns: left = last play, drive, leaders; right = team stats.
        LinearLayout cols = new LinearLayout(c);
        LinearLayout left = new LinearLayout(c), right = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lcp.rightMargin = dp(22);
        cols.addView(left, lcp);
        cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(cols);

        if (!stats.lastPlay.isEmpty()) {
            left.addView(text("LAST PLAY", 11, 0x99FFFFFF, true));
            TextView lp = text(stats.lastPlay, 13, 0xF2FFFFFF, false);
            lp.setSingleLine(false);
            lp.setMaxLines(2);
            lp.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(lp, matchTop(3));
        }
        if (!stats.drive.isEmpty()) left.addView(text(stats.drive, 12, 0xB3FFFFFF, false), matchTop(5));
        if (!stats.leaders.isEmpty()) {
            left.addView(text(g.usName.toUpperCase(java.util.Locale.US) + " LEADERS", 11, 0x99FFFFFF, true), matchTop(10));
            for (String[] l : stats.leaders) {
                LinearLayout r = new LinearLayout(c);
                r.addView(text(l[0], 12, 0x99FFFFFF, false), new LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT));
                r.setGravity(Gravity.CENTER_VERTICAL);
                TextView who = text(l[1] + "  ", 13, 0xFFFFFFFF, true);
                r.addView(who);
                TextView line = text(l[2], 12, 0xC7FFFFFF, false);
                line.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(line, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                left.addView(r, matchTop(4));
            }
        }

        if (!stats.rows.isEmpty()) {
            LinearLayout h = new LinearLayout(c);
            h.addView(text(g.usAbbr, 11, 0x99FFFFFF, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView ht = text(g.themAbbr, 11, 0x99FFFFFF, true);
            ht.setGravity(Gravity.END);
            h.addView(ht, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            right.addView(h);
            for (String[] row : stats.rows) {
                LinearLayout r = new LinearLayout(c);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.addView(text(row[1], 14, 0xFFFFFFFF, true), new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView label = text(row[0], 12, 0xB3FFFFFF, false);
                label.setGravity(Gravity.CENTER);
                r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView t = text(row[2], 14, 0xFFFFFFFF, true);
                t.setGravity(Gravity.END);
                r.addView(t, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
                right.addView(r, matchTop(3));
                double a = number(row[1]), b = number(row[2]);
                if (a + b > 0) right.addView(splitBar(a, b, usColor, themColor, 3, 2));
            }
        }
    }

    /** "340" → 340, "7-14" → 7/14, "30:22" → minutes. */
    private static double number(String v) {
        try {
            if (v.contains(":")) { String[] p = v.split(":"); return Integer.parseInt(p[0]) + Integer.parseInt(p[1]) / 60.0; }
            if (v.contains("-")) { String[] p = v.split("-"); double n = Double.parseDouble(p[1]); return n == 0 ? 0 : Double.parseDouble(p[0]) / n; }
            return Double.parseDouble(v);
        } catch (Exception e) { return 0; }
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) Math.max(a, 0.001));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) Math.max(b, 0.001));
        rp.leftMargin = dp(2);
        bar.addView(l, lp);
        bar.addView(r, rp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        blp.topMargin = dp(topDp);
        bar.setLayoutParams(blp);
        return bar;
    }

    private void divider() {
        View line = new View(getContext());
        line.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        ll.topMargin = dp(12);
        ll.bottomMargin = dp(10);
        body.addView(line, ll);
    }

    private ImageView logo(String url, int sizeDp) {
        ImageView v = new ImageView(getContext());
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        sports.logo(url, v::setImageBitmap);
        return v;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = Ui.text(getContext(), s, sp, color, bold);
        t.setShadowLayer(3, 0, 1, 0x55000000);
        return t;
    }

    private LinearLayout.LayoutParams lpMargins(int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(leftDp);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    private LinearLayout.LayoutParams matchTop(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }
}
