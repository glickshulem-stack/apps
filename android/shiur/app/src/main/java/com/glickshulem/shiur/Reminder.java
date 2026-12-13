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
            int today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1; // Sunday = 0
            if ((Store.remDays(c) & (1 << today)) == 0) { r.finish(); return; } // Su turned this day off
            String line = "דריקט צו הערן", xml = null;
            try { xml = Bridge.get(Bridge.FEED); } catch (Exception ignored) {}
            // "Only when there's a new shiur": skip if the feed has no shiur for today (if the feed can't be read, remind anyway).
            if (xml != null && Store.remNew(c) && !hasToday(xml)) { r.finish(); return; }
            try { line = todayLine(c, xml == null ? "" : xml); } catch (Exception ignored) {}
            show(c, line);
            r.finish();
        }).start();
    }

    private static void show(Context c, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "טעגליכע דערמאנונג", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(2, new Notification.Builder(c, CH)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("צייט פארן היינטיגן שיעור")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build());
    }

    // ---- "פרשת מקץ · יום ה׳ · ל׳ כסלו" (Su picked this, 2026-12-10) ----
    private static final String[] DAY = { "יום א׳", "יום ב׳", "יום ג׳", "יום ד׳", "יום ה׳", "יום ו׳", "שבת קודש" };

    static String todayLine(Context c, String xml) {
        Calendar now = Calendar.getInstance();
        int today = now.get(Calendar.DAY_OF_WEEK) - 1; // Sunday = 0
        String parsha = null, newest = null;
        Matcher m = Pattern.compile("<item>.*?<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", Pattern.DOTALL).matcher(xml);
        org.json.JSONObject names;
        try { names = new org.json.JSONObject(Store.names(c)); } catch (Exception e) { names = new org.json.JSONObject(); }
        for (int n = 0; n < 8 && m.find(); n++) {
            String t = m.group(1).trim().replaceFirst("^[^:|]*:\\s*", "");
            String p = parshaHe(names, t);
            if (n == 0) newest = p;
            if (p != null && dayOf(t) == today) { parsha = p; break; }
        }
        if (parsha == null && today != 0) parsha = newest; // same week as the newest shiur
        StringBuilder b = new StringBuilder();
        if (parsha != null) b.append("פרשת ").append(parsha).append(" · ");
        b.append(DAY[today]).append(" · ").append(hebrewDate(now));
        return b.toString();
    }

    // Is there a shiur for today among the newest ones, posted in the last day and a half?
    static boolean hasToday(String xml) {
        int today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1;
        Matcher m = Pattern.compile("<item>.*?<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>.*?<pubDate>(.*?)</pubDate>", Pattern.DOTALL).matcher(xml);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US);
        for (int n = 0; n < 4 && m.find(); n++) {
            long age;
            try { age = System.currentTimeMillis() - f.parse(m.group(2).trim()).getTime(); } catch (Exception e) { age = 0; }
            if (age > 36L * 3600 * 1000) break;
            int d = dayOf(m.group(1));
            if (d == today || d == -1) return true;
        }
        return false;
    }

    // "Mikeitz, Day 5" -> 4 (Thursday); "Leil Shishi" -> 5; "Shabbos" -> 6; else -1
    private static int dayOf(String t) {
        Matcher d = Pattern.compile("\\bDay\\s*(\\d)", Pattern.CASE_INSENSITIVE).matcher(t);
        if (d.find()) return Integer.parseInt(d.group(1)) - 1;
        String l = t.toLowerCase();
        if (l.contains("shishi")) return 5;
        if (l.contains("shabbos") || l.contains("shabbat")) return 6;
        return -1;
    }

    private static String simple(String s) { return s.toLowerCase().replaceAll("[^a-z]", ""); }
    private static String skel(String s) { return simple(s).replaceAll("[aeiouyh]", "").replaceAll("(.)\\1+", "$1"); }

    // "Vayakhel-Pekudei, Day 1" -> "ויקהל-פקודי"
    private static String parshaHe(org.json.JSONObject names, String title) {
        String name = title;
        int comma = title.indexOf(',');
        if (comma >= 0) name = title.substring(0, comma);
        else {
            Matcher r = Pattern.compile("^(.*?)\\s+(?:Day|Leil|Erev|Motzei|Shabbos|Shabbat)\\b", Pattern.CASE_INSENSITIVE).matcher(title);
            if (r.find()) name = r.group(1);
        }
        name = name.replaceAll("\\s+I{1,3}$", "");
        StringBuilder out = new StringBuilder();
        for (String part : name.split("\\s*[-–—&/]\\s*")) {
            if (part.isEmpty()) continue;
            String he = names.optString(simple(part), null);
            if (he == null) {
                String k = skel(part);
                java.util.Iterator<String> it = names.keys();
                while (he == null && it.hasNext()) { String key = it.next(); if (k.length() > 1 && skel(key).equals(k)) he = names.optString(key, null); }
            }
            if (he == null) return null;
            if (out.length() > 0) out.append('-');
            out.append(he);
        }
        return out.length() > 0 ? out.toString() : null;
    }

    // "ל׳ כסלו"
    private static String hebrewDate(Calendar now) {
        android.icu.util.HebrewCalendar h = new android.icu.util.HebrewCalendar();
        h.setTimeInMillis(now.getTimeInMillis());
        int day = h.get(android.icu.util.Calendar.DAY_OF_MONTH), mon = h.get(android.icu.util.Calendar.MONTH), year = h.get(android.icu.util.Calendar.EXTENDED_YEAR);
        boolean leap = ((7 * year + 1) % 19) < 7;
        String[] months = { "תשרי", "חשון", "כסלו", "טבת", "שבט", "אדר א׳", leap ? "אדר ב׳" : "אדר", "ניסן", "אייר", "סיון", "תמוז", "אב", "אלול" };
        return letters(day) + " " + months[mon];
    }

    private static String letters(int n) {
        String[] ones = { "", "א", "ב", "ג", "ד", "ה", "ו", "ז", "ח", "ט" }, tens = { "", "י", "כ", "ל" };
        String s = n == 15 ? "טו" : n == 16 ? "טז" : tens[n / 10] + ones[n % 10];
        return s.length() > 1 ? s.substring(0, s.length() - 1) + "״" + s.substring(s.length() - 1) : s + "׳";
    }
}
