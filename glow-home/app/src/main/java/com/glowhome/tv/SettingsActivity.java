package com.glowhome.tv;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * "Glow Settings", styled like Glow TV's own panels (Trending / All apps): the home photo blurred
 * behind a big frosted panel with a soft colour halo, a header card + clock, section tabs on the
 * left and each setting as a glowing glass card on the right.
 *   ▲▼ on the tabs picks a section, ▶ goes into its settings, ◀ / Back comes back, OK changes a setting.
 */
public class SettingsActivity extends Activity {

    private static final int GREEN = 0xFF4CD964, BLUE = 0xFF3D8BFF, TEAL = 0xFF2BC4B4, PURPLE = 0xFF8A6BFF,
            AMBER = 0xFFFFB340, PINK = 0xFFFF5C8A, SLATE = 0xFF9AA7C0;

    private SharedPreferences sp;
    private TrendingPanel.PanelGlow halo;
    private LinearLayout rail, content;
    private ScrollView contentScroll;
    private TextView sectionTitle, sectionHint;
    private final List<Section> sections = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private int current = 0;

    private Updater.Release found;
    private String updateStatus = "";

    /** One tab on the left: a name, a colour for the halo and glows, a hint, and its rows. */
    private static final class Section {
        final String name, hint; final int color; final Runnable build;
        Section(String name, int color, String hint, Runnable build) { this.name = name; this.color = color; this.hint = hint; this.build = build; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("glowhome", MODE_PRIVATE);

        sections.add(new Section("Updates", BLUE, "Glow TV updates itself from your GitHub repo.", this::buildUpdates));
        sections.add(new Section("Home screen", GREEN, "The look of the home screen.", this::buildHome));
        sections.add(new Section("Trending", PURPLE, "The Trending Now page (press ▼ on an app).", this::buildTrending));
        sections.add(new Section("Screensaver", TEAL, "Photos, clock and your teams while the TV is idle.", this::buildScreensaver));
        sections.add(new Section("Weather", AMBER, "Forecast, effects and night mode follow this place.", this::buildWeather));
        if (LgTv.isPaired(this) || Govee.hasKey(this))
            sections.add(new Section("Xbox & lights", PINK, "The Xbox tile switches the LG TV and the Govee lights.", this::buildXbox));
        sections.add(new Section("System", SLATE, "Helpers and the TV's own settings.", this::buildSystem));

        setContentView(buildFrame());
        showSection(0, false);
        tabs.get(0).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();   // e.g. after coming back from a system settings screen
    }

    @Override
    public void onBackPressed() {
        View f = getCurrentFocus();
        if (f != null && !tabs.contains(f)) tabs.get(current).requestFocus();   // back to the tabs first
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- frame

    private View buildFrame() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0B0F);
        root.setClipChildren(false);
        Bitmap soft = Frost.soft();
        if (soft != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(soft);
            bg.setRenderEffect(RenderEffect.createBlurEffect(dp(18), dp(18), Shader.TileMode.CLAMP));
            root.addView(bg, match());
        }
        View shade = new View(this);
        shade.setBackgroundColor(0x80000000);
        root.addView(shade, match());

        int pw = dp(880), ph = dp(480);
        halo = new TrendingPanel.PanelGlow(this, pw, ph, dp(30));
        halo.setColor(sections.get(0).color);
        root.addView(halo, new FrameLayout.LayoutParams(pw + 2 * halo.margin, ph + 2 * halo.margin, Gravity.CENTER));

