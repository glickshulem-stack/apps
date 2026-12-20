package com.glickshulem.shiur;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.os.Bundle;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

// Whole package: the screens are inside this APK (copied from apps/shiur/ at build time).
// New versions arrive as a new APK that App Vault installs.
public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private View full;                 // the video while it is full screen
    private WebChromeClient.CustomViewCallback fullDone;

    // Video brightness: screen stays on while a video plays; 5 s after the last touch it dims
    // to the saved level. In full screen, swiping up/down on the left side sets that level.
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean vidOn;
    private float dimLevel;
    private float swipeY = -1, swipeStart;
    private boolean swiping;
    private FrameLayout bar; private View barFill;
    private final Runnable dim = () -> { if (vidOn) bright(dimLevel); };
    private final Runnable hideBar = () -> { if (bar != null) bar.setVisibility(View.GONE); };

    private SharedPreferences prefs() { return getSharedPreferences("vid", MODE_PRIVATE); }

    private void bright(float v) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = v; getWindow().setAttributes(lp);
    }

    void setVideoPlaying(boolean on) {
        vidOn = on;
        h.removeCallbacks(dim);
        if (on) { getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); h.postDelayed(dim, 5000); }
        else { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); bright(-1f); }
    }

    private void showBar() {
        if (bar == null) {
            float d = getResources().getDisplayMetrics().density;
            bar = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable(); bg.setColor(0x99333333); bg.setCornerRadius(8 * d);
            bar.setBackground(bg);
            barFill = new View(this);
            GradientDrawable f = new GradientDrawable(); f.setColor(0xffd4a64a); f.setCornerRadius(8 * d);
            barFill.setBackground(f);
            bar.addView(barFill, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (14 * d), (int) (200 * d), Gravity.LEFT | Gravity.CENTER_VERTICAL);
            lp.leftMargin = (int) (30 * d);
            root.addView(bar, lp);
        }
        bar.bringToFront(); bar.setVisibility(View.VISIBLE);
        ViewGroup.LayoutParams fl = barFill.getLayoutParams();
        fl.height = (int) (bar.getLayoutParams().height * dimLevel); barFill.setLayoutParams(fl);
        h.removeCallbacks(hideBar); h.postDelayed(hideBar, 1500);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (vidOn) {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                h.removeCallbacks(dim);
                swiping = false;
                swipeY = (full != null && e.getX() < root.getWidth() / 3f) ? e.getY() : -1;
                swipeStart = dimLevel;
                bright(-1f);
            } else if (act == MotionEvent.ACTION_MOVE && swipeY >= 0) {
                float dy = swipeY - e.getY();
                if (!swiping && Math.abs(dy) > 30 * getResources().getDisplayMetrics().density) {
                    swiping = true; swipeY = e.getY(); swipeStart = dimLevel; dy = 0;
                    MotionEvent c = MotionEvent.obtain(e); c.setAction(MotionEvent.ACTION_CANCEL); super.dispatchTouchEvent(c); c.recycle();
                }
                if (swiping) {
                    dimLevel = Math.max(0.02f, Math.min(1f, swipeStart + dy / (root.getHeight() * 0.6f)));
                    bright(dimLevel); showBar();
                    return true;
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                if (swiping) { prefs().edit().putFloat("dim", dimLevel).apply(); swiping = false; swipeY = -1; h.postDelayed(dim, 5000); return true; }
                h.postDelayed(dim, 5000);
            }
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dimLevel = prefs().getFloat("dim", 0.3f);
        getWindow().setStatusBarColor(0xff0f1626);
        getWindow().setNavigationBarColor(0xff0f1626);
        web = new WebView(this);
        web.setBackgroundColor(0xff0f1626);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);   // the YouTube video starts when tapped in our own button
        s.setUserAgentString(s.getUserAgentString() + " GlickApp");
        web.addJavascriptInterface(new Bridge(this, web), "Shiur");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return LocalFiles.serve(MainActivity.this, r.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (LocalFiles.ours(r.getUrl())) return false;
                // e.g. the YouTube logo inside the video: open it in the YouTube app, never inside our screen
                if (r.isForMainFrame()) { try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) {} }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            // Full-screen button on the YouTube video
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {
                if (full != null) { cb.onCustomViewHidden(); return; }
                full = v; fullDone = cb;
                root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
            }
            @Override public void onHideCustomView() { leaveFull(); }
        });
        web.loadUrl(LocalFiles.START);
        root = new FrameLayout(this);
        root.addView(web);
        setContentView(root);
        Reminder.schedule(this);
    }

    @Override protected void onPause() { super.onPause(); h.removeCallbacks(dim); bright(-1f); }
    @Override protected void onResume() { super.onResume(); if (vidOn) h.postDelayed(dim, 5000); }

    private void leaveFull() {
        if (full == null) return;
        root.removeView(full); full = null;
        web.setVisibility(View.VISIBLE);
        if (fullDone != null) { fullDone.onCustomViewHidden(); fullDone = null; }
    }

    @Override
    public void onBackPressed() {
        if (full != null) { leaveFull(); return; }
        // Back closes an open box first; otherwise leave the app (audio keeps playing).
        web.evaluateJavascript("window.closeTop && closeTop()", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }
}
