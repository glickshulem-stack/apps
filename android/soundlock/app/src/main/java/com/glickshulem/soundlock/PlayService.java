package com.glickshulem.soundlock;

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
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.KeyEvent;

/** Keeps the sound going while the screen is off. Its notification never shows the name of the sound. */
public class PlayService extends Service {
    private static PlayService one;
    private MediaSession session;
    // Earbuds taken out or disconnected: pause instead of playing aloud.
    private final BroadcastReceiver noisy = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { Player.get(c).pause(); } };

    /** Stays ready for the button of the earbuds for a while: Android freezes an app without a running service, and then the button does nothing. */
    private static final long READY_MS = 30 * 60_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable rest = () -> stopForeground(STOP_FOREGROUND_REMOVE);

    static void paused() { if (one != null) { one.state(false); one.show(false); } }

    @Override public void onCreate() {
        super.onCreate();
        one = this;
        Player p = Player.get(this);
        session = new MediaSession(this, "Sound Lock");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { p.button(); }
            @Override public void onPause() { p.pause(); }
            @Override public void onFastForward() { p.skip(10_000); }
            @Override public void onRewind() { p.skip(-10_000); }
            @Override public void onSkipToNext() { p.skip(10_000); }
            @Override public void onSkipToPrevious() { p.skip(-10_000); }
        });
        session.setSessionActivity(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        // Later the button starts this service again (Buds).
        if (Build.VERSION.SDK_INT >= 31) session.setMediaButtonBroadcastReceiver(new ComponentName(this, Buds.class));
        else session.setMediaButtonReceiver(PendingIntent.getBroadcast(this, 1, new Intent(Intent.ACTION_MEDIA_BUTTON).setClass(this, Buds.class), PendingIntent.FLAG_MUTABLE));
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("play", "Playing", NotificationManager.IMPORTANCE_LOW));
    }

    private void state(boolean on) {
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, on ? 1 : 0).build());
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        show(Player.get(this).playing());
        state(Player.get(this).playing());
        KeyEvent k = i == null ? null : i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (k != null) session.getController().dispatchMediaButtonEvent(k);
        return START_NOT_STICKY;
    }

    private void show(boolean on) {
        main.removeCallbacks(rest);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "play").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Sound Lock").setContentText(on ? "Playing" : "Paused").setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentIntent(open).setOngoing(true).setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        if (!on) main.postDelayed(rest, READY_MS);
    }

    @Override public void onDestroy() {
        one = null;
        main.removeCallbacks(rest);
        Player.get(this).stop();
        unregisterReceiver(noisy);
        session.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
