package nie.translator.rtranslator.bigtr;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Plain Java: Where and Ahead */
public class AheadTest {
    static int failed;

    static void check(Object want, Object got, String what) {
        if (!String.valueOf(want).equals(String.valueOf(got))) { failed++; System.out.println("FAIL " + what + ": " + got); }
    }

    public static void main(String[] args) throws Exception {
        check(true, Where.SERVER.now(0, 0), "server: always");
        check(false, Where.BOTH.now(500, 1), "both: the phone keeps up");
        check(true, Where.BOTH.now(0, 2), "both: two wait behind");
        check(true, Where.BOTH.now(3000, 0), "both: it waited long");
        check(false, Where.PHONE.now(60000, 9), "phone: never");
        check(false, Where.SERVER.early(0), "nothing before it: its turn is now");
        check(true, Where.SERVER.early(1), "server: asked while the one before is translated");
        check(false, Where.BOTH.early(1), "both: only one before it");
        check(true, Where.BOTH.early(2), "both: clogged");
        check(false, Where.PHONE.early(9), "phone: never early");
        check(Where.SERVER, Where.of(null), "not chosen yet");
        check(Where.BOTH, Where.of("BOTH"), "kept");

        Ahead a = new Ahead();
        AtomicInteger asked = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1), started = new CountDownLatch(1);
        Thread early = new Thread(() -> a.get("ja", "vi", "一", 0, 5000, () -> {
            asked.incrementAndGet();
            started.countDown();
            try { go.await(); } catch (InterruptedException e) { return null; }
            return "một";
        }));
        early.start();
        started.await();
        check(true, a.has("ja", "vi", "一", 10), "on its way");
        check(false, a.has("ja", "ne", "一", 10), "another language");
        check(null, a.get("ja", "vi", "一", 10, 20, () -> "twice"), "not there in time: the phone takes it");
        go.countDown();
        early.join();
        check("một", a.get("ja", "vi", "一", 20, 20, () -> "twice"), "the answer asked for early");
        check(1, asked.get(), "asked once");
        check("new", a.get("ja", "vi", "一", 70_000, 20, () -> "new"), "too old: asked again");
        check(null, a.get("ja", "vi", "二", 0, 20, () -> null), "no answer");
        check("hai", a.get("ja", "vi", "二", 1, 20, () -> "hai"), "no answer is not kept");
        check(null, a.get("ja", "vi", "三", 1, 20, () -> { throw new IllegalStateException(); }), "a failure is no answer");
        for (int i = 0; i < 40; i++) { int n = i; a.get("ja", "vi", "x" + i, 2, 20, () -> "" + n); }
        check(false, a.has("ja", "vi", "x0", 3), "not more than " + Ahead.MAX);
        check(true, a.has("ja", "vi", "x39", 3), "the newest are there");
        if (failed > 0) System.exit(1);
        System.out.println("AheadTest: all passed");
    }
}
