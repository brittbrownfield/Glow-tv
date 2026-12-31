package com.glowhome.tv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Football scores for your teams, from ESPN's free public scoreboard feeds (no key).
 * Polls every 30 s while one of your games is live (or about to start), every 15 min otherwise.
 * Only games for your teams are kept: today's/tonight's games, live games, and results from
 * roughly the last day.
 */
final class Sports {

    /** Your teams. ESPN team ids: Cowboys 6, Chiefs 12 (NFL), Texas Longhorns 251 (college). */
    static final class Team {
        final String league, id, name; final int color;
        Team(String league, String id, String name, int color) { this.league = league; this.id = id; this.name = name; this.color = color; }
    }

    static final List<Team> TEAMS = new ArrayList<>();
    static {
        TEAMS.add(new Team("nfl", "6", "Cowboys", 0xFF2F6FE0));
        TEAMS.add(new Team("nfl", "12", "Chiefs", 0xFFE31837));
        TEAMS.add(new Team("college-football", "251", "Longhorns", 0xFFBF5700));
    }

    /** Preview from the Mac: extra team ids (e.g. "nfl:19") treated as yours until restart. */
    static final List<Team> previewTeams = new ArrayList<>();

    static final class Game {
        String eventId, state = "pre";       // pre / in / post
        String detail = "", broadcast = "", down = "";
        long start;
        Team team;                            // your team in this game
        String usName = "", usAbbr = "", themName = "", themAbbr = "", usLogo = "", themLogo = "", themId = "";
        int usScore, themScore;
        boolean home, usHasBall, themHasBall, usWon;
        long lastScoredAt;                    // when the score last changed (for "jump to it")
    }

    interface Listener { void onScores(List<Game> games); }

