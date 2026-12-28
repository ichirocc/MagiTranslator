package nie.translator.rtranslator.downloader;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.BitSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads one large file over several connections at once (magi.584): one connection seldom fills the line, and one
 * that hangs held up the whole file. The file is cut into pieces that the connections take in turn, so a slow
 * connection never decides when the download ends.
 *
 * Beside the target {@code <name>}: {@code <name>.part} (the pieces) and {@code <name>.pieces} (which of them are on
 * disk). A stopped or failed download goes on from there. The caller still checks the SHA-256 (ModelStore.install).
 *
 * Pure Java, tested on a PC (ParallelDownloadTest).
 */
public final class ParallelDownload {
    public static final String PART = ".part", PIECES = ".pieces";
    static final int CONNECTIONS = 6;
    static final int PIECE = 8 << 20;
    private static final int TIMEOUT_MS = 20_000;
    private static final int REDIRECTS = 5;

    public enum Result { DONE, STOPPED, FAILED, NO_RANGES }

    public interface Progress { void at(long bytes, long total); }

    //a download stopped and started again at once: the second waits until the first has let go of the files
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

    private final String address;
    private final File target, part, pieces;
    private final int connections, piece;
    private final long firstWaitMs;
    private final Progress progress;

    private volatile boolean stopped, discard;
    private volatile IOException failure;
    private volatile String resolved;
    private long total;
    private BitSet done;       //guarded by this
    private BitSet taken;      //guarded by this
    private final AtomicLong bytes = new AtomicLong();
    private long shownAtNs;    //guarded by bytes

    public ParallelDownload(String address, File target, Progress progress) {
        this(address, target, progress, CONNECTIONS, PIECE, 1000);
    }

    ParallelDownload(String address, File target, Progress progress, int connections, int piece, long firstWaitMs) {
        this.address = address;
        this.target = target;
        this.part = new File(target.getPath() + PART);
        this.pieces = new File(target.getPath() + PIECES);
        this.progress = progress;
        this.connections = connections;
        this.piece = piece;
        this.firstWaitMs = firstWaitMs;
    }

    /** Ends the download within moments; {@code discard}: its files go too. Any thread, returns at once. */
    public void stop(boolean discard) {
        if (discard) this.discard = true;
        stopped = true;
        synchronized (this) { notifyAll(); }
    }

    public IOException failure() { return failure; }

    /** Blocks until the file is complete under its own name, or the download ended otherwise. */
    public Result run() {
        synchronized (LOCKS.computeIfAbsent(target.getAbsolutePath(), k -> new Object())) {
            try {
                return stopped ? Result.STOPPED : download();
            } catch (IOException e) {
                if (stopped) return Result.STOPPED;
                failure = e;
                return Result.FAILED;
            } finally {
                if (discard) { delete(part); delete(pieces); }
            }
        }
    }

