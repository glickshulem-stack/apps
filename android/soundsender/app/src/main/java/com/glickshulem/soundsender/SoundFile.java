package com.glickshulem.soundsender;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;

/** Takes the sound out of a video and writes it as .m4a: small AAC is copied as it is, anything else is converted. */
public final class SoundFile {
    private static final String AAC = MediaFormat.MIMETYPE_AUDIO_AAC;
    private static final long WAIT = 5000;
    private static final int AHEAD = 1 << 20; // sound waiting between the decoder and the encoder, in bytes

    interface Stop {
        boolean now();

        /** How far it is, in microseconds of sound. */
        void at(long us);
    }

    static final class NoSound extends IOException {}

    /** The video has sound, but of a kind nothing here can read. */
    static final class Unknown extends IOException {
        final String kind;

        Unknown(String kind, Throwable why) {
            super(why);
            this.kind = kind;
        }
    }

    private static final int BIG = 160_000; // bits a second; above this the sound is made smaller, so it goes to the watch faster

    /** First with what Android has itself (the tablet's own Dolby decoder is there), then with FFmpeg, which knows more kinds. */
    static void make(Context c, Uri video, File out, Stop stop) throws IOException {
        IOException first;
        try {
            simple(c, video, out, stop);
            return;
        } catch (CancellationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            first = e instanceof IOException ? (IOException) e : new IOException(e);
            Log.w("SoundSender", "Android can't read this sound, trying FFmpeg", e);
        }
        String kind = "";
        try (Feed s = new WideFeed(c, video)) {
            kind = s.format().getString(MediaFormat.KEY_MIME);
            convert(s, out, stop);
        } catch (CancellationException e) {
            throw e;
        } catch (NoSound e) {
            throw first instanceof NoSound || kind.isEmpty() && !(first instanceof Unknown) ? e : first;
        } catch (IOException | RuntimeException | LinkageError e) {
            if (kind.isEmpty() && first instanceof Unknown) throw first;
            throw new Unknown(kind, e);
        }
    }

    private static void simple(Context c, Uri video, File out, Stop stop) throws IOException {
        String mime;
        try (Feed s = new AndroidFeed(c, video)) {
            mime = s.format().getString(MediaFormat.KEY_MIME);
            if (AAC.equals(mime) && number(s.format(), MediaFormat.KEY_BIT_RATE) <= BIG && number(s.format(), MediaFormat.KEY_CHANNEL_COUNT) <= 2) {
                try {
                    if (copy(s, out, stop) <= BIG) return;
                } catch (CancellationException | NoSound e) {
                    throw e;
                } catch (IOException | RuntimeException e) {
                    Log.w("SoundSender", "can't copy this AAC, converting it", e);
                }
            }
        }
        try (Feed s = new AndroidFeed(c, video)) {
            convert(s, out, stop);
        } catch (CancellationException | NoSound e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new Unknown(mime, e);
        }
    }

    private static int number(MediaFormat f, String key) {
        return f.containsKey(key) ? f.getInteger(key) : 0;
    }

    /** The packets of a video's sound, one after the other. */
    public interface Feed extends AutoCloseable {
        MediaFormat format();

        int read(ByteBuffer b);

        long time();

        void next();

        @Override
        void close();
    }

    private static final class AndroidFeed implements Feed {
        private final MediaExtractor ex = new MediaExtractor();
        private MediaFormat format;

        AndroidFeed(Context c, Uri video) throws IOException {
            try {
                ex.setDataSource(c, video, null);
                for (int i = 0; i < ex.getTrackCount() && format == null; i++) {
                    MediaFormat f = ex.getTrackFormat(i);
                    String m = f.getString(MediaFormat.KEY_MIME);
                    if (m != null && m.startsWith("audio/")) {
                        format = f;
                        ex.selectTrack(i);
                    }
                }
                if (format == null) throw new NoSound();
            } catch (IOException | RuntimeException e) {
                ex.release();
                throw e;
            }
        }

