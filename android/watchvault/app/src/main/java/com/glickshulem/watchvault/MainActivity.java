package com.glickshulem.watchvault;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Watch Vault: one round black page listing Su's watch apps with Install / Update / Open. */
public class MainActivity extends Activity implements InstallReceiver.Listener {
    // Navy & Gold on black (no green anywhere)
    static final int GOLD = 0xFFD4A64A, GOLD_LIGHT = 0xFFF3D58F, CARD = 0xFF172136, LINE = 0xFF2A3753,
            INPUT = 0xFF1F2B43, TEXT = 0xFFF1F3F8, MUTED = 0xFFA8B2C7, BTN_TEXT = 0xFF2A1D10, RED = 0xFFE07070;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private ScrollView scroll;
    private float u;                                   // 1/438 of the screen width
    private String screen = "";
    private boolean checking;
    private String checkError;
    private final Map<String, String> status = new HashMap<>();   // per app: "Downloading 40%", "Installing…", error text
    private final Map<String, Boolean> working = new HashMap<>();
    private Store.App waitingForAllow;                 // install to resume after the "allow installs" screen

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = getResources().getDisplayMetrics().widthPixels / 438f;
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        InstallReceiver.listener = this;
        Store.loadCached(this);
    }

    @Override protected void onStart() {
        super.onStart();
        if (waitingForAllow != null && getPackageManager().canRequestPackageInstalls()) {
            Store.App a = waitingForAllow;
            waitingForAllow = null;
            showList();
            start(a);
            return;
        }
        if (!"allow".equals(screen)) showList();
        if (System.currentTimeMillis() - Store.checkedAt > 15 * 60_000L) check();
    }

    // stays the listener while the watch's install question covers the screen
    @Override protected void onDestroy() {
        if (InstallReceiver.listener == this) InstallReceiver.listener = null;
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if ("allow".equals(screen)) { waitingForAllow = null; showList(); } else finish();
    }

    // ---------- checking GitHub ----------
    private void check() {
        if (checking) return;
        checking = true;
        checkError = null;
        if ("list".equals(screen)) showList();
        new Thread(() -> {
            String err = null;
            try { Store.check(this); } catch (Exception e) { err = message(e); }
            String fe = err;
            main.post(() -> {
                checking = false;
                checkError = fe;
                if (!isDestroyed() && "list".equals(screen)) showList();
            });
        }).start();
    }

    // ---------- the list ----------
    private void showList() {
        int y = scroll != null && "list".equals(screen) ? scroll.getScrollY() : 0;
        LinearLayout l = page("list", "Watch Vault");
        List<Store.App> list;
        synchronized (Store.apps) { list = new ArrayList<>(Store.apps); }
        int shown = 0;
        for (Store.App a : list) {
            String have = Store.installed(this, a.pkg);
            boolean self = a.pkg.equals(getPackageName());
            boolean update = have != null && a.newest != null && Store.compare(a.newest, have) > 0;
            if (self && !update && status.get(a.id) == null) continue;   // Watch Vault shows itself only when it has an update
            l.addView(row(a, have, update, self), wrap(350, 0, shown == 0 ? 14 : 8));
            shown++;
        }
        if (shown == 0) {
            l.addView(text(checking ? "Looking for your apps…" : "No apps yet.", 16, MUTED, true), wrap(320, 0, 24));
        }
        TextView again = text(checking ? "Checking…" : "↻  Check for updates", 16, GOLD_LIGHT, true);
        again.setPadding(px(10), px(12), px(10), px(4));
        again.setOnClickListener(v -> check());
        l.addView(again, wrap(320, 0, 14));
        String sub;
        if (checkError != null) sub = checkError;
        else if (Store.checkedAt == 0) sub = "";
        else sub = "Checked " + ago(Store.checkedAt);
        TextView s = text(sub, 13, checkError != null ? RED : MUTED, true);
        l.addView(s, wrap(300, 0, 2));
        if (y > 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private View row(Store.App a, String have, boolean update, boolean self) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(12), px(10), px(12), px(10));
        r.setBackground(round(CARD, 28, LINE));

        ImageView ic = new ImageView(this);
        File f = Store.iconFile(this, a.id);
        Bitmap bm = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
        if (bm != null) ic.setImageBitmap(bm); else ic.setBackground(round(0xFF0F1626, 30, GOLD));
        ic.setClipToOutline(true);
        ic.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        r.addView(ic, new LinearLayout.LayoutParams(px(60), px(60)));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(a.name, 18, TEXT, false);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(name);
        String st = status.get(a.id);
        String line;
        int color = MUTED;
        if (st != null) { line = st; color = st.startsWith("!") ? RED : GOLD_LIGHT; if (st.startsWith("!")) line = st.substring(1); }
        else if (a.newest == null) line = have != null ? "v" + have : "Not released yet";
        else if (update) line = "v" + a.newest + " · new!";
        else if (have != null) line = "v" + have;
        else line = "v" + a.newest + " · " + a.about;
        TextView sub = text(line, 13, color, false);
        sub.setMaxLines(3);
        words.addView(sub);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wp.leftMargin = px(10);
        wp.rightMargin = px(6);
        r.addView(words, wp);

        boolean busy = Boolean.TRUE.equals(working.get(a.id));
        String label = busy ? "…" : have == null ? "Install" : update ? "Update" : "Open";
        boolean gold = !busy && (have == null || update);
        TextView b = text(label, 15, gold ? BTN_TEXT : GOLD_LIGHT, true);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(px(14), px(8), px(14), px(8));
        if (gold) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6DC9C, 0xFFC9993F});
            g.setCornerRadius(px(22));
            b.setBackground(g);
        } else b.setBackground(round(INPUT, 22, 0));
        if (a.newest == null && have == null) b.setAlpha(.4f);
        b.setOnClickListener(v -> {
            if (busy) return;
            if (have != null && !update) openApp(a);
            else if (a.newest != null) start(a);
        });
        r.addView(b);

        // tap the row = open, hold = uninstall (the watch asks to confirm)
        r.setOnClickListener(v -> { if (have != null) openApp(a); });
        if (have != null && !self) r.setOnLongClickListener(v -> { uninstall(a); return true; });
        return r;
    }

    // ---------- install / update ----------
    private void start(Store.App a) { start(a, false); }

    private void start(Store.App a, boolean anyway) {
        if (!anyway && !getPackageManager().canRequestPackageInstalls()) { showAllow(a); return; }
        working.put(a.id, true);
        status.put(a.id, "Downloading…");
        showList();
        new Thread(() -> {
            try {
                File apk = Store.download(this, a, pct -> main.post(() -> {
                    status.put(a.id, "Downloading " + pct + "%");
                    if ("list".equals(screen)) showList();
                }));
                main.post(() -> { status.put(a.id, "Installing…"); if ("list".equals(screen)) showList(); });
                InstallReceiver.install(this, a.id, a.pkg, apk);
            } catch (Exception e) {
                String m = message(e);
                main.post(() -> fail(a.id, m));
            }
        }).start();
    }

    @Override public void onInstall(String id, String what, String message) {
        main.post(() -> {
            switch (what) {
                case "confirm": status.put(id, "Tap Install on the watch"); break;
                case "done": status.remove(id); working.remove(id); toast("Installed"); break;
                case "cancelled": status.remove(id); working.remove(id); break;
                default: fail(id, message); return;
            }
            if ("list".equals(screen)) showList();
        });
    }

    private void fail(String id, String m) {
        working.remove(id);
        status.put(id, "!" + m);
        if ("list".equals(screen)) showList();
        // the error stays on the row for a while, then the row goes back to normal
        main.postDelayed(() -> {
            String s = status.get(id);
            if (s != null && s.startsWith("!") && !Boolean.TRUE.equals(working.get(id))) { status.remove(id); if ("list".equals(screen)) showList(); }
        }, 20000);
    }

    /** First install only: the watch must allow Watch Vault to install apps. */
    private void showAllow(Store.App a) {
        waitingForAllow = a;
        LinearLayout l = page("allow", "One time only");
        l.addView(text("Let Watch Vault install apps. Tap Allow, then turn on Watch Vault.", 16, TEXT, true), wrap(320, 0, 12));
        l.addView(goldButton("Allow", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                // this watch has no such screen: just try, the watch will ask
                waitingForAllow = null;
                showList();
                startAnyway(a);
            }
        }), wrap(260, 62, 18));
        TextView skip = text("Try installing anyway", 14, GOLD_LIGHT, true);
        skip.setPadding(0, px(14), 0, px(4));
        skip.setOnClickListener(v -> { waitingForAllow = null; showList(); startAnyway(a); });
        l.addView(skip, wrap(300, 0, 6));
    }

    private void startAnyway(Store.App a) { start(a, true); }

    // ---------- open / uninstall ----------
    private void openApp(Store.App a) {
        Intent i = getPackageManager().getLaunchIntentForPackage(a.pkg);
        if (i == null) { toast("Can't open " + a.name); return; }
        startActivity(i);
    }

    private void uninstall(Store.App a) {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg)));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)));
                toast("Tap Uninstall");
            } catch (ActivityNotFoundException e2) { toast("This watch can't uninstall from here"); }
        }
    }

    // ---------- bezel scrolls ----------
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER) && scroll != null) {
            scroll.smoothScrollBy(0, Math.round(-e.getAxisValue(MotionEvent.AXIS_SCROLL) * px(80)));
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ---------- building blocks ----------
    private LinearLayout page(String name, String title) {
        screen = name;
        root.removeAllViews();
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(0, px(26), 0, px(110));
        l.addView(text(version(), 14, MUTED, true));
        TextView t = text(title, 22, GOLD, true);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t, wrap(320, 0, 2));
        scroll.addView(l);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.requestFocus();
        return l;
    }

    private String version() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return "v" + v.replaceAll("\\.0$", "");
        } catch (Exception e) { return ""; }
    }

    private TextView text(String s, float size, int color, boolean center) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u);
        if (center) t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView goldButton(String s, View.OnClickListener click) {
        TextView t = text(s, 18, BTN_TEXT, true);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6DC9C, 0xFFC9993F});
        g.setCornerRadius(px(31));
        t.setBackground(g);
        t.setOnClickListener(click);
        return t;
    }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(radius));
        if (stroke != 0) g.setStroke(px(1.5f), stroke);
        return g;
    }

    private LinearLayout.LayoutParams wrap(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(w), h > 0 ? px(h) : ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = px(top);
        return p;
    }

    private int px(float v) { return Math.round(v * u); }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    private static String ago(long t) {
        long m = (System.currentTimeMillis() - t) / 60_000;
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        long h = m / 60;
        if (h < 24) return h + (h == 1 ? " hour ago" : " hours ago");
        return (h / 24) + " days ago";
    }

    private static String message(Exception e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException || e instanceof java.net.ConnectException)
            return "No internet. Check Wi-Fi or Bluetooth.";
        return e.getMessage() == null ? "Something went wrong" : e.getMessage();
    }
}
