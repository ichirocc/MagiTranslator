package nie.translator.rtranslator.bigtr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The phone's side of the high-accuracy mode (a large translation model outside the phone), wire version 1: what is
 * sent, what is read back, and when the sentence goes to the phone's own model instead. How the JSON travels (a page of
 * the notebook, or HTTPS) is the {@link Carrier}'s business. Plain Java, no state of Android: tested on the desk against
 * the reference of the other side. Nothing here keeps or logs a sentence; only counts are kept.
 * Stage 1: hello, health, translate (one resend with the same id), the commands status, models, prepare, stop, ping.
 */
public final class BigTr {
    public static final int V = 1;
    /** the wait for one translation before the phone's own model takes the sentence (the user may change it) */
    public static final long DEFAULT_WAIT_MS = 8000, MOST_WAIT_MS = 30_000;
    /** a ping tells the other side that the mode is in use: only while speech was heard in the last two minutes */
    public static final long HEARD_WITHIN_MS = 120_000, PING_EVERY_MS = 60_000;

    /** carries one JSON message and brings the answer back; throws when nothing came back in time */
    public interface Carrier {
        String call(String path, String body, long waitMs) throws Exception;
    }

    /** what became of one sentence */
    public static final class Outcome {
        /** the translation of the large model; null: the phone's own model translates */
        public final String text;
        public final String model;
        /** the features the large model applied (glossary, history, style); the app's rules cover the rest */
        public final List<String> used;
        /** null with a translation, else why not: not_ready, auth, too_long, lang, internal, timeout, bad_answer ... */
        public final String reason;

        Outcome(String text, String model, List<String> used, String reason) {
            this.text = text;
            this.model = model;
            this.used = used;
            this.reason = reason;
        }

        public boolean remote() { return text != null; }
    }

    /** the other side's state as /health tells it */
    public static final class Health {
        public final boolean ready, stopSoon;
        public final String phase, modelId, boot;
        public final List<String> caps;
        public final List<Object> optionsSchema;
        public final int maxChars, maxHistory, maxGlossary;
        /** seconds since 1970 when the other side stops by its limit / by not being used; 0: not told */
        public final long stopAt, idleStopAt;
        /** 0 to 100 while a model is fetched and read, -1: not told */
        public final int progress;
        /** why the preparation failed (download, load, oom, selftest), null: it did not */
        public final String errorKind;
        /** why it stopped (user, idle, max), null: not told */
        public final String why;
        /** the memory the large model may use, 0: none was given, -1: not told */
        public final double gpuGb;
        /** seconds until the model is ready, as a guess; -1: not told */
        public final int etaS;
        /** the finer step of a preparation (install, download, load, selftest), null: not told */
        public final String step;
        /** after a stop: the answer to its asking for the machine to be taken back (200: it was accepted), null: not told */
        public final String release;

        Health(Map<String, Object> m) {
            ready = Boolean.TRUE.equals(m.get("ready"));
            phase = m.get("phase") instanceof String ? (String) m.get("phase") : "";
            Object model = m.get("model");
            modelId = model instanceof Map && ((Map<?, ?>) model).get("id") != null ? String.valueOf(((Map<?, ?>) model).get("id")) : null;
            boot = m.get("boot") == null ? null : String.valueOf(m.get("boot"));
            caps = strings(m.get("caps"));
            optionsSchema = m.get("options_schema") instanceof List ? new ArrayList<>((List<?>) m.get("options_schema")) : new ArrayList<>();
            stopSoon = "stop_soon".equals(m.get("warn"));
            Object lim = m.get("limits");
            maxChars = limit(lim, "max_chars", 2000);
            maxHistory = limit(lim, "max_history", 6);
            maxGlossary = limit(lim, "max_glossary", 50);
            stopAt = m.get("stop_at") instanceof Number ? ((Number) m.get("stop_at")).longValue() : 0;
            idleStopAt = m.get("idle_stop_at") instanceof Number ? ((Number) m.get("idle_stop_at")).longValue() : 0;
            progress = m.get("progress") instanceof Number ? ((Number) m.get("progress")).intValue() : -1;
            errorKind = m.get("error_kind") instanceof String ? (String) m.get("error_kind") : null;
            why = m.get("why") instanceof String ? (String) m.get("why") : null;
            gpuGb = m.get("gpu_gb") instanceof Number ? ((Number) m.get("gpu_gb")).doubleValue() : -1;
            step = m.get("step") instanceof String ? (String) m.get("step") : null;
            Object back = m.get("release") instanceof Map ? ((Map<?, ?>) m.get("release")).get("last") : null;
            release = back == null ? null : back instanceof Number ? String.valueOf(((Number) back).intValue()) : String.valueOf(back);
            etaS = m.get("eta_s") instanceof Number ? ((Number) m.get("eta_s")).intValue() : -1;
        }

        private static int limit(Object limits, String key, int or) {
            Object v = limits instanceof Map ? ((Map<?, ?>) limits).get(key) : null;
            return v instanceof Number ? ((Number) v).intValue() : or;
        }
    }

    private final Carrier carrier;
    private long waitMs = DEFAULT_WAIT_MS;
    private volatile Health health;
    /** counts only: translated by the large model / by the phone's own, and resends */
    private int remote, local, resent;

    /** the other side answers a number it has seen before with what it answered then (sentences for ten minutes, commands
     *  always), and it outlives the app: numbers counted from 1 at every start gave another sentence's translation back,
     *  and a stop that was not carried out. So every start of the app has its own */
    private static final String RUN = Long.toString(new java.security.SecureRandom().nextLong() >>> 1, 36);
    private static final java.util.concurrent.atomic.AtomicLong NEXT = new java.util.concurrent.atomic.AtomicLong();

