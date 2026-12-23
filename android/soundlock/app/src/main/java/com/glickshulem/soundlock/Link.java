package com.glickshulem.soundlock;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Gets sounds from the private tablet app: joins the tablet's Mobile Hotspot by itself and fetches what is waiting.
 * Connecting (once, over Bluetooth, Hello.java) uses 4 numbers from the tablet's screen and brings the hotspot's name, password and a long random key.
 */
final class Link {
    static final int IDLE = 0, JOINING = 1, ASKING = 2, GETTING = 3, PAIRED = 4, DONE = 5, FAILED = 6;
    static final int NO_WIFI = 1, NOT_FOUND = 2, FULL = 3, BROKEN = 4, NO_BLUETOOTH = 5, NO_ANSWER = 6, WRONG = 7;
    private static final int PORT = 47821, JOIN_MS = 35_000;

    /** Where it is now; never changed after it is made. */
    static final class State {
        final int step, why, count; final String name; final long got, all;
        State(int step, int why, int count, String name, long got, long all) { this.step = step; this.why = why; this.count = count; this.name = name; this.got = got; this.all = all; }
    }

    private static final class Stop extends Exception { final int why; Stop(int why) { this.why = why; } }

    private static Link one;
    static synchronized Link get(Context c) { if (one == null) one = new Link(c.getApplicationContext()); return one; }

    private final Context ctx;
    private final ConnectivityManager net;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    volatile State state = new State(IDLE, 0, 0, "", 0, 0);
    /** Called on the main thread. */
    Runnable changed = () -> { };
    private volatile Thread worker;
    private volatile HttpURLConnection open;
    private long lastStamp;

    private Link(Context c) {
        ctx = c;
        net = c.getSystemService(ConnectivityManager.class);
        prefs = c.getSharedPreferences("tablet", Context.MODE_PRIVATE);
    }

    boolean paired() { return prefs.contains("key") && !prefs.getString("ssid", "").startsWith("DIRECT-"); }   // 0.3.0 used the tablet's other Wi-Fi
    boolean busy() { return worker != null; }

    /** The 4 numbers on the tablet's screen. */
    void pair(int[] n) {
        StringBuilder p = new StringBuilder();
        for (int i = 0; i < 4; i++) p.append(i == 0 ? "" : "-").append(n[i] < 10 ? "0" : "").append(n[i]);
        start(() -> pairing(p.toString()));
    }

    void fetch() { start(this::fetching); }

    void cancel() {
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
        HttpURLConnection h = open;
        if (h != null) new Thread(h::disconnect).start();        // wakes up a read that is waiting
        set(new State(IDLE, 0, 0, "", 0, 0), t);
        GetService.finished();
    }

    // ---------- the work, on its own thread ----------
    private interface Work { void run() throws Exception; }

