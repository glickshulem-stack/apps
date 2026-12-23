package com.glickshulem.soundsender;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What the app knows and does. Lives as long as the process, so sending goes on without the screen. Main thread only. */
final class Core implements SendServer.Listener {
    interface Screen {
        void state(String json);

        void videos(String json);

        void wifiPanel();
    }

    private static final String TAG = "SoundSender", PAIR_NAME = "DIRECT-SL-pair";
    private static final long PAIR_MS = 120_000, IDLE_MS = 600_000;
    private static final int MOST = 300;
    private static Core core;

    private static final class Video {
        String id, name;
        Uri uri;
        long ms, saved;
        boolean on, sent, picked;
        String err;
        SendServer.Item item;
        volatile File file;
    }

    final Map<String, Uri> uris = new ConcurrentHashMap<>();
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SharedPreferences prefs;
    private final Link link;
    private final File dir;
    private final List<Video> list = new ArrayList<>();
    private List<Video> going = new ArrayList<>();
    private Screen screen;
    private SendServer server;
    private String phase = "idle", doneName = "";
    private String[] error;
    private boolean linkOpen, opening, noAccess;
    private int[] code;
    private long pairEnds, lastSeen;
    private int doneCount, files;
    private long doneMs;
    private Video current;

    static Core get(Context c) {
        if (core == null) core = new Core(c.getApplicationContext());
        return core;
    }

    private Core(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences("watch", Context.MODE_PRIVATE);
        link = new Link(app);
        dir = new File(app.getFilesDir(), "sounds");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    void screen(Screen s) {
        screen = s;
        pushVideos();
        push();
    }

    boolean busy() {
        return phase.equals("waiting") || phase.equals("sending");
    }

    // ---- the videos

    void refresh(boolean allowed) {
        noAccess = !allowed;
        if (busy()) {
            push();
            return;
        }
        push();
        worker.execute(() -> {
            List<Video> found = allowed ? query() : new ArrayList<>();
            main.post(() -> merge(found));
        });
    }

    private List<Video> query() {
        List<Video> out = new ArrayList<>();
        Uri all = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION};
        try (Cursor c = app.getContentResolver().query(all, cols, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            while (c != null && c.moveToNext() && out.size() < MOST) out.add(video(ContentUris.withAppendedId(all, c.getLong(0)), c.getString(1), c.getLong(2)));
        } catch (RuntimeException e) {
            Log.w(TAG, "video list", e);
        }
        return out;
    }

    private static Video video(Uri uri, String name, long ms) {
        Video v = new Video();
        v.uri = uri;
        v.ms = ms;
        String n = name == null ? "" : name.trim();
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 5) n = n.substring(0, dot);
        v.name = n.isEmpty() ? "Video" : n;
        v.id = hash(uri.toString()).substring(0, 16);
        return v;
    }

    private void merge(List<Video> found) {
        if (busy()) return;
        List<Video> next = new ArrayList<>();
        for (Video v : list) if (v.picked) next.add(v);
        for (Video f : found) {
            Video same = null;
            for (Video v : list) if (v.id.equals(f.id)) same = v;
            if (same == null) next.add(f);
            else if (!same.picked) next.add(same);
        }
        for (Video v : list) if (!next.contains(v)) drop(v);
        list.clear();
        list.addAll(next);
        uris.clear();
        for (Video v : list) uris.put(v.id, v.uri);
        pushVideos();
        push();
    }