    /** a number never used before, by any thread or an earlier start of the app; {@code kind}: "u" a sentence, "c" a command */
    public static String newId(String kind) { return kind + "-" + RUN + "-" + NEXT.incrementAndGet(); }

    public BigTr(Carrier carrier) {
        this.carrier = carrier;
    }

    public void setWaitMs(long ms) { waitMs = Math.max(1000, ms); }

    /** letters of the sentences the other side has not answered yet: it takes them one round after the other */
    private final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();

    /** the wait for this many letters. A 32B model took up to 182 ms for each letter on the device (45 letters: 8.2 s, 12-30) */
    static long waitFor(int letters, long least) { return Math.max(least, Math.min(MOST_WAIT_MS, 4000 + 250L * letters)); }

    public Health health() { return health; }

    public String counts() { return "remote=" + remote + " local=" + local + " resent=" + resent; }

    /** asks /health; null when the other side did not answer (then every sentence stays on the phone) */
    public Health refresh() {
        return refresh(waitMs);
    }

    /** as {@link #refresh()}, waiting this long at most */
    public Health refresh(long wait) {
        Map<String, Object> m = ask("/health", base(), wait);
        health = m == null || m.get("error") instanceof String && m.get("phase") == null ? null : new Health(m);
        return health;
    }

    /**
     * One sentence. {@code text} is the sentence after the app's own preparation; glossary rows are {source, target};
     * history rows are maps (src, text, tgt, out), oldest first; options holds only what the user changed. Glossary,
     * history and options are sent only when the other side lists the feature, and cut to its limits.
     */
    public Outcome translate(String id, String src, String tgt, String text, List<String[]> glossary, List<Map<String, Object>> history, Map<String, Object> options) {
        Health h = health;
        if (h == null || !h.ready) return own(h == null ? "no_health" : "not_ready");
        if (chars(text) > h.maxChars) return own("too_long");
        Map<String, Object> b = base();
        b.put("id", id);
        b.put("src", src);
        b.put("tgt", tgt);
        b.put("text", text);
        if (glossary != null && !glossary.isEmpty() && h.caps.contains("glossary")) {
            List<Object> g = new ArrayList<>();
            for (String[] row : glossary) {
                if (g.size() >= h.maxGlossary) break;
                if (row != null && row.length >= 2) g.add(new Object[]{row[0], row[1]});
            }
            b.put("glossary", g);
        }
        if (history != null && !history.isEmpty() && h.caps.contains("history")) {
            b.put("history", new ArrayList<Object>(history.subList(Math.max(0, history.size() - h.maxHistory), history.size())));
        }
        if (options != null && !options.isEmpty()) b.put("options", options);
        String body = Json.write(b);
        int letters = chars(text);
        Map<String, Object> m;
        try {
            m = ask("/translate", body, waitFor(pending.addAndGet(letters), waitMs));
            if (m == null) {   //one resend with the same id: the other side translates an id once
                resent++;
                m = ask("/translate", body, Math.min(waitMs, 2000));
                if (m == null) return own("timeout");
            }
        } finally { pending.addAndGet(-letters); }
        if (m.get("error") instanceof String) {
            if ("not_ready".equals(m.get("error"))) health = null;   //asked again before the next sentence goes out
            return own((String) m.get("error"));
        }
        if (!(m.get("text") instanceof String) || !id.equals(m.get("id")) || ((String) m.get("text")).trim().isEmpty()) return own("bad_answer");
        remote++;
        return new Outcome((String) m.get("text"), m.get("model") == null ? h.modelId : String.valueOf(m.get("model")), strings(m.get("used")), null);
    }

    /**
     * A command. prepare and stop are the user's own (a tap): {@code byUser} is passed as it was, never set by the app
     * itself. A new request number each time; the answer map, or null when nothing came back.
     */
    public Map<String, Object> command(String cmd, Map<String, Object> args, boolean byUser) {
        Map<String, Object> b = base();
        b.put("req", newId("c"));
        b.put("cmd", cmd);
        if (args != null && !args.isEmpty()) b.put("args", args);
        b.put("by", byUser ? "user" : "app");
        return ask("/cmd", Json.write(b), waitMs);
    }

    /** whether a ping is due: speech was heard in the last two minutes, the screen is on, and a minute has passed */
    public static boolean pingDue(long now, long lastHeard, long lastPing, boolean screenOn) {
        return screenOn && lastHeard > 0 && now - lastHeard <= HEARD_WITHIN_MS && now - lastPing >= PING_EVERY_MS;
    }

    /** the length the wire counts: Unicode code points (not Java's length), nothing normalised on the way */
    public static int chars(String text) {
        return text.codePointCount(0, text.length());
    }

    /** the check number of the wire: CRC32 of the UTF-8 bytes */
    public static long crc(String text) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return c.getValue();
    }

    private Outcome own(String reason) {
        local++;
        return new Outcome(null, null, new ArrayList<>(), reason);
    }

    private static Map<String, Object> base() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("v", V);
        return b;
    }

    private Map<String, Object> ask(String path, Object body, long wait) {
        try {
            Object o = Json.read(carrier.call(path, body instanceof String ? (String) body : Json.write(body), wait));
            if (!(o instanceof Map)) return null;
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o;
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    static List<String> strings(Object o) {
        List<String> l = new ArrayList<>();
        if (o instanceof List) for (Object x : (List<?>) o) if (x instanceof String) l.add((String) x);
        return l;
    }
}
