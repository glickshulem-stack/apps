package com.glickshulem.soundlock;

import android.opengl.GLES30;
import java.util.ArrayList;
import java.util.List;

/**
 * The way in after the right code: between the spokes of the big gear, through the round hole in the steel plate,
 * past layers of spinning gears, and onto the face of the next screen. The eye never goes through metal (Su).
 * World units are the screen's units; z runs away from you, the dial is at 0 and the eye starts at -450.
 */
final class Flight {
    static final float SECONDS = 2.5f;
    private static final float D = 450, END = 900, STOP = END - D, SPIN = 1.35f;
    static final float HX = -13, HY = -79;                      // middle of the hole
    private static final float[][] SPEED = {{0, 0}, {.35f, 560}, {.7f, 330}, {.95f, 330}, {1.25f, 500}, {1.75f, 500}, {2.5f, 0}};
    private static final int STEPS = 1000;
    private static final float[] WAY = new float[STEPS + 1];    // seconds -> how far
    static {
        double z = 0;
        for (int i = 1; i <= STEPS; i++) { z += speed(i * SECONDS / STEPS); WAY[i] = (float) z; }
        for (int i = 0; i <= STEPS; i++) WAY[i] *= END / (float) z;
    }

    /** A gear of the maze, or a shaft, or the face at the end. */
    private static final class Part {
        String tex; float r, x, y, z, thick; int dir; boolean gap, shaft, face;
        float[] ax, ay, az;                                     // its own directions, tilted
        float pass, gapTurn;                                    // when the eye goes between its spokes, and how it stands then
    }

    private final List<Part> parts = new ArrayList<>();
    private final float[] c = new float[3], u = new float[3], v = new float[3], p = new float[3];
    private float ex, ey, ez, yaw, pitch, roll, cy, sy, cp, sp, cr, sr;
    private Gfx.Prog prog;

    Flight() {
        parts.add(gear("Gd", 215, -95, 40, 265, -.10f, -.16f, 1, 15));
        Part g = parts.get(0);
        g.gap = true; g.pass = when(265);
        g.gapTurn = (float) (Math.atan2(-g.y, -g.x) - Math.toRadians(89.5));    // 89.5 = middle of a gap in the picture
        parts.add(gear("Gc", 105, -88, 14, 395, .10f, 1.36f, 1, 12));          // a near miss
        String[] names = {"Ga", "Gc", "Gg", "Gb", "Gd", "Gh", "Ga", "Gg"};
        int k = 0, l = 0;
        for (float q = 150; q < END + 420; q += 72, l++) for (int ring = 0; ring < 2; ring++) {
            int n = ring == 0 ? 4 : 6;
            for (int i = 0; i < n; i++, k++) {
                double r = (72 + 58 * any(k)) * (ring == 0 ? 1 : 1.15), open = q > END - 30 ? -70 : 34 + 38 * any(k + .3);
                double far = ring == 0 ? r + open : 285 + 75 * any(k + .7), a = l * 2.4 + i * 6.2832 / n + (any(k + .5) - .5) * .5 + ring * .6;
                double x = Math.cos(a) * far, y = Math.sin(a) * far;
                if (q > STOP - 40 && q < END) {                 // out of sight by the time the eye stops
                    double m = Math.hypot(x, y), w = r + 34 + (q + 20 - STOP) * .5;
                    if (m < w) { x *= w / m; y *= w / m; }
                }
                parts.add(gear(names[(k * 3 + l) % 8], (float) r, (float) x, (float) y, (float) (q + any(k + .9) * 20),
                    (float) (any(k + .1) - .5) * .34f, (float) (any(k + .2) - .5) * .34f, (i + l) % 2 == 1 ? 1 : -1, 9));
            }
        }
        Part s = new Part(); s.shaft = true; s.x = -150; s.z = 400; s.ax = new float[] {.3f}; parts.add(s);
        Part f = new Part(); f.face = true; f.z = END; parts.add(f);
        parts.sort((a, b) -> Float.compare(b.z, a.z));
    }

    private static Part gear(String tex, float r, float x, float y, float z, float tx, float ty, int dir, float thick) {
        Part g = new Part();
        g.tex = tex; g.r = r; g.x = x; g.y = y; g.z = z; g.dir = dir; g.thick = thick;
        float a = (float) Math.cos(tx), b = (float) Math.sin(tx), c = (float) Math.cos(ty), d = (float) Math.sin(ty);
        g.ax = new float[] {c, 0, -d};
        g.ay = new float[] {b * d, a, b * c};
        g.az = new float[] {a * d, -b, a * c};
        return g;
    }

