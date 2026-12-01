package com.glickshulem.shiur;

import android.app.Activity;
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
        s.setUserAgentString(s.getUserAgentString() + " GlickApp");
        web.addJavascriptInterface(new Bridge(this, web), "Shiur");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return LocalFiles.serve(MainActivity.this, r.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !LocalFiles.ours(r.getUrl());
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        web.loadUrl(LocalFiles.START);
        setContentView(web);
        Reminder.schedule(this);
    }

    @Override
    public void onBackPressed() {
        // Back closes an open box first; otherwise leave the app (audio keeps playing).
        web.evaluateJavascript("window.closeTop && closeTop()", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }
}
