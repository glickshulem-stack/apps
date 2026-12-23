package com.glickshulem.soundsender;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The small server the watch fetches sounds from. No Android in here, so it can be tested on any computer.
 * The rules are written down in NOTES.md, "Connection".
 */
public final class SendServer {
    public static final int PORT = 47821;
    private static final int MAX_HEAD = 8192, MAX_BODY = 1024, PIECE = 16384;
    private static final long STUCK_NS = 10_000_000_000L;
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d{1,18})-(\\d{0,18})");
    private static final Pattern SAVED = Pattern.compile("\"saved\"\\s*:\\s*(\\d{1,18})");
    private static final Pattern DONE = Pattern.compile("\"done\"\\s*:\\s*true");

    /** One sound that is ready to go. */
    public static final class Item {
        public final String id, name, sha256;
        public final long ms, bytes;
        public final File file;

        public Item(String id, String name, long ms, File file, String sha256) {
            this.id = id;
            this.name = name;
            this.ms = ms;
            this.file = file;
            this.bytes = file.length();
            this.sha256 = sha256;
        }
    }

    /** Called on the server's own threads. */
    public interface Listener {
        /** The watch asked for something, with the right key. */
        void onAsk();

        void onFetch(Item item);

        void onProgress(Item item, long saved, boolean done);
    }

    private final byte[] key;
    private final Listener listener;
    private final Set<String> seen = new HashSet<>();
    private final Set<String> arrived = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Socket> open = new HashSet<>();
    private Socket moving; // the sound that is going over; guarded by open
    private volatile long movedAt;
    private volatile long given;
    private volatile int tries;
    private volatile List<Item> items = new ArrayList<>();
    private ServerSocket server;
    private ExecutorService pool;

    public SendServer(byte[] key, Listener listener) {
        this.key = key.clone();
        this.listener = listener;
    }

    public void setItems(List<Item> list) {
        arrived.clear();
        items = new ArrayList<>(list);
    }

    public synchronized int start(InetAddress address, int port) throws IOException {
        if (server != null) throw new IllegalStateException("already running");
        ServerSocket s = new ServerSocket(port, 8, address);
        ExecutorService p = new java.util.concurrent.ThreadPoolExecutor(0, 16, 30, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>());
        server = s;
        pool = p;
        Thread t = new Thread(() -> accept(s, p), "send-server");
        t.setDaemon(true);
        t.start();
        Thread w = new Thread(() -> watch(s), "send-watch");
        w.setDaemon(true);
        w.start();
        return s.getLocalPort();
    }

    public synchronized void stop() {
        if (server == null) return;
        close(server);
        pool.shutdownNow();
        synchronized (open) {
            for (Socket c : open) close(c);
        }
        server = null;
        pool = null;
    }

    /** Bytes of sound handed over since the start, and how often the watch asked for a sound. For the words on the screen. */
    public long given() {
        return given;
    }

    public int tries() {
        return tries;
    }

    /** A write has no time limit of its own: when the Wi-Fi drops it can hang for a quarter of an hour. So a sound that doesn't move is cut off here. */
    private void watch(ServerSocket s) {
        while (!s.isClosed()) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            synchronized (open) {
                if (moving != null && System.nanoTime() - movedAt > STUCK_NS) {
                    close(moving);
                    moving = null;
                }
            }
        }
    }

    private void accept(ServerSocket s, ExecutorService p) {
        while (!s.isClosed()) {
            Socket c;
            try {
                c = s.accept();
            } catch (IOException e) {
                return;
            }
            synchronized (open) {
                open.add(c);
            }
            try {
                p.execute(() -> serve(c));
            } catch (RuntimeException e) { // stopped in between
                drop(c);
            }
        }
    }

    private void drop(Socket c) {
        close(c);
        synchronized (open) {
            open.remove(c);
        }
    }

    private void serve(Socket c) {
        try {
            c.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(c.getInputStream());
            answer(c, in, c.getOutputStream());
        } catch (IOException e) {
            // The watch went away. It asks again and goes on where it stopped.
        } finally {
            drop(c);
        }
    }

    private void answer(Socket c, InputStream in, OutputStream out) throws IOException {
        String head = readHead(in);
        String[] lines = head.split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length != 3) {
            reply(out, 400, "");
            return;
        }
        String method = first[0], path = first[1], auth = "", range = "";
        int length = 0;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon < 0) continue;
            String name = lines[i].substring(0, colon).trim(), value = lines[i].substring(colon + 1).trim();
            if (name.equalsIgnoreCase("X-Auth")) auth = value;
            else if (name.equalsIgnoreCase("Range")) range = value;
            else if (name.equalsIgnoreCase("Content-Length")) {
                try {
                    length = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    length = -1;
                }
            }
        }
        if (length < 0 || length > MAX_BODY) {
            reply(out, 400, "");
            return;
        }
        byte[] body = new byte[length];
        for (int at = 0; at < length; ) {
            int n = in.read(body, at, length - at);
            if (n < 0) throw new IOException("body cut off");
            at += n;
        }

        if (!allowed(auth, method, path)) {
            reply(out, 401, "");
            return;
        }
        listener.onAsk();
        if (method.equals("GET") && path.equals("/v1/list")) {
            reply(out, 200, list());
            return;
        }
        if (method.equals("GET") && path.startsWith("/v1/sound/")) {
            Item it = find(path.substring(10));
            if (it == null) reply(out, 404, "");
            else {
                synchronized (open) {
                    if (moving != null) close(moving); // the watch gave up on that one, or it wouldn't ask again
                    moving = c;
                    movedAt = System.nanoTime();
                }
                tries++;
                listener.onFetch(it);
                try {
                    sound(out, it, range);
                } finally {
                    synchronized (open) {
                        if (moving == c) moving = null;
                    }
                }
            }
            return;
        }
        if (method.equals("POST") && path.startsWith("/v1/progress/")) {
            Item it = find(path.substring(13));
            String text = new String(body, StandardCharsets.UTF_8);
            Matcher m = SAVED.matcher(text);
            if (it == null) reply(out, 404, "");
            else if (!m.find()) reply(out, 400, "");
            else {
                boolean done = DONE.matcher(text).find();
                if (done) arrived.add(it.id);
                // Told first, answered second: the watch sends the next one after our answer, so they stay in order.
                listener.onProgress(it, Math.min(it.bytes, Long.parseLong(m.group(1))), done);
                reply(out, 200, "{}");
            }
            return;
        }
        reply(out, 404, "");
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int end = 0;
        while (end < 4) {
            int c = in.read();
            if (c < 0 || b.size() >= MAX_HEAD) throw new IOException("bad request");
            b.write(c);
            end = c == (end % 2 == 0 ? '\r' : '\n') ? end + 1 : c == '\r' ? 1 : 0;
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private Item find(String id) {
        for (Item i : items) if (i.id.equals(id)) return i;
        return null;
    }

    private String list() {
        StringBuilder s = new StringBuilder("{\"v\":1,\"items\":[");
        String comma = "";
        for (Item i : items) {
            if (arrived.contains(i.id)) continue; // the watch asks again until nothing is new
            s.append(comma).append("{\"id\":").append(quote(i.id)).append(",\"name\":").append(quote(i.name))
                    .append(",\"ms\":").append(i.ms).append(",\"bytes\":").append(i.bytes)
                    .append(",\"sha256\":").append(quote(i.sha256)).append('}');
            comma = ",";
        }
        return s.append("]}").toString();
    }

    private void sound(OutputStream out, Item it, String range) throws IOException {
        long from = 0, to = it.bytes - 1;
        Matcher m = RANGE.matcher(range);
        boolean part = m.matches();
        if (part) {
            from = Long.parseLong(m.group(1));
            if (!m.group(2).isEmpty()) to = Math.min(to, Long.parseLong(m.group(2)));
            if (from > to) {
                write(out, "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + it.bytes
                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                return;
            }
        }
        try (RandomAccessFile f = new RandomAccessFile(it.file, "r")) {
            f.seek(from);
            write(out, "HTTP/1.1 " + (part ? "206 Partial Content" : "200 OK") + "\r\nContent-Type: audio/mp4\r\nAccept-Ranges: bytes\r\n"
                    + (part ? "Content-Range: bytes " + from + "-" + to + "/" + it.bytes + "\r\n" : "")
                    + "Content-Length: " + (to - from + 1) + "\r\nConnection: close\r\n\r\n");
            byte[] buf = new byte[PIECE];
            for (long left = to - from + 1; left > 0; ) {
                int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("file got shorter");
                out.write(buf, 0, n);
                left -= n;
                given += n; // only one sound moves at a time
                movedAt = System.nanoTime();
            }
        }
        out.flush();
    }

    /** X-Auth is "time:signature". Each signature works once. */
    private boolean allowed(String auth, String method, String path) {
        int colon = auth.indexOf(':');
        if (colon < 1) return false;
        String time = auth.substring(0, colon), sig = auth.substring(colon + 1);
        String good = sign(key, method, path, time);
        if (!MessageDigest.isEqual(good.getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8))) return false;
        synchronized (seen) {
            return seen.add(sig);
        }
    }

    public static String sign(byte[] key, String method, String path, String time) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return hex(mac.doFinal((method + "\n" + path + "\n" + time).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    static String quote(String t) {
        StringBuilder s = new StringBuilder("\"");
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '"' || c == '\\') s.append('\\').append(c);
            else if (c < ' ') s.append(String.format("\\u%04x", (int) c));
            else s.append(c);
        }
        return s.append('"').toString();
    }

    private static void reply(OutputStream out, int code, String json) throws IOException {
        String word = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 401 ? "Unauthorized" : "Not Found";
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        write(out, "HTTP/1.1 " + code + " " + word + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "
                + b.length + "\r\nConnection: close\r\n\r\n");
        out.write(b);
        out.flush();
    }

    private static void write(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void close(java.io.Closeable c) {
        try {
            c.close();
        } catch (IOException e) {
            // already gone
        }
    }
}
