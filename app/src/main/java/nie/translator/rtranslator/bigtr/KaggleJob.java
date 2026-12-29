package nie.translator.rtranslator.bigtr;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** The batch road of the high-accuracy mode, tried without a GPU: a private script is put on Kaggle with Kaggle's own
 *  API, waited for, and its answer file fetched. Plain Java (the calls go through {@link Http}), so the steps are
 *  tested without Android or a network. The key is passed in and never kept, logged or put into the script. */
public final class KaggleJob {
    private KaggleJob() {}

    public static final String HOST = "https://www.kaggle.com", SLUG = "magi-bigtr-batch", ANSWERS = "replies.jsonl";
    /** how long a run is waited for */
    public static final long WAIT_MS = 20 * 60_000;
    /** looks at the state that may fail in a row before the trial gives up */
    static final int LOST_MAX = 3;

    /** between two looks at the state: a run without a GPU ends in about half a minute (measured 12-30), so the first
     *  minute is looked at closely, a long run seldom */
    public static long pollMs(long waited) { return waited < 60_000 ? 3_000 : waited < 5 * 60_000 ? 10_000 : 30_000; }
    static final int TIMEOUT_S = 60 * 60 + 600;

    public static final class Reply {
        public final int code;
        public final String body;
        public Reply(int code, String body) { this.code = code; this.body = body == null ? "" : body; }
    }

    public interface Http {
        /** body null: GET; redirects are followed, the Authorization header only to Kaggle's own host */
        Reply call(String method, String url, String auth, String body) throws Exception;
    }

    public interface Clock {
        long now();
        /** false: the user gave up */
        boolean sleep(long ms);
    }

    public interface Listener { void step(String line); }

    public static final class Result {
        public boolean pushed, finished, fetched;
        public long pushMs, runMs, fetchMs;
        public int answers;
        /** why it stopped where it did; null when all three steps passed */
        public String failure;
        public boolean ok() { return pushed && finished && fetched && failure == null; }
    }

