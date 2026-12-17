package com.glickshulem.watchbrowser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.ScreenLength;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

/** Tiny watch browser: start screen (search + saved sites list) and a full-screen page with a gold ☰ menu. */
public class MainActivity extends Activity {
    static final int BG = 0xff0f1626, CARD = 0xff172136, INPUT = 0xff1f2b43, TEXT = 0xfff1f3f8,
            MUTED = 0xffa8b2c7, GOLD = 0xffd4a64a, GOLD_LT = 0xfff3d58f;

    FrameLayout root;
    ScrollView home;
    LinearLayout list;
    static GeckoRuntime runtime;
    GeckoView web;
    GeckoSession session;
    String curUrl, curTitle;
    boolean canBack;
    TextView status;
    View menuBtn;
    FrameLayout menu;
    SharedPreferences prefs;
    float dp;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("b", MODE_PRIVATE);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        buildHome();
        setContentView(root);
        home.requestFocus();
    }

    int px(float d) { return Math.round(d * dp); }

    GradientDrawable round(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        if (stroke != 0) g.setStroke(px(2), stroke);
        g.setCornerRadius(px(radius));
        return g;
    }

    // ---------- start screen ----------
    void buildHome() {
        home = new ScrollView(this);
        home.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int side = px(26);
        col.setPadding(side, px(14), side, px(60));

        TextView label = new TextView(this);
        label.setText("Browser " + versionName());
        label.setTextColor(MUTED);
        label.setTextSize(10);
        label.setGravity(Gravity.CENTER);
        col.addView(label);

        EditText search = new EditText(this);
        search.setHint("🔍 Search or say a site 🎤");
        search.setHintTextColor(MUTED);
        search.setTextColor(TEXT);
        search.setTextSize(14);
        search.setSingleLine(true);
        search.setGravity(Gravity.CENTER);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.setBackground(round(INPUT, GOLD, 30));
        search.setPadding(px(12), px(8), px(12), px(8));
        search.setOnEditorActionListener((v, id, ev) -> {
            String q = v.getText().toString().trim();
            if (q.isEmpty()) return true;
            v.setText("");
            hideKeyboard(v);
            open(toUrl(q));
            return true;
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(px(8), px(18), px(8), px(6));
        col.addView(search, sp);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list, new LinearLayout.LayoutParams(-1, -2));
        home.addView(col);
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));
        refreshList();
    }

    void refreshList() {
        list.removeAllViews();
        JSONArray sites = sites();
        for (int i = 0; i < sites.length(); i++) {
            JSONObject s = sites.optJSONObject(i);
            final int idx = i;
            final String url = s.optString("url"), name = s.optString("name");
            TextView row = new TextView(this);
            row.setText("⭐  " + name);
            row.setTextColor(TEXT);
            row.setTextSize(16);
            row.setSingleLine(true);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            GradientDrawable bg = round(CARD, 0, 14);
            android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{goldEdge(), bg});
            ld.setLayerInset(1, px(4), 0, 0, 0);
            row.setBackground(ld);
            row.setPadding(px(14), px(10), px(10), px(10));
            row.setOnClickListener(v -> open(url));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setMessage("Remove " + name + "?")
                        .setPositiveButton("Remove", (d, w) -> { removeSite(idx); })
                        .setNegativeButton("Keep", null).show();
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(px(10), px(6), px(10), 0);
            list.addView(row, lp);
        }
        if (sites.length() == 0) {
            TextView t = new TextView(this);
            t.setText("No saved sites yet.\nOpen a site, tap ☰ › Save site.");
            t.setTextColor(MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, px(12), 0, 0);
            list.addView(t);
        }
    }

    GradientDrawable goldEdge() { return round(GOLD, 0, 14); }

    JSONArray sites() {
        String s = prefs.getString("sites", null);
        try {
            if (s != null) return new JSONArray(s);
        } catch (Exception ignored) {}
        JSONArray a = new JSONArray();
        add(a, "Google", "https://www.google.com");
        add(a, "Weather", "https://www.google.com/search?q=weather");
        add(a, "News", "https://news.google.com");
        add(a, "Wikipedia", "https://en.m.wikipedia.org");
        return a;
    }

    void add(JSONArray a, String name, String url) {
        try { a.put(new JSONObject().put("name", name).put("url", url)); } catch (Exception ignored) {}
    }

    void saveSites(JSONArray a) { prefs.edit().putString("sites", a.toString()).apply(); refreshList(); }

    void removeSite(int idx) { JSONArray a = sites(); a.remove(idx); saveSites(a); }

    void saveCurrent() {
        String url = web == null ? null : curUrl;
        if (url == null || url.startsWith("about:")) return;
        String name = curTitle;
        if (name == null || name.isEmpty()) name = Uri.parse(url).getHost();
        JSONArray a = sites();
        for (int i = 0; i < a.length(); i++)
            if (url.equals(a.optJSONObject(i).optString("url"))) { toast("Already saved"); return; }
        add(a, name, url);
        saveSites(a);
        toast("Saved ⭐");
    }

    static String toUrl(String q) {
        if (q.matches("(?i)^https?://.*")) return q;
        if (!q.contains(" ") && q.matches(".+\\.[a-zA-Z]{2,}(/.*)?")) return "https://" + q;
        // Google results often stay white on the watch, so searches use the light DuckDuckGo page.
        return "https://html.duckduckgo.com/html/?q=" + Uri.encode(q);
    }

    // ---------- page ----------
    void buildWeb() {
        if (runtime == null) {
            org.mozilla.geckoview.GeckoRuntimeSettings rs = new org.mozilla.geckoview.GeckoRuntimeSettings.Builder()
                    .consoleOutput(true).build();
            runtime = GeckoRuntime.create(getApplicationContext(), rs);
        }
        session = new GeckoSession();
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession s, String url) { curUrl = url; menuBtn.setAlpha(0.5f); say("Loading…"); }
            @Override public void onProgressChange(GeckoSession s, int p) { if (p < 100) say("Loading " + p + "%"); }
            @Override public void onPageStop(GeckoSession s, boolean ok) { menuBtn.setAlpha(1f); say(ok ? null : "Couldn't load this page"); }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession s, String title) { curTitle = title; }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onCanGoBack(GeckoSession s, boolean b) { canBack = b; }
        });
        session.open(runtime);
        web = new GeckoView(this);
        // Draw into a normal view (more reliable on watch graphics chips than a separate surface).
        web.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        web.setSession(session);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        TextView b = new TextView(this);
        b.setText("☰");
        b.setTextColor(GOLD_LT);
        b.setTextSize(18);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = round(BG, GOLD, 100);
        b.setBackground(g);
        b.setOnClickListener(v -> menu.setVisibility(View.VISIBLE));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(40), px(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(8);
        menuBtn = b;
        root.addView(b, lp);
        status = new TextView(this);
        status.setTextColor(GOLD_LT);
        status.setTextSize(11);
        status.setBackground(round(BG, 0, 12));
        status.setPadding(px(10), px(3), px(10), px(3));
        status.setVisibility(View.GONE);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        sl.topMargin = px(14);
        root.addView(status, sl);
    }

    void buildMenu() {
        menu = new FrameLayout(this);
        menu.setBackgroundColor(BG);
        menu.setOnClickListener(v -> menu.setVisibility(View.GONE));
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setGravity(Gravity.CENTER);
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        r1.addView(circle("←", "Back", () -> back()));
        r1.addView(circle("⌂", "Home", () -> showHome()));
        r2.addView(circle("⭐", "Save site", () -> saveCurrent()));
        r2.addView(circle("⟳", "Reload", () -> session.reload()));
        grid.addView(r1);
        grid.addView(r2);
        menu.addView(grid, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        menu.setVisibility(View.GONE);
        root.addView(menu, new FrameLayout.LayoutParams(-1, -1));
    }

    View circle(String icon, String name, Runnable r) {
        TextView t = new TextView(this);
        t.setText(icon + "\n" + name);
        t.setTextColor(GOLD_LT);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(CARD, GOLD, 100));
        t.setOnClickListener(v -> { menu.setVisibility(View.GONE); r.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(68), px(68));
        lp.setMargins(px(4), px(4), px(4), px(4));
        t.setLayoutParams(lp);
        return t;
    }

    /** Makes the web page part on first use. Some watches have no web engine: then say so instead of crashing. */
    boolean ensureWeb() {
        if (web != null) return true;
        try {
            buildWeb();
            buildMenu();
            return true;
        } catch (Throwable t) {
            web = null;
            new AlertDialog.Builder(this).setMessage("The web engine could not start.\n(" + t.getClass().getSimpleName() + ")")
                    .setPositiveButton("OK", null).show();
            return false;
        }
    }

    void open(String url) {
        if (!ensureWeb()) return;
        home.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        menuBtn.setVisibility(View.VISIBLE);
        session.loadUri(url);
        web.requestFocus();
    }

    void showHome() {
        if (web == null) { home.setVisibility(View.VISIBLE); return; }
        menu.setVisibility(View.GONE);
        web.setVisibility(View.GONE);
        menuBtn.setVisibility(View.GONE);
        say(null);
        session.stop();
        session.loadUri("about:blank");
        canBack = false;
        home.setVisibility(View.VISIBLE);
        home.requestFocus();
    }

    void back() {
        if (canBack) session.goBack();
        else showHome();
    }

    // Pause the web page while the app is hidden or the screen is off, to save battery.
    @Override protected void onPause() { super.onPause(); if (session != null) session.setActive(false); }
    @Override protected void onResume() { super.onResume(); if (session != null) session.setActive(true); }

    @Override public void onBackPressed() {
        if (web == null) super.onBackPressed();
        else if (menu.getVisibility() == View.VISIBLE) menu.setVisibility(View.GONE);
        else if (web.getVisibility() == View.VISIBLE) back();
        else super.onBackPressed();
    }

    /** Bezel (rotary) scrolls the page or the list. */
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL)
                    * ViewConfiguration.get(this).getScaledVerticalScrollFactor() * 1.5f;
            if (web != null && web.getVisibility() == View.VISIBLE) session.getPanZoomController().scrollBy(ScreenLength.zero(), ScreenLength.fromPixels(d));
            else home.smoothScrollBy(0, Math.round(d));
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    void hideKeyboard(View v) {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** Small gold line at the top of a page while it loads, or when it fails. null hides it. */
    void say(String t) {
        if (status == null) return;
        status.setText(t == null ? "" : t);
        status.setVisibility(t == null ? View.GONE : View.VISIBLE);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }
}