    /** Always the same "random" number for n. */
    private static double any(double n) { double x = Math.sin(n * 127.1) * 43758.5453; return x - Math.floor(x); }

    static float ease(float a, float b, float x) { x = Math.max(0, Math.min(1, (x - a) / (b - a))); return x * x * (3 - 2 * x); }

    private static float speed(float t) {
        for (int i = 1; i < SPEED.length; i++) if (t <= SPEED[i][0]) return SPEED[i - 1][1] + (SPEED[i][1] - SPEED[i - 1][1]) * ease(SPEED[i - 1][0], SPEED[i][0], t);
        return 0;
    }

    static float way(float s) {
        float x = Math.max(0, Math.min(STEPS - .001f, s / SECONDS * STEPS));
        int i = (int) x;
        return WAY[i] + (WAY[i + 1] - WAY[i]) * (x - i);
    }

    /** The second at which the eye reaches z. */
    static float when(float z) {
        float a = 0, b = SECONDS;
        for (int i = 0; i < 20; i++) { float m = (a + b) / 2; if (way(m) - D < z) a = m; else b = m; }
        return a;
    }

    // The path: straight to the hole, then winding between the gears, then straight at the face.
    private static float bend(float z) { return ease(100, 290, z) * ease(STOP - 15, STOP - 190, z); }
    private static float hole(float z) { return ease(-D, -70, z) * (1 - ease(105, 330, z)); }
    private static float px(float z) { return (float) (bend(z) * (75 * Math.sin(z * .0052) + 18 * Math.sin(z * .0101 + 1))) + HX * hole(z); }
    private static float py(float z) { return (float) (bend(z) * 50 * Math.sin(z * .0046 + 2.4)) + HY * hole(z); }

    // ---------- the eye ----------
    /** Puts the eye where it is after s seconds. */
    void look(float s) {
        float z = way(s), on = ease(420, 800, z);
        ez = z - D; ex = px(ez); ey = py(ez);
        yaw = (float) Math.atan2(px(ez + 230) - ex, 230) * .9f * on;
        pitch = (float) Math.atan2(py(ez + 230) - ey, 230) * .9f * on;
        roll = ease(100, 900, z) * ease(END, END - 800, z) * ((float) Math.sin(z * .0036 + .4) * .26f + .7f * yaw);
        cy = (float) Math.cos(yaw); sy = (float) Math.sin(yaw); cp = (float) Math.cos(pitch); sp = (float) Math.sin(pitch);
        cr = (float) Math.cos(roll); sr = (float) Math.sin(roll);
    }

    /** How far ahead something at this depth is. */
    float ahead(float z) { return z - ez; }

    /** The flat camera of the lock, for its pieces at this depth. */
    void flat(Gfx g, float z) {
        float k = D / Math.max(5, z - ez), x = -ex * k, y = (-85.5f - ey) * k;
        g.camS = k; g.camR = roll; g.camX = x * cr - y * sr; g.camY = x * sr + y * cr + 85.5f;
    }

    private void turn(float x, float y, float z, float[] o) {
        float a = x * cy - z * sy, b = x * sy + z * cy, d = y * cp - b * sp;
        o[2] = y * sp + b * cp;
        o[0] = a * cr - d * sr;
        o[1] = a * sr + d * cr;
    }

    // ---------- drawing ----------
    /** shine above 0 = a piece of the lock, in the same light as while it is locked, so nothing seems to switch on (Su). */
    private void begin(Gfx g, float glow, float shine) {
        prog = g.use("fly");
        GLES30.glUniform2f(prog.at("lg"), g.gx, g.gy);
        GLES30.glUniform1f(prog.at("glow"), glow);
        GLES30.glUniform1f(prog.at("al"), 1);
        GLES30.glUniform1f(prog.at("lock"), shine > 0 ? 1 + shine : 0);
    }

