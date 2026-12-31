package com.glowhome.tv;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * The home screen: a full-screen scenic photo that changes by itself,
 * the top bar, and the "Your apps" row of glowing cards along the bottom.
 */
public class MainActivity extends Activity {

    private static final int ROW_CARD_DP = 150;   // 16:9 app cards in the home row

    private Apps apps;
    private Artwork artwork;

    private ImageView artFront, artBack;
    private TextView caption;
    private TextView weatherText;
    private Trending trending;
    private TrendingPanel trendingPanel;
    private View nightDim;
    private ForecastPanel forecast;
    private Weather weather;
    private WeatherFx fx;
    private WeatherFx.Kind liveFx = WeatherFx.Kind.NONE;
    private WeatherFx.Kind previewFx;
    private LinearLayout row;
    private GlideRow rowScroll;
    private AppDrawer drawer;
    private LinearLayout homeCol;

    private List<Apps.App> allApps = new ArrayList<>();
    private String lastFocusedPkg;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        apps = new Apps(this);
        artwork = new Artwork(this);
        weather = new Weather(this);
        trending = new Trending(this);
        sports = new Sports();
        setContentView(buildLayout());
        readWeatherPlace(getIntent());
    }

    /** The Mac sets the weather location with: am start ... --es wx_lat .. --es wx_lon .. --es wx_label .. */
    private void readWeatherPlace(Intent i) {
        if (i == null) return;
        // Preview a season's photos from the Mac: --es art_month 12   (auto = follow the calendar)
        // Unsplash Access Key, sent once from the Mac and kept only on the TV.
        // TMDB / OMDb keys for Trending Now, sent once from the Mac and kept only on the TV.
        if (i.hasExtra("tmdb_key") || i.hasExtra("omdb_key")) trending.setKeys(i.getStringExtra("tmdb_key"), i.getStringExtra("omdb_key"));
        // Govee key from the Mac (--es govee_key ...): stored on the TV, then a read-only check of your devices.
        if (i.hasExtra("govee_key")) { Govee.setKey(this, i.getStringExtra("govee_key")); Govee.probe(this); }
        if (i.hasExtra("govee_probe")) Govee.probe(this);
        if (i.hasExtra("govee_scenes")) Govee.listScenes(this);
        if (i.hasExtra("govee_diy")) Govee.listDiy(this);
        // Lights during Xbox time: --es govee_xbox_scene "Game-A" (or "" for solid Xbox green).
        if (i.hasExtra("govee_xbox_scene")) Govee.setXboxScene(this, i.getStringExtra("govee_xbox_scene"));
        // LG TV (input switching): --es lg_host IP, --es lg_pair 1 (accept the prompt on the LG), --es lg_probe 1 (read-only).
        if (i.hasExtra("lg_host")) LgTv.setHost(this, i.getStringExtra("lg_host"));
        if (i.hasExtra("lg_pair")) LgTv.pair(this);
        if (i.hasExtra("lg_probe")) LgTv.probe(this);
        String tr = i.getStringExtra("trending");
        if (tr != null) getSharedPreferences("glowhome", MODE_PRIVATE).edit().putBoolean("trending_on", !tr.equals("off")).apply();
        String uk = i.getStringExtra("unsplash_key");
        if (uk != null) {
            artwork.setUnsplashKey(uk);
            artwork.skip();
        }
        // Preview night mode from the Mac: --es night on|off|auto
        String nm = i.getStringExtra("night");
        if (nm != null) {
            getSharedPreferences("glowhome", MODE_PRIVATE).edit().putString("night_mode", nm.equals("on") || nm.equals("off") ? nm : "auto").apply();
            Weather.loadNightPref(this);   // same setting as in Glow Settings
            lastNight = null;   // re-apply on next check
            artwork.skip();
        }
        // Preview scores from the Mac with a team that's playing now: --es sports_test nfl:19  (or "off")
        String st = i.getStringExtra("sports_test");
        if (st != null) {
            Sports.previewTeams.clear();
            if (!st.equals("off")) for (String part : st.split(",")) { String[] kv = part.split(":"); if (kv.length == 2) Sports.previewTeams.add(new Sports.Team(kv[0].equals("cfb") ? "college-football" : kv[0], kv[1], "Preview", 0xFF8AB4FF)); }
            sports.refreshNow();
        }
        String am = i.getStringExtra("art_month");
        if (am != null) {
            Artwork.previewMonth = am.equals("auto") ? null : am;
            artwork.skip();
        }
        // Preview an effect from the Mac: --es wx_fx rain|snow|storm|fog|clouds|sun|night|auto
        String f = i.getStringExtra("wx_fx");
        if (f != null) {
            try { previewFx = f.equals("auto") ? null : WeatherFx.Kind.valueOf(f.toUpperCase(java.util.Locale.US)); } catch (IllegalArgumentException e) { previewFx = null; }
            fx.setKind(previewFx != null ? previewFx : liveFx);
        }
        if (!i.hasExtra("wx_lat") || !i.hasExtra("wx_lon")) return;
        try {
            weather.setPlace(Double.parseDouble(i.getStringExtra("wx_lat")),
                    Double.parseDouble(i.getStringExtra("wx_lon")), i.getStringExtra("wx_label"));
        } catch (NumberFormatException ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        allApps = apps.all();
        buildRow();
        artwork.start(this::showArtwork);
        restorePhotoIfMissing();
        weather.start((icon, temp, code, day) -> {
            wxCode = code;
            wxTemp = temp;
            applyDayNightWeather();
        });
        // Settings from Glow Settings: night mode and weather effects.
        Weather.loadNightPref(this);
        lastNight = null;
        boolean fxOn = getSharedPreferences("glowhome", MODE_PRIVATE).getBoolean("fx_on", true);
        fx.setVisibility(fxOn && !trendingPanel.isOpen() ? View.VISIBLE : View.INVISIBLE);
        fx.setRunning(fxOn);
        Updater.dailyCheck(this, r -> Toast.makeText(this, "Glow Home " + r.versionName + " is available — open Glow Settings to install it", Toast.LENGTH_LONG).show());
        nightHandler.removeCallbacks(nightCheck);
        nightHandler.post(nightCheck);
        trending.refreshIfStale(null);   // keep Trending Now ready so it opens instantly
        sports.start(this::onScores);
    }

    @Override
    protected void onPause() {
        super.onPause();
        artwork.stop();
        weather.stop();
        fx.setRunning(false);
        nightHandler.removeCallbacks(nightCheck);
        sports.stop();
        liveHandler.removeCallbacks(rotateLive);
        if (forecast.isOpen()) forecast.close();
        statsPanel.close();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Another app is on screen: let go of the two full-screen photos (about 16 MB, plus their graphics
        // memory) so the app you're watching has more room. The last photo reloads from disk on return.
        artGeneration++;
        artFront.animate().cancel();
        artBack.animate().cancel();
        artFront.setImageDrawable(null);
        artBack.setImageDrawable(null);
        android.util.Log.i("GlowArt", "home hidden: photo released");
    }

    /** Coming back with no photo on screen (released while away): show the last one again. */
    private void restorePhotoIfMissing() {
        if (artFront.getDrawable() == null && artBack.getDrawable() == null) artwork.showLast();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readWeatherPlace(intent);
        if (intent != null && (intent.hasExtra("wx_fx") || intent.hasExtra("art_month") || intent.hasExtra("unsplash_key") || intent.hasExtra("night") || intent.hasExtra("tmdb_key") || intent.hasExtra("omdb_key") || intent.hasExtra("trending") || intent.hasExtra("sports_test") || intent.hasExtra("govee_key") || intent.hasExtra("govee_probe") || intent.hasExtra("govee_scenes") || intent.hasExtra("govee_diy") || intent.hasExtra("govee_xbox_scene") || intent.hasExtra("lg_host") || intent.hasExtra("lg_pair") || intent.hasExtra("lg_probe"))) return; // settings from the Mac
        switchBoxBackToOnn();   // if the Xbox is on screen, Home on the onn remote brings the onn back
        // Pressing Home: close Trending / forecast / drawer if open, else jump back to the first app.
        if (trendingPanel.isOpen()) { trendingPanel.close(); return; }
        if (forecast.isOpen()) forecast.close();
        statsPanel.close();
        if (drawer.isOpen()) { drawer.close(); return; }
        rowScroll.glideTo(0);
        if (row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    @Override
    public void onBackPressed() {
        // Back closes Trending, the forecast or the All apps drawer; otherwise does nothing on the home screen.
        if (trendingPanel.isOpen()) trendingPanel.close();
        else if (statsPanel.isOpen()) statsPanel.close();
        else if (forecast.isOpen()) forecast.close();
        else if (drawer.isOpen()) drawer.close();
    }

    // ------------------------------------------------------------------ live scores pill

    private Sports sports;
    private GlowTile livePill;
    private ImageView liveLogo;
    private TextView liveText;
    private Frost.Glass liveGlass;
    private StatsPanel statsPanel;
    private LinearLayout liveDots;
    private List<Sports.Game> liveGames = new ArrayList<>();
    private int liveIndex;
    private long liveHoldUntil;
    private final android.os.Handler liveHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Swaps between live games every 8 s (when more than one is on). */
    private final Runnable rotateLive = new Runnable() {
        @Override public void run() {
            if (liveGames.size() > 1 && System.currentTimeMillis() >= liveHoldUntil && !livePill.hasFocus() && !statsPanel.isOpen()) {
                showLive((liveIndex + 1) % liveGames.size(), true);
            }
            liveHandler.postDelayed(this, 8000);
        }
    };

    /** Frosted pill, e.g. "🏈 DAL 21–17 WSH · Q3 8:42". Hidden unless one of your teams is live; press it for stats. */
    private View buildLivePill() {
        livePill = new GlowTile(this, false, 22, 1.06f);
        livePill.showRing = false;
        livePill.setVisibility(View.GONE);
        livePill.setContentDescription("Live game stats");
        liveGlass = new Frost.Glass(this, false);
        LinearLayout inner = new LinearLayout(this);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(dp(16), 0, dp(18), 0);
        liveLogo = new ImageView(this);
        liveLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        inner.addView(liveLogo, new LinearLayout.LayoutParams(dp(24), dp(24)));
        liveText = Ui.text(this, "", 18, 0xFFFFFFFF, true);
        liveText.setShadowLayer(4, 0, 1, 0x66000000);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = dp(10);
        inner.addView(liveText, tl);
        liveDots = new LinearLayout(this);
        liveDots.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dl.leftMargin = dp(10);
        inner.addView(liveDots, dl);
        liveGlass.addView(inner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        livePill.addView(liveGlass, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        livePill.setLayoutParams(lp);

        // Selected: white glass + dark text (like the weather pill); the team-colour glow stays on.
        View.OnFocusChangeListener base = livePill.getOnFocusChangeListener();
        livePill.setOnFocusChangeListener((v, has) -> {
            base.onFocusChange(v, has);
            livePill.showRing = has;
            livePill.setHighlighted(true);
            liveGlass.setSelectedLook(has);
            liveText.setTextColor(has ? 0xFF15161A : 0xFFFFFFFF);
            liveText.setShadowLayer(has ? 0 : 4, 0, 1, 0x66000000);
            if (!liveGames.isEmpty()) paintDots();
            if (!has) statsPanel.close();
        });
        livePill.setOnClickListener(v -> {
            if (statsPanel.isOpen()) statsPanel.close();
            else if (!liveGames.isEmpty()) openStats();
        });
        // With the stats open and several games on: ◀ ▶ switch games.
        livePill.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN || !statsPanel.isOpen() || liveGames.size() < 2) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT) {
                int n = liveGames.size();
                showLive((liveIndex + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : n - 1)) % n, true);
                statsPanel.open(liveGames.get(liveIndex));
                return true;
            }
            return false;
        });
        return livePill;
    }

    private void openStats() {
        if (forecast.isOpen()) forecast.close();
        // Line the card's right edge up with the pill's right edge.
        int[] p = new int[2], r = new int[2];
        liveGlass.getLocationOnScreen(p);
        View root = (View) statsPanel.getParent();
        root.getLocationOnScreen(r);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) statsPanel.getLayoutParams();
        lp.rightMargin = Math.max(dp(24), root.getWidth() - (p[0] - r[0] + liveGlass.getWidth()));
        statsPanel.setLayoutParams(lp);
        statsPanel.open(liveGames.get(liveIndex));
    }

    private void onScores(List<Sports.Game> games) {
        List<Sports.Game> live = new ArrayList<>();
        boolean pillOn = getSharedPreferences("glowhome", MODE_PRIVATE).getBoolean("scores_home", true);   // Glow Settings
        if (pillOn) for (Sports.Game g : games) if ("in".equals(g.state)) live.add(g);
        String current = liveIndex < liveGames.size() ? liveGames.get(liveIndex).eventId : null;
        liveGames = live;
        if (live.isEmpty()) {
            statsPanel.close();
            if (livePill.hasFocus()) { View next = livePill.focusSearch(View.FOCUS_RIGHT); if (next != null) next.requestFocus(); }
            if (livePill.getVisibility() == View.VISIBLE)
                livePill.animate().alpha(0f).setDuration(400).withEndAction(() -> livePill.setVisibility(View.GONE)).start();
            liveHandler.removeCallbacks(rotateLive);
            return;
        }
        // A team just scored? Jump to that game and stay on it for 30 s (unless you're reading another game's stats).
        int show = 0;
        long now = System.currentTimeMillis();
        Sports.Game newest = null;
        for (Sports.Game g : live) if (now - g.lastScoredAt < 60_000 && (newest == null || g.lastScoredAt > newest.lastScoredAt)) newest = g;
        for (int i = 0; i < live.size(); i++) if (live.get(i).eventId.equals(current)) show = i;
        if (newest != null && !statsPanel.isOpen()) { show = live.indexOf(newest); liveHoldUntil = now + 30_000; }
        boolean wasHidden = livePill.getVisibility() != View.VISIBLE;
        showLive(show, !wasHidden && newest != null);
        for (Sports.Game g : live) statsPanel.update(g);
        if (wasHidden) {
            livePill.setAlpha(0f);
            livePill.setVisibility(View.VISIBLE);
            livePill.animate().alpha(1f).setDuration(500).start();
        }
        liveHandler.removeCallbacks(rotateLive);
        liveHandler.postDelayed(rotateLive, 8000);
    }

    private void showLive(int i, boolean animateSwap) {
        liveIndex = i;
        Sports.Game g = liveGames.get(i);
        Runnable fill = () -> {
            liveText.setText(g.usAbbr + " " + g.usScore + "–" + g.themScore + " " + g.themAbbr + "  ·  " + g.detail.replace(" · ", " "));
            livePill.setGlowColor(g.team.color);
            livePill.setHighlighted(true);           // soft breathing glow in the team's colour
            liveLogo.setImageDrawable(null);
            sports.logo(g.usLogo, liveLogo::setImageBitmap);
            paintDots();
        };
        if (animateSwap) {
            liveText.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                fill.run();
                liveText.animate().alpha(1f).setDuration(260).start();
            }).start();
        } else fill.run();
    }

    private void paintDots() {
        liveDots.removeAllViews();
        if (liveGames.size() < 2) return;
        int on = livePill.hasFocus() ? 0xFF15161A : 0xFFFFFFFF, off = livePill.hasFocus() ? 0x5515161A : 0x66FFFFFF;
        for (int k = 0; k < liveGames.size(); k++) {
            View d = new View(this);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(k == liveIndex ? on : off);
            d.setBackground(dot);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
            dlp.leftMargin = dp(4);
            liveDots.addView(d, dlp);
        }
    }

    // ------------------------------------------------------------------ Trending Now

    private String trendingFromPkg;

    /** Opens Trending Now from an app tile; the home pills and app row fade out behind it. */
    private void openTrending(String pkg) {
        if (!trendingEnabled()) return;
        if (forecast.isOpen()) forecast.close();
        statsPanel.close();
        trendingFromPkg = pkg;
        homeCol.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        homeCol.animate().alpha(0f).setDuration(250).start();
        caption.animate().alpha(0f).setDuration(250).start();
        fx.setVisibility(View.INVISIBLE);   // no weather sparkles over the page
        trendingPanel.open(pkg);
    }

    private void onTrendingClosed() {
        fx.setVisibility(View.VISIBLE);
        homeCol.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        homeCol.animate().alpha(1f).setDuration(300).start();
        caption.animate().alpha(1f).setDuration(300).start();
        // Back to the same app tile (SPEC §2).
        for (int k = 0; k < row.getChildCount(); k++) {
            View v = row.getChildAt(k);
            if (trendingFromPkg != null && trendingFromPkg.equals(lastPkgOf(v))) { v.requestFocus(); return; }
        }
        if (row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    private String lastPkgOf(View tile) { Object t = tile.getTag(); return t instanceof String ? (String) t : null; }

    /** On/off switch (from the Mac: --es trending on|off). Off = Down on an app does nothing. */
    private boolean trendingEnabled() {
        return getSharedPreferences("glowhome", MODE_PRIVATE).getBoolean("trending_on", true);
    }

    private void toggleForecast() {
        statsPanel.close();
        if (forecast.isOpen()) forecast.close(); else forecast.open(weather);
    }

    // ------------------------------------------------------------------ night mode

    private Boolean lastNight;
    private int wxCode = -1;
    private String wxTemp;

    /** Weather icon and effect follow our own sunset/sunrise (stars + moon at night, sun by day). */
    private void applyDayNightWeather() {
        if (wxCode < 0) return;
        boolean day = !Weather.isNight();
        weatherText.setText(Weather.icon(wxCode, day) + " " + wxTemp);
        liveFx = WeatherFx.fromCode(wxCode, day);
        fx.setKind(previewFx != null ? previewFx : liveFx);
    }

    /** Checks once a minute whether the sun has set/risen; dims the photo and switches to night photos. */
    private final Runnable nightCheck = new Runnable() {
        @Override public void run() {
            boolean night = Weather.isNight();
            if (lastNight == null || lastNight != night) {
                boolean changed = lastNight != null;
                lastNight = night;
                nightDim.animate().alpha(night ? 0.18f : 0f).setDuration(changed ? 4000 : 0).start();
                applyDayNightWeather();
                if (changed) artwork.skip();        // fade straight to a night (or day) photo
            }
            nightHandler.postDelayed(this, 60_000);
        }
    };
    private final android.os.Handler nightHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    // ------------------------------------------------------------------ layout

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0B0F);
        root.setClipChildren(false);

        // Two stacked photos so a new one can fade in over the old one.
        artBack = artImage();
        artFront = artImage();
        root.addView(artBack, matchParent());
        root.addView(artFront, matchParent());

        // Night mode: a gentle dim over the photo after sunset (not over the apps or buttons).
        nightDim = new View(this);
        nightDim.setBackgroundColor(0xFF000000);
        nightDim.setAlpha(0f);
        root.addView(nightDim, matchParent());

        // Animated weather (rain, snow, sun...) is added after the shades below, so they don't dim it.
        fx = new WeatherFx(this);

        // Darken the top (behind the buttons) and the bottom (behind the apps) for readability.
        View topShade = new View(this);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99000000, 0x00000000}));
        root.addView(topShade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
        View bottomShade = new View(this);
        bottomShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0xB3000000, 0xEB000000}));
        root.addView(bottomShade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300), Gravity.BOTTOM));
        root.addView(fx, matchParent());

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(dp(58), dp(22), dp(58), dp(26));
        root.addView(col, matchParent());

        col.addView(buildTopBar());
        col.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f)); // push apps to the bottom

        // Tiny, faint photographer credit in the bottom-right (only for Unsplash photos, as they require).
        caption = Ui.text(this, "", 10, 0x80FFFFFF, false);
        caption.setShadowLayer(4, 0, 1, 0xAA000000);
        caption.setVisibility(View.GONE);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        cl.rightMargin = dp(24);
        cl.bottomMargin = dp(8);
        root.addView(caption, cl);

        TextView yours = Ui.text(this, "Your apps", 15, 0xFFE8EAED, false);
        yours.setShadowLayer(6, 0, 1, 0xCC000000);
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        yl.topMargin = dp(18);
        col.addView(yours, yl);

        rowScroll = new GlideRow(this);
        rowScroll.setHorizontalScrollBarEnabled(false);
        rowScroll.setClipChildren(false);
        rowScroll.setClipToPadding(false);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(0, 0, dp(58), 0);
        rowScroll.addView(row);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.leftMargin = -dp(20);   // cancel the glow padding of the first card so it lines up
        rl.rightMargin = -dp(58);
        col.addView(rowScroll, rl);

        // The All apps drawer slides down over everything.
        homeCol = col;
        drawer = new AppDrawer(this, apps, new AppDrawer.Host() {
            @Override public void onDrawerClosed() {
                fx.setVisibility(View.VISIBLE);
                homeCol.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                if (row.getChildCount() > 0) row.getChildAt(row.getChildCount() - 1).requestFocus();
            }
            @Override public void onHomeRowChanged() { buildRow(); }
        });
        // Forecast card, top-right under the weather button.
        forecast = new ForecastPanel(this);
        FrameLayout.LayoutParams fpl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        fpl.topMargin = dp(92);
        fpl.rightMargin = dp(58);
        root.addView(forecast, fpl);

        // Live game stats, drops down from the score pill (right edge set when it opens).
        statsPanel = new StatsPanel(this, sports);
        FrameLayout.LayoutParams spl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        spl.topMargin = dp(92);
        spl.rightMargin = dp(58);
        root.addView(statsPanel, spl);

        // Trending Now page (opens with Down on an app).
        trendingPanel = new TrendingPanel(this, trending, this::onTrendingClosed);
        root.addView(trendingPanel, matchParent());

        root.addView(drawer, matchParent());

        return root;
    }

    private ImageView artImage() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setAlpha(0f);
        return v;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);

        GlowTile home = Ui.frostPill(this, "Home");
        home.setOnClickListener(v -> { if (row.getChildCount() > 0) row.getChildAt(0).requestFocus(); });
        GlowTile all = Ui.frostPill(this, "All apps");
        all.setOnClickListener(v -> openAllApps());
        GlowTile settings = Ui.frostIcon(this, R.drawable.ic_settings, 44, "Settings");
        settings.setOnClickListener(v -> safeStart(new Intent(Settings.ACTION_SETTINGS)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = -dp(20);
        bar.addView(home, lp);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.leftMargin = -dp(30);
        bar.addView(all, lp2);

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // Live score pill (only while one of your teams is playing), then weather │ time, then settings.
        bar.addView(buildLivePill());
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));   // same space on both sides = centred

        // Right side: one frosted pill with weather │ time (press it for the forecast), then settings.
        GlowTile wx = new GlowTile(this, false, 22, 1.06f);
        wx.setGlowColor(0xFFFFFFFF);
        wx.setContentDescription("Weather forecast");
        Frost.Glass glass = new Frost.Glass(this, false);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(dp(22), 0, dp(22), 0);

        weatherText = Ui.text(this, "…", 19, 0xFFFFFFFF, false);
        weatherText.setShadowLayer(4, 0, 1, 0x66000000);
        inner.addView(weatherText);

        View divider = new View(this);
        divider.setBackgroundColor(0x66FFFFFF);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(1.5f), dp(20));
        dl.leftMargin = dp(14);
        dl.rightMargin = dp(14);
        inner.addView(divider, dl);

        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(19);
        clock.setTextColor(0xFFFFFFFF);
        clock.setShadowLayer(4, 0, 1, 0x66000000);
        inner.addView(clock);

        glass.addView(inner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        wx.addView(glass, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        View.OnFocusChangeListener wxGlow = wx.getOnFocusChangeListener();
        wx.setOnFocusChangeListener((v, has) -> {
            wxGlow.onFocusChange(v, has);
            glass.setSelectedLook(has);
            int fg = has ? 0xFF15161A : 0xFFFFFFFF;
            weatherText.setTextColor(fg);
            clock.setTextColor(fg);
            weatherText.setShadowLayer(has ? 0 : 4, 0, 1, 0x66000000);
            clock.setShadowLayer(has ? 0 : 4, 0, 1, 0x66000000);
            divider.setBackgroundColor(has ? 0x4015161A : 0x66FFFFFF);
        });
        wx.setOnClickListener(v -> toggleForecast());
        bar.addView(wx);

        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.leftMargin = -dp(30);
        sl.rightMargin = -dp(20);   // cancel glow padding so it lines up with the screen edge margin
        bar.addView(settings, sl);
        return bar;
    }

    // ------------------------------------------------------------------ artwork

    /** Fades the new photo in over the old one, with a very slow zoom so it feels alive. */
    private int artGeneration;

    private void showArtwork(Bitmap bmp, String text) {
        ImageView incoming = artBack, outgoing = artFront;
        artFront = incoming;
        artBack = outgoing;

        // Put the incoming photo just above the outgoing one (both stay below shades and apps).
        ViewGroup root = (ViewGroup) incoming.getParent();
        root.removeView(incoming);
        root.addView(incoming, root.indexOfChild(outgoing) + 1, matchParent());

        incoming.setImageBitmap(bmp);
        Frost.setSource(bmp);
        // Stop any fade still running from a previous photo. (Without this, two photos arriving
        // close together let the first fade's clean-up hide the photo now on screen -> black.)
        incoming.animate().cancel();
        outgoing.animate().cancel();
        Object old = incoming.getTag();
        if (old instanceof ObjectAnimator) ((ObjectAnimator) old).cancel();
        incoming.setAlpha(0f);
        incoming.setScaleX(1f);
        incoming.setScaleY(1f);

        final int gen = ++artGeneration;
        incoming.animate().alpha(1f).setDuration(1500).withEndAction(() -> {
            if (gen != artGeneration || artFront != incoming) return;   // a newer photo took over
            Object z = outgoing.getTag();
            if (z instanceof ObjectAnimator) ((ObjectAnimator) z).cancel();
            outgoing.setAlpha(0f);
            outgoing.setImageDrawable(null);
        }).start();

        ObjectAnimator zoom = ObjectAnimator.ofPropertyValuesHolder(incoming,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.06f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.06f));
        zoom.setDuration(Artwork.ROTATE_MS + 3000);
        zoom.setInterpolator(new LinearInterpolator());
        zoom.start();
        incoming.setTag(zoom);

        caption.setText(text == null ? "" : text);
        caption.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ apps row

    private void buildRow() {
        View focused = getCurrentFocus();
        boolean rowHadFocus = focused != null && focused.getParent() == row;
        row.removeAllViews();
        View restore = null;
        for (Apps.App a : apps.homeRow(allApps)) {
            GlowTile t = Ui.bannerTile(this, a, ROW_CARD_DP);
            t.setOnClickListener(v -> safeStart(a.launchIntent()));
            t.setOnLongClickListener(v -> { rowMenu(a); return true; });
            t.setTag(a.pkg);
            // Down on an app opens Trending Now (SPEC §2).
            t.setOnKeyListener((v, code, ev) -> {
                if (code == KeyEvent.KEYCODE_DPAD_DOWN && ev.getAction() == KeyEvent.ACTION_DOWN) { openTrending(a.pkg); return true; }
                return false;
            });
            t.setOnFocusChangeListener(wrapFocus(t, a.pkg));
            row.addView(t, tileParams(row.getChildCount() == 0));
            if (a.pkg.equals(lastFocusedPkg)) restore = t;
        }
        // Xbox: switches the LG TV to the Xbox's HDMI input (Home on the onn remote switches back).
        if (LgTv.isPaired(this)) {
            GlowTile xbox = xboxTile();
            xbox.setOnClickListener(v -> {
                Toast.makeText(this, "Switching to Xbox…", Toast.LENGTH_SHORT).show();
                LgTv.switchInput(this, LgTv.XBOX_INPUT, ok -> {
                    if (ok) Govee.lightsForXbox(this);   // the Xbox isn't on the sync box: video sync off, Xbox colour / scene on
                    else Toast.makeText(this, "Couldn't reach the TV. Use the LG remote's input button.", Toast.LENGTH_LONG).show();
                });
            });
            xbox.setTag("__xbox__");
            xbox.setOnFocusChangeListener(wrapFocus(xbox, "__xbox__"));
            row.addView(xbox, tileParams(row.getChildCount() == 0));
            if ("__xbox__".equals(lastFocusedPkg)) restore = xbox;
        }

        GlowTile all = Ui.iconCardTile(this, R.drawable.ic_grid, ROW_CARD_DP, "All apps");
        all.setOnClickListener(v -> openAllApps());
        all.setOnFocusChangeListener(wrapFocus(all, "__all__"));
        row.addView(all, tileParams(row.getChildCount() == 0));
        if ("__all__".equals(lastFocusedPkg)) restore = all;

        if (restore != null && (rowHadFocus || focused == null)) restore.requestFocus();
        else if (focused == null && row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    /** Xbox-green 16:9 card with the word XBOX, same size as the app banners, glowing green. */
    private GlowTile xboxTile() {
        GlowTile tile = new GlowTile(this, false, 12, 1.08f);
        tile.setGlowColor(0xFF2FD12F);
        tile.setContentDescription("Xbox");
        int w = dp(ROW_CARD_DP), h = Math.round(w * 9f / 16f);
        FrameLayout card = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(0xFF050605);
        card.setBackground(bg);
        card.setClipToOutline(true);
        // Your own banner picture if you've added one (files/xbox_banner.png on the TV), otherwise the drawn art.
        java.io.File pic = new java.io.File(getFilesDir(), "xbox_banner.png");
        android.graphics.Bitmap bmp = pic.exists() ? android.graphics.BitmapFactory.decodeFile(pic.getAbsolutePath()) : null;
        if (bmp != null) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(bmp);
            card.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            card.addView(new XboxArt(this), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        tile.addView(card, new FrameLayout.LayoutParams(w, h));
        return tile;
    }

    /** Pressing Home on the onn remote: if the LG TV is showing something else (e.g. the Xbox), switch it back to the onn. */
    private void switchBoxBackToOnn() {
        if (!LgTv.isPaired(this)) return;
        LgTv.foreground(this, app -> {
            if (!app.isEmpty() && !app.equals("com.webos.app." + LgTv.ONN_INPUT.toLowerCase().replace("_", "")))
                LgTv.switchInput(this, LgTv.ONN_INPUT, ok -> { if (ok) Govee.lightsForOnn(this); });   // video sync back on
        });
    }

    private LinearLayout.LayoutParams tileParams(boolean first) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!first) lp.leftMargin = -dp(40) + dp(16); // overlap glow padding, keep a 16dp gap
        return lp;
    }

    /** Keeps GlowTile's own focus animation, remembers the card and keeps it in view. */
    private View.OnFocusChangeListener wrapFocus(GlowTile t, String key) {
        View.OnFocusChangeListener inner = t.getOnFocusChangeListener();
        return (v, has) -> {
            if (inner != null) inner.onFocusChange(v, has);
            if (has) {
                lastFocusedPkg = key;
                // Only move the row when the selected card gets close to an edge.
                int edge = dp(90);
                int sx = rowScroll.getScrollX(), vw = rowScroll.getWidth();
                if (v.getLeft() < sx + edge) rowScroll.glideTo(v.getLeft() - edge);
                else if (v.getRight() > sx + vw - edge - dp(58)) rowScroll.glideTo(v.getRight() - vw + edge + dp(58));
            }
        };
    }

    private void rowMenu(Apps.App a) {
        String[] items = {"Move left", "Move right", "Remove from home row", "Open"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) apps.move(allApps, a.pkg, -1);
                    else if (which == 1) apps.move(allApps, a.pkg, +1);
                    else if (which == 2) apps.removeFromRow(allApps, a.pkg);
                    else { safeStart(a.launchIntent()); return; }
                    lastFocusedPkg = a.pkg;
                    buildRow();
                    for (int k = 0; k < row.getChildCount(); k++) {
                        if (a.label.contentEquals(String.valueOf(row.getChildAt(k).getContentDescription()))) {
                            row.getChildAt(k).requestFocus();
                        }
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ actions

    private void openAllApps() {
        // Keep focus inside the drawer while it's open.
        homeCol.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        fx.setVisibility(View.INVISIBLE);
        drawer.open();
    }

    private void safeStart(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open that", Toast.LENGTH_SHORT).show();
        }
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) { return Ui.dp(this, v); }
}
