package com.glickshulem.soundlock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

/** Keeps a sound arriving while the screen is off. Its notification never shows a name. */
public class GetService extends Service {
    private static GetService one;
    /** If Android has not started it yet, it stops itself as soon as it does. */
    static void finished() { if (one != null) one.stopSelf(); }

    @Override public void onCreate() { super.onCreate(); one = this; }
    @Override public void onDestroy() { one = null; super.onDestroy(); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("get", "Getting sounds", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(2, new Notification.Builder(this, "get").setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Sound Lock")
            .setContentText("Getting sounds").setContentIntent(open).setOngoing(true).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (!Link.get(this).busy()) stopSelf();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
