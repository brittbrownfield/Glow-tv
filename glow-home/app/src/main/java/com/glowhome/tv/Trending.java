package com.glowhome.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Data for the Trending Now page (SPEC.md §6).
 *  - Trending lists: TMDB trending/tv/week and trending/movie/week.
 *  - Where it streams: TMDB watch providers (US), keeping only streamers installed on the TV.
 *  - Details: content rating, seasons/runtime, genres, overview, cast, poster, TMDB rating.
 *  - Scores: OMDb (Rotten Tomatoes critics + IMDb user rating) by IMDb id, if an OMDb key is set.
 * Results are cached on the TV and refreshed every few hours so the page opens instantly.
 * API keys are stored only on the TV (sent once from the Mac), never in the code.
 */
final class Trending {

    // ---------------------------------------------------------------- streamers (SPEC §5)

    static final class Streamer {
        final String id, label, badge, pkg;
        final int color, badgeBg, badgeFg;
        final int[] tmdbProviders;
        Streamer(String id, String label, String badge, String pkg, int color, int badgeBg, int badgeFg, int... providers) {
            this.id = id; this.label = label; this.badge = badge; this.pkg = pkg; this.color = color;
            this.badgeBg = badgeBg; this.badgeFg = badgeFg; this.tmdbProviders = providers;
        }
    }

    /** The streamers from SPEC.md, with their glow colors. Add more here (e.g. Hulu, Max) if wanted. */
    static final Streamer[] STREAMERS = {
            new Streamer("netflix", "Netflix", "N", "com.netflix.ninja", 0xFFFF1F2D, 0xFF000000, 0xFFE50914, 8, 1796),
            new Streamer("disney", "Disney+", "D+", "com.disney.disneyplus", 0xFF3F8BFF, 0xFF0B1E4D, 0xFFFFFFFF, 337),
            new Streamer("prime", "Prime Video", "prime", "com.amazon.amazonvideo.livingroom", 0xFF22B5F0, 0xFF0F79AF, 0xFFFFFFFF, 9, 119, 2100),
            new Streamer("apple", "Apple TV", "tv", "com.apple.atve.androidtv.appletv", 0xFFC9D3E6, 0xFF000000, 0xFFFFFFFF, 350),
            new Streamer("plex", "Plex", "plex", "com.plexapp.android", 0xFFE5A00D, 0xFF1F1F1F, 0xFFE5A00D, 538),
            // Added: the other streaming apps installed on this TV (TMDB provider ids incl. plan variants).
            new Streamer("paramount", "Paramount+", "P+", "com.cbs.ott", 0xFF2D7BFF, 0xFF0064FF, 0xFFFFFFFF, 531, 2303, 2616),
            new Streamer("peacock", "Peacock", "peacock", "com.peacocktv.peacockandroid", 0xFF8A6BFF, 0xFF000000, 0xFFFFFFFF, 386, 387),
            new Streamer("hulu", "Hulu", "hulu", "com.hulu.livingroomplus", 0xFF1CE783, 0xFF1CE783, 0xFF0B0C0F, 15),
    };

    static Streamer streamerFor(String pkg) {
        for (Streamer s : STREAMERS) if (s.pkg.equals(pkg)) return s;
        return null;
    }

    static Streamer streamerById(String id) {
        for (Streamer s : STREAMERS) if (s.id.equals(id)) return s;
        return STREAMERS[0];
    }

    // ---------------------------------------------------------------- data model

    static final class Title {
        boolean movie;
        int tmdbId;
        String name = "", overview = "", year = "", rating = "", length = "", posterPath = "", imdbId = "";
        double tmdbScore;
        String rt = "", audience = "";       // e.g. "94%"; empty = hide chip
        List<String> genres = new ArrayList<>();
        List<String> cast = new ArrayList<>();
        Streamer streamer;
        transient Bitmap poster;
    }

    interface Listener { void onReady(List<Title> shows, List<Title> movies); }

    private static final String TAG = "GlowTrending";
    private static final long MAX_AGE_MS = 6 * 3600 * 1000L;   // refresh every 6 hours
    private static final int PER_TAB = 50;

