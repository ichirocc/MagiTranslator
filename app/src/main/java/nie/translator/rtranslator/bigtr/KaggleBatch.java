package nie.translator.rtranslator.bigtr;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sentences translated together by the large model on the user's own Kaggle account: a private script holding the
 *  sentences is put there, runs on its two T4, and its files are fetched. The template (assets/bigtr_kaggle_batch.py)
 *  and the body are those of ColabMagi's bigtr/kaggle_job.py (its version: {@link Catalog.One#ref}), checked against its fixture. Plain Java;
 *  the key is passed in and never kept, logged or put into the script. */
public final class KaggleBatch {
    private KaggleBatch() {}

    /** the longest run while this road is new */
    public static final int MAX_MIN = 15;
    /** an earlier run's state and files can still be served right after a put */
    private static final long OLD_MS = 90_000;
    /** a line that is gone for this long ends the wait; the run goes on and is fetched later */
    private static final long GONE_MS = 180_000;
    /** the longest wait for a machine with graphics cards (31 minutes were seen on 12-30); it uses none of the week's time */
    public static final long QUEUE_MS = 3 * 60 * 60_000;

    public static final class Item {
        public final String id, src, tgt, text;
        public Item(String id, String src, String tgt, String text) { this.id = id; this.src = src; this.tgt = tgt; this.text = text; }
    }

    public static final class Result {
        /** id to translation; what the other side did not translate is missing */
        public final Map<String, String> texts = new LinkedHashMap<>();
        /** how far the script came, as it wrote itself (job.json); null: not read */
        public String stage;
        public long ms;
        /** the run may still give its translations: fetch again */
        public boolean later;
        /** the key is not taken any more: another one is needed to fetch them */
        public boolean refused;
        /** null: it came to its end */
        public String failure;
    }

    /** as kaggle_job.py's max_min_for, and never over {@link #MAX_MIN} */
    public static int minutes(int sentences) { return Math.min(MAX_MIN, Math.max(10, Math.min(60, 8 + sentences / 40))); }

    /** as many as the other side takes with one sentence (its max_glossary) */
    private static final int MOST_HINTS = 50;

    public static List<String> lines(List<Item> items, String model) { return lines(items, model, i -> null); }

