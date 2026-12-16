package com.glickshulem.quillwatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.IBinder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Whole books saved on the watch (files/books/<book>/<chapter path>), so they play without streaming.
 * Runs as a foreground service only while something is downloading, then stops itself.
 */
public class Downloads extends Service {
    static final List<String> queue = new ArrayList<>();   // book ids waiting
    static volatile String current;                         // book downloading now
    static volatile float progress;                         // 0..1 of the current book
    static volatile String note = "";                       // e.g. "Waiting for Wi-Fi"
    static Runnable onChange;
    static volatile String cancelled;                       // removed while downloading                               // the screen refreshes itself with this

    static File dir(Context c, String book) { return new File(new File(c.getFilesDir(), "books"), safe(book)); }
    static String safe(String s) { return s.replaceAll("[^A-Za-z0-9._ -]", "_"); }
    static File file(Context c, String book, String path) { return new File(dir(c, book), path); }

    static boolean isDownloaded(Context c, Library.Book b) {
        for (Library.Chapter ch : b.chapters) if (!file(c, b.id, ch.audio).exists()) return false;
        return !b.chapters.isEmpty();
    }
    static boolean isWaiting(String id) { synchronized (queue) { return queue.contains(id) || id.equals(current); } }

    static long size(Context c, String book) { return size(dir(c, book)); }
    private static long size(File f) {
        if (f.isFile()) return f.length();
        long n = 0; File[] l = f.listFiles(); if (l != null) for (File x : l) n += size(x); return n;
    }
    static void remove(Context c, String book) {
        synchronized (queue) { queue.remove(book); }
        if (book.equals(current)) cancelled = book;
        del(dir(c, book));
        changed();
    }
    private static void del(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) del(x); f.delete(); }

    static void add(Context c, String book) {
        if (book.equals(cancelled)) cancelled = null;
        synchronized (queue) { if (!queue.contains(book) && !book.equals(current)) queue.add(book); }
        Intent i = new Intent(c, Downloads.class);
        c.startForegroundService(i);
        changed();
    }

    static void changed() { Runnable r = onChange; if (r != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(r); }

    // ---------- the service ----------
    private Thread worker;

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("dl", "Downloads", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "dl").setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Saving books on the watch").setOngoing(true).build();
        if (android.os.Build.VERSION.SDK_INT >= 34) startForeground(7, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(7, n);
        if (worker == null || !worker.isAlive()) { worker = new Thread(this::work); worker.start(); }
        return START_NOT_STICKY;
    }

    private void work() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network wifi = null;
        ConnectivityManager.NetworkCallback cb = null;
        try {
            // big files: ask the watch for its fast Wi-Fi instead of the slow Bluetooth link to the phone
            final Network[] got = {null};
            final CountDownLatch ready = new CountDownLatch(1);
            cb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network nw) { got[0] = nw; ready.countDown(); }
            };
            cm.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb);
            boolean wifiOnly = Net.prefs(this).getBoolean("wifiOnly", false);
            if (wifiOnly) { note = "Waiting for Wi-Fi"; changed(); }
            ready.await(wifiOnly ? 120 : 12, TimeUnit.SECONDS);
            wifi = got[0];
            if (wifi == null && wifiOnly) { note = "No Wi-Fi. Turn on Wi-Fi and try again."; synchronized (queue) { queue.clear(); } changed(); return; }
            note = "";
            while (true) {
                String id;
                synchronized (queue) { if (queue.isEmpty()) break; id = queue.remove(0); }
                current = id; progress = 0; changed();
                try { downloadBook(id, wifi); } catch (Exception e) { note = "Stopped: " + (e.getMessage() == null ? "network" : e.getMessage()); }
                current = null; changed();
            }
        } catch (Exception ignored) {
        } finally {
            if (cb != null) try { cm.unregisterNetworkCallback(cb); } catch (Exception ignored) {}
            current = null;
            changed();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void downloadBook(String id, Network wifi) throws Exception {
        Library.Book b = Library.find(id);
        if (b == null) return;
        String key = Net.key(this, false);
        if (key == null) throw new Exception("not signed in");
        double total = 0, done = 0;
        for (Library.Chapter c : b.chapters) total += Math.max(1, c.duration);
        for (Library.Chapter c : b.chapters) {
            if (!queueStillWants(id)) return;
            File f = file(this, id, c.audio);
            if (!f.exists()) {
                f.getParentFile().mkdirs();
                File part = new File(f.getPath() + ".part");
                URL url = new URL(Net.fileUrl(key, id, c.audio));
                HttpURLConnection h = (HttpURLConnection) (wifi != null ? wifi.openConnection(url) : url.openConnection());
                h.setConnectTimeout(20000); h.setReadTimeout(30000);
                long have = part.exists() ? part.length() : 0;
                if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
                int code = h.getResponseCode();
                if (code == 401) { key = Net.key(this, true); h.disconnect(); throw new Exception("try again"); }
                if (code != 200 && code != 206) { h.disconnect(); throw new Exception("website said " + code); }
                boolean append = code == 206;
                long len = h.getContentLengthLong() + (append ? have : 0);
                try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                    byte[] buf = new byte[64 * 1024]; int n; long got = append ? have : 0; long lastNote = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n); got += n;
                        if (len > 0 && System.currentTimeMillis() - lastNote > 700) {
                            progress = (float) ((done + Math.max(1, c.duration) * got / (double) len) / total);
                            changed(); lastNote = System.currentTimeMillis();
                        }
                    }
                }
                h.disconnect();
                part.renameTo(f);
            }
            done += Math.max(1, c.duration);
            progress = (float) (done / total);
            changed();
        }
    }

    // the user may tap Remove while it downloads
    private boolean queueStillWants(String id) { if (id.equals(cancelled)) { cancelled = null; del(dir(this, id)); return false; } return true; }

    @Override public IBinder onBind(Intent i) { return null; }
}
