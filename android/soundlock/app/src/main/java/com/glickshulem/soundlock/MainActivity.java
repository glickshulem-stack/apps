package com.glickshulem.soundlock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Base64;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Sound Lock: the brass combination lock, then the sounds, then the playing screen.
 * First time: pick 3 numbers, then open the lock with them once. After that the app always starts locked;
 * a sound that is playing goes on behind the lock. Every word on every screen is engraved in brass (Su).
 */
public class MainActivity extends Activity implements SensorEventListener {
    private static final long REST_MS = 1100;            // this long on the 3rd number = try the code
    private static final long NEXT_MS = 1400;            // this long on one of the tablet's numbers = go to the next
    private static final long OPEN_MS = 10 * 60_000;     // the code is asked again only this long after leaving the app or the screen going dark (Su)
    private static final long LIT_MS = 3 * 60_000;       // the screen stays on this long after the last touch or click

    private enum Mode { CARD, CHOOSE, REPEAT, LOCKED, BUSY, LIST, PLAY, SETTINGS, COUNT, TABLET, GET, WHERE, REMOVE, LINKS, FORGET }

    private Mode mode = Mode.CARD;
    private final Combo combo = new Combo();
    private int[] picked;                                // the new code, until it opened the lock once
    private StageView stage;
    private final LockScene lock = new LockScene(() -> stage.post(this::opened));
    private final ListScene list = new ListScene();
    private final PlayScene play = new PlayScene();
    private Player player;
    private List<Sound> sounds = new ArrayList<>();
    private Sound chosen;                                // the sound that waits for a place to play
    private List<Where> places = new ArrayList<>();
    private java.util.Set<String> connected;             // gone to the watch's Bluetooth page: these were connected before
    private final AudioDeviceCallback plugged = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { places(false); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { places(false); }
    };
    private boolean asleep;                              // the screen is dark or dimmed
    private long darkAt;                                 // since when
    // While a sound plays, the watch keeps this app in front of the clock even when the screen goes dark, so rest the drawing and the sensor.
    private final DisplayManager.DisplayListener screen = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            boolean dark = getSystemService(DisplayManager.class).getDisplay(id).getState() != Display.STATE_ON;
            if (dark == asleep) return;
            asleep = dark;
            long t = SystemClock.elapsedRealtime();
            if (dark) darkAt = t;
            else if (t - darkAt >= OPEN_MS && prefs.contains("code") && mode != Mode.LOCKED) lockUp();
            stage.sleep(dark);
            listen(!dark);
            if (!dark) sync();
        }
    };
    private FrameLayout root;
    private Panel panel;                                 // the plate on the screen, if any
    private final List<Spot> spots = new ArrayList<>();  // what can be tapped on it
    private int counted;
    private Link link;
    private final int[] tablet = new int[4];             // the numbers from the tablet's screen
    private int window;                                  // which of them is being turned
    private final Runnable next = this::nextNumber;
    private final Runnable leave = this::lockUp;
    private long leftAt;                                 // when the app was left; 0 = it is in front
    private boolean joining;                             // gone to the watch's Wi-Fi page: go on when back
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
        link = Link.get(this);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        stage.setOnTouchListener((v, e) -> touch(e));
        back();
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);   // no picture of the sounds in the recent apps
        if (stillOpen()) openList(); else lockUp();
    }

    @Override protected void onResume() {
        super.onResume();
        stage.onResume();
        player.changed = this::sync;
        link.changed = this::getting;
        listen(true);
        getSystemService(AudioManager.class).registerAudioDeviceCallback(plugged, null);
        getSystemService(DisplayManager.class).registerDisplayListener(screen, null);
        screen.onDisplayChanged(Display.DEFAULT_DISPLAY);
        if (joining) { joining = false; if (mode == Mode.GET && link.paired()) link.fetch(); }
        getting();
    }

    @Override protected void onPause() {
        listen(false);
        player.changed = () -> { };
        link.changed = () -> { };
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(plugged);
        getSystemService(DisplayManager.class).unregisterDisplayListener(screen);
        stage.removeCallbacks(clock);
        stage.onPause();
        super.onPause();
    }

    /** The app stays open for a while after leaving it, then it locks again. */
    @Override protected void onStop() {
        super.onStop();
        stage.removeCallbacks(rested);
        stage.removeCallbacks(next);
        leftAt = SystemClock.elapsedRealtime();
        if (!prefs.contains("code")) return;                     // still picking the first code
        if (mode == Mode.LOCKED || mode == Mode.BUSY) lockUp();
        else { prefs.edit().putLong("left", leftAt).putInt("boot", boot()).apply(); stage.postDelayed(leave, OPEN_MS); }
    }

    /** Android may close the app meanwhile; it is still open if it was left a short time ago, since the same start of the watch. */
    private boolean stillOpen() {
        long gone = SystemClock.elapsedRealtime() - prefs.getLong("left", Long.MIN_VALUE / 2);
        return prefs.contains("code") && prefs.contains("left") && gone >= 0 && gone < OPEN_MS && prefs.getInt("boot", -1) == boot();
    }

    private int boot() { return android.provider.Settings.Global.getInt(getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 0); }

    /** The timer above can sleep with the watch, so look at the clock too. */
    @Override protected void onStart() {
        super.onStart();
        stage.removeCallbacks(leave);
        if (leftAt != 0 && SystemClock.elapsedRealtime() - leftAt >= OPEN_MS && prefs.contains("code")) lockUp();
        leftAt = 0;
        lit();
    }

    // ---------- the steps ----------
    private void lockUp() {
        combo.reset();
        lock.close(combo);
        stage.removeCallbacks(leave);
        prefs.edit().remove("left").apply();
        panel = null;
        if (prefs.contains("code")) { mode = Mode.LOCKED; awake(); stage.cut(lock); } else chooseCard();
    }

    private void chooseCard() {
        mode = Mode.CARD;
        picked = null;
        show(new Panel(Panel.THREE_LINES, () -> Words.panel("Pick your code", new Words.Line("Turn right to number 1", 0, -27, 24, 262),
            new Words.Line("Turn left to number 2", 0, 3, 24, 262), new Words.Line("Turn right to number 3", 0, 33, 24, 262), new Words.Line("Start", 0, 119, 29, 80))),
            new Spot(0, 110, 47, 47, () -> begin(Mode.CHOOSE)));
    }

    private void begin(Mode m) { panel = null; mode = m; combo.reset(); lock.close(combo); stage.go(lock); }

    private void startOver() {
        stage.removeCallbacks(rested);
        combo.reset();
        lock.show(combo); stage.requestRender();
        tick(VibrationEffect.EFFECT_TICK);
    }

    private void click(int dir) {
        lit();
        if (mode == Mode.COUNT) { counted += dir; countWords(); return; }
        if (mode == Mode.TABLET) { turnTablet(dir); return; }
        if (rows()) { step(dir); return; }
        if (mode == Mode.PLAY) {
            if (spinning) move(dir); else volume(dir);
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
            Panel p = new Panel(Panel.CODE, () -> Words.panel("Your code", new Words.Line("1st", -78, 20, 15, 60), new Words.Line("2nd", 0, 20, 15, 60), new Words.Line("3rd", 78, 20, 15, 60),
                new Words.Line("Try it", -52, 113, 25, 74), new Words.Line("New", 52, 113, 25, 74)));
            p.numbers(n);
            show(p, new Spot(-52, 105, 44, 44, () -> begin(Mode.REPEAT)), new Spot(52, 105, 44, 44, this::chooseCard));
            return;
        }
        boolean right = mode == Mode.REPEAT ? java.util.Arrays.equals(n, picked) : hash(n, prefs.getString("salt", "")).equals(prefs.getString("code", ""));
        Mode was = mode;
        mode = Mode.BUSY;
        if (right) {
            if (was == Mode.REPEAT) save(n);
            buzz.vibrate(VibrationEffect.createWaveform(new long[] {0, 35, 70, 60}, new int[] {0, 160, 0, 255}, -1));
            stage.postDelayed(() -> { if (mode == Mode.BUSY) { lock.open(behind()); stage.requestRender(); } }, 180);
        } else {
            buzz.vibrate(VibrationEffect.createWaveform(new long[] {0, 70, 60, 70, 60, 120}, new int[] {0, 220, 0, 220, 0, 255}, -1));
            lock.shake();
            stage.requestRender();
            stage.postDelayed(() -> { if (mode == Mode.BUSY) { mode = was; combo.reset(); lock.show(combo); stage.requestRender(); } }, 520);
        }
    }

    private void opened() {
        if (mode != Mode.BUSY) return;
        stage.arrive();
        if (player.sound != null && player.playing()) openPlaying(); else openList();
    }

    /** The screen at the end of the flight, made ready before it starts. */
    private Scene behind() {
        if (player.sound == null || !player.playing()) { fillList(); return list; }
        play.show(player.sound.name, player.pos(), player.dur(), true);
        return play;
    }

    // ---------- the sounds ----------
    private void openList() {
        panel = null;
        mode = Mode.LIST;
        fillList();
        awake();
        stage.go(list);
        listen(true);
    }

    private void fillList() {
        int at = 0;
        sounds = Sound.all(this);
        if (chosen != null) for (int i = 0; i < sounds.size(); i++) if (sounds.get(i).id.equals(chosen.id)) at = i;
        List<ListScene.Row> rows = new ArrayList<>();
        for (int i = 0; i < sounds.size(); i++) {
            Sound s = sounds.get(i);
            boolean on = player.sound != null && player.sound.id.equals(s.id);
            long p = on ? player.pos() : Player.place(this, s);
            rows.add(new ListScene.Row(s.name, p > 1000 ? Words.time(s.ms - p) + " left" : Words.time(s.ms)));
            if (on) at = i;
        }
        list.rows(rows, at);
        left();
    }

    /** The small plate at the top: the last sound, if it was begun. */
    private void left() {
        Sound s = player.last();
        long p = s == null ? 0 : player.sound != null ? player.pos() : Player.place(this, s);
        if (player.playing()) list.left(s.name, "Playing now"); else if (p > 1000) list.left(s.name, Words.time(s.ms - p) + " left"); else list.left(null, null);
    }

    private void goOn() {
        tick(VibrationEffect.EFFECT_CLICK);
        chosen = player.last();
        if (chosen == null) return;
        if (!player.ready(chosen)) { where(); return; }
        if (!player.playing()) player.resume();
        openPlaying();
    }

    private void step(int d) {
        if (list.step(d)) tick(VibrationEffect.EFFECT_TICK);
        if (mode == Mode.LIST && !sounds.isEmpty()) chosen = sounds.get(list.selected());
        stage.requestRender();
    }

    private void choose() {
        tick(VibrationEffect.EFFECT_CLICK);
        chosen = sounds.get(list.selected());
        if (player.playing() && player.sound.id.equals(chosen.id)) { openPlaying(); return; }
        where();
    }

    /** The sounds, the places to play them and the tablet page all slide under the same brass bar. */
    private boolean rows() { return mode == Mode.LIST || mode == Mode.WHERE || mode == Mode.LINKS; }

    // ---------- where to play (Su: ask every time a sound starts) ----------
    private void where() {
        panel = null;
        mode = Mode.WHERE;
        connected = null;
        places(true);
        stage.go(list);
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {android.Manifest.permission.BLUETOOTH_CONNECT}, 2);
    }

    /** Fills the list; again when something connects. Coming back from the Bluetooth page with a new device connected, the sound starts on it. */
    private void places(boolean first) {
        if (mode != Mode.WHERE) return;
        String was = !first && list.selected() < places.size() ? places.get(list.selected()).address : prefs.getString("where", "");
        boolean more = !first && list.selected() >= places.size();
        places = Where.all(this);
        List<ListScene.Row> rows = new ArrayList<>();
        int at = 0;
        for (int i = 0; i < places.size(); i++) {
            Where w = places.get(i);
            if (connected != null && !w.speaker() && w.out != null && !connected.contains(w.address)) { start(w); return; }
            rows.add(new ListScene.Row(w.name, w.speaker() ? "Tap to play" : w.out != null ? "Connected, tap to play" : "Tap to connect"));
            if (w.address.equals(was) && (!first || w.out != null)) at = i;
        }
        rows.add(new ListScene.Row("New device", "Tap to connect"));
        list.rows(rows, more ? places.size() : at);
        awake();
        stage.requestRender();
    }

    private void playHere() {
        tick(VibrationEffect.EFFECT_CLICK);
        int i = list.selected();
        if (i < places.size() && (places.get(i).speaker() || places.get(i).out != null)) start(places.get(i)); else bluetoothPage();
    }

    /** Android lets only the watch itself connect a device, so this opens its Bluetooth page, which closes by itself once connected. */
    private void bluetoothPage() {
        connected = new java.util.HashSet<>();
        for (Where w : places) if (w.out != null) connected.add(w.address);
        try {
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).putExtra("EXTRA_CONNECTION_ONLY", true)
                .putExtra("EXTRA_CLOSE_ON_CONNECT", true).putExtra("android.bluetooth.devicepicker.extra.FILTER_TYPE", 1));
        } catch (RuntimeException e) { connected = null; }   // this watch has no such page
    }

    private void start(Where w) {
        connected = null;
        prefs.edit().putString("where", w.address).apply();
        if (player.play(chosen, w.out)) { openPlaying(); return; }
        mode = Mode.CARD;
        message("Sorry", "Can't play this", "Send it again from the tablet", "Back", this::openList);
    }

    // ---------- taking a sound off the watch ----------
    private final Runnable holdSound = this::askRemove;

    private void askRemove() {
        if (mode != Mode.LIST) return;
        Sound s = sounds.get(list.selected());
        if (!s.removable()) return;
        up();
        slid = true;                                     // lifting the finger is not a tap
        tick(VibrationEffect.EFFECT_HEAVY_CLICK);
        chosen = s;
        mode = Mode.REMOVE;
        panel = new Panel(Panel.MESSAGE, () -> Words.panel(""));
        two("Remove it?", s.name, Math.max(1, mb(s.bytes())) + " MB on the watch", "Yes", () -> { player.remove(s); openList(); }, "No", this::openList);
    }

    // ---------- the bezel while playing ----------
    private static final long SAY_MS = 1800, MOVED_MS = 1000, SPIN_MS = 5000, STEP = 10_000;
    private boolean spinning;                            // the cog is in: a click moves 10 seconds
    private boolean landed;                              // the sound is already playing where the clicks led
    private long target, came;                           // where the clicks lead to, and where this turn of the bezel began
    private int way;                                     // this turn goes back (-1) or ahead (1); 0 = the next click begins a new one
    private final Runnable name = () -> { way = 0; play.say(null); stage.requestRender(); };
    private final Runnable land = () -> { if (mode == Mode.PLAY) { landed = true; player.seek(target); sync(); } };
    private final Runnable spinOff = () -> spin(false);

    private void spin(boolean on) {
        if (spinning && !on) { stage.removeCallbacks(land); if (!landed) land.run(); }
        spinning = on;
        came = target = player.pos();
        way = 0;
        landed = true;
        play.engage(on);
        play.say(on ? "Spin to move" : null);
        stage.removeCallbacks(name);
        stage.removeCallbacks(spinOff);
        if (on) stage.postDelayed(spinOff, SPIN_MS);
        stage.requestRender();
    }

    /**
     * The numbers and the mercury go along at once; the sound follows when the bezel rests for a moment.
     * The plate adds up one turn: turning the other way, or a second of rest, begins again at 10 (Su).
     */
    private void move(int dir) {
        long end = Math.max(0, player.dur() - 500);
        if (landed) { landed = false; long p = player.pos(); came += p - target; target = p; }       // it played on meanwhile
        long to = Math.max(0, Math.min(end, target + dir * STEP));
        if (to == target) return;
        if (dir != way) { way = dir; came = target; }
        target = to;
        tick(VibrationEffect.EFFECT_TICK);
        long s = Math.round((target - came) / 1000.0), a = Math.abs(s);
        play.click(dir);
        play.say((s < 0 ? "Back " : "Ahead ") + (a < 60 ? a + " sec" : a / 60 + ":" + (a % 60 < 10 ? "0" : "") + a % 60));
        play.show(player.sound.name, target, player.dur(), player.playing());
        stage.removeCallbacks(clock);
        stage.removeCallbacks(land);
        stage.postDelayed(land, 500);
        stage.removeCallbacks(name);
        stage.postDelayed(name, MOVED_MS);
        stage.removeCallbacks(spinOff);
        stage.postDelayed(spinOff, SPIN_MS);
        stage.requestRender();
    }

    /** The watch's own volume first; past its top the sound itself gets louder, up to 300% (Su). */
    private void volume(int dir) {
        AudioManager a = getSystemService(AudioManager.class);
        int top = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), v = a.getStreamVolume(AudioManager.STREAM_MUSIC), b = player.boost();
        if (v >= top && (dir > 0 || b > 100)) {
            if (player.boost(Math.max(100, Math.min(300, b + dir * 10)))) b = player.boost();
        } else {
            if (b > 100) { player.boost(100); b = 100; }
            a.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
            v = a.getStreamVolume(AudioManager.STREAM_MUSIC);
        }
        play.say("Volume " + (v >= top ? b : Math.round(100f * v / top)) + "%");
        stage.removeCallbacks(name);
        stage.postDelayed(name, SAY_MS);
        stage.requestRender();
    }

    // ---------- playing ----------
    private void openPlaying() {
        panel = null;
        mode = Mode.PLAY;
        spinning = false;
        spin(false);
        sync();
        stage.go(play);
        listen(true);
    }

    private final Runnable clock = this::sync;

    /** Tells the drawing where the sound is; it counts on by itself in between. */
    private void sync() {
        awake();
        if (mode == Mode.LIST) { left(); stage.requestRender(); }
        if (mode != Mode.PLAY || player.sound == null) return;
        play.show(player.sound.name, player.pos(), player.dur(), player.playing());
        stage.requestRender();
        stage.removeCallbacks(clock);
        if (player.playing() && !asleep) stage.postDelayed(clock, 2000);
    }

    // ---------- fingers ----------
    private float downX, downY;
    private int held;
    private boolean slid;

    private boolean touch(MotionEvent e) {
        float x = (e.getX() - stage.getWidth() / 2f) / u, y = (e.getY() - stage.getHeight() / 2f) / u;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lit();
                downX = x; downY = y; slid = false;
                held = mode == Mode.PLAY ? PlayScene.button(x, y) : 0;
                play.press(held);
                list.press(rows() && Math.abs(y) < ListScene.BAR, rows() && ListScene.onCog(x, y));
                list.pressLeft(rows() && list.onLeft(x, y));
                stage.removeCallbacks(holdSound);
                if (mode == Mode.LIST && Math.abs(y) < ListScene.BAR) stage.postDelayed(holdSound, 900);
                spot = spot(x, y);
                if (spot != null) panel.press(spot.x, spot.y, spot.w, spot.h);
                stage.removeCallbacks(hold);
                if (spot != null && spot.hold != null) stage.postDelayed(hold, 900);
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) > 22 && !slid) { slid = true; up(); }
                if (rows() && slid && Math.abs(y - downY) > 54) { step(y < downY ? 1 : -1); downY = y; downX = x; }
                break;
            case MotionEvent.ACTION_CANCEL:
                up();
                break;
            case MotionEvent.ACTION_UP:
                up();
                if (slid) { if (x - downX > 90 && Math.abs(y - downY) < 90) goBack(); break; }
                tap(x, y);
        }
        stage.requestRender();
        return true;
    }

    private void up() {
        play.press(0); list.press(false, false); list.pressLeft(false);
        if (panel != null) panel.release();
        stage.removeCallbacks(hold);
        stage.removeCallbacks(holdSound);
    }

    /** Something to tap on a plate: middle, half width and height. */
    private static final class Spot {
        final float x, y, w, h; final Runnable go, hold;
        Spot(float x, float y, float w, float h, Runnable go) { this(x, y, w, h, go, null); }
        Spot(float x, float y, float w, float h, Runnable go, Runnable hold) { this.x = x; this.y = y; this.w = w; this.h = h; this.go = go; this.hold = hold; }
    }
    private Spot spot;
    private final Runnable hold = () -> { Spot s = spot; spot = null; if (s != null && panel != null) { up(); tick(VibrationEffect.EFFECT_HEAVY_CLICK); s.hold.run(); } };

    private Spot spot(float x, float y) {
        if (panel == null) return null;
        for (Spot s : spots) if (Math.abs(x - s.x) < s.w + 4 && Math.abs(y - s.y) < s.h + 4) return s;
        return null;
    }

    private void tap(float x, float y) {
        if (mode == Mode.BUSY) { lock.skip(); return; }
        if (panel != null) {
            Spot s = spot;
            spot = null;
            if (s != null) { tick(VibrationEffect.EFFECT_CLICK); s.go.run(); }
            else if (mode == Mode.TABLET && Math.abs(y + 14) < 34 && Math.abs(x) < 132) { window = Math.min(3, (int) ((x + 132) / 66)); panel.pointer(window); stage.removeCallbacks(next); }
            return;
        }
        if (mode == Mode.CHOOSE || mode == Mode.REPEAT || mode == Mode.LOCKED) { if (combo.phase > 0) startOver(); }   // a tap = start over
        else if (rows()) {
            if (list.onLeft(x, y)) goOn();
            else if (ListScene.onCog(x, y)) { tick(VibrationEffect.EFFECT_CLICK); if (mode == Mode.WHERE) bluetoothPage(); else settings(); }
            else if (Math.abs(y) < ListScene.BAR) { if (mode == Mode.LIST) choose(); else if (mode == Mode.WHERE) playHere(); else { tick(VibrationEffect.EFFECT_CLICK); links.get(list.selected()).run(); } }
            else step(y > 0 ? 1 : -1);
        }
        else if (mode == Mode.PLAY && held != PlayScene.NONE) {
            tick(VibrationEffect.EFFECT_CLICK);
            if (held == PlayScene.COG) { spin(!spinning); return; }
            if (spinning) spin(false);
            if (held == PlayScene.PLAY && !player.playing() && player.outGone()) { chosen = player.sound; where(); return; }
            if (held == PlayScene.PLAY) player.toggle(); else player.skip(held == PlayScene.BACK ? -10_000 : 10_000);
            sync();
        }
    }

    /** Swipe right or the back button: playing or settings, then the list, then out. */
    private void goBack() {
        if (mode == Mode.PLAY && spinning) spin(false);
        if (mode == Mode.PLAY || mode == Mode.SETTINGS || mode == Mode.WHERE || mode == Mode.REMOVE) openList();
        else if (mode == Mode.COUNT || mode == Mode.TABLET || mode == Mode.GET || mode == Mode.LINKS) settings();       // a sound that is coming goes on
        else if (mode == Mode.FORGET) links();
        else if (mode == Mode.LIST || mode == Mode.LOCKED) moveTaskToBack(true);
    }

    private void back() {
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { goBack(); }

    // ---------- settings ----------
    private void settings() {
        stage.removeCallbacks(next);
        mode = Mode.SETTINGS;
        float f = lock.fps();
        String small = version() + (f > 0 ? String.format(Locale.US, " · %.0f", f) : ""), two = link.paired() ? "Get sounds" : "Connect tablet";
        show(new Panel(Panel.SETTINGS, () -> Words.panel("Settings", new Words.Line("Change lock code", 0, -54, 24, 200), new Words.Line(two, 0, 8, 26, 240),
            new Words.Line("Tablet and Wi-Fi", 0, 70, 24, 200), new Words.Line("Lock", -44, 140, 21, 54),
            new Words.Line("Back", 44, 137, 21, 54), new Words.Line(small, 44, 152, 11, 48))),
            new Spot(0, -62, 128, 26, () -> { prefs.edit().clear().apply(); lockUp(); }),
            new Spot(0, 0, 148, 26, () -> { if (link.paired()) { link.fetch(); get(); } else tabletCode(); }, this::tabletCode),   // hold = connect a new tablet
            new Spot(0, 62, 128, 26, this::links),
            new Spot(-44, 133, 32, 32, this::lockUp), new Spot(44, 133, 32, 32, this::openList));
    }

    // ---------- tablet and Wi-Fi ----------
    private final List<Runnable> links = new ArrayList<>();      // what each row does

    private void links() {
        panel = null;
        mode = Mode.LINKS;
        List<ListScene.Row> rows = new ArrayList<>();
        links.clear();
        boolean on = link.paired();
        rows.add(new ListScene.Row(on ? "Pair again" : "Pair tablet", "With the 4 numbers")); links.add(this::tabletCode);
        rows.add(new ListScene.Row("Choose Wi-Fi", "Car, home or hotspot")); links.add(this::wifiPage);
        if (on) { rows.add(new ListScene.Row("Forget tablet", "Disconnect from it")); links.add(this::askForget); }
        rows.add(new ListScene.Row("Count clicks", "Of the bezel")); links.add(this::count);
        list.rows(rows, 0);
        awake();
        stage.go(list);
        listen(true);
    }

    private void askForget() {
        mode = Mode.FORGET;
        panel = new Panel(Panel.MESSAGE, () -> Words.panel(""));
        two("Forget it?", "This tablet", "Your sounds stay on the watch", "Yes", () -> { link.forget(); links(); }, "No", this::links);
    }

    private void count() {
        mode = Mode.COUNT;
        counted = 0;
        message("Bezel clicks", "", "Turn it once all around", "Done", this::settings);
        countWords();
    }

    private void countWords() {
        int n = Math.abs(counted);
        words("Bezel clicks", n + (n == 1 ? " click" : " clicks"), "Turn it once all around", "Done");
    }

    // ---------- the tablet ----------
    /** The 4 numbers on the tablet's screen, turned in with the bezel. */
    private void tabletCode() {
        link.cancel();
        mode = Mode.TABLET;
        window = 0;
        java.util.Arrays.fill(tablet, 0);
        Panel p = new Panel(Panel.TABLET_CODE, () -> Words.panel("Tablet code", new Words.Line("Start", 0, 107, 25, 80), new Words.Line("over", 0, 129, 25, 80)));
        p.pointer(0);
        show(p, new Spot(0, 110, 47, 47, () -> {
            stage.removeCallbacks(next);
            window = 0;
            for (int i = 0; i < 4; i++) tablet[i] = Math.round(tablet[i] / (float) Combo.N) * Combo.N;
            panel.numbers(tablet); panel.pointer(0);
        }));
    }

    private void turnTablet(int dir) {
        tablet[window] += dir;
        tick(VibrationEffect.EFFECT_TICK);
        panel.numbers(tablet);
        stage.requestRender();
        stage.removeCallbacks(next);
        stage.postDelayed(next, NEXT_MS);
    }

    /** Resting on a number: on to the next one; after the last, connect. */
    private void nextNumber() {
        if (mode != Mode.TABLET) return;
        tick(VibrationEffect.EFFECT_CLICK);
        if (window < 3) { panel.pointer(++window); stage.requestRender(); return; }
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) n[i] = Math.floorMod(tablet[i], Combo.N);
        numbers = n;
        String[] need = {android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT};
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(need[1]) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(need, 1);
        else pair();
    }

    private int[] numbers;

    private void pair() { link.pair(numbers); get(); }

    @Override public void onRequestPermissionsResult(int id, String[] p, int[] r) {
        if (mode == Mode.TABLET && numbers != null) pair();              // not allowed: the next screen says so
        if (mode == Mode.WHERE) places(true);
    }

    private void get() {
        mode = Mode.GET;
        message("", "", "", "", () -> { });
        getting();
    }

    /** Shows how far the tablet's sound is. */
    private void getting() {
        if (mode != Mode.GET || panel == null) return;
        awake();
        Link.State s = link.state;
        if (s.step == Link.PAIRED || s.step == Link.DONE || s.step == Link.FAILED) {
            if (s.step != Link.FAILED) one();
            panel.spin(false);
            panel.fill(s.step == Link.DONE ? 1 : 0);
            if (s.step == Link.PAIRED) {                 // straight on to the Wi-Fi
                Runnable go = () -> { if (mode == Mode.GET && link.state.step == Link.PAIRED) { link.fetch(); getting(); } };
                words("Tablet", "Paired", "Now Send sound on the tablet", "OK");
                spots(new Spot(0, 110, 47, 47, go));
                if (!link.busy()) stage.postDelayed(go, 1800);
                return;
            }
            if (s.step == Link.DONE) {
                words("Get sounds", s.count == 0 ? "Nothing new" : s.count == 1 ? "1 new sound" : s.count + " new sounds", s.count == 0 ? "Send one from the tablet" : "Ready to play", "OK");
                spots(new Spot(0, 110, 47, 47, this::openList));
                return;
            }
            if (s.why == Link.NO_WIFI || s.why == Link.NOT_FOUND) {
                boolean wifi = s.why == Link.NO_WIFI;
                two("Get sounds", wifi ? "No Wi-Fi yet" : "No tablet found", wifi ? "Join the tablet's Wi-Fi" : "Same Wi-Fi? Tap Send sound", "Again", () -> { link.fetch(); get(); });
                return;
            }
            boolean pair = !link.paired() || s.why == Link.OLD_KEY;
            String[] w = s.why == Link.NO_BLUETOOTH ? new String[] {"No Bluetooth", "Turn it on and allow it"}
                : s.why == Link.NO_ANSWER ? new String[] {"No tablet found", "Is it showing 4 numbers?"}
                : s.why == Link.WRONG ? new String[] {"Wrong numbers", "Check the 4 numbers"}
                : s.why == Link.OLD_KEY ? new String[] {"Connect again", "The tablet forgot this watch"}
                : s.why == Link.FULL ? new String[] {"Watch is full", "Not enough room for it"} : new String[] {"It stopped", "Keep the tablet close by"};
            one();
            words(pair ? "Tablet" : "Get sounds", w[0], w[1], "Again");
            spots(new Spot(0, 110, 47, 47, () -> { if (pair) tabletCode(); else { link.fetch(); get(); } }));
            return;
        }
        Runnable stop = () -> { link.cancel(); settings(); };
        if (link.pairing()) { one(); panel.fill(0); words("Tablet", "Looking...", "Keep the tablet close by", null); spots(new Spot(0, 110, 47, 47, stop)); }
        else if (s.step == Link.GETTING) {
            one();
            panel.fill(s.all > 0 ? s.got / (float) s.all : 0);
            words(s.name, part(s.got) + " of " + part(s.all) + " MB", s.rate > 0 ? String.format(Locale.US, "%.1f MB a second", s.rate / 1e6) : "Coming from the tablet", null);
            spots(new Spot(0, 110, 47, 47, stop));
        } else if (s.step == Link.LISTENING) two("Get sounds", "Listening...", "Tap Send sound on the tablet", "Stop", stop);
        else if (s.step == Link.WAITING) two("Get sounds", "Wi-Fi is on", s.all > 0 ? "Trying again" : "Tap Send sound on the tablet", "Stop", stop);
        else if (s.step == Link.QUESTION) two("Get sounds", "Connecting...", "If the watch asks, say yes", "Stop", stop);
        else two("Get sounds", "Connecting...", "Turning the Wi-Fi on", "Stop", stop);
        panel.spin(true);
    }

    /** The message plate with one button. */
    private void one() { if (panel.kind != Panel.MESSAGE) message("", "", "", "", () -> { }); }

    /** The message plate with a second button that opens the watch's Wi-Fi page. */
    private void two(String title, String big, String small, String left, Runnable go) { two(title, big, small, left, go, "Wi-Fi", this::wifiPage); }

    private void two(String title, String big, String small, String left, Runnable go, String right, Runnable other) {
        if (panel.kind != Panel.TWO_BUTTONS) { shown = ""; show(new Panel(Panel.TWO_BUTTONS, () -> Words.panel(title))); }
        spots(new Spot(-52, 105, 44, 44, go), new Spot(52, 105, 44, 44, other));
        String all = title + "\n" + big + "\n" + small + "\n" + left;
        if (!all.equals(shown)) {
            shown = all;
            panel.words(() -> Words.panel(title, new Words.Line(big, 0, -7, 37, 262), new Words.Line(small, 0, 20, 19, 262),
                new Words.Line(left, -52, 113, 25, 74), new Words.Line(right, 52, 113, 25, 74)));
        }
        stage.requestRender();
    }

    /** Straight to the watch's own Wi-Fi page; coming back goes on by itself, without the code. */
    private void wifiPage() {
        for (String page : new String[] {"com.google.android.clockwork.settings.connectivity.wifi.ADD_NETWORK_SETTINGS", android.provider.Settings.ACTION_WIFI_SETTINGS, android.provider.Settings.ACTION_SETTINGS}) {
            try { startActivity(new android.content.Intent(page)); joining = true; return; } catch (RuntimeException e) { /* this watch has no such page */ }
        }
    }

    /** With one digit behind the point while it is small. */
    private static String part(long bytes) { return bytes < 99.95e6 ? String.format(Locale.US, "%.1f", bytes / 1e6) : String.valueOf(mb(bytes)); }
    private static long mb(long bytes) { return Math.round(bytes / 1e6); }

    // ---------- plates ----------
    private void show(Panel p, Spot... s) {
        panel = p;
        spot = null;
        spots(s);
        awake();
        stage.go(p);
    }

    /** The screen stays on for 3 minutes after the last touch and while pairing, but may go dark while waiting for or getting sounds, to save battery (Su). */
    private void awake() {
        boolean getting = mode == Mode.GET && link.busy() && !link.pairing() && link.state.step != Link.QUESTION;
        boolean playing = player.playing() && !spinning && mode != Mode.TABLET && mode != Mode.GET;      // then the watch may go dark as it likes; the sound goes on (Su)
        stage.setKeepScreenOn(!getting && !playing && (lit || mode == Mode.TABLET || mode == Mode.GET && link.busy()));
    }

    private boolean lit;
    private final Runnable dim = () -> { lit = false; awake(); };

    private void lit() {
        lit = true;
        awake();
        stage.removeCallbacks(dim);
        stage.postDelayed(dim, LIT_MS);
    }

    private void spots(Spot... s) { spots.clear(); spots.addAll(java.util.Arrays.asList(s)); }

    private void message(String title, String big, String small, String button, Runnable go) {
        shown = "";
        show(new Panel(Panel.MESSAGE, () -> Words.panel(title)), new Spot(0, 110, 47, 47, go));
        words(title, big, small, button);
    }

    private String shown = "";

    /** The words of a message; button null = the cancel cross. */
    private void words(String title, String big, String small, String button) {
        String all = title + "\n" + big + "\n" + small + "\n" + button;
        if (!all.equals(shown)) {
            shown = all;
            panel.words(() -> Words.panel(title, new Words.Line(big, 0, -7, 37, 262), new Words.Line(small, 0, 20, 19, 262),
                button == null ? new Words.Line("X", 0, 110, 0, 0) : new Words.Line(button, 0, 119, 27, 80)));
        }
        stage.requestRender();
    }

    /** Only if the graphics chip refuses to draw: then nothing can be engraved. */
    private void failed(String why) {
        mode = Mode.CARD;
        TextView t = new TextView(this);
        t.setText("The app could not be drawn\n\n" + (why.length() > 220 ? why.substring(0, 220) : why));
        t.setTextColor(0xffe2bc6a);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Math.round(50 * u), 0, Math.round(50 * u), 0);
        t.setBackgroundColor(0xff0b0805);
        root.addView(t, new FrameLayout.LayoutParams(-1, -1));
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
        if (!on || asleep) return;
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
}
