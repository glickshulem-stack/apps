package com.glickshulem.soundlock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES30;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Pictures, shaders and the one square everything is drawn with. The screen is 450 x 450 units, middle = 0,0, y down. */
final class Gfx {
    private final Context ctx;
    private final Map<String, int[]> tex = new HashMap<>();
    private final Map<String, Prog> progs = new HashMap<>();
    private final Map<String, byte[]> ahead = new ConcurrentHashMap<>();
    private String vs;
    /** Which way is down (light comes from the other side). */
    float gx = -.2f, gy = .5f;
    /** Camera: size, turn, shift x. */
    float camS = 1, camR, camX;

    Gfx(Context c) { ctx = c; }

    /** Forget everything: the graphics chip started fresh. */
    void begin() throws IOException {
        tex.clear();
        progs.clear();
        vs = new String(read("quad.vert"), "UTF-8");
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
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
    }

    void check() {
        int e = GLES30.glGetError();
        if (e != 0) throw new IllegalStateException("graphics error " + e);
    }

    // ---------- shaders ----------
    Prog use(String name) {
        Prog p = progs.get(name);
        if (p == null) {
            try { p = new Prog(vs, new String(read(name + ".frag"), "UTF-8")); } catch (IOException e) { throw new IllegalStateException(e); }
            progs.put(name, p);
        }
        GLES30.glUseProgram(p.id);
        return p;
    }

    void quad(Prog p, float x, float y, float r, float a, float mode) { quad(p, x, y, r, 1, 1, a, mode); }

    void quad(Prog p, float x, float y, float r, float w, float h, float a, float mode) {
        GLES30.glUniform2f(p.at("pos"), x, y);
        GLES30.glUniform2f(p.at("asp"), w, h);
        GLES30.glUniform1f(p.at("sz"), r);
        GLES30.glUniform1f(p.at("ang"), a);
        GLES30.glUniform2f(p.at("lg"), gx, gy);
        GLES30.glUniform1f(p.at("mode"), mode);
        GLES30.glUniform4f(p.at("cam"), camS, camR, camX, 0);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** Binds pictures to the shader's names: "n", "kn", "b", "kb" ... */
    void pictures(Prog p, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            bind(i / 2, pairs[i + 1]);
            GLES30.glUniform1i(p.at(pairs[i]), i / 2);
        }
    }

    /** A gear or the steel plate; mode 1 = only its shadow. */
    void gear(String t, float x, float y, float r, float a, boolean shadow, float shine, float bump) {
        Prog p = use("gear");
        pictures(p, "t", t);
        int[] i = tex.get(t);
        GLES30.glUniform2f(p.at("tx"), 1f / i[1], 1f / i[2]);
        GLES30.glUniform1f(p.at("shine"), shadow ? 0 : shine);
        GLES30.glUniform1f(p.at("bump"), shadow ? 0 : bump);
        quad(p, x, y, r, a, shadow ? 1 : 0);
    }

    /** gears: picture, radius, x, y, layer (higher = nearer), turning direction, start angle. */
    void gears(Object[][] all, float turn, float speed) {
        for (int z = 1; z <= 3; z++) for (int s = 1; s >= 0; s--) {
            float h = s * (3 + z * 3);
            for (Object[] g : all) if ((int) g[4] == z) {
                float r = (int) g[1];
                gear((String) g[0], (int) g[2] + gx * h, (int) g[3] + gy * h, r, (g.length > 6 ? (float) g[6] : 0) + turn * (int) g[5] * speed / r, s == 1, .9f, .35f);
            }
        }
    }

    /** Covers the screen with one colour. */
    void cover(float r, float g, float b, float a) {
        Prog p = use("flat");
        GLES30.glUniform4f(p.at("col"), r, g, b, a);
        float s = camS, t = camR, x = camX;
        camS = 1; camR = 0; camX = 0;
        quad(p, 0, 0, 230, 0, 0);
        camS = s; camR = t; camX = x;
    }

