package com.glowhome.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * Govee (official Govee Developer Platform API). Step 1 is read-only: list the devices on your
 * Govee account and what each one can be controlled with, so we can see whether the sync box
 * exposes its HDMI input. Nothing is switched or changed here.
 *
 * The API key is stored only on the TV (sent from the Mac with --es govee_key ...), never logged.
 */
final class Govee {
    private static final String TAG = "GlowGovee";
    private static final String BASE = "https://openapi.api.govee.com/router/api/v1";

    private Govee() { }

    static void setKey(Context c, String key) {
        prefs(c).edit().putString("govee_key", key == null ? "" : key.trim()).apply();
    }

    static boolean hasKey(Context c) { return !prefs(c).getString("govee_key", "").isEmpty(); }

    /** Logs each device (model, name) and its controls, e.g. "devices.capabilities.mode / hdmiSource [HDMI 1, HDMI 2…]". */
    static void probe(Context c) {
        String key = prefs(c).getString("govee_key", "");
        if (key.isEmpty()) { Log.i(TAG, "no Govee key yet"); return; }
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(BASE + "/user/devices").openConnection();
                h.setConnectTimeout(8000);
                h.setReadTimeout(15000);
                h.setRequestProperty("Govee-API-Key", key);
                h.setRequestProperty("Content-Type", "application/json");
                int code = h.getResponseCode();
                String body;
                try (InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream()) { body = read(in); }
                if (code >= 400) { Log.w(TAG, "devices request failed: HTTP " + code + " " + body); return; }
                JSONArray devices = new JSONObject(body).optJSONArray("data");
                int n = devices == null ? 0 : devices.length();
                Log.i(TAG, "devices on account: " + n);
                for (int i = 0; i < n; i++) {
                    JSONObject d = devices.getJSONObject(i);
                    Log.i(TAG, "device: " + d.optString("sku") + " \"" + d.optString("deviceName") + "\" type=" + d.optString("type"));
                    JSONArray caps = d.optJSONArray("capabilities");
                    for (int k = 0; caps != null && k < caps.length(); k++) {
                        JSONObject cap = caps.getJSONObject(k);
                        StringBuilder opts = new StringBuilder();
                        JSONObject p = cap.optJSONObject("parameters");
                        JSONArray o = p == null ? null : p.optJSONArray("options");
                        for (int j = 0; o != null && j < o.length() && j < 12; j++)
                            opts.append(j == 0 ? "" : ", ").append(o.getJSONObject(j).optString("name")).append("=").append(o.getJSONObject(j).opt("value"));
                        Log.i(TAG, "  cap: " + cap.optString("type") + " / " + cap.optString("instance") + (opts.length() > 0 ? " [" + opts + "]" : ""));
                        if ("hdmiSource".equals(cap.optString("instance"))) logState(key, d.optString("sku"), d.optString("device"));
                    }
                }
            } catch (Throwable e) {
                Log.w(TAG, "probe failed: " + e);
            }
        });
    }

    // ---------------------------------------------------------------- HDMI input switching

    /** Sync box inputs: the onn is on HDMI 1, the Xbox on HDMI 3. */
    static final int ONN_INPUT = 1, XBOX_INPUT = 3;
    private static final java.util.concurrent.ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Switches the sync box to an HDMI input. Calls back on the main thread with true / false. */
    static void setInput(Context c, int input, java.util.function.Consumer<Boolean> done) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            boolean ok = false;
            try {
                String[] box = syncBox(app);
                if (box != null) {
                    JSONObject req = new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                            .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])
                                    .put("capability", new JSONObject().put("type", "devices.capabilities.mode")
                                            .put("instance", "hdmiSource").put("value", input)));
                    JSONObject res = post(app, "/device/control", req);
                    ok = res != null && res.optInt("code", 200) == 200;
                    Log.i(TAG, "switch to HDMI " + input + ": " + (ok ? "ok" : "failed " + res));
                }
            } catch (Throwable e) { Log.w(TAG, "switch failed: " + e); }
            boolean result = ok;
            if (done != null) MAIN.post(() -> done.accept(result));
        });
    }

    /** The sync box's current HDMI input (or -1 if unknown). Calls back on the main thread. */
    static void currentInput(Context c, java.util.function.Consumer<Integer> done) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            int input = -1;
            try {
                String[] box = syncBox(app);
                if (box != null) {
                    JSONObject res = post(app, "/device/state", new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                            .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])));
                    JSONObject pl = res == null ? null : res.optJSONObject("payload");
                JSONArray caps = pl == null ? null : pl.optJSONArray("capabilities");
                    for (int k = 0; caps != null && k < caps.length(); k++)
                        if ("hdmiSource".equals(caps.getJSONObject(k).optString("instance")))
                            input = caps.getJSONObject(k).optJSONObject("state").optInt("value", -1);
                }
            } catch (Throwable e) { Log.w(TAG, "state failed: " + e); }
            int result = input;
            MAIN.post(() -> done.accept(result));
        });
    }

    /** {sku, device id} of the device that has an HDMI input control; looked up once, then remembered. */
    private static String[] syncBox(Context c) throws Exception {
        SharedPreferences sp = prefs(c);
        String sku = sp.getString("govee_box_sku", ""), dev = sp.getString("govee_box_device", "");
        if (!sku.isEmpty() && !dev.isEmpty()) return new String[]{sku, dev};
        String key = sp.getString("govee_key", "");
        if (key.isEmpty()) return null;
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + "/user/devices").openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestProperty("Govee-API-Key", key);
        if (h.getResponseCode() >= 400) return null;
        String body;
        try (InputStream in = h.getInputStream()) { body = read(in); }
        JSONArray devices = new JSONObject(body).optJSONArray("data");
        for (int i = 0; devices != null && i < devices.length(); i++) {
            JSONObject d = devices.getJSONObject(i);
            JSONArray caps = d.optJSONArray("capabilities");
            for (int k = 0; caps != null && k < caps.length(); k++)
                if ("hdmiSource".equals(caps.getJSONObject(k).optString("instance"))) {
                    sp.edit().putString("govee_box_sku", d.optString("sku")).putString("govee_box_device", d.optString("device")).apply();
                    return new String[]{d.optString("sku"), d.optString("device")};
                }
        }
        return null;
    }

    private static JSONObject post(Context c, String path, JSONObject body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + path).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Govee-API-Key", prefs(c).getString("govee_key", ""));
        h.setRequestProperty("Content-Type", "application/json");
        h.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
        int code = h.getResponseCode();
        String text;
        try (InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream()) { text = read(in); }
        if (code >= 400) { Log.w(TAG, path + " HTTP " + code + " " + text); return null; }
        return new JSONObject(text);
    }

    // ---------------------------------------------------------------- lights for Xbox / onn

    /** Xbox green, used when no scene has been picked. */
    private static final int XBOX_GREEN = 0x2FD12F;

    /** Picks a scene by name for Xbox time (e.g. "Game-A"), or "" for solid Xbox green. */
    static void setXboxScene(Context c, String name) {
        prefs(c).edit().putString("govee_xbox_scene", name == null ? "" : name.trim()).remove("govee_xbox_scene_value").remove("govee_xbox_scene_kind").apply();
    }

    /** Xbox on: video sync (DreamView) off, then the picked scene or Xbox green. */
    static void lightsForXbox(Context c) {
        if (!hasKey(c)) return;
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                String[] box = syncBox(app);
                if (box == null) return;
                control(app, box, "devices.capabilities.toggle", "dreamViewToggle", 0);
                Object[] scene = sceneValue(app, box);   // {instance: lightScene or diyScene, value}
                if (scene != null) control(app, box, "devices.capabilities.dynamic_scene", (String) scene[0], scene[1]);
                else control(app, box, "devices.capabilities.color_setting", "colorRgb", XBOX_GREEN);
            } catch (Throwable e) { Log.w(TAG, "xbox lights failed: " + e); }
        });
    }

    /** Back to the onn: video sync (DreamView) on again. */
    static void lightsForOnn(Context c) {
        if (!hasKey(c)) return;
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                String[] box = syncBox(app);
                if (box != null) control(app, box, "devices.capabilities.toggle", "dreamViewToggle", 1);
            } catch (Throwable e) { Log.w(TAG, "onn lights failed: " + e); }
        });
    }

    private static void control(Context c, String[] box, String type, String instance, Object value) throws Exception {
        JSONObject res = post(c, "/device/control", new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])
                        .put("capability", new JSONObject().put("type", type).put("instance", instance).put("value", value))));
        Log.i(TAG, instance + " -> " + (res != null && res.optInt("code", 200) == 200 ? "ok" : "failed " + res));
    }

    /**
     * The picked effect, looked up by name once and then remembered: first your own DIY effects
     * (made in the Govee app), then Govee's built-in scenes. Returns {instance, value}, or null for solid green.
     */
    private static Object[] sceneValue(Context c, String[] box) throws Exception {
        SharedPreferences sp = prefs(c);
        String name = sp.getString("govee_xbox_scene", "");
        if (name.isEmpty()) return null;
        String kind = sp.getString("govee_xbox_scene_kind", ""), cached = sp.getString("govee_xbox_scene_value", "");
        if (!kind.isEmpty() && !cached.isEmpty())
            return new Object[]{kind, cached.startsWith("{") ? new JSONObject(cached) : (Object) Long.parseLong(cached)};
        for (String[] where : new String[][]{{"/device/diy-scenes", "diyScene"}, {"/device/scenes", "lightScene"}}) {
            JSONObject res = post(c, where[0], new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                    .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])));
            JSONObject pl = res == null ? null : res.optJSONObject("payload");
                JSONArray caps = pl == null ? null : pl.optJSONArray("capabilities");
            for (int k = 0; caps != null && k < caps.length(); k++) {
                JSONObject params = caps.getJSONObject(k).optJSONObject("parameters");
                    JSONArray o = params == null ? null : params.optJSONArray("options");
                for (int j = 0; o != null && j < o.length(); j++)
                    if (name.equalsIgnoreCase(o.getJSONObject(j).optString("name").trim())) {
                        Object v = o.getJSONObject(j).opt("value");
                        sp.edit().putString("govee_xbox_scene_kind", where[1]).putString("govee_xbox_scene_value", v.toString()).apply();
                        Log.i(TAG, "Xbox lights: " + (where[1].equals("diyScene") ? "your DIY effect" : "Govee scene") + " \"" + name + "\"");
                        return new Object[]{where[1], v};
                    }
            }
        }
        Log.w(TAG, "effect not found: " + name + " (using Xbox green)");
        return null;
    }

    /** Read-only: logs your DIY effects saved in the Govee app for the sync box. */
    static void listDiy(Context c) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                String[] box = syncBox(app);
                if (box == null) return;
                JSONObject res = post(app, "/device/diy-scenes", new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                        .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])));
                JSONObject pl = res == null ? null : res.optJSONObject("payload");
                JSONArray caps = pl == null ? null : pl.optJSONArray("capabilities");
                int n = 0;
                for (int k = 0; caps != null && k < caps.length(); k++) {
                    JSONObject params = caps.getJSONObject(k).optJSONObject("parameters");
                    JSONArray o = params == null ? null : params.optJSONArray("options");
                    for (int j = 0; o != null && j < o.length(); j++, n++) Log.i(TAG, "diy: " + o.getJSONObject(j).optString("name"));
                }
                Log.i(TAG, "diy effects: " + n + (n == 0 && res != null ? " (Govee said: " + res.optString("msg", res.optString("message", "")) + ")" : ""));
            } catch (Throwable e) { Log.w(TAG, "diy list failed: " + e); }
        });
    }

    /** Read-only: logs the sync box's light scenes (name = value), so one can be picked for the Xbox. */
    static void listScenes(Context c) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                String[] box = syncBox(app);
                if (box == null) { Log.w(TAG, "no sync box found"); return; }
                JSONObject res = post(app, "/device/scenes", new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                        .put("payload", new JSONObject().put("sku", box[0]).put("device", box[1])));
                JSONObject pl = res == null ? null : res.optJSONObject("payload");
                JSONArray caps = pl == null ? null : pl.optJSONArray("capabilities");
                for (int k = 0; caps != null && k < caps.length(); k++) {
                    JSONObject params = caps.getJSONObject(k).optJSONObject("parameters");
                    JSONArray o = params == null ? null : params.optJSONArray("options");
                    Log.i(TAG, "scenes: " + (o == null ? 0 : o.length()));
                    for (int j = 0; o != null && j < o.length(); j++)
                        Log.i(TAG, "scene: " + o.getJSONObject(j).optString("name") + " = " + o.getJSONObject(j).opt("value"));
                }
            } catch (Throwable e) { Log.w(TAG, "scenes failed: " + e); }
        });
    }

    /** Read-only: the device's current state (e.g. which HDMI input the sync box is on). */
    private static void logState(String key, String sku, String device) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(BASE + "/device/state").openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(15000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Govee-API-Key", key);
            h.setRequestProperty("Content-Type", "application/json");
            JSONObject req = new JSONObject().put("requestId", "glowhome-" + System.currentTimeMillis())
                    .put("payload", new JSONObject().put("sku", sku).put("device", device));
            h.getOutputStream().write(req.toString().getBytes(StandardCharsets.UTF_8));
            int code = h.getResponseCode();
            String body;
            try (InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream()) { body = read(in); }
            if (code >= 400) { Log.w(TAG, "state request failed: HTTP " + code + " " + body); return; }
            JSONArray caps = new JSONObject(body).optJSONObject("payload").optJSONArray("capabilities");
            for (int k = 0; caps != null && k < caps.length(); k++) {
                JSONObject cap = caps.getJSONObject(k);
                Log.i(TAG, "  state: " + cap.optString("instance") + " = " + cap.optJSONObject("state").opt("value"));
            }
        } catch (Throwable e) { Log.w(TAG, "state failed: " + e); }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("glowhome", Context.MODE_PRIVATE); }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int r;
        while ((r = in.read(b)) > 0) out.write(b, 0, r);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
