package com.glickshulem.soundsender;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;

/** Takes the sound out of a video and writes it as .m4a: AAC is copied as it is, anything else is converted. */
final class SoundFile {
    private static final String AAC = MediaFormat.MIMETYPE_AUDIO_AAC;
    private static final long WAIT = 5000;
    private static final int AHEAD = 1 << 20; // sound waiting between the decoder and the encoder, in bytes

    interface Stop {
        boolean now();

        /** How far it is, in microseconds of sound. */
        void at(long us);
    }

    static final class NoSound extends IOException {}

    static void make(Context c, Uri video, File out, Stop stop) throws IOException {
        String mime = null;
        try (Source s = new Source(c, video)) {
            mime = s.format.getString(MediaFormat.KEY_MIME);
            if (AAC.equals(mime)) {
                copy(s, out, stop);
                return;
            }
        } catch (CancellationException | NoSound e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (!AAC.equals(mime)) throw e instanceof IOException ? (IOException) e : new IOException(e);
            // An unusual AAC that can't be copied: convert it instead.
        }
        try (Source s = new Source(c, video)) {
            convert(s, out, stop);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
    }

    private static final class Source implements AutoCloseable {
        final MediaExtractor ex = new MediaExtractor();
        MediaFormat format;

        Source(Context c, Uri video) throws IOException {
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
        public void close() {
            ex.release();
        }
    }

    private static void check(Stop stop) {
        if (stop.now()) throw new CancellationException();
    }

    private static void copy(Source s, File out, Stop stop) throws IOException {
        int size = 256 * 1024;
        if (s.format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) size = Math.max(size, s.format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
        ByteBuffer buf = ByteBuffer.allocateDirect(size);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaMuxer mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = mux.addTrack(s.format);
            mux.start();
            long first = -1;
            int n;
            while ((n = s.ex.readSampleData(buf, 0)) >= 0) {
                check(stop);
                long t = s.ex.getSampleTime();
                if (first < 0) first = t;
                stop.at(t);
                info.set(0, n, Math.max(0, t - first), MediaCodec.BUFFER_FLAG_KEY_FRAME);
                mux.writeSampleData(track, buf, info);
                s.ex.advance();
            }
            if (first < 0) throw new NoSound();
            mux.stop();
        } finally {
            mux.release();
        }
    }

    private static void convert(Source s, File out, Stop stop) throws IOException {
        MediaCodec dec = null, enc = null;
        MediaMuxer mux = null;
        try {
            dec = MediaCodec.createDecoderByType(s.format.getString(MediaFormat.KEY_MIME));
            dec.configure(s.format, null, null, 0);
            dec.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int inCh = 0, outCh = 0, rate = 0, enc16 = AudioFormat.ENCODING_PCM_16BIT, track = -1;
            long frames = 0, written = 0;
            boolean readAll = false, decoded = false, toldEnd = false, done = false;
            ArrayDeque<byte[]> pcm = new ArrayDeque<>();
            int at = 0, ahead = 0; // at = used bytes of the first piece, ahead = bytes waiting
            long wait = 0;
            // Both codecs work on their own. This only keeps the decoder and the encoder filled, and waits when neither moved.
            while (!done) {
                check(stop);
                boolean moved = false;
                while (!readAll) {
                    int i = dec.dequeueInputBuffer(0);
                    if (i < 0) break;
                    moved = true;
                    int n = s.ex.readSampleData(dec.getInputBuffer(i), 0);
                    if (n < 0) {
                        dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        readAll = true;
                    } else {
                        dec.queueInputBuffer(i, 0, n, s.ex.getSampleTime(), 0);
                        s.ex.advance();
                    }
                }
                while (!decoded && ahead < AHEAD) {
                    int o = dec.dequeueOutputBuffer(info, moved ? 0 : wait);
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    moved = true;
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat f = dec.getOutputFormat();
                        inCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        int r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (rate != 0 && r != rate) throw new IOException("the sound changes speed halfway");
                        rate = r;
                        enc16 = f.containsKey(MediaFormat.KEY_PCM_ENCODING) ? f.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                        if (enc == null) {
                            outCh = Math.min(2, inCh);
                            enc = encoder(rate, outCh);
                        }
                    } else if (o >= 0) {
                        if (info.size > 0) {
                            ByteBuffer d = dec.getOutputBuffer(o);
                            d.limit(info.offset + info.size);
                            d.position(info.offset);
                            d.order(ByteOrder.nativeOrder());
                            byte[] piece = Pcm.to16(d, enc16 == AudioFormat.ENCODING_PCM_FLOAT, inCh, outCh);
                            if (piece.length > 0) {
                                pcm.add(piece);
                                ahead += piece.length;
                            }
                        }
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) decoded = true;
                        dec.releaseOutputBuffer(o, false);
                    }
                }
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
            if (dec != null) dec.release();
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
