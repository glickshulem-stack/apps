package com.glickshulem.soundlock;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import java.util.function.Supplier;

/** Every screen that is a brass plate with words: settings, codes, messages, a sound arriving. All words are engraved. */
final class Panel implements Scene {
    /** The ready-made plates: letter of its pictures, number windows (first x, step, y, how many), their half width. */
    static final int SETTINGS = 0, THREE_LINES = 1, CODE = 2, TABLET_CODE = 3, MESSAGE = 4, TWO_BUTTONS = 5;
    private static final String[] PIC = {"e", "h", "y", "t", "r", "q"};
    private static final float[][] WINDOWS = {{0, 1, 0, 0, 1}, {0, 1, 0, 0, 1}, {-78, 78, -24, 3, 32}, {-99, 66, -14, 4, 27}, {0, 1, 0, 0, 1}, {0, 1, 0, 0, 1}};
    private static final Object[][] BESIDE = {
        {"Ga", 44, -44, -108, 2, 1, 0f}, {"Gc", 36, 40, -112, 2, -1, .2f}, {"Gb", 18, -150, -30, 3, 1, 0f}, {"Gf", 18, 152, 28, 3, -1, 0f},
        {"Gg", 50, -88, 122, 2, -1, .3f}, {"Gd", 50, 90, 122, 2, 1, .1f}, {"Ge", 20, -150, 70, 3, 1, 0f}, {"Gh", 22, 150, -60, 1, 1, 0f}, {"Gb", 18, -24, 172, 3, 1, 0f}};
    private static final float W = 22, Z = .62f;                 // number wheels: quick, with a small bounce

    final int kind;
    // Written by the screen.
    private Supplier<Bitmap> words;
    private boolean fresh = true, spin;
    private final int[] want = new int[4];
    private int pointer = -1;
    private float fill, hitX, hitY, hitW, hitH;
    private boolean hit;
    // Drawing thread only.
    private final float[] x = new float[4], v = new float[4];
    private float at, atV, slosh, sloshV, time = 3, turn, speed, down, px = Float.NaN;

    Panel(int kind, Supplier<Bitmap> words) { this.kind = kind; this.words = words; }

    synchronized void words(Supplier<Bitmap> w) { words = w; fresh = true; }
    /** The numbers to roll to; they may go past 23 or below 0, the wheels go round. */
    synchronized void numbers(int... n) { System.arraycopy(n, 0, want, 0, n.length); }
    synchronized void pointer(int window) { pointer = window; }
    /** Mercury, 0 to 1. */
    synchronized void fill(float f) { fill = f; }
    synchronized void spin(boolean on) { spin = on; }
    synchronized void press(float x, float y, float w, float h) { hitX = x; hitY = y; hitW = w; hitH = h; hit = true; }
    synchronized void release() { hit = false; }

    @Override public void enter(Gfx g) {
        synchronized (this) { fresh = true; }
        for (String p : PIC) if (!p.equals(PIC[kind])) { g.drop(p + "n"); g.drop(p + "b"); g.drop(p + "s"); }
    }

    @Override public boolean draw(Gfx g, long now, float dt) {
        Supplier<Bitmap> w = null; boolean on, h; int pt; float f, hx, hy, hw, hh; int[] n;
        synchronized (this) {
            if (fresh) { fresh = false; w = words; }
            on = spin; h = hit; pt = pointer; f = fill; hx = hitX; hy = hitY; hw = hitW; hh = hitH; n = want.clone();
        }
        if (w != null || !g.has("words")) g.put("words", (w != null ? w : words).get());
        float[] win = WINDOWS[kind];
        boolean moving = false;
        float s = dt / 8;
        for (int k = 0; k < 8; k++) {
            for (int i = 0; i < win[3]; i++) { v[i] += ((n[i] - x[i]) * W * W - 2 * Z * W * v[i]) * s; x[i] += v[i] * s; }
            atV += ((f - at) * 7.5f - 5.4f * atV) * s;
            at = Math.max(0, at + atV * s);
            sloshV += ((g.gx * .9f + atV * 2.2f - slosh) * 60 - 2.77f * sloshV) * s;
            slosh += sloshV * s;
        }
        for (int i = 0; i < win[3]; i++) if (Math.abs(n[i] - x[i]) > .002f || Math.abs(v[i]) > .02f) moving = true;
        if (f > 0 && (Math.abs(sloshV) > .02f || Math.abs(f - at) > .0005f)) moving = true;
        down += ((h ? 1 : 0) - down) * Math.min(1, dt * 22);
        if (Math.abs((h ? 1 : 0) - down) > .01f) moving = true;
        speed += ((on ? 1 : 0) - speed) * Math.min(1, dt * 3);
        if (!on && speed < .01f) speed = 0;
        time += dt * speed;
        turn += dt * speed * .3665f;
        float dx = win[0] + win[1] * Math.max(0, pt);
        if (Float.isNaN(px)) px = dx;
        px += (dx - px) * Math.min(1, dt * 12);
        if (pt >= 0 && Math.abs(dx - px) > .2f) moving = true;

        g.gear("plate", 0, 0, 205, 0, false, .22f, .5f);
        g.gears(kind == SETTINGS ? BESIDE : PlayScene.GEARS, turn, 50);
        String p = PIC[kind];
        g.metalShadow(p + "s", g.gx * 15, g.gy * 15, 450, 450, 0, false, 1);
        g.metalShadow(p + "s", g.gx * 20, g.gy * 20, 450, 450, 0, true, 1);
        Gfx.Prog q = g.use("plate");
        g.pictures(q, "n", p + "n", "b", p + "b", "s", "vn", "b2", "vb", "eg", "words");
        GLES30.glUniform4f(q.at("wh"), win[0], win[1], win[2], win[3]);
        GLES30.glUniform1f(q.at("wide"), win[4]);
        GLES30.glUniform1f(q.at("num"), Combo.N);
        GLES30.glUniform4f(q.at("val"), x[0], x[1], x[2], x[3]);
        GLES30.glUniform4f(q.at("hit"), hx, hy, hw, hh);
        GLES30.glUniform1f(q.at("push"), down);
        GLES30.glUniform1f(q.at("fill"), at);
        GLES30.glUniform1f(q.at("slosh"), slosh);
        GLES30.glUniform1f(q.at("time"), time);
        g.metal(q, 0, 0, 450, 450, 0, 1, 1);
        if (pt >= 0) {
            q = g.use("flat");
            g.pictures(q, "t", "pointer");
            GLES30.glUniform4f(q.at("col"), 0, 0, 0, -1);
            g.quad(q, px, win[2] - 33, 13, 0, 0);
        }
        return moving || on || speed > 0;
    }
}
