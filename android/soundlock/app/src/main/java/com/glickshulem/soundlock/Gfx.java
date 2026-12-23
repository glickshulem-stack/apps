package com.glickshulem.soundlock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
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
    /** Camera: size, turn, shift. */
    float camS = 1, camR, camX, camY;
    /** Screen size in dots. */
    private int screenW, screenH;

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

    void size(int w, int h) { screenW = w; screenH = h; GLES30.glViewport(0, 0, w, h); }

    void check() {
        int e = GLES30.glGetError();
        if (e != 0) throw new IllegalStateException("graphics error " + e);
    }

    // ---------- shaders ----------
    Prog use(String name) {
        Prog p = progs.get(name);
        if (p == null) {
            try { p = new Prog(name.equals("fly") ? new String(read("fly.vert"), "UTF-8") : vs, new String(read(name + ".frag"), "UTF-8")); } catch (IOException e) { throw new IllegalStateException(e); }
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
        GLES30.glUniform4f(p.at("cam"), camS, camR, camX, camY);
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
    void gear(String t, float x, float y, float r, float a, boolean shadow, float shine, float bump) { gear(t, x, y, r, a, shadow, shine, bump, 1); }

    void gear(String t, float x, float y, float r, float a, boolean shadow, float shine, float bump, float solid) {
        Prog p = use("gear");
        pictures(p, "t", t);
        int[] i = tex.get(t);
        GLES30.glUniform2f(p.at("tx"), 1f / i[1], 1f / i[2]);
        GLES30.glUniform1f(p.at("shine"), shadow ? 0 : shine);
        GLES30.glUniform1f(p.at("bump"), shadow ? 0 : bump);
        GLES30.glUniform1f(p.at("al"), solid);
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
        float s = camS, t = camR, x = camX, y = camY;
        still();
        quad(p, 0, 0, 230, 0, 0);
        camS = s; camR = t; camX = x; camY = y;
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

    void still() { camS = 1; camR = 0; camX = 0; camY = 0; }

    // ---------- drawing into a picture ----------
    /** Draws into the picture instead of on the screen, until onScreen(). smaller = it will also be seen from far away. */
    void into(String name, int side, boolean smaller, float r, float g, float b) {
        int[] t = tex.get(name);
        if (t == null || t[1] != side) {
            drop(name);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
            make(name, side, side, smaller);
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, smaller ? 32 - Integer.numberOfLeadingZeros(side) : 1, GLES30.GL_RGB8, side, side);
            t = tex.get(name);
        }
        int[] f = new int[1];
        GLES30.glGenFramebuffers(1, f, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0]);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, t[0], 0);
        target = f[0];
        GLES30.glViewport(0, 0, side, side);
        GLES30.glClearColor(r, g, b, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
    }
    private int target;

    void onScreen(String name, boolean smaller) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glDeleteFramebuffers(1, new int[] {target}, 0);
        GLES30.glViewport(0, 0, screenW, screenH);
        if (smaller) { bind(0, name); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D); }
    }

    /** Fills the screen with a picture made by into(); those are upside down. */
    void fill(String name) {
        Prog p = use("flat");
        pictures(p, "t", name);
        GLES30.glUniform4f(p.at("col"), 0, 0, 0, -1);
        still();
        quad(p, 0, 0, 225, 1, -1, 0, 0);
    }

    float wide(String name) { load(name); return tex.get(name)[1]; }
    float high(String name) { load(name); return tex.get(name)[2]; }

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
                case "plateh": holed(name); break;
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

    /** The steel plate with a round brass-lined hole: the way in (Flight). */
    private void holed(String name) throws IOException {
        int n = 1000;
        float k = n / 250f, x = (125 + Flight.HX) * k, y = (125 + Flight.HY) * k, r = 17 * k;
        byte[] d = take("plate.png");
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        Bitmap in = BitmapFactory.decodeByteArray(d, 0, d.length, o), b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(in, null, new RectF(0, 0, n, n), p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xff120d08); p.setStrokeWidth(6.8f * k); c.drawCircle(x, y, r + 2.6f * k, p);
        p.setShader(new LinearGradient(x - r, y - r, x + r, y + r, new int[] {0xff6b4d22, 0xffc89b52, 0xff7a5826}, null, Shader.TileMode.CLAMP));
        p.setStrokeWidth(4.8f * k); c.drawCircle(x, y, r + 2.6f * k, p);
        p.setShader(null);
        p.setColor(0x8cffe2a0); p.setStrokeWidth(.5f * k); c.drawCircle(x, y, r + 4.4f * k, p);
        p.setColor(0xcc1e1206); p.setStrokeWidth(k); c.drawCircle(x, y, r + .4f * k, p);
        p.setStyle(Paint.Style.FILL);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(x, y, r, p);
        ByteBuffer px = ByteBuffer.allocateDirect(b.getByteCount()).order(ByteOrder.nativeOrder());
        b.copyPixelsToBuffer(px);
        px.position(0);
        make(name, n, n, true);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, n, n, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px);
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        in.recycle();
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