        // The panel itself: frosted, white rim, a soft highlight at the top (like Trending).
        FrameLayout panel = new FrameLayout(this);
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x40FFFFFF, 0x1AFFFFFF, 0x14FFFFFF});
        glass.setCornerRadius(dp(30));
        glass.setStroke(Math.max(1, dp(1.2f)), 0x52FFFFFF);
        panel.setBackground(glass);
        panel.setClipToOutline(true);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        panel.setPadding(dp(34), dp(26), dp(34), dp(22));
        root.addView(panel, new FrameLayout.LayoutParams(pw, ph, Gravity.CENTER));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        panel.addView(col, match());

        // Header: tile card, title + subtitle, clock.
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Ui.ClipImage card = new Ui.ClipImage(this, false, 10, 0xFF0B1A12);
        card.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.setImageResource(R.drawable.settings_banner);
        head.addView(card, new LinearLayout.LayoutParams(dp(96), dp(54)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(16), 0, 0, 0);
        titles.addView(Ui.text(this, "Glow Settings", 30, 0xFFFFFFFF, true));
        TextView sub = Ui.text(this, "GLOW TV  ·  VERSION " + Updater.installedName(this), 12, 0xB3FFFFFF, true);
        sub.setLetterSpacing(0.2f);
        titles.addView(sub);
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(28);
        clock.setTextColor(0xFFFFFFFF);
        head.addView(clock);
        col.addView(head);

        // Body: tabs | divider | settings.
        LinearLayout body = new LinearLayout(this);
        body.setClipChildren(false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bl.topMargin = dp(20);
        col.addView(body, bl);

        rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < sections.size(); i++) rail.addView(tab(i));
        body.addView(rail, new LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.MATCH_PARENT));

        View divider = new View(this);
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
        dl.leftMargin = dp(18);
        dl.rightMargin = dp(26);
        body.addView(divider, dl);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setClipChildren(false);
        sectionTitle = Ui.text(this, "", 22, 0xFFFFFFFF, true);
        right.addView(sectionTitle);
        sectionHint = Ui.text(this, "", 13, 0xB3FFFFFF, false);
        right.addView(sectionHint);
        contentScroll = new ScrollView(this);
        contentScroll.setVerticalScrollBarEnabled(false);
        contentScroll.setClipChildren(false);
        contentScroll.setClipToPadding(false);
        contentScroll.setPadding(0, dp(6), 0, dp(14));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setPadding(dp(4), 0, dp(4), 0);
        contentScroll.addView(content);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cl.topMargin = dp(6);
        right.addView(contentScroll, cl);
        body.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return root;
    }

    /** A section tab: frosted pill, lit white when it's the section on show (like the Trending tabs). */
    private TextView tab(int i) {
        TextView t = Ui.text(this, sections.get(i).name, 17, 0xFFFFFFFF, false);
        t.setId(View.generateViewId());
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(20), 0, dp(20), 0);
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.bottomMargin = dp(8);
        t.setLayoutParams(lp);
        t.setOnFocusChangeListener((v, has) -> {
            if (has && current != i) showSection(i, true);
            styleTabs();
        });
        t.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                if (content.getChildCount() > 0) focusFirstRow();
                return true;
            }
            return false;
        });
        tabs.add(t);
        return t;
    }

    private void styleTabs() {
        View f = getCurrentFocus();
        boolean onTabs = f != null && tabs.contains(f);
        for (int i = 0; i < tabs.size(); i++) {
            TextView t = tabs.get(i);
            boolean active = i == current;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(22));
            if (active) {
                bg.setColor(onTabs ? 0xFFFFFFFF : 0x33FFFFFF);
                bg.setStroke(dp(onTabs ? 2 : 1), onTabs ? sections.get(i).color : 0x66FFFFFF);
            } else {
                bg.setColor(0x14FFFFFF);
                bg.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
            }
            t.setBackground(bg);
            t.setTextColor(active && onTabs ? 0xFF15161A : active ? 0xFFFFFFFF : 0xB3FFFFFF);
            t.getPaint().setFakeBoldText(active);
            t.setElevation(active && onTabs ? dp(6) : 0);
        }
    }

    private void showSection(int i, boolean animate) {
        current = i;
        Section s = sections.get(i);
        halo.setColor(s.color);
        sectionTitle.setText(s.name);
        sectionHint.setText(s.hint);
        content.removeAllViews();
        s.build.run();
        contentScroll.scrollTo(0, 0);
        styleTabs();
        if (animate) {
            content.setAlpha(0f);
            content.setTranslationX(dp(24));
            content.animate().alpha(1f).translationX(0).setDuration(240).setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private void refresh() {
        View f = getCurrentFocus();
        int idx = f != null && f.getParent() == content ? content.indexOfChild(f) : -1;
        showSection(current, false);
        if (idx >= 0 && idx < content.getChildCount()) content.getChildAt(idx).requestFocus();
    }

    private void focusFirstRow() {
        for (int k = 0; k < content.getChildCount(); k++) if (content.getChildAt(k).isFocusable()) { content.getChildAt(k).requestFocus(); return; }
    }

    // ---------------------------------------------------------------- sections

    private void buildUpdates() {
        TextView[] status = new TextView[1];
        status[0] = action("Check for updates", "Looks for a newer Glow TV on GitHub",
                () -> updateStatus.isEmpty() ? "Check now" : updateStatus, () -> onUpdate(status[0]));
        toggle("Check every day", "Tells you on the home screen when there's an update", "upd_auto", true);
        action("Allow installing updates", "Android asks this once for Glow TV",
                () -> Updater.canInstall(this) ? "Allowed" : "Not allowed", () -> Updater.openInstallPermission(this));
    }

    private void buildHome() {
        choice("Night mode", "Darker photos and a moon after sunset", "night_mode",
                new String[]{"auto", "on", "off"}, new String[]{"Automatic", "Always on", "Off"});
        toggle("Weather effects", "Rain, snow, sun rays and stars over the photo", "fx_on", true);
        toggle("Live score pill", "Shows only while one of your teams is playing", "scores_home", true);
    }

    private void buildTrending() {
        toggle("Trending page", "Press ▼ on an app to open it", "trending_on", true);
        action("Refresh the list", "It refreshes every 6 hours by itself", () -> "Refresh now", () -> {
            sp.edit().remove("trending_at").apply();
            toast("Trending will refresh when you go back home");
        });
        info("TMDB / OMDb keys", sp.getString("tmdb_key", "").isEmpty() ? "Not set" : "Set",
                "The keys are kept only on this TV and are set from the Mac");
    }

    private void buildScreensaver() {
        timerChoice();
        toggle("Live game stats", "The scores panel grows to show stats during a game", "dream_stats", true);
        String saver = Settings.Secure.getString(getContentResolver(), "screensaver_components");
        boolean glow = saver != null && saver.startsWith(getPackageName());
        action("Screensaver", glow ? "Glow TV's photos, clock and scores" : "Another screensaver is chosen",
                () -> glow ? "Glow TV" : "Change", () -> {
                    open(Settings.ACTION_SETTINGS);
                    toast("Go to System → Ambient mode / Screen saver");
                });
    }

    /** "Starts after": cycles through common times and changes the TV's own setting. */
    private void timerChoice() {
        int[] mins = {5, 10, 15, 30, 60, 120, 240};
        Chip chip = new Chip("‹  " + timeout() + "  ›");
        card("Starts after", "How long the TV waits before the screensaver", chip, () -> {
            if (!Settings.System.canWrite(this)) {
                toast("Glow TV needs a one-time permission to change this (set up from the Mac)");
                return;
            }
            int cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30 * 60000) / 60000;
            int next = mins[0];
            for (int m : mins) if (m > cur) { next = m; break; }
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, next * 60000);
            chip.setText("‹  " + timeout() + "  ›");
        });
    }

    private void buildWeather() {
        String place = sp.getString("wx_label", "");
        info("Location", place.isEmpty() ? "Not set" : place, "To change the place, ask Claude from the Mac");
    }

    private void buildXbox() {
        if (LgTv.isPaired(this)) action("LG TV", "Paired, so the Xbox tile can switch inputs", () -> "Pair again", () -> {
            LgTv.pair(this);
            toast("Accept the prompt on the LG TV");
        });
        if (Govee.hasKey(this)) choice("Xbox lights", "What the Govee lights do while the Xbox is on", "govee_xbox_scene",
                new String[]{"", "Game-A", "Game-B", "Game-C", "Game-D", "Aurora-A", "Fire-A"},
                new String[]{"Xbox green", "Game A", "Game B", "Game C", "Game D", "Aurora", "Fire"});
    }

    private void buildSystem() {
        action("Home button helper", "Makes Home open Glow TV", () -> helperOn() ? "On" : "Off", () -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        action("TV settings", "The TV's own settings", () -> "Open", () -> open(Settings.ACTION_SETTINGS));
    }

    private void onUpdate(TextView status) {
        if (found != null && found.newer) {
            if (!Updater.canInstall(this)) { toast("First allow installing updates (next row)"); return; }
            Updater.install(this, found, s -> { updateStatus = s; status.setText(s); });
            return;
        }
        updateStatus = "Checking…";
        status.setText(updateStatus);
        Updater.check(this, r -> {
            found = r;
            if (r == null) updateStatus = "Couldn't check";
            else if (r.newer) updateStatus = "Install " + r.versionName;
            else updateStatus = "Up to date";
            status.setText(updateStatus);
        });
    }

    // ---------------------------------------------------------------- setting cards

    /**
     * A setting card: glass card in a GlowTile (breathing glow in the section's colour when selected),
     * label + small hint on the left, the value on the right. Returns the right-hand view.
     */
    private View card(String label, String hint, View value, Runnable onOk) {
        GlowTile tile = new GlowTile(this, false, 16, 1.02f);
        tile.setGlowColor(sections.get(current).color);
        tile.setFocusable(true);
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(18), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0x1FFFFFFF);
        bg.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        c.setBackground(bg);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView l = Ui.text(this, label, 17, 0xFFFFFFFF, true);
        texts.addView(l);
        TextView h = null;
        if (hint != null) { h = Ui.text(this, hint, 12, 0x99FFFFFF, false); texts.addView(h); }
        c.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vl.leftMargin = dp(14);
        c.addView(value, vl);
        tile.addView(c, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView hintView = h;
        View.OnFocusChangeListener glow = tile.getOnFocusChangeListener();
        tile.setOnFocusChangeListener((v, has) -> {
            glow.onFocusChange(v, has);
            bg.setColor(has ? 0xFFFFFFFF : 0x1FFFFFFF);
            l.setTextColor(has ? 0xFF15161A : 0xFFFFFFFF);
            if (hintView != null) hintView.setTextColor(has ? 0x9915161A : 0x99FFFFFF);
            value.setSelected(has);
            if (value instanceof Chip) ((Chip) value).setOnLight(has);
            if (has) styleTabs();
        });
        tile.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) { tabs.get(current).requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
                if (onOk != null) onOk.run();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int pad = dp(20);   // GlowTile's halo padding
        lp.setMargins(-pad, -pad + dp(content.getChildCount() == 0 ? 8 : 12), -pad, -pad);   // 12dp between cards
        content.addView(tile, lp);
        return value;
    }

    private void toggle(String label, String hint, String key, boolean def) {
        Switch sw = new Switch(sp.getBoolean(key, def), sections.get(current).color);
        card(label, hint, sw, () -> {
            boolean on = !sp.getBoolean(key, def);
            sp.edit().putBoolean(key, on).apply();
            sw.set(on);
        });
    }

    private void choice(String label, String hint, String key, String[] values, String[] names) {
        Chip chip = new Chip("‹  " + nameOf(sp.getString(key, values[0]), values, names) + "  ›");
        card(label, hint, chip, () -> {
            String cur = sp.getString(key, values[0]);
            int i = 0;
            for (int k = 0; k < values.length; k++) if (values[k].equals(cur)) i = k;
            String next = values[(i + 1) % values.length];
            if (key.equals("govee_xbox_scene")) Govee.setXboxScene(this, next);   // also clears the remembered scene
            else sp.edit().putString(key, next).apply();
            chip.setText("‹  " + nameOf(next, values, names) + "  ›");
        });
    }

    private TextView action(String label, String hint, Supplier<String> value, Runnable onOk) {
        Chip chip = new Chip(value.get());
        card(label, hint, chip, onOk);
        return chip;
    }

    /** Read-only row: shows a value; OK explains how it's changed. */
    private void info(String label, String value, String explain) {
        TextView v = Ui.text(this, value, 15, 0xB3FFFFFF, false);
        card(label, null, v, () -> toast(explain));
    }

    private static String nameOf(String value, String[] values, String[] names) {
        for (int k = 0; k < values.length; k++) if (values[k].equals(value)) return names[k];
        return value;   // e.g. a DIY effect set from the Mac
    }

    /** Value pill on the right of a card (frosted; dark when its card is selected). */
    private final class Chip extends TextView {
        private final GradientDrawable bg = new GradientDrawable();
        Chip(String text) {
            super(SettingsActivity.this);
            setText(text);
            setTextSize(14);
            setPadding(dp(14), dp(6), dp(14), dp(6));
            bg.setCornerRadius(dp(14));
            setBackground(bg);
            setOnLight(false);
        }
        void setOnLight(boolean light) {
            bg.setColor(light ? 0x1415161A : 0x26FFFFFF);
            setTextColor(light ? 0xFF15161A : 0xFFFFFFFF);
        }
    }

    /** On/off switch: a pill that fills with the section colour when on. */
    private final class Switch extends FrameLayout {
        private final GradientDrawable track = new GradientDrawable();
        private final View knob = new View(SettingsActivity.this);
        private final int color;
        private boolean on;
        Switch(boolean on, int color) {
            super(SettingsActivity.this);
            this.color = color;
            track.setCornerRadius(dp(13));
            setBackground(track);
            GradientDrawable k = new GradientDrawable();
            k.setShape(GradientDrawable.OVAL);
            k.setColor(0xFFFFFFFF);
            knob.setBackground(k);
            knob.setElevation(dp(2));
            addView(knob, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER_VERTICAL));
            setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(26)));
            setMinimumWidth(dp(48));
            setMinimumHeight(dp(26));
            set(on);
        }
        void set(boolean v) {
            on = v;
            track.setColor(on ? color : 0x40FFFFFF);
            knob.animate().translationX(on ? dp(25) : dp(3)).setDuration(160).start();
        }
        @Override protected void onMeasure(int w, int h) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(dp(48), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(26), MeasureSpec.EXACTLY));
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean helperOn() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/");
    }

    private String timeout() {
        int ms = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, -1);
        if (ms <= 0) return "Unknown";
        int min = ms / 60000;
        return min >= 60 ? (min / 60) + (min / 60 == 1 ? " hour" : " hours") : min + " minutes";
    }

    private void open(String action) {
        try { startActivity(new Intent(action)); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float v) { return Ui.dp(this, v); }
}