    private final Context ctx;
    private final SharedPreferences sp;
    private final File dir;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile List<Title> shows = new ArrayList<>(), movies = new ArrayList<>(), kids = new ArrayList<>();
    private volatile boolean loading;

    Trending(Context c) {
        ctx = c.getApplicationContext();
        sp = ctx.getSharedPreferences("glowhome", Context.MODE_PRIVATE);
        dir = new File(ctx.getCacheDir(), "trending");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        loadCache();
    }

    void setKeys(String tmdb, String omdb) {
        SharedPreferences.Editor e = sp.edit();
        if (tmdb != null) e.putString("tmdb_key", tmdb.trim());
        if (omdb != null) e.putString("omdb_key", omdb.trim());
        e.apply();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, "trending.json").delete();      // refetch with the new key(s)
    }

    boolean hasKey() { return !sp.getString("tmdb_key", "").isEmpty(); }

    List<Title> shows() { return shows; }
    List<Title> movies() { return movies; }
    List<Title> kids() { return kids; }

    /** Refreshes in the background if the cache is old (or missing). Calls back when there's data. */
    void refreshIfStale(Listener l) {
        long at = sp.getLong("trending_at", 0);
        // Also refetch straight away when the set of streamers changes (e.g. after adding one).
        String sig = streamerSignature();
        boolean fresh = System.currentTimeMillis() - at < MAX_AGE_MS && !shows.isEmpty() && !kids.isEmpty()
                && sig.equals(sp.getString("trending_sig", ""));
        if (fresh || loading || !hasKey()) { if (!shows.isEmpty() && l != null) l.onReady(shows, movies); return; }
        loading = true;
        io.execute(() -> {
            try {
                List<Title> s = fetchTab(false), m = fetchTab(true), k = fetchKids();
                if (!s.isEmpty() || !m.isEmpty()) {
                    shows = s; movies = m; if (!k.isEmpty()) kids = k;
                    saveCache();
                    sp.edit().putLong("trending_at", System.currentTimeMillis()).putString("trending_sig", sig).apply();
                    logMix("shows", s); logMix("movies", m); logMix("kids", k);
                }
                Log.i(TAG, "trending refreshed: " + s.size() + " shows, " + m.size() + " movies, " + k.size() + " kids");
            } catch (Throwable t) {
                Log.w(TAG, "trending refresh failed: " + t);
            } finally {
                loading = false;
                main.post(() -> { if (l != null) l.onReady(shows, movies); });
            }
        });
    }

    /** Frees a poster that's far from the focused card (it stays cached on disk). */
    void releasePoster(Title t) { t.poster = null; }

    /** Loads (from disk cache, or downloads) a title's poster on the background thread. */
    void loadPoster(Title t, Runnable done) {
        if (t.poster != null) { done.run(); return; }
        io.execute(() -> {
            try {
                if (t.posterPath.isEmpty()) return;
                File f = new File(dir, "poster_" + sha1(t.posterPath) + ".jpg");
                if (!f.exists()) {
                    byte[] data = get("https://image.tmdb.org/t/p/w500" + t.posterPath);
                    try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
                }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                t.poster = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            } catch (Throwable e) {
                Log.w(TAG, "poster failed: " + e);
            } finally {
                main.post(done);
            }
        });
    }

    // ---------------------------------------------------------------- fetching

    private List<Title> fetchTab(boolean movie) throws Exception {
        String kind = movie ? "movie" : "tv";
        // Which streamers are actually installed?
        PackageManager pm = ctx.getPackageManager();
        List<Streamer> installed = new ArrayList<>();
        for (Streamer s : STREAMERS) {
            try { pm.getPackageInfo(s.pkg, 0); if (pm.getApplicationInfo(s.pkg, 0).enabled) installed.add(s); }
            catch (Exception ignored) { }
        }

        // Group trending titles by streamer, in trending order.
        Map<String, List<Title>> byStreamer = new LinkedHashMap<>();
        for (Streamer s : installed) byStreamer.put(s.id, new ArrayList<>());
        int found = 0;
        for (int page = 1; page <= 10 && found < PER_TAB * 2; page++) {
            JSONArray res = tmdb("/trending/" + kind + "/week", "page=" + page).optJSONArray("results");
            if (res == null) break;
            for (int i = 0; i < res.length(); i++) {
                JSONObject r = res.getJSONObject(i);
                Streamer s = providerFor(kind, r.getInt("id"), installed);
                if (s == null) continue;
                Title t = new Title();
                t.movie = movie;
                t.tmdbId = r.getInt("id");
                t.streamer = s;
                byStreamer.get(s.id).add(t);
                found++;
            }
        }

        // Mix so the list alternates between streamers (SPEC §6).
        List<Title> mixed = new ArrayList<>();
        boolean added = true;
        for (int round = 0; added && mixed.size() < PER_TAB; round++) {
            added = false;
            for (List<Title> l : byStreamer.values()) {
                if (round < l.size() && mixed.size() < PER_TAB) { mixed.add(l.get(round)); added = true; }
            }
        }

        // Details (+ scores).
        for (Title t : mixed) {
            try { fillDetails(t); } catch (Throwable e) { Log.w(TAG, "details failed for " + t.tmdbId + ": " + e); }
        }
        return mixed;
    }

    /**
     * Kids tab: a mix of popular kids shows (TMDB "Kids" genre) and family movies rated G/PG,
     * only ones on the installed streamers, alternating show / movie.
     */
    private List<Title> fetchKids() throws Exception {
        PackageManager pm = ctx.getPackageManager();
        List<Streamer> installed = new ArrayList<>();
        StringBuilder ids = new StringBuilder();
        for (Streamer s : STREAMERS) {
            try {
                if (!pm.getApplicationInfo(s.pkg, 0).enabled) continue;
                installed.add(s);
                for (int p : s.tmdbProviders) ids.append(ids.length() > 0 ? "|" : "").append(p);
            } catch (Exception ignored) { }
        }
        if (installed.isEmpty()) return new ArrayList<>();
        String common = "watch_region=US&with_watch_monetization_types=" + Uri.encode("flatrate|free|ads")
                + "&with_watch_providers=" + Uri.encode(ids.toString()) + "&sort_by=popularity.desc";
        List<Title> tv = kidsList(false, "with_genres=10762&" + common, installed);
        List<Title> film = kidsList(true, "with_genres=10751&certification_country=US&certification.lte=PG&" + common, installed);
        List<Title> mixed = new ArrayList<>();
        for (int i = 0; mixed.size() < PER_TAB && (i < tv.size() || i < film.size()); i++) {
            if (i < tv.size()) mixed.add(tv.get(i));
            if (i < film.size() && mixed.size() < PER_TAB) mixed.add(film.get(i));
        }
        for (Title t : mixed) {
            try { fillDetails(t); } catch (Throwable e) { Log.w(TAG, "kids details failed for " + t.tmdbId + ": " + e); }
        }
        return mixed;
    }

    private List<Title> kidsList(boolean movie, String query, List<Streamer> installed) throws Exception {
        String kind = movie ? "movie" : "tv";
        List<Title> out = new ArrayList<>();
        for (int page = 1; page <= 3 && out.size() < PER_TAB / 2 + 2; page++) {
            JSONArray res = tmdb("/discover/" + kind, query + "&page=" + page).optJSONArray("results");
            if (res == null) break;
            for (int i = 0; i < res.length() && out.size() < PER_TAB / 2 + 2; i++) {
                int id = res.getJSONObject(i).getInt("id");
                Streamer s = providerFor(kind, id, installed);
                if (s == null) continue;
                Title t = new Title();
                t.movie = movie;
                t.tmdbId = id;
                t.streamer = s;
                out.add(t);
            }
        }
        return out;
    }

    /** First installed streamer that has this title on subscription (or free, for Plex) in the US. */
    private Streamer providerFor(String kind, int id, List<Streamer> installed) {
        try {
            JSONObject us = tmdb("/" + kind + "/" + id + "/watch/providers", "").optJSONObject("results");
            us = us == null ? null : us.optJSONObject("US");
            if (us == null) return null;
            List<Integer> ids = new ArrayList<>();
            for (String type : new String[]{"flatrate", "free", "ads"}) {
                JSONArray a = us.optJSONArray(type);
                if (a != null) for (int i = 0; i < a.length(); i++) ids.add(a.getJSONObject(i).optInt("provider_id"));
            }
            for (Streamer s : installed) for (int p : s.tmdbProviders) if (ids.contains(p)) return s;
        } catch (Throwable ignored) { }
        return null;
    }

    private void fillDetails(Title t) throws Exception {
        String kind = t.movie ? "movie" : "tv";
        String extra = t.movie ? "credits,release_dates,external_ids" : "aggregate_credits,content_ratings,external_ids";
        JSONObject d = tmdb("/" + kind + "/" + t.tmdbId, "append_to_response=" + extra);
        t.name = d.optString(t.movie ? "title" : "name", "");
        t.overview = d.optString("overview", "");
        t.posterPath = d.optString("poster_path", "");
        t.tmdbScore = d.optDouble("vote_average", 0);
        String date = d.optString(t.movie ? "release_date" : "first_air_date", "");
        t.year = date.length() >= 4 ? date.substring(0, 4) : "";
        JSONArray g = d.optJSONArray("genres");
        if (g != null) for (int i = 0; i < g.length() && t.genres.size() < 3; i++) t.genres.add(g.getJSONObject(i).optString("name"));

        if (t.movie) {
            int mins = d.optInt("runtime", 0);
            t.length = mins > 0 ? (mins / 60 > 0 ? (mins / 60) + "h " : "") + (mins % 60) + "m" : "";
            JSONArray rd = d.optJSONObject("release_dates") == null ? null : d.getJSONObject("release_dates").optJSONArray("results");
            if (rd != null) for (int i = 0; i < rd.length(); i++) {
                JSONObject c = rd.getJSONObject(i);
                if (!"US".equals(c.optString("iso_3166_1"))) continue;
                JSONArray rel = c.optJSONArray("release_dates");
                if (rel != null) for (int k = 0; k < rel.length() && t.rating.isEmpty(); k++) t.rating = rel.getJSONObject(k).optString("certification", "");
            }
            JSONArray cast = d.optJSONObject("credits") == null ? null : d.getJSONObject("credits").optJSONArray("cast");
            if (cast != null) for (int i = 0; i < cast.length() && t.cast.size() < 3; i++) t.cast.add(cast.getJSONObject(i).optString("name"));
        } else {
            int seasons = d.optInt("number_of_seasons", 0);
            t.length = seasons > 0 ? seasons + (seasons == 1 ? " season" : " seasons") : "";
            JSONArray cr = d.optJSONObject("content_ratings") == null ? null : d.getJSONObject("content_ratings").optJSONArray("results");
            if (cr != null) for (int i = 0; i < cr.length(); i++) {
                JSONObject c = cr.getJSONObject(i);
                if ("US".equals(c.optString("iso_3166_1"))) t.rating = c.optString("rating", "");
            }
            JSONArray cast = d.optJSONObject("aggregate_credits") == null ? null : d.getJSONObject("aggregate_credits").optJSONArray("cast");
            if (cast != null) for (int i = 0; i < cast.length() && t.cast.size() < 3; i++) t.cast.add(cast.getJSONObject(i).optString("name"));
        }
        JSONObject ext = d.optJSONObject("external_ids");
        t.imdbId = ext == null ? "" : ext.optString("imdb_id", "");
        if (t.imdbId == null || "null".equals(t.imdbId)) t.imdbId = "";
        fillScores(t);
    }

    /** OMDb: Rotten Tomatoes critics % and IMDb user rating (shown as the audience score). */
    private void fillScores(Title t) {
        String key = sp.getString("omdb_key", "");
        if (key.isEmpty() || t.imdbId.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(new String(get("https://www.omdbapi.com/?i=" + Uri.encode(t.imdbId)
                    + "&apikey=" + Uri.encode(key)), StandardCharsets.UTF_8));
            JSONArray ratings = o.optJSONArray("Ratings");
            if (ratings != null) for (int i = 0; i < ratings.length(); i++) {
                JSONObject r = ratings.getJSONObject(i);
                if ("Rotten Tomatoes".equals(r.optString("Source"))) t.rt = r.optString("Value", "");
            }
            String imdb = o.optString("imdbRating", "N/A");
            if (!"N/A".equals(imdb)) t.audience = Math.round(Double.parseDouble(imdb) * 10) + "%";
        } catch (Throwable e) {
            Log.w(TAG, "omdb failed: " + e);
        }
    }

    private JSONObject tmdb(String path, String query) throws Exception {
        String url = "https://api.themoviedb.org/3" + path + "?language=en-US&api_key="
                + Uri.encode(sp.getString("tmdb_key", "")) + (query.isEmpty() ? "" : "&" + query);
        return new JSONObject(new String(get(url), StandardCharsets.UTF_8));
    }

    private static String streamerSignature() {
        StringBuilder b = new StringBuilder();
        for (Streamer s : STREAMERS) b.append(s.id).append(',');
        return b.toString();
    }

    private static void logMix(String what, List<Title> l) {
        Map<String, Integer> n = new LinkedHashMap<>();
        for (Title t : l) if (t.streamer != null) n.put(t.streamer.label, n.containsKey(t.streamer.label) ? n.get(t.streamer.label) + 1 : 1);
        Log.i(TAG, what + " by app: " + n);
    }

    // ---------------------------------------------------------------- cache

    private void saveCache() {
        try {
            JSONObject root = new JSONObject().put("shows", toJson(shows)).put("movies", toJson(movies)).put("kids", toJson(kids));
            try (FileOutputStream out = new FileOutputStream(new File(dir, "trending.json"))) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable e) { Log.w(TAG, "cache save failed: " + e); }
    }

    private void loadCache() {
        File f = new File(dir, "trending.json");
        if (!f.exists()) return;
        try (InputStream in = new FileInputStream(f)) {
            JSONObject root = new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
            shows = fromJson(root.optJSONArray("shows"));
            movies = fromJson(root.optJSONArray("movies"));
            kids = fromJson(root.optJSONArray("kids"));
        } catch (Throwable e) { Log.w(TAG, "cache load failed: " + e); }
    }

    private static JSONArray toJson(List<Title> list) throws Exception {
        JSONArray a = new JSONArray();
        for (Title t : list) {
            a.put(new JSONObject().put("movie", t.movie).put("id", t.tmdbId).put("name", t.name)
                    .put("overview", t.overview).put("year", t.year).put("rating", t.rating).put("length", t.length)
                    .put("poster", t.posterPath).put("imdb", t.imdbId).put("score", t.tmdbScore)
                    .put("rt", t.rt).put("aud", t.audience).put("genres", new JSONArray(t.genres))
                    .put("cast", new JSONArray(t.cast)).put("streamer", t.streamer.id));
        }
        return a;
    }

    private static List<Title> fromJson(JSONArray a) {
        List<Title> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Title t = new Title();
            t.movie = o.optBoolean("movie");
            t.tmdbId = o.optInt("id");
            t.name = o.optString("name");
            t.overview = o.optString("overview");
            t.year = o.optString("year");
            t.rating = o.optString("rating");
            t.length = o.optString("length");
            t.posterPath = o.optString("poster");
            t.imdbId = o.optString("imdb");
            t.tmdbScore = o.optDouble("score");
            t.rt = o.optString("rt");
            t.audience = o.optString("aud");
            JSONArray g = o.optJSONArray("genres"), c = o.optJSONArray("cast");
            if (g != null) for (int k = 0; k < g.length(); k++) t.genres.add(g.optString(k));
            if (c != null) for (int k = 0; k < c.length(); k++) t.cast.add(c.optString(k));
            t.streamer = streamerById(o.optString("streamer"));
            out.add(t);
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "GlowHome/1.0");
        try (InputStream in = c.getInputStream()) { return readAll(in); }
        finally { c.disconnect(); }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String sha1(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format(Locale.US, "%02x", x));
        return b.toString();
    }

}
