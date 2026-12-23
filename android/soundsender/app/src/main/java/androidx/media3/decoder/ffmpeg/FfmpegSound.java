package androidx.media3.decoder.ffmpeg;

import android.media.MediaFormat;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoderOutputBuffer;
import com.glickshulem.soundsender.SoundFile;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** FFmpeg as a decoder for SoundFile. It lives in this package because FfmpegAudioDecoder can't be seen from outside. */
@OptIn(markerClass = UnstableApi.class)
public final class FfmpegSound implements SoundFile.Decoder {
    private static final int PACKET = 256 * 1024, BUFFERS = 16;
    private final FfmpegAudioDecoder dec;
    private final ByteBuffer packet = ByteBuffer.allocateDirect(PACKET);
    private SimpleDecoderOutputBuffer held;
    private boolean given, over;

    public FfmpegSound(MediaFormat f) throws IOException {
        String mime = f.getString(MediaFormat.KEY_MIME);
        if (!FfmpegLibrary.supportsFormat(mime)) throw new IOException("FFmpeg can't read " + mime);
        List<byte[]> setup = new ArrayList<>();
        for (int i = 0; f.containsKey("csd-" + i); i++) {
            ByteBuffer b = f.getByteBuffer("csd-" + i).duplicate();
            b.rewind();
            byte[] a = new byte[b.remaining()];
            b.get(a);
            setup.add(a);
        }
        Format.Builder b = new Format.Builder().setSampleMimeType(mime).setInitializationData(setup);
        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) b.setChannelCount(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) b.setSampleRate(f.getInteger(MediaFormat.KEY_SAMPLE_RATE));
        try {
            dec = new FfmpegAudioDecoder(b.build(), BUFFERS, BUFFERS, 8192, false);
        } catch (FfmpegDecoderException e) {
            throw new IOException(e);
        }
    }

    @Override
    public boolean give(SoundFile.Feed s) throws IOException {
        try {
            DecoderInputBuffer in = dec.dequeueInputBuffer();
            if (in == null) return false;
            packet.clear();
            int n = s.read(packet);
            if (n < 0) {
                in.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                given = true;
            } else {
                packet.position(0);
                packet.limit(n);
                in.ensureSpaceForWrite(n);
                in.data.put(packet);
                in.timeUs = s.time();
                in.flip();
                s.next();
            }
            dec.queueInputBuffer(in);
            return true;
        } catch (FfmpegDecoderException e) {
            throw new IOException(e);
        }
    }

    @Override
    public ByteBuffer take(long waitUs) throws IOException {
        try {
            for (boolean waited = waitUs == 0; ; ) {
                SimpleDecoderOutputBuffer o = dec.dequeueOutputBuffer();
                if (o == null) {
                    if (waited) return null;
                    waited = true;
                    Thread.sleep(Math.max(1, waitUs / 1000)); // it works on its own thread and can't be waited for
                    continue;
                }
                if (o.isEndOfStream()) {
                    over = true;
                    o.release();
                    return null;
                }
                if (o.data == null || !o.data.hasRemaining()) {
                    o.release();
                    continue;
                }
                held = o;
                return o.data;
            }
        } catch (FfmpegDecoderException e) {
            throw new IOException(e);
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void release() {
        held.release();
        held = null;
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
        return dec.getChannelCount();
    }

    @Override
    public int rate() {
        return dec.getSampleRate();
    }

    @Override
    public boolean floats() {
        return false;
    }

    @Override
    public void close() {
        dec.release();
    }
}
