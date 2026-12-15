package com.glickshulem.quillwatch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The website's book list, kept on the watch so the app opens without the network. */
final class Library {
    static final class Chapter {
        int index;          // position in the book's chapter list (counts pending chapters too)
        String title, audio;
        double duration;    // seconds
    }
    static final class Voice {
        String name;
        final List<Chapter> chapters = new ArrayList<>();
    }
    static final class Book {
        String id, title, author, cover, coverBook;   // cover file lives in folder coverBook (the book, or its series)
        int order;
        String seriesId, seriesTitle; int seriesNum;
        final List<Voice> voices = new ArrayList<>();
        List<Chapter> chapters = new ArrayList<>();   // the chosen voice's chapters that are ready to play
        double duration() { double d = 0; for (Chapter c : chapters) d += c.duration; return d; }
    }

    static List<Book> books = new ArrayList<>();
    static long fetchedAt;

    static File file(Context c) { return new File(c.getFilesDir(), "books.json"); }

    static void loadCached(Context c) {
        if (!books.isEmpty()) return;
        try {
            File f = file(c);
            if (f.exists()) { parse(c, new String(Files.readAllBytes(f.toPath()), "UTF-8")); fetchedAt = f.lastModified(); }
        } catch (Exception ignored) {}
    }

    /** Downloads the list (a few KB). Called when the app opens, at most every 15 minutes, or on Refresh. */
    static void fetch(Context c) throws Exception {
        String body = Net.books(c);
        parse(c, body);
        try (FileOutputStream o = new FileOutputStream(file(c))) { o.write(body.getBytes("UTF-8")); }
        fetchedAt = System.currentTimeMillis();
    }

    static void parse(Context ctx, String body) throws Exception {
        JSONArray a = new JSONObject(body).optJSONArray("books");
        List<Book> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject b = a.getJSONObject(i);
            Book k = new Book();
            k.id = b.getString("id");
            k.title = b.optString("title", k.id);
            k.author = b.optString("author", "");
            k.cover = b.isNull("cover") ? null : b.optString("cover", null);
            k.coverBook = k.id;
            JSONObject ser = b.optJSONObject("series");
            if (ser != null && ser.optString("id", "").length() > 0) { k.seriesId = ser.getString("id"); k.seriesTitle = ser.optString("title", k.seriesId); k.seriesNum = ser.optInt("number", 0); }
            if ((k.cover == null || k.cover.isEmpty()) && ser != null && !ser.isNull("cover")) { k.cover = ser.optString("cover", null); k.coverBook = ser.optString("id", k.id); }
            if (k.cover != null && k.cover.isEmpty()) k.cover = null;
            k.order = i;
            JSONArray vs = b.optJSONArray("voices");
            int nv = vs != null && vs.length() > 0 ? vs.length() : 1;
            for (int x = 0; x < nv; x++) {
                JSONObject v = vs != null && vs.length() > 0 ? vs.getJSONObject(x) : b;
                Voice voice = new Voice();
                voice.name = v.optString("name", v.optString("voice", ""));
                String path = v.optString("path", "");
                JSONArray cs = v.optJSONArray("chapters");
                for (int j = 0; cs != null && j < cs.length(); j++) {
                    JSONObject ch = cs.getJSONObject(j);
                    if (ch.optBoolean("pending") || !ch.has("audio")) continue;
                    Chapter c = new Chapter();
                    c.index = j;
                    c.title = ch.optString("title", "Chapter " + (j + 1));
                    c.audio = path + ch.getString("audio");
                    c.duration = ch.optDouble("duration", 0);
                    voice.chapters.add(c);
                }
                if (!voice.chapters.isEmpty()) k.voices.add(voice);
            }
            if (!k.voices.isEmpty()) { k.chapters = k.voices.get(0).chapters; out.add(k); }
        }
        for (Book k : out) applyVoice(ctx, k);
        books = out;
    }

    /** Picks the voice saved for this book (first voice if none). */
    static void applyVoice(Context c, Book b) {
        String name = Net.prefs(c).getString("voice_" + b.id, null);
        for (Voice v : b.voices) if (v.name.equals(name)) { b.chapters = v.chapters; return; }
        b.chapters = b.voices.get(0).chapters;
    }
    static String voiceName(Book b) {
        for (Voice v : b.voices) if (v.chapters == b.chapters) return v.name;
        return "";
    }

    static Book find(String id) {
        for (Book b : books) if (b.id.equals(id)) return b;
        return null;
    }

    /** Last listened first, then the website's order (newest added first). */
    static List<Book> sorted(Context c) {
        SharedPreferences p = Net.prefs(c);
        List<Book> l = new ArrayList<>(books);
        Collections.sort(l, (x, y) -> {
            long a = p.getLong("used_" + x.id, 0), b = p.getLong("used_" + y.id, 0);
            if (a != b) return Long.compare(b, a);
            return Integer.compare(x.order, y.order);
        });
        return l;
    }

    // ---- where the reader stopped in each book: chapter index (in book order) + ms ----
    static int savedChapter(Context c, String id) { return Net.prefs(c).getInt("ch_" + id, -1); }
    static long savedPos(Context c, String id) { return Net.prefs(c).getLong("pos_" + id, 0); }
    static boolean finished(Context c, String id) { return Net.prefs(c).getBoolean("done_" + id, false); }
    static void save(Context c, String id, int chapter, long ms, boolean done) {
        Net.prefs(c).edit().putInt("ch_" + id, chapter).putLong("pos_" + id, ms).putBoolean("done_" + id, done)
                .putLong("used_" + id, System.currentTimeMillis()).putString("last", id).apply();
    }
}
