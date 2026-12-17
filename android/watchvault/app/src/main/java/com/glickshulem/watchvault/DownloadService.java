package com.glickshulem.watchvault;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/**
 * Downloads an app's APK in the background (foreground service with a notification), so it keeps going
 * when Watch Vault is closed or the screen goes off. Resumes from where it stopped (HTTP Range), retries
 * when the internet drops. When done: installs straight away if Watch Vault is open, else a "ready" notification.
 */
public class DownloadService extends Service {
    static final String CH = "downloads";
    static final int NOTE = 7, READY = 8;

    interface Listener { void onProgress(String id, int pct, long done, long total); void onReady(String id, File apk); void onFailed(String id, String msg); }
    static Listener listener;
    static volatile String runningId;

    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wake;
    private Thread worker;

    static void start(Context c, Store.App a) {
        Intent i = new Intent(c, DownloadService.class).putExtra("id", a.id).putExtra("name", a.name)
                .putExtra("url", Store.apkUrl(a)).putExtra("ver", a.newest);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static File apkFile(Context c, String id, String ver) { return new File(new File(c.getFilesDir(), "apks"), id + "-" + ver + ".apk"); }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        if (in == null || runningId != null) {
            if (runningId == null) stopSelf();
            return START_NOT_STICKY;
        }
        String id = in.getStringExtra("id"), name = in.getStringExtra("name"), url = in.getStringExtra("url"), ver = in.getStringExtra("ver");
        runningId = id;
        channel();
        Notification n = progressNote(name, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTE, n);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "watchvault:download");
        wake.acquire(60 * 60_000L);
        worker = new Thread(() -> run(id, name, url, ver));
        worker.start();
        return START_NOT_STICKY;
    }

    private void run(String id, String name, String url, String ver) {
        File f = apkFile(this, id, ver);
        File part = new File(f.getPath() + ".part");
        f.getParentFile().mkdirs();
        // old versions of any app are not needed any more
        File[] old = f.getParentFile().listFiles();
        if (old != null) for (File o : old) if (!o.getName().startsWith(id + "-" + ver)) o.delete();
        String error = null;
        if (!f.exists()) {
            int tries = 0;
            while (true) {
                try { fetch(url, part, name, id); part.renameTo(f); break; }
                catch (Exception e) {
                    tries++;
                    String m = e.getMessage();
                    if (m != null && m.startsWith("!")) { error = m.substring(1); break; }
                    if (tries >= 30) { error = "Download stopped. Check Wi-Fi and try again."; break; }
                    note(progressNote(name, -1, part.length(), 0));
                    try { Thread.sleep(Math.min(30_000, 2000L * tries)); } catch (InterruptedException ie) { error = "Stopped"; break; }
                }
            }
        }
        String fe = error;
        main.post(() -> {
            runningId = null;
            Listener l = listener;
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (fe != null) {
                if (l != null) l.onFailed(id, fe);
                else nm.notify(READY, simple("Couldn't download " + name, fe, null));
            } else if (l != null && MainActivity.visible) {
                l.onReady(id, f);
            } else {
                Intent open = new Intent(this, MainActivity.class).putExtra("install", id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                nm.notify(READY, simple(name + " is ready", "Tap to install", pi));
                if (l != null) l.onReady(id, null);
            }
            if (wake != null && wake.isHeld()) wake.release();
            stopForeground(true);
            stopSelf();
        });
    }

    private long lastNote;
    private void fetch(String url, File part, String name, String id) throws Exception {
        long have = part.exists() ? part.length() : 0;
        HttpURLConnection h = Store.open(url);
        h.setReadTimeout(45_000);
        if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
        int code = h.getResponseCode();
        if (code == 404) throw new IOException("!" + name + " is still being made. Try again in a few minutes.");
        if (code == 416) { return; }                              // already complete
        if (code != 200 && code != 206) throw new IOException("HTTP " + code);
        if (code == 200) have = 0;                                // server ignored Range: start over
        long len = h.getContentLengthLong(), total = len > 0 ? have + len : 0;
        try (InputStream in = h.getInputStream(); FileOutputStream o = new FileOutputStream(part, have > 0)) {
            byte[] buf = new byte[65536];
            int n;
            long done = have;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastNote > 700) {
                    lastNote = now;
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    long d = done, t = total;
                    note(progressNote(name, pct, done, total));
                    main.post(() -> { Listener l = listener; if (l != null) l.onProgress(id, pct, d, t); });
                }
            }
            if (total > 0 && done < total) throw new IOException("cut off");
        }
    }

    private void channel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(new NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW));
    }

    private void note(Notification n) { getSystemService(NotificationManager.class).notify(NOTE, n); }

    private Notification progressNote(String name, int pct, long done, long total) {
        Notification.Builder b = new Notification.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Downloading " + name).setOngoing(true).setOnlyAlertOnce(true).setColor(MainActivity.GOLD);
        if (pct < 0) b.setContentText("Waiting for internet…").setProgress(0, 0, true);
        else b.setContentText(pct + "% · " + mb(done) + (total > 0 ? " of " + mb(total) : "")).setProgress(100, pct, false);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        b.setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }

    private Notification simple(String title, String text, PendingIntent pi) {
        channel();
        Notification.Builder b = new Notification.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text).setAutoCancel(true).setColor(MainActivity.GOLD);
        if (pi != null) b.setContentIntent(pi);
        return b.build();
    }

    static String mb(long b) { return (b / 1048576) + " MB"; }

    @Override public void onDestroy() {
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
