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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Supplier;

/**
 * "Glow Settings": its own entry in the app drawer and the TV's app list. Check for updates and
 * look over / change Glow Home's settings. OK on a row changes it (or opens what it points to).
 */
public class SettingsActivity extends Activity {

    private SharedPreferences sp;
    private LinearLayout list;
    private Updater.Release found;          // a newer version, once checked
    private String updateStatus = "";
    private TextView updateValue;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("glowhome", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0B0F);
        // The current home photo, blurred, behind everything.
        Bitmap soft = Frost.soft();
        if (soft != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(soft);
            bg.setRenderEffect(RenderEffect.createBlurEffect(dp(30), dp(30), Shader.TileMode.CLAMP));
            bg.setAlpha(0.6f);
            root.addView(bg, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        View shade = new View(this);
        shade.setBackgroundColor(0x99000000);
        root.addView(shade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Frost.Glass panel = new Frost.Glass(this, false, 28);
        panel.setDarker(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(40), dp(30), dp(40), dp(20));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        head.addView(gear, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView title = Ui.text(this, "Glow Settings", 30, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.leftMargin = dp(14);
        head.addView(title, tl);
        head.addView(Ui.text(this, "Glow Home " + Updater.installedName(this), 14, 0x99FFFFFF, false));
        col.addView(head);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(10), 0, dp(10));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sl.topMargin = dp(12);
        col.addView(scroll, sl);
        panel.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(dp(820), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        pl.topMargin = dp(36);
        pl.bottomMargin = dp(36);
        root.addView(panel, pl);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();   // refresh values (e.g. after coming back from a system settings screen)
    }

    // ---------------------------------------------------------------- the rows

    private void build() {
        int focusIdx = -1;
        View f = getCurrentFocus();
        if (f != null && f.getParent() == list) focusIdx = list.indexOfChild(f);
        list.removeAllViews();

        section("Updates");
        updateValue = row("Check for updates", () -> updateStatus.isEmpty() ? "Version " + Updater.installedName(this) : updateStatus, this::onUpdateRow);
        toggle("Check automatically every day", "upd_auto", true);
        row("Allow installing updates", () -> Updater.canInstall(this) ? "Allowed" : "Not allowed — press OK", () -> Updater.openInstallPermission(this));

        section("Home screen");
        choice("Night mode", "night_mode", new String[]{"auto", "on", "off"}, new String[]{"Automatic (sunset)", "Always on", "Off"});
        toggle("Weather effects (rain, snow, sun…)", "fx_on", true);
        toggle("Live score pill", "scores_home", true);

        section("Trending Now");
        toggle("Trending page (Down on an app)", "trending_on", true);
        row("Refresh trending list", () -> "Every 6 hours — press OK to refresh now", () -> {
            sp.edit().remove("trending_at").apply();
            toast("Trending will refresh when you go back home");
        });
        info("TMDB / OMDb keys", sp.getString("tmdb_key", "").isEmpty() ? "Not set" : "Set (kept on this TV)");

        section("Screensaver");
        toggle("Live game stats on the screensaver", "dream_stats", true);
        info("Starts after", timeout());
        row("Screensaver settings", () -> "Opens the TV's screensaver settings", () -> open(Settings.ACTION_DREAM_SETTINGS));

        section("Weather");
        String place = sp.getString("wx_label", "");
        info("Location", place.isEmpty() ? "Not set" : place);

        if (LgTv.isPaired(this) || Govee.hasKey(this)) {
            section("Xbox & TV lights");
            if (LgTv.isPaired(this)) row("LG TV", () -> "Paired — press OK to pair again", () -> { LgTv.pair(this); toast("Accept the prompt on the LG TV"); });
            if (Govee.hasKey(this)) {
                choice("Xbox lights", "govee_xbox_scene", new String[]{"", "Game-A", "Game-B", "Game-C", "Game-D", "Aurora-A", "Fire-A"},
                        new String[]{"Xbox green", "Game A", "Game B", "Game C", "Game D", "Aurora", "Fire"});
            }
        }

        section("System");
        row("Home button helper", () -> helperOn() ? "On" : "Off — press OK to turn on", () -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        row("TV settings", () -> "Opens the TV's own settings", () -> open(Settings.ACTION_SETTINGS));

        View first = focusIdx >= 0 && focusIdx < list.getChildCount() ? list.getChildAt(focusIdx) : null;
        if (first == null || !first.isFocusable()) for (int i = 0; i < list.getChildCount(); i++) if (list.getChildAt(i).isFocusable()) { first = list.getChildAt(i); break; }
        if (first != null) first.requestFocus();
    }

    private void onUpdateRow() {
        if (found != null && found.newer) {
            if (!Updater.canInstall(this)) { toast("First allow installing updates (row below)"); return; }
            Updater.install(this, found, s -> { updateStatus = s; updateValue.setText(s); });
            return;
        }
        updateStatus = "Checking…";
        updateValue.setText(updateStatus);
        Updater.check(this, r -> {
            found = r;
            if (r == null) updateStatus = "Couldn't check — is the TV online?";
            else if (r.newer) updateStatus = "Version " + r.versionName + " available — press OK to install";
            else updateStatus = "Up to date (version " + Updater.installedName(this) + ")";
            updateValue.setText(updateStatus);
        });
    }

    // ---------------------------------------------------------------- row helpers

    private void section(String name) {
        TextView t = Ui.text(this, name.toUpperCase(java.util.Locale.US), 12, 0x99FFFFFF, true);
        t.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = list.getChildCount() == 0 ? dp(4) : dp(20);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(16);
        list.addView(t, lp);
    }

    /** A focusable row: label on the left, value on the right; OK runs the action. Returns the value view. */
    private TextView row(String label, Supplier<String> value, Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        r.setFocusable(true);
        r.setFocusableInTouchMode(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(0x00000000);
        r.setBackground(bg);
        TextView l = Ui.text(this, label, 17, 0xFFFFFFFF, false);
        r.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = Ui.text(this, value.get(), 15, 0xB3FFFFFF, false);
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vl.leftMargin = dp(16);
        r.addView(v, vl);
        r.setOnFocusChangeListener((view, has) -> {
            bg.setColor(has ? 0xFFFFFFFF : 0x00000000);
            l.setTextColor(has ? 0xFF15161A : 0xFFFFFFFF);
            v.setTextColor(has ? 0xFF3A3D45 : 0xB3FFFFFF);
        });
        r.setOnKeyListener((view, code, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A)) {
                if (action != null) action.run();   // toggles / choices update their own value text
                return true;
            }
            return false;
        });
        r.setOnClickListener(view -> { if (action != null) action.run(); });
        list.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return v;
    }

    private void toggle(String label, String key, boolean def) {
        TextView[] v = new TextView[1];
        v[0] = row(label, () -> sp.getBoolean(key, def) ? "On" : "Off", () -> {
            sp.edit().putBoolean(key, !sp.getBoolean(key, def)).apply();
            v[0].setText(sp.getBoolean(key, def) ? "On" : "Off");
        });
    }

    private void choice(String label, String key, String[] values, String[] names) {
        TextView[] v = new TextView[1];
        v[0] = row(label, () -> nameOf(sp.getString(key, values[0]), values, names), () -> {
            String cur = sp.getString(key, values[0]);
            int i = 0;
            for (int k = 0; k < values.length; k++) if (values[k].equals(cur)) i = k;
            String next = values[(i + 1) % values.length];
            if (key.equals("govee_xbox_scene")) Govee.setXboxScene(this, next);   // also clears the remembered scene
            else sp.edit().putString(key, next).apply();
            v[0].setText(nameOf(next, values, names));
        });
    }

    private static String nameOf(String value, String[] values, String[] names) {
        for (int k = 0; k < values.length; k++) if (values[k].equals(value)) return names[k];
        return value;   // e.g. a DIY effect set from the Mac
    }

    private void info(String label, String value) {
        TextView v = row(label, () -> value, null);
        ((View) v.getParent()).setFocusable(true);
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

    private int dp(float v) { return Ui.dp(this, v); }
}
