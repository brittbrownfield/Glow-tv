package com.glowhome.tv;

import android.content.Context;
import android.content.SharedPreferences;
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
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Current conditions, a 3-day forecast and today's sunrise/sunset from Open-Meteo
 * (free, no account needed). The location is set once from the Mac and stored on the TV;
 * only those coordinates are sent to Open-Meteo. Refreshes every 30 minutes.
 */
final class Weather {

    interface Listener { void onWeather(String icon, String temp, int code, boolean day); }

    /** One day of the forecast. */
    static final class Day {
        String name, icon, condition;
        int high, low, rainChance;
    }

    private static final long REFRESH_MS = 30 * 60 * 1000;
    private static final String PREFS = "glowhome";
    private static final String TAG = "GlowWeather";

    // ---- night mode (shared so the photos and dimming can ask "is it night?") ----
    private static volatile long sunriseMs, sunsetMs;   // today's, from the forecast
    /** Preview from the Mac: TRUE/FALSE forces night/day, null follows the sun. */
    static volatile Boolean forceNight;

    /** Night mode from Glow Settings: "auto" (follows sunset), "on" or "off". */
    static void loadNightPref(android.content.Context c) {
        String m = c.getSharedPreferences("glowhome", android.content.Context.MODE_PRIVATE).getString("night_mode", "auto");
        forceNight = "on".equals(m) ? Boolean.TRUE : "off".equals(m) ? Boolean.FALSE : null;
    }

    /** True between sunset and sunrise in the weather location (falls back to 7pm–6am). */
    static boolean isNight() {
        if (forceNight != null) return forceNight;
        long now = System.currentTimeMillis();
        if (sunriseMs > 0 && sunsetMs > 0 && sameDay(sunriseMs, now)) return now < sunriseMs || now > sunsetMs;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 19 || h < 6;
    }

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a); y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    private final SharedPreferences sp;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private boolean running;
    private String lastIcon, lastTemp; private int lastCode = -1; private boolean lastDay = true;
    private long lastFetch;

    // Latest details for the forecast panel.
    private volatile String nowCondition = "", nowFeels = "", sunTimes = "";
    private volatile List<Day> days = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            fetch();
            main.postDelayed(this, REFRESH_MS);
        }
    };

    Weather(Context c) {
        sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Saves the location (called when the Mac sends it). */
    void setPlace(double lat, double lon, String label) {
        sp.edit().putString("wx_lat", String.valueOf(lat)).putString("wx_lon", String.valueOf(lon))
                .putString("wx_label", label == null ? "" : label).apply();
        lastFetch = 0;
        if (running) { main.removeCallbacks(tick); main.post(tick); }
    }

    boolean hasPlace() { return sp.contains("wx_lat") && sp.contains("wx_lon"); }

    String place() { return sp.getString("wx_label", ""); }
    String nowTemp() { return lastTemp == null ? "" : lastTemp; }
    String nowIcon() { return lastIcon == null ? "" : lastIcon; }
    String nowCondition() { return nowCondition; }
    String nowFeels() { return nowFeels; }
    String sunTimes() { return sunTimes; }
    List<Day> days() { return days; }

    void start(Listener l) {
        listener = l;
        if (lastTemp != null) l.onWeather(lastIcon, lastTemp, lastCode, lastDay);
        if (running) return;
        running = true;
        long wait = Math.max(0, REFRESH_MS - (System.currentTimeMillis() - lastFetch));
        main.postDelayed(tick, lastFetch == 0 ? 0 : wait);
    }

    void stop() {
        running = false;
        main.removeCallbacks(tick);
    }

    private void fetch() {
        if (!hasPlace()) return;
        String lat = sp.getString("wx_lat", ""), lon = sp.getString("wx_lon", "");
        io.execute(() -> {
            try {
                String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                        + "&current=temperature_2m,apparent_temperature,weather_code,is_day"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset"
                        + "&forecast_days=4&temperature_unit=fahrenheit&timezone=auto";
                JSONObject root = new JSONObject(new String(get(url), StandardCharsets.UTF_8));
                JSONObject cur = root.getJSONObject("current");
                int temp = (int) Math.round(cur.getDouble("temperature_2m"));
                int feels = (int) Math.round(cur.optDouble("apparent_temperature", temp));
                int code = cur.getInt("weather_code");
                boolean day = cur.optInt("is_day", 1) == 1;
                String icon = icon(code, day);
                String t = String.format(Locale.US, "%d°", temp);

                // Daily forecast + sunrise/sunset.
                JSONObject d = root.getJSONObject("daily");
                JSONArray dates = d.getJSONArray("time"), codes = d.getJSONArray("weather_code"),
                        hi = d.getJSONArray("temperature_2m_max"), lo = d.getJSONArray("temperature_2m_min"),
                        rain = d.optJSONArray("precipitation_probability_max"),
                        rise = d.getJSONArray("sunrise"), set = d.getJSONArray("sunset");
                SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
                SimpleDateFormat dayOnly = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                SimpleDateFormat dow = new SimpleDateFormat("EEEE", Locale.US);
                SimpleDateFormat clock = new SimpleDateFormat("h:mm a", Locale.US);
                List<Day> list = new ArrayList<>();
                for (int i = 0; i < dates.length() && list.size() < 4; i++) {
                    Day x = new Day();
                    Date date = dayOnly.parse(dates.getString(i));
                    x.name = i == 0 ? "Today" : i == 1 ? "Tomorrow" : dow.format(date);
                    int dc = codes.getInt(i);
                    x.icon = icon(dc, true);
                    x.condition = condition(dc);
                    x.high = (int) Math.round(hi.getDouble(i));
                    x.low = (int) Math.round(lo.getDouble(i));
                    x.rainChance = rain == null ? 0 : rain.optInt(i, 0);
                    list.add(x);
                }
                Date sr = iso.parse(rise.getString(0)), ss = iso.parse(set.getString(0));
                sunriseMs = sr.getTime();
                sunsetMs = ss.getTime();
                sunTimes = "Sunrise " + clock.format(sr) + "  ·  Sunset " + clock.format(ss);
                nowCondition = condition(code);
                nowFeels = String.format(Locale.US, "Feels like %d°", feels);
                days = list;

                lastFetch = System.currentTimeMillis();
                main.post(() -> {
                    lastIcon = icon;
                    lastTemp = t; lastCode = code; lastDay = day;
                    if (listener != null) listener.onWeather(icon, t, code, day);
                });
            } catch (Throwable e) {
                Log.w(TAG, "weather failed: " + e);
            }
        });
    }

    /** WMO weather codes → a simple icon. */
    static String icon(int code, boolean day) {
        if (code == 0) return day ? "☀️" : "🌙";
        if (code <= 2) return day ? "🌤️" : "☁️";
        if (code == 3) return "☁️";
        if (code == 45 || code == 48) return "🌫️";
        if (code >= 51 && code <= 67) return "🌧️";
        if (code >= 71 && code <= 77) return "🌨️";
        if (code >= 80 && code <= 82) return "🌦️";
        if (code == 85 || code == 86) return "🌨️";
        if (code >= 95) return "⛈️";
        return "🌡️";
    }

    /** WMO weather codes → a short description. */
    static String condition(int code) {
        if (code == 0) return "Clear";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return "Rain";
        if (code >= 71 && code <= 77) return "Snow";
        if (code >= 80 && code <= 82) return "Showers";
        if (code == 85 || code == 86) return "Snow showers";
        if (code >= 95) return "Thunderstorms";
        return "";
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", "GlowHome/1.0");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
