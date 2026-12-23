package com.glickshulem.soundlock;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.DynamicsProcessing;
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
    private AudioEffect louder;                          // DynamicsProcessing, or LoudnessEnhancer where that is missing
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
        Sound.prefs(ctx).edit().putString("last", s.id).apply();
        boost(boost);
        resume();
        return true;
    }

    /** The sound that played last, also after the app was closed; null = none or not on the watch any more. */
    Sound last() {
        if (sound != null) return sound;
        String id = Sound.prefs(ctx).getString("last", "");
        for (Sound s : Sound.all(ctx)) if (s.id.equals(id)) return s;
        return null;
    }

    /** Can go on at once in the same place, without asking where to play. */
    boolean ready(Sound s) { return mp != null && sound != null && sound.id.equals(s.id) && !outGone(); }

    /** The play button of the earbuds. Never starts aloud: after the app was closed it plays only on what is connected. */
    void button() {
        if (playing() || outGone()) return;
        if (mp == null) {
            Sound s = last();
            AudioDeviceInfo buds = null;
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (Where.bluetooth(d)) buds = d;
            if (s != null && buds != null) play(s, buds);
        } else resume();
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

    /**
     * 100 to 300 percent of the watch's full volume, one decibel for each 10 percent. False = this watch can't.
     * Quiet parts get all of it. Loud parts are squeezed so that the loudest one still ends just below full scale,
     * otherwise it would crackle. On the watch's own speaker the deep bass it can't play makes room for voices.
     */
    boolean boost(int percent) {
        boost = percent;
        if (mp == null || louder == null && percent <= 100) return true;
        try {
            float db = (percent - 100) / 10f;
            if (louder == null) louder = effect(mp.getAudioSessionId());
            if (louder instanceof DynamicsProcessing) squeeze((DynamicsProcessing) louder, db); else ((LoudnessEnhancer) louder).setTargetGain(Math.round(db * 100));
            louder.setEnabled(percent > 100);
            return true;
        } catch (RuntimeException e) { boost = 100; return false; }
    }

    private static AudioEffect effect(int session) {
        try {
            return new DynamicsProcessing(0, session, new DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, 4, true, 1, false, 0, true).build());
        } catch (RuntimeException e) { return new LoudnessEnhancer(session); }
    }

    private void squeeze(DynamicsProcessing d, float db) {
        float k = out != null && Where.bluetooth(out) ? 0 : db / 20;
        d.setPreEqBandAllChannelsTo(0, new DynamicsProcessing.EqBand(true, 180, -15 * k));
        d.setPreEqBandAllChannelsTo(1, new DynamicsProcessing.EqBand(true, 1200, 0));
        d.setPreEqBandAllChannelsTo(2, new DynamicsProcessing.EqBand(true, 5000, 3 * k));
        d.setPreEqBandAllChannelsTo(3, new DynamicsProcessing.EqBand(true, 20000, 0));
        // 3 to 1 above -1.5 - db/2: a sound at full scale comes out at -1 dB whatever the boost is
        d.setMbcBandAllChannelsTo(0, new DynamicsProcessing.MbcBand(true, 20000, 5, 120, 3, -1.5f - db / 2, 0, -90, 1, 0, 0));
        d.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10, -1, 0));
        d.setInputGainAllChannelsTo(db);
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
