package com.glowhome.tv;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Updates from the GitHub repo (brittbrownfield/Glow-tv): reads glow-home/release/version.json,
 * and if it's newer than this build, downloads glow-home.apk and hands it to Android's own
 * install prompt (you press Install). Settings, keys and the Home-button helper are kept.
 */
final class Updater {
    private static final String TAG = "GlowUpdate";
    private static final String BASE = "https://raw.githubusercontent.com/brittbrownfield/Glow-tv/HEAD/glow-home/release/";
    private static final long DAY = 24 * 3600 * 1000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static final class Release {
        int versionCode; String versionName = "", notes = "", apk = "glow-home.apk";
        boolean newer;
    }

    private Updater() { }

    static int installedCode(Context c) {
        try { return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode(); }
        catch (Exception e) { return 0; }
    }

    static String installedName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    /** Looks for a newer version. Calls back on the main thread (null if it couldn't check). */
    static void check(Context c, Consumer<Release> done) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            Release r = null;
            try {
                JSONObject j = new JSONObject(new String(get(BASE + "version.json?t=" + System.currentTimeMillis()), StandardCharsets.UTF_8));
                r = new Release();
                r.versionCode = j.optInt("versionCode");
                r.versionName = j.optString("versionName");
                r.notes = j.optString("notes");
                r.apk = j.optString("apk", "glow-home.apk");
                r.newer = r.versionCode > installedCode(app);
                prefs(app).edit().putLong("upd_checked", System.currentTimeMillis())
                        .putInt("upd_latest", r.versionCode).putString("upd_latest_name", r.versionName).apply();
                Log.i(TAG, "latest " + r.versionName + " (" + r.versionCode + "), installed " + installedCode(app) + (r.newer ? " → update available" : ""));
            } catch (Throwable e) { Log.w(TAG, "check failed: " + e); }
            Release out = r;
            MAIN.post(() -> done.accept(out));
        });
    }

    /** Daily check from the home screen (if switched on). Calls back only when an update is available. */
    static void dailyCheck(Context c, Consumer<Release> onUpdate) {
        SharedPreferences sp = prefs(c);
        if (!sp.getBoolean("upd_auto", true)) return;
        if (System.currentTimeMillis() - sp.getLong("upd_checked", 0) < DAY) {
            if (sp.getInt("upd_latest", 0) > installedCode(c)) {   // already known
                Release r = new Release();
                r.versionCode = sp.getInt("upd_latest", 0);
                r.versionName = sp.getString("upd_latest_name", "");
                r.newer = true;
                onUpdate.accept(r);
            }
            return;
        }
        check(c, r -> { if (r != null && r.newer) onUpdate.accept(r); });
    }

    /** Whether Android lets Glow Home install updates ("Install unknown apps" for Glow Home). */
    static boolean canInstall(Context c) { return c.getPackageManager().canRequestPackageInstalls(); }

    /** Opens the screen where "Install unknown apps" is allowed for Glow Home. */
    static void openInstallPermission(Context c) {
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(i); }
        catch (Exception e) { c.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    }

    /** Downloads the release and starts Android's install prompt. status: progress text for the screen. */
    static void install(Context c, Release r, Consumer<String> status) {
        Context app = c.getApplicationContext();
        MAIN.post(() -> status.accept("Downloading " + r.versionName + "…"));
        IO.execute(() -> {
            try {
                File f = new File(app.getCacheDir(), "update.apk");
                byte[] data = get(BASE + r.apk + "?v=" + r.versionCode);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
                MAIN.post(() -> status.accept("Installing…"));
                PackageInstaller pi = app.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                p.setAppPackageName(app.getPackageName());
                if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                int id = pi.createSession(p);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (OutputStream out = s.openWrite("glow-home.apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        s.fsync(out);
                    }
                    Intent result = new Intent(app, Result.class);
                    PendingIntent pend = PendingIntent.getBroadcast(app, id, result, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                    s.commit(pend.getIntentSender());
                }
                Log.i(TAG, "install session committed for " + r.versionName);
            } catch (Throwable e) {
                Log.w(TAG, "install failed: " + e);
                MAIN.post(() -> status.accept("Update failed: " + e.getMessage()));
            }
        });
    }

    /** Android reports back here: show its confirm screen if it asks, and log the outcome. */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else {
                Log.i(TAG, "install result " + st + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            }
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("glowhome", Context.MODE_PRIVATE); }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(30000);
        h.setRequestProperty("Cache-Control", "no-cache");
        if (h.getResponseCode() != 200) throw new java.io.IOException("HTTP " + h.getResponseCode());
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    static boolean has(PackageManager pm) { return pm != null; }
}
