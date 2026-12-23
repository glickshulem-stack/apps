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

    /** One line, 360 x 50 units. */
    static Bitmap line(String s) {
        Bitmap b = Bitmap.createBitmap(720, 100, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 360);
        TextPaint p = pen(30, false);
        c.drawText(fit(p, s, 300, 24), 0, 9, p);
        return b;
    }

    /** The name and the time in the brass bar, whole screen. */
    static Bitmap bar(String name, String under) {
        Bitmap b = Bitmap.createBitmap(900, 900, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 450);
        TextPaint p = pen(39, true);
        c.drawText(fit(p, name, 310, 27), 0, under.isEmpty() ? 13 : 2, p);
        p = pen(23, true);
        c.drawText(under, 0, 35, p);
        return b;
    }

    /** The curved name plate and the middle button's sign, whole screen. */
    static Bitmap playing(String name, boolean playing) {
        Bitmap b = Bitmap.createBitmap(900, 900, Bitmap.Config.ALPHA_8);
        Canvas c = units(b, 450);
        TextPaint p = pen(30, true);
        p.setLetterSpacing(.04f);
        String s = fit(p, name, 196, 20);
        float r = 168 - p.getTextSize() * .34f;
        Path arc = new Path();
        arc.addArc(new RectF(-r, -r, r, r), 180, 180);
        c.drawTextOnPath(s, arc, 0, 0, p);
        if (playing) { c.drawRect(-18, 88, -5, 132, p); c.drawRect(5, 88, 18, 132, p); }
        else { Path t = new Path(); t.moveTo(-14, 86); t.lineTo(-14, 134); t.lineTo(25, 110); t.close(); c.drawPath(t, p); }
        return b;
    }

    /** Darker towards the rim. */
    static Bitmap rim() {
        Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ALPHA_8);
        java.nio.ByteBuffer d = java.nio.ByteBuffer.allocate(b.getRowBytes() * 128);
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
            double r = Math.hypot(x - 63.5, y - 63.5) / 64, k = Math.max(0, Math.min(1, (r - .30) / .70));
            d.put(y * b.getRowBytes() + x, (byte) (int) (255 * (.18 + .62 * k)));
        }
        b.copyPixelsFromBuffer(d);
        return b;
    }

    static String time(long ms) {
        long m = Math.round(ms / 60000.0), h = m / 60;
        if (ms < 60000) return Math.max(1, ms / 1000) + " sec";
        return h == 0 ? m + " min" : m % 60 == 0 ? h + " h" : h + " h " + m % 60 + " min";
    }
}
