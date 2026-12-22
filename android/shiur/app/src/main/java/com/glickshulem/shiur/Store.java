package com.glickshulem.shiur;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** Where each shiur stopped (pos, ms), how long it is (dur, ms) and which are finished (done).
 *  Kept on the device here so the player service can save them even while the screen is off. */
final class Store {
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("shiur", Context.MODE_PRIVATE); }

    private static JSONObject obj(Context c, String key) {
        try { return new JSONObject(p(c).getString(key, "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    private static void put(Context c, String key, JSONObject o) { p(c).edit().putString(key, o.toString()).apply(); }

    static synchronized long pos(Context c, String id) { return obj(c, "pos").optLong(id, 0); }

    static synchronized void savePos(Context c, String id, long pos, long dur) {
        if (id == null) return;
        JSONObject o = obj(c, "pos");
        try { o.put(id, pos); } catch (Exception ignored) {}
        put(c, "pos", o);
        if (dur > 0) { JSONObject d = obj(c, "dur"); try { d.put(id, dur); } catch (Exception ignored) {} put(c, "dur", d); }
    }

    static synchronized void setDone(Context c, String id, boolean on) {
        JSONObject d = obj(c, "done");
        if (on) { try { d.put(id, 1); } catch (Exception ignored) {} JSONObject o = obj(c, "pos"); o.remove(id); put(c, "pos", o); }
        else d.remove(id);
        put(c, "done", d);
    }

    static synchronized void setDoneMany(Context c, String jsonIds) {
        try {
            JSONArray a = new JSONArray(jsonIds);
            JSONObject d = obj(c, "done"), o = obj(c, "pos");
            for (int i = 0; i < a.length(); i++) { d.put(a.getString(i), 1); o.remove(a.getString(i)); }
            put(c, "done", d); put(c, "pos", o);
        } catch (Exception ignored) {}
    }

    static synchronized String marks(Context c) {
        JSONObject m = new JSONObject();
        try { m.put("pos", obj(c, "pos")); m.put("dur", obj(c, "dur")); m.put("done", obj(c, "done")); } catch (Exception ignored) {}
        return m.toString();
    }

    // The shiur in the player, so a headphone press can bring it back after Android closed the app.
    static void setLast(Context c, String id, String url, String title, String sub) {
        p(c).edit().putString("lastId", id).putString("lastUrl", url).putString("lastTitle", title).putString("lastSub", sub).apply();
    }
    static void clearLast(Context c) { p(c).edit().remove("lastId").apply(); }
    static String last(Context c, String what) { return p(c).getString("last" + what, null); }

    static float speed(Context c) { return p(c).getFloat("speed", 1f); }
    static void setSpeed(Context c, float s) { p(c).edit().putFloat("speed", s).apply(); }

    static boolean remOn(Context c) { return p(c).getBoolean("remOn", false); }
    static int remH(Context c) { return p(c).getInt("remH", 20); }
    static int remM(Context c) { return p(c).getInt("remM", 0); }
    static int remDays(Context c) { return p(c).getInt("remDays", 63); } // bit per weekday, Sunday = 1; default Sunday-Friday
    static boolean remNew(Context c) { return p(c).getBoolean("remNew", false); }
    static void setRemDays(Context c, int days, boolean onlyNew) { p(c).edit().putInt("remDays", days).putBoolean("remNew", onlyNew).apply(); }
    static void setReminder(Context c, boolean on, int h, int m) {
        p(c).edit().putBoolean("remOn", on).putInt("remH", h).putInt("remM", m).apply();
    }

    // Parsha names (English spelling, simplified -> Hebrew letters), sent by the app for the reminder.
    static String names(Context c) { return p(c).getString("names", "{}"); }
    static void setNames(Context c, String json) { p(c).edit().putString("names", json).apply(); }
}
