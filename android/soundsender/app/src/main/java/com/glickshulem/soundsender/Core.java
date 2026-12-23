package com.glickshulem.soundsender;

import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

        void tick(String ids);

        void bluetoothOff();
    }

    private static final String TAG = "SoundSender";
    // Not in Android's public list, but Android sends it. Where it doesn't come, we just don't know about the hotspot.
    private static final String AP_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED", AP_STATE = "wifi_state";
    private static final int AP_DISABLING = 10, AP_DISABLED = 11;
    private static final long PAIR_MS = 600_000, IDLE_MS = 600_000;
    private static final int MOST = 1000;
    private static Core core;

    private static final class Video {
        String id, name;
        Uri uri;
        long ms, saved;
        boolean on, sent, own; // own = from Su's folders, not from the list of videos Android knows
        String err;
        SendServer.Item item;
        volatile File file;
        volatile long at; // how much of the sound is taken out, in ms
    }

    final Map<String, Uri> uris = new ConcurrentHashMap<>();
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService takers = Executors.newFixedThreadPool(3); // three videos at a time
    private final SharedPreferences prefs;
    private final File dir;
    private final List<Video> list = new ArrayList<>();
    private List<Video> going = new ArrayList<>();
    private Screen screen;
    private SendServer server;
    private Pairing pairing;
    private final Ready ready = new Ready();
    private String phase = "idle", doneName = "";
    private String[] error;
    private boolean linkOpen, noAccess, hotspotOff;
    private boolean serviceUp;
    private Address where; // where the watch can reach the tablet, while the server is open
    private boolean hinting;
    private long askedAt; // the watch's last request
    private long movedAt; // the last time the watch had more than before
    private long tookAt, tookFrom; // when the taking out began, and how much was done by then
    private int[] code;
    private String step = ""; // while pairing: "", "here" or "wrong"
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
        dir = new File(app.getFilesDir(), "sounds");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        BroadcastReceiver hotspot = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int state = i.getIntExtra(AP_STATE, -1);
                hotspotOff = state == AP_DISABLING || state == AP_DISABLED;
                push();
            }
        };
        IntentFilter changed = new IntentFilter(AP_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(hotspot, changed, Context.RECEIVER_EXPORTED);
        else app.registerReceiver(hotspot, changed);
    }

    void screen(Screen s) {
        screen = s;
        pushVideos();
        push();
    }

    boolean busy() {
        return phase.equals("waiting") || phase.equals("sending");
    }

    boolean pairing() {
        return phase.equals("pairing");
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
        for (Video v : list) if (v.own) next.add(v);
        for (Video f : found) {
            Video same = null;
            for (Video v : list) if (v.id.equals(f.id)) same = v;
            if (same == null || !same.own) next.add(same == null ? f : same);
        }
        for (Video v : list) if (!next.contains(v)) drop(v);
        list.clear();
        list.addAll(next);
        uris.clear();
        for (Video v : list) uris.put(v.id, v.uri);
        pushVideos();
        push();
    }

    /** Videos from the tablet's file manager: they go on top of the picking screen, already ticked. */
    void fromFiles(List<Uri> chosen) {
        worker.execute(() -> {
            List<Video> add = new ArrayList<>();
            for (Uri u : chosen) {
                String name = null;
                try (Cursor c = app.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) name = c.getString(0);
                } catch (RuntimeException e) {
                    Log.w(TAG, "name", e);
                }
                Video v = video(u, name, length(u));
                v.own = true;
                add.add(v);
            }
            main.post(() -> {
                if (busy()) return;
                Set<String> ids = new LinkedHashSet<>();
                int at = 0;
                for (Video v : add) {
                    if (!ids.add(v.id) || find(v.id) != null) continue;
                    list.add(at++, v);
                    uris.put(v.id, v.uri);
                }
                pushVideos();
                push();
                if (screen != null) screen.tick(String.join(",", ids));
            });
        });
    }

    private long length(Uri u) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(app, u);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (RuntimeException e) {
            Log.w(TAG, "length", e);
            return 0;
        } finally {
            try {
                r.release();
            } catch (IOException e) {
                // nothing to do
            }
        }
    }

    private Video find(String id) {
        for (Video v : list) if (v.id.equals(id)) return v;
        return null;
    }

    /** The videos ticked on the picking screen, all at once. What was ticked before and isn't any more goes away again. */
    void choose(Set<String> ids) {
        if (busy()) return;
        clearDone();
        error = null;
        if (!preparing()) tookAt = 0;
        for (Video v : list) {
            boolean want = ids.contains(v.id);
            if (want && (!v.on || v.err != null)) {
                v.on = true;
                prepare(v);
            } else if (!want && v.on) drop(v);
        }
        service();
        pushVideos();
        push();
    }

    /** Taking the sound out of something right now. */
    boolean preparing() {
        for (Video v : list) if (v.on && v.item == null && v.err == null) return true;
        return false;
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
        v.at = 0;
        main.removeCallbacks(percent);
        main.postDelayed(percent, 300);
        File f = new File(dir, v.id + "-" + (++files) + ".m4a");
        v.file = f;
        takers.execute(() -> {
            SendServer.Item item = null;
            String err = null;
            try {
                if (v.file != f) throw new CancellationException();
                SoundFile.make(app, v.uri, f, new SoundFile.Stop() {
                    @Override
                    public boolean now() {
                        return v.file != f;
                    }

                    @Override
                    public void at(long us) {
                        if (v.file == f) v.at = us / 1000;
                    }
                });
                String sum = hash(f);
                item = new SendServer.Item(sum.substring(0, 16), v.name, v.ms, f, sum);
            } catch (CancellationException e) {
                f.delete();
                return;
            } catch (SoundFile.NoSound e) {
                err = "It has no sound";
            } catch (SoundFile.Unknown e) {
                Log.w(TAG, "sound of a video", e);
                err = full() ? "The tablet is full" : "Can't read its sound" + kind(e.kind);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "sound of a video", e);
                err = full() ? "The tablet is full" : "Can't open this video";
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
                service();
                pushVideos();
                push();
                if (phase.equals("waiting")) openWhenReady();
            });
        });
    }

    private boolean full() {
        return dir.getUsableSpace() < 50_000_000;
    }

    /** The name people know a kind of sound by. */
    private static String kind(String mime) {
        String k = mime.contains("dts") ? "DTS" : mime.contains("ac3") || mime.contains("ac4") || mime.contains("true-hd") ? "Dolby" : mime.substring(mime.indexOf('/') + 1);
        return k.isEmpty() ? "" : " (" + k + ")";
    }

    /** Moves the percentage while sounds are being taken out. */
    private final Runnable percent = new Runnable() {
        @Override
        public void run() {
            push();
            if (preparing()) main.postDelayed(this, 300);
        }
    };

    /** The one whose time the watch shows: the first that is being worked on. */
    private Video working() {
        for (Video v : list) if (v.on && v.item == null && v.err == null && v.at > 0) return v;
        return null;
    }

    /** Seconds to go, or -1 while that can't be said yet. */
    private long secondsLeft() {
        long[] d = amount();
        long now = SystemClock.elapsedRealtime();
        if (tookAt == 0) {
            tookAt = now;
            tookFrom = d[0];
        }
        long time = now - tookAt, did = d[0] - tookFrom;
        return time < 6000 || did <= 0 ? -1 : (d[1] - d[0]) * time / did / 1000;
    }

    private int percent() {
        long[] d = amount();
        return d[1] == 0 ? 0 : (int) Math.min(99, d[0] * 100 / d[1]);
    }

    /** Sound taken out and sound in all, in ms. */
    private long[] amount() {
        long at = 0, all = 0;
        for (Video v : list) {
            if (!v.on || v.err != null) continue;
            long ms = Math.max(1, v.ms);
            all += ms;
            at += v.item != null ? ms : Math.min(ms, v.at);
        }
        return new long[]{at, all};
    }

    // ---- sending

    void send() {
        if (busy() || phase.equals("pairing") || !paired()) return;
        List<Video> go = new ArrayList<>();
        for (Video v : list) {
            if (!v.on || v.err != null) continue;
            if (v.item == null) return; // first the sound, then the watch
            go.add(v);
        }
        if (go.isEmpty()) return;
        if (server != null) finish("idle", null, null); // still saying goodbye after the last time
        going = go;
        for (Video v : going) {
            v.saved = 0;
            v.sent = false;
        }
        current = null;
        error = null;
        phase = "waiting";
        service();
        push();
        openWhenReady();
    }

    private void openWhenReady() {
        if (linkOpen || !phase.equals("waiting")) return;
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
        server = new SendServer(unhex(prefs.getString("key", "")), this);
        server.setItems(items);
        try {
            server.start(null, SendServer.PORT); // every address: only Android knows which one the hotspot has
        } catch (IOException e) {
            Log.w(TAG, "server", e);
            finish("idle", "Didn't work", "Close Sound Sender and try again");
            return;
        }
        linkOpen = true;
        askedAt = movedAt = 0;
        where = null;
        hinting = false;
        look.run();
        touch();
        push();
    }

    /**
     * Every 2 seconds while the server is open. The hint carries the tablet's address, so it starts again when that changes,
     * and it is quiet while the watch is asking: Bluetooth and Wi-Fi share the air.
     */
    private final Runnable look = new Runnable() {
        @Override
        public void run() {
            if (!linkOpen) return;
            Address now = Address.now(app);
            boolean moved = now == null ? where != null : where == null || !Arrays.equals(now.hint(), where.hint());
            boolean quiet = askedAt != 0 && SystemClock.elapsedRealtime() - askedAt < 10_000;
            where = now;
            if (hinting && (quiet || moved)) {
                ready.close();
                hinting = false;
            }
            if (!hinting && !quiet) {
                ready.open(app, now);
                hinting = true;
            }
            push();
            main.postDelayed(this, 2000);
        }
    };

    @Override
    public void onAsk() {
        main.post(() -> {
            askedAt = SystemClock.elapsedRealtime();
            if (!hinting) return;
            ready.close();
            hinting = false;
        });
    }

    /** Gives up when the watch hasn't shown itself for 10 minutes, so the tablet can sleep again. */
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
        main.removeCallbacks(look);
        ready.close();
        hinting = false;
        if (pairing != null) pairing.close();
        pairing = null;
        if (server != null) server.stop();
        server = null;
        linkOpen = false;
        code = null;
        error = head == null ? null : new String[]{head, text};
        phase = next;
        service();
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
            if (!phase.equals("sending")) movedAt = SystemClock.elapsedRealtime();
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
                    if (done || saved > v.saved) movedAt = SystemClock.elapsedRealtime();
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
        // A moment for the watch to say goodbye before the server goes away.
        main.removeCallbacks(idle);
        SendServer mine = server;
        main.postDelayed(() -> {
            if (server == mine && mine != null) finish(phase, null, null);
        }, 2000);
    }

    // ---- pairing

    private boolean paired() {
        return prefs.contains("key") && prefs.contains("name");
    }

    /** Su typed in the name and password of the tablet's Mobile Hotspot. Android lets no app read them. */
    void hotspot(String name, String password) {
        prefs.edit().putString("name", name).putString("password", password).apply();
        push();
    }

    void pair() {
        String name = prefs.getString("name", "");
        if (busy() || phase.equals("pairing") || !prefs.contains("name")) return;
        if (!Pairing.bluetoothOn(app)) {
            error = new String[]{"Bluetooth is off", "Turn it on, then tap again"};
            push();
            if (screen != null) screen.bluetoothOff();
            return;
        }
        if (server != null) finish("idle", null, null);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        code = newCode();
        error = null;
        phase = "pairing";
        step = "";
        pairEnds = 0;
        push();
        String gift = "{\"v\":2,\"ssid\":" + SendServer.quote(name) + ",\"pass\":" + SendServer.quote(prefs.getString("password", "")) + ",\"key\":\"" + SendServer.hex(key) + "\"}";
        pairing = new Pairing(app, words(code), gift, new Pairing.Listener() {
            @Override
            public void onReady() {
                pairEnds = SystemClock.elapsedRealtime() + PAIR_MS;
                tick.run();
            }

            @Override
            public void onHere(boolean here) {
                if (here) step = "here";
                else if (step.equals("here")) step = "";
                push();
            }

            @Override
            public void onWrong() {
                step = "wrong";
                push();
            }

            @Override
            public void onTooManyWrong() {
                code = newCode();
                pairing.newCode(words(code));
                push();
            }

            @Override
            public void onPaired() {
                prefs.edit().putString("key", SendServer.hex(key)).apply();
                finish("idle", "Watch is paired", "You can send sounds now");
            }

            @Override
            public void onFail(String why) {
                finish("idle", "Didn't pair", why);
            }
        });
        pairing.open();
    }

    private static int[] newCode() {
        SecureRandom r = new SecureRandom();
        int[] c = new int[4];
        for (int i = 0; i < 4; i++) c[i] = 1 + r.nextInt(23); // never 0: the watch's windows start at 00, so there would be nothing to turn
        return c;
    }

    private static String words(int[] c) {
        return String.format(Locale.ROOT, "%02d-%02d-%02d-%02d", c[0], c[1], c[2], c[3]);
    }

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

    // ---- small things

    void refused() {
        error = new String[]{"Not allowed yet", "Allow nearby devices for the watch"};
        push();
    }

    /** Keeps the app going with the screen off, as long as there is something to do. */
    private void service() {
        if (busy() || preparing()) {
            if (!serviceUp) app.startForegroundService(new Intent(app, SendService.class));
            serviceUp = true;
        } else {
            if (serviceUp) SendService.stop(app);
            serviceUp = false;
        }
    }

    private void push() {
        if (screen == null) return;
        try {
            JSONObject s = new JSONObject();
            s.put("phase", phase).put("paired", paired()).put("version", version()).put("noAccess", noAccess && list.isEmpty()).put("link", linkOpen)
                    .put("hotspot", prefs.getString("name", "")).put("typed", prefs.contains("name")).put("apOff", hotspotOff && Address.now(app) == null).put("percent", percent());
            if (preparing()) {
                long[] d = amount();
                s.put("sound", Math.max(0, d[1] - d[0])); // how much sound still has to be taken out, in ms
                Video w = working();
                s.put("togo", secondsLeft());
                if (w != null) s.put("work", w.name);
            }
            String guess = Settings.Global.getString(app.getContentResolver(), Settings.Global.DEVICE_NAME);
            if (guess != null) s.put("guess", guess); // most hotspots are named after the tablet
            if (error != null) s.put("error", new JSONArray(error));
            if (phase.equals("pairing")) {
                s.put("code", new JSONArray(code)).put("step", step);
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
                if (where != null) s.put("where", where.kind == Address.HOTSPOT ? "hotspot" : "wifi");
                if (phase.equals("sending") && server != null && SystemClock.elapsedRealtime() - movedAt > 20_000)
                    s.put("stuck", true).put("given", server.given()).put("tries", server.tries());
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
