package com.glickshulem.soundsender;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;

/** Keeps the tablet awake enough to go on sending when the screen is off or another app is open. */
public final class SendService extends Service {
    private static boolean up;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;

    @SuppressWarnings("deprecation") // the newer low-latency mode only works while the screen is on
    @Override
    public void onCreate() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("send", "Sending", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "send").setSmallIcon(R.drawable.note).setContentTitle("Getting sounds to the watch")
                .setContentIntent(open).setOngoing(true).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SoundSender:send");
        wake.acquire(4 * 60 * 60 * 1000L);
        wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SoundSender:send");
        wifi.acquire();
        up = true;
        Core core = Core.get(this);
        if (!core.busy() && !core.preparing()) stopSelf(); // stopped before it was even up
    }

    /** Android kills an app that stops a service before it could show its notification, so then onCreate does it. */
    static void stop(Context c) {
        if (up) c.stopService(new Intent(c, SendService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        up = false;
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
