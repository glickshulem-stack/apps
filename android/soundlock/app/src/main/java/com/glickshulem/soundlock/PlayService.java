package com.glickshulem.soundlock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;

/** Keeps the sound going while the screen is off. Its notification never shows the name of the sound. */
public class PlayService extends Service {
    private static PlayService one;
    private MediaSession session;
    // Earbuds taken out or disconnected: pause instead of playing aloud.
    private final BroadcastReceiver noisy = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { Player.get(c).pause(); } };

    static void paused() { if (one != null) { one.state(false); one.stopForeground(STOP_FOREGROUND_REMOVE); } }

    @Override public void onCreate() {
        super.onCreate();
        one = this;
        Player p = Player.get(this);
        session = new MediaSession(this, "Sound Lock");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { p.resume(); }
            @Override public void onPause() { p.pause(); }
            @Override public void onFastForward() { p.skip(10_000); }
            @Override public void onRewind() { p.skip(-10_000); }
            @Override public void onSkipToNext() { p.skip(10_000); }
            @Override public void onSkipToPrevious() { p.skip(-10_000); }
        });
        session.setSessionActivity(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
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
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "play").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Sound Lock").setContentText("Playing")
            .setContentIntent(open).setOngoing(true).setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        boolean on = Player.get(this).playing();
        state(on);
        if (!on) stopForeground(STOP_FOREGROUND_REMOVE);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        one = null;
        Player.get(this).stop();
        unregisterReceiver(noisy);
        session.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
