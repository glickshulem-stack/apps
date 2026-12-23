package com.glickshulem.soundlock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.Build;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Sound Lock: the brass combination lock, then the sounds, then the playing screen.
 * First time: pick 3 numbers, then open the lock with them once. After that the app always starts locked;
 * a sound that is playing goes on behind the lock.
 */
public class MainActivity extends Activity implements SensorEventListener {
    private static final int GOLD = 0xffe2bc6a, TEXT = 0xfff1ead8, SOFT = 0xffb9a987;
    private static final long REST_MS = 1100;            // this long on the 3rd number = try the code

    private enum Mode { CARD, CHOOSE, REPEAT, LOCKED, BUSY, LIST, PLAY, SETTINGS }

    private Mode mode = Mode.CARD;
    private final Combo combo = new Combo();
    private int[] picked;                                // the new code, until it opened the lock once
    private StageView stage;
    private final LockScene lock = new LockScene(() -> stage.post(this::opened));
    private final ListScene list = new ListScene();
    private final PlayScene play = new PlayScene();
    private Player player;
    private List<Sound> sounds = new ArrayList<>();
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
        stage = new StageView(this, this::failed);
        player = Player.get(this);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        stage.setOnTouchListener((v, e) -> touch(e));
        back();
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);   // no picture of the sounds in the recent apps
        lockUp();
    }

    @Override protected void onResume() {
        super.onResume();
        stage.onResume();
        player.changed = this::sync;
        listen(mode != Mode.SETTINGS);
    }

    @Override protected void onPause() {
        listen(false);
        player.changed = () -> { };
        stage.removeCallbacks(clock);
        stage.onPause();
        super.onPause();
    }

    /** Leaving the app always locks it again. */
    @Override protected void onStop() {
        super.onStop();
        stage.removeCallbacks(rested);
        if (mode != Mode.CARD && mode != Mode.CHOOSE && mode != Mode.REPEAT) lockUp();
    }

    // ---------- the steps ----------
    private void lockUp() {
        combo.reset();
        lock.close(combo);
        stage.cut(lock);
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

    private void begin(Mode m) { card(null); mode = m; combo.reset(); lock.close(combo); stage.go(lock); }

    private void startOver() {
        stage.removeCallbacks(rested);
        combo.reset();
        lock.show(combo); stage.requestRender();
        tick(VibrationEffect.EFFECT_TICK);
    }

    private void click(int dir) {
        if (mode == Mode.SETTINGS) { counted += dir; showCount(); return; }
        if (mode == Mode.LIST) { step(dir); return; }
        if (mode == Mode.PLAY) {
            getSystemService(AudioManager.class).adjustStreamVolume(AudioManager.STREAM_MUSIC, dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            return;
        }
        if (mode != Mode.CHOOSE && mode != Mode.REPEAT && mode != Mode.LOCKED) return;
        stage.removeCallbacks(rested);
        if (combo.click(dir) == Combo.STOPPED) tick(VibrationEffect.EFFECT_CLICK);
        lock.show(combo); stage.requestRender();
        if (combo.complete()) stage.postDelayed(rested, REST_MS);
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
            stage.postDelayed(() -> { if (mode == Mode.BUSY) { lock.open(); stage.requestRender(); } }, 180);
        } else {
            buzz.vibrate(VibrationEffect.createWaveform(new long[] {0, 70, 60, 70, 60, 120}, new int[] {0, 220, 0, 220, 0, 255}, -1));
            lock.shake();
            stage.requestRender();
            stage.postDelayed(() -> { if (mode == Mode.BUSY) { mode = was; combo.reset(); lock.show(combo); stage.requestRender(); } }, 520);
        }
    }

    private void opened() {
        if (mode != Mode.BUSY) return;
        if (player.sound != null && player.playing()) openPlaying(); else openList();
    }

    // ---------- the sounds ----------
    private void openList() {
        card(null);
        mode = Mode.LIST;
        int at = list.selected();
        sounds = Sound.all(this);
        List<ListScene.Row> rows = new ArrayList<>();
        for (int i = 0; i < sounds.size(); i++) {
            Sound s = sounds.get(i);
            boolean on = player.sound != null && player.sound.id.equals(s.id);
            long p = on ? player.pos() : Player.place(this, s);
            rows.add(new ListScene.Row(s.name, p > 1000 ? Words.time(s.ms - p) + " left" : Words.time(s.ms)));
            if (on) at = i;
        }
        rows.add(new ListScene.Row("Settings", ""));
        list.rows(rows, at);
        stage.go(list);
        listen(true);
    }

    private void step(int d) {
        if (list.step(d)) tick(VibrationEffect.EFFECT_TICK);
        stage.requestRender();
    }

    private void choose() {
        int i = list.selected();
        if (i >= sounds.size()) { settings(); return; }
        tick(VibrationEffect.EFFECT_CLICK);
        if (player.play(sounds.get(i))) { openPlaying(); return; }
        LinearLayout c = column();
        c.addView(label("This sound can't be played", 28, GOLD, true));
        c.addView(button("Back", this::openList));
        card(c);
    }

    // ---------- playing ----------
    private void openPlaying() {
        card(null);
        mode = Mode.PLAY;
        sync();
        stage.go(play);
        listen(true);
    }

    private final Runnable clock = this::sync;

    /** Tells the drawing where the sound is; it counts on by itself in between. */
    private void sync() {
        if (mode != Mode.PLAY || player.sound == null) return;
        play.show(player.sound.name, player.pos(), player.dur(), player.playing());
        stage.requestRender();
        stage.removeCallbacks(clock);
        if (player.playing()) stage.postDelayed(clock, 2000);
    }

    // ---------- fingers ----------
    private float downX, downY;
    private int held;
    private boolean slid;

    private boolean touch(MotionEvent e) {
        float x = (e.getX() - stage.getWidth() / 2f) / u, y = (e.getY() - stage.getHeight() / 2f) / u;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; slid = false;
                held = mode == Mode.PLAY ? PlayScene.button(x, y) : 0;
                play.press(held);
                list.press(mode == Mode.LIST && Math.abs(y) < 62);
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) > 22 && !slid) { slid = true; play.press(0); list.press(false); }
                if (mode == Mode.LIST && slid && Math.abs(y - downY) > 54) { step(y < downY ? 1 : -1); downY = y; downX = x; }
                break;
            case MotionEvent.ACTION_CANCEL:
                play.press(0); list.press(false);
                break;
            case MotionEvent.ACTION_UP:
                play.press(0); list.press(false);
                if (slid) { if (x - downX > 90 && Math.abs(y - downY) < 90) goBack(); break; }
                tap(y);
        }
        stage.requestRender();
        return true;
    }

    private void tap(float y) {
        if (mode == Mode.CHOOSE || mode == Mode.REPEAT || mode == Mode.LOCKED) { if (combo.phase > 0) startOver(); }   // a tap = start over
        else if (mode == Mode.LIST) { if (Math.abs(y) < 62) choose(); else step(y > 0 ? 1 : -1); }
        else if (mode == Mode.PLAY && held != PlayScene.NONE) {
            tick(VibrationEffect.EFFECT_CLICK);
            if (held == PlayScene.PLAY) player.toggle(); else player.skip(held == PlayScene.BACK ? -15_000 : 15_000);
            sync();
        }
    }

    /** Swipe right or the back button: playing or settings, then the list, then out. */
    private void goBack() {
        if (mode == Mode.PLAY || mode == Mode.SETTINGS) openList(); else if (mode == Mode.LIST || mode == Mode.LOCKED) moveTaskToBack(true);
    }

    private void back() {
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { goBack(); }

    // ---------- settings ----------
    private void settings() {
        mode = Mode.SETTINGS;
        listen(false);
        counted = 0;
        LinearLayout c = column();
        c.addView(label("Settings", 34, GOLD, true));
        c.addView(label("Turn the bezel once\nall the way around", 21, TEXT, false));
        counter = label("0 clicks", 32, GOLD, true);
        c.addView(counter);
        c.addView(button("Back", this::openList));
        c.addView(link("New code", () -> { prefs.edit().clear().apply(); lockUp(); listen(true); }));
        float f = lock.fps();
        c.addView(label((f > 0 ? String.format(Locale.US, "%.0f pictures a second  ·  ", f) : "") + "v" + version(), 16, SOFT, false));
        card(c);
    }

    private void showCount() {
        if (counter != null) counter.setText(Math.abs(counted) + (Math.abs(counted) == 1 ? " click" : " clicks"));
    }

    private void failed(String why) {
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
        stage.tilt(-e.values[0] / SensorManager.GRAVITY_EARTH, e.values[1] / SensorManager.GRAVITY_EARTH);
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
        c.setBackgroundColor(mode == Mode.SETTINGS ? 0xff0b0805 : 0xd6080503);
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
