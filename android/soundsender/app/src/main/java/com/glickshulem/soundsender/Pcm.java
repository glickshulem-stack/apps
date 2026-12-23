package com.glickshulem.soundsender;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Turns decoded sound into 16-bit mono or stereo. No Android in here, so it can be tested on any computer. */
final class Pcm {
    /** Channel order of 5.1 and 7.1 is: left, right, center, bass, then the back and side pairs. */
    static byte[] to16(ByteBuffer in, boolean isFloat, int inCh, int outCh) {
        int frames = in.remaining() / ((isFloat ? 4 : 2) * inCh);
        ByteBuffer out = ByteBuffer.allocate(frames * 2 * outCh).order(ByteOrder.nativeOrder());
        float[] v = new float[inCh];
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < inCh; c++) v[c] = isFloat ? in.getFloat() * 32768f : in.getShort();
            if (inCh <= 2) {
                for (int c = 0; c < outCh; c++) out.putShort(clip(v[c]));
                continue;
            }
            float l = v[0], r = v[1], sum = 1;
            if (inCh == 3 || inCh >= 5) {
                l += .707f * v[2];
                r += .707f * v[2];
                sum += .707f;
            }
            int back = inCh == 4 ? 2 : inCh == 5 ? 3 : 4;
            for (int c = back; c + 1 < inCh; c += 2) {
                l += .707f * v[c];
                r += .707f * v[c + 1];
                sum += .707f;
            }
            out.putShort(clip(l / sum));
            out.putShort(clip(r / sum));
        }
        return out.array();
    }

    private static short clip(float x) {
        return (short) Math.max(-32768, Math.min(32767, Math.round(x)));
    }

    private Pcm() {}
}
