package com.glowhome.tv;

import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Process;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Loads installed TV apps, the home-row favourites, and recently used apps. */
final class Apps {

    static final class App {
        String pkg;
        String label;
        ComponentName component;
        Drawable banner;      // 16:9 TV banner, may be null
        Drawable icon;        // regular launcher icon
        int bannerBg = 0xFF2A2B30; // edge colour of the banner, used behind it in round tiles
        long lastUsed;        // only filled for recents
        int glowColor = GlowTile.ACCENT; // the app's own brand colour, used for its focus glow

        Intent launchIntent() {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(component);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            return i;
        }
    }

    /** Apps that should never show in the launcher. */
    private static final List<String> HIDDEN = Arrays.asList(
            "com.glowhome.tv",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.tvrecommendations");

    /** Default order for the home row the first time the launcher runs. */
    private static final List<String> DEFAULT_ROW = Arrays.asList(
            "com.google.android.youtube.tv",
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "com.plexapp.android",
            "com.disney.disneyplus",
            "com.cbs.ott",
            "com.peacocktv.peacockandroid",
            "com.wbd.stream",
            "com.hulu.livingroomplus",
            "com.apple.atve.androidtv.appletv",
            "com.kanopy.tvapp",
            "org.pbskids.video");

    private static final String PREFS = "glowhome";
    private static final String KEY_ROW = "home_row";

    private final Context ctx;
    private final PackageManager pm;
    private final Map<String, App> cache = new HashMap<>();

    Apps(Context ctx) {
        this.ctx = ctx;
        this.pm = ctx.getPackageManager();
    }

    /** All launchable apps, alphabetical. */
    List<App> all() {
        LinkedHashMap<String, App> out = new LinkedHashMap<>();
        collect(Intent.CATEGORY_LEANBACK_LAUNCHER, out);
        collect(Intent.CATEGORY_LAUNCHER, out); // phone-style apps that still work on TV
        List<App> list = new ArrayList<>(out.values());
        Collator col = Collator.getInstance();
        Collections.sort(list, (a, b) -> col.compare(a.label, b.label));
        return list;
    }

    private void collect(String category, Map<String, App> out) {
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(category);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            ActivityInfo ai = ri.activityInfo;
            // Glow Home itself is hidden, except its "Glow Settings" entry (listed under its own key).
            boolean glowSettings = ai.packageName.equals(ctx.getPackageName()) && ai.name.endsWith(".SettingsActivity");
            String key = glowSettings ? ai.packageName + ".settings" : ai.packageName;
            if ((HIDDEN.contains(ai.packageName) && !glowSettings) || out.containsKey(key)) continue;
            App app = cache.get(key);
            if (app == null) {
                app = new App();
                app.pkg = key;
                app.component = new ComponentName(ai.packageName, ai.name);
                app.label = String.valueOf(ri.loadLabel(pm));
                app.banner = ai.loadBanner(pm);
                if (app.banner == null) app.banner = ai.applicationInfo.loadBanner(pm);
                app.icon = ri.loadIcon(pm);
                if (app.banner != null) app.bannerBg = edgeColour(app.banner);
                app.glowColor = brandColour(app.banner != null ? app.banner : app.icon, app.bannerBg);
                cache.put(app.pkg, app);
            }
            out.put(app.pkg, app);
        }
    }

