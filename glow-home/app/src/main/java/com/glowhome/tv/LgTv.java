package com.glowhome.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * The LG webOS TV (LG C2), controlled over the local network with LG's own "SSAP" protocol
 * (a secure WebSocket on port 3001). Used to switch the TV's HDMI input:
 * the Xbox is on HDMI 1, the onn (through the Govee sync box) on HDMI 2.
 *
 * Pairing happens once: the TV shows a prompt asking to allow Glow Home, you accept with the
 * LG remote, and the TV hands back a key that is stored only on the onn.
 */
final class LgTv {
    private static final String TAG = "GlowLG";
    static final String XBOX_INPUT = "HDMI_1", ONN_INPUT = "HDMI_2";
    private static final String DEFAULT_HOST = "192.168.1.239";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private LgTv() { }

    static boolean isPaired(Context c) { return !prefs(c).getString("lg_key", "").isEmpty(); }

    static void setHost(Context c, String host) { prefs(c).edit().putString("lg_host", host.trim()).apply(); }

    /** Asks the TV to allow Glow Home (a prompt appears on the LG; accept it with the LG remote within a minute). */
    static void pair(Context c) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try (Ws ws = Ws.open(host(app), 75_000)) {
                String key = register(ws, "");
                if (key != null) {
                    prefs(app).edit().putString("lg_key", key).apply();
                    Log.i(TAG, "paired with the TV");
                } else Log.w(TAG, "pairing failed (not accepted?)");
            } catch (Throwable e) { Log.w(TAG, "pairing failed: " + e); }
        });
    }

    /** Switches the TV to an input, e.g. HDMI_1. Calls back on the main thread with true / false. */
    static void switchInput(Context c, String inputId, Consumer<Boolean> done) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            boolean ok = false;
            try {
                JSONObject res = request(app, "ssap://tv/switchInput", new JSONObject().put("inputId", inputId));
                ok = res != null && res.optBoolean("returnValue", false);
                Log.i(TAG, "switch to " + inputId + ": " + (ok ? "ok" : "failed " + res));
            } catch (Throwable e) { Log.w(TAG, "switch failed: " + e); }
            boolean r = ok;
            if (done != null) MAIN.post(() -> done.accept(r));
        });
    }

    /** What the TV is showing, e.g. "com.webos.app.hdmi2" (or "" if the TV can't be reached). Main thread. */
    static void foreground(Context c, Consumer<String> done) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            String id = "";
            try {
                JSONObject res = request(app, "ssap://com.webos.applicationManager/getForegroundAppInfo", null);
                if (res != null) id = res.optString("appId", "");
            } catch (Throwable e) { Log.w(TAG, "foreground failed: " + e); }
            String r = id;
            MAIN.post(() -> done.accept(r));
        });
    }

    /** Read-only check for setup: what's on screen and the TV's inputs. */
    static void probe(Context c) {
        Context app = c.getApplicationContext();
        IO.execute(() -> {
            try {
                JSONObject fg = request(app, "ssap://com.webos.applicationManager/getForegroundAppInfo", null);
                Log.i(TAG, "on screen: " + (fg == null ? "?" : fg.optString("appId")));
                JSONObject list = request(app, "ssap://tv/getExternalInputList", null);
                JSONArray devs = list == null ? null : list.optJSONArray("devices");
                for (int i = 0; devs != null && i < devs.length(); i++) {
                    JSONObject d = devs.getJSONObject(i);
                    Log.i(TAG, "input: " + d.optString("id") + " \"" + d.optString("label") + "\" connected=" + d.optBoolean("connected"));
                }
            } catch (Throwable e) { Log.w(TAG, "probe failed: " + e); }
        });
    }

    // ---------------------------------------------------------------- protocol

    /** Opens a connection, registers with the stored key, sends one request and returns its payload. */
    private static JSONObject request(Context c, String uri, JSONObject payload) throws Exception {
        String key = prefs(c).getString("lg_key", "");
        if (key.isEmpty()) { Log.w(TAG, "not paired with the TV yet"); return null; }
        try (Ws ws = Ws.open(host(c), 8000)) {
            if (register(ws, key) == null) return null;
            JSONObject msg = new JSONObject().put("type", "request").put("id", "req1").put("uri", uri);
            if (payload != null) msg.put("payload", payload);
            ws.send(msg.toString());
            for (int i = 0; i < 10; i++) {
                JSONObject r = new JSONObject(ws.receive());
                if ("req1".equals(r.optString("id"))) {
                    if ("error".equals(r.optString("type"))) { Log.w(TAG, uri + " error: " + r.optString("error")); return null; }
                    return r.optJSONObject("payload");
                }
            }
            return null;
        }
    }

    /** Sends "register"; returns the client key once the TV says "registered" (prompting first if there's no key). */
    private static String register(Ws ws, String key) throws Exception {
        JSONObject manifest = new JSONObject()
                .put("manifestVersion", 1)
                .put("appVersion", "1.0")
                .put("permissions", new JSONArray()
                        .put("LAUNCH").put("CONTROL_INPUT_TV").put("READ_INPUT_DEVICE_LIST")
                        .put("READ_RUNNING_APPS").put("READ_CURRENT_CHANNEL").put("READ_TV_CURRENT_TIME"));
        JSONObject p = new JSONObject().put("forcePairing", false).put("pairingType", "PROMPT").put("manifest", manifest);
        if (!key.isEmpty()) p.put("client-key", key);
        ws.send(new JSONObject().put("type", "register").put("id", "reg0").put("payload", p).toString());
        for (int i = 0; i < 5; i++) {
            JSONObject r = new JSONObject(ws.receive());
            String type = r.optString("type");
            if ("registered".equals(type)) return r.optJSONObject("payload").optString("client-key", key);
            if ("error".equals(type)) { Log.w(TAG, "register error: " + r.optString("error")); return null; }
            if ("response".equals(type)) Log.i(TAG, "waiting for you to accept on the TV…");
        }
        return null;
    }

    private static String host(Context c) { return prefs(c).getString("lg_host", DEFAULT_HOST); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("glowhome", Context.MODE_PRIVATE); }

    // ---------------------------------------------------------------- a small WebSocket client

    /**
     * Just enough WebSocket (RFC 6455) for the TV: TLS to port 3001, text frames, ping/pong.
     * The TV uses its own self-signed certificate, so it's accepted for this local connection only.
     */
    private static final class Ws implements AutoCloseable {
        private final SSLSocket s;
        private final InputStream in;
        private final OutputStream out;

        private Ws(SSLSocket s) throws Exception { this.s = s; in = s.getInputStream(); out = s.getOutputStream(); }

        static Ws open(String host, int timeoutMs) throws Exception {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, new SecureRandom());
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket();
            s.connect(new java.net.InetSocketAddress(host, 3001), 4000);
            s.setSoTimeout(timeoutMs);
            s.startHandshake();
            Ws ws = new Ws(s);
            byte[] k = new byte[16];
            new SecureRandom().nextBytes(k);
            String req = "GET / HTTP/1.1\r\nHost: " + host + ":3001\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + Base64.encodeToString(k, Base64.NO_WRAP) + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
            ws.out.write(req.getBytes(StandardCharsets.US_ASCII));
            ws.out.flush();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int b = ws.in.read();
                if (b < 0) throw new java.io.IOException("TV closed the connection");
                head.append((char) b);
            }
            if (!head.toString().startsWith("HTTP/1.1 101")) throw new java.io.IOException("no WebSocket: " + head.toString().split("\r\n")[0]);
            return ws;
        }

        void send(String text) throws Exception { frame(1, text.getBytes(StandardCharsets.UTF_8)); }

        private void frame(int opcode, byte[] data) throws Exception {
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            f.write(0x80 | opcode);
            int n = data.length;
            if (n < 126) f.write(0x80 | n);
            else if (n < 65536) { f.write(0x80 | 126); f.write(n >> 8); f.write(n); }
            else { f.write(0x80 | 127); for (int i = 7; i >= 0; i--) f.write((int) ((long) n >> (8 * i))); }
            byte[] mask = new byte[4];
            new SecureRandom().nextBytes(mask);
            f.write(mask);
            for (int i = 0; i < n; i++) f.write(data[i] ^ mask[i % 4]);
            out.write(f.toByteArray());
            out.flush();
        }

        String receive() throws Exception {
            ByteArrayOutputStream msg = new ByteArrayOutputStream();
            while (true) {
                int b0 = read(), b1 = read();
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) len = (read() << 8) | read();
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | read(); }
                byte[] mask = (b1 & 0x80) != 0 ? new byte[]{(byte) read(), (byte) read(), (byte) read(), (byte) read()} : null;
                byte[] data = new byte[(int) len];
                for (int i = 0; i < len; i++) { int v = read(); data[i] = (byte) (mask == null ? v : v ^ mask[i % 4]); }
                if (opcode == 8) throw new java.io.IOException("TV closed the connection");
                if (opcode == 9) { frame(10, data); continue; }   // ping → pong
                if (opcode == 10) continue;
                msg.write(data);
                if ((b0 & 0x80) != 0) return new String(msg.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        private int read() throws Exception {
            int b = in.read();
            if (b < 0) throw new java.io.IOException("TV closed the connection");
            return b;
        }

        @Override public void close() { try { s.close(); } catch (Exception ignored) { } }
    }
}