        @Override
        public MediaFormat format() {
            return format;
        }

        @Override
        public int read(ByteBuffer b) {
            return ex.readSampleData(b, 0);
        }

        @Override
        public long time() {
            return ex.getSampleTime();
        }

        @Override
        public void next() {
            ex.advance();
        }

        @Override
        public void close() {
            ex.release();
        }
    }

    /** Turns packets into plain sound. */
    public interface Decoder {
        /** Hands over the next packet, or the end. False = no room right now. */
        boolean give(Feed s) throws IOException;

        /** The next piece of plain sound, or null when there is none yet. */
        ByteBuffer take(long waitUs) throws IOException;

        /** Done with the piece from take(). */
        void release();

        boolean given();

        boolean over();

        int channels();

        int rate();

        boolean floats();

        void close();
    }

    private static final class AndroidDecoder implements Decoder {
        private final MediaCodec dec;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private boolean given, over, floats;
        private int channels, rate, held = -1;

        AndroidDecoder(MediaFormat f) throws IOException {
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            try {
                dec.configure(f, null, null, 0);
                dec.start();
            } catch (RuntimeException e) {
                dec.release();
                throw e;
            }
        }

        @Override
        public boolean give(Feed s) {
            int i = dec.dequeueInputBuffer(0);
            if (i < 0) return false;
            int n = s.read(dec.getInputBuffer(i));
            if (n < 0) {
                dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                given = true;
            } else {
                dec.queueInputBuffer(i, 0, n, s.time(), 0);
                s.next();
            }
            return true;
        }