    /** Samples the left-middle pixel of a banner so round tiles can blend with it. */
    private static int edgeColour(Drawable d) {
        try {
            Bitmap b = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, 64, 36);
            d.draw(c);
            int px = b.getPixel(1, 18);
            b.recycle();
            if (Color.alpha(px) < 200) return 0xFF2A2B30;
            return px | 0xFF000000;
        } catch (Throwable t) {
            return 0xFF2A2B30;
        }
    }

    /**
     * Finds the most vivid colour in an app's logo (e.g. Netflix red, Hulu green) by
     * bucketing pixels by hue and weighting by saturation × brightness. Falls back to the
     * banner background colour, then to the default soft blue, for grey/white logos.
     */
    private static int brandColour(Drawable d, int bannerBg) {
        if (d == null) return GlowTile.ACCENT;
        try {
            Bitmap b = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, 48, 27);
            d.draw(c);
            float[] weight = new float[24];
            float[][] sum = new float[24][3];
            float[] hsv = new float[3];
            for (int y = 0; y < 27; y++) {
                for (int x = 0; x < 48; x++) {
                    int px = b.getPixel(x, y);
                    if (Color.alpha(px) < 128) continue;
                    Color.colorToHSV(px, hsv);
                    if (hsv[1] < 0.35f || hsv[2] < 0.3f) continue;  // skip greys, white, black
                    float w = hsv[1] * hsv[2];
                    int bin = Math.min(23, (int) (hsv[0] / 15f));
                    weight[bin] += w;
                    sum[bin][0] += Color.red(px) * w;
                    sum[bin][1] += Color.green(px) * w;
                    sum[bin][2] += Color.blue(px) * w;
                }
            }
            b.recycle();
            int best = -1;
            float total = 0;
            for (int i = 0; i < 24; i++) {
                total += weight[i];
                if (best < 0 || weight[i] > weight[best]) best = i;
            }
            int colour;
            if (best >= 0 && weight[best] > 8f) {
                float w = weight[best];
                colour = Color.rgb((int) (sum[best][0] / w), (int) (sum[best][1] / w), (int) (sum[best][2] / w));
            } else {
                Color.colorToHSV(bannerBg, hsv);
                if (hsv[1] < 0.35f || hsv[2] < 0.3f) return GlowTile.ACCENT;
                colour = bannerBg;
            }
            // Make it glow: full brightness, rich but not neon.
            Color.colorToHSV(colour, hsv);
            hsv[1] = Math.max(0.55f, Math.min(hsv[1], 0.9f));
            hsv[2] = 1f;
            return Color.HSVToColor(hsv);
        } catch (Throwable t) {
            return GlowTile.ACCENT;
        }
    }

    // ---- Categories for the All apps drawer ----

    /** Section order in the drawer. */
    static final String[] SECTIONS = {"Streaming", "Live TV", "Kids & family", "Music", "Games", "Other apps", "Tools & settings"};

    private static final Map<String, String> KNOWN = new HashMap<>();
    static {
        for (String p : new String[]{"com.netflix.ninja", "com.amazon.amazonvideo.livingroom", "com.disney.disneyplus",
                "com.hulu.livingroomplus", "com.wbd.stream", "com.cbs.ott", "com.peacocktv.peacockandroid",
                "com.apple.atve.androidtv.appletv", "com.google.android.youtube.tv", "com.plexapp.android",
                "com.kanopy.tvapp", "com.stremio.one", "com.tubitv", "com.crunchyroll.crunchyroid",
                "com.google.android.videos", "com.showtime.standalone", "com.starz.starzplay.android"})
            KNOWN.put(p, "Streaming");
        for (String p : new String[]{"gonemad.quasi.tv", "com.google.android.youtube.tvunplugged", "tv.pluto.android",
                "com.sling", "com.fubo.firetv.screen", "com.philo.philo"})
            KNOWN.put(p, "Live TV");
        for (String p : new String[]{"org.pbskids.video", "com.turner.cnvideoapp", "com.google.android.apps.youtube.kids",
                "com.disney.disneynow", "com.nickelodeon.android.tv"})
            KNOWN.put(p, "Kids & family");
        for (String p : new String[]{"com.google.android.youtube.tvmusic", "com.spotify.tv.android", "com.pandora.android.atv",
                "com.amazon.music.tv", "com.apple.android.music"})
            KNOWN.put(p, "Music");
        for (String p : new String[]{"com.adguard.android", "com.nordvpn.android", "flar2.homebutton", "com.android.vending",
                "com.phlox.tvwebbrowser", "com.android.tv.settings", "com.droidlogic.tv.settings"})
            KNOWN.put(p, "Tools & settings");
    }

    /** Which drawer section an app belongs in: known list first, then the category the app declares. */
    String section(App a) {
        String k = KNOWN.get(a.pkg);
        if (k != null) return k;
        String p = a.pkg.toLowerCase(java.util.Locale.US);
        if (p.contains("settings") || p.contains("vpn") || p.contains("browser") || p.contains("filemanager")
                || p.contains("launcher") || p.contains("adblock")) return "Tools & settings";
        try {
            int cat = pm.getApplicationInfo(a.pkg, 0).category;
            switch (cat) {
                case android.content.pm.ApplicationInfo.CATEGORY_VIDEO: return "Streaming";
                case android.content.pm.ApplicationInfo.CATEGORY_AUDIO: return "Music";
                case android.content.pm.ApplicationInfo.CATEGORY_GAME: return "Games";
                case android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY: return "Tools & settings";
                default:
            }
        } catch (Exception ignored) { }
        return "Other apps";
    }

    static boolean hasAdaptiveIcon(App a) {
        return a.icon instanceof AdaptiveIconDrawable;
    }

    // ---- Home row (favourites) ----

    List<App> homeRow(List<App> all) {
        Map<String, App> byPkg = new HashMap<>();
        for (App a : all) byPkg.put(a.pkg, a);
        List<String> pkgs = rowPackages(all);
        List<App> row = new ArrayList<>();
        for (String p : pkgs) {
            App a = byPkg.get(p);
            if (a != null) row.add(a);
        }
        return row;
    }

    List<String> rowPackages(List<App> all) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String saved = sp.getString(KEY_ROW, null);
        if (saved != null) {
            List<String> l = new ArrayList<>();
            for (String s : saved.split(",")) if (!s.isEmpty()) l.add(s);
            return l;
        }
        // First run: preferred streaming apps that are installed, then fill up to 10.
        List<String> l = new ArrayList<>();
        for (String p : DEFAULT_ROW) for (App a : all) if (a.pkg.equals(p)) l.add(p);
        for (App a : all) {
            if (l.size() >= 10) break;
            if (!l.contains(a.pkg)) l.add(a.pkg);
        }
        saveRow(l);
        return l;
    }

    void saveRow(List<String> pkgs) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ROW, String.join(",", pkgs)).apply();
    }

    boolean inRow(List<App> all, String pkg) {
        return rowPackages(all).contains(pkg);
    }

    void addToRow(List<App> all, String pkg) {
        List<String> l = new ArrayList<>(rowPackages(all));
        if (!l.contains(pkg)) l.add(pkg);
        saveRow(l);
    }

    void removeFromRow(List<App> all, String pkg) {
        List<String> l = new ArrayList<>(rowPackages(all));
        l.remove(pkg);
        saveRow(l);
    }

    void move(List<App> all, String pkg, int delta) {
        List<String> l = new ArrayList<>(rowPackages(all));
        int i = l.indexOf(pkg);
        int j = i + delta;
        if (i < 0 || j < 0 || j >= l.size()) return;
        Collections.swap(l, i, j);
        saveRow(l);
    }

    // ---- Recently used ----

    boolean canSeeUsage() {
        AppOpsManager ops = ctx.getSystemService(AppOpsManager.class);
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), ctx.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    /** Up to {@code max} launchable apps, most recently used first. Empty if no permission. */
    List<App> recents(List<App> all, int max) {
        List<App> out = new ArrayList<>();
        if (!canSeeUsage()) return out;
        UsageStatsManager usm = ctx.getSystemService(UsageStatsManager.class);
        long now = System.currentTimeMillis();
        Map<String, UsageStats> stats = usm.queryAndAggregateUsageStats(now - 30L * 24 * 3600 * 1000, now);
        Map<String, App> byPkg = new HashMap<>();
        for (App a : all) byPkg.put(a.pkg, a);
        List<UsageStats> list = new ArrayList<>(stats.values());
        Collections.sort(list, (a, b) -> Long.compare(b.getLastTimeUsed(), a.getLastTimeUsed()));
        for (UsageStats s : list) {
            App a = byPkg.get(s.getPackageName());
            if (a == null || s.getTotalTimeInForeground() < 3000) continue;
            if (a.pkg.contains("settings") || a.pkg.equals("com.android.vending")) continue;
            a.lastUsed = s.getLastTimeUsed();
            out.add(a);
            if (out.size() >= max) break;
        }
        return out;
    }
}
