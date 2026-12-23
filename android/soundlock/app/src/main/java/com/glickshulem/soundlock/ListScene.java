package com.glickshulem.soundlock;

import android.opengl.GLES30;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The sounds: the chosen one is engraved in a brass bar, its neighbours on small plates that slide in and out from under the bar.
 * Settings is the thick cog between two gears at the bottom; everything turns with the bezel.
 */
final class ListScene implements Scene {
    static final class Row {
        final String name, under;
        Row(String name, String under) { this.name = name; this.under = under; }
    }

    static final float COG_Y = 163, BAR = 52;
    private static final Object[][] GEARS = {
        {"Ga", 46, -52, -158, 2, 1, 0f}, {"Gc", 36, 38, -163, 2, -1, .2f}, {"Gb", 17, 92, -140, 3, 1, 0f}, {"Gf", 19, -112, -128, 3, -1, 0f},
        {"Gg", 42, -77, 165, 2, -1, .3f}, {"Gd", 42, 77, 165, 2, -1, .1f}, {"Ge", 18, -140, 130, 3, 1, 0f}, {"Gh", 22, 142, 128, 1, 1, 0f},
        {"Gb", 16, -168, 66, 2, 1, 0f}, {"Gf", 17, 168, -68, 3, -1, 0f}};
    private static final float W = 14;
    private List<Row> rows = new ArrayList<>();
    private int sel;
    private boolean fresh, snap, press, cog;
    // Drawing thread only.
    private final Set<String> made = new HashSet<>();
    private float x, v, down, cogDown, cogTurn;

    synchronized void rows(List<Row> r, int at) { rows = r; sel = Math.max(0, Math.min(r.size() - 1, at)); fresh = true; snap = true; }
    synchronized boolean step(int d) {
        int n = Math.max(0, Math.min(rows.size() - 1, sel + d));
        boolean moved = n != sel;
        sel = n;
        return moved;
    }
    synchronized int selected() { return sel; }
    synchronized void press(boolean bar, boolean settings) { press = bar; cog = settings; }

    /** A little larger than the cog itself, so a finger finds it. */
    static boolean onCog(float x, float y) { return Math.hypot(x, y - COG_Y) < 47; }

    @Override public void enter(Gfx g) { synchronized (this) { fresh = true; } cogTurn = 0; }

    @Override public boolean draw(Gfx g, long now, float dt) {
        List<Row> r; int s; boolean pr, co;
        synchronized (this) {
            r = rows; s = sel; pr = press; co = cog;
            if (fresh) { fresh = false; for (String n : made) g.drop(n); made.clear(); }
            if (snap) { snap = false; x = s; v = 0; }
        }
        for (int i = 0; i < 8; i++) { v += (W * W * (s - x) - 2 * W * v) * dt / 8; x += v * dt / 8; }
        boolean moving = Math.abs(s - x) > .001f || Math.abs(v) > .01f;
        if (!moving) { x = s; v = 0; }
        float to = pr ? 1 : 0, tc = co ? 1 : 0;
        down += (to - down) * Math.min(1, dt * 22);
        cogDown += (tc - cogDown) * Math.min(1, dt * 14);
        if (Math.abs(to - down) > .01f || Math.abs(tc - cogDown) > .01f) moving = true; else { down = to; cogDown = tc; }
        cogTurn += dt * cogDown * 1.6f;                          // held: the whole train runs
        float turn = -x * .55f + cogTurn;

        g.gear("plate", 0, 0, 224, 0, false, .25f, .5f);
        g.gears(GEARS, turn, 50);
        float ca = turn * 50 / 35f;
        g.metalShadow("cs", g.gx * 14, COG_Y + g.gy * 14, 90, 90, ca, true, 1);
        Gfx.Prog p = g.use("plate");
        g.pictures(p, "n", "cn", "b", "cb");
        GLES30.glUniform1f(p.at("fill"), -1);
        GLES30.glUniform4f(p.at("wh"), 0, 1, 0, 0);
        GLES30.glUniform4f(p.at("hit"), 0, COG_Y, 48, 48);
        GLES30.glUniform1f(p.at("push"), cogDown);
        g.metal(p, 0, COG_Y, 90, 90, ca, 0, 1);

        for (int i = 0; i < r.size(); i++) {
            float d = i - x, a = Math.abs(d);
            if (a < .03f || a > 1.8f) { if (a > 3 && made.remove("name" + i)) g.drop("name" + i); continue; }
            String k = "name" + i;
            if (!g.has(k)) { g.put(k, Words.plate(r.get(i).name)); made.add(k); }
            float o = Math.max(0, a - 1), y = Math.signum(d) * (92 * Math.min(1, a) + 26 * o), z = 1 - .25f * o, al = Math.max(0, 1 - o / .8f);
            if (al <= 0) continue;
            float w = 292.5f * z, h = 73.125f * z;
            g.metalShadow("ms", g.gx * 11, y + g.gy * 11, w, h, 0, false, al);
            p = g.use("plate");
            g.pictures(p, "n", "mn", "b", "mb", "eg", k);
            GLES30.glUniform1f(p.at("fill"), -1);
            GLES30.glUniform4f(p.at("wh"), 0, 1, 0, 0);
            GLES30.glUniform1f(p.at("push"), 0);
            g.metal(p, 0, y, w, h, 0, 1, al);
        }
        // Letters sink into the brass as a name arrives, and rise again as it leaves.
        int near = Math.max(0, Math.min(r.size() - 1, Math.round(x)));
        float dep = 0;
        g.metalShadow("ls", g.gx * 15 * (1 - .5f * down), g.gy * 15 * (1 - .5f * down), 450, 450, 0, false, 1);
        p = g.use("plate");
        if (r.isEmpty()) g.pictures(p, "n", "ln", "b", "lb");
        else {
            float k = Math.max(0, 1 - 2.2f * Math.abs(x - near));
            dep = k * k * (3 - 2 * k);
            String e = "bar" + near;
            if (!g.has(e)) { g.put(e, Words.bar(r.get(near).name, r.get(near).under)); made.add(e); }
            for (int i = 0; i < r.size(); i++) if (Math.abs(i - near) > 2 && made.remove("bar" + i)) g.drop("bar" + i);
            g.pictures(p, "n", "ln", "b", "lb", "eg", e);
        }
        GLES30.glUniform1f(p.at("fill"), -1);
        GLES30.glUniform4f(p.at("wh"), 0, 1, 0, 0);
        GLES30.glUniform1f(p.at("push"), 0);
        float size = 450 * (1 - .012f * down);
        g.metal(p, 0, 0, size, size, 0, dep, 1);
        return moving;
    }
}