        @Override
        public ByteBuffer take(long wait) {
            while (!over) {
                int o = dec.dequeueOutputBuffer(info, wait);
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) return null;
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = dec.getOutputFormat();
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    floats = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                } else if (o >= 0) {
                    over = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    held = o;
                    if (info.size > 0) {
                        ByteBuffer d = dec.getOutputBuffer(o);
                        d.limit(info.offset + info.size);
                        d.position(info.offset);
                        return d;
                    }
                    release();
                }
            }
            return null;
        }

        @Override
        public void release() {
            dec.releaseOutputBuffer(held, false);
        }

        @Override
        public boolean given() {
            return given;
        }

        @Override
        public boolean over() {
            return over;
        }

        @Override
        public int channels() {
            return channels;
        }

        @Override
        public int rate() {
            return rate;
        }

        @Override
        public boolean floats() {
            return floats;
        }

        @Override
        public void close() {
            dec.release();
        }
    }

    private static void check(Stop stop) {
        if (stop.now()) throw new CancellationException();
    }

    /** Gives back how many bits a second it was. */
    private static long copy(Feed s, File out, Stop stop) throws IOException {
        int size = 256 * 1024;
        size = Math.max(size, number(s.format(), MediaFormat.KEY_MAX_INPUT_SIZE));
        ByteBuffer buf = ByteBuffer.allocateDirect(size);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaMuxer mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = mux.addTrack(s.format());
            mux.start();
            long first = -1, last = 0, bytes = 0;
            boolean known = false;
            int n;
            while ((n = s.read(buf)) >= 0) {
                check(stop);
                long t = s.time();
                if (first < 0) first = t;
                last = t;
                bytes += n;
                if (!known && last - first > 30_000_000) {
                    known = true;
                    if (bytes * 8_000_000 / (last - first) > BIG) return BIG + 1; // too big to copy, so no need to go on
                }
                stop.at(t);
                info.set(0, n, Math.max(0, t - first), MediaCodec.BUFFER_FLAG_KEY_FRAME);
                mux.writeSampleData(track, buf, info);
                s.next();
            }
            if (first < 0) throw new NoSound();
            mux.stop();
            return last - first < 10_000_000 ? 0 : bytes * 8_000_000 / (last - first);
        } finally {
            mux.release();
        }
    }

    private static void convert(Feed s, File out, Stop stop) throws IOException {
        Decoder dec = null;
        MediaCodec enc = null;
        MediaMuxer mux = null;
        try {
            dec = s instanceof WideFeed ? ((WideFeed) s).decoder() : new AndroidDecoder(s.format());
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int outCh = 0, rate = 0, track = -1;
            long frames = 0, written = 0;
            boolean toldEnd = false, done = false;
            ArrayDeque<byte[]> pcm = new ArrayDeque<>();
            int at = 0, ahead = 0; // at = used bytes of the first piece, ahead = bytes waiting
            long wait = 0;
            // Both codecs work on their own. This only keeps the decoder and the encoder filled, and waits when neither moved.
            while (!done) {
                check(stop);
                boolean moved = false;
                while (!dec.given() && dec.give(s)) moved = true;
                while (!dec.over() && ahead < AHEAD) {
                    ByteBuffer d = dec.take(moved ? 0 : wait);
                    if (d == null) break;
                    moved = true;
                    if (rate != 0 && dec.rate() != rate) throw new IOException("the sound changes speed halfway");
                    rate = dec.rate();
                    if (enc == null) {
                        outCh = Math.min(2, dec.channels());
                        enc = encoder(rate, outCh);
                    }
                    d.order(ByteOrder.nativeOrder());
                    byte[] piece = Pcm.to16(d, dec.floats(), dec.channels(), outCh);
                    if (piece.length > 0) {
                        pcm.add(piece);
                        ahead += piece.length;
                    }
                    dec.release();
                }
                boolean decoded = dec.over();
                if (enc == null) {
                    if (decoded) throw new NoSound();
                    wait = moved ? 0 : WAIT;
                    continue;
                }
                while (ahead > 0 || decoded && !toldEnd) {
                    int i = enc.dequeueInputBuffer(0);
                    if (i < 0) break;
                    moved = true;
                    long t = frames * 1000000L / rate;
                    stop.at(t);
                    if (ahead == 0) {
                        enc.queueInputBuffer(i, 0, 0, t, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        toldEnd = true;
                        break;
                    }
                    ByteBuffer b = enc.getInputBuffer(i);
                    int frame = 2 * outCh, room = b.remaining() / frame * frame, put = 0;
                    while (put < room && ahead > 0) {
                        byte[] piece = pcm.peek();
                        int n = Math.min(room - put, piece.length - at);
                        b.put(piece, at, n);
                        put += n;
                        at += n;
                        ahead -= n;
                        if (at == piece.length) {
                            pcm.remove();
                            at = 0;
                        }
                    }
                    enc.queueInputBuffer(i, 0, put, t, 0);
                    frames += put / frame;
                }
                int o;
                while ((o = enc.dequeueOutputBuffer(info, moved ? 0 : wait)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    moved = true;
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = mux.addTrack(enc.getOutputFormat());
                        mux.start();
                    } else if (o >= 0) {
                        if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            // One AAC-LC packet is always 1024 samples, so the times are counted here and never go back.
                            info.presentationTimeUs = written++ * 1024L * 1000000L / rate;
                            info.flags = MediaCodec.BUFFER_FLAG_KEY_FRAME | info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM;
                            mux.writeSampleData(track, enc.getOutputBuffer(o), info);
                        }
                        boolean last = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        enc.releaseOutputBuffer(o, false);
                        if (last) {
                            done = true;
                            break;
                        }
                    }
                }
                wait = moved ? 0 : WAIT;
            }
            if (frames == 0) throw new NoSound();
            mux.stop();
        } finally {
            if (dec != null) dec.close();
            if (enc != null) enc.release();
            if (mux != null) mux.release();
        }
    }

    private static MediaCodec encoder(int rate, int channels) throws IOException {
        MediaFormat f = MediaFormat.createAudioFormat(AAC, rate, channels);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64000 : 96000);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec e = MediaCodec.createEncoderByType(AAC);
        try {
            e.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            e.start();
            return e;
        } catch (RuntimeException x) {
            e.release();
            throw x;
        }
    }

    private SoundFile() {}
}
