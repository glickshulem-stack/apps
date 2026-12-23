package app.potterquiz;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Shows the quiz pages that are packed inside the app. Nothing is loaded from the internet. */
public class MainActivity extends Activity {
    // Unfinished quizzes are stored under this address, so do not change it.
    private static final String HOST = "potterquiz.invalid";
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(0xff12100f);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Phone(), "Phone");
        web.setWebViewClient(new Pages());
        setContentView(web);
        if (state == null || web.restoreState(state) == null) web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        web.saveState(state);
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    /** The phone's Back button does what the page's own back arrow does, and leaves the app from home. */
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.goBack ? goBack() : false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) moveTaskToBack(true);
            }
        });
    }

    private class Pages extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
            String path = request.getUrl().getPath();
            if (HOST.equals(request.getUrl().getHost()) && path != null) {
                try {
                    return new WebResourceResponse(typeOf(path), "utf-8", getAssets().open("web" + path));
                } catch (IOException missing) {
                    // falls through to the empty answer
                }
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new ByteArrayInputStream(new byte[0]));
        }

        // Overrides a method added in Android 7, which the build tools here do not know, so no @Override.
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
            return !HOST.equals(request.getUrl().getHost());
        }
    }

    private static String typeOf(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "text/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".jpg")) return "image/jpeg";
        if (path.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    /** What the pages can ask the phone to do. Called from the page's own thread. */
    private class Phone {
        @JavascriptInterface
        public String load() {
            return getSharedPreferences("quiz", Context.MODE_PRIVATE).getString("saved", "{}");
        }

        @JavascriptInterface
        public boolean save(String json) {
            return getSharedPreferences("quiz", Context.MODE_PRIVATE).edit().putString("saved", json).commit();
        }

        @JavascriptInterface
        public void share(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Wizard Quiz: reported questions")
                            .putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "Send the reports"));
                }
            });
        }
    }
}
