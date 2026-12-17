package com.glickshulem.quillwatch;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** One screen at a time on a black round face: join, My books, Player, Chapters, Sleep timer. */
public class MainActivity extends Activity {
    static boolean visible;
    static final int GOLD = 0xFFD4A64A, PILL = 0xFF1B1B1B, MUTED = 0xFF9A9A9A, TEXT = 0xFFEEEEEE;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private float u;                    // 1/438 of the screen width (the design was drawn at 438 px)
    private String screen = "";
    private ScrollView scroll;          // the list the bezel scrolls, if any
    private ListenableFuture<MediaController> ctrlFuture;
    private boolean busy;

    // player screen parts
    private TextView pChapter, pSleep;
    private Ring ring;
    private PlayButton playBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = getResources().getDisplayMetrics().widthPixels / 438f;
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        // newer watches send the back swipe here instead of onBackPressed: keep it inside the app
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        // connecting starts the player service (it stays only while playing)
        ctrlFuture = new MediaController.Builder(this, new SessionToken(this, new ComponentName(this, PlaybackService.class))).buildAsync();
        ctrlFuture.addListener(this::refreshScreen, getMainExecutor());
        Library.loadCached(this);
        startScreen();
    }

    @Override protected void onStop() {
        visible = false;
        main.removeCallbacks(tick);
        if (PlaybackService.inst != null) PlaybackService.inst.savePlace();
        MediaController.releaseFuture(ctrlFuture);
        if (PlaybackService.inst != null) PlaybackService.inst.appClosed();
        super.onStop();
    }

    // ---------- which screen to show ----------
    private void startScreen() {
        if (Net.prefs(this).getString("key", null) != null) {
            PlaybackService s = PlaybackService.inst;
            if ("player".equals(screen)) showPlayer();
            else showBooks();   // opening the app = My books, with pause/play next to the gear
            if (System.currentTimeMillis() - Library.fetchedAt > 15 * 60_000L) refreshBooks(false);
        } else if (Net.prefs(this).getBoolean("asked", false)) {
            showWaiting(null);
            checkApproval();
        } else showJoin(null);
    }

    private void refreshScreen() {
        if ("player".equals(screen)) updatePlayer();
        else updateHomePlay();
    }

    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (outputOver != null && outputOver.getParent() != null) { root.removeView(outputOver); outputOver = null; return; }
        switch (screen) {
            case "chapters": case "sleep": showPlayer(); break;
            case "settings": if ("player".equals(settingsFrom)) showPlayer(); else if ("series".equals(settingsFrom) && openSeries != null) showSeries(openSeries); else showBooks(); break;
            case "player": showBooks(); break;
            case "series": showBooks(); break;
            case "downloads": showSettings(); break;
            default: moveTaskToBack(true);   // stays in the watch's recent apps
        }
    }

    // ---------- join ----------
    private void showJoin(String error) {
        LinearLayout l = page("join", "Quillsong");
        l.addView(text("Listen to your Quillsong books on this watch.", 23, TEXT, true), wrap(330, 0, 18));
        l.addView(button("Ask to join", true, v -> {
            if (busy) return;
            busy = true;
            v.setAlpha(.5f);
            bg(() -> { Net.askToJoin(this); return null; }, r -> { busy = false; showWaiting(null); },
               e -> { busy = false; showJoin(e); });
        }), wrap(330, 80, 16));
        if (error != null) l.addView(text(error, 20, 0xFFE07070, true), wrap(320, 0, 12));
    }

    private void showWaiting(String error) {
        LinearLayout l = page("waiting", "Waiting");
        l.addView(text("Approve “" + Net.WATCH_NAME + "” in Studio › People or in the Recorder.", 22, TEXT, true), wrap(330, 0, 14));
        l.addView(button("Check again", true, v -> { v.setAlpha(.5f); checkApproval(); }), wrap(330, 80, 16));
        if (error != null) l.addView(text(error, 20, 0xFFE07070, true), wrap(320, 0, 12));
    }

    private void checkApproval() {
        bg(() -> Net.session(this), status -> {
            if ("approved".equals(status)) refreshBooks(true);
            else if ("declined".equals(status)) showWaiting("Su said no to this watch.");
            else if ("none".equals(status)) { Net.prefs(this).edit().putBoolean("asked", false).apply(); showJoin(null); }
            else showWaiting(null);
        }, e -> showWaiting(e));
    }

    // ---------- My books: one big cover at a time ----------
    private List<Library.Book> shelf;

    private boolean reloading, forceCovers;

    /** ⟳ on My books: fresh book list + every cover again from the website. */
    private void reloadAll() {
        if (reloading) return;
        reloading = true; forceCovers = true;
        if (wSub != null) wSub.setText("Updating books and covers\u2026");
        bg(() -> { Library.fetch(this); return null; }, r -> {
            reloading = false;
            if ("books".equals(screen)) showBooks();
            loadCovers();
        }, e -> {
            reloading = false;
            if ("books".equals(screen)) { showBooks(); if (wSub != null) wSub.setText("No internet \u2013 try again"); }
        });
    }

    private void refreshBooks(boolean show) {
        if (show) { LinearLayout l = page("books", "My books"); l.addView(text("Loading…", 22, MUTED, true), wrap(300, 0, 20)); }
        bg(() -> { Library.fetch(this); return null; }, r -> {
            if (show || "books".equals(screen)) showBooks();
            loadCovers();
        }, e -> { if (show || "books".equals(screen)) showBooksError(e); });
    }

    private void showBooksError(String e) {
        if (!Library.books.isEmpty()) { showBooks(); return; }
        LinearLayout l = page("books", "My books");
        l.addView(text(e, 20, 0xFFE07070, true), wrap(320, 0, 14));
        l.addView(button("Try again", false, v -> refreshBooks(true)), wrap(330, 76, 14));
    }

    private String openSeries;          // series id shown on the "series" screen

    // ---------- wheel list: middle book in a gold card with its cover, the others names only ----------
    static final class Entry {
        Library.Book book; String title, sub; Runnable open; boolean isSeries;
        Entry(Library.Book b, String t, String s, Runnable o) { book = b; title = t; sub = s; open = o; }
    }
    private List<Entry> wheel;
    private int sel;
    private ArcBar wheelBar;

    private void showBooks() {
        shelf = Library.sorted(this);
        PlaybackService s = PlaybackService.inst;
        String current = s != null && s.book != null ? s.book.id : Net.prefs(this).getString("last", null);
        List<Entry> list = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int at = 0;
        for (Library.Book b : shelf) {
            if (b.seriesId != null) {
                if (!seen.add(b.seriesId)) continue;
                List<Library.Book> parts = seriesParts(b.seriesId);
                if (parts.size() > 1) {
                    boolean here = false;
                    for (Library.Book x : parts) if (x.id.equals(current)) here = true;
                    if (here) at = list.size();
                    final String sid = b.seriesId;
                    Entry se = new Entry(parts.get(0), b.seriesTitle, (here ? "\u25B6 " : "") + "Series \u00B7 " + parts.size() + " books", () -> showSeries(sid));
                    se.isSeries = true;
                    list.add(se);
                    continue;
                }
            }
            if (b.id.equals(current)) at = list.size();
            list.add(new Entry(b, b.title, (b.id.equals(current) ? "\u25B6 " : "") + status(b), () -> openBook(b, -1)));
        }
        showWheel("books", "My books", list, "books".equals(screen) ? sel : at);
    }

    private List<Library.Book> seriesParts(String sid) {
        List<Library.Book> parts = new java.util.ArrayList<>();
        for (Library.Book x : Library.books) if (sid.equals(x.seriesId)) parts.add(x);
        java.util.Collections.sort(parts, (x, y) -> Integer.compare(x.seriesNum, y.seriesNum));
        return parts;
    }

    private void showSeries(String sid) {
        boolean again = "series".equals(screen) && sid.equals(openSeries);
        openSeries = sid;
        List<Library.Book> parts = seriesParts(sid);
        PlaybackService s = PlaybackService.inst;
        String current = s != null && s.book != null ? s.book.id : Net.prefs(this).getString("last", null);
        List<Entry> list = new java.util.ArrayList<>();
        int at = 0;
        for (Library.Book b : parts) {
            String name = b.title;
            if (b.seriesTitle != null && name.startsWith(b.seriesTitle) && name.length() > b.seriesTitle.length() + 2)
                name = name.substring(b.seriesTitle.length()).replaceAll("^[\\s:,.\\-\u2013\u2014]+", "");
            if (b.seriesNum > 0) name = b.seriesNum + ". " + name;
            boolean here = b.id.equals(current);
            if (here) at = list.size();
            list.add(new Entry(b, name, (here ? "\u25B6 " : "") + status(b), () -> openBook(b, -1)));
        }
        showWheel("series", parts.isEmpty() ? "Series" : parts.get(0).seriesTitle, list, again ? sel : at);
    }

    private Wheel wheelView;
    private TextView wTitle, wSub, wBadge;
    private View glow;

    private void showWheel(String name, String title, List<Entry> list, int start) {
        clear(name);
        wheel = list;
        sel = Math.max(0, Math.min(start, list.size() - 1));
        FrameLayout f = new FrameLayout(this);
        root.addView(f, new FrameLayout.LayoutParams(-1, -1));
        glow = new View(this);
        f.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        if (list.isEmpty()) {
            f.addView(text("No books yet.", 26, TEXT, true), at(0, 190, 438, -2));
        } else {
            wheelView = new Wheel(this, u);
            List<View> views = new java.util.ArrayList<>();
            for (Entry e : list) { View c = coverView(e.book, false); c.setTag("cover:" + e.book.id); views.add(c); }
            f.addView(wheelView, new FrameLayout.LayoutParams(-1, -1));
            wheelView.setListener(new Wheel.Listener() {
                @Override public void moved(float pos) { wheelMoved(pos); }
                @Override public void settled(int i) { sel = i; wheelSettled(); }
                @Override public void tapped(int i) { if (i >= 0 && i < wheel.size()) wheel.get(i).open.run(); }
                @Override public void held(int i) { holdMenu(i); }
            });
            wheelView.setCovers(views, sel);
        }
        f.addView(text(version(), 18, 0xFFBBBBBB, true), at(0, 14, 438, -2));
        if ("books".equals(name)) {
            TextView rl = circle("\u27F3", 24, v -> reloadAll());
            if (reloading) rl.setAlpha(.5f);
            f.addView(rl, at(197, 36, 44, 44));
        }
        if (!"My books".equals(title)) {
            TextView t = text(title, 20, GOLD, true);
            t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
            f.addView(t, at(110, 34, 218, -2));
        }
        wBadge = text("", 20, 0xFF2A1D10, true);
        GradientDrawable bd = new GradientDrawable(); bd.setShape(GradientDrawable.OVAL); bd.setColor(GOLD);
        wBadge.setBackground(bd);
        wBadge.setVisibility(View.GONE);
        f.addView(wBadge, at(262, 222, 40, 40));
        wTitle = text("", 28, TEXT, true);
        wTitle.setSingleLine(true);
        wTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        wTitle.setMarqueeRepeatLimit(-1);
        wTitle.setHorizontallyScrolling(true);
        f.addView(wTitle, at(60, 264, 318, -2));
        wSub = text("", 20, GOLD, true);
        wSub.setSingleLine(true);
        wSub.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(wSub, at(70, 302, 298, -2));
        View gear = circle("\u2699", 30, v -> showSettings());
        ((GradientDrawable) gear.getBackground()).setColor(0x99000000);
        String lastId = Net.prefs(this).getString("last", null);
        PlaybackService ps = PlaybackService.inst;
        if ((ps != null && ps.book != null) || lastId != null) {
            homePlay = new PlayButton(this);
            homePlay.setOnClickListener(v -> homeToggle());
            f.addView(homePlay, at(119, 350, 56, 56));
            updateHomePlay();
        }
        boolean three = homePlay != null;
        wDl = circle("\u2B07", 26, v -> dlTap());
        f.addView(wDl, at(three ? 191 : 155, 350, 56, 56));
        f.addView(gear, at(three ? 263 : 227, 350, 56, 56));
        wBar = new View(this);
        wBarFill = new View(this);
        GradientDrawable bb = new GradientDrawable(); bb.setCornerRadius(px(4)); bb.setColor(0xFF333333); wBar.setBackground(bb);
        GradientDrawable bf = new GradientDrawable(); bf.setCornerRadius(px(4)); bf.setColor(GOLD); wBarFill.setBackground(bf);
        f.addView(wBar, at(69, 334, 300, 8));
        f.addView(wBarFill, at(69, 334, 0, 8));
        wBar.setVisibility(View.GONE); wBarFill.setVisibility(View.GONE);
        wheelBar = new ArcBar(this);
        f.addView(wheelBar, new FrameLayout.LayoutParams(-1, -1));
        Downloads.onChange = () -> { if (wheel != null) wheelSettled(); };
        if (!list.isEmpty()) { wheelMoved(sel); wheelSettled(); }
        loadCovers();
    }

    private PlayButton homePlay;
    private View wDl, wBar, wBarFill;

    /** The books the ⬇ button acts on: a series row = all its books; a book = just that book. */
    private List<Library.Book> seriesOf(Library.Book b) {
        List<Library.Book> l = new java.util.ArrayList<>();
        if (b == null) return l;
        if (b.seriesId == null) { l.add(b); return l; }
        for (Library.Book x : Library.books) if (b.seriesId.equals(x.seriesId)) l.add(x);
        java.util.Collections.sort(l, (a, c) -> a.seriesNum - c.seriesNum);
        return l;
    }

    private boolean allSaved(List<Library.Book> l) { for (Library.Book b : l) if (!Downloads.isDownloaded(this, b)) return false; return !l.isEmpty(); }
    private boolean anyWaiting(List<Library.Book> l) { for (Library.Book b : l) if (Downloads.isWaiting(b.id)) return true; return false; }
    private long mb(List<Library.Book> l) { double d = 0; for (Library.Book b : l) d += b.duration(); return Math.round(d / 3600.0 * 43); }
    private String sizeText(long m) { return m >= 1000 ? String.format(java.util.Locale.US, "%.1f GB", m / 1000.0) : m + " MB"; }

    private void dlTap() {
        if (wheel == null || sel >= wheel.size()) return;
        Entry e = wheel.get(sel);
        List<Library.Book> series = seriesOf(e.book);
        List<Library.Book> one = new java.util.ArrayList<>();
        if (e.book != null) one.add(e.book);
        List<Library.Book> mine = e.isSeries ? series : one;
        if (anyWaiting(mine)) {   // ✕ = stop saving (books already finished stay)
            for (Library.Book b : mine) if (Downloads.isWaiting(b.id)) Downloads.remove(this, b.id);
            fillName(); return;
        }
        FrameLayout over = new FrameLayout(this);
        over.setBackgroundColor(0xF00F1626);
        over.setClickable(true);
        over.setOnClickListener(v -> root.removeView(over));
        over.addView(text("Save on watch", 26, GOLD, true), at(0, 48, 438, -2));
        int y = 100;
        if (series.size() > 1) {
            boolean saved = allSaved(series);
            over.addView(dlRow(saved ? "Remove whole series" : "Whole series", series.size() + " books \u00B7 about " + sizeText(mb(series)), true, v -> {
                root.removeView(over);
                for (Library.Book b : series) if (saved) Downloads.remove(this, b.id); else if (!Downloads.isDownloaded(this, b)) Downloads.add(this, b.id);
                fillName();
            }), at(54, y, 330, 76));
            y += 88;
        }
        if (!e.isSeries && e.book != null) {
            Library.Book b = e.book;
            boolean saved = Downloads.isDownloaded(this, b);
            over.addView(dlRow(saved ? "Remove this book" : "Just this book", (b.seriesNum > 0 ? "Book " + b.seriesNum + " \u00B7 " : "") + "about " + sizeText(mb(one)), series.size() <= 1, v -> {
                root.removeView(over);
                if (saved) Downloads.remove(this, b.id); else Downloads.add(this, b.id);
                fillName();
            }), at(54, y, 330, 76));
            y += 88;
        }
        over.addView(text("Saves the audio, then plays\nwithout internet", 18, MUTED, true), at(0, y + 8, 438, -2));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        outputOver = over;
    }

    private View dlRow(String title, String sub, boolean gold, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(24), 0, px(24), 0);
        GradientDrawable g = new GradientDrawable(); g.setCornerRadius(px(38)); g.setColor(0xFF172136);
        if (gold) g.setStroke(px(2), GOLD);
        row.setBackground(g);
        TextView t = text(title, 22, TEXT, false); t.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(t);
        row.addView(text(sub, 17, MUTED, false));
        row.setOnClickListener(click);
        return row;
    }

    private void updateHomePlay() {
        if (homePlay == null) return;
        PlaybackService s = PlaybackService.inst;
        homePlay.setPlaying(s != null && s.book != null && s.player.getPlayWhenReady() && s.player.getPlaybackState() != Player.STATE_ENDED);
    }

    /** Pause/play on My books: the book that was playing, without opening the player. */
    private void homeToggle() {
        PlaybackService s = PlaybackService.inst;
        if (s != null && s.book != null) {
            Player p = s.player;
            if (p.getPlayWhenReady()) { p.pause(); updateHomePlay(); }
            else askOutput(() -> { if (p.getPlaybackState() == Player.STATE_IDLE) p.prepare(); p.play(); updateHomePlay(); main.postDelayed(this::updateHomePlay, 800); });
            return;
        }
        String lastId = Net.prefs(this).getString("last", null);
        Library.Book b = lastId == null ? null : Library.find(lastId);
        if (b == null || s == null) return;
        askOutput(() -> {
            s.open(b, Net.prefs(this).getString("key", ""), -1, true);
            main.postDelayed(this::updateHomePlay, 800);
        });
    }

    // ---------- "Play on": watch speaker, headphones, or connect a new one ----------
    private void askOutput(Runnable play) {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        java.util.List<String> bt = new java.util.ArrayList<>();
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 /* BLE headset */ || t == 27 /* BLE speaker */) {
                String n = String.valueOf(d.getProductName());
                if (!bt.contains(n)) bt.add(n);
            }
        }
        FrameLayout over = new FrameLayout(this);
        over.setBackgroundColor(0xF00F1626);
        over.setClickable(true);
        over.addView(text("Play on", 26, GOLD, true), at(0, 44, 438, -2));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(list);
        over.addView(sv, at(54, 92, 330, 300));
        list.addView(button("\u231A Watch speaker", bt.isEmpty(), v -> {
            root.removeView(over);
            if (bt.isEmpty()) play.run(); else { openOutputSwitcher(); play.run(); }
        }), wrap(330, 76, 10));
        for (String n : bt) list.addView(button("\uD83C\uDFA7 " + n, true, v -> { root.removeView(over); play.run(); }), wrap(330, 76, 10));
        list.addView(button("\uFF0B Connect a device", false, v -> { root.removeView(over); openBluetooth(); }), wrap(330, 76, 10));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        outputOver = over;
    }
    private View outputOver;

    private void openBluetooth() {
        String[] acts = { "com.google.android.clockwork.settings.connectivity.bluetooth.ACTION_BLUETOOTH_SETTINGS", android.provider.Settings.ACTION_BLUETOOTH_SETTINGS };
        for (String a : acts) {
            try { startActivity(new android.content.Intent(a).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (Exception ignored) {}
        }
    }

    /** The watch's own "where to play" switcher (used to move sound back to the speaker). */
    private void openOutputSwitcher() {
        try {
            startActivity(new android.content.Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
                    .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", getPackageName())
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) { openBluetooth(); }
    }

    /** Every frame while gliding: side bar follows, the name fades out between books. */
    private void wheelMoved(float pos) {
        if (wheel == null || wheel.isEmpty() || wheelBar == null || wTitle == null) return;   // still being built
        wheelBar.setFraction(wheel.size() <= 1 ? 0 : Math.max(0, Math.min(1, pos / (wheel.size() - 1))), 1f / wheel.size());
        int i = Math.max(0, Math.min(wheel.size() - 1, Math.round(pos)));
        float a = 1f - Math.min(1f, Math.abs(pos - i) * 2.2f);
        if (i != sel) { sel = i; fillName(); }
        wTitle.setAlpha(a); wSub.setAlpha(a); wBadge.setAlpha(a);
    }

    private void wheelSettled() {
        if (wTitle == null || wheel == null || wheel.isEmpty()) return;
        fillName();
        wTitle.setSelected(true);   // starts the sideways scroll of a long name
        setGlow(wheel.get(sel).book);
    }

    private void fillName() {
        if (wheel == null || sel >= wheel.size()) return;
        Entry e = wheel.get(sel);
        wTitle.setText(e.title);
        String sub = e.sub;
        List<Library.Book> mine = new java.util.ArrayList<>();
        if (e.isSeries) mine = seriesOf(e.book); else if (e.book != null) mine.add(e.book);
        boolean saving = anyWaiting(mine);
        float frac = 0;
        if (saving) {
            int k = 0, n = mine.size(); Library.Book cur = null;
            for (int j = 0; j < n; j++) { Library.Book b = mine.get(j); if (b.id.equals(Downloads.current)) { cur = b; k = j + 1; } }
            float done = 0; for (Library.Book b : mine) if (Downloads.isDownloaded(this, b) && !Downloads.isWaiting(b.id)) done++;
            if (cur != null) {
                frac = (done + Downloads.progress) / n;
                sub = "\u2B07 Saving " + (n > 1 ? "book " + k + " of " + n + " \u00B7 " : "") + Math.round((n > 1 ? Downloads.progress : frac) * 100) + "%";
                if (Downloads.note != null && Downloads.note.length() > 0) sub = Downloads.note;
            } else { sub = "Waiting to save"; frac = done / n; }
        }
        wSub.setText(sub);
        if (wBar != null) {
            wBar.setVisibility(saving ? View.VISIBLE : View.GONE);
            wBarFill.setVisibility(saving ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams lp = wBarFill.getLayoutParams();
            lp.width = Math.max(1, Math.round(px(300) * frac)); wBarFill.setLayoutParams(lp);
        }
        if (wDl != null) ((TextView) wDl).setText(saving ? "\u2715" : "\u2B07");
        boolean saved = e.book != null && !e.isSeries && Downloads.isDownloaded(this, e.book);
        wBadge.setText("\u2B07");
        wBadge.setVisibility(saved ? View.VISIBLE : View.GONE);
    }

    /** Background glows in the colours of the middle book's cover; the edges stay dark. */
    private void setGlow(Library.Book b) {
        int c = 0xFF6A4A22;
        Bitmap bm = b == null ? null : coverBitmap(b.coverBook != null && coverFile(b.id).exists() ? b.id : b.id);
        if (bm != null) {
            Bitmap one = Bitmap.createScaledBitmap(bm, 1, 1, true);
            c = one.getPixel(0, 0);
        }
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.min(0.55f, Math.max(0.3f, hsv[2] * 0.75f));
        int mid = Color.HSVToColor(hsv);
        hsv[2] *= 0.25f;
        int edge = Color.HSVToColor(hsv);
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * .62f);
        g.setGradientCenter(.5f, .42f);
        g.setColors(new int[]{mid, edge, 0xFF000000});
        android.graphics.drawable.Drawable old = glow.getBackground();
        if (old == null) glow.setBackground(g);
        else {
            android.graphics.drawable.TransitionDrawable t = new android.graphics.drawable.TransitionDrawable(new android.graphics.drawable.Drawable[]{old, g});
            t.setCrossFadeEnabled(true);
            glow.setBackground(t);
            t.startTransition(350);
        }
    }

    /** Press and hold a cover: save the book on the watch, or remove it. */
    private void holdMenu(int i) {
        if (wheel == null || i >= wheel.size()) return;
        Entry e = wheel.get(i);
        if (e.isSeries || e.book == null) return;
        Library.Book b = e.book;
        boolean saved = Downloads.isDownloaded(this, b) || Downloads.isWaiting(b.id);
        FrameLayout over = new FrameLayout(this);
        over.setBackgroundColor(0xCC000000);
        over.setClickable(true);
        over.setOnClickListener(v -> root.removeView(over));
        TextView t = text(b.title, 24, TEXT, true);
        t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
        over.addView(t, at(60, 120, 318, -2));
        TextView go = button(saved ? "Remove from watch" : "\u2B07 Save on watch", true, v -> {
            root.removeView(over);
            if (saved) Downloads.remove(this, b.id); else Downloads.add(this, b.id);
            fillName();
        });
        over.addView(go, at(44, 200, 350, 80));
        TextView size = text(saved ? Math.round(Downloads.size(this, b.id) / 1048576.0) + " MB on the watch" : "About " + Math.round(b.duration() / 3600.0 * 43) + " MB", 20, MUTED, true);
        over.addView(size, at(60, 292, 318, -2));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---------- Downloads list (Settings) ----------
    private void showDownloads() {
        LinearLayout l = page("downloads", "Downloads");
        Downloads.onChange = () -> { if ("downloads".equals(screen)) { int y = scroll.getScrollY(); showDownloads(); scroll.post(() -> scroll.scrollTo(0, y)); } };
        boolean wifiOnly = Net.prefs(this).getBoolean("wifiOnly", false);
        l.addView(setting("Wi-Fi only", wifiOnly ? "On" : "Off", v -> {
            Net.prefs(this).edit().putBoolean("wifiOnly", !wifiOnly).apply(); showDownloads();
        }), wrap(370, 76, 10));
        if (Downloads.note.length() > 0) l.addView(text(Downloads.note, 18, 0xFFE0A070, true), wrap(330, 0, 6));
        for (Library.Book b : Library.sorted(this)) {
            String val;
            View.OnClickListener click;
            if (b.id.equals(Downloads.current)) { val = Math.round(Downloads.progress * 100) + "%"; click = v -> Downloads.remove(this, b.id); }
            else if (Downloads.isWaiting(b.id)) { val = "Waiting"; click = v -> Downloads.remove(this, b.id); }
            else if (Downloads.isDownloaded(this, b)) {
                val = "\u2713 " + Math.round(Downloads.size(this, b.id) / 1048576.0) + " MB";
                click = v -> { if (!b.id.equals(armed)) { armed = b.id; showDownloads(); return; } armed = null; Downloads.remove(this, b.id); };
                if (b.id.equals(armed)) val = "Tap to remove";
            } else { val = "\u2B07 Get"; click = v -> Downloads.add(this, b.id); }
            View r = setting(b.title, val, click);
            ((TextView) ((LinearLayout) r).getChildAt(0)).setSingleLine(true);
            ((TextView) ((LinearLayout) r).getChildAt(0)).setEllipsize(TextUtils.TruncateAt.END);
            ((TextView) ((LinearLayout) r).getChildAt(0)).setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * u);
            ((TextView) ((LinearLayout) r).getChildAt(1)).setTextSize(TypedValue.COMPLEX_UNIT_PX, 19 * u);
            l.addView(r, wrap(370, 76, 8));
        }
        l.addView(text("Saved books play without internet.", 18, MUTED, true), wrap(300, 0, 12));
    }
    private String armed;

    /** A book cover: the photo when we have it, else a leather-coloured cover with the title on it. */
    private View coverView(Library.Book b, boolean gold) {
        FrameLayout box = new FrameLayout(this);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF8A6430, 0xFF3D2B12});
        g.setCornerRadius(px(6));
        if (gold) g.setStroke(px(3), GOLD);
        box.setBackground(g);
        box.setPadding(gold ? px(3) : 0, gold ? px(3) : 0, gold ? px(3) : 0, gold ? px(3) : 0);
        Bitmap bm = coverBitmap(b.id);
        if (bm != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bm);
            iv.setClipToOutline(true);
            box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            TextView t = text(b.title, gold ? 17 : 11, 0xFFF3E7CF, true);
            t.setPadding(px(8), px(8), px(8), px(8));
            box.addView(t, new FrameLayout.LayoutParams(-1, -1));
        }
        return box;
    }

    private String status(Library.Book b) {
        if (Library.finished(this, b.id)) return "Finished";
        int ch = Library.savedChapter(this, b.id);
        if (ch < 0) return "Not started · " + hours(b.duration());
        double done = 0;
        for (Library.Chapter c : b.chapters) if (c.index < ch) done += c.duration;
        done += Library.savedPos(this, b.id) / 1000.0;
        int pct = b.duration() > 0 ? (int) Math.min(99, done * 100 / b.duration()) : 0;
        return "Ch " + (ch + 1) + " · " + pct + "%";
    }

    private static String hours(double s) {
        int m = (int) Math.round(s / 60);
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    private void openBook(Library.Book b, int chapter) {
        PlaybackService s = PlaybackService.inst;
        if (s == null) { main.postDelayed(() -> openBook(b, chapter), 300); return; }
        String k = Net.prefs(this).getString("key", "");
        askOutput(() -> openNow(b, chapter));
    }

    private void openNow(Library.Book b, int chapter) {
        PlaybackService s = PlaybackService.inst;
        if (s == null) return;
        String k = Net.prefs(this).getString("key", "");
        s.open(b, k, chapter, true);
        // a website key older than 10 days is renewed quietly for next time
        bg(() -> Net.key(this, false), r -> {}, e -> {});
        showPlayer();
    }

    // ---------- covers: fetched once, shrunk, kept on the watch ----------
    private File coverFile(String id) { return new File(new File(getFilesDir(), "covers2"), id.replaceAll("[^A-Za-z0-9._-]", "_") + ".jpg"); }

    private Bitmap coverBitmap(String id) {
        File f = coverFile(id);
        return f.exists() && f.length() > 0 ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    private boolean coversRunning;
    private void loadCovers() {
        if (coversRunning) return;
        final String k = Net.prefs(this).getString("key", null);
        if (k == null) return;
        coversRunning = true;
        final boolean force = forceCovers; forceCovers = false;
        final List<Library.Book> list = Library.sorted(this);
        new Thread(() -> {
            boolean any = false;
            for (Library.Book b : list) {
                File f = coverFile(b.id);
                if (b.cover == null) continue;
                // got it already; an empty file = the website had none, asked again after a day
                // the cover's name on the website; a new name = the cover was changed there
                File src = new File(f.getPath() + ".src");
                String want = b.coverBook + "/" + b.cover;
                String had = null;
                try { if (src.exists()) had = new String(java.nio.file.Files.readAllBytes(src.toPath()), "UTF-8"); } catch (Exception ignored) {}
                boolean same = want.equals(had);
                if (!force && same && f.exists() && (f.length() > 0 || System.currentTimeMillis() - f.lastModified() < 3600000L)) continue;
                try (FileOutputStream o2 = new FileOutputStream(src)) { o2.write(want.getBytes("UTF-8")); } catch (Exception ignored) {}
                try {
                    f.getParentFile().mkdirs();
                    byte[] data = Net.bytes(Net.fileUrl(k, b.coverBook, b.cover));
                    if (data == null) { if (!f.exists() || f.length() == 0) new FileOutputStream(f).close(); continue; }
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    o.inSampleSize = Math.max(1, Math.min(o.outWidth / 200, o.outHeight / 300));
                    o.inJustDecodeBounds = false;
                    Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (bm == null) { new FileOutputStream(f).close(); continue; }
                    Bitmap small = Bitmap.createScaledBitmap(bm, 200, 300, true);
                    try (FileOutputStream out = new FileOutputStream(f)) { small.compress(Bitmap.CompressFormat.JPEG, 85, out); }
                    any = true;
                } catch (Exception ignored) {}
            }
            final boolean redraw = any;
            main.post(() -> {
                coversRunning = false;
                if ((redraw || force) && "books".equals(screen)) showBooks();
                if (redraw && "series".equals(screen) && openSeries != null) showSeries(openSeries);
                if (redraw && "player".equals(screen)) showPlayer();
            });
        }).start();
    }

    // ---------- Player ----------
    private void showPlayer() {
        PlaybackService s = PlaybackService.inst;
        if (s == null || s.book == null) { showBooks(); return; }
        clear("player");
        FrameLayout f = new FrameLayout(this);
        root.addView(f, new FrameLayout.LayoutParams(-1, -1));
        ring = new Ring(this);
        f.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        f.addView(text(version(), 20, 0xFF8A8A8A, true), at(0, 14, 438, -2));
        View cover = coverView(s.book, false);
        cover.setTag("cover:" + s.book.id);
        cover.setOnClickListener(v -> showChapters());
        f.addView(cover, at(186, 44, 66, 96));
        pChapter = text("", 24, TEXT, true);
        pChapter.setSingleLine(true);
        pChapter.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(pChapter, at(54, 144, 330, -2));

        int skip = Net.prefs(this).getInt("skip", 15);
        f.addView(circle("\u21BA" + skip, 28, v -> { s.skip(-1); updatePlayer(); }), at(40, 190, 96, 96));
        playBtn = new PlayButton(this);
        playBtn.setOnClickListener(v -> {
            Player p = s.player;
            if (p.getPlayWhenReady()) { p.pause(); updatePlayer(); }
            else askOutput(() -> { if (p.getPlaybackState() == Player.STATE_ENDED) p.seekTo(0, 0); if (p.getPlaybackState() == Player.STATE_IDLE) p.prepare(); p.play(); updatePlayer(); });
        });
        f.addView(playBtn, at(157, 180, 124, 124));
        f.addView(circle("\u21BB" + skip, 28, v -> { s.skip(1); updatePlayer(); }), at(302, 190, 96, 96));
        f.addView(circle("\u263E", 30, v -> showSleep()), at(84, 316, 78, 78));
        pSleep = text("", 18, GOLD, true);
        f.addView(pSleep, at(63, 396, 120, -2));
        f.addView(circle("\u2630", 30, v -> showChapters()), at(180, 316, 78, 78));
        f.addView(circle("\u2699", 34, v -> showSettings()), at(276, 316, 78, 78));
        updatePlayer();
    }


    private final Runnable tick = () -> { if ("player".equals(screen) && visible) updatePlayer(); };

    private void updatePlayer() {
        main.removeCallbacks(tick);
        PlaybackService s = PlaybackService.inst;
        if (s == null || s.book == null || pChapter == null) return;
        Player p = s.player;
        int i = p.getCurrentMediaItemIndex();
        Library.Chapter c = i >= 0 && i < s.book.chapters.size() ? s.book.chapters.get(i) : null;
        long dur = p.getDuration();
        if (dur == androidx.media3.common.C.TIME_UNSET && c != null) dur = (long) (c.duration * 1000);
        long pos = Math.max(0, p.getCurrentPosition());
        if (c != null) pChapter.setText(c.title + (dur > 0 ? " \u00B7 " + clock(Math.max(0, dur - pos)) + " left" : ""));
        ring.setProgress(dur > 0 ? pos / (float) dur : 0);
        playBtn.setPlaying(p.getPlayWhenReady() && p.getPlaybackState() != Player.STATE_ENDED);
        if (s.sleepAt == PlaybackService.SLEEP_CHAPTER) pSleep.setText("end of ch.");
        else if (s.sleepAt > 0) pSleep.setText((int) Math.ceil((s.sleepAt - SystemClock.elapsedRealtime()) / 60000.0) + " min");
        else pSleep.setText("");
        // only while this screen is on: once a second when playing (the screen turning off stops it)
        if (visible) main.postDelayed(tick, p.isPlaying() ? 1000 : 3000);
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
    }

    // ---------- Chapters ----------
    private void showChapters() {
        PlaybackService s = PlaybackService.inst;
        if (s == null || s.book == null) { showBooks(); return; }
        LinearLayout l = page("chapters", "Chapters");
        if (s.returnAt != null) {
            View back = button("\u21A9 Back to where I was", true, v -> { s.goBackToSpot(); showPlayer(); });
            ((TextView) back).setTextColor(GOLD);
            l.addView(back, wrap(370, 76, 10));
        }
        int cur = s.player.getCurrentMediaItemIndex();
        View curRow = null;
        for (int i = 0; i < s.book.chapters.size(); i++) {
            Library.Chapter c = s.book.chapters.get(i);
            final int idx = c.index;
            View row = button(c.title, i == cur, v -> { s.rememberSpot(); openBook(s.book, idx); });
            ((TextView) row).setTextColor(i == cur ? GOLD : TEXT);
            l.addView(row, wrap(370, 76, 8));
            if (i == cur) curRow = row;
        }
        final View target = curRow;
        if (target != null) scroll.post(() -> scroll.scrollTo(0, Math.max(0, target.getTop() - px(150))));
    }

    // ---------- Sleep timer ----------
    private void showSleep() {
        PlaybackService s = PlaybackService.inst;
        if (s == null) { showBooks(); return; }
        LinearLayout l = page("sleep", "Sleep timer");
        String[] names = {"Off", "15 min", "30 min", "45 min", "60 min", "End of chapter"};
        int[] mins = {0, 15, 30, 45, 60, PlaybackService.SLEEP_CHAPTER};
        int chosen = Net.prefs(this).getInt("sleepPick", 0);
        if (s.sleepAt == 0) chosen = 0;
        for (int i = 0; i < names.length; i++) {
            final int m = mins[i];
            l.addView(button(names[i], m == chosen, v -> {
                s.setSleep(m);
                Net.prefs(this).edit().putInt("sleepPick", m).apply();
                showPlayer();
            }), wrap(370, 76, 8));
        }
    }

    // ---------- Settings ----------
    private String settingsFrom = "books";
    private boolean clearArmed;

    private void showSettings() {
        if (!"settings".equals(screen)) settingsFrom = screen;
        LinearLayout l = page("settings", "Settings");
        PlaybackService s = PlaybackService.inst;
        float sp = PlaybackService.speed(this);
        l.addView(setting("Speed", String.format(java.util.Locale.US, "%.2f\u00D7", sp).replace("0\u00D7", "\u00D7").replace(".0\u00D7", ".0\u00D7"), v -> {
            float[] steps = {0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f};
            int i = 0; while (i < steps.length && steps[i] <= sp + 0.01f) i++;
            float next = steps[i % steps.length];
            Net.prefs(this).edit().putFloat("speed", next).apply();
            if (PlaybackService.inst != null) PlaybackService.inst.player.setPlaybackSpeed(next);
            showSettings();
        }), wrap(370, 76, 10));
        int skip = Net.prefs(this).getInt("skip", 15);
        l.addView(setting("Skip", skip + " s", v -> {
            int next = skip == 10 ? 15 : skip == 15 ? 30 : 10;
            Net.prefs(this).edit().putInt("skip", next).apply();
            showSettings();
        }), wrap(370, 76, 8));
        if (s != null && s.book != null && s.book.voices.size() > 1) {
            final Library.Book b = s.book;
            l.addView(setting("Voice", Library.voiceName(b), v -> {
                int i = 0;
                for (int j = 0; j < b.voices.size(); j++) if (b.voices.get(j).chapters == b.chapters) i = j;
                Net.prefs(this).edit().putString("voice_" + b.id, b.voices.get((i + 1) % b.voices.size()).name).apply();
                s.switchVoice(Net.prefs(this).getString("key", ""));
                showSettings();
            }), wrap(370, 76, 8));
        }
        long mb = Math.round(PlaybackService.cacheBytes(this) / 1048576.0);
        l.addView(setting(clearArmed ? "Tap again to clear" : "Saved chapters", mb + " MB", v -> {
            if (!clearArmed) { clearArmed = true; showSettings(); main.postDelayed(() -> { if (clearArmed) { clearArmed = false; if ("settings".equals(screen)) showSettings(); } }, 4000); return; }
            clearArmed = false;
            PlaybackService.clearCache(this);
            showSettings();
        }), wrap(370, 76, 8));
        l.addView(setting("Downloads", "\u2B07", v -> showDownloads()), wrap(370, 76, 8));
        l.addView(button("Check for new books", false, v -> { v.setAlpha(.5f); refreshBooks(false); ((TextView) v).setText("Checking\u2026"); }), wrap(370, 76, 8));
        l.addView(text("Saved chapters play without downloading again.", 18, MUTED, true), wrap(300, 0, 12));
    }

    /** A settings row: name on the left, current value in gold on the right; tap to change. */
    private View setting(String name, String value, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(24), 0, px(24), 0);
        row.setBackground(pill(false));
        TextView n = text(name, 23, TEXT, false);
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(text(value, 23, GOLD, false));
        row.setOnClickListener(click);
        return row;
    }

    // ---------- bezel: scrolls lists, changes volume on the player ----------
    private float bezel;
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (("books".equals(screen) || "series".equals(screen)) && wheelView != null) {
                if (d != 0) wheelView.step(d > 0 ? 1 : -1);   // one bezel click = one book
            } else if ("player".equals(screen)) {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d < 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            } else if (scroll != null) {
                scroll.smoothScrollBy(0, Math.round(d * px(80)));
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ---------- swipe right = back ----------
    private float downX, downY;
    private boolean swiping;
    private int swipeDir;
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: downX = e.getX(); downY = e.getY(); swiping = false; break;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = Math.abs(e.getY() - downY);
                if (!swiping && dx > px(90) && dy < dx / 2) {
                    swipeDir = 0;
                    swiping = true;
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);
                    c.recycle();
                }
                if (swiping) return true;
                break;
            case MotionEvent.ACTION_UP:
                if (swiping) { swiping = false; goBack(); return true; }
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    // ---------- building blocks ----------
    private void clear(String name) {
        screen = name;
        homePlay = null; outputOver = null; wDl = null; wBar = null; wBarFill = null;
        wheel = null; wheelView = null; wheelBar = null; wTitle = null; Downloads.onChange = null;
        scroll = null;
        pChapter = null;
        main.removeCallbacks(tick);
        root.removeAllViews();
    }

    /** A scrolling round page: small version label, gold title, then the content. */
    private LinearLayout page(String name, String title) {
        clear(name);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(0, px(22), 0, px(110));
        l.addView(text(version(), 20, 0xFF8A8A8A, true));
        TextView t = text(title, 28, GOLD, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t, wrap(290, 0, 2));
        scroll.addView(l);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        // curved gold bar along the round edge on the right: where you are in the list
        final ArcBar bar = new ArcBar(this);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -1));
        final ScrollView sv = scroll;
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> bar.set(sv));
        sv.post(() -> bar.set(sv));
        scroll.requestFocus();
        return l;
    }

    private String version() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return "v" + v.replaceAll("\\.0$", "");
        } catch (Exception e) { return ""; }
    }

    private TextView text(String s, float size, int color, boolean center) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u);
        if (center) t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView button(String s, boolean selected, View.OnClickListener click) {
        TextView t = text(s, 24, TEXT, true);
        t.setBackground(pill(selected));
        t.setPadding(px(20), px(6), px(20), px(6));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setOnClickListener(click);
        return t;
    }

    private TextView circle(String s, float size, View.OnClickListener click) {
        TextView t = text(s, size, TEXT, true);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(PILL);
        t.setBackground(g);
        t.setOnClickListener(click);
        return t;
    }

    private GradientDrawable pill(boolean gold) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PILL);
        g.setCornerRadius(px(31));
        if (gold) g.setStroke(px(2), GOLD);
        return g;
    }

    private LinearLayout.LayoutParams wrap(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(w), h > 0 ? px(h) : ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = px(top);
        return p;
    }

    private FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(px(w), h > 0 ? px(h) : ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = px(x);
        p.topMargin = px(y);
        return p;
    }

    private int px(float v) { return Math.round(v * u); }

    private void toastText(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    interface Job<T> { T run() throws Exception; }
    interface Done<T> { void on(T t); }

    /** Runs network work on a short-lived thread, then comes back to the screen. */
    private <T> void bg(Job<T> job, Done<T> ok, Done<String> fail) {
        new Thread(() -> {
            try {
                T r = job.run();
                main.post(() -> { if (!isDestroyed()) ok.on(r); });
            } catch (Exception e) {
                String m = e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException
                        ? "No internet. Check Wi-Fi or Bluetooth." : (e.getMessage() == null ? "Something went wrong" : e.getMessage());
                main.post(() -> { if (!isDestroyed()) fail.on(m); });
            }
        }).start();
    }

    // ---------- drawn parts ----------
    /** Gold ring around the edge: how far into the chapter. */
    static final class Ring extends View {
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), gold = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress;
        Ring(Context c) {
            super(c);
            back.setStyle(Paint.Style.STROKE); back.setColor(0xFF222222);
            gold.setStyle(Paint.Style.STROKE); gold.setColor(GOLD); gold.setStrokeCap(Paint.Cap.ROUND);
        }
        void setProgress(float p) { if (Math.abs(p - progress) > 0.001f) { progress = p; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), sw = w * 6 / 438f;
            back.setStrokeWidth(sw); gold.setStrokeWidth(sw);
            RectF r = new RectF(sw, sw, w - sw, getHeight() - sw);
            c.drawOval(r, back);
            if (progress > 0) c.drawArc(r, -90, 360 * Math.min(1, progress), false, gold);
        }
    }

    /** Scroll position as an arc hugging the right edge of the round screen (track 40° tall, gold part sized to what's visible). */
    static final class ArcBar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), gold = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float start, sweep; private boolean show;
        ArcBar(Context c) {
            super(c);
            track.setStyle(Paint.Style.STROKE); track.setColor(0xFF333333); track.setStrokeCap(Paint.Cap.ROUND);
            gold.setStyle(Paint.Style.STROKE); gold.setColor(GOLD); gold.setStrokeCap(Paint.Cap.ROUND);
            setClickable(false);
        }
        void setFraction(float pos, float frac) {
            show = pos >= 0;
            if (show) { sweep = Math.max(10, 70 * frac); start = -35 + (70 - sweep) * pos; }
            invalidate();
        }
        void set(ScrollView sv) {
            View child = sv.getChildCount() > 0 ? sv.getChildAt(0) : null;
            int total = child == null ? 0 : child.getHeight(), seen = sv.getHeight();
            show = total > seen + 2;
            if (show) {
                float frac = seen / (float) total, pos = sv.getScrollY() / (float) (total - seen);
                sweep = Math.max(10, 70 * frac);
                start = -35 + (70 - sweep) * pos;
            }
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            if (!show) return;
            float w = getWidth(), sw = w * 8 / 438f, in = w * 10 / 438f;
            track.setStrokeWidth(sw); gold.setStrokeWidth(sw);
            RectF r = new RectF(in, in, w - in, getHeight() - in);
            c.drawArc(r, -35, 70, false, track);
            c.drawArc(r, start, sweep, false, gold);
        }
    }

    /** Big gold play / pause button. */
    static final class PlayButton extends View {
        private final Paint gold = new Paint(Paint.ANTI_ALIAS_FLAG), dark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing;
        PlayButton(Context c) { super(c); gold.setColor(GOLD); dark.setColor(Color.BLACK); }
        void setPlaying(boolean p) { if (p != playing) { playing = p; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            c.drawCircle(cx, cy, w / 2, gold);
            if (playing) {
                float bw = w * .1f, bh = h * .36f, gap = w * .07f;
                c.drawRect(cx - gap - bw, cy - bh / 2, cx - gap, cy + bh / 2, dark);
                c.drawRect(cx + gap, cy - bh / 2, cx + gap + bw, cy + bh / 2, dark);
            } else {
                Path p = new Path();
                float s = w * .2f;
                p.moveTo(cx - s * .7f, cy - s);
                p.lineTo(cx + s * 1.05f, cy);
                p.lineTo(cx - s * .7f, cy + s);
                p.close();
                c.drawPath(p, dark);
            }
        }
    }
}
