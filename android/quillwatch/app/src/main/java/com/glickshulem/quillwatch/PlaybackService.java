package com.glickshulem.quillwatch;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Plays a book. Runs only while something is playing or the app is open; it stops itself when
 * playback is paused and the app is closed, so nothing runs in the background then.
 */
public class PlaybackService extends MediaSessionService {
    static PlaybackService inst;
    private static SimpleCache cache;

    ExoPlayer player;
    private MediaSession session;
    private final Handler main = new Handler(Looper.getMainLooper());
    Library.Book book;

    // sleep timer: 0 = off, -1 = end of chapter, otherwise the time (elapsedRealtime) to stop at
    long sleepAt;
    static final int SLEEP_CHAPTER = -1;

    /** Listened chapters are kept on the watch (up to 400 MB, oldest dropped first) so they never download twice. */
    static synchronized SimpleCache cache(android.content.Context c) {
        if (cache == null) cache = new SimpleCache(new File(c.getCacheDir(), "audio"),
                new LeastRecentlyUsedCacheEvictor(400L * 1024 * 1024), new StandaloneDatabaseProvider(c));
        return cache;
    }

    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        CacheDataSource.Factory data = new CacheDataSource.Factory()
                .setCache(cache(this))
                // the same file keeps the same cache entry even when the website key in the address changes
                .setCacheKeyFactory(spec -> spec.key != null ? spec.key : spec.uri.getPath())
                .setUpstreamDataSourceFactory(new DefaultHttpDataSource.Factory().setUserAgent("QuillsongWatch"))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        // small read-ahead: about 2 minutes, so the radio can sleep between short bursts
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(60_000, 120_000, 2_500, 5_000).build();
        player = new ExoPlayer.Builder(this)
                // saved books play from files on the watch (file://), the rest streams through the cache
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new androidx.media3.datasource.DefaultDataSource.Factory(this, data)))
                .setLoadControl(load)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(15_000)
                .setSeekForwardIncrementMs(15_000)
                .build();
        // let the watch's sound chip play while the main processor sleeps (screen off), when it can
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setAudioOffloadPreferences(new TrackSelectionParameters.AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED).build())
                .build());
        player.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean playing) {
                savePlace();
                main.removeCallbacks(saver);
                main.removeCallbacks(idleStop);
                if (playing) main.postDelayed(saver, 30_000);
                else if (!MainActivity.visible) main.postDelayed(idleStop, 10 * 60_000);   // paused from earbuds/notification
            }
            @Override public void onMediaItemTransition(MediaItem item, int reason) { savePlace(); }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && book != null) {
                    Library.save(PlaybackService.this, book.id, book.chapters.get(0).index, 0, true);
                    sleepAt = 0;
                }
            }
            @Override public void onPlayWhenReadyChanged(boolean pwr, int reason) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepAt == SLEEP_CHAPTER) {
                    // sleep timer "end of chapter": stopped at the chapter's end; move to the next chapter, paused
                    player.setPauseAtEndOfMediaItems(false);
                    sleepAt = 0;
                    if (player.hasNextMediaItem()) player.seekToNextMediaItem();
                    savePlace();
                }
            }
            @Override public void onPlayerError(PlaybackException e) { retry(); }
        });
        session = new MediaSession.Builder(this, player).build();
        // media volume turned all the way down = pause (not keep reading silently)
        android.content.IntentFilter vf = new android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(volume, vf, android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(volume, vf);
    }

    private final Runnable saver = new Runnable() {
        @Override public void run() { savePlace(); if (player.isPlaying()) main.postDelayed(this, 30_000); }
    };

    /** Paused for 10 minutes with the app closed: stop the service so nothing stays in memory. */
    private final Runnable idleStop = () -> { if (!player.getPlayWhenReady() && !MainActivity.visible) stopSelf(); };

    void savePlace() {
        if (book == null || player.getMediaItemCount() == 0) return;
        int i = player.getCurrentMediaItemIndex();
        if (i < 0 || i >= book.chapters.size()) return;
        Library.save(this, book.id, book.chapters.get(i).index, Math.max(0, player.getCurrentPosition()), false);
    }

    /** Opens a book at the saved place (or at chapter `startAt`, from its beginning). */
    void open(Library.Book b, String key, int startAt, boolean play) {
        if (book != null && book.id.equals(b.id) && startAt < 0 && player.getMediaItemCount() > 0) {
            if (play) player.play();
            return;
        }
        savePlace();
        if (returnBook != null && !returnBook.equals(b.id)) returnAt = null;
        book = b;
        int ch = startAt >= 0 ? startAt : Library.savedChapter(this, b.id);
        long pos = startAt >= 0 ? 0 : Library.savedPos(this, b.id);
        if (startAt < 0 && Library.finished(this, b.id)) { ch = -1; pos = 0; }
        int at = 0;
        for (int i = 0; i < b.chapters.size(); i++) if (b.chapters.get(i).index == ch) at = i;
        if (ch >= 0 && at == 0 && b.chapters.get(0).index != ch) {   // that chapter is gone: closest earlier one
            for (int i = 0; i < b.chapters.size(); i++) if (b.chapters.get(i).index <= ch) at = i;
            pos = 0;
        }
        player.setMediaItems(items(b, key), at, pos);
        player.setPlaybackSpeed(speed(this));
        player.prepare();
        player.setPlayWhenReady(play);
        Library.save(this, b.id, b.chapters.get(at).index, pos, false);
    }

    private List<MediaItem> items(Library.Book b, String key) {
        List<MediaItem> l = new ArrayList<>();
        for (Library.Chapter c : b.chapters) {
            java.io.File local = Downloads.file(this, b.id, c.audio);
            l.add(new MediaItem.Builder().setUri(local.exists() ? Uri.fromFile(local) : Uri.parse(Net.fileUrl(key, b.id, c.audio))).setCustomCacheKey(b.id + "/" + c.audio)
                    .setMediaId(b.id + "/" + c.index)
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(c.title).setArtist(b.title)
                            .setAlbumTitle(b.title).build())
                    .build());
        }
        return l;
    }

    // "Back to where I was": the spot before jumping to another chapter from the chapter list
    long[] returnAt;   // {playlist index, ms}
    String returnBook;
    void rememberSpot() {
        if (book == null) return;
        returnAt = new long[]{player.getCurrentMediaItemIndex(), player.getCurrentPosition()};
        returnBook = book.id;
    }
    void goBackToSpot() {
        if (returnAt == null || book == null || !book.id.equals(returnBook)) { returnAt = null; return; }
        player.seekTo((int) returnAt[0], returnAt[1]);
        player.play();
        returnAt = null;
    }

    static float speed(android.content.Context c) { return Net.prefs(c).getFloat("speed", 1f); }
    static int skipMs(android.content.Context c) { return Net.prefs(c).getInt("skip", 15) * 1000; }

    void skip(int dir) {
        long to = player.getCurrentPosition() + dir * (long) skipMs(this);
        long d = player.getDuration();
        if (to < 0) to = 0;
        if (d > 0 && to > d - 500) to = d - 500;
        player.seekTo(to);
    }

    /** Another voice of the same book: same chapter, about the same spot (voices read at different speeds). */
    void switchVoice(String key) {
        if (book == null) return;
        int i = player.getCurrentMediaItemIndex();
        long pos = player.getCurrentPosition(), dur = player.getDuration();
        int chIndex = i >= 0 && i < book.chapters.size() ? book.chapters.get(i).index : 0;
        boolean play = player.getPlayWhenReady();
        Library.applyVoice(this, book);
        int at = 0;
        for (int j = 0; j < book.chapters.size(); j++) if (book.chapters.get(j).index <= chIndex) at = j;
        Library.Chapter c = book.chapters.get(at);
        long newPos = c.index == chIndex && dur > 0 ? (long) (pos / (double) dur * c.duration * 1000) : 0;
        player.setMediaItems(items(book, key), at, newPos);
        player.prepare();
        player.setPlayWhenReady(play);
    }

    static long cacheBytes(android.content.Context c) { return cache(c).getCacheSpace(); }
    static void clearCache(android.content.Context c) {
        SimpleCache sc = cache(c);
        for (String k : new java.util.ArrayList<>(sc.getKeys())) sc.removeResource(k);
    }

    private int retries;
    /** Network hiccup or an old website key: get a fresh key and carry on from the same spot (twice at most). */
    private void retry() {
        if (book == null || retries >= 2) { retries = 0; return; }
        retries++;
        final Library.Book b = book;
        final int i = player.getCurrentMediaItemIndex();
        final long pos = player.getCurrentPosition();
        new Thread(() -> {
            String k = null;
            try { k = Net.key(this, true); } catch (Exception ignored) {}
            final String key = k;
            main.postDelayed(() -> {
                if (key == null || book != b) return;
                player.setMediaItems(items(b, key), i, pos);
                player.prepare();
                player.play();
                main.postDelayed(() -> retries = 0, 60_000);
            }, 2000);
        }).start();
    }

    // ---- sleep timer ----
    private final Runnable sleeper = () -> { if (player != null) player.pause(); sleepAt = 0; };

    void setSleep(int minutes) {
        main.removeCallbacks(sleeper);
        player.setPauseAtEndOfMediaItems(false);
        sleepAt = 0;
        if (minutes > 0) {
            sleepAt = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L;
            main.postDelayed(sleeper, minutes * 60_000L);
        } else if (minutes == SLEEP_CHAPTER) {
            sleepAt = SLEEP_CHAPTER;
            player.setPauseAtEndOfMediaItems(true);
        }
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo info) { return session; }

    /** The app was swiped away: if nothing is playing, stop completely. */
    @Override public void onTaskRemoved(android.content.Intent intent) {
        if (!player.getPlayWhenReady() || player.getMediaItemCount() == 0) stopSelf();
    }

    /** Called when the app screen closes: paused means nothing should keep running. */
    void appClosed() {
        if (!player.getPlayWhenReady()) stopSelf();
    }

    private final android.content.BroadcastReceiver volume = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (player != null && player.getPlayWhenReady() && am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0) player.pause();
        }
    };

    @Override public void onDestroy() {
        try { unregisterReceiver(volume); } catch (Exception ignored) {}
        savePlace();
        main.removeCallbacksAndMessages(null);
        session.release();
        player.release();
        inst = null;
        super.onDestroy();
    }
}
