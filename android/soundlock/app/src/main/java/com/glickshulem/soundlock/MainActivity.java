package com.glickshulem.soundlock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Base64;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Sound Lock 0.1: the brass combination lock on its own, to try on the watch.
 * First time: pick 3 numbers, then open the lock with them once. After that the app always starts locked.
 */
public class MainActivity extends Activity implements SensorEventListener, LockView.Events {
    private static final int GOLD = 0xffe2bc6a, TEXT = 0xfff1ead8, SOFT = 0xffb9a987;
    private static final long REST_MS = 1100;            // this long on the 3rd number = try the code

    private enum Mode { CARD, CHOOSE, REPEAT, LOCKED, BUSY, OPEN }

    private Mode mode = Mode.CARD;
    private final Combo combo = new Combo();
    private int[] picked;                                // the new code, until it opened the lock once
    private LockView lock;
    private FrameLayout root;
    private View card;
    private TextView counter;
    private int counted;
    private SensorManager sensors;
    private Vibrator buzz;
    private SharedPreferences prefs;
    private float u;                                     // one 450th of the screen
    private final Runnable rested = this::rested;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("lock", MODE_PRIVATE);
        sensors = getSystemService(SensorManager.class);
        buzz = getSystemService(Vibrator.class);
        u = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) / 450f;
        root = new FrameLayout(this);
        lock = new LockView(this, this);
        root.addView(lock, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        lock.setOnClickListener(v -> {                   // a tap = start over
            if ((mode == Mode.CHOOSE || mode == Mode.REPEAT || mode == Mode.LOCKED) && combo.phase > 0) startOver();
        });
        lockUp();
    }

    @Override protected void onResume() {
        super.onResume();
        lock.onResume();
        listen(mode != Mode.OPEN);
    }

    @Override protected void onPause() {
        listen(false);
        lock.onPause();
        super.onPause();
    }

    /** Leaving the app always locks it again. */
    @Override protected void onStop() {
        super.onStop();
        lock.removeCallbacks(rested);
        if (mode == Mode.OPEN || mode == Mode.BUSY || mode == Mode.LOCKED) lockUp();
    }

    // ---------- the steps ----------
    private void lockUp() {
        combo.reset();
        lock.close(combo);
        if (prefs.contains("code")) { mode = Mode.LOCKED; card(null); } else chooseCard();
    }

    private void chooseCard() {
        mode = Mode.CARD;
        picked = null;
        LinearLayout c = column();
        c.addView(label("Pick your code", 34, GOLD, true));
        c.addView(label("Turn right to number 1\nTurn left to number 2\nTurn right to number 3\nThen wait a second", 24, TEXT, false));
        c.addView(button("Start", () -> begin(Mode.CHOOSE)));
        c.addView(label("Tap the lock to start over", 18, SOFT, false));
        card(c);
    }

    private void begin(Mode m) { card(null); mode = m; combo.reset(); lock.close(combo); }

    private void startOver() {
        lock.removeCallbacks(rested);
        combo.reset();
        lock.show(combo);
        tick(VibrationEffect.EFFECT_TICK);
    }

    private void click(int dir) {
        if (mode == Mode.OPEN) { counted += dir; showCount(); return; }
        if (mode != Mode.CHOOSE && mode != Mode.REPEAT && mode != Mode.LOCKED) return;
        lock.removeCallbacks(rested);
        if (combo.click(dir) == Combo.STOPPED) tick(VibrationEffect.EFFECT_CLICK);
        lock.show(combo);
        if (combo.complete()) lock.postDelayed(rested, REST_MS);
    }

    /** Resting on the 3rd number. */
    private void rested() {
        int[] n = combo.numbers();
        if (mode == Mode.CHOOSE) {
            mode = Mode.CARD;
            picked = n;
            tick(VibrationEffect.EFFECT_HEAVY_CLICK);
            LinearLayout c = column();
            c.addView(label("Your code", 28, SOFT, false));
            c.addView(label(n[0] + "  ·  " + n[1] + "  ·  " + n[2], 50, GOLD, true));
            c.addView(label("Remember it.\nNow open the lock with it.", 24, TEXT, false));
            c.addView(button("Try it", () -> begin(Mode.REPEAT)));
            c.addView(link("Pick again", this::chooseCard));
            card(c);
            return;
        }
        boolean right = mode == Mode.REPEAT ? java.util.Arrays.equals(n, picked) : hash(n, prefs.getString("salt", "")).equals(prefs.getString("code", ""));
        Mode was = mode;
        mode = Mode.BUSY;
        if (right) {
            if (was == Mode.REPEAT) save(n);
            buzz.vibrate(VibrationEffect.createWaveform(new long[] {0, 35, 70, 60}, new int[] {0, 160, 0, 255}, -1));
            lock.postDelayed(() -> { if (mode == Mode.BUSY) lock.open(); }, 180);
        } else {
            buzz.vibrate(VibrationEffect.createWaveform(new long[] {0, 70, 60, 70, 60, 120}, new int[] {0, 220, 0, 220, 0, 255}, -1));
            lock.shake();
            lock.postDelayed(() -> { if (mode == Mode.BUSY) { mode = was; combo.reset(); lock.show(combo); } }, 520);
        }
    }

    @Override public void opened() {
        if (mode != Mode.BUSY) return;
        mode = Mode.OPEN;
        listen(false);
        counted = 0;
        LinearLayout c = column();
        c.addView(label("Open", 44, GOLD, true));
        c.addView(label("Turn the bezel once\nall the way around", 22, TEXT, false));
        counter = label("0 clicks", 34, GOLD, true);
        c.addView(counter);
        c.addView(button("Lock", () -> { lockUp(); listen(true); }));
        c.addView(link("New code", () -> { prefs.edit().clear().apply(); lockUp(); listen(true); }));
        float f = lock.fps();
        c.addView(label((f > 0 ? String.format(Locale.US, "%.0f pictures a second  ·  ", f) : "") + "v" + version(), 16, SOFT, false));
        card(c);
    }

    private void showCount() {
        if (counter != null) counter.setText(Math.abs(counted) + (Math.abs(counted) == 1 ? " click" : " clicks"));
    }

    @Override public void failed(String why) {
        mode = Mode.CARD;
        LinearLayout c = column();
        c.addView(label("The lock could not be drawn", 26, GOLD, true));
        c.addView(label(why.length() > 220 ? why.substring(0, 220) : why, 16, TEXT, false));
        card(c);
    }

    // ---------- code: only a scrambled copy is kept ----------
    private void save(int[] n) {
        byte[] s = new byte[16];
        new SecureRandom().nextBytes(s);
        String salt = Base64.encodeToString(s, Base64.NO_WRAP);
        prefs.edit().putString("salt", salt).putString("code", hash(n, salt)).apply();
    }

    private static String hash(int[] n, String salt) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((salt + ":" + n[0] + "-" + n[1] + "-" + n[2]).getBytes("UTF-8"));
            return Base64.encodeToString(d, Base64.NO_WRAP);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ---------- bezel and tilt ----------
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (d != 0) click(d > 0 ? 1 : -1);           // one bezel click = one number
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    private void listen(boolean on) {
        sensors.unregisterListener(this);
        if (!on) return;
        Sensor s = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (s == null) s = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        lock.tilt(-e.values[0] / SensorManager.GRAVITY_EARTH, e.values[1] / SensorManager.GRAVITY_EARTH);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    private void tick(int effect) { buzz.vibrate(VibrationEffect.createPredefined(effect)); }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
    }

    // ---------- small building blocks ----------
    private void card(LinearLayout c) {
        if (card != null) root.removeView(card);
        card = c;
        if (c == null) { counter = null; return; }
        c.setBackgroundColor(mode == Mode.OPEN ? 0xff0b0805 : 0xd6080503);
        c.setClickable(true);
        root.addView(c, new FrameLayout.LayoutParams(-1, -1));
        c.setAlpha(0);
        c.animate().alpha(1).setDuration(260);
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        return c;
    }

    private TextView label(String s, float size, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * u);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(strong ? Typeface.create("serif", Typeface.BOLD) : Typeface.create("sans-serif", Typeface.NORMAL));
        t.setPadding(0, Math.round(5 * u), 0, Math.round(5 * u));
        return t;
    }

    private TextView button(String s, Runnable go) {
        TextView t = label(s, 28, 0xff2a1d10, true);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xfff6dc9c, 0xffc9993f});
        g.setCornerRadius(40 * u);
        t.setBackground(g);
        t.setPadding(Math.round(44 * u), Math.round(13 * u), Math.round(44 * u), Math.round(13 * u));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = Math.round(10 * u);
        p.bottomMargin = Math.round(4 * u);
        t.setLayoutParams(p);
        t.setOnClickListener(v -> go.run());
        return t;
    }

    private TextView link(String s, Runnable go) {
        TextView t = label(s, 23, GOLD, false);
        t.setPadding(Math.round(30 * u), Math.round(10 * u), Math.round(30 * u), Math.round(10 * u));
        t.setOnClickListener(v -> go.run());
        return t;
    }
}
