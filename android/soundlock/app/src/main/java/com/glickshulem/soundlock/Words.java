package com.glickshulem.soundlock;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;

/** Draws names on the watch, so any name (Hebrew too) can be engraved. */
final class Words {
    private Words() { }

    private static TextPaint pen(float size, boolean bold) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xff000000);
        p.setTextSize(size);
        p.setTypeface(Typeface.create("serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    /** Smaller letters first, then "..." at the end. */
    private static String fit(TextPaint p, String s, float width, float smallest) {
        while (p.measureText(s) > width && p.getTextSize() > smallest) p.setTextSize(p.getTextSize() - 1);
        return TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString();
    }

    private static Canvas units(Bitmap b, float w) {
        Canvas c = new Canvas(b);
        float k = b.getWidth() / w;
        c.translate(b.getWidth() / 2f, b.getHeight() / 2f);
        c.scale(k, k);
        return c;
    }

    /** A name on a small plate, 292.5 x 73 units. */
    static Bitmap plate(String s) {
        Bitmap b = Bitmap.createBitmap(640, 160, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 292.5f);
        TextPaint p = pen(25, true);
        c.drawText(fit(p, s, 204, 19), 0, 9, p);
        return b;
    }

    /** The last sound and how much is left, beside a play sign, on a small plate. */
    static Bitmap left(String name, String under) {
        Bitmap b = Bitmap.createBitmap(640, 160, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 292.5f);
        TextPaint p = pen(24, true);
        c.drawText(fit(p, name, 168, 19), 10, 1, p);
        p = pen(17, true);
        c.drawText(under, 10, 20, p);
        Path t = new Path(); t.moveTo(-102, -12); t.lineTo(-102, 12); t.lineTo(-82, 0); t.close(); c.drawPath(t, p);
        return b;
    }

    /** The name and the time in the brass bar, whole screen. */
    static Bitmap bar(String name, String under) {
        Bitmap b = Bitmap.createBitmap(900, 900, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 450);
        TextPaint p = pen(40, true);
        c.drawText(fit(p, name, 310, 27), 0, under.isEmpty() ? 13 : 3, p);
        p = pen(22, true);
        c.drawText(under, 0, 32, p);
        return b;
    }

    /** The curved name plate and the middle button's sign, whole screen. */
    static Bitmap playing(String name, boolean playing) {
        Bitmap b = Bitmap.createBitmap(900, 900, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 450);
        TextPaint p = arc(c, name);
        if (playing) { c.drawRect(-18, 88, -5, 132, p); c.drawRect(5, 88, 18, 132, p); }
        else { Path t = new Path(); t.moveTo(-14, 86); t.lineTo(-14, 134); t.lineTo(25, 110); t.close(); c.drawPath(t, p); }
        return b;
    }

    /** The curved plate at the top. */
    private static TextPaint arc(Canvas c, String s) {
        TextPaint p = pen(30, true);
        p.setLetterSpacing(.04f);
        s = fit(p, s, 196, 20);
        float r = 168 - p.getTextSize() * .34f;
        Path arc = new Path();
        arc.addArc(new RectF(-r, -r, r, r), 180, 180);
        c.drawTextOnPath(s, arc, 0, 0, p);
        return p;
    }

    /** One line on a plate: text, middle x, baseline y, letter size, widest. "X" with size 0 = the cancel cross. */
    static final class Line {
        final String s; final float x, y, size, wide;
        Line(String s, float x, float y, float size, float wide) { this.s = s; this.x = x; this.y = y; this.size = size; this.wide = wide; }
    }

    /** All words of one screen. */
    static Bitmap panel(String title, Line... lines) {
        Bitmap b = Bitmap.createBitmap(900, 900, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 450);
        arc(c, title);
        for (Line l : lines) {
            TextPaint p = pen(l.size, true);
            if (l.size == 0) {
                p.setStrokeWidth(10); p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(l.x - 15, l.y - 15, l.x + 15, l.y + 15, p);
                c.drawLine(l.x - 15, l.y + 15, l.x + 15, l.y - 15, p);
            } else c.drawText(fit(p, l.s, l.wide, l.size * .7f), l.x, l.y, p);
        }
        return b;
    }

    static String time(long ms) {
        long m = Math.round(ms / 60000.0), h = m / 60;
        if (ms < 60000) return Math.max(1, ms / 1000) + " sec";
        return h == 0 ? m + " min" : m % 60 == 0 ? h + " h" : h + " h " + m % 60 + " min";
    }
}
