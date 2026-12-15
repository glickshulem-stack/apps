package com.glickshulem.watchvault;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** The list of watch apps (watch/apps.json) and the newest GitHub release of each. */
final class Store {
    static final String REPO = "glickshulem-stack/apps";
    static final String LIST_URL = "https://raw.githubusercontent.com/" + REPO + "/main/watch/apps.json";

    static final class App {
        String id, name, pkg, about, icon;
        String newest;        // newest released version, or null if none yet
    }

    static final List<App> apps = new ArrayList<>();
    static long checkedAt;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("vault", Context.MODE_PRIVATE); }

    /** Shows the last list right away, before the internet answers. */
    static void loadCached(Context c) {
        String s = prefs(c).getString("list", null);
        checkedAt = prefs(c).getLong("checked", 0);
        if (s != null) try { parse(new JSONObject(s)); } catch (Exception ignored) { }
    }

    /** Downloads the list and looks up each app's newest release. Runs off the main thread. */
    static void check(Context c) throws Exception {
        JSONObject list = new JSONObject(get(LIST_URL + "?t=" + System.currentTimeMillis()));
        JSONArray arr = list.getJSONArray("apps");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            a.put("newest", newestRelease(a.getString("id")));
            fetchIcon(c, a.getString("id"), a.optString("icon", null));
        }
        parse(list);
        checkedAt = System.currentTimeMillis();
        prefs(c).edit().putString("list", list.toString()).putLong("checked", checkedAt).apply();
    }

    private static void parse(JSONObject list) throws Exception {
        List<App> out = new ArrayList<>();
        JSONArray arr = list.getJSONArray("apps");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            App x = new App();
            x.id = a.getString("id");
            x.name = a.getString("name");
            x.pkg = a.getString("package");
            x.about = a.optString("about", "");
            x.icon = a.optString("icon", null);
            x.newest = a.isNull("newest") ? null : a.optString("newest", null);
            out.add(x);
        }
        synchronized (apps) { apps.clear(); apps.addAll(out); }
    }

    /** Tags <id>-v1.2.3 → highest version, or null. */
    static String newestRelease(String id) throws Exception {
        String json = get("https://api.github.com/repos/" + REPO + "/git/matching-refs/tags/" + id + "-v");
        JSONArray refs = new JSONArray(json);
        String best = null;
        String prefix = "refs/tags/" + id + "-v";
        for (int i = 0; i < refs.length(); i++) {
            String ref = refs.getJSONObject(i).getString("ref");
            if (!ref.startsWith(prefix)) continue;
            String v = ref.substring(prefix.length());
            if (!v.matches("[0-9.]+")) continue;
            if (best == null || compare(v, best) > 0) best = v;
        }
        return best;
    }

    static String apkUrl(App a) {
        return "https://github.com/" + REPO + "/releases/download/" + a.id + "-v" + a.newest + "/" + a.id + ".apk";
    }

    /** Installed version name, or null when the app is not on the watch. */
    static String installed(Context c, String pkg) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(pkg, 0);
            return p.versionName;
        } catch (PackageManager.NameNotFoundException e) { return null; }
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int num(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; } }

    static File iconFile(Context c, String id) { return new File(c.getFilesDir(), "icons/" + id + ".png"); }

    private static void fetchIcon(Context c, String id, String url) {
        if (url == null || url.isEmpty()) return;
        File f = iconFile(c, id);
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600_000) return;
        try {
            HttpURLConnection h = open(url);
            if (h.getResponseCode() != 200) return;
            f.getParentFile().mkdirs();
            File tmp = new File(f.getPath() + ".part");
            try (InputStream in = h.getInputStream(); FileOutputStream o = new FileOutputStream(tmp)) { copy(in, o, null, 0); }
            tmp.renameTo(f);
        } catch (Exception ignored) { }
    }

    interface Progress { void at(int percent); }

    /** Downloads the app's APK into the cache, reporting 0-100. */
    static File download(Context c, App a, Progress p) throws Exception {
        File dir = new File(c.getCacheDir(), "apks");
        dir.mkdirs();
        for (File old : dir.listFiles()) old.delete();
        File f = new File(dir, a.id + ".apk");
        HttpURLConnection h = open(apkUrl(a));
        int code = h.getResponseCode();
        if (code == 404) throw new IOException(a.name + " " + a.newest + " is still being made. Try again in a few minutes.");
        if (code != 200) throw new IOException("Download failed (" + code + ")");
        long len = h.getContentLengthLong();
        try (InputStream in = h.getInputStream(); FileOutputStream o = new FileOutputStream(f)) { copy(in, o, p, len); }
        return f;
    }

    static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(true);
        h.setRequestProperty("User-Agent", "WatchVault");
        return h;
    }

    static String get(String url) throws IOException {
        HttpURLConnection h = open(url);
        int code = h.getResponseCode();
        if (code == 403 || code == 429) throw new IOException("GitHub is busy. Try again in a few minutes.");
        if (code != 200) throw new IOException("Could not check (" + code + ")");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) { copy(in, b, null, 0); }
        return b.toString("UTF-8");
    }

    private static void copy(InputStream in, java.io.OutputStream o, Progress p, long len) throws IOException {
        byte[] buf = new byte[32768];
        long done = 0;
        int n, last = -1;
        while ((n = in.read(buf)) > 0) {
            o.write(buf, 0, n);
            done += n;
            if (p != null && len > 0) {
                int pct = (int) (done * 100 / len);
                if (pct != last) { last = pct; p.at(pct); }
            }
        }
    }
}
