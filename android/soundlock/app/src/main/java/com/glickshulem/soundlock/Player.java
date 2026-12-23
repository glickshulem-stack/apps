package com.glickshulem.soundlock;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

/** Plays one sound at a time and remembers the place in each. Everything runs on the main thread. */
final class Player {
    private static Player one;
    static Player get(Context c) { if (one == null) one = new Player(c.getApplicationContext()); return one; }

    private final Context ctx;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioAttributes kind = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
    private final AudioFocusRequest focus;
    private MediaPlayer mp;
    private LoudnessEnhancer louder;
    private int boost = 100;                             // percent; above 100 = louder than the watch's own full volume
    private boolean again;                               // paused by a call or alarm: go on afterwards
    Sound sound;
    private AudioDeviceInfo out;                         // where it plays, as chosen when it started
    Runnable changed = () -> { };
    private final Runnable keep = new Runnable() { @Override public void run() { save(); main.postDelayed(this, 15_000); } };

    private Player(Context c) {
        ctx = c;
        audio = c.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(kind).setOnAudioFocusChangeListener(f -> {
            if (f == AudioManager.AUDIOFOCUS_GAIN) { if (again) resume(); }
            else if (f == AudioManager.AUDIOFOCUS_LOSS) { again = false; pause(); }
            else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { boolean p = playing(); pause(); again = p; }
        }, main).build();
    }

    static long place(Context c, Sound s) { return Sound.prefs(c).getLong("pos_" + s.id, 0); }

    boolean playing() { return mp != null && mp.isPlaying(); }
    long pos() { return mp == null ? sound == null ? 0 : place(ctx, sound) : mp.getCurrentPosition(); }
    long dur() { return mp == null ? sound == null ? 1 : sound.ms : Math.max(1, mp.getDuration()); }

    /** The earbuds or speaker it played on are gone: ask again instead of playing aloud. */
    boolean outGone() {
        if (out == null || !Where.bluetooth(out)) return false;
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (d.getId() == out.getId()) return false;
        return true;
    }

    /** False = this sound can't be played. */
    boolean play(Sound s, AudioDeviceInfo on) {
        if (on == null || out == null || on.getId() != out.getId()) boost(100);      // never a sudden loud start in someone's ears
        out = on;
        if (mp != null) mp.setPreferredDevice(on);
        return play(s);
    }

    /** Off the watch, also when it is playing now. */
    void remove(Sound s) {
        if (sound != null && sound.id.equals(s.id)) { stop(); sound = null; }
        s.remove(ctx);
    }

    private boolean play(Sound s) {
        if (sound != null && sound.id.equals(s.id) && mp != null) { resume(); return true; }
        stop();
        MediaPlayer m = new MediaPlayer();
        try {
            m.setAudioAttributes(kind);
            m.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
            s.open(ctx, m::setDataSource);
            m.prepare();
            m.setPreferredDevice(out);
            long p = place(ctx, s);
            if (p > 0 && p < m.getDuration() - 2000) m.seekTo(p, MediaPlayer.SEEK_CLOSEST);
        } catch (Exception e) { m.release(); return false; }
        m.setOnCompletionListener(x -> { pause(); mp.seekTo(0); Sound.prefs(ctx).edit().putLong("pos_" + sound.id, 0).apply(); changed.run(); });
        m.setOnErrorListener((x, a, b) -> { stop(); changed.run(); return true; });
        mp = m;
        sound = s;
        boost(boost);
        resume();
        return true;
    }

    void resume() {
        again = false;
        if (mp == null) { if (sound != null) play(sound); return; }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
        mp.start();
        main.removeCallbacks(keep);
        main.postDelayed(keep, 15_000);
        try { ctx.startForegroundService(new Intent(ctx, PlayService.class)); } catch (IllegalStateException e) { /* started from outside the app: plays until Android stops it */ }
        changed.run();
    }

    void pause() {
        main.removeCallbacks(keep);
        if (mp != null && mp.isPlaying()) mp.pause();
        save();
        PlayService.paused();
        changed.run();
    }

    void toggle() { if (playing()) { again = false; pause(); audio.abandonAudioFocusRequest(focus); } else resume(); }

    int boost() { return boost; }

    /** 100 to 200 percent of the watch's full volume. False = this watch can't. */
    boolean boost(int percent) {
        boost = percent;
        if (mp == null || louder == null && percent <= 100) return true;
        try {
            if (louder == null) louder = new LoudnessEnhancer(mp.getAudioSessionId());
            louder.setTargetGain((int) Math.round(2000 * Math.log10(percent / 100.0)));      // hundredths of a decibel
            louder.setEnabled(percent > 100);
            return true;
        } catch (RuntimeException e) { boost = 100; return false; }
    }

    void skip(long by) { seek(pos() + by); }

    void seek(long to) {
        if (mp == null) return;
        mp.seekTo(Math.max(0, Math.min(dur() - 500, to)), MediaPlayer.SEEK_CLOSEST);
        changed.run();
    }

    private void save() { if (mp != null && sound != null) Sound.prefs(ctx).edit().putLong("pos_" + sound.id, mp.getCurrentPosition()).apply(); }

    void stop() {
        if (mp == null) return;
        pause();
        if (louder != null) { louder.release(); louder = null; }
        mp.release();
        mp = null;
    }
}
