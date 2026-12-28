package nie.translator.rtranslator.downloader;

import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** ParallelDownload against a small server on this computer: whole, broken, stopped, resumed, without ranges. */
public final class ParallelDownloadTest {
    static final int PIECE = 64 << 10;
    static final byte[] DATA = new byte[PIECE * 20 + 777];
    static final AtomicInteger requests = new AtomicInteger(), open = new AtomicInteger(), most = new AtomicInteger();
    static final AtomicLong sent = new AtomicLong();
    static volatile boolean breaks, ranges = true, dead, expired;
    static volatile int slowMs;
    static String base;

    public static void main(String[] a) throws Exception {
        new Random(1).nextBytes(DATA);
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        base = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/release", x -> {
            expired = false;
            x.getResponseHeaders().add("Location", "/file");
            x.sendResponseHeaders(302, -1);
            x.close();
        });
        s.createContext("/file", x -> {
            int n = requests.incrementAndGet();
            most.accumulateAndGet(open.incrementAndGet(), Math::max);
            try {
                if (dead) { x.sendResponseHeaders(503, -1); return; }
                if (expired) { x.sendResponseHeaders(403, -1); return; }
                if (!ranges) { x.sendResponseHeaders(200, DATA.length); x.getResponseBody().write(DATA); return; }
                String[] r = x.getRequestHeaders().getFirst("Range").substring(6).split("-");
                int from = Integer.parseInt(r[0]), to = Integer.parseInt(r[1]) + 1;
                x.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + (to - 1) + "/" + DATA.length);
                x.sendResponseHeaders(206, to - from);
                OutputStream out = x.getResponseBody();
                if (breaks && n % 3 == 0) to = from + (to - from) / 2;   //the connection breaks off half way
                for (int i = from; i < to; i += 8192) {
                    int len = Math.min(8192, to - i);
                    out.write(DATA, i, len);
                    sent.addAndGet(len);
                    if (slowMs > 0) { out.flush(); Thread.sleep(slowMs); }
                }
            } catch (Exception ignored) {
            } finally {
                open.decrementAndGet();
                x.close();
            }
        });
        s.start();
        File dir = Files.createTempDirectory("pd").toFile();

        slowMs = 2;
        File f = new File(dir, "a.bin");
        long[] last = new long[1];
        check(make(f, (b, t) -> last[0] = Math.max(last[0], b)).run() == ParallelDownload.Result.DONE, "downloaded");
        same(f);
        check(last[0] == DATA.length, "progress ends at the whole size");
        check(most.get() > 1, "several connections at once");
        check(dir.list().length == 1, "no helper files left");
        slowMs = 0;

        breaks = true;
        f = new File(dir, "b.bin");
        check(make(f, null).run() == ParallelDownload.Result.DONE, "broken connections are taken up again");
        same(f);
        breaks = false;

        //stopped half way, then taken up again: the pieces already here are not fetched twice
        slowMs = 3;
        File g = new File(dir, "c.bin");
        ParallelDownload[] p = new ParallelDownload[1];
        sent.set(0);
        p[0] = make(g, null);
        Thread stopper = new Thread(() -> {
            while (sent.get() < DATA.length / 2) Thread.yield();
            p[0].stop(false);
        });
        stopper.start();
        check(p[0].run() == ParallelDownload.Result.STOPPED, "stopped");
        check(!g.exists(), "an unfinished file is not under its name");
        slowMs = 0;
        sent.set(0);
        check(make(g, null).run() == ParallelDownload.Result.DONE, "goes on");
        same(g);
        check(sent.get() < DATA.length * 0.85, "pieces kept: " + sent.get() + " of " + DATA.length);

        //the address handed out ran out in the middle
        f = new File(dir, "d.bin");
        slowMs = 2;
        ParallelDownload[] q = new ParallelDownload[1];
        boolean[] once = new boolean[1];
        q[0] = make(f, (b, t) -> { if (!once[0]) { once[0] = true; expired = true; } });
        check(q[0].run() == ParallelDownload.Result.DONE, "a new address is asked for");
        check(once[0], "the address did run out");
        same(f);
        slowMs = 0;

        dead = true;
        f = new File(dir, "e.bin");
        ParallelDownload e = make(f, null);
        check(e.run() == ParallelDownload.Result.FAILED && e.failure() != null, "a dead server is an error");
        dead = false;

        ranges = false;
        check(make(new File(dir, "f.bin"), null).run() == ParallelDownload.Result.NO_RANGES, "no ranges: left to the old way");
        ranges = true;

        //cancelled: nothing stays, also when a new download of the same file starts at once
        slowMs = 3;
        File h = new File(dir, "g.bin");
        ParallelDownload first = make(h, null);
        Thread t = new Thread(first::run);
        t.start();
        while (!new File(dir, "g.bin.part").exists()) Thread.sleep(1);
        first.stop(true);
        slowMs = 0;
        check(make(h, null).run() == ParallelDownload.Result.DONE, "started again right after a cancel");
        t.join();
        same(h);
        for (String n : dir.list()) check(!n.startsWith("g.bin."), "nothing left of the cancelled one");
        s.stop(0);
        System.out.println("ParallelDownloadTest: ALL PASSED");
    }

    static ParallelDownload make(File f, ParallelDownload.Progress p) {
        return new ParallelDownload(base + "/release", f, p, 4, PIECE, 5);
    }

    static void same(File f) throws Exception {
        check(Arrays.equals(Files.readAllBytes(f.toPath()), DATA), f.getName() + " is byte for byte the same");
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("  ok " + what);
    }
}