    private void start(Work w) {
        if (busy()) return;
        Thread t = new Thread(() -> {
            Thread me = Thread.currentThread();
            PowerManager.WakeLock awake = ctx.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "soundlock:get");
            WifiManager.WifiLock fast = ctx.getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "soundlock:get");
            awake.acquire(60 * 60_000L);
            fast.acquire();
            try { w.run(); }
            catch (Stop e) { set(new State(FAILED, e.why, 0, "", 0, 0), me); }
            catch (InterruptedException e) { /* cancelled */ }
            catch (Exception e) { set(new State(FAILED, BROKEN, 0, "", 0, 0), me); }
            finally {
                fast.release();
                if (awake.isHeld()) awake.release();
                main.post(() -> { if (worker == me) { worker = null; GetService.finished(); changed.run(); } });
            }
        }, "tablet");
        worker = t;
        state = new State(JOINING, 0, 0, "", 0, 0);
        try { ctx.startForegroundService(new Intent(ctx, GetService.class)); } catch (IllegalStateException e) { /* not in front: works until Android stops it */ }
        t.start();
    }

    /** Ignored when it comes from work that was cancelled meanwhile. */
    private void set(State s, Thread from) {
        main.post(() -> { if (worker == from || (worker == null && s.step == IDLE)) { state = s; changed.run(); } });
    }

    private void pairing(String code) throws Exception {
        Thread me = Thread.currentThread();
        JSONObject o;
        try { o = new JSONObject(new String(Hello.ask(ctx, code), "UTF-8")); }
        catch (Hello.Off | SecurityException e) { throw new Stop(NO_BLUETOOTH); }
        catch (Hello.Nobody e) { throw new Stop(NO_ANSWER); }
        catch (Hello.Wrong e) { throw new Stop(WRONG); }
        if (worker != me) throw new InterruptedException();
        String ssid = o.getString("ssid"), p = o.getString("pass"), key = o.getString("key");
        if (key.length() != 64 || ssid.isEmpty()) throw new IOException("note");
        prefs.edit().putString("ssid", ssid).putString("pass", p).putString("key", key).remove("wpa").apply();
        set(new State(PAIRED, 0, 0, "", 0, 0), me);
    }

    private void fetching() throws Exception {
        Thread me = Thread.currentThread();
        byte[] key = hex(prefs.getString("key", ""));
        File dir = new File(ctx.getFilesDir(), "sounds");
        dir.mkdirs();
        int[] count = {0};
        long[] moved = {0};
        for (int tries = 0; ; ) {
            long before = moved[0];
            try (Join j = join()) {
                set(new State(ASKING, 0, count[0], "", 0, 0), me);
                // Until the tablet has nothing new: something may be added while a sound is coming.
                while (true) {
                    JSONArray items = new JSONObject(text(call(j, "GET", "/v1/list", null, key, 0))).getJSONArray("items");
                    boolean any = false;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject o = items.getJSONObject(i);
                        if (o.getString("id").matches("[A-Za-z0-9_-]{1,64}")) any |= sound(j, key, dir, o, count, moved);
                    }
                    if (!any) break;
                }
                set(new State(DONE, 0, count[0], "", 0, 0), me);
                return;
            } catch (IOException e) {
                // The Wi-Fi dropped or the tablet stopped answering: join again and go on where it stopped.
                if (Thread.interrupted() || worker != me) throw new InterruptedException();
                tries = moved[0] > before ? 0 : tries + 1;
                if (tries >= 4) throw e;
                set(new State(JOINING, 0, count[0], "", 0, 0), me);
                Thread.sleep(1500);
            }
        }
    }

    /** The newer Wi-Fi password kind (WPA3) only if the usual one doesn't work; what worked is remembered. */
    private Join join() throws Exception {
        String ssid = prefs.getString("ssid", ""), pass = prefs.getString("pass", "");
        int wpa = prefs.getInt("wpa", 0);
        Join j;
        try { j = new Join(ssid, pass, wpa == 3); }
        catch (Stop e) {
            if (e.why != NOT_FOUND || wpa != 0 || worker != Thread.currentThread()) throw e;
            j = new Join(ssid, pass, true);
            wpa = 3;
        }
        prefs.edit().putInt("wpa", wpa == 3 ? 3 : 2).apply();
        return j;
    }

    /** One sound; true = it is new on the watch now. */
    private boolean sound(Join j, byte[] key, File dir, JSONObject o, int[] count, long[] moved) throws Exception {
        Thread me = Thread.currentThread();
        String id = o.getString("id"), name = o.getString("name"), sha = o.getString("sha256").toLowerCase(java.util.Locale.ROOT);
        long all = o.getLong("bytes");
        File done = new File(dir, id + ".m4a"), part = new File(dir, id + ".part");
        SharedPreferences sounds = Sound.prefs(ctx);
        if (done.exists() && sha.equals(sounds.getString("sha_" + done.getName(), ""))) { progress(j, key, id, all, true); return false; }
        for (int again = 0; again < 2; again++) {
            long got = part.length();
            if (got > all) { part.delete(); got = 0; }
            if (dir.getUsableSpace() < all - got + 30_000_000L) throw new Stop(FULL);
            set(new State(GETTING, 0, count[0], name, got, all), me);
            if (got < all) {
                HttpURLConnection h = call(j, "GET", "/v1/sound/" + id, null, key, got);
                boolean goOn = h.getResponseCode() == 206;
                if (!goOn) got = 0;
                try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(part, goOn)) {
                    byte[] b = new byte[65536];
                    long shown = 0, told = System.nanoTime();
                    for (int n; got < all && (n = in.read(b)) > 0; ) {
                        if (worker != me) throw new InterruptedException();
                        out.write(b, 0, n);
                        got += n; moved[0] += n;
                        long t = System.nanoTime();
                        if (t - shown > 250_000_000L) { shown = t; set(new State(GETTING, 0, count[0], name, got, all), me); }
                        if (t - told > 1_500_000_000L) { told = t; progress(j, key, id, got, false); }
                    }
                } finally { h.disconnect(); }
                if (got < all) throw new IOException("stopped early");
            }
            if (sha.equals(sum(part))) {
                if (!part.renameTo(done)) throw new IOException("rename");
                sounds.edit().putString("name_" + done.getName(), name).putString("sha_" + done.getName(), sha).remove("ms_" + done.getName()).remove("pos_" + done.getName()).apply();
                count[0]++;
                set(new State(GETTING, 0, count[0], name, all, all), me);
                progress(j, key, id, all, true);
                return true;
            }
            part.delete();                                       // damaged on the way: once more from the start
        }
        throw new Stop(BROKEN);
    }

    /** Moves the mercury on the tablet; not worth stopping for. */
    private void progress(Join j, byte[] key, String id, long saved, boolean done) throws InterruptedException {
        for (int i = 0; i < (done ? 3 : 1); i++) {
            try { text(call(j, "POST", "/v1/progress/" + id, "{\"saved\":" + saved + ",\"done\":" + done + "}", key, 0)); return; }
            catch (IOException e) { if (done) Thread.sleep(500); }
        }
    }

    private HttpURLConnection call(Join j, String method, String path, String body, byte[] key, long from) throws IOException {
        HttpURLConnection h = (HttpURLConnection) j.network.openConnection(new URL("http://" + j.host + ":" + PORT + path));
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setUseCaches(false);
        h.setRequestMethod(method);
        if (key != null) h.setRequestProperty("X-Auth", sign(key, method, path));
        if (from > 0) h.setRequestProperty("Range", "bytes=" + from + "-");
        if (path.startsWith("/v1/sound/")) open = h;
        if (body != null) {
            byte[] b = body.getBytes("UTF-8");
            h.setDoOutput(true);
            h.setFixedLengthStreamingMode(b.length);
            h.setRequestProperty("Content-Type", "application/json");
            h.getOutputStream().write(b);
        }
        int code = h.getResponseCode();
        if (code != 200 && code != 206 && code != 204) { h.disconnect(); throw new IOException("answer " + code); }
        return h;
    }

    private static String text(HttpURLConnection h) throws IOException {
        if (h.getResponseCode() == 204) return "";
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 2_000_000) throw new IOException("too long"); }
            return o.toString("UTF-8");
        }
    }

    /** The tablet refuses a repeated stamp, so each one is later than the last. */
    private synchronized String sign(byte[] key, String method, String path) throws IOException {
        lastStamp = Math.max(System.currentTimeMillis(), Math.max(lastStamp, prefs.getLong("stamp", 0)) + 1);
        prefs.edit().putLong("stamp", lastStamp).apply();
        return stamp(key, method, path, lastStamp);
    }

    static String stamp(byte[] key, String method, String path, long ms) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return ms + ":" + hex(m.doFinal((method + "\n" + path + "\n" + ms).getBytes("UTF-8")));
        } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
    }

    private static String sum(File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) { byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n); }
        return hex(d.digest());
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** The tablet's Wi-Fi, only for this app and only until close(). */
    private final class Join extends ConnectivityManager.NetworkCallback implements AutoCloseable {
        private final CountDownLatch ready = new CountDownLatch(1);
        volatile Network network;
        volatile String host;

        Join(String ssid, String pass, boolean wpa3) throws Exception {
            if (!ctx.getSystemService(WifiManager.class).isWifiEnabled()) throw new Stop(NO_WIFI);
            WifiNetworkSpecifier.Builder w = new WifiNetworkSpecifier.Builder().setSsid(ssid);
            if (!pass.isEmpty()) { if (wpa3) w.setWpa3Passphrase(pass); else w.setWpa2Passphrase(pass); }
            NetworkRequest r = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(w.build()).build();
            net.requestNetwork(r, this, JOIN_MS);
            try {
                ready.await(JOIN_MS + 5000, TimeUnit.MILLISECONDS);
                if (host == null) throw new Stop(NOT_FOUND);
            } catch (Exception e) { close(); throw e; }
        }

        @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) {
            String h = null;
            if (p.getDhcpServerAddress() != null) h = p.getDhcpServerAddress().getHostAddress();
            for (android.net.RouteInfo r : p.getRoutes())
                if (h == null && r.isDefaultRoute() && r.getGateway() instanceof Inet4Address && !r.getGateway().isAnyLocalAddress()) h = r.getGateway().getHostAddress();
            if (h == null) return;
            network = n; host = h;
            ready.countDown();
        }
        @Override public void onUnavailable() { ready.countDown(); }
        @Override public void close() { try { net.unregisterNetworkCallback(this); } catch (IllegalArgumentException e) { /* already gone */ } }
    }
}
