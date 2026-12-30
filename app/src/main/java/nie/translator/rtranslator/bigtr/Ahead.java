package nie.translator.rtranslator.bigtr;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Answers asked for before their sentence's turn: each text is asked once, whoever comes first, and the other waits for
 *  that answer. Kept in memory for a short time only, never logged. Plain Java, tested. */
public final class Ahead {
    static final int MAX = 24;
    static final long KEEP_MS = 60_000;

    private static final class Ask {
        final FutureTask<String> job;
        final long at;
        Ask(Supplier<String> s, long at) { job = new FutureTask<>(s::get); this.at = at; }
    }

    private final Map<String, Ask> asks = new LinkedHashMap<>();

    private static String key(String src, String tgt, String text) { return src + ">" + tgt + ":" + text; }

    /** asked already, and not too long ago? */
    public synchronized boolean has(String src, String tgt, String text, long now) {
        Ask a = asks.get(key(src, tgt, text));
        return a != null && now - a.at < KEEP_MS;
    }

    /** the answer, from {@code ask} when nobody asked yet; null: none, or not within {@code waitMs} */
    public String get(String src, String tgt, String text, long now, long waitMs, Supplier<String> ask) {
        String k = key(src, tgt, text);
        Ask a, mine = null;
        synchronized (this) {
            asks.values().removeIf(x -> now - x.at >= KEEP_MS);
            a = asks.get(k);
            if (a == null) {
                asks.put(k, a = mine = new Ask(ask, now));
                if (asks.size() > MAX) asks.remove(asks.keySet().iterator().next());
            }
        }
        if (mine != null) mine.job.run();
        String got = null;
        try {
            got = a.job.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {   //no answer in time, or the asking failed
        }
        if (got == null && a.job.isDone()) synchronized (this) { asks.remove(k, a); }   //asked again the next time
        return got;
    }

    public synchronized void clear() { asks.clear(); }
}
