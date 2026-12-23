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

    private final Runnable opened;
    private final float[] target = new float[4];                // dial, wheel 1, 2, 3
    private long shakeAt;
    private Scene behind;                                       // where the flight ends; null = locked
    private boolean snap, skip;
    private final float[] x = new float[4], v = new float[4];
    private int frames; private long movingNs, last;
    private volatile float fps;
    // The flight. Drawing thread only.
    private final Flight flight = new Flight();
    private Scene to;
    private float s, backX, backY, fine = 1;
    private boolean told;
    private int slow, seen;

    LockScene(Runnable opened) { this.opened = opened; }

    // ---------- called from the screen ----------
    synchronized void show(Combo c) { target[0] = c.dial; for (int i = 0; i < 3; i++) target[i + 1] = c.wheel[i]; }
    synchronized void shake() { shakeAt = System.nanoTime(); }
    /** Fly in; the flight ends on this scene. */
    synchronized void open(Scene next) { behind = next; skip = false; }
    /** A tap on the way: be there at once. */
    synchronized void skip() { skip = behind != null; }
    /** Back to a closed lock at rest. */
    synchronized void close(Combo c) { behind = null; shakeAt = 0; snap = true; show(c); }
    /** Average frames a second while the lock was moving. */
    float fps() { return fps; }

    // ---------- drawing ----------
    @Override public void enter(Gfx g) { }

    @Override public boolean draw(Gfx g, long now, float dt) {
        float[] t; long sh; boolean sn, jump; Scene end;
        synchronized (this) { t = target.clone(); sh = shakeAt; end = behind; jump = skip; sn = snap; snap = false; }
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

        if (end != null) return fly(g, end, now, dt, jump);
        to = null;
        if (!g.has("back") || !moving && Math.abs(g.gx - backX) + Math.abs(g.gy - backY) > .1f) {      // the gears you see through the hole
            backX = g.gx; backY = g.gy;
            g.into("back", 450, false, .0135f, .0057f, .0004f);
            flight.look(0);
            flight.maze(g, 0, null);
            g.onScreen("back", false);
        }
        boolean shaking = false;
        g.fill("back");
        if (sh != 0) {
            float s = (now - sh) / 1e9f;
            if (s < .6f) { shaking = true; g.camX = (float) (11 * Math.sin(s * 52) * Math.exp(-s * 6)); }
        }
        flight.look(0);
        lock(g, 0, g.camX);
        g.still();
        return moving || shaking;
    }

    /** One picture of the flight. A slow moment slows the flight; it never jumps. */
    private boolean fly(Gfx g, Scene end, long now, float dt, boolean jump) {
        if (to != end || !g.has("next")) {                       // a picture of the next screen, for the far end
            if (to != end) { s = 0; told = false; slow = seen = 0; }
            to = end;
            g.into("next", 450, true, 0, 0, 0);
            end.enter(g);
            end.draw(g, now, 0);
            g.still();
            g.onScreen("next", true);
        } else {
            s += Math.min(dt, .045f);
            if (dt > .021f) slow++;
            if (++seen == 12) { if (slow > 5) fine = Math.max(.5f, fine * .82f); slow = seen = 0; }     // too much for the watch: fewer dots
        }
        if (jump) s = Flight.SECONDS;
        float t = Math.min(s, Flight.SECONDS);
        flight.look(t);
        if (fine < 1 && t < Flight.SECONDS - .35f) {
            g.into("low", Math.round(450 * fine), false, .0135f, .0057f, .0004f);
            flight.maze(g, t, "next");
            g.onScreen("low", false);
            g.fill("low");
        } else {
            GLES30.glClearColor(.0135f, .0057f, .0004f, 1);
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
            flight.maze(g, t, "next");
        }
        if (flight.ahead(70) > -10) lock(g, t, 0);
        g.still();
        if (s < Flight.SECONDS) return true;
        if (!told) { told = true; opened.run(); }
        return false;
    }

    /** The lock itself, t seconds into the flight, each piece at its own depth. */
    private void lock(Gfx g, float t, float shake) {
        float d = flight.ahead(70), on = Flight.ease(1.2f, 1.9f, 450 / Math.max(1, d)), a = (x[0] + spin(t)) * STEP;
        if (d > 5) {
            flight.flat(g, 70); g.camX += shake;
            if (t > 0) flight.plate(g);
            if (on < 1) g.gear("plateh", 0, 0, 125, 0, false, .25f, .5f, 1 - on);
        }
        float then = (x[0] + spin(Flight.when(26))) * STEP * 64 / 44, big = Flight.spokes(then) * Flight.ease(.05f, .75f, t);
        for (int z = 1; z <= 3; z++) {
            float deep = 52 - z * 13;
            d = flight.ahead(deep);
            if (d <= 5) continue;
            on = Flight.ease(1.6f, 2.6f, 450 / d);
            flight.flat(g, deep); g.camX += shake;
            for (int sh = 1; sh >= 0; sh--) for (Object[] q : GEARS) if ((int) q[4] == z) {
                float r = (int) q[1], h = sh * (3 + z * 3), px = (int) q[2], py = (int) q[3], turn = a * (int) q[5] * 64 / r + (r == 44 ? big : 0);
                if (d > 26 && (sh == 0 ? on < 1 : on < .5f)) g.gear((String) q[0], px + g.gx * h, py + g.gy * h, r, turn, sh == 1, .9f, .35f);
                if (sh == 0 && on > 0) flight.near(g, (String) q[0], r, px, py, deep, turn, on);
            }
        }
        boolean bridge = flight.ahead(4) > 26, dial = flight.ahead(0) > 26;
        if (bridge) { flight.flat(g, 4); g.camX += shake; bridge(g, g.gx * 15, g.gy * 15, 1); }
        if (dial) { flight.flat(g, 0); g.camX += shake; dial(g, g.gx * 11, g.gy * 11, a, 1); }
        if (bridge) { flight.flat(g, 4); g.camX += shake; bridge(g, 0, 0, 0); }
        if (dial) {
            flight.flat(g, 0); g.camX += shake;
            dial(g, 0, 0, a, 0);
            Gfx.Prog p = g.use("flat");
            g.pictures(p, "t", "pointer");
            GLES30.glUniform4f(p.at("col"), 0, 0, 0, -1);
            g.quad(p, 0, -203, 16, 0, 0);
        }
    }

    /** The dial spins up as the flight starts, in numbers. */
    private static float spin(float t) { return (float) Math.pow(Math.max(0, t - .1f), 1.5) * 3; }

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
