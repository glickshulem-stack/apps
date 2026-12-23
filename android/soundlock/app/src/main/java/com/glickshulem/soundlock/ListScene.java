package com.glickshulem.soundlock;

import android.opengl.GLES30;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The sounds: the chosen one is engraved in a brass bar, its neighbours on small plates that slide in and out from under the bar.
 * Settings is the thick cog at the bottom, which drives all the gears: they always turn, and the bezel turns them further.
 * The small plate at the top is the sound that was played last, to go on from there (Su).
 */
final class ListScene implements Scene {
    static final class Row {
        final String name, under;
        Row(String name, String under) { this.name = name; this.under = under; }
    }

    static final float COG_Y = 163, BAR = 52;
    static final float LEFT_Y = -165;
    // Two trains, one behind the other: every gear touches the one that drives it and turns the other way (made by train.py).
    private static final Object[][] GEARS = {
        {"Gg", 60, 90, -150, 1, -1, 0.84f}, {"Gd", 62, 150, -47, 1, 1, 0.13f}, {"Ga", 58, 155, 70, 1, -1, 0.96f}, {"Gc", 66, 62, 147, 1, 1, 0.24f},
        {"Gh", 54, -20, -164, 1, 1, 0.24f}, {"Gg", 60, -128, -139, 1, -1, 0.62f}, {"Gg", 50, -46, 178, 1, -1, 0.79f}, {"Gd", 46, -102, 103, 1, 1, 0.32f},
        {"Ga", 40, -174, -53, 1, 1, 0.23f}, {"Gc", 36, -182, 95, 1, -1, 0.46f}, {"Gh", 44, 81, 158, 2, -1, 0.57f}, {"Gg", 40, -76, 172, 2, -1, 0.45f},
        {"Gg", 34, -124, 118, 2, 1, 0.47f}, {"Gd", 46, 99, 72, 2, 1, 0.26f}, {"Ga", 38, 180, 83, 2, -1, 0.11f}, {"Gc", 30, 186, 17, 2, 1, 0.97f},
        {"Gh", 42, -159, 53, 2, -1, 0.36f}, {"Gg", 36, -190, -17, 2, 1, 0.52f}, {"Gg", 28, 197, -38, 2, -1, 0.18f}, {"Gb", 24, 150, 136, 2, 1, 0.68f},
        {"Ga", 34, 161, -86, 2, 1, 0.91f}, {"Ge", 26, -168, -74, 2, -1, 0.16f}, {"Gb", 22, -167, -120, 2, 1, 0.96f}, {"Gg", 30, -122, -145, 2, -1, 0.92f},
        {"Ge", 20, -123, -72, 2, 1, 0.71f}, {"Gb", 24, -86, -183, 2, 1, 0.38f}, {"Gf", 18, 159, -137, 2, -1, 0.75f}, {"Ge", 22, 118, -119, 2, -1, 0.65f},
        {"Gb", 16, 114, -156, 2, 1, 0.11f}, {"Gf", 18, 83, -144, 2, -1, 0.55f}, {"Ge", 15, -49, -193, 2, -1, 0.54f}, {"Gb", 16, -19, -198, 2, 1, 0.01f}};
    private static final float W = 14;
    private List<Row> rows = new ArrayList<>();
    private int sel;
    private boolean fresh, snap, press, cog, leftPress;
    private String left, leftUnder;
    // Drawing thread only.
    private final Set<String> made = new HashSet<>();
    private float x, v, down, cogDown, cogTurn, leftDown;
    private String leftMade;

    synchronized void rows(List<Row> r, int at) { left = null; rows = r; sel = Math.max(0, Math.min(r.size() - 1, at)); fresh = true; snap = true; }
    synchronized boolean step(int d) {
        int n = Math.max(0, Math.min(rows.size() - 1, sel + d));
        boolean moved = n != sel;
        sel = n;
        return moved;
    }
    /** The plate for the last sound; null = none. New rows take it away. */
    synchronized void left(String name, String under) { left = name; leftUnder = under; }
    synchronized boolean onLeft(float x, float y) { return left != null && Math.abs(x) < 116 && Math.abs(y - LEFT_Y) < 32; }
    synchronized void pressLeft(boolean on) { leftPress = on; }

    synchronized int selected() { return sel; }
    synchronized void press(boolean bar, boolean settings) { press = bar; cog = settings; }

    /** A little larger than the cog itself, so a finger finds it. */
    static boolean onCog(float x, float y) { return Math.hypot(x, y - COG_Y) < 47; }

    @Override public void enter(Gfx g) { synchronized (this) { fresh = true; } leftMade = null; }

    @Override public boolean draw(Gfx g, long now, float dt) {
        List<Row> r; int s; boolean pr, co, lp; String ln, lu;
        synchronized (this) {
            r = rows; s = sel; pr = press; co = cog; lp = leftPress; ln = left; lu = leftUnder;
            if (fresh) { fresh = false; for (String n : made) g.drop(n); made.clear(); }
            if (snap) { snap = false; x = s; v = 0; }
        }
        for (int i = 0; i < 8; i++) { v += (W * W * (s - x) - 2 * W * v) * dt / 8; x += v * dt / 8; }
        if (Math.abs(s - x) < .001f && Math.abs(v) < .01f) { x = s; v = 0; }
        float to = pr ? 1 : 0, tc = co ? 1 : 0;
        leftDown += ((lp ? 1 : 0) - leftDown) * Math.min(1, dt * 22);
        down += (to - down) * Math.min(1, dt * 22);
        cogDown += (tc - cogDown) * Math.min(1, dt * 14);
        cogTurn += dt * (.3665f + cogDown * 1.6f);               // 21 degrees a second; held: the whole train runs
        float turn = -x * .55f + cogTurn;

        g.gear("plate", 0, 0, 224, 0, false, .25f, .5f);
        g.gears(GEARS, turn, 50);
        float ca = turn * 50 / 39f;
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
        if (ln != null) {
            String e = ln + "\n" + lu;
            if (!e.equals(leftMade) || !g.has("left")) { g.put("left", Words.left(ln, lu)); leftMade = e; }
            float z = 1 - .03f * leftDown, w = 224 * z, h = 56 * z;
            g.metalShadow("ms", g.gx * 13 * z, LEFT_Y + g.gy * 13 * z, w, h, 0, false, 1);
            p = g.use("plate");
            g.pictures(p, "n", "mn", "b", "mb", "eg", "left");
            GLES30.glUniform1f(p.at("fill"), -1);
            GLES30.glUniform4f(p.at("wh"), 0, 1, 0, 0);
            GLES30.glUniform1f(p.at("push"), 0);
            g.metal(p, 0, LEFT_Y, w, h, 0, 1, 1);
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
        return true;                                             // the gears never stop; the watch's dark screen stops the drawing
    }
}
