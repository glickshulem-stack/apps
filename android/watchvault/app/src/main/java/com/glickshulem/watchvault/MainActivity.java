package com.glickshulem.watchvault;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.HapticFeedbackConstants;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Watch Vault v0.2 "Spotlight": one big app at a time on a navy glow, gold ring around the screen
 * that fills while an app downloads. Bezel or swipe glides to the next app; the last page checks for updates.
 */
public class MainActivity extends Activity implements InstallReceiver.Listener {
    // Navy & Gold (no green anywhere)
    static final int GOLD = 0xFFD4A64A, GOLD_MID = 0xFFE2BC6A, GOLD_LIGHT = 0xFFF3D58F, LINE = 0xFF2A3753,
            INPUT = 0xFF1F2B43, TEXT = 0xFFF1F3F8, MUTED = 0xFFA8B2C7, VER = 0xFF8A93A8, BTN_TEXT = 0xFF2A1D10, RED = 0xFFE88080;
    static final Typeface SERIF = Typeface.create(Typeface.SERIF, Typeface.NORMAL), SERIF_BOLD = Typeface.create(Typeface.SERIF, Typeface.BOLD);
    static final int SUB_Y = 314;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root, stage;
    private ScrollView scroll;                         // only on the "allow" page
    private Ring ring;
    private TextView subLine;                          // the small line under the name
    private float u;                                   // 1/438 of the screen width (drawn for 438 px)
    private String screen = "";
    private boolean checking;
    private String checkError;
    private final Map<String, String> status = new HashMap<>();   // per app: "Downloading 40%", "!error"…
    private final Map<String, Integer> progress = new HashMap<>(); // per app: 0-100, or -1 = busy without a number
    private Store.App waitingForAllow;
    private List<Store.App> shown = new ArrayList<>();
    private int at;                                    // which page: 0..shown.size() (last = Check for updates)
    private String atId;                               // keeps the same app in view after a refresh

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = getResources().getDisplayMetrics().widthPixels / 438f;
        root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setColors(new int[]{0xFF3B4F80, 0xFF16213A, 0xFF05070D});
        bg.setGradientCenter(.5f, .36f);
        bg.setGradientRadius(px(372));
        root.setBackground(bg);
        setContentView(root);
        InstallReceiver.listener = this;
        DownloadService.listener = dl;
        Store.loadCached(this);
        pendingInstall = getIntent().getStringExtra("install");
    }

    static boolean visible;
    private String pendingInstall;

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getStringExtra("install") != null) pendingInstall = i.getStringExtra("install");
    }

    @Override protected void onStop() { visible = false; super.onStop(); }

    @Override protected void onResume() {
        super.onResume();
        if (pendingInstall != null) {
            String id = pendingInstall;
            pendingInstall = null;
            synchronized (Store.apps) { for (Store.App x : Store.apps) if (x.id.equals(id)) { File f = readyFile(x); if (f != null) main.post(() -> installFile(id, f)); } }
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        DownloadService.listener = dl;
        // a download still running in the background: show it as busy
        String run = DownloadService.runningId;
        if (run != null && !progress.containsKey(run)) { progress.put(run, 0); status.put(run, "Downloading…"); }
        if (waitingForAllow != null && getPackageManager().canRequestPackageInstalls()) {
            Store.App a = waitingForAllow;
            waitingForAllow = null;
            showStage();
            start(a, true);
            return;
        }
        if (!"allow".equals(screen)) showStage();
        if (System.currentTimeMillis() - Store.checkedAt > 15 * 60_000L) check();
    }

    // stays the listener while the watch's install question covers the screen
    @Override protected void onDestroy() {
        if (InstallReceiver.listener == this) InstallReceiver.listener = null;
        if (DownloadService.listener == dl) DownloadService.listener = null;
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if ("allow".equals(screen)) { waitingForAllow = null; showStage(); } else finish();
    }

    // ---------- checking GitHub ----------
    private void check() {
        if (checking) return;
        checking = true;
        checkError = null;
        redraw();
        new Thread(() -> {
            String err = null;
            try { Store.check(this); } catch (Exception e) { err = message(e); }
            String fe = err;
            main.post(() -> { checking = false; checkError = fe; redraw(); });
        }).start();
    }

    private void redraw() { if (!isDestroyed() && "stage".equals(screen)) drawPage(); }

    // ---------- the spotlight stage ----------
    private void showStage() {
        screen = "stage";
        scroll = null;
        root.removeAllViews();
        iconLayer = new FrameLayout(this);
        root.addView(iconLayer, new FrameLayout.LayoutParams(-1, -1));
        iconKey = "";
        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        ring = new Ring(this);
        root.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        root.addView(text(version(), 15, VER), at(0, 20, 438, -2));
        TextView t = text("WATCH VAULT", 19, GOLD_MID);
        t.setTypeface(SERIF);
        t.setLetterSpacing(.2f);
        root.addView(t, at(0, 40, 438, -2));
        drawPage();
    }

    /** Which apps get a page: all of them, except Watch Vault itself unless it has an update. */
    private List<Store.App> appsToShow() {
        List<Store.App> list;
        synchronized (Store.apps) { list = new ArrayList<>(Store.apps); }
        List<Store.App> out = new ArrayList<>();
        for (Store.App a : list) {
            if (a.pkg.equals(getPackageName())) {
                String have = Store.installed(this, a.pkg);
                boolean update = have != null && a.newest != null && Store.compare(a.newest, have) > 0;
                if (!update && status.get(a.id) == null) continue;
            }
            out.add(a);
        }
        return out;
    }

    private void drawPage() {
        shown = appsToShow();
        if (atId != null) for (int i = 0; i < shown.size(); i++) if (shown.get(i).id.equals(atId)) at = i;
        at = Math.max(0, Math.min(at, shown.size()));
        atId = at < shown.size() ? shown.get(at).id : null;
        stage.removeAllViews();
        subLine = null;

        drawIcons();
        if (at == shown.size()) { drawCheckPage(); return; }
        Store.App a = shown.get(at);
        String have = Store.installed(this, a.pkg);
        boolean update = have != null && a.newest != null && Store.compare(a.newest, have) > 0;
        boolean busy = progress.containsKey(a.id);

        if (update && !busy) {
            TextView badge = text("NEW", 16, BTN_TEXT);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setBackground(goldFill(14));
            badge.setPadding(px(12), px(3), px(12), px(3));
            stage.addView(badge, at(272, 78, -2, -2));
        }

        TextView name = text(a.name, 36, TEXT);
        name.setTypeface(SERIF_BOLD);
        name.setSingleLine(true);
        stage.addView(name, at(30, 268, 378, -2));

        String st = status.get(a.id);
        String sub;
        int subColor = GOLD_LIGHT;
        if (st != null && st.startsWith("!")) { sub = st.substring(1); subColor = RED; }
        else if (st != null) sub = st;
        else if (a.newest == null) { sub = have != null ? "v" + have : "Not released yet"; subColor = MUTED; }
        else if (update) sub = "v" + have + " → v" + a.newest;
        else if (have != null) { sub = "v" + have + " · up to date"; subColor = MUTED; }
        else sub = "v" + a.newest + " · " + a.about;
        subLine = text(sub, 18, subColor);
        subLine.setMaxLines(2);
        stage.addView(subLine, at(70, SUB_Y, 298, -2));

        boolean downloading = busy && a.id.equals(DownloadService.runningId);
        String label = downloading ? "✕ Cancel" : busy ? (have == null ? "Installing…" : "Updating…") : have == null ? "⬇ Install" : update ? "⬇ Update" : "Open";
        boolean gold = !busy && (have == null || update);
        TextView b = text(label, 26, gold ? BTN_TEXT : GOLD_LIGHT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(gold ? goldFill(30) : outline(30));
        if (gold) b.setElevation(px(6));
        if (a.newest == null && have == null) b.setAlpha(.4f);
        b.setOnClickListener(v -> {
            if (a.id.equals(DownloadService.runningId)) { DownloadService.cancel(this); return; }
            if (progress.containsKey(a.id)) return;
            if (have != null && !update) openApp(a);
            else if (a.newest != null) { File ready = readyFile(a); if (ready != null) installFile(a.id, ready); else start(a, false); }
        });
        stage.addView(b, at(104, 352, 230, 60));
        dots();

        Integer p = progress.get(a.id);
        ring.show(p == null ? Ring.IDLE : p);
    }

    /** Last page: check GitHub for new versions. */
    private void drawCheckPage() {
        TextView t = text("Check for updates", 30, TEXT);
        t.setTypeface(SERIF_BOLD);
        stage.addView(t, at(30, 274, 378, -2));
        String sub = checking ? "Checking…" : checkError != null ? checkError
                : Store.checkedAt == 0 ? "" : "Checked " + ago(Store.checkedAt);
        TextView s = text(sub, 18, checkError != null ? RED : MUTED);
        s.setMaxLines(2);
        stage.addView(s, at(70, 318, 298, -2));
        if (shown.isEmpty() && !checking && checkError == null && Store.checkedAt != 0)
            stage.addView(text("No apps yet.", 18, MUTED), at(70, 364, 298, -2));
        dots();
        ring.show(checking ? -1 : Ring.IDLE);
    }

    private void dots() {
        int n = shown.size() + 1;
        if (n < 2) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(i == at ? "●" : "○").append(i < n - 1 ? "  " : "");
        stage.addView(text(sb.toString(), 12, GOLD_MID), at(0, 404, 438, -2));
    }


    // ---------- one carousel of icons (one copy of each), placed by a smooth position ----------
    private FrameLayout iconLayer;
    private final List<View> icons = new ArrayList<>();
    private float pos;                     // 0 = first page; 1.4 = between page 1 and 2
    private ValueAnimator glide;
    private String iconKey = "";

    /** Builds the icons once per list; keeps them while you swipe. */
    private void drawIcons() {
        StringBuilder k = new StringBuilder();
        for (Store.App a : shown) k.append(a.id).append(Store.iconFile(this, a.id).exists() ? "+" : "-").append(',');
        if (!k.toString().equals(iconKey) || iconLayer.getChildCount() == 0) {
            iconKey = k.toString();
            iconLayer.removeAllViews();
            icons.clear();
            for (int i = 0; i <= shown.size(); i++) {
                final int idx = i;
                View v;
                if (i < shown.size()) {
                    v = new Spot(this, icon(shown.get(i)), false);
                    iconLayer.addView(v, at(104, 64, 230, 220));
                } else {
                    TextView big = text("↻", 96, GOLD_LIGHT);
                    GradientDrawable g = new GradientDrawable();
                    g.setShape(GradientDrawable.OVAL);
                    g.setColor(0xFF0F1626);
                    g.setStroke(px(5), GOLD_MID);
                    big.setBackground(g);
                    iconLayer.addView(big, at(129, 84, 180, 180));
                    v = big;
                }
                v.setOnClickListener(x -> tapIcon(idx));
                v.setOnLongClickListener(x -> { holdIcon(idx); return true; });
                icons.add(v);
            }
        }
        if (glide == null && !swiping) pos = at;
        layoutIcons();
    }

    private void tapIcon(int i) {
        if (i != at) { glideTo(i); return; }
        if (i == shown.size()) { check(); return; }
        Store.App a = shown.get(i);
        if (Store.installed(this, a.pkg) != null && !progress.containsKey(a.id)) openApp(a);
    }

    private void holdIcon(int i) {
        if (i != at || i >= shown.size()) return;
        Store.App a = shown.get(i);
        if (Store.installed(this, a.pkg) != null && !a.pkg.equals(getPackageName())) uninstall(a);
    }

    /** Big in the middle, small at the sides, gone further out. The text below fades between pages. */
    private void layoutIcons() {
        float side = px(169);
        for (int i = 0; i < icons.size(); i++) {
            View v = icons.get(i);
            float o = i - pos, d = Math.abs(o);
            float near = Math.min(d, 1f);
            float sc = 1f - .66f * near;
            float x = d <= 1 ? o * side : Math.signum(o) * (side + (d - 1) * side * .6f);
            v.setTranslationX(x);
            v.setTranslationY(px(6) * near);
            v.setScaleX(sc);
            v.setScaleY(sc);
            v.setAlpha(d <= 1 ? 1f - .5f * near : Math.max(0f, .5f - (d - 1)));
            v.setVisibility(d > 1.6f ? View.INVISIBLE : View.VISIBLE);
        }
        float f = Math.abs(pos - at);
        stage.setAlpha(Math.max(0f, 1f - 2.2f * f));
    }

    /** While dragging: the page under the middle becomes the current one (text swaps when hidden). */
    private void setPos(float p) {
        pos = Math.max(-.35f, Math.min(shown.size() + .35f, p));
        int near = Math.max(0, Math.min(shown.size(), Math.round(pos)));
        if (near != at) {
            at = near;
            atId = at < shown.size() ? shown.get(at).id : null;
            drawPage();
        }
        layoutIcons();
    }

    private void glideTo(int target) {
        target = Math.max(0, Math.min(shown.size(), target));
        if (glide != null) glide.cancel();
        if (target != Math.round(pos)) root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        glideTarget = target;
        glide = ValueAnimator.ofFloat(pos, target);
        glide.setDuration((long) (180 + 140 * Math.min(1f, Math.abs(target - pos))));
        glide.setInterpolator(new DecelerateInterpolator(1.6f));
        glide.addUpdateListener(an -> setPos((float) an.getAnimatedValue()));
        ValueAnimator me = glide;
        glide.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { if (glide == me) glide = null; }
        });
        glide.start();
    }

    /** One bezel click = one app; clicks during a glide add up. */
    private int glideTarget;
    private void move(int dir) {
        if (!"stage".equals(screen)) return;
        int base = glide != null ? glideTarget : at;
        glideTarget = Math.max(0, Math.min(shown.size(), base + dir));
        glideTo(glideTarget);
    }

    private Bitmap icon(Store.App a) {
        File f = Store.iconFile(this, a.id);
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    // ---------- install / update ----------
    private void start(Store.App a, boolean anyway) {
        if (!anyway && !getPackageManager().canRequestPackageInstalls()) { showAllow(a); return; }
        if (DownloadService.runningId != null && !DownloadService.runningId.equals(a.id)) { toast("One download at a time"); return; }
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        progress.put(a.id, 0);
        status.put(a.id, "Downloading… you can leave, it keeps going");
        redraw();
        DownloadService.start(this, a);     // runs in the background, even when Watch Vault is closed
    }

    // ---------- background download news ----------
    private final DownloadService.Listener dl = new DownloadService.Listener() {
        @Override public void onProgress(String id, int pct, long done, long total) {
            progress.put(id, pct);
            status.put(id, (DownloadService.onWifi ? "Wi-Fi on · " : "Downloading ") + pct + "% · " + DownloadService.mb(done) + (total > 0 ? " of " + DownloadService.mb(total) : ""));
            if (id.equals(atId) && "stage".equals(screen)) {
                ring.show(pct);
                if (subLine != null) { subLine.setText(status.get(id)); subLine.setTextColor(GOLD_LIGHT); }
            } else redraw();
        }
        @Override public void onReady(String id, File apk) {
            if (apk == null) { progress.remove(id); status.put(id, "Ready · tap Install"); redraw(); return; }
            installFile(id, apk);
        }
        @Override public void onFailed(String id, String msg) {
            if ("Cancelled".equals(msg)) { progress.remove(id); status.remove(id); ring.show(Ring.IDLE); redraw(); toast("Cancelled"); }
            else fail(id, msg);
        }
    };

    /** Install an APK the background download finished. */
    private void installFile(String id, File apk) {
        Store.App a = null;
        synchronized (Store.apps) { for (Store.App x : Store.apps) if (x.id.equals(id)) a = x; }
        if (a == null || apk == null || !apk.exists()) { status.remove(id); progress.remove(id); redraw(); return; }
        progress.put(id, -1);
        status.put(id, "Installing…");
        redraw();
        Store.App fa = a;
        new Thread(() -> {
            try {
                InstallReceiver.install(this, fa.id, fa.pkg, apk);
            } catch (Exception e) { String m = message(e); main.post(() -> fail(fa.id, m)); }
        }).start();
    }

    /** A finished download waiting on the watch? Then Install uses it straight away. */
    private File readyFile(Store.App a) {
        if (a.newest == null) return null;
        File f = DownloadService.apkFile(this, a.id, a.newest);
        return f.exists() ? f : null;
    }

    @Override public void onInstall(String id, String what, String message) {
        main.post(() -> {
            switch (what) {
                case "confirm": status.put(id, "Tap Install on the watch"); break;
                case "done": status.remove(id); progress.remove(id); toast("Installed");
                    java.io.File[] kept = new File(getFilesDir(), "apks").listFiles();
                    if (kept != null) for (File k : kept) if (k.getName().startsWith(id + "-")) k.delete();
                    break;
                case "cancelled": status.remove(id); progress.remove(id); break;
                default: fail(id, message); return;
            }
            redraw();
        });
    }

    private void fail(String id, String m) {
        progress.remove(id);
        status.put(id, "!" + m);
        redraw();
        // the error stays a while, then the page goes back to normal
        main.postDelayed(() -> {
            String s = status.get(id);
            if (s != null && s.startsWith("!") && !progress.containsKey(id)) { status.remove(id); redraw(); }
        }, 20000);
    }

    /** First install only: the watch must allow Watch Vault to install apps. */
    private void showAllow(Store.App a) {
        waitingForAllow = a;
        screen = "allow";
        root.removeAllViews();
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(0, px(48), 0, px(110));
        TextView t = text("One time only", 28, GOLD_MID);
        t.setTypeface(SERIF_BOLD);
        l.addView(t, wrap(340, 0, 0));
        l.addView(text("Let Watch Vault install apps. Tap Allow, then turn on Watch Vault.", 20, TEXT), wrap(330, 0, 14));
        TextView allow = text("Allow", 26, BTN_TEXT);
        allow.setTypeface(Typeface.DEFAULT_BOLD);
        allow.setBackground(goldFill(30));
        allow.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                waitingForAllow = null;
                showStage();
                start(a, true);       // this watch has no such screen: just try, the watch will ask
            }
        });
        l.addView(allow, wrap(230, 60, 20));
        TextView skip = text("Try installing anyway", 18, GOLD_LIGHT);
        skip.setPadding(0, px(16), 0, px(4));
        skip.setOnClickListener(v -> { waitingForAllow = null; showStage(); start(a, true); });
        l.addView(skip, wrap(320, 0, 6));
        scroll.addView(l);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        scroll.requestFocus();
    }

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

    // ---------- bezel + swipe glide between apps ----------
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if ("stage".equals(screen)) {
                if (d != 0) move(d > 0 ? 1 : -1);       // one bezel click = one app
            } else if (scroll != null) scroll.smoothScrollBy(0, Math.round(d * px(80)));
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    private float downX, downY, downPos;
    private boolean swiping;
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (!"stage".equals(screen)) return super.dispatchTouchEvent(e);
        float side = px(169);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); swiping = false;
                if (glide != null) { glide.cancel(); glide = null; }
                downPos = pos;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = Math.abs(e.getY() - downY);
                if (!swiping && Math.abs(dx) > px(16) && dy < Math.abs(dx)) {
                    swiping = true;
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);
                    c.recycle();
                }
                if (swiping) { setPos(downPos - dx / side); return true; }   // the apps stay under your finger
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (swiping) {
                    swiping = false;
                    if (pos < -.3f) { finish(); return true; }        // pulled right past the first app = leave
                    glideTo(Math.round(pos));                          // the one more on screen wins
                    return true;
                }
                if (Math.abs(pos - Math.round(pos)) > .01f) glideTo(Math.round(pos));
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    // ---------- building blocks ----------
    private String version() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return "v" + v.replaceAll("\\.0$", "");
        } catch (Exception e) { return ""; }
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private GradientDrawable goldFill(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6DC9C, 0xFFC9993F});
        g.setCornerRadius(px(radius));
        return g;
    }

    private GradientDrawable outline(int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(INPUT);
        g.setCornerRadius(px(radius));
        g.setStroke(px(2), GOLD);
        return g;
    }

    private FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w > 0 ? px(w) : ViewGroup.LayoutParams.WRAP_CONTENT,
                h > 0 ? px(h) : ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = px(x);
        p.topMargin = px(y);
        return p;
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

    // ---------- drawn parts ----------
    /** The app's icon in a glowing gold ring (small = a peeking neighbour, no ring). */
    static final class Spot extends View {
        private final Bitmap bm;
        private final boolean small;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Spot(Context c, Bitmap bm, boolean small) { super(c); this.bm = bm; this.small = small; }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            float r = small ? Math.min(w, h) / 2 : w * 92 / 230f;          // icon radius
            if (!small) {
                // soft gold glow, then the gold ring
                p.setShader(new RadialGradient(cx, cy, w / 2, new int[]{0x66D4A64A, 0x33D4A64A, 0x00D4A64A}, new float[]{.6f, .8f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, w / 2, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(w * 5 / 230f);
                p.setColor(GOLD_MID);
                c.drawCircle(cx, cy, r + w * 4 / 230f, p);
                p.setStyle(Paint.Style.FILL);
            }
            if (bm != null) {
                BitmapShader s = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                Matrix m = new Matrix();
                float sc = 2 * r / Math.min(bm.getWidth(), bm.getHeight());
                m.setScale(sc, sc);
                m.postTranslate(cx - bm.getWidth() * sc / 2, cy - bm.getHeight() * sc / 2);
                s.setLocalMatrix(m);
                p.setShader(s);
                c.drawCircle(cx, cy, r, p);
                p.setShader(null);
            } else {
                p.setColor(0xFF0F1626);
                c.drawCircle(cx, cy, r, p);
            }
        }
    }

    /** Ring around the whole screen: thin gold rim when idle, gold arc filling while downloading, spinning while installing. */
    static final class Ring extends View {
        static final int IDLE = -2;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int value = IDLE;
        private float spin;
        private ValueAnimator anim;
        Ring(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }

        void show(int v) {
            if (v == value) return;
            value = v;
            if (v == -1 && anim == null) {
                anim = ValueAnimator.ofFloat(0, 360);
                anim.setDuration(1400);
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.setInterpolator(new LinearInterpolator());
                anim.addUpdateListener(a -> { spin = (float) a.getAnimatedValue(); invalidate(); });
                anim.start();
            } else if (v != -1 && anim != null) { anim.cancel(); anim = null; }
            invalidate();
        }

        @Override protected void onDetachedFromWindow() { if (anim != null) { anim.cancel(); anim = null; } super.onDetachedFromWindow(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), k = w / 438f, in = 8 * k;
            RectF r = new RectF(in, in, w - in, getHeight() - in);
            if (value == IDLE) {
                p.setStrokeWidth(2 * k);
                p.setColor(0x55D4A64A);
                c.drawOval(r, p);
                return;
            }
            p.setStrokeWidth(9 * k);
            p.setColor(LINE);
            c.drawOval(r, p);
            p.setColor(GOLD_MID);
            if (value == -1) c.drawArc(r, spin - 90, 70, false, p);
            else if (value > 0) c.drawArc(r, -90, 360 * value / 100f, false, p);
        }
    }
}
