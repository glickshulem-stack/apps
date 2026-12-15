package com.glickshulem.quillwatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Sign-in and website calls. All methods block: call them off the main thread. */
final class Net {
    static final String SITE = "https://read.quillsong-books.workers.dev";
    static final String API_KEY = "AIzaSyC9HRHjPw7WebTY-6OaRipAcC5rtNMH8dA";   // public web key of Firebase app-vault-962b9 (same as the website)
    static final String PROJECT = "app-vault-962b9";
    static final String WATCH_NAME = "Su's watch";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("qs", Context.MODE_PRIVATE); }

    static final class Resp { int code; String body; }

    static Resp http(String method, String url, String auth, String type, String body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        if ("PATCH".equals(method)) { h.setRequestMethod("POST"); h.setRequestProperty("X-HTTP-Method-Override", "PATCH"); }
        else h.setRequestMethod(method);
        if (auth != null) h.setRequestProperty("Authorization", "Bearer " + auth);
        if (body != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", type);
            try (OutputStream o = h.getOutputStream()) { o.write(body.getBytes("UTF-8")); }
        }
        Resp r = new Resp();
        r.code = h.getResponseCode();
        InputStream in = r.code < 400 ? h.getInputStream() : h.getErrorStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); in.close(); }
        r.body = b.toString("UTF-8");
        h.disconnect();
        return r;
    }

    /** A fresh Firebase ID token for this watch (makes the anonymous account the first time). */
    static String idToken(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        String refresh = p.getString("refresh", null);
        if (refresh == null) {
            Resp r = http("POST", "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY, null,
                    "application/json", "{\"returnSecureToken\":true}");
            if (r.code != 200) throw new Exception("Sign-in failed (" + r.code + ")");
            JSONObject j = new JSONObject(r.body);
            p.edit().putString("refresh", j.getString("refreshToken")).putString("uid", j.getString("localId")).apply();
            return j.getString("idToken");
        }
        Resp r = http("POST", "https://securetoken.googleapis.com/v1/token?key=" + API_KEY, null,
                "application/x-www-form-urlencoded", "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"));
        if (r.code != 200) throw new Exception("Sign-in failed (" + r.code + ")");
        return new JSONObject(r.body).getString("id_token");
    }

    /** Ask Su to let this watch in: readers/{uid} with status pending (same as the website's join form). */
    static void askToJoin(Context c) throws Exception {
        String tok = idToken(c);
        String uid = prefs(c).getString("uid", "");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String device = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        if (device.length() > 60) device = device.substring(0, 60);
        JSONObject fields = new JSONObject()
                .put("name", new JSONObject().put("stringValue", WATCH_NAME))
                .put("note", new JSONObject().put("stringValue", "Quillsong Watch app"))
                .put("device", new JSONObject().put("stringValue", device))
                .put("status", new JSONObject().put("stringValue", "pending"))
                .put("created", new JSONObject().put("timestampValue", f.format(new Date())));
        Resp r = http("PATCH", "https://firestore.googleapis.com/v1/projects/" + PROJECT + "/databases/(default)/documents/readers/" + uid,
                tok, "application/json", new JSONObject().put("fields", fields).toString());
        if (r.code != 200) throw new Exception("Could not send the request (" + r.code + ")");
        prefs(c).edit().putBoolean("asked", true).apply();
    }

    /** Website key (14 days). Returns status: approved / pending / declined / none. Stores the key when approved. */
    static String session(Context c) throws Exception {
        Resp r = http("POST", SITE + "/api/session", idToken(c), null, null);
        if (r.code != 200) throw new Exception("Website said " + r.code);
        JSONObject j = new JSONObject(r.body);
        String status = j.optString("status", "none");
        if ("approved".equals(status)) {
            prefs(c).edit().putString("key", j.getString("key"))
                    .putLong("keyAt", System.currentTimeMillis()).putBoolean("asked", true).apply();
        }
        return status;
    }

    /** The stored key, renewed when older than 10 days (keys last 14). Null if not approved. */
    static String key(Context c, boolean force) throws Exception {
        SharedPreferences p = prefs(c);
        String k = p.getString("key", null);
        if (k != null && !force && System.currentTimeMillis() - p.getLong("keyAt", 0) < 10L * 86400000L) return k;
        if (p.getString("refresh", null) == null) return null;
        return "approved".equals(session(c)) ? p.getString("key", null) : null;
    }

    /** The library list (index.json). */
    static String books(Context c) throws Exception {
        String k = key(c, false);
        if (k == null) throw new Exception("Not approved yet");
        Resp r = http("GET", SITE + "/api/books?k=" + URLEncoder.encode(k, "UTF-8"), null, null, null);
        if (r.code == 401) {
            k = key(c, true);
            if (k == null) throw new Exception("Not approved");
            r = http("GET", SITE + "/api/books?k=" + URLEncoder.encode(k, "UTF-8"), null, null, null);
        }
        if (r.code != 200) throw new Exception("Website said " + r.code);
        return r.body;
    }

    static String fileUrl(String key, String book, String path) {
        try {
            // %20 for spaces: the website decodes with decodeURIComponent, which leaves "+" as a plus sign
            StringBuilder s = new StringBuilder(SITE).append("/f/").append(URLEncoder.encode(book, "UTF-8").replace("+", "%20"));
            for (String part : path.split("/")) s.append('/').append(URLEncoder.encode(part, "UTF-8").replace("+", "%20"));
            return s.append("?k=").append(URLEncoder.encode(key, "UTF-8")).toString();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static byte[] bytes(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(20000);
        if (h.getResponseCode() != 200) { h.disconnect(); return null; }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); }
        h.disconnect();
        return b.toByteArray();
    }
}
