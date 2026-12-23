package com.glickshulem.soundlock;

import android.opengl.GLES30;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The sounds: the chosen one is engraved in a brass bar, the others wait above and below. */
final class ListScene implements Scene {
    static final class Row {
        final String name, under;
        Row(String name, String under) { this.name = name; this.under = under; }
    }

    private static final float W = 14;
    private List<Row> rows = new ArrayList<>();
    private int sel;
    private boolean fresh, snap, press;
    // Drawing thread only.
    private final Set<String> made = new HashSet<>();
    private float x, v, down;

    synchronized void rows(List<Row> r, int at) { rows = r; sel = Math.max(0, Math.min(r.size() - 1, at)); fresh = true; snap = true; }
    synchronized boolean step(int d) {
        int n = Math.max(0, Math.min(rows.size() - 1, sel + d));
        boolean moved = n != sel;
        sel = n;
        return moved;
    }
    synchronized int selected() { return sel; }
    synchronized void press(boolean on) { press = on; }

    @Override public void enter(Gfx g) { synchronized (this) { fresh = true; } }

    @Override public boolean draw(Gfx g, long now, float dt) {
        List<Row> r; int s; boolean pr;
        synchronized (this) {
            r = rows; s = sel; pr = press;
            if (fresh) { fresh = false; for (String n : made) g.drop(n); made.clear(); }
            if (snap) { snap = false; x = s; v = 0; }
        }
        for (int i = 0; i < 8; i++) { v += (W * W * (s - x) - 2 * W * v) * dt / 8; x += v * dt / 8; }
        boolean moving = Math.abs(s - x) > .001f || Math.abs(v) > .01f;
        if (!moving) { x = s; v = 0; }
        float to = pr ? 1 : 0;
        down += (to - down) * Math.min(1, dt * 22);
        if (Math.abs(to - down) > .01f) moving = true; else down = to;

        if (!g.has("rim")) g.put("rim", Words.rim());
        g.gear("plate", 0, 0, 224, 0, false, .25f, .5f);
        g.words("rim", 0, 0, 226, 1, 1, 0, 0, 0, 1);
        Gfx.Prog p = g.use("list");
        g.pictures(p, "sh", "ls");
        g.quad(p, g.gx * 15 * (1 - .5f * down), g.gy * 15 * (1 - .5f * down), 225, 0, 1);
        for (int i = 0; i < r.size(); i++) {
            float d = i - x, a = Math.abs(d);
            if (a > 3.2f || a < .55f) continue;
            String k = "name" + i;
            if (!g.has(k)) { g.put(k, Words.line(r.get(i).name)); made.add(k); }
            float y = Math.signum(d) * (52 + 54 * a), size = Math.max(.6f, 1.12f - .16f * a);
            float alpha = Math.min(1, (a - .55f) / .4f) * Math.max(0, Math.min(1, 1.35f - .38f * a));
            g.words(k, g.gx * 7, y + g.gy * 7, 180 * size, 1, 50 / 360f, 0, 0, 0, alpha * .85f);
            g.words(k, 0, y, 180 * size, 1, 50 / 360f, .93f, .82f, .60f, alpha);
        }
        // Letters sink into the brass as a name arrives, and rise again as it leaves.
        int near = Math.max(0, Math.min(r.size() - 1, Math.round(x)));
        float dep = 0;
        String e = "rim";
        if (!r.isEmpty()) {
            float k = Math.max(0, 1 - 2.2f * Math.abs(x - near));
            dep = k * k * (3 - 2 * k);
            e = "bar" + near;
            if (!g.has(e)) { g.put(e, Words.bar(r.get(near).name, r.get(near).under)); made.add(e); }
            for (int i = 0; i < r.size(); i++) if (Math.abs(i - near) > 2 && made.remove("bar" + i)) g.drop("bar" + i);
        }
        p = g.use("list");
        g.pictures(p, "n", "ln", "b", "lb", "eg", e);
        GLES30.glUniform1f(p.at("dep"), dep);
        g.quad(p, 0, 0, 225 * (1 - .012f * down), 0, 0);
        return moving;
    }
}
