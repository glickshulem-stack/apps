package com.glickshulem.soundlock;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.MediaMetadataRetriever;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One sound on the watch. Real ones are files in files/sounds; two samples show until the first real one arrives. */
final class Sound {
    final String id, name;
    final long ms;
    private final File file;        // null = a sample inside the app

    private Sound(String id, String name, File file, long ms) { this.id = id; this.name = name; this.file = file; this.ms = ms; }

    /** The samples inside the app stay. */
    boolean removable() { return file != null; }
    long bytes() { return file == null ? 0 : file.length(); }

    /** Takes it off the watch for good. */
    void remove(Context c) {
        if (file == null || !file.delete() && file.exists()) return;
        prefs(c).edit().remove("name_" + id).remove("sha_" + id).remove("ms_" + id).remove("pos_" + id).apply();
    }

    interface Source { void set(java.io.FileDescriptor f, long start, long length) throws IOException; }

    void open(Context c, Source s) throws IOException {
        if (file != null) {
            try (FileInputStream in = new FileInputStream(file)) { s.set(in.getFD(), 0, file.length()); }
        } else try (AssetFileDescriptor a = c.getAssets().openFd("samples/" + name + ".ogg")) {
            s.set(a.getFileDescriptor(), a.getStartOffset(), a.getLength());
        }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("sounds", Context.MODE_PRIVATE); }

    static List<Sound> all(Context c) {
        List<Sound> l = new ArrayList<>();
        File[] f = new File(c.getFilesDir(), "sounds").listFiles((d, n) -> !n.endsWith(".part"));
        if (f != null) {
            Arrays.sort(f, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File x : f) {
                int dot = x.getName().lastIndexOf('.');
                add(l, c, x.getName(), prefs(c).getString("name_" + x.getName(), dot > 0 ? x.getName().substring(0, dot) : x.getName()), x);
            }
        }
        if (l.isEmpty()) { add(l, c, "sample:Music box", "Music box", null); add(l, c, "sample:Ocean waves", "Ocean waves", null); }
        return l;
    }

    private static void add(List<Sound> l, Context c, String id, String name, File f) {
        long ms = prefs(c).getLong("ms_" + id, 0);
        if (ms <= 0) {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                new Sound(id, name, f, 0).open(c, r::setDataSource);
                ms = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                prefs(c).edit().putLong("ms_" + id, ms).apply();
            } catch (Exception e) { ms = 0; }
            try { r.release(); } catch (Exception e) { /* nothing to do */ }
        }
        l.add(new Sound(id, name, f, ms));
    }
}
