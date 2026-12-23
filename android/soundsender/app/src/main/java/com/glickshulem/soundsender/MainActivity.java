package com.glickshulem.soundsender;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Size;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Shows assets/index.html and passes taps to Core. The page can load nothing from outside the app. */
public final class MainActivity extends Activity implements Core.Screen {
    private static final String HOME = "https://soundsender.invalid/";
    private static final int SEE = 1, NEAR = 2, FILES = 3;
    private Core core;
    private WebView web;
    private boolean ready, asked;
    private Runnable afterNear;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        core = Core.get(this);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.bench));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setTextZoom(100);
        web.setWebViewClient(new Pages());
        web.addJavascriptInterface(new Taps(), "App");
        setContentView(web);
        web.loadUrl(HOME + "index.html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        }
        web.onResume();
        if (seesVideos()) core.refresh(true);
        else {
            core.refresh(false);
            if (!asked) askVideos();
        }
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (ready) core.screen(null);
        web.destroy();
        super.onDestroy();
    }

    private boolean has(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean seesVideos() {
        if (Build.VERSION.SDK_INT < 33) return has(Manifest.permission.READ_EXTERNAL_STORAGE);
        return has(Manifest.permission.READ_MEDIA_VIDEO) || Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }

    private void askVideos() {
        // After "don't ask again" Android shows nothing, so then the tap opens the app's own settings page.
        String p = Build.VERSION.SDK_INT < 33 ? Manifest.permission.READ_EXTERNAL_STORAGE : Manifest.permission.READ_MEDIA_VIDEO;
        if (asked && !shouldShowRequestPermissionRationale(p)) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
            return;
        }
        asked = true;
        requestPermissions(Build.VERSION.SDK_INT >= 34 ? new String[]{p, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED} : new String[]{p}, SEE);
    }

    /** Runs the step once the app may call the watch over Bluetooth. Android 11 doesn't ask for that. */
    private void near(Runnable step) {
        if (Build.VERSION.SDK_INT < 31 || has(Manifest.permission.BLUETOOTH_CONNECT) && has(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            step.run();
            return;
        }
        afterNear = step;
        List<String> ask = new ArrayList<>(List.of(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE));
        if (Build.VERSION.SDK_INT >= 33) ask.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(ask.toArray(new String[0]), NEAR);
    }

    private void hotspotSettings() {
        // The first opens the hotspot page itself on most tablets, the second is Android's own page above it.
        Intent[] pages = {new Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"),
                new Intent(Settings.ACTION_WIRELESS_SETTINGS), new Intent(Settings.ACTION_SETTINGS)};
        for (Intent i : pages) {
            try {
                startActivity(i);
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                // try the next one
            }
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (!ready) super.onBackPressed();
        else web.evaluateJavascript("back()", used -> {
            if (!"true".equals(used)) moveTaskToBack(true);
        });
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (request == SEE) core.refresh(seesVideos());
        if (request == NEAR && afterNear != null) {
            Runnable step = afterNear;
            afterNear = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) step.run();
            else core.refused();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != FILES || result != RESULT_OK || data == null) return;
        List<Uri> chosen = new ArrayList<>();
        ClipData many = data.getClipData();
        if (many != null) for (int i = 0; i < many.getItemCount(); i++) chosen.add(many.getItemAt(i).getUri());
        else if (data.getData() != null) chosen.add(data.getData());
        core.fromFiles(chosen);
    }

    @Override
    public void tick(String ids) {
        if (ready) web.evaluateJavascript("tick('" + ids + "')", null);
    }

    @Override
    public void state(String json) {
        // The 4 numbers must not go dark while Su turns them in on the watch.
        if (core.pairing()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (ready) web.evaluateJavascript("ui(" + json + ")", null);
    }

    @Override
    public void videos(String json) {
        if (ready) web.evaluateJavascript("videos(" + json + ")", null);
    }

    @SuppressLint("MissingPermission") // near() asked before
    @Override
    public void bluetoothOff() {
        startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
    }

    /** What the page can call. These arrive on another thread. */
    private final class Taps {
        @JavascriptInterface
        public void ready() {
            runOnUiThread(() -> {
                ready = true;
                core.screen(MainActivity.this);
            });
        }

        @JavascriptInterface
        public void choose(String ids) {
            Set<String> all = new HashSet<>(Arrays.asList(ids.split(",")));
            runOnUiThread(() -> core.choose(all));
        }

        @JavascriptInterface
        public void send() {
            runOnUiThread(core::send);
        }

        @JavascriptInterface
        public void stop() {
            runOnUiThread(core::stop);
        }

        @JavascriptInterface
        public void pair() {
            runOnUiThread(() -> near(core::pair));
        }

        @JavascriptInterface
        public void hotspot(String name, String password) {
            runOnUiThread(() -> {
                core.hotspot(name, password);
                near(core::pair);
            });
        }

        @JavascriptInterface
        public void hotspotSettings() {
            runOnUiThread(MainActivity.this::hotspotSettings);
        }

        @JavascriptInterface
        public void cancelPair() {
            runOnUiThread(core::cancelPair);
        }

        @JavascriptInterface
        public void allow() {
            runOnUiThread(MainActivity.this::askVideos);
        }

        @JavascriptInterface
        public void files() {
            runOnUiThread(() -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), FILES));
        }

        @JavascriptInterface
        public void refresh() {
            runOnUiThread(() -> core.refresh(seesVideos()));
        }
    }

    private final class Pages extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !r.getUrl().toString().startsWith(HOME);
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            recreate();
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String url = r.getUrl().toString();
            if (!url.startsWith(HOME)) return none();
            String path = r.getUrl().getPath().substring(1);
            try {
                if (path.startsWith("thumb/")) {
                    Uri u = core.uris.get(path.substring(6));
                    if (u == null) return none();
                    Bitmap b = getContentResolver().loadThumbnail(u, new Size(390, 252), null);
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 85, o);
                    return new WebResourceResponse("image/jpeg", null, new ByteArrayInputStream(o.toByteArray()));
                }
                String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript" : path.endsWith(".png") ? "image/png"
                        : path.endsWith(".jpg") ? "image/jpeg" : "font/ttf";
                return new WebResourceResponse(type, type.startsWith("text") ? "utf-8" : null, getAssets().open(path));
            } catch (IOException | RuntimeException e) {
                return none();
            }
        }

        private WebResourceResponse none() {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }
    }
}
