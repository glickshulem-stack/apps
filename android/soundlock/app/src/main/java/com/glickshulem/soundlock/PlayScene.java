package com.glickshulem.soundlock;

import android.opengl.GLES30;

/** The playing screen: time left on number wheels, a mercury ring for how far it is, gears that turn while it plays. */
final class PlayScene implements Scene {
    static final int NONE = 0, BACK = 1, PLAY = 2, AHEAD = 3, COG = 4;
    static final Object[][] GEARS = {
        {"Ga", 50, -44, -92, 2, 1, .0f}, {"Gc", 42, 40, -97, 2, -1, .2f}, {"Gb", 15, 0, -134, 3, -1, 0f}, {"Gf", 19, -104, -74, 3, -1, 0f},
        {"Ge", 21, 98, -76, 3, 1, 0f}, {"Gg", 50, -62, 96, 2, -1, .3f}, {"Gd", 62, 46, 112, 2, 1, .1f}, {"Gh", 30, -140, 52, 1, 1, 0f},
        {"Gb", 24, 134, 60, 3, -1, .4f}, {"Gf", 22, -22, 160, 3, 1, 0f}, {"Gc", 26, 112, 150, 1, -1, 0f}};
    private static final float COG_Y = -101, TOOTH = (float) Math.PI / 4;
    private static final float W = 24, Z = .52f;                // wheels: after a jump in the sound, a quick turn with a small bounce
    private static final double CARRY = 1.5;                   // the minutes and hours turn over within this many seconds of the full minute

    // Written by the screen.
    private String name = "";
    private long pos, dur = 1, at;
    private boolean playing;
    private int pressed;
    private String says;                                // on the curved plate instead of the name for a moment: the volume, how far it moved
    private boolean engaged;                            // the cog is in: the bezel moves through the sound
    private int clicks;
    // Drawing thread only.
    private String engraved = "";
    private final double[] x = new double[3];
    private final float[] v = new float[3], press = new float[3];
    private final double[] go = new double[3];
    private float cog, cogTurn, cogV;
    private float fill, fillV, slosh, sloshV, time = 3, turn, speed;
    private boolean start;

    synchronized void show(String name, long pos, long dur, boolean playing) {
        this.name = name; this.pos = pos; this.dur = Math.max(1, dur); this.playing = playing; at = System.nanoTime();
    }
    synchronized void press(int button) { pressed = button; }
    /** Null = the name again. */
    synchronized void say(String s) { says = s; }
    synchronized void engage(boolean on) { engaged = on; }
    /** One bezel click turns the cog by one tooth. */
    synchronized void click(int dir) { clicks += dir; }

    static int button(float x, float y) {
        if (Math.hypot(x, y - 110) < 50) return PLAY;
        if (Math.hypot(x + 103, y - 91) < 42) return BACK;
        if (Math.hypot(x - 103, y - 91) < 42) return AHEAD;
        if (Math.hypot(x, y - COG_Y) < 42) return COG;
        return NONE;
    }

    @Override public void enter(Gfx g) { start = true; engraved = ""; }

