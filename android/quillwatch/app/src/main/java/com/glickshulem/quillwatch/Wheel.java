package com.glickshulem.quillwatch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Book covers in a column that glides up and down: the one in the middle is big, the ones above and
 * below peek out smaller. pos is a float (2.4 = between book 2 and 3); it follows the bezel or finger
 * continuously, then settles on the nearest book.
 */
final class Wheel extends FrameLayout {
    interface Listener {
        void moved(float pos);          // every frame
        void settled(int index);        // came to rest on a book
        void tapped(int index);
        void held(int index);
    }

    private final float u;
    private final List<View> covers = new ArrayList<>();
    private float pos;
    private ValueAnimator anim;
    private Listener listener;
    private final int touchSlop;
    // layout, in design px (watch drawn 438 wide)
    static final float CX = 219, CY = 156, W = 134, H = 200, STEP = 200;

    Wheel(Context c, float u) {
        super(c);
        this.u = u;
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        setClipChildren(false);
    }

    void setListener(Listener l) { listener = l; }

    void setCovers(List<View> views, int start) {
        removeAllViews();
        covers.clear();
        covers.addAll(views);
        for (View v : views) addView(v, new LayoutParams(Math.round(W * u), Math.round(H * u)));
        pos = Math.max(0, Math.min(start, views.size() - 1));
        place();
    }

    int index() { return Math.round(pos); }
    float pos() { return pos; }

    private void place() {
        for (int i = 0; i < covers.size(); i++) {
            View v = covers.get(i);
            float off = i - pos, a = Math.abs(off);
            if (a > 1.8f) { v.setVisibility(INVISIBLE); continue; }
            v.setVisibility(VISIBLE);
            float scale = 1f - 0.38f * Math.min(1f, a);
            v.setScaleX(scale);
            v.setScaleY(scale);
            v.setAlpha(1f - 0.55f * Math.min(1f, a));
            v.setX((CX - W / 2) * u);
            // neighbours sit closer than a full step so they peek in from the top and bottom edges
            v.setY((CY - H / 2 + off * STEP) * u);
            v.setTranslationZ(-a);
        }
        if (listener != null) listener.moved(pos);
    }

    private void setPos(float p) {
        pos = Math.max(-0.3f, Math.min(covers.size() - 0.7f, p));
        place();
    }

    /** Bezel: every click (stop) = exactly one book, glides there; fast turns chain on. */
    private int stepTarget = -1;
    private long lastStep;
    void step(int dir) {
        long now = android.os.SystemClock.uptimeMillis();
        int from = (anim != null && stepTarget >= 0 && now - lastStep < 400) ? stepTarget : Math.round(pos);
        int t = Math.max(0, Math.min(covers.size() - 1, from + dir));
        lastStep = now;
        if (t == from && anim == null) return;
        stepTarget = t;
        removeCallbacks(settler);
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        glideTo(t);
    }

    /** Kept for old callers: a small move that settles. */
    void nudge(float books) {
        stopAnim();
        setPos(pos + books);
        removeCallbacks(settler);
        postDelayed(settler, 140);
    }

    private final Runnable settler = this::settle;

    void settle() {
        int target = Math.max(0, Math.min(covers.size() - 1, Math.round(pos)));
        glideTo(target);
    }

    void glideTo(int target) {
        stopAnim();
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration((long) (180 + 60 * Math.min(3f, Math.abs(target - pos))));
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> setPos((float) a.getAnimatedValue()));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled && listener != null) listener.settled(target); }
        });
        anim.start();
    }

    private void stopAnim() { if (anim != null) { anim.cancel(); anim = null; } }

    // ---- finger: drag up/down moves the column; tap middle = open; hold middle = download menu ----
    private float downY, downX, startPos, lastY;
    private long lastT;
    private float velocity;   // books per ms
    private boolean dragging, holdFired;
    private final Runnable holder = () -> { holdFired = true; if (listener != null && Math.abs(pos - Math.round(pos)) < .1f) listener.held(Math.round(pos)); };

    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                stopAnim();
                removeCallbacks(settler);
                downY = lastY = e.getY(); downX = e.getX(); startPos = pos; lastT = e.getEventTime();
                velocity = 0; dragging = false; holdFired = false;
                postDelayed(holder, 550);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = e.getY() - downY;
                if (!dragging && Math.abs(dy) > touchSlop) { dragging = true; removeCallbacks(holder); }
                if (dragging) {
                    long dt = Math.max(1, e.getEventTime() - lastT);
                    velocity = -(e.getY() - lastY) / (STEP * u) / dt;
                    lastY = e.getY(); lastT = e.getEventTime();
                    setPos(startPos - dy / (STEP * u));
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(holder);
                if (holdFired) return true;
                if (dragging) {
                    // a flick carries on a little, then lands on a book
                    float target = pos + velocity * 220;
                    glideTo(Math.max(0, Math.min(covers.size() - 1, Math.round(target))));
                } else {
                    float y = e.getY() / u;
                    int i = Math.round(pos);
                    if (y < CY - H / 2 - 10) glideTo(Math.max(0, i - 1));
                    else if (y > CY + H / 2 + 10 && y < CY + H / 2 + 70) { if (listener != null) listener.tapped(i); }
                    else if (y > CY + H / 2 + 70) glideTo(Math.min(covers.size() - 1, i + 1));
                    else if (listener != null) listener.tapped(i);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(holder);
                settle();
                return true;
        }
        return false;
    }
}
