package com.glickshulem.shiur;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.LoudnessEnhancer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import org.json.JSONObject;

/** Plays the shiur audio. Runs as a media service, so it keeps playing with the screen off,
 *  shows lock-screen / notification controls, and saves the spot every few seconds. */
public class PlayerService extends Service {
    static final String PLAY = "play", TOGGLE = "toggle", BACK = "back", FWD = "fwd", SEEK = "seek", SPEED = "speed", STOP = "stop", PREP = "prep", RESUME = "resume";
    private static final String CH = "player";
    private static final int NOTE = 1;

    // Read by the bridge (same process).
    static volatile PlayerService live;
    static volatile String curId;

    private MediaPlayer mp;
    private LoudnessEnhancer boost;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    private WifiManager.WifiLock wifi;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String id, url, title, sub;
    private boolean prepared, wantPlay, lostTransient, noisyOn;
    private String error;

    private final Runnable saver = new Runnable() {
        @Override public void run() { savePos(); if (isPlaying()) h.postDelayed(this, 5000); }
    };
    // After a pause stay a real foreground service for a while: Android closes a background service after
    // about a minute, and then the headphone button has nobody to talk to.
    private static final long KEEP_MS = 10 * 60 * 1000;
    private final Runnable letGo = () -> { if (!isPlaying() && !wantPlay) stopForeground(STOP_FOREGROUND_DETACH); };
    private void letGoLater() { h.removeCallbacks(letGo); h.postDelayed(letGo, KEEP_MS); }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); } // headphones unplugged
    };
    private final AudioManager.OnAudioFocusChangeListener focusL = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS) { lostTransient = false; pause(); }
        else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (isPlaying()) { pause(); lostTransient = true; }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN && lostTransient) { lostTransient = false; resume(); }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        live = this;
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "שפילער", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        session = new MediaSession(this, "shiur");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onRewind() { skip(-15); }
            @Override public void onFastForward() { skip(15); }
            @Override public void onSkipToPrevious() { skip(-15); }
            @Override public void onSkipToNext() { skip(15); }
            @Override public void onSeekTo(long pos) { seek(pos); }
        });
        // If the service is gone, Android sends the headphone button here and MediaButton starts it again.
        ComponentName btn = new ComponentName(this, MediaButton.class);
        if (Build.VERSION.SDK_INT >= 31) session.setMediaButtonBroadcastReceiver(btn);
        else session.setMediaButtonReceiver(PendingIntent.getBroadcast(this, 20, new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(btn), PendingIntent.FLAG_UPDATE_CURRENT));
        session.setActive(true);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) { wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "shiur"); wifi.setReferenceCounted(false); }
    }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        goForeground(); // must happen right away when started as a foreground service
        String a = in == null ? null : in.getAction();
        if (PLAY.equals(a)) load(in.getStringExtra("id"), in.getStringExtra("url"), in.getStringExtra("title"), in.getStringExtra("sub"));
        else if (TOGGLE.equals(a)) { if (isPlaying()) pause(); else resumeLast(); }
        else if (RESUME.equals(a)) resumeLast();
        else if (BACK.equals(a)) skip(-15);
        else if (FWD.equals(a)) skip(15);
        else if (SEEK.equals(a)) seek(in.getLongExtra("ms", 0));
        else if (SPEED.equals(a)) applySpeed();
        else if (PREP.equals(a)) prep(in.getStringExtra("id"), in.getStringExtra("url"), in.getStringExtra("title"), in.getStringExtra("sub"), in.getLongExtra("ms", 0));
        else if (STOP.equals(a)) { pause(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
        if (id == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
        else if (!isPlaying() && !wantPlay) letGoLater();
        return START_NOT_STICKY;
    }

    // ---- Playback ----
    /** Resume; after a restart, load the shiur that was in the player (load() goes to its saved spot). */
    private void resumeLast() {
        if (id == null && Store.last(this, "Id") != null) load(Store.last(this, "Id"), Store.last(this, "Url"), Store.last(this, "Title"), Store.last(this, "Sub"));
        else resume();
    }

    private void load(String newId, String newUrl, String t, String s) {
        if (newId == null || newUrl == null) return;
        if (newId.equals(id) && mp != null) { resume(); return; }
        savePos();
        release();
        id = newId; url = newUrl; title = t; sub = s; curId = id; error = null; prepared = false; wantPlay = true;
        Store.setLast(this, id, url, title, sub);
        mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        mp.setOnPreparedListener(p -> {
            prepared = true;
            applyLoud();
            Loud.audio(getApplicationContext(), id, url);
            long at = Store.pos(this, id);
            if (at > 0 && at < p.getDuration() - 5000) p.seekTo((int) at);
            if (wantPlay) resume(); else update();
        });
        mp.setOnCompletionListener(p -> {
            Store.setDone(this, id, true); Store.clearLast(this);
            wantPlay = false; release(); update();
            stopForeground(STOP_FOREGROUND_DETACH);
        });
        mp.setOnErrorListener((p, what, extra) -> {
            error = "מ׳קען נישט שפילן דעם שיעור. קוקט אויף די אינטערנעט.";
            wantPlay = false; release(); update(); return true;
        });
        try { mp.setDataSource(url); mp.prepareAsync(); }
        catch (Exception e) { error = "מ׳קען נישט עפענען דעם שיעור."; release(); }
        update();
    }

    /** While the video plays: have the audio loaded and waiting (paused) at the video's spot, so the screen-off switch is quick. */
    private void prep(String newId, String newUrl, String t, String s, long ms) {
        if (newId == null || newUrl == null) return;
        if (newId.equals(id) && mp != null) { if (!isPlaying() && prepared) seek(ms); return; }
        Store.savePos(this, newId, ms, 0);
        load(newId, newUrl, t, s);
        wantPlay = false;
    }

    private boolean isPlaying() { try { return mp != null && prepared && mp.isPlaying(); } catch (Exception e) { return false; } }

    private void resume() {
        if (mp == null) { if (id != null && url != null) { String i = id; id = null; load(i, url, title, sub); } return; }
        wantPlay = true;
        if (!prepared) { update(); return; }
        if (!getFocus()) return;
        mp.start();
        applySpeed();
        if (wifi != null) wifi.acquire();
        if (!noisyOn) { registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)); noisyOn = true; }
        h.removeCallbacks(saver); h.postDelayed(saver, 5000);
        h.removeCallbacks(letGo);
        try { goForeground(); } catch (IllegalStateException ignored) {} // Android 12+ may refuse from the background; the sound still plays
        update();
    }

    private void pause() {
        wantPlay = false;
        if (isPlaying()) mp.pause();
        savePos();
        if (wifi != null && wifi.isHeld()) wifi.release();
        if (noisyOn) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} noisyOn = false; }
        update();
        letGoLater();
    }

    private void skip(int sec) { if (mp != null && prepared) { seek(Math.max(0, mp.getCurrentPosition() + sec * 1000L)); } }

    private void seek(long ms) {
        if (mp == null || !prepared) return;
        mp.seekTo((int) Math.min(ms, Math.max(0, mp.getDuration() - 1000)));
        savePos(); update();
    }

    private void applySpeed() {
        if (mp == null || !prepared || !mp.isPlaying()) return; // setting the speed while paused would start playing
        try { PlaybackParams pp = mp.getPlaybackParams(); pp.setSpeed(Store.speed(this)); mp.setPlaybackParams(pp); } catch (Exception ignored) {}
        update();
    }

    void loudChanged() { h.post(this::applyLoud); }

    /** Audio as loud as the video, with Android's loudness effect (it holds back the peaks). */
    private void applyLoud() {
        if (mp == null || !prepared || id == null) return;
        float g = Loud.gain(this, id);
        try {
            if (boost == null && g > 0) boost = new LoudnessEnhancer(mp.getAudioSessionId());
            if (boost != null) { boost.setTargetGain(Math.round(g * 100)); boost.setEnabled(g > 0); }
        } catch (RuntimeException ignored) {} // this phone has no such effect
    }

    private boolean getFocus() {
        if (focus == null) focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener(focusL).build();
        return am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void savePos() {
        if (mp == null || !prepared || id == null) return;
        try { Store.savePos(this, id, mp.getCurrentPosition(), mp.getDuration()); } catch (Exception ignored) {}
    }

    private void release() {
        h.removeCallbacks(saver);
        if (boost != null) { try { boost.release(); } catch (Exception ignored) {} boost = null; }
        if (mp != null) { try { mp.release(); } catch (Exception ignored) {} }
        mp = null; prepared = false;
        if (wifi != null && wifi.isHeld()) wifi.release();
        if (noisyOn) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} noisyOn = false; }
    }

    /** What the screen shows, as JSON. */
    String state() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id == null ? JSONObject.NULL : id);
            boolean ok = mp != null && prepared;
            o.put("pos", ok ? mp.getCurrentPosition() : (id == null ? 0 : Store.pos(this, id)));
            o.put("dur", ok ? mp.getDuration() : 0);
            o.put("playing", isPlaying());
            o.put("loading", mp != null && !prepared && wantPlay);
            o.put("speed", Store.speed(this));
            if (error != null) o.put("error", error);
        } catch (Exception ignored) {}
        return o.toString();
    }

    // ---- Notification + lock screen ----
    private void update() {
        boolean playing = isPlaying();
        long pos = 0, dur = 0;
        if (mp != null && prepared) { pos = mp.getCurrentPosition(); dur = mp.getDuration(); }
        session.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title == null ? "חק לרבי יואל" : title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, sub == null ? "" : sub)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, dur).build());
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(playing ? PlaybackState.STATE_PLAYING : (mp != null && !prepared && wantPlay ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED),
                pos, playing ? Store.speed(this) : 0f).build());
        if (id != null) getSystemService(NotificationManager.class).notify(NOTE, note(playing));
    }

    private void goForeground() {
        Notification n = note(isPlaying());
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NOTE, n);
    }

    private PendingIntent act(String a, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(a);
        return PendingIntent.getForegroundService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification note(boolean playing) {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH)
            .setSmallIcon(playing ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
            .setContentTitle(title == null ? "חק לרבי יואל" : title)
            .setContentText(sub == null ? "" : sub)
            .setContentIntent(openPi)
            .setDeleteIntent(act(STOP, 9))
            .setOngoing(playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_rew), "צוריק 15", act(BACK, 1)).build())
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing ? "Pause" : "Play", act(TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_ff), "פאראויס 15", act(FWD, 3)).build())
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
            .build();
    }

    @Override public void onTaskRemoved(Intent root) {
        // Swiping the app away keeps playing if it is playing; otherwise tidy up.
        if (!isPlaying()) { savePos(); stopSelf(); }
    }

    @Override public void onDestroy() {
        h.removeCallbacks(letGo);
        savePos();
        release();
        if (focus != null) am.abandonAudioFocusRequest(focus);
        session.release();
        getSystemService(NotificationManager.class).cancel(NOTE);
        live = null; curId = null;
        super.onDestroy();
    }
}