    @Override public boolean draw(Gfx g, long now, float dt) {
        String nm; long p, d; boolean on, in; int pr, cl;
        synchronized (this) { nm = says != null ? says : name; in = engaged; cl = clicks; d = dur; on = playing; pr = pressed; p = Math.min(d, pos + (on ? (now - at) / 1_000_000L : 0)); }
        // The seconds turn as steadily as the gears and carry the minutes and hours along; at rest they stand on a whole second.
        double left = on ? (d - p) / 1000.0 : Math.round((d - p) / 1000.0);
        go[0] = left; go[1] = on ? carried(left, 60) : Math.floor(left / 60); go[2] = on ? carried(left, 3600) : Math.floor(left / 3600);
        if (start) {
            start = false;
            fill = fillV = cogV = 0;
            cogTurn = cl * TOOTH;
            for (int i = 0; i < 3; i++) { x[i] = go[i]; v[i] = 0; }
        }
        boolean moving = false;
        for (int i = 0; i < 3; i++) if (Math.abs(go[i] - x[i]) > 30) x[i] = go[i] + Math.signum(x[i] - go[i]) * 20;   // far jump: a short spin is enough
        float f = p / (float) d, h = dt / 8;
        for (int s = 0; s < 8; s++) {
            for (int i = 0; i < 3; i++) { v[i] += (float) ((go[i] - x[i]) * W * W - 2 * Z * W * v[i]) * h; x[i] += v[i] * h; }
            fillV += ((f - fill) * 7.5f - 3.4f * fillV) * h;
            fill = Math.max(0, fill + fillV * h);
            sloshV += ((g.gx * .9f + fillV * 2.2f - slosh) * 60 - 2.77f * sloshV) * h;
            slosh += sloshV * h;
            cogV += ((cl * TOOTH - cogTurn) * 400 - 26 * cogV) * h;
            cogTurn += cogV * h;
        }
        float tc = in || pr == COG ? 1 : 0;
        cog += (tc - cog) * Math.min(1, dt * 18);
        if (Math.abs(tc - cog) > .01f || Math.abs(cogV) > .01f) moving = true;
        for (int i = 0; i < 3; i++) {
            if (Math.abs(go[i] - x[i]) > .002f || Math.abs(v[i]) > .02f) moving = true;
            float to = pr == i + 1 ? 1 : 0;
            press[i] += (to - press[i]) * Math.min(1, dt * 22);
            if (Math.abs(to - press[i]) > .01f) moving = true;
        }
        if (Math.abs(sloshV) > .02f || Math.abs(fillV) > .0005f) moving = true;
        speed += ((on ? 1 : 0) - speed) * Math.min(1, dt * 3);
        if (!on && speed < .01f) speed = 0;
        time += dt * speed;
        turn += dt * speed * .3665f;                            // 21 degrees a second

        String e = nm + (on ? "|1" : "|0");
        if (!e.equals(engraved) || !g.has("title")) { g.put("title", Words.playing(nm, on)); engraved = e; }
        g.gear("plate", 0, 0, 205, 0, false, .22f, .5f);
        g.gears(GEARS, turn, 50);
        // The cog that puts the bezel on the time: it sinks in while it is on.
        float size = 80 * (1 - .05f * cog), high = 14 * (1 - .6f * cog);
        g.metalShadow("cs", g.gx * high, COG_Y + g.gy * high, size, size, cogTurn, true, 1);
        Gfx.Prog q = g.use("plate");
        g.pictures(q, "n", "cn", "b", "cb");
        GLES30.glUniform1f(q.at("fill"), -1);
        GLES30.glUniform4f(q.at("wh"), 0, 1, 0, 0);
        GLES30.glUniform4f(q.at("hit"), 0, COG_Y, 40, 40);
        GLES30.glUniform1f(q.at("push"), cog);
        g.metal(q, 0, COG_Y, size, size, cogTurn, 0, 1);
        q = g.use("play");
        g.pictures(q, "sh", "ks");
        g.quad(q, g.gx * 15, g.gy * 15, 225, 0, 1);
        g.quad(q, g.gx * 20, g.gy * 20, 225, 0, 2);
        g.pictures(q, "n", "kn", "b", "kb", "s", "vn", "b2", "vb", "eg", "title");
        GLES30.glUniform1f(q.at("dep"), 1);
        GLES30.glUniform3f(q.at("val"), wrap(x[2]), wrap(x[1]), wrap(x[0]));
        GLES30.glUniform3f(q.at("press"), press[0], press[1], press[2]);
        GLES30.glUniform3f(q.at("mc"), .80f, .83f, .88f);
        GLES30.glUniform1f(q.at("fill"), fill);
        GLES30.glUniform1f(q.at("slosh"), slosh);
        GLES30.glUniform1f(q.at("time"), time);
        g.quad(q, 0, 0, 225, 0, 0);
        return moving || on || speed > 0;
    }

    /** The whole minutes (or hours) in this many seconds, turning over smoothly around the full one. */
    private static double carried(double left, int unit) {
        double k = Math.rint(left / unit), t = Math.max(0, Math.min(1, ((left - k * unit) / CARRY + 1) / 2));
        return Math.max(0, k - 1 + t * t * (3 - 2 * t));
    }

    private static float wrap(double n) { return (float) (n - Math.floor(n / 60) * 60); }
}
