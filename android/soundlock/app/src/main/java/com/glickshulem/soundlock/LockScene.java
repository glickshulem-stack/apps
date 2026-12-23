package com.glickshulem.soundlock;

import android.opengl.GLES30;

/** The brass combination dial. */
final class LockScene implements Scene {
    private static final Object[][] GEARS = {
        {"Ga", 44, -33, -70, 2, 1}, {"Gc", 32, 35, -73, 2, -1}, {"Gf", 16, -86, -44, 3, -1}, {"Ge", 18, 78, -46, 3, 1},
        {"Gb", 13, 2, -103, 3, 1}, {"Gg", 30, -56, 66, 2, -1}, {"Gd", 38, 4, 76, 2, 1}, {"Gh", 26, 62, 66, 2, -1},
        {"Gf", 15, -88, 43, 3, 1}, {"Gb", 13, 88, 41, 3, 1}, {"Gc", 20, -34, 34, 1, 1}, {"Ge", 18, 40, 32, 1, -1}, {"Gh", 20, 38, -34, 1, 1}};
    private static final float STEP = (float) (Math.PI / 12);   // one number = 15 degrees
    private static final float W = 15;                          // spring: higher = snappier
    private static final float OPEN_S = 1.5f;

    private final Runnable opened;
    private final float[] target = new float[4];                // dial, wheel 1, 2, 3
    private long shakeAt, openAt;
    private boolean snap, told;
    private final float[] x = new float[4], v = new float[4];
    private int frames; private long movingNs, last;
    private volatile float fps;

    LockScene(Runnable opened) { this.opened = opened; }

    // ---------- called from the screen ----------
    synchronized void show(Combo c) { target[0] = c.dial; for (int i = 0; i < 3; i++) target[i + 1] = c.wheel[i]; }
    synchronized void shake() { shakeAt = System.nanoTime(); }
    synchronized void open() { openAt = System.nanoTime(); told = false; }
    /** Back to a closed lock at rest. */
    synchronized void close(Combo c) { openAt = 0; shakeAt = 0; snap = true; show(c); }
    /** Average frames a second while the lock was moving. */
    float fps() { return fps; }

    // ---------- drawing ----------
    @Override public void enter(Gfx g) { }

    @Override public boolean draw(Gfx g, long now, float dt) {
        float[] t; long sh, op; boolean sn, isTold;
        synchronized (this) { t = target.clone(); sh = shakeAt; op = openAt; sn = snap; snap = false; isTold = told; }
        if (sn) for (int i = 0; i < 4; i++) { x[i] = t[i]; v[i] = 0; }
        boolean moving = false;
        for (int s = 0; s < 8; s++) for (int i = 0; i < 4; i++) {   // clicks melt into one glide
            v[i] += (W * W * (t[i] - x[i]) - 2 * W * v[i]) * dt / 8;
            x[i] += v[i] * dt / 8;
        }
        for (int i = 0; i < 4; i++) {
            if (Math.abs(t[i] - x[i]) < .0015f && Math.abs(v[i]) < .01f) { x[i] = t[i]; v[i] = 0; } else moving = true;
        }
        if (moving && dt > 0 && now - last < 200_000_000L) {
            movingNs += now - last;
            if (++frames >= 30) { fps = frames * 1e9f / movingNs; if (frames > 600) { frames = 0; movingNs = 0; } }
        }
        last = now;

        float fade = 0;
        boolean shaking = false, opening = false;
        if (sh != 0) {
            float s = (now - sh) / 1e9f;
            if (s < .6f) { shaking = true; g.camX = (float) (11 * Math.sin(s * 52) * Math.exp(-s * 6)); }
        }
        if (op != 0) {
            float u = Math.min(1, (now - op) / 1e9f / OPEN_S), e = u * u * (3 - 2 * u);
            g.camS = (float) Math.pow(9, e); g.camR = (float) Math.toRadians(e * 25);
            fade = Math.max(0, Math.min(1, (u - .55f) / .35f));
            opening = u < 1;
            if (!opening && !isTold) { synchronized (this) { told = true; } opened.run(); }
        }
        if (fade < 1) metal(g);
        g.camS = 1; g.camR = 0; g.camX = 0;
        if (fade > 0) g.cover(.043f, .031f, .02f, fade);
        return moving || shaking || opening;
    }

    private void metal(Gfx g) {
        float a = x[0] * STEP;
        g.gear("plate", 0, 0, 125, 0, false, .25f, .5f);
        g.gears(GEARS, a, 64);
        bridge(g, g.gx * 15, g.gy * 15, 1);
        dial(g, g.gx * 11, g.gy * 11, a, 1);
        bridge(g, 0, 0, 0);
        dial(g, 0, 0, a, 0);
        Gfx.Prog p = g.use("flat");
        g.pictures(p, "t", "pointer");
        GLES30.glUniform4f(p.at("col"), 0, 0, 0, -1);
        g.quad(p, 0, -203, 16, 0, 0);
    }

    private void bridge(Gfx g, float px, float py, float mode) {
        Gfx.Prog p = g.use("bridge");
        g.pictures(p, "n", "pn", "b", "pb", "s", "wn", "b2", "wb");
        GLES30.glUniform3f(p.at("val"), wrap(-x[1]), wrap(-x[2]), wrap(-x[3]));
        g.quad(p, px, py, 128, 0, mode);
    }

    private void dial(Gfx g, float px, float py, float a, float mode) {
        Gfx.Prog p = g.use("dial");
        g.pictures(p, "n", "dn", "b", "db");
        g.quad(p, px, py, 225, a, mode);
    }

    private static float wrap(float n) { return n - (float) Math.floor(n / Combo.N) * Combo.N; }
}
