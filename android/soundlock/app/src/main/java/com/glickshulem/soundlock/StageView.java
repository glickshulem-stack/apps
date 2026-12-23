package com.glickshulem.soundlock;

import android.content.Context;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Shows one scene at a time, with a short dark fade between them, lit by the watch's tilt. Draws only while something moves. */
final class StageView extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Failed { void failed(String why); }

    private final Failed failed;
    private final Gfx g;
    private float tiltX = -.2f, tiltY = .5f;
    private Scene next;
    private boolean cut;
    // Drawing thread only.
    private Scene now;
    private float dark = 1;
    private long last;
    private boolean broken;

    StageView(Context c, Failed f) {
        super(c);
        failed = f;
        g = new Gfx(c);
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    void go(Scene s) { synchronized (this) { next = s; } requestRender(); }
    /** At once, without a glimpse of what was there before (locking). */
    void cut(Scene s) { synchronized (this) { next = s; cut = true; } requestRender(); }

    /** Which way is down, in screen directions; length 0 (lying flat) to 1 (upright). */
    void tilt(float dx, float dy) {
        dx *= .8f; dy *= .8f;
        float len = (float) Math.hypot(dx, dy);
        // Lying flat there would be no shadow at all, so keep a little light from the top left.
        if (len < .3f) { float k = 1 - len / .3f; dx += .2f * k; dy += .24f * k; }
        synchronized (this) {
            if (Math.abs(dx - tiltX) + Math.abs(dy - tiltY) < .006f) return;
            tiltX = dx; tiltY = dy;
        }
        requestRender();
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig c) {
        broken = false;
        last = 0;
        try {
            g.begin();
            g.readAhead("ln.bin", "lb.png", "ls.png", "mn.bin", "mb.png", "cn.bin", "cb.png", "kn.bin", "kb.png", "vn.bin", "vb.png", "ks.png");
        } catch (Exception e) { fail(e); }
        if (now != null) now.enter(g);
    }

    private void fail(Exception e) {
        broken = true;
        String m = String.valueOf(e.getMessage());
        post(() -> failed.failed(m));
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) { GLES30.glViewport(0, 0, w, h); }

    @Override public void onDrawFrame(GL10 gl) {
        GLES30.glClearColor(0, 0, 0, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (broken) return;
        long t = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min(.05f, (t - last) / 1e9f), tx, ty;
        Scene to;
        boolean atOnce;
        synchronized (this) { tx = tiltX; ty = tiltY; to = next; atOnce = cut; cut = false; }
        if (to != now) {
            dark = Math.min(1, dark + dt / .16f);
            if (dark >= 1 || now == null || atOnce) { now = to; dark = 1; now.enter(g); }
        } else dark = Math.max(0, dark - dt / .28f);
        if (now == null) return;
        float k = 1 - (float) Math.exp(-dt * 12);
        g.gx += (tx - g.gx) * k; g.gy += (ty - g.gy) * k;
        boolean more = Math.abs(tx - g.gx) + Math.abs(ty - g.gy) > .003f;
        try {
            more |= now.draw(g, t, dt);
            if (dark > 0) g.cover(.043f, .031f, .02f, dark);
            if (last == 0) g.check();
        } catch (Exception e) { fail(e); return; }
        more |= dark > 0 || to != now;
        last = more ? t : 0;
        if (more) requestRender();
    }
}
