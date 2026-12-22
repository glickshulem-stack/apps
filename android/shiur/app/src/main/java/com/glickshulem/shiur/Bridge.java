package com.glickshulem.shiur;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** window.Shiur in the app's screens (apps/shiur/app.js). */
final class Bridge {
    static final String FEED = "https://anchor.fm/s/10b182c00/podcast/rss";
    static final String DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private final Activity a;
    private final WebView web;

    Bridge(Activity a, WebView web) { this.a = a; this.web = web; }

    private void js(String code) { a.runOnUiThread(() -> web.evaluateJavascript(code, null)); }

    private void send(String action, Intent extra) {
        Intent i = extra != null ? extra : new Intent();
        i.setClass(a, PlayerService.class).setAction(action);
        if (PlayerService.PLAY.equals(action) || PlayerService.PREP.equals(action)) a.startForegroundService(i);
        else if (PlayerService.live != null) a.startService(i);
    }

    /** Video playing or not: screen stays on and dims after 5 s (MainActivity). */
    @JavascriptInterface public void vidPlaying(boolean on) {
        a.runOnUiThread(() -> { if (a instanceof MainActivity) ((MainActivity) a).setVideoPlaying(on); });
    }

    /** Downloads the podcast feed, then calls onFeed(xml) or onFeedError(msg). */
    @JavascriptInterface public void loadFeed() {
        new Thread(() -> {
            try { js("onFeed(" + JSONObject.quote(get(FEED)) + ")"); }
            catch (Exception e) { js("onFeedError(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")"); }
        }).start();
    }

    static String get(String url) throws Exception { return get(url, "ChokLRebYoel-App"); }
    static String get(String url, String ua) throws Exception {
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", ua); c.setRequestProperty("Accept-Language", "en-US,en;q=0.9"); c.setRequestProperty("Cookie", "CONSENT=YES+1; SOCS=CAI");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { url = new URL(new URL(url), c.getHeaderField("Location")).toString(); c.disconnect(); continue; }
            if (code != 200) throw new Exception("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[16384]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                return out.toString("UTF-8");
            }
        }
        throw new Exception("Too many redirects");
    }

    /** A YouTube video's title (YouTube's public oEmbed), then calls onYtTitle(id, title). */
    @JavascriptInterface public void ytTitle(String id) {
        new Thread(() -> {
            String t = "";
            try { t = new JSONObject(get("https://www.youtube.com/oembed?format=json&url=" + Uri.encode("https://www.youtube.com/watch?v=" + id))).optString("title", ""); }
            catch (Exception ignored) {}
            js("onYtTitle(" + JSONObject.quote(id) + "," + JSONObject.quote(t) + ")");
        }).start();
    }

    /** YouTube search (fallback for old shiurim past the playlist's first 200): calls onYtSearch(key, [{id,title,ago}]). */
    @JavascriptInterface public void ytSearch(String key, String q) {
        new Thread(() -> {
            org.json.JSONArray out = new org.json.JSONArray();
            try {
                String html = get("https://www.youtube.com/results?hl=en&gl=US&search_query=" + Uri.encode(q), DESKTOP);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").matcher(html);
                while (m.find() && out.length() < 20) {
                    int from = m.end(), to = Math.min(html.length(), from + 4000);
                    String part = html.substring(from, to);
                    java.util.regex.Matcher t = java.util.regex.Pattern.compile("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(part);
                    java.util.regex.Matcher a = java.util.regex.Pattern.compile("\"publishedTimeText\":\\{\"simpleText\":\"([^\"]*)\"").matcher(part);
                    if (!t.find()) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", m.group(1));
                    o.put("title", new JSONObject("{\"t\":\"" + t.group(1) + "\"}").getString("t"));
                    o.put("ago", a.find() ? a.group(1) : "");
                    out.put(o);
                }
            } catch (Exception ignored) {}
            js("onYtSearch(" + JSONObject.quote(key) + "," + out + ")");
        }).start();
    }

    /** Opens a link outside the app (YouTube app or browser). */
    @JavascriptInterface public void openUrl(String url) {
        a.runOnUiThread(() -> { try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {} });
    }

    @JavascriptInterface public void play(String id, String url, String title, String sub) {
        Intent i = new Intent().putExtra("id", id).putExtra("url", url).putExtra("title", title).putExtra("sub", sub);
        send(PlayerService.PLAY, i);
    }
    @JavascriptInterface public void prep(String id, String url, String title, String sub, double ms) {
        send(PlayerService.PREP, new Intent().putExtra("id", id).putExtra("url", url).putExtra("title", title).putExtra("sub", sub).putExtra("ms", (long) ms));
    }
    /** This shiur has this video: find out how loud it is, so the audio can match. */
    @JavascriptInterface public void loudVideo(String id, String yt) { Loud.video(a.getApplicationContext(), id, yt); }
    @JavascriptInterface public void toggle() { send(PlayerService.TOGGLE, null); }
    @JavascriptInterface public void skip(int sec) { send(sec < 0 ? PlayerService.BACK : PlayerService.FWD, null); }
    @JavascriptInterface public void seekTo(double ms) { send(PlayerService.SEEK, new Intent().putExtra("ms", (long) ms)); }
    @JavascriptInterface public void setSpeed(double s) { Store.setSpeed(a, (float) s); send(PlayerService.SPEED, null); }
    @JavascriptInterface public void setPos(String id, double ms) { Store.savePos(a, id, (long) ms, 0); }

    @JavascriptInterface public String state() {
        PlayerService p = PlayerService.live;
        if (p != null) return p.state();
        return "{\"id\":null,\"pos\":0,\"dur\":0,\"playing\":false,\"speed\":" + Store.speed(a) + "}";
    }

    @JavascriptInterface public String marks() { return Store.marks(a); }
    @JavascriptInterface public void setDone(String id, boolean on) { Store.setDone(a, id, on); }
    @JavascriptInterface public void setDoneMany(String ids) { Store.setDoneMany(a, ids); }

    @JavascriptInterface public String reminder() {
        return "{\"on\":" + Store.remOn(a) + ",\"h\":" + Store.remH(a) + ",\"m\":" + Store.remM(a)
            + ",\"days\":" + Store.remDays(a) + ",\"onlyNew\":" + Store.remNew(a) + "}";
    }
    @JavascriptInterface public void setReminder(boolean on, int h, int m) { Store.setReminder(a, on, h, m); Reminder.schedule(a); }

    @JavascriptInterface public void setRemDays(int days, boolean onlyNew) { Store.setRemDays(a, days, onlyNew); }
    @JavascriptInterface public void setNames(String json) { Store.setNames(a, json); }

    @JavascriptInterface public void askNotify() {
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            a.runOnUiThread(() -> a.requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 7));
    }
}
