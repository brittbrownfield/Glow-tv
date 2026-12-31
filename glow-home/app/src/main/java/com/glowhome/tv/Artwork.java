package com.glowhome.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background photos that change by themselves and follow the seasons.
 *
 * Two pools:
 *  - Seasonal: Wikimedia Commons "Featured pictures" (free, curated) matching the time of
 *    year — Christmas/winter in December, snow in Jan–Feb, blossoms in spring, beaches and
 *    lakes in summer, autumn foliage (and pumpkins near Halloween) in the fall.
 *    Refreshed weekly with a few spaced-out requests.
 *  - Variety: Bing's photo of the day from several countries' editions. Refreshed daily.
 *
 * Photos already shown are remembered (even across restarts) and aren't repeated until
 * everything has been shown. Only pictures are downloaded; nothing about the user is sent.
 */
final class Artwork {

    interface Listener { void onArtwork(Bitmap image, String caption); }

    static final long ROTATE_MS = 3 * 60 * 1000;           // new picture every 3 minutes
    private static final long DAY = 24 * 3600 * 1000L;
    private static final float SEASONAL_SHARE = 0.6f;       // 60% seasonal, 40% variety
    private static final int CACHE_FILES = 60;
    private static final String UA = "GlowHome/1.0 (personal TV home screen)";
    private static final String TAG = "GlowArt";
    private static final String[] BING_MARKETS = {"en-US", "en-GB", "en-CA", "en-AU", "de-DE", "fr-FR", "ja-JP", "en-IN"};

    private final File dir;
    private final SharedPreferences sp;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();

