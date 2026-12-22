package com.glickshulem.shiur;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Makes the audio as loud as the video (Su 2026-12-22). Measures each shiur once and remembers it. */
final class Loud {
    private static final float NONE = 999f;
    private static final HashSet<String> busy = new HashSet<>();
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("loud", Context.MODE_PRIVATE); }
    private static synchronized boolean take(String k) { return busy.add(k); }
    private static synchronized void free(String k) { busy.remove(k); }

    /** How many dB to raise this shiur's audio (the louder one sets the level, so never lower: Su); 0 while it is not measured yet. */
    static float gain(Context c, String id) {
        float au = p(c).getFloat("a:" + id, NONE); if (au == NONE) return 0;
        // No number for this video: use the last video's, they are all recorded the same way. -16 before any is known.
        float vi = p(c).getFloat("v:" + id, p(c).getFloat("vLast", -16f));
        return Math.max(0f, Math.min(12f, vi - au));
    }

    /** YouTube's own loudness number. YouTube turns loud videos down to -14 and leaves quiet ones as they are. */
    static void video(Context c, String id, String yt) {
        if (p(c).contains("v:" + id) || !take("v:" + id)) return;
        new Thread(() -> {
            try {
                String html = Bridge.get("https://www.youtube.com/watch?hl=en&gl=US&v=" + yt, Bridge.DESKTOP);
                Matcher m = Pattern.compile("\"loudnessDb\":\\s*(-?[0-9.]+)").matcher(html);
                if (m.find()) {
                    float v = -14f + Math.min(0f, Float.parseFloat(m.group(1)));
                    p(c).edit().putFloat("v:" + id, v).putFloat("vLast", v).apply();
                    tell();
                }
            } catch (Exception ignored) {}
            free("v:" + id);
        }).start();
    }

    /** Listens (silently) to four short pieces of the audio. */
    static void audio(Context c, String id, String url) {
        if (p(c).contains("a:" + id) || !take("a:" + id)) return;
        new Thread(() -> {
            try { double l = measure(url); if (!Double.isNaN(l)) { p(c).edit().putFloat("a:" + id, (float) l).apply(); tell(); } }
            catch (Exception ignored) {}
            free("a:" + id);
        }).start();
    }

    private static void tell() { PlayerService s = PlayerService.live; if (s != null) s.loudChanged(); }

    private static double measure(String url) throws Exception {
        MediaExtractor ex = new MediaExtractor(); MediaCodec co = null;
        try {
            ex.setDataSource(url);
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount() && f == null; i++) {
                MediaFormat t = ex.getTrackFormat(i);
                if (t.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { f = t; ex.selectTrack(i); }
            }
            if (f == null) return Double.NaN;
            long dur = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            co = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            co.configure(f, null, null, 0); co.start();
            Meter meter = null;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long stop = System.currentTimeMillis() + 60000;
            for (int part = 1; part <= 4; part++) {
                if (dur > 0) { ex.seekTo(dur * part / 5, MediaExtractor.SEEK_TO_CLOSEST_SYNC); co.flush(); }
                long left = 8L * rate; boolean end = false;
                while (left > 0 && System.currentTimeMillis() < stop) {
                    int in = end ? -1 : co.dequeueInputBuffer(5000);
                    if (in >= 0) {
                        int n = ex.readSampleData(co.getInputBuffer(in), 0);
                        if (n < 0) { co.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = true; }
                        else { co.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                    int out = co.dequeueOutputBuffer(info, 5000);
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        int r = co.getOutputFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE), k = co.getOutputFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (r != rate || k != ch) { rate = r; ch = k; meter = null; }
                    } else if (out >= 0) {
                        if (meter == null) meter = new Meter(rate, ch);
                        ByteBuffer bb = co.getOutputBuffer(out); bb.position(info.offset); bb.limit(info.offset + info.size);
                        ShortBuffer sb = bb.order(ByteOrder.nativeOrder()).asShortBuffer();
                        float[] v = new float[ch];
                        while (sb.remaining() >= ch) { for (int k = 0; k < ch; k++) v[k] = sb.get() / 32768f; meter.add(v, 0); left--; }
                        co.releaseOutputBuffer(out, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    }
                }
                if (dur <= 0 || end) break;
            }
            return meter == null ? Double.NaN : meter.lufs();
        } finally {
            if (co != null) { try { co.release(); } catch (Exception ignored) {} }
            ex.release();
        }
    }
}
