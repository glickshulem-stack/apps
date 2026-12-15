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
    static final class Book {
        String id, title, author, cover;
        int order;
        final List<Chapter> chapters = new ArrayList<>();   // only chapters that are ready to play
        double duration() { double d = 0; for (Chapter c : chapters) d += c.duration; return d; }
    }

    static List<Book> books = new ArrayList<>();
    static long fetchedAt;

    static File file(Context c) { return new File(c.getFilesDir(), "books.json"); }

    static void loadCached(Context c) {
        if (!books.isEmpty()) return;
        try {
            File f = file(c);
            if (f.exists()) { parse(new String(Files.readAllBytes(f.toPath()), "UTF-8")); fetchedAt = f.lastModified(); }
        } catch (Exception ignored) {}
    }

    /** Downloads the list (a few KB). Called when the app opens, at most every 15 minutes, or on Refresh. */
    static void fetch(Context c) throws Exception {
        String body = Net.books(c);
        parse(body);
        try (FileOutputStream o = new FileOutputStream(file(c))) { o.write(body.getBytes("UTF-8")); }
        fetchedAt = System.currentTimeMillis();
    }

    static void parse(String body) throws Exception {
        JSONArray a = new JSONObject(body).optJSONArray("books");
        List<Book> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject b = a.getJSONObject(i);
            Book k = new Book();
            k.id = b.getString("id");
            k.title = b.optString("title", k.id);
            k.author = b.optString("author", "");
            k.cover = b.isNull("cover") ? null : b.optString("cover", null);
            k.order = i;
            JSONArray vs = b.optJSONArray("voices");
            JSONObject v = vs != null && vs.length() > 0 ? vs.getJSONObject(0) : b;   // first voice = the website's default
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
                k.chapters.add(c);
            }
            if (!k.chapters.isEmpty()) out.add(k);
        }
        books = out;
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
