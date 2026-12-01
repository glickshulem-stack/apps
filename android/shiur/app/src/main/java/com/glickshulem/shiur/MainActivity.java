package com.glickshulem.shiur;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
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

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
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
