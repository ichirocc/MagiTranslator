package nie.translator.rtranslator.bigtr;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Plain Java: the body is the fixture's to the letter, and waiting and fetching against a fake Kaggle */
public class KaggleBatchTest {
    static int failed;

    static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    static String read(String p) throws Exception { return new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8); }

    static final class Fake implements KaggleJob.Http {
        String[] states = {"KernelWorkerStatus.QUEUED", "KernelWorkerStatus.RUNNING", "KernelWorkerStatus.COMPLETE"};
        String job = "{\"job\":\"j1\",\"stage\":\"done\"}", oldJob = "{\"job\":\"j0\",\"stage\":\"done\"}";
        String file = "{\"v\":1,\"req\":\"p\",\"ok\":true}\n{\"v\":1,\"id\":\"s0\",\"text\":\" a \"}\n{\"v\":1,\"error\":\"too_long\",\"id\":\"s1\"}\n{\"v\":1,\"id\":\"s2\",\"text\":\"b\"}\n";
        int at, old, breaks, code = 200, busyFiles, busyAnswers;
        public KaggleJob.Reply call(String method, String url, String auth, String body) {
            if (url.contains("/kernels/status")) {
                if (breaks-- > 0) throw new IllegalStateException("line broke");
                if (code != 200) return new KaggleJob.Reply(code, "");
                String st = states[Math.min(at++, states.length - 1)];
                return new KaggleJob.Reply(200, st == null ? "{}" : "{\"status\":\"" + st + "\"}");
            }
            if (url.endsWith("/job.json") && busyFiles-- > 0 || url.endsWith(KaggleJob.ANSWERS) && busyAnswers-- > 0) return new KaggleJob.Reply(503, "<html>");
            if (url.endsWith("/job.json")) return job == null ? new KaggleJob.Reply(404, "") : new KaggleJob.Reply(200, old-- > 0 ? oldJob : job);
            return new KaggleJob.Reply(200, file);
        }
    }

    static final class Time implements KaggleJob.Clock {
        long t;
        int sleeps, giveUpAt = -1;
        public long now() { return t; }
        public boolean sleep(long ms) { t += ms; return ++sleeps != giveUpAt; }
    }

    static KaggleBatch.Result fetch(Fake f, Time t) { return KaggleBatch.fetch(f, t, "u", "k", "j1", 40 * 60_000, new ArrayList<String>()::add); }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        String template = read("app/src/main/assets/bigtr_kaggle_batch.py");
        Map<?, ?> c = (Map<?, ?>) Json.read(read("app/src/test/resources/bigtr/kaggle_batch.json")), in = (Map<?, ?>) c.get("in"), want = (Map<?, ?>) c.get("body");
        Map<?, ?> got = (Map<?, ?>) Json.read(KaggleBatch.body(template, (String) in.get("user"), (List<String>) in.get("lines"), (String) in.get("model"),
                (String) in.get("ref"), ((Number) in.get("max_min")).intValue(), (String) in.get("job")));
        check(got.keySet().equals(want.keySet()), "the same fields: " + got.keySet() + " " + want.keySet());
        for (Object k : want.keySet()) check(Json.write(want.get(k)).equals(Json.write(got.get(k))), "field " + k + ("text".equals(k) ? "" : ": " + got.get(k)));

        List<String> lines = KaggleBatch.lines(Arrays.asList(new KaggleBatch.Item("s0", "ja", "ne", "「はい」\nです")), "qwen32");
        Map<?, ?> cmd = (Map<?, ?>) Json.read(lines.get(0)), one = (Map<?, ?>) Json.read(lines.get(1));
        check(lines.size() == 2 && "/cmd".equals(cmd.get("path")) && "user".equals(((Map<?, ?>) cmd.get("body")).get("by")) && "qwen32".equals(((Map<?, ?>) ((Map<?, ?>) cmd.get("body")).get("args")).get("model")), "prepare first");
        check(!lines.get(1).contains("\n") && "/translate".equals(one.get("path")) && "「はい」\nです".equals(((Map<?, ?>) one.get("body")).get("text")), "one line each");
        // the words that go with a sentence: only where there are some, and no more than the other side takes
        List<String[]> many = new ArrayList<>();
        for (int i = 0; i < 60; i++) many.add(new String[]{"w" + i, "x" + i});
        List<String> worded = KaggleBatch.lines(Arrays.asList(new KaggleBatch.Item("s0", "ja", "ne", "a"), new KaggleBatch.Item("s1", "ja", "ne", "b"), new KaggleBatch.Item("s2", "ja", "ne", "c")), "plamo8",
                i -> "s0".equals(i.id) ? many : "s1".equals(i.id) ? new ArrayList<>() : null);
        List<?> words = (List<?>) ((Map<?, ?>) ((Map<?, ?>) Json.read(worded.get(1))).get("body")).get("glossary");
        check(words != null && words.size() == 50 && "[w0, x0]".equals(String.valueOf(words.get(0))), "the first 50 words: " + words);
        check(!worded.get(2).contains("glossary") && !worded.get(3).contains("glossary") && !lines.get(1).contains("glossary"), "none where there are none");
        check(KaggleBatch.minutes(4) == 10 && KaggleBatch.minutes(4000) == KaggleBatch.MAX_MIN, "minutes");

        Time t;
        Fake f = new Fake();
        KaggleBatch.Result r = fetch(f, new Time());
        check(r.failure == null && r.texts.size() == 2 && "a".equals(r.texts.get("s0")) && !r.texts.containsKey("s1"), "fetched: " + r.failure + " " + r.texts);
        f = new Fake(); f.states = new String[]{"complete"}; f.old = 2;
        r = fetch(f, new Time());
        check(r.failure == null && r.texts.size() == 2, "the run before is not taken: " + r.failure);
        f = new Fake(); f.states = new String[]{"error", "running", "complete"}; f.old = 1;
        r = fetch(f, new Time());
        check(r.failure == null, "nor its error: " + r.failure);
        f = new Fake(); f.states = new String[]{"complete"}; f.old = 1000;
        r = fetch(f, new Time());
        check(r.failure != null && r.failure.contains("別の回") && r.texts.isEmpty(), "only another run's files: " + r.failure);
        f = new Fake(); f.job = "{\"job\":\"j1\",\"stage\":\"failed\",\"why\":\"engine\"}"; f.file = "";
        r = fetch(f, new Time());
        check(r.failure != null && r.failure.contains("engine") && !r.later, "failed over there: " + r.failure);
        f = new Fake(); f.states = new String[]{"error"}; f.job = null;
        r = fetch(f, new Time());
        check(r.failure != null && r.failure.contains("ERROR"), "an error without files: " + r.failure);
        f = new Fake(); f.states = new String[160]; f.states[158] = "running"; f.states[159] = "complete";
        t = new Time();
        r = fetch(f, t);
        check(r.failure == null && t.t > 40 * 60_000, "an answer without a state is the queue, longer than the run may take: " + r.failure + " " + t.t);
        f = new Fake(); f.states = new String[]{null};
        r = fetch(f, new Time());
        check(r.later && r.failure.contains("QUEUED"), "a queue without an end: later: " + r.failure);
        f = new Fake(); f.breaks = 15;
        check(fetch(f, new Time()).failure == null, "a minute without a line is passed over");
        f = new Fake(); f.breaks = 1000;
        r = fetch(f, new Time());
        check(r.failure != null && r.failure.contains("つながりません") && r.later, "three minutes end the wait: " + r.failure);
        f = new Fake(); f.states = new String[]{"running"};
        check(fetch(f, new Time()).failure.contains("終わりません"), "never ends");
        t = new Time(); t.giveUpAt = 2;
        f = new Fake(); f.states = new String[]{"running"};
        check(fetch(f, t).failure.contains("やめました"), "the user stops waiting");
        f = new Fake(); f.busyFiles = 3; f.busyAnswers = 3;
        r = fetch(f, new Time());
        check(r.failure == null && r.texts.size() == 2, "a busy server at the end does not lose the translations: " + r.failure);
        f = new Fake(); f.states = new String[]{"complete"}; f.busyFiles = 40;
        t = new Time();
        r = fetch(f, t);
        check(r.failure == null || r.later, "nor for longer: " + r.failure);
        f = new Fake(); f.busyAnswers = 1000;
        r = fetch(f, new Time());
        check(r.later && r.failure != null, "answers that cannot be fetched now stay for later: " + r.failure);
        f = new Fake(); f.code = 404;
        t = new Time();
        r = fetch(f, t);
        check(r.failure != null && r.failure.contains("届いていません") && !r.later && t.t < 120_000, "never put: known after a while: " + r.failure);
        f = new Fake(); f.code = 401;
        r = fetch(f, new Time());
        check(r.refused && r.later, "the key ran out on the way: the run is not thrown away");
        f = new Fake(); f.code = 429;
        r = fetch(f, new Time());
        check(r.later && !r.refused, "asked too often: later");
        f = new Fake(); f.job = "{\"job\":\"j1\",\"stage\":\"run\"}"; f.states = new String[]{"cancelAcknowledged"}; f.file = "{\"id\":\"s0\",\"text\":\"a\"}\n{\"id\":\"s2\",\"te";
        r = fetch(f, new Time());
        check(r.failure != null && r.texts.size() == 1 && !r.later, "ended by its time: what was done is taken, the line cut in the middle is not: " + r.texts);
        check(KaggleBatch.put((m, u, a, b) -> { throw new java.net.SocketTimeoutException("read"); }, "u", "k", "{}") == null, "no answer to the put: it may be there");
        check(KaggleBatch.put((m, u, a, b) -> new KaggleJob.Reply(502, ""), "u", "k", "{}") == null, "nor from a busy server");
        check(KaggleBatch.put((m, u, a, b) -> { throw new java.net.UnknownHostException("x"); }, "u", "k", "{}") != null, "no line at all: nothing was put");
        check(KaggleBatch.put((m, u, a, b) -> new KaggleJob.Reply(401, ""), "u", "k", "{}").contains("（401"), "the key is refused");
        f = new Fake(); f.file = "{\"req\":\"p\",\"error\":\"too_big\"}\n{\"id\":\"s0\",\"error\":\"not_ready\"}\n";
        check(fetch(f, new Time()).failure.contains("入りません"), "one graphics card only: said so");
        f = new Fake(); f.file = "{\"id\":\"s0\",\"error\":\"not_ready\"}\n";
        check(fetch(f, new Time()).failure.contains("動き出しません"), "the model did not start: said so");
        KaggleJob.Http refuses = (m, u, a, b) -> new KaggleJob.Reply(200, "{\"error\":\"Maximum weekly GPU quota reached\"}");
        check(KaggleBatch.put(refuses, "u", "k", "{}").contains("quota") && KaggleBatch.put((m, u, a, b) -> new KaggleJob.Reply(200, "{\"error\":\"\"}"), "u", "k", "{}") == null, "put");
        check(KaggleJob.auth("u", "KGAT_x").equals("Bearer KGAT_x") && KaggleJob.auth("u", "k").equals("Basic dTpr"), "both forms of the key");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("KaggleBatchTest: all passed");
    }
}