    private static final String TAG = "GlowSports";
    private static final long LIVE_MS = 30_000, IDLE_MS = 15 * 60_000;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> lastTotals = new HashMap<>();
    private final Map<String, Long> scoredAt = new HashMap<>();
    private final Map<String, Bitmap> logos = new HashMap<>();
    private Listener listener;
    private boolean running;
    private List<Game> games = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            io.execute(() -> {
                List<Game> g = fetch();
                main.post(() -> {
                    games = g;
                    if (listener != null) listener.onScores(g);
                    if (running) main.postDelayed(tick, needsFastPolling(g) ? LIVE_MS : IDLE_MS);
                });
            });
        }
    };

    void start(Listener l) {
        listener = l;
        if (!games.isEmpty()) l.onScores(games);
        if (running) return;
        running = true;
        main.removeCallbacks(tick);
        main.post(tick);
    }

    void stop() {
        running = false;
        main.removeCallbacks(tick);
    }

    void refreshNow() { main.removeCallbacks(tick); if (running) main.post(tick); }

    List<Game> games() { return games; }

    /** Team logo (downloaded once, then cached in memory). Calls back on the main thread. */
    void logo(String url, java.util.function.Consumer<Bitmap> done) {
        if (url == null || url.isEmpty()) return;
        Bitmap b = logos.get(url);
        if (b != null) { done.accept(b); return; }
        io.execute(() -> {
            try {
                byte[] data = get(url);
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bmp != null) {
                    Bitmap small = Bitmap.createScaledBitmap(bmp, 96, 96, true);
                    main.post(() -> { logos.put(url, small); done.accept(small); });
                }
            } catch (Throwable e) { Log.w(TAG, "logo failed: " + e); }
        });
    }

    private static boolean needsFastPolling(List<Game> g) {
        long now = System.currentTimeMillis();
        for (Game x : g) {
            if ("in".equals(x.state)) return true;
            if ("pre".equals(x.state) && x.start - now < 10 * 60_000) return true;   // about to kick off
        }
        return false;
    }

    // ---------------------------------------------------------------- fetching

    private List<Game> fetch() {
        List<Team> teams = new ArrayList<>(TEAMS);
        teams.addAll(previewTeams);
        Map<String, List<Team>> byLeague = new HashMap<>();
        for (Team t : teams) {
            List<Team> l = byLeague.get(t.league);
            if (l == null) byLeague.put(t.league, l = new ArrayList<>());
            l.add(t);
        }
        List<Game> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Map.Entry<String, List<Team>> e : byLeague.entrySet()) {
            String url = "https://site.api.espn.com/apis/site/v2/sports/football/" + e.getKey() + "/scoreboard"
                    + ("college-football".equals(e.getKey()) ? "?groups=80&limit=300" : "");
            try {
                JSONArray events = new JSONObject(new String(get(url), StandardCharsets.UTF_8)).optJSONArray("events");
                if (events == null) continue;
                for (int i = 0; i < events.length(); i++) {
                    Game g = parse(events.getJSONObject(i), e.getValue());
                    if (g == null) continue;
                    boolean keep = "in".equals(g.state)
                            || ("pre".equals(g.state) && g.start - now < 20 * 3600_000L && g.start - now > -3 * 3600_000L)
                            || ("post".equals(g.state) && now - g.start < 30 * 3600_000L);
                    if (keep) out.add(g);
                }
            } catch (Throwable t) {
                Log.w(TAG, e.getKey() + " scoreboard failed: " + t);
            }
        }
        // Live first (most recent score first), then upcoming by kickoff, then finals.
        Collections.sort(out, (a, b) -> {
            int ra = rank(a), rb = rank(b);
            if (ra != rb) return Integer.compare(ra, rb);
            if (ra == 0) return Long.compare(b.lastScoredAt, a.lastScoredAt);
            return ra == 1 ? Long.compare(a.start, b.start) : Long.compare(b.start, a.start);
        });
        Log.i(TAG, "your games: " + out.size() + (out.isEmpty() ? "" : " (first: " + out.get(0).usAbbr + " " + out.get(0).state + ")"));
        return out;
    }

    private static int rank(Game g) { return "in".equals(g.state) ? 0 : "pre".equals(g.state) ? 1 : 2; }

    private Game parse(JSONObject ev, List<Team> teams) throws Exception {
        JSONObject comp = ev.getJSONArray("competitions").getJSONObject(0);
        JSONArray cs = comp.getJSONArray("competitors");
        JSONObject us = null, them = null;
        Team team = null;
        for (int k = 0; k < cs.length() && team == null; k++) {
            String id = cs.getJSONObject(k).getJSONObject("team").optString("id");
            for (Team t : teams) if (t.id.equals(id)) { team = t; us = cs.getJSONObject(k); them = cs.getJSONObject(1 - k); }
        }
        if (team == null || them == null) return null;

        Game g = new Game();
        g.eventId = ev.optString("id");
        g.team = team;
        JSONObject type = ev.getJSONObject("status").getJSONObject("type");
        g.state = type.optString("state", "pre");
        g.detail = prettyDetail(type.optString("shortDetail", ""), g.state);
        g.start = parseDate(ev.optString("date"));
        JSONObject ut = us.getJSONObject("team"), tt = them.getJSONObject("team");
        g.usName = "Preview".equals(team.name) ? ut.optString("shortDisplayName", team.name) : team.name;
        g.usAbbr = ut.optString("abbreviation");
        g.themName = tt.optString("shortDisplayName", tt.optString("name"));
        g.themAbbr = tt.optString("abbreviation");
        g.themId = tt.optString("id");
        g.usLogo = ut.optString("logo");
        g.themLogo = tt.optString("logo");
        g.usScore = us.optInt("score", 0);
        g.themScore = them.optInt("score", 0);
        g.home = "home".equals(us.optString("homeAway"));
        g.usWon = us.optBoolean("winner", false);
        JSONArray br = comp.optJSONArray("broadcasts");
        if (br != null && br.length() > 0) {
            JSONArray names = br.getJSONObject(0).optJSONArray("names");
            if (names != null && names.length() > 0) g.broadcast = names.optString(0);
        }
        JSONObject sit = comp.optJSONObject("situation");
        if (sit != null) {
            String poss = sit.optString("possession", "");
            g.usHasBall = poss.equals(ut.optString("id"));
            g.themHasBall = poss.equals(tt.optString("id"));
            g.down = sit.optString("downDistanceText", "");
        }
        // Remember when the score last changed, so a fresh score jumps to the front.
        int total = g.usScore + g.themScore;
        Integer prev = lastTotals.get(g.eventId);
        if (prev != null && prev != total) scoredAt.put(g.eventId, System.currentTimeMillis());
        lastTotals.put(g.eventId, total);
        Long s = scoredAt.get(g.eventId);
        g.lastScoredAt = s == null ? 0 : s;
        return g;
    }

    /** "0:57 - 4th" → "Q4 · 0:57"; "Halftime" stays; finals become "Final". */
    private static String prettyDetail(String d, String state) {
        if ("post".equals(state)) return d.toLowerCase(Locale.US).contains("ot") ? "Final · OT" : "Final";
        if (!"in".equals(state)) return d;
        String[] p = d.split(" - ");
        if (p.length == 2) {
            String q = p[1].trim().toLowerCase(Locale.US);
            String quarter = q.startsWith("1") ? "Q1" : q.startsWith("2") ? "Q2" : q.startsWith("3") ? "Q3" : q.startsWith("4") ? "Q4" : q.toUpperCase(Locale.US);
            return quarter + " · " + p[0].trim();
        }
        return d;
    }

    private static long parseDate(String iso) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(iso.length() > 17 ? "yyyy-MM-dd'T'HH:mm:ss'Z'" : "yyyy-MM-dd'T'HH:mm'Z'", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = f.parse(iso);
            return d == null ? 0 : d.getTime();
        } catch (Exception e) { return 0; }
    }

    /** "Today 3:25 PM", "Tonight 7:20 PM", "Sat 2:30 PM". */
    static String when(long start) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(start);
        String time = new SimpleDateFormat("h:mm a", Locale.US).format(new Date(start));
        boolean sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR);
        if (sameDay) return (c.get(Calendar.HOUR_OF_DAY) >= 17 ? "Tonight " : "Today ") + time;
        return new SimpleDateFormat("EEE", Locale.US).format(new Date(start)) + " " + time;
    }

    // ---------------------------------------------------------------- live game stats (drop-down)

    static final class Stats {
        final List<String[]> rows = new ArrayList<>();     // {label, us, them}
        final List<String[]> leaders = new ArrayList<>();  // {Passing, "D. Prescott", "18/25, 212 YDS, 2 TD"}
        String lastPlay = "", drive = "";
        int usWinPct = -1;                                  // -1 = not available (most college games)
        int themColor = 0xFF9AA0A6;
    }

    /** Box score, leaders, current drive and win probability for one game. Calls back on the main thread. */
    void stats(Game g, java.util.function.Consumer<Stats> done) {
        io.execute(() -> {
            Stats s = new Stats();
            try {
                JSONObject j = new JSONObject(new String(get("https://site.api.espn.com/apis/site/v2/sports/football/"
                        + g.team.league + "/summary?event=" + g.eventId), StandardCharsets.UTF_8));
                // Their team colour (lightened if it's too dark to see on frosted glass).
                JSONArray hc = j.optJSONObject("header").optJSONArray("competitions").optJSONObject(0).optJSONArray("competitors");
                for (int k = 0; hc != null && k < hc.length(); k++) {
                    JSONObject t = hc.getJSONObject(k).optJSONObject("team");
                    if (t != null && g.themId.equals(t.optString("id"))) s.themColor = visible(t.optString("color"), t.optString("alternateColor"));
                }
                // Team stats, side by side.
                Map<String, String> us = new HashMap<>(), them = new HashMap<>();
                JSONArray bt = j.optJSONObject("boxscore") == null ? null : j.optJSONObject("boxscore").optJSONArray("teams");
                for (int k = 0; bt != null && k < bt.length(); k++) {
                    JSONObject t = bt.getJSONObject(k);
                    Map<String, String> m = g.team.id.equals(t.optJSONObject("team").optString("id")) ? us : them;
                    JSONArray st = t.optJSONArray("statistics");
                    for (int i = 0; st != null && i < st.length(); i++) {
                        JSONObject x = st.getJSONObject(i);
                        if (!m.containsKey(x.optString("name"))) m.put(x.optString("name"), x.optString("displayValue"));
                    }
                }
                String[][] want = {{"totalYards", "Total yards"}, {"netPassingYards", "Passing"}, {"rushingYards", "Rushing"},
                        {"thirdDownEff", "3rd down"}, {"turnovers", "Turnovers"}, {"possessionTime", "Possession"}};
                for (String[] w : want) if (us.containsKey(w[0]) && them.containsKey(w[0])) s.rows.add(new String[]{w[1], us.get(w[0]), them.get(w[0])});
                // Your team's leaders.
                JSONArray ld = j.optJSONArray("leaders");
                for (int k = 0; ld != null && k < ld.length(); k++) {
                    JSONObject t = ld.getJSONObject(k);
                    if (!g.team.id.equals(t.optJSONObject("team").optString("id"))) continue;
                    JSONArray cats = t.optJSONArray("leaders");
                    for (int i = 0; cats != null && i < cats.length(); i++) {
                        JSONObject cat = cats.getJSONObject(i);
                        String n = cat.optString("name");
                        String label = n.startsWith("passing") ? "Passing" : n.startsWith("rushing") ? "Rushing" : n.startsWith("receiving") ? "Receiving" : null;
                        JSONArray top = cat.optJSONArray("leaders");
                        if (label == null || top == null || top.length() == 0) continue;
                        JSONObject a = top.getJSONObject(0);
                        s.leaders.add(new String[]{label, a.optJSONObject("athlete").optString("shortName"), a.optString("displayValue")});
                    }
                }
                // Current drive and the last play.
                JSONObject drives = j.optJSONObject("drives");
                JSONObject d = drives == null ? null : drives.optJSONObject("current");
                if (d == null && drives != null && drives.optJSONArray("previous") != null && drives.optJSONArray("previous").length() > 0) {
                    JSONArray p = drives.optJSONArray("previous");
                    d = p.getJSONObject(p.length() - 1);
                }
                if (d != null) {
                    String who = d.optJSONObject("team") == null ? "" : d.optJSONObject("team").optString("abbreviation");
                    s.drive = (who.isEmpty() ? "" : who + " drive · ") + d.optString("description");
                    JSONArray plays = d.optJSONArray("plays");
                    if (plays != null && plays.length() > 0) s.lastPlay = plays.getJSONObject(plays.length() - 1).optString("text").replaceAll("^\\(.*?\\)\\s*", "").trim();
                }
                // Win probability (NFL has it, most college games don't).
                JSONArray wp = j.optJSONArray("winprobability");
                if (wp != null && wp.length() > 0) {
                    double home = wp.getJSONObject(wp.length() - 1).optDouble("homeWinPercentage", -1);
                    if (home >= 0) s.usWinPct = (int) Math.round(100 * (g.home ? home : 1 - home));
                }
            } catch (Throwable e) { Log.w(TAG, "stats failed: " + e); }
            main.post(() -> done.accept(s));
        });
    }

    /** Team colour from ESPN hex, or its alternate if the main one is too dark on glass. */
    private static int visible(String hex, String alt) {
        int c = parseHex(hex, 0xFF9AA0A6);
        double lum = (0.299 * ((c >> 16) & 255) + 0.587 * ((c >> 8) & 255) + 0.114 * (c & 255)) / 255;
        if (lum < 0.28) { int a = parseHex(alt, c); double la = (0.299 * ((a >> 16) & 255) + 0.587 * ((a >> 8) & 255) + 0.114 * (a & 255)) / 255; if (la > lum && la < 0.92) c = a; }
        return c;
    }

    private static int parseHex(String hex, int fallback) {
        try { return 0xFF000000 | Integer.parseInt(hex, 16); } catch (Exception e) { return fallback; }
    }


    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "GlowHome/1.0");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally { c.disconnect(); }
    }
}
