package com.glowhome.tv;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * A frosted-glass weather card that slides down from the weather button:
 * now (condition, feels-like, sunrise/sunset) and the next few days.
 */
class ForecastPanel extends FrameLayout {

    private final Frost.Glass card;
    private final LinearLayout body;
    private boolean open;

    ForecastPanel(Context c) {
        super(c);
        setVisibility(GONE);
        setClipChildren(false);

        card = new Frost.Glass(c, false, 22);
        card.setDarker(true);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(26), dp(20), dp(26), dp(22));
        card.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(card, new FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    boolean isOpen() { return open; }

    void open(Weather w) {
        fill(w);
        open = true;
        setVisibility(VISIBLE);
        animate().cancel();
        setAlpha(0f);
        setTranslationY(-dp(24));
        animate().alpha(1f).translationY(0).setDuration(300)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    void close() {
        if (!open) return;
        open = false;
        animate().cancel();
        animate().alpha(0f).translationY(-dp(16)).setDuration(200)
                .withEndAction(() -> setVisibility(GONE)).start();
    }

    private void fill(Weather w) {
        body.removeAllViews();
        Context c = getContext();

        String place = w.place();
        TextView where = Ui.text(c, place.isEmpty() ? "Weather" : place, 15, 0xCCFFFFFF, false);
        body.addView(where);

        LinearLayout now = new LinearLayout(c);
        now.setGravity(Gravity.CENTER_VERTICAL);
        TextView big = Ui.text(c, w.nowIcon() + " " + w.nowTemp(), 40, 0xFFFFFFFF, false);
        now.addView(big);
        LinearLayout desc = new LinearLayout(c);
        desc.setOrientation(LinearLayout.VERTICAL);
        desc.setPadding(dp(16), 0, 0, 0);
        desc.addView(Ui.text(c, w.nowCondition(), 18, 0xFFFFFFFF, false));
        desc.addView(Ui.text(c, w.nowFeels(), 14, 0xB3FFFFFF, false));
        now.addView(desc);
        body.addView(now);

        if (!w.sunTimes().isEmpty()) {
            TextView sun = Ui.text(c, w.sunTimes(), 13, 0x99FFFFFF, false);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = dp(4);
            body.addView(sun, sl);
        }

        View line = new View(c);
        line.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        ll.topMargin = dp(14);
        ll.bottomMargin = dp(6);
        body.addView(line, ll);

        List<Weather.Day> days = w.days();
        if (days.isEmpty()) {
            body.addView(Ui.text(c, "Forecast loading…", 15, 0xB3FFFFFF, false));
            return;
        }
        for (Weather.Day d : days) {
            LinearLayout r = new LinearLayout(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(7), 0, dp(7));
            TextView name = Ui.text(c, d.name, 16, 0xFFFFFFFF, false);
            r.addView(name, new LinearLayout.LayoutParams(dp(118), ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(Ui.text(c, d.icon, 18, 0xFFFFFFFF, false), new LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView rain = Ui.text(c, d.rainChance >= 10 ? String.format(Locale.US, "💧%d%%", d.rainChance) : "", 13, 0xB3BFE3FF, false);
            r.addView(rain, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView hi = Ui.text(c, d.high + "°", 16, 0xFFFFFFFF, true);
            hi.setGravity(Gravity.END);
            r.addView(hi, new LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView lo = Ui.text(c, d.low + "°", 16, 0x99FFFFFF, false);
            lo.setGravity(Gravity.END);
            r.addView(lo, new LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(r);
        }
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }
}
