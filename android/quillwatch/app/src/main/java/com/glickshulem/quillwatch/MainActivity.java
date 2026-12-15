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
    private TextView pChapter, pLeft, pSleep;
    private Ring ring;
    private PlayButton playBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = getResources().getDisplayMetrics().widthPixels / 438f;
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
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
            if ("player".equals(screen) || (s != null && s.book != null && s.player.isPlaying())) showPlayer();
            else showBooks();
            if (System.currentTimeMillis() - Library.fetchedAt > 15 * 60_000L) refreshBooks(false);
        } else if (Net.prefs(this).getBoolean("asked", false)) {
            showWaiting(null);
            checkApproval();
        } else showJoin(null);
    }

    private void refreshScreen() {
        if ("player".equals(screen)) updatePlayer();
    }

    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        switch (screen) {
            case "chapters": case "sleep": showPlayer(); break;
            case "player": showBooks(); break;
            default: finish();
        }
    }

    // ---------- join ----------
    private void showJoin(String error) {
        LinearLayout l = page("join", "Quillsong");
        l.addView(text("Listen to your Quillsong books on this watch.", 17, TEXT, true), wrap(330, 0, 18));
        l.addView(button("Ask to join", true, v -> {
            if (busy) return;
            busy = true;
            v.setAlpha(.5f);
            bg(() -> { Net.askToJoin(this); return null; }, r -> { busy = false; showWaiting(null); },
               e -> { busy = false; showJoin(e); });
        }), wrap(300, 70, 16));
        if (error != null) l.addView(text(error, 14, 0xFFE07070, true), wrap(320, 0, 12));
    }

    private void showWaiting(String error) {
        LinearLayout l = page("waiting", "Waiting");
        l.addView(text("Approve “" + Net.WATCH_NAME + "” in Studio › People or in the Recorder.", 16, TEXT, true), wrap(330, 0, 14));
        l.addView(button("Check again", true, v -> { v.setAlpha(.5f); checkApproval(); }), wrap(300, 70, 16));
        if (error != null) l.addView(text(error, 14, 0xFFE07070, true), wrap(320, 0, 12));
    }

    private void checkApproval() {
        bg(() -> Net.session(this), status -> {
            if ("approved".equals(status)) refreshBooks(true);
            else if ("declined".equals(status)) showWaiting("Su said no to this watch.");
            else if ("none".equals(status)) { Net.prefs(this).edit().putBoolean("asked", false).apply(); showJoin(null); }
            else showWaiting(null);
        }, e -> showWaiting(e));
    }

    // ---------- My books ----------
    private void refreshBooks(boolean show) {
        if (show) { LinearLayout l = page("books", "My books"); l.addView(text("Loading…", 16, MUTED, true), wrap(300, 0, 20)); }
        bg(() -> { Library.fetch(this); return null; }, r -> {
            if (show || "books".equals(screen)) showBooks();
            loadCovers();
        }, e -> { if (show || "books".equals(screen)) showBooksError(e); });
    }

    private void showBooksError(String e) {
        if (!Library.books.isEmpty()) { showBooks(); return; }
        LinearLayout l = page("books", "My books");
        l.addView(text(e, 15, 0xFFE07070, true), wrap(320, 0, 14));
        l.addView(button("Try again", false, v -> refreshBooks(true)), wrap(300, 62, 14));
    }

    private void showBooks() {
        LinearLayout l = page("books", "My books");
        List<Library.Book> list = Library.sorted(this);
        if (list.isEmpty()) l.addView(text("No books yet.", 16, MUTED, true), wrap(300, 0, 16));
        boolean first = true;
        for (Library.Book b : list) {
            l.addView(bookRow(b, first), wrap(330, 0, first ? 10 : 8));
            first = false;
        }
        l.addView(button("Refresh list", false, v -> { v.setAlpha(.5f); refreshBooks(false); }), wrap(240, 54, 18));
        loadCovers();
    }

    private View bookRow(Library.Book b, boolean highlight) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), px(8), px(18), px(8));
        row.setMinimumHeight(px(62));
        row.setBackground(pill(highlight));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setTag("cover:" + b.id);
        Bitmap bm = coverBitmap(b.id);
        if (bm != null) cover.setImageBitmap(bm);
        else { GradientDrawable g = new GradientDrawable(); g.setColor(0xFF5A4322); g.setCornerRadius(px(4)); cover.setBackground(g); }
        row.addView(cover, new LinearLayout.LayoutParams(px(36), px(48)));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(b.title, 18, TEXT, false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(title);
        t.addView(text(status(b), 14, MUTED, false));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tp.leftMargin = px(14);
        row.addView(t, tp);
        row.setOnClickListener(v -> openBook(b, -1));
        return row;
    }

    private String status(Library.Book b) {
        if (Library.finished(this, b.id)) return "Finished";
        int ch = Library.savedChapter(this, b.id);
        if (ch < 0) return "Not started · " + hours(b.duration());
        double done = 0;
        for (Library.Chapter c : b.chapters) if (c.index < ch) done += c.duration;
        done += Library.savedPos(this, b.id) / 1000.0;
        int pct = b.duration() > 0 ? (int) Math.min(99, done * 100 / b.duration()) : 0;
        return "Ch " + (ch + 1) + " · " + pct + "% · Continue";
    }

    private static String hours(double s) {
        int m = (int) Math.round(s / 60);
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    private void openBook(Library.Book b, int chapter) {
        PlaybackService s = PlaybackService.inst;
        if (s == null) { toastText("Starting…"); main.postDelayed(() -> openBook(b, chapter), 300); return; }
        String k = Net.prefs(this).getString("key", "");
        s.open(b, k, chapter, true);
        // a website key older than 10 days is renewed quietly for next time
        bg(() -> Net.key(this, false), r -> {}, e -> {});
        showPlayer();
    }

    // ---------- covers: fetched once, shrunk, kept on the watch ----------
    private File coverFile(String id) { return new File(new File(getFilesDir(), "covers"), id.replaceAll("[^A-Za-z0-9._-]", "_") + ".jpg"); }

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
        final List<Library.Book> list = Library.sorted(this);
        new Thread(() -> {
            for (Library.Book b : list) {
                File f = coverFile(b.id);
                if (f.exists() || b.cover == null) continue;
                try {
                    byte[] data = Net.bytes(Net.fileUrl(k, b.id, b.cover));
                    f.getParentFile().mkdirs();
                    if (data == null) { f.createNewFile(); continue; }   // empty file = no cover, don't ask again
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    o.inSampleSize = Math.max(1, Math.min(o.outWidth / 96, o.outHeight / 128));
                    o.inJustDecodeBounds = false;
                    Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (bm == null) { f.createNewFile(); continue; }
                    Bitmap small = Bitmap.createScaledBitmap(bm, 72, 96, true);
                    try (FileOutputStream out = new FileOutputStream(f)) { small.compress(Bitmap.CompressFormat.JPEG, 85, out); }
                    main.post(() -> {
                        View v = root.findViewWithTag("cover:" + b.id);
                        if (v instanceof ImageView) { ((ImageView) v).setImageBitmap(small); v.setBackground(null); }
                    });
                } catch (Exception ignored) {}
            }
            main.post(() -> coversRunning = false);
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
        f.addView(text(version(), 15, 0xFF8A8A8A, true), at(0, 22, 438, -2));
        TextView title = text(s.book.title, 19, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(title, at(74, 48, 290, -2));
        pChapter = text("", 15, MUTED, true);
        pChapter.setSingleLine(true);
        pChapter.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(pChapter, at(84, 78, 270, -2));
        pLeft = text("", 15, MUTED, true);
        f.addView(pLeft, at(84, 100, 270, -2));

        f.addView(circle("↺15", 22, v -> { Player p = s.player; p.seekTo(Math.max(0, p.getCurrentPosition() - 15_000)); updatePlayer(); }), at(52, 188, 84, 84));
        playBtn = new PlayButton(this);
        playBtn.setOnClickListener(v -> {
            Player p = s.player;
            if (p.getPlayWhenReady()) p.pause();
            else { if (p.getPlaybackState() == Player.STATE_ENDED) p.seekTo(0, 0); if (p.getPlaybackState() == Player.STATE_IDLE) p.prepare(); p.play(); }
            updatePlayer();
        });
        f.addView(playBtn, at(159, 170, 120, 120));
        f.addView(circle("↻15", 22, v -> { s.player.seekForward(); updatePlayer(); }), at(302, 188, 84, 84));
        View moon = circle("☾", 24, v -> showSleep());
        f.addView(moon, at(125, 318, 70, 70));
        pSleep = text("", 13, GOLD, true);
        f.addView(pSleep, at(105, 392, 110, -2));
        f.addView(circle("☰", 24, v -> showChapters()), at(243, 318, 70, 70));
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
        if (c != null) pChapter.setText(c.title);
        long dur = p.getDuration();
        if (dur == androidx.media3.common.C.TIME_UNSET && c != null) dur = (long) (c.duration * 1000);
        long pos = Math.max(0, p.getCurrentPosition());
        pLeft.setText(dur > 0 ? clock(Math.max(0, dur - pos)) + " left in chapter" : "");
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
        int cur = s.player.getCurrentMediaItemIndex();
        View curRow = null;
        for (int i = 0; i < s.book.chapters.size(); i++) {
            Library.Chapter c = s.book.chapters.get(i);
            final int idx = c.index;
            View row = button(c.title, i == cur, v -> openBook(s.book, idx));
            ((TextView) row).setTextColor(i == cur ? GOLD : TEXT);
            l.addView(row, wrap(330, 62, 8));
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
            }), wrap(330, 62, 8));
        }
    }

    // ---------- bezel: scrolls lists, changes volume on the player ----------
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if ("player".equals(screen)) {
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
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: downX = e.getX(); downY = e.getY(); swiping = false; break;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = Math.abs(e.getY() - downY);
                if (!swiping && dx > px(90) && dy < dx / 2) {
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
        l.addView(text(version(), 15, 0xFF8A8A8A, true));
        TextView t = text(title, 20, GOLD, true);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t, wrap(300, 0, 4));
        scroll.addView(l);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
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
        TextView t = text(s, 18, TEXT, true);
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