    /** A brass piece: middle, size, turn, how deep its words are, how solid. */
    void metal(Prog p, float x, float y, float w, float h, float a, float depth, float solid) {
        GLES30.glUniform2f(p.at("org"), x, y);
        GLES30.glUniform2f(p.at("ext"), w, h);
        GLES30.glUniform1f(p.at("dep"), depth);
        GLES30.glUniform1f(p.at("alpha"), solid);
        GLES30.glUniform3f(p.at("mc"), .80f, .83f, .88f);
        quad(p, x, y, w / 2, 1, h / w, a, 0);
    }

    /** Its shadow; buttons = only the raised buttons' part. */
    void metalShadow(String t, float x, float y, float w, float h, float a, boolean buttons, float solid) {
        Prog p = use("plate");
        pictures(p, "sh", t);
        GLES30.glUniform2f(p.at("ext"), w, h);
        GLES30.glUniform1f(p.at("alpha"), solid);
        quad(p, x, y, w / 2, 1, h / w, a, buttons ? 2 : 1);
    }

    // ---------- pictures ----------
    void bind(int unit, String name) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, load(name)[0]);
    }

    boolean has(String name) { return tex.containsKey(name); }

    void drop(String name) {
        int[] t = tex.remove(name);
        if (t != null) GLES30.glDeleteTextures(1, new int[] {t[0]}, 0);
    }

    private int[] load(String name) {
        int[] t = tex.get(name);
        if (t != null) return t;
        try {
            switch (name) {
                case "dn": case "kn": case "ln": case "en": case "hn": case "yn": case "tn": case "rn": case "qn": half(name, 640, 640); break;
                case "mn": half(name, 416, 104); break;
                case "cn": half(name, 128, 128); break;
                case "pn": half(name, 364, 364); break;
                case "wn": half(name, 200, 1024); break;
                case "vn": half(name, 105, 3600); break;
                default: png(name, name.length() > 2 || name.startsWith("G"));     // gears, steel plate and pointer get smaller copies
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
        return tex.get(name);
    }

    private void make(String name, int w, int h, boolean mips) {
        int[] id = new int[1];
        GLES30.glGenTextures(1, id, 0);
        tex.put(name, new int[] {id[0], w, h});
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0]);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        // The number wheels go round.
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, h > w * 2 ? GLES30.GL_REPEAT : GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, mips ? GLES30.GL_LINEAR_MIPMAP_LINEAR : GLES30.GL_LINEAR);
    }

    /** A picture whose see-through part must stay exactly as saved (it also carries shine). */
    private void png(String name, boolean mips) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPremultiplied = false;
        o.inScaled = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        byte[] d = take(name + ".png");
        Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length, o);
        ByteBuffer px = ByteBuffer.allocateDirect(b.getByteCount()).order(ByteOrder.nativeOrder());
        b.copyPixelsToBuffer(px);
        px.position(0);
        make(name, b.getWidth(), b.getHeight(), mips);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, b.getWidth(), b.getHeight(), 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px);
        if (mips) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        b.recycle();
    }

    /** The shape of the metal: slope x, slope y, height, see-through, as half-size numbers. */
    private void half(String name, int w, int h) throws IOException {
        byte[] d = take(name + ".bin");
        ByteBuffer px = ByteBuffer.allocateDirect(d.length).order(ByteOrder.nativeOrder());
        px.put(d).position(0);
        make(name, w, h, false);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, px);
    }

    /** Words drawn on the watch (an ALPHA_8 bitmap). */
    void put(String name, Bitmap b) {
        drop(name);
        int w = b.getWidth(), h = b.getHeight();
        ByteBuffer raw = ByteBuffer.allocateDirect(b.getByteCount());
        b.copyPixelsToBuffer(raw);
        make(name, w, h, true);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, b.getRowBytes());
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, w, h, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, raw.position(0));
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0);
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        b.recycle();
    }

    // ---------- files ----------
    /** Reads the later screens' files on another thread, so opening them doesn't stall. */
    void readAhead(String... files) {
        new Thread(() -> { for (String f : files) try { if (!ahead.containsKey(f)) ahead.put(f, read(f)); } catch (IOException e) { /* read again when needed */ } }).start();
    }

    private byte[] take(String f) throws IOException { byte[] d = ahead.remove(f); return d != null ? d : read(f); }

    private byte[] read(String f) throws IOException {
        try (InputStream in = ctx.getAssets().open(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    static final class Prog {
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