    private Listener listener;
    private boolean running;
    private boolean shownOnce;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            next();
            main.postDelayed(this, ROTATE_MS);
        }
    };

    Artwork(Context c) {
        dir = new File(c.getCacheDir(), "art");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        sp = c.getSharedPreferences("glowart", Context.MODE_PRIVATE);
    }

    void start(Listener l) {
        listener = l;
        if (running) return;
        running = true;
        main.removeCallbacks(tick);
        if (!shownOnce) {
            shownOnce = true;
            // After a restart, pick up where we left off instead of starting over.
            io.execute(() -> {
                String last = sp.getString("last_url", null);
                File f = last == null ? null : cacheFile(last);
                if (f != null && f.exists()) {
                    Bitmap b = decode(f);
                    if (b != null) { post(b); main.postDelayed(tick, ROTATE_MS); return; }
                }
                main.post(tick);
            });
        } else {
            if (skipPending) { skipPending = false; main.post(tick); }
            else main.postDelayed(tick, ROTATE_MS);  // keep the current picture when returning home
        }
    }

    void stop() {
        running = false;
        main.removeCallbacks(tick);
    }

    /** The home screen let go of its photos (to save memory); show the last one again from disk on return. */
    void forgetShown() { shownOnce = false; }

    /** Shows the current photo again from disk (or fetches a new one if it's gone). */
    void showLast() {
        io.execute(() -> {
            String last = sp.getString("last_url", null);
            File f = last == null ? null : cacheFile(last);
            Bitmap b = f != null && f.exists() ? decode(f) : null;
            Log.i(TAG, "reload photo: " + (b != null ? "from disk" : "not on disk, fetching a new one"));
            if (b != null) post(b);
            else main.post(() -> { if (running) next(); });
        });
    }

    // ------------------------------------------------------------------ choosing

    private boolean shownAny;   // has this screen shown a photo yet?
    private int failures;

    /** A photo failed to load: skip it and try another soon, instead of leaving a blank screen. */
    private void retrySoon(String why) {
        failures++;
        Log.w(TAG, "photo failed (" + why + "), trying another" + (failures > 5 ? " in 30s" : ""));
        long delay = failures > 5 ? 30_000 : 3_000;
        main.postDelayed(() -> { if (running) next(); }, delay);
    }

    private void next() {
        io.execute(() -> {
            String url = null;
            try {
                List<String> unsplash = unsplashPool();
                List<String> commons = seasonalPool();
                List<String> bing = bingPool();
                url = pick(unsplash, commons, bing);
                if (url == null) { retrySoon("no photos available yet"); return; }
                Bitmap bmp;
                String caption = "";
                Credit cr = credits.get(url);
                if (cr != null) {
                    // Unsplash: load straight from their image link (their rules), then credit the photographer.
                    bmp = decode(get(url));
                    caption = "Photo: " + cr.name + " · Unsplash";
                    final String dl = cr.downloadLocation;
                    io.execute(() -> { try { unsplashGet(dl); } catch (Throwable ignored) { } }); // required "download" ping
                } else {
                    File f = cacheFile(url);
                    if (!f.exists()) download(url, f);
                    bmp = decode(f);
                }
                if (bmp == null) {
                    markSeen(url);                  // don't pick this one again this round
                    if (!shownAny || failures < 3) retrySoon("couldn't decode " + (cr != null ? "unsplash" : "cached") + " photo");
                    return;
                }
                shownAny = true;
                failures = 0;
                markSeen(url);
                Log.i(TAG, "photo from " + (cr != null ? "unsplash" : commons.contains(url) ? "commons" : "bing")
                        + " (" + theme()[0] + ") — pools: unsplash " + unsplash.size() + ", commons " + commons.size()
                        + ", bing " + bing.size());
                post(bmp, caption);
            } catch (Throwable t) {
                if (url != null) markSeen(url);
                retrySoon(t.toString());
            }
        });
    }

    private void post(Bitmap bmp) { shownAny = true; post(bmp, ""); }

    private void post(Bitmap bmp, String caption) {
        main.post(() -> { if (listener != null) listener.onArtwork(bmp, caption); });
    }

    /**
     * Random unseen photo: ~55% Unsplash seasonal, ~15% Wikimedia seasonal, ~30% Bing
     * (falls back to whatever pools have photos). Resets "seen" once everything's been shown.
     */
    private String pick(List<String> unsplash, List<String> commons, List<String> bing) {
        Set<String> seen = new HashSet<>(sp.getStringSet("seen", new HashSet<>()));
        List<String> u = unseen(unsplash, seen), c = unseen(commons, seen), b = unseen(bing, seen);
        if (u.isEmpty() && c.isEmpty() && b.isEmpty()) {
            if (unsplash.isEmpty() && commons.isEmpty() && bing.isEmpty()) return null;
            sp.edit().remove("seen").apply();             // shown everything: start a new round
            u = new ArrayList<>(unsplash); c = new ArrayList<>(commons); b = new ArrayList<>(bing);
        }
        String last = sp.getString("last_url", "");
        u.remove(last); c.remove(last); b.remove(last);
        boolean night = Weather.isNight();   // at night lean almost entirely on the night photos
        float wu = u.isEmpty() ? 0 : (night ? 0.85f : 0.55f), wc = c.isEmpty() ? 0 : (night ? 0.05f : 0.15f), wb = b.isEmpty() ? 0 : (night ? 0.10f : 0.30f);
        if (previewMonth != null) wb = 0;                 // previews show the season only
        float total = wu + wc + wb;
        if (total == 0) return null;
        float r = rnd.nextFloat() * total;
        List<String> from = r < wu ? u : r < wu + wc ? c : b;
        return from.get(rnd.nextInt(from.size()));
    }

    // ------------------------------------------------------------------ Unsplash (seasonal, main)

    private static final class Credit { String name, downloadLocation; }
    private final java.util.Map<String, Credit> credits = new java.util.HashMap<>();

    /** Saves the Unsplash Access Key on the TV (sent once from the Mac) and refreshes the pool. */
    void setUnsplashKey(String key) {
        sp.edit().putString("unsplash_key", key == null ? "" : key.trim()).apply();
        //noinspection ResultOfMethodCallIgnored
        File[] old = dir.listFiles((d, n) -> n.startsWith("unsplash")); if (old != null) for (File o : old) //noinspection ResultOfMethodCallIgnored
            o.delete();
    }

    /** Search phrases per theme, written for Unsplash's search. */
    private static String[] unsplashQueries(String theme) {
        switch (theme) {
            // Night versions (after sunset), still matched to the season.
            case "christmas-night": return new String[]{"christmas lights night", "snowy village night", "christmas tree lights", "winter night stars"};
            case "winter-night": return new String[]{"snowy night", "winter night stars", "northern lights", "snowy cabin night"};
            case "spring-night": return new String[]{"starry night sky", "night lake moon", "milky way", "city lights night"};
            case "summer-night": return new String[]{"starry night sky", "milky way", "beach night moon", "night lake reflection"};
            case "halloween-night": return new String[]{"halloween night", "full moon night", "jack o lantern", "autumn night"};
            case "autumn-night": return new String[]{"autumn night", "moonlit lake", "starry night forest", "city lights night"};
            case "christmas": return new String[]{"christmas lights", "cozy christmas", "christmas village snow", "winter cabin snow"};
            case "winter": return new String[]{"snowy landscape", "winter forest", "frozen lake", "snowy mountains"};
            case "spring": return new String[]{"cherry blossom", "spring meadow", "tulip field", "spring forest"};
            case "summer": return new String[]{"summer beach", "mountain lake summer", "tropical beach", "sunflower field"};
            case "halloween": return new String[]{"pumpkin patch", "autumn pumpkins", "fall foliage", "autumn forest"};
            default: return new String[]{"autumn forest", "fall foliage", "autumn road", "autumn lake"};
        }
    }

    private List<String> unsplashPool() {
        List<String> urls = new ArrayList<>();
        String key = sp.getString("unsplash_key", "");
        if (key.isEmpty()) return urls;
        String theme = theme()[0] + (Weather.isNight() ? "-night" : "");   // e.g. "christmas-night"
        File f = new File(dir, "unsplash-" + theme + ".json");
        try {
            if (f.exists()) {
                JSONObject o = new JSONObject(readFile(f));
                if (theme.equals(o.optString("theme")) && System.currentTimeMillis() - o.optLong("at") < 7 * DAY)
                    return readUnsplash(o.optJSONArray("photos"));
            }
        } catch (Throwable ignored) { }
        if (System.currentTimeMillis() < sp.getLong("unsplash_backoff", 0)) return urls;

        JSONArray photos = new JSONArray();
        for (String q : unsplashQueries(theme)) {
            try {
                String api = "https://api.unsplash.com/search/photos?per_page=30&orientation=landscape"
                        + "&content_filter=high&order_by=relevant&query=" + Uri.encode(q);
                JSONArray res = new JSONObject(new String(unsplashGet(api), StandardCharsets.UTF_8)).optJSONArray("results");
                if (res == null) continue;
                for (int i = 0; i < res.length(); i++) {
                    JSONObject p = res.getJSONObject(i);
                    int w = p.optInt("width"), h = p.optInt("height");
                    if (h == 0 || w / (float) h < 1.3f) continue;
                    String raw = p.getJSONObject("urls").optString("raw", "");
                    if (raw.isEmpty()) continue;
                    String url = raw + (raw.contains("?") ? "&" : "?") + "w=1920&h=1080&fit=crop&q=80&fm=jpg";
                    JSONObject e = new JSONObject().put("url", url)
                            .put("name", p.getJSONObject("user").optString("name", "Unsplash"))
                            .put("dl", p.getJSONObject("links").optString("download_location", ""));
                    photos.put(e);
                }
            } catch (TooManyRequests e) {
                sp.edit().putLong("unsplash_backoff", System.currentTimeMillis() + 3600 * 1000L).apply();
                break;
            } catch (Throwable t) {
                Log.w(TAG, "unsplash search failed: " + t);
            }
        }
        if (photos.length() > 0) {
            try { writeFile(f, new JSONObject().put("theme", theme).put("at", System.currentTimeMillis()).put("photos", photos).toString()); }
            catch (Throwable ignored) { }
        }
        List<String> out = readUnsplash(photos);
        Log.i(TAG, "unsplash theme " + theme + ": " + out.size() + " photos");
        return out;
    }

    private List<String> readUnsplash(JSONArray photos) {
        List<String> out = new ArrayList<>();
        if (photos == null) return out;
        for (int i = 0; i < photos.length(); i++) {
            JSONObject e = photos.optJSONObject(i);
            if (e == null) continue;
            String url = e.optString("url");
            if (url.isEmpty() || out.contains(url)) continue;
            Credit c = new Credit();
            c.name = e.optString("name", "Unsplash");
            c.downloadLocation = e.optString("dl", "");
            credits.put(url, c);
            out.add(url);
        }
        return out;
    }

    private byte[] unsplashGet(String url) throws Exception {
        if (url == null || url.isEmpty()) return new byte[0];
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Authorization", "Client-ID " + sp.getString("unsplash_key", ""));
        c.setRequestProperty("Accept-Version", "v1");
        c.setRequestProperty("User-Agent", UA);
        try {
            int code = c.getResponseCode();
            if (code == 429 || code == 403) throw new TooManyRequests();
            if (code == 401) { Log.w(TAG, "unsplash key was rejected"); return new byte[0]; }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    private static Bitmap decode(byte[] data) {
        if (data == null || data.length == 0) return null;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(data, 0, data.length, d);
    }

    private static List<String> unseen(List<String> pool, Set<String> seen) {
        List<String> out = new ArrayList<>();
        for (String u : pool) if (!seen.contains(u)) out.add(u);
        return out;
    }

    private void markSeen(String url) {
        Set<String> seen = new HashSet<>(sp.getStringSet("seen", new HashSet<>()));
        seen.add(url);
        if (seen.size() > 400) {                          // keep the memory small
            Iterator<String> it = seen.iterator();
            for (int i = 0; i < 100 && it.hasNext(); i++) { it.next(); it.remove(); }
        }
        sp.edit().putStringSet("seen", seen).putString("last_url", url).apply();
    }

    // ------------------------------------------------------------------ seasonal pool

    /** Preview another season from the Mac (null = follow the calendar). */
    static volatile String previewMonth;

    /** Shows a new photo right away (used by the preview). */
    void skip() { if (!running) { skipPending = true; return; } main.removeCallbacks(tick); main.post(tick); }
    private boolean skipPending;

    /** {theme name, search words...} for today's date. */
    static String[] theme() {
        Calendar c = Calendar.getInstance();
        if (previewMonth != null) { try { c.set(Calendar.MONTH, Integer.parseInt(previewMonth) - 1); c.set(Calendar.DAY_OF_MONTH, 15); } catch (NumberFormatException ignored) { } }
        int m = c.get(Calendar.MONTH), d = c.get(Calendar.DAY_OF_MONTH);
        switch (m) {
            case Calendar.DECEMBER:
                return new String[]{"christmas", "christmas", "weihnachtsmarkt", "snow", "winter"};
            case Calendar.JANUARY: case Calendar.FEBRUARY:
                return new String[]{"winter", "winter", "snow", "frost", "ice"};
            case Calendar.MARCH: case Calendar.APRIL: case Calendar.MAY:
                return new String[]{"spring", "spring", "blossom", "tulips", "meadow"};
            case Calendar.JUNE: case Calendar.JULY: case Calendar.AUGUST:
                return new String[]{"summer", "beach", "summer", "lake", "coast"};
            case Calendar.OCTOBER:
                if (d >= 20) return new String[]{"halloween", "pumpkin", "autumn", "herbst", "foliage"};
                return new String[]{"autumn", "autumn", "herbst", "foliage", "fall"};
            default: // September, November
                return new String[]{"autumn", "autumn", "herbst", "foliage", "fall"};
        }
    }

    /** Words that belong to other seasons, excluded from a season's search (e.g. no snow in autumn). */
    private static String offSeason(String theme) {
        switch (theme) {
            case "christmas": case "winter": return " -summer -autumn -beach -spring -blossom";
            case "spring": return " -snow -winter -autumn -christmas";
            case "summer": return " -snow -winter -autumn -christmas -frost";
            default: return " -snow -snowy -winter -frost -ice -christmas";   // autumn / halloween
        }
    }

    private static final String SCENERY = String.join("|",
            "Featured_pictures_of_landscapes", "Featured_pictures_of_trees", "Featured_pictures_of_forests",
            "Featured_pictures_of_mountains", "Featured_pictures_of_lakes", "Featured_pictures_of_coasts",
            "Featured_pictures_of_waterfalls", "Featured_pictures_of_snow", "Featured_pictures_of_beaches",
            "Featured_pictures_of_Christmas", "Featured_pictures_of_rivers", "Featured_pictures_of_sunsets");

    private List<String> seasonalPool() {
        String[] th = theme();
        File f = new File(dir, "season.json");
        try {
            if (f.exists()) {
                JSONObject o = new JSONObject(readFile(f));
                boolean fresh = th[0].equals(o.optString("theme"))
                        && System.currentTimeMillis() - o.optLong("at") < 7 * DAY;
                if (fresh || System.currentTimeMillis() < sp.getLong("commons_backoff", 0)) return toList(o.optJSONArray("urls"));
            } else if (System.currentTimeMillis() < sp.getLong("commons_backoff", 0)) {
                return new ArrayList<>();
            }
        } catch (Throwable ignored) { }

        List<String> urls = new ArrayList<>();
        for (int i = 1; i < th.length; i++) {
            try {
                // Scenery-only collections, so we never get portraits, objects or artwork.
                String q = "incategory:" + SCENERY + " " + th[i]
                        + " -painting -drawing -map -poster -illustration -engraving -portrait" + offSeason(th[0]);
                String api = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search"
                        + "&gsrnamespace=6&gsrlimit=50&prop=imageinfo&iiprop=url%7Csize%7Cmime&iiurlwidth=1920"
                        + "&gsrsearch=" + Uri.encode(q);
                JSONObject pages = new JSONObject(new String(get(api), StandardCharsets.UTF_8))
                        .optJSONObject("query");
                pages = pages == null ? null : pages.optJSONObject("pages");
                if (pages != null) {
                    for (Iterator<String> it = pages.keys(); it.hasNext(); ) {
                        JSONArray ii = pages.getJSONObject(it.next()).optJSONArray("imageinfo");
                        if (ii == null || ii.length() == 0) continue;
                        JSONObject info = ii.getJSONObject(0);
                        int w = info.optInt("width"), h = info.optInt("height");
                        String thumb = info.optString("thumburl", "");
                        if (!"image/jpeg".equals(info.optString("mime"))) continue;
                        if (w < 1920 || h == 0 || w / (float) h < 1.35f || thumb.isEmpty()) continue; // wide photos only
                        if (!urls.contains(thumb)) urls.add(thumb);
                    }
                }
                Thread.sleep(1500);                        // be gentle with Wikimedia
            } catch (TooManyRequests e) {
                sp.edit().putLong("commons_backoff", System.currentTimeMillis() + DAY).apply();
                Log.w(TAG, "commons asked us to slow down; trying again tomorrow");
                break;
            } catch (Throwable t) {
                Log.w(TAG, "commons search failed: " + t);
            }
        }
        if (!urls.isEmpty()) {
            try {
                JSONObject o = new JSONObject().put("theme", th[0]).put("at", System.currentTimeMillis())
                        .put("urls", new JSONArray(urls));
                writeFile(f, o.toString());
            } catch (Throwable ignored) { }
        }
        Log.i(TAG, "seasonal theme " + th[0] + ": " + urls.size() + " photos");
        return urls;
    }

    // ------------------------------------------------------------------ variety pool (Bing)

    private List<String> bingPool() {
        File f = new File(dir, "bing.json");
        try {
            if (f.exists()) {
                JSONObject o = new JSONObject(readFile(f));
                if (System.currentTimeMillis() - o.optLong("at") < DAY) return toList(o.optJSONArray("urls"));
            }
        } catch (Throwable ignored) { }

        List<String> urls = new ArrayList<>();
        for (String mkt : BING_MARKETS) {
            for (int idx : new int[]{0, 8}) {
                try {
                    String json = new String(get("https://www.bing.com/HPImageArchive.aspx?format=js&n=8&mkt=" + mkt + "&idx=" + idx),
                            StandardCharsets.UTF_8);
                    JSONArray arr = new JSONObject(json).getJSONArray("images");
                    for (int i = 0; i < arr.length(); i++) {
                        String base = arr.getJSONObject(i).optString("urlbase", "");
                        if (base.isEmpty()) continue;
                        // Same photo appears in many markets with different suffixes; key on the image id.
                        String id = base.replaceAll("_[A-Z]{2}-[A-Z]{2}\\d+$", "");
                        boolean dup = false;
                        for (String x : urls) if (x.contains(id + "_")) { dup = true; break; }
                        if (!dup) urls.add("https://www.bing.com" + base + "_1920x1080.jpg");
                    }
                    Thread.sleep(250);
                } catch (Throwable t) {
                    Log.w(TAG, "bing " + mkt + " failed: " + t);
                }
            }
        }
        if (!urls.isEmpty()) {
            try { writeFile(f, new JSONObject().put("at", System.currentTimeMillis()).put("urls", new JSONArray(urls)).toString()); }
            catch (Throwable ignored) { }
        } else {
            try { if (f.exists()) return toList(new JSONObject(readFile(f)).optJSONArray("urls")); }
            catch (Throwable ignored) { }
        }
        Log.i(TAG, "bing pool: " + urls.size() + " photos");
        return urls;
    }

    // ------------------------------------------------------------------ files & network

    private File cacheFile(String url) {
        try { return new File(dir, "p_" + sha1(url) + ".jpg"); }
        catch (Exception e) { return new File(dir, "p_" + url.hashCode() + ".jpg"); }
    }

    private void download(String url, File f) throws Exception {
        byte[] data = get(url);
        // Write to a temporary file and rename, so a half-finished download is never shown.
        File tmp = new File(f.getPath() + ".part");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data); }
        if (!tmp.renameTo(f)) { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); throw new java.io.IOException("couldn't save photo"); }
        trimCache();
    }

    private static Bitmap decode(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= 1920) sample *= 2;   // don't decode giant files at full size
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.RGB_565;              // half the memory, fine for photos
        return BitmapFactory.decodeFile(f.getAbsolutePath(), d);
    }

    /** Keep at most CACHE_FILES cached photos (oldest removed first). */
    private void trimCache() {
        File[] files = dir.listFiles((d, n) -> n.startsWith("p_"));
        if (files == null || files.length <= CACHE_FILES) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - CACHE_FILES; i++) //noinspection ResultOfMethodCallIgnored
            files[i].delete();
    }

    private static final class TooManyRequests extends Exception { }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        try {
            int code = c.getResponseCode();
            if (code == 429) throw new TooManyRequests();
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                byte[] body = out.toByteArray();
                // Wikimedia sometimes answers rate limits with a plain-text 200.
                if (body.length < 400 && new String(body, StandardCharsets.UTF_8).contains("too many requests"))
                    throw new TooManyRequests();
                return body;
            }
        } finally {
            c.disconnect();
        }
    }

    private static List<String> toList(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    private static String readFile(File f) throws Exception {
        try (InputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeFile(File f, String s) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(s.getBytes(StandardCharsets.UTF_8)); }
    }

    private static String sha1(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format("%02x", x));
        return b.toString();
    }
}