    /** {@code hints}: the {source, target} words that go with a sentence, null or empty: none. A model that takes none leaves them out */
    public static List<String> lines(List<Item> items, String model, java.util.function.Function<Item, List<String[]>> hints) {
        List<String> out = new ArrayList<>();
        Map<String, Object> args = new LinkedHashMap<>(), cmd = new LinkedHashMap<>();
        args.put("model", model);
        cmd.put("req", "p");
        cmd.put("cmd", "prepare");
        cmd.put("args", args);
        cmd.put("by", "user");
        out.add(line("/cmd", cmd));
        for (Item i : items) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", i.id);
            b.put("src", i.src);
            b.put("tgt", i.tgt);
            b.put("text", i.text);
            List<String[]> h = hints.apply(i);
            if (h != null && !h.isEmpty()) {
                List<Object> g = new ArrayList<>();
                for (String[] row : h.subList(0, Math.min(h.size(), MOST_HINTS))) g.add(new Object[]{row[0], row[1]});
                b.put("glossary", g);
            }
            out.add(line("/translate", b));
        }
        return out;
    }

    private static String line(String path, Map<String, Object> body) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("path", path);
        m.put("body", body);
        return Json.write(m);
    }

    /** POST /api/v1/kernels/push: private, two T4, the stored engine and model joined to it */
    public static String body(String template, String user, List<String> lines, String model, String ref, int maxMin, String job) {
        if (!job.matches("[A-Za-z0-9._-]{1,64}") || !ref.matches("[A-Za-z0-9._/-]{1,100}") || !model.matches("[A-Za-z0-9._-]{1,64}")) throw new IllegalArgumentException("job, ref or model");
        String text = template
                .replace("@@REQ_B64@@", Base64.getEncoder().encodeToString(String.join("\n", lines).getBytes(StandardCharsets.UTF_8)))
                .replace("@@ECHO@@", "False").replace("@@REF@@", ref).replace("@@MAX_MIN@@", String.valueOf(maxMin))
                .replace("@@JOB@@", job).replace("@@ONLINE@@", "False");
        if (text.contains("@@")) throw new IllegalArgumentException("template");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("slug", user + "/" + KaggleJob.SLUG);
        b.put("newTitle", KaggleJob.SLUG);
        b.put("text", text);
        b.put("language", "python");
        b.put("kernelType", "script");
        b.put("isPrivate", true);
        b.put("enableInternet", true);
        b.put("sessionTimeoutSeconds", (maxMin + 10) * 60);
        b.put("enableGpu", true);
        b.put("machineShape", "NvidiaTeslaT4");
        b.put("kernelDataSources", Arrays.<Object>asList(user + "/magi-bigtr-engine",
                user + "/magi-bigtr-model-" + model.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "")));
        return Json.write(b);
    }

    /** puts the script there; null: it is there, or may be ({@link #fetch} finds out): a second put would use the time of the graphics cards twice; else why not */
    public static String put(KaggleJob.Http http, String user, String key, String body) {
        try {
            KaggleJob.Reply p = http.call("POST", KaggleJob.HOST + "/api/v1/kernels/push", KaggleJob.auth(user, key), body);
            Map<?, ?> m = map(p.body);
            if (p.code / 100 == 5) return null;
            Object error = m == null ? null : m.get("error");
            if (p.code / 100 != 2 || error != null && !String.valueOf(error).isEmpty())
                return "置けませんでした（" + p.code + (error == null || String.valueOf(error).isEmpty() ? "" : " " + clip(String.valueOf(error))) + "）";
            return null;
        } catch (java.net.UnknownHostException | java.net.ConnectException | java.net.NoRouteToHostException | javax.net.ssl.SSLHandshakeException e) {   //nothing left the phone
            return "つながりませんでした（" + e.getClass().getSimpleName() + "）";
        } catch (java.io.IOException e) {   //the line broke while it was put, or before the answer
            return null;
        } catch (Exception e) {
            return "つながりませんでした（" + e.getClass().getSimpleName() + "）";
        }
    }

    /** waits for the run with this number ({@link #QUEUE_MS} for its start, then {@code waitMs}) and fetches its translations; also for one that was put before the app was closed */
    public static Result fetch(KaggleJob.Http http, KaggleJob.Clock clock, String user, String key, String job, long waitMs, KaggleJob.Listener say) {
        Result r = new Result();
        String auth = KaggleJob.auth(user, key), last = "";
        long t0 = clock.now();
        long gone = -1, ran = -1;
        try {
            while (true) {
                long waited = r.ms = clock.now() - t0;
                if (ran < 0 ? waited > QUEUE_MS : waited - ran > waitMs) { r.later = true; r.failure = "待っても終わりませんでした（最後の状態 " + (last.isEmpty() ? "なし" : last) + "）"; return r; }
                Map<?, ?> m;
                KaggleJob.Reply own;
                String st;
                try {
                    KaggleJob.Reply s = http.call("GET", KaggleJob.HOST + "/api/v1/kernels/status?userName=" + user + "&kernelSlug=" + KaggleJob.SLUG, auth, null);
                    if (s.code == 401) { r.later = r.refused = true; r.failure = "鍵が使えなくなっています。設定し直すと、あとで受け取れます"; return r; }
                    if (missing(s)) {
                        if (waited > OLD_MS) { r.failure = "Kaggle に届いていませんでした。もう一度押してください"; return r; }
                        gone = -1;
                        if (!clock.sleep(KaggleJob.pollMs(waited))) return stopped(r);
                        continue;
                    }
                    m = map(ok(s));
                    if (m == null) throw new java.io.IOException("no state");
                    //an answer without a state: it still waits for a machine (seen on 12-30)
                    st = m.get("status") == null ? "QUEUED" : String.valueOf(m.get("status")).toUpperCase(Locale.ROOT);
                    if (ran < 0 && st.contains("RUNNING")) ran = waited;
                    if (!st.equals(last)) { last = st; say.step(st); }
                    boolean broke = st.contains("ERROR") || st.contains("CANCEL");
                    if (broke || st.contains("COMPLETE")) {
                        Map<?, ?> state = map(there(file(http, auth, user, "job.json")));
                        if (state != null && job.equals(state.get("job"))) {
                            r.stage = String.valueOf(state.get("stage"));
                            own = file(http, auth, user, KaggleJob.ANSWERS);
                            if (own.code / 100 != 2 && !(broke && missing(own))) throw new java.io.IOException("answers " + own.code);   //they are there: once more
                            if (own.code / 100 == 2) texts(own.body, r.texts);
                            if (broke) r.failure = "途中で止まりました（" + st + "、段 " + r.stage + "）";
                            else if (!"done".equals(r.stage)) r.failure = "訳し終わりませんでした（段 " + r.stage + (state.get("why") == null ? "" : "、" + state.get("why")) + "）";
                            else if (r.texts.isEmpty()) r.failure = none(own.body);
                            return r;
                        }
                        if (waited > OLD_MS) {
                            r.failure = broke ? "動きませんでした（" + st + (m.get("failureMessage") == null ? "" : " " + clip(String.valueOf(m.get("failureMessage")))) + "）"
                                    : "この回の答えが見つかりません（別の回の物が残っています）";
                            return r;
                        }
                    }
                    gone = -1;
                } catch (Exception e) {   // a break in the line is not the end: the run goes on over there
                    if (gone < 0) gone = waited;
                    if (waited - gone >= GONE_MS) throw e;
                }
                if (!clock.sleep(KaggleJob.pollMs(waited))) return stopped(r);
            }
        } catch (Exception e) {
            r.later = true;
            r.failure = "つながりませんでした（" + e.getClass().getSimpleName() + "）。あとで受け取れます";
        }
        r.ms = clock.now() - t0;
        return r;
    }

    private static Result stopped(Result r) {
        r.later = true;
        r.failure = "待つのをやめました。あとで受け取れます";
        return r;
    }

    /** a server that is busy for a moment is a break in the line, not an answer */
    private static String ok(KaggleJob.Reply r) throws java.io.IOException {
        if (r.code / 100 != 2) throw new java.io.IOException("code " + r.code);
        return r.body;
    }

    private static boolean missing(KaggleJob.Reply r) { return r.code == 404 || r.code == 403; }

    /** "" for a file that is not there */
    private static String there(KaggleJob.Reply r) throws java.io.IOException { return missing(r) ? "" : ok(r); }

    private static KaggleJob.Reply file(KaggleJob.Http http, String auth, String user, String name) throws Exception {
        return http.call("GET", KaggleJob.HOST + "/api/v1/kernels/output/download/" + user + "/" + KaggleJob.SLUG + "/" + name, auth, null);
    }

    /** the script came to its end without a translation: only the lines say why */
    private static String none(String file) {
        boolean notReady = false;
        for (String line : file.split("\n")) {
            Map<?, ?> m = map(line);
            Object e = m == null ? null : m.get("error");
            if ("too_big".equals(e)) return "割り当てられた機械にモデルが入りませんでした。時間をおいて、もう一度押してください";
            notReady |= "not_ready".equals(e);
        }
        return notReady ? "モデルが動き出しませんでした。時間をおいて、もう一度押してください" : "訳が 1 つも入っていません";
    }

    /** the lines of the answer file that hold a translation */
    static void texts(String file, Map<String, String> into) {
        for (String line : file.split("\n")) {
            Map<?, ?> m = map(line);
            if (m == null || m.get("error") != null || !(m.get("id") instanceof String) || !(m.get("text") instanceof String)) continue;
            String t = ((String) m.get("text")).trim();
            if (!t.isEmpty()) into.put((String) m.get("id"), t);
        }
    }

    private static Map<?, ?> map(String json) {
        try {
            Object o = Json.read(json);
            return o instanceof Map ? (Map<?, ?>) o : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String clip(String s) { return s.length() <= 120 ? s : s.substring(0, 120) + "…"; }
}