    private Result download() throws IOException {
        total = size();
        if (stopped) return Result.STOPPED;
        if (total <= 0) return Result.NO_RANGES;
        if (target.length() == total) return Result.DONE;   //the app ended between the last piece and the check
        int count = (int) ((total + piece - 1) / piece);
        done = readPieces(count);
        taken = (BitSet) done.clone();
        long have = 0;
        for (int i = done.nextSetBit(0); i >= 0; i = done.nextSetBit(i + 1)) have += length(i);
        bytes.set(have);

        try (RandomAccessFile file = new RandomAccessFile(part, "rw")) {
            if (file.length() != total) file.setLength(total);
            FileChannel channel = file.getChannel();
            Thread[] workers = new Thread[Math.max(1, Math.min(connections, count - done.cardinality()))];
            for (int i = 0; i < workers.length; i++) {
                workers[i] = new Thread(() -> work(channel, count), "download-" + i);
                workers[i].start();
            }
            boolean interrupted = false;
            for (Thread w : workers) {
                while (w.isAlive()) {
                    try { w.join(); } catch (InterruptedException e) { interrupted = true; stop(false); }
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (failure != null) throw failure;
        synchronized (this) { if (done.cardinality() < count) return Result.STOPPED; }
        if (stopped) return Result.STOPPED;   //all pieces are kept: going on only renames the file
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        delete(pieces);
        return Result.DONE;
    }

    private void work(FileChannel channel, int count) {
        byte[] buf = new byte[1 << 16];
        try {
            while (!stopped && failure == null) {
                int i;
                synchronized (this) {
                    i = taken.nextClearBit(0);
                    if (i >= count) return;
                    taken.set(i);
                }
                if (!fetch(channel, i, buf)) return;
                channel.force(false);   //before the piece counts: a phone that dies here must not trust it
                synchronized (this) {
                    done.set(i);
                    writePieces(count);
                }
            }
        } catch (IOException | RuntimeException e) {
            synchronized (this) {
                if (failure == null) failure = e instanceof IOException ? (IOException) e : new IOException(e);
                notifyAll();
            }
        }
    }

    /** One piece, tried again (from where it broke off) after a pause that doubles; false when stopped. */
    private boolean fetch(FileChannel channel, int i, byte[] buf) throws IOException {
        long start = (long) i * piece, end = start + length(i), at = start;
        int tries = 0;
        while (true) {
            HttpURLConnection c = null;
            boolean whole = false;
            try {
                String from = resolved;
                c = open(from, at, end - 1);
                int code = c.getResponseCode();
                if (code != 206) {
                    //the address a release hands out runs out after a while: ask for a new one
                    if (from.equals(resolved)) resolved = address;
                    throw new IOException("HTTP " + code);
                }
                if (totalOf(c) != total) throw new IOException("the file changed during the download");
                resolved = c.getURL().toString();
                try (InputStream in = c.getInputStream()) {
                    while (at < end) {
                        if (stopped || failure != null) return false;
                        int n = in.read(buf, 0, (int) Math.min(buf.length, end - at));
                        if (n < 0) throw new IOException("the connection ended early");
                        ByteBuffer b = ByteBuffer.wrap(buf, 0, n);
                        while (b.hasRemaining()) at += channel.write(b, at);
                        tries = 0;
                        count(n);
                    }
                    whole = in.read() < 0;
                }
                return true;
            } catch (IOException e) {
                if (stopped || failure != null) return false;
                if (++tries > 6) throw e;
                pause(firstWaitMs << (tries - 1));
                if (stopped || failure != null) return false;
            } finally {
                if (c != null && !whole) c.disconnect();   //read to its end it is kept and used for the next piece
            }
        }
    }

    private void count(int n) {
        long now = System.nanoTime(), sum;
        synchronized (bytes) {
            sum = bytes.addAndGet(n);
            if (sum < total && now - shownAtNs < 200_000_000L) return;
            shownAtNs = now;
        }
        if (progress != null) progress.at(sum, total);
    }

    /** The size of the file, or -1 when the server does not give out parts of it. */
    private long size() throws IOException {
        for (int tries = 0; ; ) {
            HttpURLConnection c = null;
            try {
                c = open(address, 0, 0);
                int code = c.getResponseCode();
                if (code == 206) {
                    resolved = c.getURL().toString();
                    return totalOf(c);
                }
                if (code == 200) return -1;
                if (code == 404 || code == 410) throw new FileNotFoundException("HTTP " + code);
                throw new IOException("HTTP " + code);
            } catch (FileNotFoundException e) {
                throw e;
            } catch (IOException e) {
                if (stopped || ++tries > 3) throw e;
                pause(firstWaitMs << (tries - 1));
                if (stopped) throw e;
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    private static HttpURLConnection open(String from, long first, long last) throws IOException {
        URL url = new URL(from);
        for (int i = 0; ; i++) {
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Range", "bytes=" + first + "-" + last);
            c.setRequestProperty("Accept-Encoding", "identity");
            int code = c.getResponseCode();
            if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) return c;
            String to = c.getHeaderField("Location");
            c.disconnect();
            if (to == null || i >= REDIRECTS) throw new IOException("bad redirect");
            URL next = new URL(url, to);
            if ("https".equals(url.getProtocol()) && !"https".equals(next.getProtocol())) throw new IOException("redirect without https");
            url = next;
        }
    }

    /** "bytes 0-0/474350759" gives 474350759; -1 when it is not there. */
    private static long totalOf(HttpURLConnection c) {
        String range = c.getHeaderField("Content-Range");
        int slash = range == null ? -1 : range.lastIndexOf('/');
        try {
            return slash < 0 ? -1 : Long.parseLong(range.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private long length(int i) { return Math.min(piece, total - (long) i * piece); }

    private String heading() { return address + "\n" + total + "\n" + piece + "\n"; }

    /** The pieces on disk, none when they belong to another address, size or cut. */
    private BitSet readPieces(int count) {
        BitSet none = new BitSet(count);
        if (part.length() != total || !pieces.isFile()) return none;
        try {
            String text = new String(Files.readAllBytes(pieces.toPath()), StandardCharsets.UTF_8);
            if (!text.startsWith(heading())) return none;
            String marks = text.substring(heading().length()).trim();
            if (marks.length() != count) return none;
            BitSet b = new BitSet(count);
            for (int i = 0; i < count; i++) if (marks.charAt(i) == '1') b.set(i);
            return b;
        } catch (IOException e) {
            return none;
        }
    }

    private void writePieces(int count) throws IOException {
        StringBuilder sb = new StringBuilder(heading());
        for (int i = 0; i < count; i++) sb.append(done.get(i) ? '1' : '0');
        File tmp = new File(pieces.getPath() + ".tmp");
        Files.write(tmp.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), pieces.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private synchronized void pause(long ms) {
        long until = System.nanoTime() + ms * 1_000_000L;
        while (!stopped && failure == null) {
            long left = (until - System.nanoTime()) / 1_000_000L;
            if (left <= 0) return;
            try { wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); stopped = true; }
        }
    }

    private static void delete(File f) {
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