    /** One flat picture: middle, then its two half sides already turned by the eye in u and v. */
    private void sheet(Gfx g, float kind, float x, float y, float z, float shade) {
        turn(x - ex, y - ey, z - ez, c);
        if (c[2] + Math.abs(u[2]) + Math.abs(v[2]) < 14) return;
        GLES30.glUniform1f(prog.at("kind"), kind);
        GLES30.glUniform1f(prog.at("shade"), shade);
        GLES30.glUniform3f(prog.at("C"), c[0], c[1], c[2]);
        GLES30.glUniform3f(prog.at("U"), u[0], u[1], u[2]);
        GLES30.glUniform3f(prog.at("V"), v[0], v[1], v[2]);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void sides(float[] ax, float[] ay, float r, float a) {
        float k = (float) Math.cos(a) * r, n = (float) Math.sin(a) * r;
        turn(ax[0] * k + ay[0] * n, ax[1] * k + ay[1] * n, ax[2] * k + ay[2] * n, u);
        turn(ay[0] * k - ax[0] * n, ay[1] * k - ax[1] * n, ay[2] * k - ax[2] * n, v);
    }

    /** A gear with thickness: copies behind each other, more of them the nearer it is. */
    private void solid(Gfx g, String tex, float r, float x, float y, float z, float[] ax, float[] ay, float[] az, float thick, float a) {
        float dx = x - ex, dy = y - ey, dz = z - ez, far = (float) Math.sqrt(dx * dx + dy * dy + dz * dz), on = az[0] * dx + az[1] * dy + az[2] * dz;
        float side = on > 0 ? -1 : 1, near = Math.max(40, far - r * .7f), edge = 1 - Math.abs(on) / Math.max(1, far) * .7f;
        int n = Math.max(2, Math.min(16, Math.round(thick * 450 / near * edge / 1.8f)));
        sides(ax, ay, r, a);
        for (int i = 0; i < n; i++) {
            float k = (i / (n - 1f) - .5f) * thick * side;
            sheet(g, 0, x + az[0] * k, y + az[1] * k, z + az[2] * k, i == n - 1 ? 1 : .30f + .10f * i / n);
        }
    }

    private void picture(Gfx g, String t) {
        g.pictures(prog, "t", t);
        GLES30.glUniform2f(prog.at("tx"), 1f / g.wide(t), 1f / g.high(t));
    }

    /** Everything behind the lock, far to near; face = the picture of the next screen, or null while locked. */
    void maze(Gfx g, float s, String face) {
        begin(g, .35f, 0);
        for (Part t : parts) {
            float d = t.z - ez;
            if (d < -120 || d > 1500) continue;
            float mx = px(t.z) + t.x, my = py(t.z) + t.y;
            if (t.face) {
                if (face == null) continue;
                picture(g, face);
                turn(225, 0, 0, u); turn(0, 225, 0, v);
                sheet(g, 4, 0, 0, END, 1);
            } else if (t.shaft) {
                picture(g, "Ga");
                turn(9, 0, 0, u); turn((float) Math.sin(t.ax[0]) * 330, (float) Math.cos(t.ax[0]) * 330, 0, v);
                sheet(g, 3, mx, my, t.z, 1);
            } else {
                float n = Math.max(20, d);
                if (Math.hypot(mx - ex, my - ey) > ((n * .5f + t.r) * 1.25f + n * (Math.abs(yaw) + Math.abs(pitch))) * 1.35f) continue;
                float a = t.gap ? t.gapTurn + (s - t.pass) * SPIN * t.dir * 150 / t.r : s * SPIN * t.dir * 120 / t.r + t.z * .7f;
                picture(g, t.tex);
                if (d > 30 && d < 1000) { sides(t.ax, t.ay, t.r, a); sheet(g, 1, mx + g.gx * 16, my + g.gy * 16, t.z + 26, 1); }   // its shadow on what is behind
                solid(g, t.tex, t.r, mx, my, t.z, t.ax, t.ay, t.az, t.thick, a);
            }
        }
    }

    private static final float[] X = {1, 0, 0}, Y = {0, 1, 0}, Z = {0, 0, 1};

    /** The steel plate with the hole, thick enough to see that it is one. */
    void plate(Gfx g) {
        begin(g, .3f, .25f);
        picture(g, "plateh");
        solid(g, "plateh", 125, 0, 0, 77, X, Y, Z, 14, 0);
    }

    /** A gear of the lock seen from close by. */
    void near(Gfx g, String tex, float r, float x, float y, float z, float a, float see) {
        begin(g, .3f, .9f);
        picture(g, tex);
        GLES30.glUniform1f(prog.at("al"), see);
        sides(X, Y, r, a);
        sheet(g, 0, x, y, z + 3, .4f);
        sheet(g, 0, x, y, z + 1.5f, .4f);
        sheet(g, 0, x, y, z, 1);
    }

    /** How the big gear must turn on the way, so that the eye meets the middle of a gap between its 7 spokes. turnThen = where it would stand. */
    static float spokes(float turnThen) {
        double want = Math.atan2(HY + 70, HX + 33) - Math.toRadians(199.5), st = 2 * Math.PI / 7;
        return (float) ((((want - turnThen) % st) + st * 1.5) % st - st / 2);
    }
}
