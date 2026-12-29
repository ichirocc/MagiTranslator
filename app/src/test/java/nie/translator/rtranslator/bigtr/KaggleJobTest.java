package nie.translator.rtranslator.bigtr;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Plain Java, run by the release workflow: the three steps of the Kaggle road against a fake Kaggle */
public class KaggleJobTest {
    static int failed;
    static final String M = "0123456789abcdef";

    static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    static final class Fake implements KaggleJob.Http {
        final List<String> calls = new ArrayList<>(), auths = new ArrayList<>();
        String pushed;
        int pushCode = 200;
        String pushReply = "{\"ref\":\"/code/u/magi-bigtr-batch\",\"error\":\"\"}";
        String[] states = {"queued", "running", "complete"};
        int at, fetchCode = 200;
        String old = "{\"req\":\"p\",\"ok\":true}\n{\"id\":\"s0\",\"text\":\"a\"}\n\n{\"id\":\"s1\",\"text\":\"b\"}\n", file = old + "\n{\"mark\": \"" + M + "\"}\n";
        int oldFetches, breaks;

        public KaggleJob.Reply call(String method, String url, String auth, String body) {
            calls.add(method + " " + url.substring(KaggleJob.HOST.length()));
            auths.add(auth);
            if (url.endsWith("/kernels/push")) { pushed = body; return new KaggleJob.Reply(pushCode, pushReply); }
            if (url.contains("/kernels/status") && breaks-- > 0) throw new IllegalStateException("line broke");
            if (url.contains("/kernels/status")) return new KaggleJob.Reply(200, "{\"status\":\"" + states[Math.min(at++, states.length - 1)] + "\"}");
            return new KaggleJob.Reply(fetchCode, oldFetches-- > 0 ? old : file);
        }
    }

    static final class Time implements KaggleJob.Clock {
        long t;
        int sleeps, giveUpAt = -1;
        public long now() { return t; }
        public boolean sleep(long ms) { t += ms; return ++sleeps != giveUpAt; }
    }

    public static void main(String[] args) {
        List<String> said = new ArrayList<>();
        Fake f = new Fake();
        KaggleJob.Result r = KaggleJob.run(f, new Time(), "u", "secret", "print(1)", M, said::add);
        check(r.ok() && r.answers == 3 && r.runMs == 9_000, "all three steps pass: " + r.failure + " " + r.answers + " " + r.runMs);
        check(f.calls.get(0).equals("POST /api/v1/kernels/push") && f.calls.get(1).equals("GET /api/v1/kernels/status?userName=u&kernelSlug=magi-bigtr-batch")
                && f.calls.get(f.calls.size() - 1).equals("GET /api/v1/kernels/output/download/u/magi-bigtr-batch/replies.jsonl"), "the three calls: " + f.calls);
        Map<?, ?> b = (Map<?, ?>) Json.read(f.pushed);
        check("u/magi-bigtr-batch".equals(b.get("slug")) && Boolean.TRUE.equals(b.get("isPrivate")) && "script".equals(b.get("kernelType"))
                && KaggleJob.marked("print(1)", M).equals(b.get("text")) && String.valueOf(b.get("text")).startsWith("print(1)\nopen(\"/kaggle/working/replies.jsonl\", \"a\"") && !b.containsKey("machineShape") && !f.pushed.contains("secret"), "private script, no GPU, no key in the body");
        check(f.auths.get(0).startsWith("Basic ") && !f.auths.get(0).contains("secret"), "an old key goes as Basic");
        check(KaggleJob.auth("u", "KGAT_abc").equals("Bearer KGAT_abc"), "a new key goes as Bearer");
        for (String s : said) check(!s.contains("secret"), "the key is in no line");
        check(KaggleJob.pollMs(0) == 3_000 && KaggleJob.pollMs(60_000) == 10_000 && KaggleJob.pollMs(5 * 60_000) == 30_000, "looked at closely first, seldom later");
        f = new Fake(); f.states = new String[]{"", "weird", "complete"};
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, new ArrayList<String>()::add);
        check(r.ok(), "an empty or unknown state is not yet: " + r.failure);
        check(said.size() == 6, "lines: put, three states, done, fetched: " + said);

        f = new Fake(); f.pushCode = 401; f.pushReply = "{\"message\":\"Unauthenticated\"}";
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(!r.pushed && r.failure.contains("401") && f.calls.size() == 1, "a refused key stops at the first step");
        f = new Fake(); f.pushReply = "{\"error\":\"Maximum batch CPU session count of 5 reached\"}";
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(!r.pushed && r.failure.contains("Maximum"), "an error in a 200 answer is a failure");
        f = new Fake(); f.states = new String[]{"running", "error"};
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(r.pushed && !r.finished && r.failure.contains("ERROR"), "a failed run");
        f = new Fake(); f.states = new String[]{"running"};
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(!r.finished && r.failure.contains("20 分"), "a run that never ends is given up");
        f = new Fake(); f.states = new String[]{"running"};
        Time t = new Time(); t.giveUpAt = 2;
        r = KaggleJob.run(f, t, "u", "k", "x", M, said::add);
        check(!r.finished && r.failure.contains("やめました"), "the user gives up");
        f = new Fake(); f.fetchCode = 404;
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(r.finished && !r.fetched && r.failure.contains("404"), "no answer file");
        f = new Fake(); f.file = "{\"mark\": \"" + M + "\"}";
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(!r.fetched && !r.ok(), "a file with no JSON line");

        f = new Fake(); f.states = new String[]{"complete"}; f.oldFetches = 2;
        said.clear();
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(r.ok() && r.answers == 3 && said.toString().contains("前の回"), "the answer file of the run before is not taken: " + r.failure + " " + said);
        f = new Fake(); f.breaks = 2;
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(r.ok(), "two breaks in the line while waiting are passed over: " + r.failure);
        f = new Fake(); f.breaks = 3;
        r = KaggleJob.run(f, new Time(), "u", "k", "x", M, said::add);
        check(!r.ok() && r.failure.contains("つながりません"), "three in a row end the trial");
        check(KaggleJob.hasMark("{\"id\":\"s0\"}\n\n{\"mark\": \"" + M + "\"}\n", M) && !KaggleJob.hasMark("{\"mark\": \"other000\"}", M) && !KaggleJob.hasMark("<html>", M), "the mark is read from the file");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("KaggleJobTest: all passed");
    }
}
