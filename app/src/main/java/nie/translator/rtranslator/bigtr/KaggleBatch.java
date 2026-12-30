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
 *  and the body are those of ColabMagi's bigtr/kaggle_job.py at {@link #REF}, checked against its fixture. Plain Java;
 *  the key is passed in and never kept, logged or put into the script. */
public final class KaggleBatch {
    private KaggleBatch() {}

    /** the version of ColabMagi that the script fetches over there: the one that passed on the real Kaggle (without a GPU, 12-30) */
    public static final String REF = "4dd261ad68fd899b3458293b9f6b3a22c33b33c8";
    /** the user's choice, kept ready in their account */
    public static final String MODEL = "qwen32", MODEL_NAME = "Qwen3 32B";
    /** the longest run while this road is new */
    public static final int MAX_MIN = 15;
    /** an earlier run's state and files can still be served right after a put */
    private static final long OLD_MS = 90_000;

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
        /** null: it came to its end */
        public String failure;
    }

    /** as kaggle_job.py's max_min_for, and never over {@link #MAX_MIN} */
    public static int minutes(int sentences) { return Math.min(MAX_MIN, Math.max(10, Math.min(60, 8 + sentences / 40))); }

    public static List<String> lines(List<Item> items, String model) {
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

    /** puts the script there; null: it is there, else why not */
    public static String put(KaggleJob.Http http, String user, String key, String body) {
        try {
            KaggleJob.Reply p = http.call("POST", KaggleJob.HOST + "/api/v1/kernels/push", KaggleJob.auth(user, key), body);
            Map<?, ?> m = map(p.body);
            Object error = m == null ? null : m.get("error");
            if (p.code / 100 != 2 || error != null && !String.valueOf(error).isEmpty())
                return "置けませんでした（" + p.code + (error == null || String.valueOf(error).isEmpty() ? "" : " " + clip(String.valueOf(error))) + "）";
            return null;
        } catch (Exception e) {
            return "つながりませんでした（" + e.getClass().getSimpleName() + "）";
        }
    }

    /** waits for the run with this number and fetches its translations; also for one that was put before the app was closed */
    public static Result fetch(KaggleJob.Http http, KaggleJob.Clock clock, String user, String key, String job, long waitMs, KaggleJob.Listener say) {
        Result r = new Result();
        String auth = KaggleJob.auth(user, key), last = "";
        long t0 = clock.now();
        int lost = 0;
        try {
            while (true) {
                long waited = r.ms = clock.now() - t0;
                if (waited > waitMs) { r.failure = "待っても終わりませんでした（最後の状態 " + (last.isEmpty() ? "なし" : last) + "）"; return r; }
                Map<?, ?> m;
                KaggleJob.Reply own;
                String st;
                try {
                    m = map(ok(http.call("GET", KaggleJob.HOST + "/api/v1/kernels/status?userName=" + user + "&kernelSlug=" + KaggleJob.SLUG, auth, null)));
                    st = m == null || m.get("status") == null ? "" : String.valueOf(m.get("status")).toUpperCase(Locale.ROOT);
                    if (!st.equals(last)) { last = st; say.step("状態: " + word(st)); }
                    boolean broke = st.contains("ERROR") || st.contains("CANCEL");
                    if (broke || st.contains("COMPLETE")) {
                        Map<?, ?> state = map(ok(file(http, auth, user, "job.json")));
                        if (state != null && job.equals(state.get("job"))) {
                            r.stage = String.valueOf(state.get("stage"));
                            own = file(http, auth, user, KaggleJob.ANSWERS);
                            if (own.code / 100 == 2) texts(own.body, r.texts);
                            if (broke) r.failure = "途中で止まりました（" + st + "、段 " + r.stage + "）";
                            else if (!"done".equals(r.stage)) r.failure = "訳し終わりませんでした（段 " + r.stage + (state.get("why") == null ? "" : "、" + state.get("why")) + "）";
                            else if (r.texts.isEmpty()) r.failure = "訳が 1 つも入っていません";
                            return r;
                        }
                        if (waited > OLD_MS) {
                            r.failure = broke ? "動きませんでした（" + st + (m.get("failureMessage") == null ? "" : " " + clip(String.valueOf(m.get("failureMessage")))) + "）"
                                    : "この回の答えが見つかりません（別の回の物が残っています）";
                            return r;
                        }
                    }
                    lost = 0;
                } catch (Exception e) {   // a break in the line is not the end: the run goes on over there
                    if (++lost >= 5) throw e;
                }
                if (!clock.sleep(KaggleJob.pollMs(waited))) { r.failure = "待つのをやめました（Kaggle の側は動き続けます。あとで受け取れます）"; return r; }
            }
        } catch (Exception e) {
            r.failure = "つながりませんでした（" + e.getClass().getSimpleName() + "）。あとで受け取れます";
        }
        r.ms = clock.now() - t0;
        return r;
    }

    private static String word(String st) {
        if (st.contains("QUEUED")) return "順番待ち";
        if (st.contains("RUNNING")) return "動いています";
        if (st.contains("COMPLETE")) return "終わりました";
        return st.isEmpty() ? "まだ分かりません" : st;
    }

    private static String ok(KaggleJob.Reply r) { return r.code / 100 == 2 ? r.body : ""; }

    private static KaggleJob.Reply file(KaggleJob.Http http, String auth, String user, String name) throws Exception {
        return http.call("GET", KaggleJob.HOST + "/api/v1/kernels/output/download/" + user + "/" + KaggleJob.SLUG + "/" + name, auth, null);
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