    /** the new keys (KGAT_...) are bearer tokens, the old ones go with the user name */
    public static String auth(String user, String key) {
        if (key.startsWith("KGAT_")) return "Bearer " + key;
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + key).getBytes(StandardCharsets.UTF_8));
    }

    /** The script with one line more at its end: this run's mark, written after the answers. The state and the answer
     *  file of an earlier run of the same script can still be served right after a put, and the trial's answers are the
     *  same every time, so only the mark tells this run's file from an old one. */
    public static String marked(String script, String mark) {
        if (!mark.matches("[a-z0-9]{8,32}")) throw new IllegalArgumentException("mark");
        return script + (script.endsWith("\n") ? "" : "\n")
                + "open(\"/kaggle/working/" + ANSWERS + "\", \"a\", encoding=\"utf-8\").write('\\n{\"mark\": \"" + mark + "\"}\\n')\n";
    }

    /** whether the answer file is the one of the run with this mark */
    public static boolean hasMark(String file, String mark) {
        for (String line : file.split("\n")) {
            try {
                Object o = Json.read(line);
                if (o instanceof Map && mark.equals(((Map<?, ?>) o).get("mark"))) return true;
            } catch (RuntimeException ignored) { }
        }
        return false;
    }

    /** POST /api/v1/kernels/push: a private script, no GPU */
    public static String pushBody(String user, String script) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("slug", user + "/" + SLUG);
        b.put("newTitle", SLUG);
        b.put("text", script);
        b.put("language", "python");
        b.put("kernelType", "script");
        b.put("isPrivate", true);
        b.put("enableInternet", true);
        b.put("sessionTimeoutSeconds", TIMEOUT_S);
        return Json.write(b);
    }

    public static Result run(Http http, Clock clock, String user, String key, String script, String mark, Listener say) {
        Result r = new Result();
        String auth = auth(user, key);
        long t0 = clock.now();
        try {
            Reply p = http.call("POST", HOST + "/api/v1/kernels/push", auth, pushBody(user, marked(script, mark)));
            r.pushMs = clock.now() - t0;
            String error = field(p.body, "error");
            if (p.code / 100 != 2 || (error != null && !error.isEmpty())) {
                r.failure = "置けませんでした（" + p.code + (error == null || error.isEmpty() ? "" : " " + clip(error)) + "）";
                return r;
            }
            r.pushed = true;
            say.step("1. 置きました（" + r.pushMs + " ms）");

            long t1 = clock.now();
            String last = "";
            int lost = 0;
            boolean old = false;
            while (true) {
                if (clock.now() - t1 > WAIT_MS) { r.failure = "20 分待っても終わりませんでした（最後の状態 " + (last.isEmpty() ? "なし" : last) + "）"; return r; }
                if (!clock.sleep(pollMs(clock.now() - t1))) { r.failure = "途中でやめました（Kaggle の側は動き続けます）"; return r; }
                Reply s;
                try {
                    s = http.call("GET", HOST + "/api/v1/kernels/status?userName=" + user + "&kernelSlug=" + SLUG, auth, null);
                    lost = 0;
                } catch (Exception e) {   // a break in the line while waiting is not the end: the run goes on over there
                    if (++lost >= LOST_MAX) throw e;
                    continue;
                }
                String status = s.code / 100 == 2 ? field(s.body, "status") : null;
                String st = status == null ? "" : status.toUpperCase(java.util.Locale.ROOT);
                if (!st.equals(last)) { last = st; say.step("2. 状態 " + (st.isEmpty() ? (s.code / 100 == 2 ? "まだ" : "（答えなし " + s.code + "）") : st)); }
                if (st.contains("ERROR") || st.contains("CANCEL")) {
                    String why = field(s.body, "failureMessage");
                    r.failure = "動きませんでした（" + st + (why == null || why.isEmpty() ? "" : " " + clip(why)) + "）";
                    return r;
                }
                if (!st.contains("COMPLETE")) continue;
                long t2 = clock.now();
                Reply f = http.call("GET", HOST + "/api/v1/kernels/output/download/" + user + "/" + SLUG + "/" + ANSWERS, auth, null);
                if (f.code / 100 == 2 && !hasMark(f.body, mark)) {   // the run before this one: this run's file is not there yet
                    if (!old) { old = true; say.step("2. 前の回の答えが返りました。今回の分を待ちます"); }
                    continue;
                }
                r.runMs = t2 - t1;
                r.finished = true;
                say.step("2. 終わりました（" + r.runMs / 1000 + " 秒）");
                r.fetchMs = clock.now() - t2;
                if (f.code / 100 != 2) { r.failure = "答えを受け取れませんでした（" + f.code + "）"; return r; }
                r.answers = answers(f.body) - 1;   // without the mark's line
                r.fetched = r.answers > 0;
                if (!r.fetched) r.failure = "答えのファイルに読める行がありません";
                else say.step("3. 受け取りました（" + r.answers + " 行、" + r.fetchMs + " ms）");
                return r;
            }
        } catch (Exception e) {
            r.failure = "つながりませんでした（" + e.getClass().getSimpleName() + "）";
        }
        return r;
    }

    /** the lines of the answer file that are JSON objects */
    public static int answers(String file) {
        int n = 0;
        for (String line : file.split("\n")) {
            if (line.trim().isEmpty()) continue;
            try { if (Json.read(line) instanceof Map) n++; } catch (RuntimeException ignored) { }
        }
        return n;
    }

    private static String field(String json, String name) {
        try {
            Object o = Json.read(json);
            Object v = o instanceof Map ? ((Map<?, ?>) o).get(name) : null;
            return v == null ? null : String.valueOf(v);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String clip(String s) { return s.length() <= 120 ? s : s.substring(0, 120) + "…"; }
}