    /** Videos chosen in the tablet's own file picker: they go on top, already ticked. */
    void picked(List<Uri> chosen) {
        worker.execute(() -> {
            List<Video> add = new ArrayList<>();
            for (Uri u : chosen) {
                String name = null;
                try (Cursor c = app.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) name = c.getString(0);
                } catch (RuntimeException e) {
                    Log.w(TAG, "name", e);
                }
                long ms = 0;
                android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                try {
                    r.setDataSource(app, u);
                    String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (d != null) ms = Long.parseLong(d);
                } catch (RuntimeException e) {
                    Log.w(TAG, "length", e);
                } finally {
                    try {
                        r.release();
                    } catch (IOException e) {
                        // nothing to do
                    }
                }
                Video v = video(u, name, ms);
                v.picked = true;
                add.add(v);
            }
            main.post(() -> {
                if (busy()) return;
                clearDone();
                for (Video v : add) {
                    Video same = find(v.id);
                    if (same == null) {
                        list.add(0, v);
                        uris.put(v.id, v.uri);
                        same = v;
                    }
                    if (!same.on) {
                        same.on = true;
                        prepare(same);
                    }
                }
                pushVideos();
                push();
            });
        });
    }

    private Video find(String id) {
        for (Video v : list) if (v.id.equals(id)) return v;
        return null;
    }

    void toggle(String id) {
        Video v = find(id);
        if (v == null || busy()) return;
        clearDone();
        error = null;
        v.on = !v.on;
        if (v.on) prepare(v);
        else drop(v);
        pushVideos();
        push();
    }

    private void clearDone() {
        if (phase.equals("done")) phase = "idle";
    }

    private void drop(Video v) {
        v.on = false;
        v.err = null;
        v.item = null;
        v.saved = 0;
        v.sent = false;
        if (v.file != null) v.file.delete();
        v.file = null;
    }

    /** Takes the sound out right away, so that Send can start at once. */
    private void prepare(Video v) {
        v.err = null;
        File f = new File(dir, v.id + "-" + (++files) + ".m4a");
        v.file = f;
        worker.execute(() -> {
            SendServer.Item item = null;
            String err = null;
            try {
                if (v.file != f) throw new CancellationException();
                SoundFile.make(app, v.uri, f, () -> v.file != f);
                String sum = hash(f);
                item = new SendServer.Item(sum.substring(0, 16), v.name, v.ms, f, sum);
            } catch (CancellationException e) {
                f.delete();
                return;
            } catch (SoundFile.NoSound e) {
                err = "This video has no sound";
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "sound of a video", e);
                err = dir.getUsableSpace() < 50_000_000 ? "The tablet is full" : "Can't read this one";
            }
            if (err != null) f.delete();
            SendServer.Item i = item;
            String x = err;
            main.post(() -> {
                if (v.file != f) {
                    f.delete();
                    return;
                }
                v.item = i;
                v.err = x;
                pushVideos();
                push();
                if (phase.equals("waiting")) openWhenReady();
            });
        });
    }

    // ---- sending

    void send() {
        if (busy() || phase.equals("pairing") || !paired()) return;
        List<Video> go = new ArrayList<>();
        for (Video v : list) if (v.on && v.err == null) go.add(v);
        if (go.isEmpty() || !wifiReady()) return;
        if (server != null) finish("idle", null, null); // still saying goodbye after the last time
        going = go;
        for (Video v : going) {
            v.saved = 0;
            v.sent = false;
        }
        current = null;
        error = null;
        phase = "waiting";
        serviceOn(true);
        push();
        openWhenReady();
    }

    private void openWhenReady() {
        if (opening || !phase.equals("waiting")) return;
        List<SendServer.Item> items = new ArrayList<>();
        List<Video> good = new ArrayList<>();
        for (Video v : going) {
            if (v.err != null) continue;
            if (v.item == null) return;
            good.add(v);
            boolean twice = false; // the same video ticked twice (list and file picker) goes over once
            for (SendServer.Item i : items) twice |= i.id.equals(v.item.id);
            if (!twice) items.add(v.item);
        }
        going = good;
        if (items.isEmpty()) {
            finish("idle", "Nothing to send", "These videos have no sound I can read");
            return;
        }
        opening = true;
        link.open(prefs.getString("ssid", ""), prefs.getString("pass", ""), new Link.Listener() {
            @Override
            public void onOpen(InetAddress a) {
                if (!serve(a, unhex(prefs.getString("key", "")), items)) return;
                linkOpen = true;
                touch();
                push();
            }

            @Override
            public void onFail(String why) {
                finish("idle", "Didn't send", why);
            }
        });
    }

    private boolean serve(InetAddress a, byte[] key, List<SendServer.Item> items) {
        server = new SendServer(key, this);
        server.setItems(items);
        try {
            server.start(a, SendServer.PORT);
            return true;
        } catch (IOException e) {
            Log.w(TAG, "server", e);
            finish("idle", "Didn't work", "Close Sound Sender and try again");
            return false;
        }
    }

    /** Gives up when the watch hasn't shown itself for 10 minutes, so the Wi-Fi doesn't stay on. */
    private void touch() {
        lastSeen = SystemClock.elapsedRealtime();
        main.removeCallbacks(idle);
        main.postDelayed(idle, IDLE_MS);
    }

    private final Runnable idle = () -> {
        if (busy() && SystemClock.elapsedRealtime() - lastSeen >= IDLE_MS) finish("idle", "The watch didn't come", "Open Get sounds on it, then send again");
    };

    void stop() {
        if (busy()) finish("idle", null, null);
    }

    private void finish(String next, String head, String text) {
        main.removeCallbacks(idle);
        main.removeCallbacks(tick);
        link.close();
        if (server != null) server.stop();
        server = null;
        linkOpen = opening = false;
        code = null;
        error = head == null ? null : new String[]{head, text};
        phase = next;
        serviceOn(false);
        push();
    }

    private Video byItem(String id) {
        for (Video v : going) if (v.item != null && v.item.id.equals(id)) return v;
        return null;
    }

    @Override
    public void onFetch(SendServer.Item item) {
        main.post(() -> {
            Video v = byItem(item.id);
            if (v == null || !busy()) return;
            current = v;
            phase = "sending";
            touch();
            push();
        });
    }

    @Override
    public void onProgress(SendServer.Item item, long saved, boolean done) {
        main.post(() -> {
            if (!busy() || byItem(item.id) == null) return;
            phase = "sending";
            boolean all = true;
            for (Video v : going) {
                if (v.item.id.equals(item.id)) {
                    v.saved = done || v.sent ? v.item.bytes : saved;
                    v.sent |= done;
                    if (!done) current = v;
                }
                all &= v.sent;
            }
            touch();
            if (all) allSent();
            else push();
        });
    }

    private void allSent() {
        doneCount = going.size();
        doneName = going.get(doneCount - 1).name;
        doneMs = 0;
        for (Video v : going) {
            doneMs += v.ms;
            drop(v);
        }
        phase = "done";
        error = null;
        pushVideos();
        push();
        // A moment for the watch to say goodbye before its Wi-Fi goes away.
        main.removeCallbacks(idle);
        SendServer mine = server;
        main.postDelayed(() -> {
            if (server == mine && mine != null) finish(phase, null, null);
        }, 2000);
    }

    // ---- pairing

    private boolean paired() {
        return prefs.contains("key");
    }

    void pair() {
        if (busy() || phase.equals("pairing") || !wifiReady()) return;
        if (server != null) finish("idle", null, null);
        SecureRandom r = new SecureRandom();
        code = new int[]{r.nextInt(24), r.nextInt(24), r.nextInt(24), r.nextInt(24)};
        byte[] key = new byte[32];
        r.nextBytes(key);
        String ssid = "DIRECT-" + letters(r, 2) + "-SoundLock", pass = letters(r, 32);
        error = null;
        phase = "pairing";
        pairEnds = 0;
        push();
        opening = true;
        link.open(PAIR_NAME, String.format(Locale.ROOT, "sl%02d-%02d-%02d-%02d", code[0], code[1], code[2], code[3]), new Link.Listener() {
            @Override
            public void onOpen(InetAddress a) {
                if (!serve(a, key, new ArrayList<>())) return;
                server.startPairing(ssid, pass);
                pending = new String[]{ssid, pass, SendServer.hex(key)};
                pairEnds = SystemClock.elapsedRealtime() + PAIR_MS;
                tick.run();
            }

            @Override
            public void onFail(String why) {
                finish("idle", "Didn't pair", why);
            }
        });
    }

    private String[] pending;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!phase.equals("pairing")) return;
            if (SystemClock.elapsedRealtime() >= pairEnds) {
                finish("idle", "Time is up", "Tap Pair the watch to try again");
                return;
            }
            push();
            main.postDelayed(this, 1000);
        }
    };

    void cancelPair() {
        if (phase.equals("pairing")) finish("idle", null, null);
    }

    @Override
    public void onPaired() {
        main.post(() -> {
            if (!phase.equals("pairing") || pending == null) return;
            prefs.edit().putString("ssid", pending[0]).putString("pass", pending[1]).putString("key", pending[2]).apply();
            pending = null;
            main.removeCallbacks(tick);
            main.postDelayed(() -> {
                if (phase.equals("pairing")) finish("idle", "Watch is paired", "You can send sounds now");
            }, 1500);
        });
    }

    // ---- small things

    private boolean wifiReady() {
        WifiManager w = app.getSystemService(WifiManager.class);
        if (!w.isWifiEnabled()) {
            error = new String[]{"Wi-Fi is off", "Turn it on, then tap again"};
            push();
            if (screen != null) screen.wifiPanel();
            return false;
        }
        if (Build.VERSION.SDK_INT < 33 && !app.getSystemService(LocationManager.class).isLocationEnabled()) {
            error = new String[]{"Location is off", "This Android needs it on for Wi-Fi"};
            push();
            return false;
        }
        return true;
    }

    void refused() {
        error = new String[]{"Not allowed yet", "Allow nearby devices for the watch"};
        push();
    }

    private void serviceOn(boolean on) {
        Intent i = new Intent(app, SendService.class);
        if (on) app.startForegroundService(i);
        else SendService.stop(app);
    }

    private void push() {
        if (screen == null) return;
        try {
            JSONObject s = new JSONObject();
            s.put("phase", phase).put("paired", paired()).put("version", version()).put("noAccess", noAccess && list.isEmpty()).put("link", linkOpen);
            if (error != null) s.put("error", new JSONArray(error));
            if (phase.equals("pairing")) {
                s.put("code", new JSONArray(code));
                s.put("left", pairEnds == 0 ? 0 : Math.max(0, (pairEnds - SystemClock.elapsedRealtime() + 999) / 1000));
            }
            if (phase.equals("done")) s.put("name", doneName).put("count", doneCount).put("ms", doneMs);
            else if (busy()) {
                long saved = 0, total = 0, ms = 0;
                for (Video v : going) {
                    saved += v.saved;
                    total += v.item == null ? 0 : v.item.bytes;
                    ms += v.ms;
                }
                s.put("saved", saved).put("total", total).put("ms", ms).put("name", current == null ? going.isEmpty() ? "" : going.get(0).name : current.name);
            }
            screen.state(s.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void pushVideos() {
        if (screen == null) return;
        try {
            JSONArray a = new JSONArray();
            for (Video v : list) {
                JSONObject o = new JSONObject().put("id", v.id).put("name", v.name).put("ms", v.ms).put("on", v.on).put("ready", v.item != null)
                        .put("bytes", v.item == null ? 0 : v.item.bytes);
                if (v.err != null) o.put("err", v.err);
                a.put(o);
            }
            screen.videos(a.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private String version() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private static String letters(SecureRandom r, int n) {
        String all = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(all.charAt(r.nextInt(all.length())));
        return s.toString();
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    private static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(String s) {
        return SendServer.hex(sha().digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hash(File f) throws IOException {
        MessageDigest d = sha();
        byte[] b = new byte[65536];
        try (InputStream in = new FileInputStream(f)) {
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
        }
        return SendServer.hex(d.digest());
    }
}
