package com.glickshulem.soundlock;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Draws the brass lock (450 x 450 units, middle = 0,0, y down). The metal's shape and colour are ready-made
 * pictures in assets (made by the design files); light and shadows are worked out here from the watch's tilt.
 * It only draws while something moves.
 */
final class LockView extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Events { void opened(); void failed(String why); }

    // picture, radius, x, y, layer, turning direction
    private static final Object[][] GEARS = {
        {"Ga", 44, -33, -70, 2, 1}, {"Gc", 32, 35, -73, 2, -1}, {"Gf", 16, -86, -44, 3, -1}, {"Ge", 18, 78, -46, 3, 1},
        {"Gb", 13, 2, -103, 3, 1}, {"Gg", 30, -56, 66, 2, -1}, {"Gd", 38, 4, 76, 2, 1}, {"Gh", 26, 62, 66, 2, -1},
        {"Gf", 15, -88, 43, 3, 1}, {"Gb", 13, 88, 41, 3, 1}, {"Gc", 20, -34, 34, 1, 1}, {"Ge", 18, 40, 32, 1, -1}, {"Gh", 20, 38, -34, 1, 1}};
    private static final float STEP = (float) (Math.PI / 12);   // one number = 15 degrees
    private static final float W = 15;                          // spring: higher = snappier
    private static final float OPEN_S = 1.5f;

    private final Events events;
    // Written by the screen thread, read by the drawing thread.
    private final Object lock = new Object();
    private final float[] target = new float[4];                // dial, wheel 1, 2, 3
    private float tiltX = -.2f, tiltY = .5f;
    private long shakeAt, openAt;
    private boolean snap;

    // Drawing thread only.
    private final float[] x = new float[4], v = new float[4];
    private float gx = -.2f, gy = .5f;
    private long last;
    private boolean told;
    private int frames; private long movingNs;
    private volatile float fps;
    private final Map<String, int[]> tex = new HashMap<>();
    private Prog gear, dial, bridge, flat;
    private float camS = 1, camR, camX;

    LockView(Context c, Events e) {
        super(c);
        events = e;
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    // ---------- called from the screen ----------
    void show(Combo c) {
        synchronized (lock) { target[0] = c.dial; for (int i = 0; i < 3; i++) target[i + 1] = c.wheel[i]; }
        requestRender();
    }

    /** Which way is down, in screen directions; length 0 (lying flat) to 1 (upright). */
    void tilt(float dx, float dy) {
        dx *= .8f; dy *= .8f;
        float len = (float) Math.hypot(dx, dy);
        // Lying flat there would be no shadow at all, so keep a little light from the top left.
        if (len < .3f) { float k = 1 - len / .3f; dx += .2f * k; dy += .24f * k; }
        synchronized (lock) {
            if (Math.abs(dx - tiltX) + Math.abs(dy - tiltY) < .006f) return;
            tiltX = dx; tiltY = dy;
        }
        requestRender();
    }

    void shake() { synchronized (lock) { shakeAt = System.nanoTime(); } requestRender(); }
    void open() { synchronized (lock) { openAt = System.nanoTime(); told = false; } requestRender(); }
    /** Back to a closed lock at rest. */
    void close(Combo c) { synchronized (lock) { openAt = 0; shakeAt = 0; snap = true; } show(c); }
    /** Average frames a second while the lock was moving. */
    float fps() { return fps; }

    // ---------- drawing ----------
    @Override public void onSurfaceCreated(GL10 g, EGLConfig c) {
        try {
            tex.clear();
            String vs = text("quad.vert");
            gear = new Prog(vs, text("gear.frag")); dial = new Prog(vs, text("dial.frag"));
            bridge = new Prog(vs, text("bridge.frag")); flat = new Prog(vs, text("flat.frag"));
            for (String n : new String[] {"Ga", "Gb", "Gc", "Gd", "Ge", "Gf", "Gg", "Gh", "plate", "pointer"}) png(n, true, false);
            png("db", false, false); png("pb", false, false); png("wb", false, true);
            half("dn", 640, 640, false); half("pn", 364, 364, false); half("wn", 200, 1024, true);
            FloatBuffer q = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
            q.put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
            int[] b = new int[1];
            GLES30.glGenBuffers(1, b, 0);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b[0]);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, q, GLES30.GL_STATIC_DRAW);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0);
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glEnable(GLES30.GL_BLEND);
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
            int err = GLES30.glGetError();
            if (err != 0) throw new IllegalStateException("graphics error " + err);
        } catch (Exception e) {
            gear = null;
            String m = String.valueOf(e.getMessage());
            post(() -> events.failed(m));
        }
        last = 0;
    }

    @Override public void onSurfaceChanged(GL10 g, int w, int h) { GLES30.glViewport(0, 0, w, h); }

    @Override public void onDrawFrame(GL10 g) {
        GLES30.glClearColor(0, 0, 0, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (gear == null) return;
        long now = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min(.05f, (now - last) / 1e9f);
        float[] t = new float[4];
        float tx, ty; long sh, op; boolean sn, isTold;
        synchronized (lock) {
            System.arraycopy(target, 0, t, 0, 4);
            tx = tiltX; ty = tiltY; sh = shakeAt; op = openAt; sn = snap; snap = false; isTold = told;
        }
        if (sn) for (int i = 0; i < 4; i++) { x[i] = t[i]; v[i] = 0; }
        boolean moving = false;
        for (int s = 0; s < 8; s++) for (int i = 0; i < 4; i++) {   // clicks melt into one glide
            v[i] += (W * W * (t[i] - x[i]) - 2 * W * v[i]) * dt / 8;
            x[i] += v[i] * dt / 8;
        }
        for (int i = 0; i < 4; i++) {
            if (Math.abs(t[i] - x[i]) < .0015f && Math.abs(v[i]) < .01f) { x[i] = t[i]; v[i] = 0; } else moving = true;
        }
        if (moving && last != 0 && now - last < 200_000_000L) {
            movingNs += now - last;
            if (++frames >= 30) { fps = frames * 1e9f / movingNs; if (frames > 600) { frames = 0; movingNs = 0; } }
        }
        float k = 1 - (float) Math.exp(-dt * 12);
        gx += (tx - gx) * k; gy += (ty - gy) * k;
        boolean tilting = Math.abs(tx - gx) + Math.abs(ty - gy) > .003f;

        camS = 1; camR = 0; camX = 0;
        float fade = 0;
        boolean shaking = false, opening = false;
        if (sh != 0) {
            float s = (now - sh) / 1e9f;
            if (s < .6f) { shaking = true; camX = (float) (11 * Math.sin(s * 52) * Math.exp(-s * 6)); }
        }
        if (op != 0) {
            float u = Math.min(1, (now - op) / 1e9f / OPEN_S), e = u * u * (3 - 2 * u);
            camS = (float) Math.pow(9, e); camR = (float) Math.toRadians(e * 25);
            fade = Math.max(0, Math.min(1, (u - .55f) / .35f));
            opening = u < 1;
            if (!opening && !isTold) { synchronized (lock) { told = true; } post(events::opened); }
        }
        if (fade < 1) scene();
        if (fade > 0) {
            use(flat);
            GLES30.glUniform4f(flat.at("col"), .043f, .031f, .02f, fade);
            camS = 1; camR = 0; camX = 0;
            quad(flat, 0, 0, 230, 0, 0);
        }
        boolean more = moving || tilting || shaking || opening;
        last = more ? now : 0;
        if (more) requestRender();
    }

    private void scene() {
        float A = x[0] * STEP;
        use(gear);
        gear("plate", 0, 0, 125, 0, 0, .25f, .5f);
        for (int z = 1; z <= 3; z++) for (int shadow = 1; shadow >= 0; shadow--) {
            float h = shadow * (3 + z * 3);
            for (Object[] p : GEARS) if ((int) p[4] == z) {
                int r = (int) p[1];
                gear((String) p[0], (int) p[2] + gx * h, (int) p[3] + gy * h, r, A * (int) p[5] * 64f / r, shadow, shadow == 1 ? 0 : .9f, shadow == 1 ? 0 : .35f);
            }
        }
        bridge(gx * 15, gy * 15, 1);
        dial(gx * 11, gy * 11, A, 1);
        bridge(0, 0, 0);
        dial(0, 0, A, 0);
        use(flat);
        bind(0, "pointer");
        GLES30.glUniform1i(flat.at("t"), 0);
        GLES30.glUniform4f(flat.at("col"), 0, 0, 0, -1);
        quad(flat, 0, -203, 16, 0, 0);
    }

    private void gear(String t, float px, float py, float r, float a, float mode, float shine, float bump) {
        int[] i = bind(0, t);
        GLES30.glUniform1i(gear.at("t"), 0);
        GLES30.glUniform2f(gear.at("tx"), 1f / i[1], 1f / i[2]);
        GLES30.glUniform1f(gear.at("shine"), shine);
        GLES30.glUniform1f(gear.at("bump"), bump);
        quad(gear, px, py, r, a, mode);
    }

    private void bridge(float px, float py, float mode) {
        use(bridge);
        bind(0, "pn"); bind(1, "pb"); bind(2, "wn"); bind(3, "wb");
        GLES30.glUniform1i(bridge.at("n"), 0); GLES30.glUniform1i(bridge.at("b"), 1);
        GLES30.glUniform1i(bridge.at("s"), 2); GLES30.glUniform1i(bridge.at("b2"), 3);
        GLES30.glUniform3f(bridge.at("val"), wrap(-x[1]), wrap(-x[2]), wrap(-x[3]));
        quad(bridge, px, py, 128, 0, mode);
    }

    private void dial(float px, float py, float a, float mode) {
        use(dial);
        bind(0, "dn"); bind(1, "db");
        GLES30.glUniform1i(dial.at("n"), 0); GLES30.glUniform1i(dial.at("b"), 1);
        quad(dial, px, py, 225, a, mode);
    }

    private static float wrap(float n) { return n - (float) Math.floor(n / Combo.N) * Combo.N; }

    private void quad(Prog p, float px, float py, float r, float a, float mode) {
        GLES30.glUniform2f(p.at("pos"), px, py);
        GLES30.glUniform1f(p.at("sz"), r);
        GLES30.glUniform1f(p.at("ang"), a);
        GLES30.glUniform2f(p.at("lg"), gx, gy);
        GLES30.glUniform1f(p.at("mode"), mode);
        GLES30.glUniform4f(p.at("cam"), camS, camR, camX, 0);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    // ---------- pictures and shaders ----------
    private int[] bind(int unit, String name) {
        int[] t = tex.get(name);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0]);
        return t;
    }

    private void make(String name, int w, int h, boolean mips, boolean repeat) {
        int[] id = new int[1];
        GLES30.glGenTextures(1, id, 0);
        tex.put(name, new int[] {id[0], w, h});
        bind(0, name);
        int wrap = repeat ? GLES30.GL_REPEAT : GLES30.GL_CLAMP_TO_EDGE;
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, mips ? GLES30.GL_LINEAR_MIPMAP_LINEAR : GLES30.GL_LINEAR);
    }

    /** A picture whose see-through part must stay exactly as saved (it also carries shine). */
    private void png(String name, boolean mips, boolean repeat) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPremultiplied = false;
        o.inScaled = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        byte[] d = read(name + ".png");
        Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length, o);
        ByteBuffer px = ByteBuffer.allocateDirect(b.getByteCount()).order(ByteOrder.nativeOrder());
        b.copyPixelsToBuffer(px);
        px.position(0);
        make(name, b.getWidth(), b.getHeight(), mips, repeat);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, b.getWidth(), b.getHeight(), 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px);
        if (mips) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        b.recycle();
    }

    /** The shape of the metal: slope x, slope y, height, see-through, as half-size numbers. */
    private void half(String name, int w, int h, boolean repeat) throws IOException {
        byte[] d = read(name + ".bin");
        ByteBuffer px = ByteBuffer.allocateDirect(d.length).order(ByteOrder.nativeOrder());
        px.put(d).position(0);
        make(name, w, h, false, repeat);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, px);
    }

    private String text(String f) throws IOException { return new String(read(f), "UTF-8"); }

    private byte[] read(String f) throws IOException {
        AssetManager a = getContext().getAssets();
        try (InputStream in = a.open(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    private static void use(Prog p) { GLES30.glUseProgram(p.id); }

    private static final class Prog {
        final int id = GLES30.glCreateProgram();
        private final Map<String, Integer> at = new HashMap<>();

        Prog(String vs, String fs) {
            add(GLES30.GL_VERTEX_SHADER, vs);
            add(GLES30.GL_FRAGMENT_SHADER, fs);
            GLES30.glBindAttribLocation(id, 0, "q");
            GLES30.glLinkProgram(id);
            int[] ok = new int[1];
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException(GLES30.glGetProgramInfoLog(id));
        }

        private void add(int type, String src) {
            int s = GLES30.glCreateShader(type);
            GLES30.glShaderSource(s, src);
            GLES30.glCompileShader(s);
            int[] ok = new int[1];
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException(GLES30.glGetShaderInfoLog(s));
            GLES30.glAttachShader(id, s);
        }

        int at(String n) { return at.computeIfAbsent(n, k -> GLES30.glGetUniformLocation(id, k)); }
    }
}
