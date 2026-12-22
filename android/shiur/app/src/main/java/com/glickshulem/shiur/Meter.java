package com.glickshulem.shiur;

import java.util.ArrayList;

/** How loud speech sounds, in LUFS (the measure YouTube uses, ITU BS.1770: ear-weighted, silences left out).
 *  No Android code in here, so it can be tested on a computer. */
final class Meter {
    private final int ch, block;
    private final double[] a = new double[5], b = new double[5]; // two filters: b0 b1 b2 a1 a2
    private final double[][] z;
    private double sum; private int n;
    private final ArrayList<Double> blocks = new ArrayList<>();

    Meter(int rate, int channels) {
        ch = channels; block = rate * 2 / 5; z = new double[channels][4];
        double k = Math.tan(Math.PI * 1681.974450955533 / rate), q = 0.7071752369554196, vh = Math.pow(10, 3.999843853973347 / 20), vb = Math.pow(vh, 0.4996667741545416);
        double a0 = 1 + k / q + k * k;
        a[0] = (vh + vb * k / q + k * k) / a0; a[1] = 2 * (k * k - vh) / a0; a[2] = (vh - vb * k / q + k * k) / a0; a[3] = 2 * (k * k - 1) / a0; a[4] = (1 - k / q + k * k) / a0;
        k = Math.tan(Math.PI * 38.13547087602444 / rate); q = 0.5003270373238773; a0 = 1 + k / q + k * k;
        b[0] = 1; b[1] = -2; b[2] = 1; b[3] = 2 * (k * k - 1) / a0; b[4] = (1 - k / q + k * k) / a0;
    }

    private static double run(double[] f, double[] s, int o, double x) {
        double y = f[0] * x + s[o];
        s[o] = f[1] * x - f[3] * y + s[o + 1];
        s[o + 1] = f[2] * x - f[4] * y;
        return y;
    }

    /** One moment of sound: a value from -1 to 1 for each channel, starting at from. */
    void add(float[] v, int from) {
        for (int c = 0; c < ch; c++) { double y = run(b, z[c], 2, run(a, z[c], 0, v[from + c])); sum += y * y; }
        if (++n == block) { blocks.add(sum / n * (ch == 1 ? 2 : 1)); sum = 0; n = 0; } // mono comes out of both speakers
    }

    /** NaN when there was only silence. */
    double lufs() { double m = mean(Math.pow(10, (-70 + 0.691) / 10)); return Double.isNaN(m) ? m : -0.691 + 10 * Math.log10(mean(m / 10)); }

    private double mean(double gate) {
        double t = 0; int k = 0;
        for (double p : blocks) if (p > gate) { t += p; k++; }
        return k == 0 ? Double.NaN : t / k;
    }
}
