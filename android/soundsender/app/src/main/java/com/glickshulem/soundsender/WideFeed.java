package com.glickshulem.soundsender;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.MediaFormat;
import android.net.Uri;
import androidx.media3.decoder.ffmpeg.FfmpegLibrary;
import androidx.media3.decoder.ffmpeg.FfmpegSound;
import androidx.media3.exoplayer.MediaExtractorCompat;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Reads videos the way ExoPlayer does, which finds sound that Android's own reader passes over, and decodes it with FFmpeg. */
@SuppressLint("UnsafeOptInUsageError")
final class WideFeed implements SoundFile.Feed {
    private final MediaExtractorCompat ex;
    private MediaFormat format;

    WideFeed(Context c, Uri video) throws IOException {
        ex = new MediaExtractorCompat(c);
        try {
            ex.setDataSource(video, 0);
            int found = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m == null || !m.startsWith("audio/")) continue;
                boolean can = FfmpegLibrary.supportsFormat(m);
                if (found >= 0 && !can) continue;
                found = i;
                format = f;
                if (can) break;
            }
            if (found < 0) throw new SoundFile.NoSound();
            ex.selectTrack(found);
        } catch (IOException | RuntimeException e) {
            ex.release();
            throw e;
        }
    }

    SoundFile.Decoder decoder() throws IOException {
        return new FfmpegSound(format);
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
