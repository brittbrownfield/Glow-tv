package com.glowhome.tv;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

/**
 * Glow TV's screensaver: the same seasonal (and night-time) photos as the home screen,
 * slowly fading and drifting, with a large clock, the date and the weather.
 * Any button on the remote ends it.
 */
public class GlowDream extends DreamService {

    private Artwork artwork;
    private Weather weather;
    private WeatherFx fx;
    private ImageView front, back;
    private int generation;
    private View dim;
    private TextView weatherLine, credit;
    private Sports sports;
    private ScoresPanel scores;
    private int wxCode = -1;
    private String wxTemp;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable nightCheck = new Runnable() {
        @Override public void run() {
            boolean night = Weather.isNight();
            dim.animate().alpha(night ? 0.30f : 0.08f).setDuration(3000).start();
            applyWeather();
            handler.postDelayed(this, 60_000);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);       // any key wakes the TV back to where you were
        setFullscreen(true);
        setScreenBright(true);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        back = photo();
        front = photo();
        root.addView(back, match());
        root.addView(front, match());

        dim = new View(this);
        dim.setBackgroundColor(0xFF000000);
        dim.setAlpha(Weather.isNight() ? 0.30f : 0.08f);
        root.addView(dim, match());

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xB3000000, 0x40000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 300), Gravity.BOTTOM));

        fx = new WeatherFx(this);
        root.addView(fx, match());

        // Clock, date and weather, bottom-left.
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(84);
        clock.setTextColor(0xFFFFFFFF);
        clock.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        clock.setShadowLayer(16, 0, 2, 0x99000000);
        info.addView(clock);
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, MMMM d");
        date.setFormat24Hour("EEEE, d MMMM");
        date.setTextSize(22);
        date.setTextColor(0xE6FFFFFF);
        date.setShadowLayer(10, 0, 1, 0x99000000);
        info.addView(date);
        weatherLine = Ui.text(this, "", 22, 0xE6FFFFFF, false);
        weatherLine.setSingleLine(false);
        weatherLine.setShadowLayer(10, 0, 1, 0x99000000);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wl.topMargin = Ui.dp(this, 6);
        info.addView(weatherLine, wl);
        // Fixed width so the clock/date never get cut off when their text changes after layout.
        FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(Ui.dp(this, 720),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        il.leftMargin = Ui.dp(this, 64);
        il.bottomMargin = Ui.dp(this, 48);
        root.addView(info, il);

        credit = Ui.text(this, "", 10, 0x80FFFFFF, false);
        credit.setShadowLayer(4, 0, 1, 0xAA000000);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        cl.rightMargin = Ui.dp(this, 24);
        cl.bottomMargin = Ui.dp(this, 10);
        root.addView(credit, cl);

        // Frosted "Your teams" panel on the far right (only when one of your teams has a game).
        sports = new Sports();
        scores = new ScoresPanel(this, sports);
        int sw = getResources().getDisplayMetrics().widthPixels;
        // Same soft halo as the Trending page, around the whole panel, in your team's colour while a game is live.
        FrameLayout scoresFrame = new FrameLayout(this) {
            // Size to the panel (plus the halo margin); the halo then fills exactly that.
            @Override protected void onMeasure(int w, int h) {
                View glowV = getChildAt(0), panelV = getChildAt(1);
                measureChildWithMargins(panelV, w, 0, h, 0);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelV.getLayoutParams();
                int fw = panelV.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
                int fh = panelV.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
                glowV.measure(MeasureSpec.makeMeasureSpec(fw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fh, MeasureSpec.EXACTLY));
                setMeasuredDimension(fw, fh);
            }
        };
        scoresFrame.setClipChildren(false);
        scoresFrame.setVisibility(View.GONE);
        TrendingPanel.PanelGlow scoresGlow = new TrendingPanel.PanelGlow(this, Ui.dp(this, 22));
        scoresGlow.setAlpha(0f);
        scoresFrame.addView(scoresGlow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int halo = scoresGlow.margin;
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Math.round(sw * 0.30f), ViewGroup.LayoutParams.WRAP_CONTENT);
        pl.setMargins(halo, halo, halo, halo);
        scoresFrame.addView(scores, pl);
        scores.setGlow(scoresGlow);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.BOTTOM);
        sl.bottomMargin = Ui.dp(this, 48) - halo;   // bottom lines up with the clock / weather on the left
        sl.rightMargin = Math.round(sw * 0.035f) - halo;
        root.addView(scoresFrame, sl);

        setContentView(root);

        artwork = new Artwork(this);
        weather = new Weather(this);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        Weather.loadNightPref(this);   // Glow Settings
        artwork.start(this::show);
        weather.start((icon, temp, code, day) -> { wxCode = code; wxTemp = temp; applyWeather(); });
        boolean fxOn = getSharedPreferences("glowhome", MODE_PRIVATE).getBoolean("fx_on", true);   // Glow Settings
        fx.setVisibility(fxOn ? View.VISIBLE : View.INVISIBLE);
        fx.setRunning(fxOn);
        handler.post(nightCheck);
        sports.start(scores::show);
    }

    @Override
    public void onDreamingStopped() {
        super.onDreamingStopped();
        artwork.stop();
        weather.stop();
        fx.setRunning(false);
        handler.removeCallbacks(nightCheck);
        sports.stop();
        scores.stop();
    }

    private void applyWeather() {
        if (wxCode < 0) return;
        boolean day = !Weather.isNight();
        String cond = Weather.condition(wxCode);
        weatherLine.setText(Weather.icon(wxCode, day) + "  " + wxTemp + (cond.isEmpty() ? "" : "  ·  " + cond));
        fx.setKind(WeatherFx.fromCode(wxCode, day));
    }

    /** Slow crossfade (4 s) and gentle drift, so it feels calm. */
    private void show(Bitmap bmp, String caption) {
        ImageView incoming = back, outgoing = front;
        front = incoming;
        back = outgoing;
        ViewGroup root = (ViewGroup) incoming.getParent();
        root.removeView(incoming);
        root.addView(incoming, root.indexOfChild(outgoing) + 1, match());

        incoming.setImageBitmap(bmp);
        Frost.setSource(bmp);   // so the scores panel's frosted glass matches this photo
        incoming.animate().cancel();
        outgoing.animate().cancel();   // don't let an earlier fade's clean-up hide this photo
        Object z = incoming.getTag();
        if (z instanceof ObjectAnimator) ((ObjectAnimator) z).cancel();
        incoming.setAlpha(0f);
        incoming.setScaleX(1f);
        incoming.setScaleY(1f);
        incoming.setTranslationX(0);
        final int gen = ++generation;
        incoming.animate().alpha(1f).setDuration(4000).withEndAction(() -> {
            if (gen != generation || front != incoming) return;   // a newer photo took over
            Object oz = outgoing.getTag();
            if (oz instanceof ObjectAnimator) ((ObjectAnimator) oz).cancel();
            outgoing.setAlpha(0f);
            outgoing.setImageDrawable(null);
        }).start();
        float drift = Ui.dp(this, Math.random() < 0.5 ? -30 : 30);
        ObjectAnimator move = ObjectAnimator.ofPropertyValuesHolder(incoming,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.04f, 1.10f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.04f, 1.10f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, -drift, drift));
        move.setDuration(Artwork.ROTATE_MS + 5000);
        move.setInterpolator(new LinearInterpolator());
        move.start();
        incoming.setTag(move);

        credit.setText(caption == null ? "" : caption);
        credit.setVisibility(caption == null || caption.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private ImageView photo() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setAlpha(0f);
        return v;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
