package com.glickshulem.shiur;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The daily reminder: an alarm at the chosen time that shows a notification, then sets itself for tomorrow. */
public class Reminder extends BroadcastReceiver {
    private static final String FIRE = "com.glickshulem.shiur.REMIND";
    private static final String CH = "reminder";

    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Reminder.class).setAction(FIRE),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.cancel(pi);
        if (!Store.remOn(c)) return;
        Calendar t = Calendar.getInstance();
        t.set(Calendar.HOUR_OF_DAY, Store.remH(c)); t.set(Calendar.MINUTE, Store.remM(c));
        t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
        if (t.getTimeInMillis() <= System.currentTimeMillis() + 5000) t.add(Calendar.DAY_OF_YEAR, 1);
        // Not an "exact" alarm (that needs a special permission); Android may deliver it a few minutes late.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.getTimeInMillis(), pi);
    }

    @Override public void onReceive(Context c, Intent in) {
        if (!FIRE.equals(in.getAction())) { schedule(c); return; } // phone restarted or app updated
        schedule(c);
        PendingResult r = goAsync();
        new Thread(() -> {
            String line = "Tap to listen";
            try {
                String xml = Bridge.get(Bridge.FEED);
                int item = xml.indexOf("<item>");
                Matcher m = Pattern.compile("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", Pattern.DOTALL).matcher(xml);
                if (item >= 0 && m.find(item)) {
                    String t = m.group(1).trim();
                    Matcher s = Pattern.compile("^[^:|]*:\\s*(.*?)\\s*(?:\\|.*)?$").matcher(t);
                    line = (s.find() && !s.group(1).isEmpty() ? s.group(1) : t) + " is ready";
                }
            } catch (Exception ignored) {}
            show(c, line);
            r.finish();
        }).start();
    }

    private static void show(Context c, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Daily reminder", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(2, new Notification.Builder(c, CH)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Time for today's shiur")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build());
    }
}
