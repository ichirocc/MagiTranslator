package nie.translator.rtranslator.bigtr;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The phone's side of the high-accuracy mode on the desk (plain Java: javac + java, no Android).
 * With -Dbigtr.serve=<python script> the same calls also go to the other side's reference (ColabMagi bigtr/proto.py
 * behind a line-by-line pipe), so both sides are seen to agree on wire version 1.
 */
public class BigTrTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    /** a made-up other side: answers by path, counts calls, may stay silent */
    private static final class Fake implements BigTr.Carrier {
        final List<String> bodies = new ArrayList<>();
        String health = "{\"v\":1,\"boot\":\"b1\",\"ready\":true,\"phase\":\"ready\",\"model\":{\"id\":\"m1\"},\"caps\":[\"glossary\"],\"options_schema\":[],\"limits\":{\"max_chars\":20,\"max_history\":2,\"max_glossary\":1},\"new_field\":{\"x\":[1,2]}}";
        String answer;
        int silent;

        @Override
        public String call(String path, String body, long waitMs) throws Exception {
            if (path.equals("/health")) return health;
            bodies.add(body);
            if (silent > 0) { silent--; throw new java.io.IOException("no answer"); }
            return answer;
        }
    }

    public static void main(String[] args) throws Exception {
        // JSON: what is written is read back the same, escapes and Devanagari included
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", "x\"y\\z\n\u0001 नमस्ते");
        m.put("n", 3);
        m.put("f", 2.5);
        m.put("l", Arrays.asList(true, null, "s"));
        Object back = Json.read(Json.write(m));
        check(back instanceof Map && "x\"y\\z\n\u0001 नमस्ते".equals(((Map<?, ?>) back).get("a")) && Double.valueOf(3).equals(((Map<?, ?>) back).get("n"))
                && ((List<?>) ((Map<?, ?>) back).get("l")).get(1) == null, "JSON round trip: " + Json.write(m));
        check(Json.write(m).contains("\"n\":3,") && Json.write(m).contains("\"f\":2.5"), "whole numbers are written without a point");
        check("é".equals(Json.read("\"\\u00e9\"")), "\\u escapes are read");
        for (String bad : new String[]{"", "{", "{\"a\":}", "[1,]", "{\"a\":1} x", "nul"}) {
            boolean threw = false;
            try { Json.read(bad); } catch (IllegalArgumentException e) { threw = true; }
            check(threw, "not JSON is refused: " + bad);
        }

        Fake f = new Fake();
        BigTr b = new BigTr(f);
        // before /health was asked nothing leaves the phone
        check(BigTr.waitFor(5, 8000) == 8000 && BigTr.waitFor(45, 8000) == 15250 && BigTr.waitFor(400, 8000) == 30000, "a long sentence is waited for longer, not for ever");
        check(!b.translate("u-1", "ja", "ne", "はい", null, null, null).remote() && f.bodies.isEmpty(), "no health: the phone's own model, nothing sent");
        BigTr.Health h = b.refresh();
        check(h != null && h.ready && "m1".equals(h.modelId) && h.caps.contains("glossary") && h.maxChars == 20 && "b1".equals(h.boot), "health is read, unknown fields ignored");

        // a translation: the core fields, glossary cut to the limit, history left out (not in caps), options as given
        f.answer = "{\"v\":1,\"id\":\"u-2\",\"text\":\"हो\",\"model\":\"m1\",\"ms\":5,\"used\":[\"glossary\"],\"later\":1}";
        List<String[]> gl = Arrays.asList(new String[]{"薬", "औषधि"}, new String[]{"水", "पानी"});
        List<Map<String, Object>> hist = new ArrayList<>();
        hist.add(new LinkedHashMap<>());
        Map<String, Object> opt = new LinkedHashMap<>();
        opt.put("style", "polite");
        BigTr.Outcome o = b.translate("u-2", "ja", "ne", "はい", gl, hist, opt);
        Map<?, ?> sent = (Map<?, ?>) Json.read(f.bodies.get(0));
        check(o.remote() && "हो".equals(o.text) && "m1".equals(o.model) && o.used.equals(Arrays.asList("glossary")), "the large model's translation is taken");
        check(Double.valueOf(1).equals(sent.get("v")) && "u-2".equals(sent.get("id")) && "ja".equals(sent.get("src")) && "ne".equals(sent.get("tgt")) && "はい".equals(sent.get("text")), "the core fields are sent");
        check(((List<?>) sent.get("glossary")).size() == 1 && !sent.containsKey("history") && "polite".equals(((Map<?, ?>) sent.get("options")).get("style")), "glossary cut to the limit, history not sent without the cap, options sent");

        // too long: not sent at all
        int n = f.bodies.size();
        check("too_long".equals(b.translate("u-3", "ja", "ne", "あああああああああああああああああああああ", null, null, null).reason) && f.bodies.size() == n, "over max_chars: not sent");

        // one silence: sent again once with the same body, then taken
        f.silent = 1;
        f.answer = "{\"v\":1,\"id\":\"u-4\",\"text\":\"ठीक\",\"used\":[]}";
        n = f.bodies.size();
        o = b.translate("u-4", "ja", "ne", "はい", null, null, null);
        check("m1".equals(o.model), "an answer without model: the model /health named");
        check(o.remote() && f.bodies.size() == n + 2 && f.bodies.get(n).equals(f.bodies.get(n + 1)), "one resend with the same id and body");
        // two silences: the phone's own model
        f.silent = 2;
        check("timeout".equals(b.translate("u-5", "ja", "ne", "はい", null, null, null).reason), "no answer twice: the phone's own model");

        // an answer for another id, an empty text, no JSON: never shown
        f.answer = "{\"v\":1,\"id\":\"u-9\",\"text\":\"x\"}";
        check("bad_answer".equals(b.translate("u-6", "ja", "ne", "はい", null, null, null).reason), "another id's answer is not shown");
        f.answer = "{\"v\":1,\"id\":\"u-7\",\"text\":\"  \"}";
        check("bad_answer".equals(b.translate("u-7", "ja", "ne", "はい", null, null, null).reason), "an empty translation is not shown");
        f.answer = "<html>";
        f.silent = 0;
        check("timeout".equals(b.translate("u-8", "ja", "ne", "はい", null, null, null).reason), "an answer that is not JSON counts as none");

        // errors: the phone's own model; not_ready asks /health again first
        f.answer = "{\"v\":1,\"error\":\"internal\"}";
        check("internal".equals(b.translate("u-10", "ja", "ne", "はい", null, null, null).reason) && b.health() != null, "internal: own model, health kept");
        f.answer = "{\"v\":1,\"error\":\"not_ready\",\"phase\":\"load\"}";
        check("not_ready".equals(b.translate("u-11", "ja", "ne", "はい", null, null, null).reason) && b.health() == null, "not_ready: own model, health dropped");
        n = f.bodies.size();
        check("no_health".equals(b.translate("u-12", "ja", "ne", "はい", null, null, null).reason) && f.bodies.size() == n, "then nothing is sent until health is asked again");
        check(b.counts().equals("remote=2 local=9 resent=3"), "counts only: " + b.counts());

        // commands: a new request number each time, by as passed
        f.answer = "{\"v\":1,\"ok\":true}";
        b.command("prepare", java.util.Collections.singletonMap("model", (Object) "m1"), true);
        b.command("ping", null, false);
        Map<?, ?> c1 = (Map<?, ?>) Json.read(f.bodies.get(f.bodies.size() - 2)), c2 = (Map<?, ?>) Json.read(f.bodies.get(f.bodies.size() - 1));
        check("user".equals(c1.get("by")) && "app".equals(c2.get("by")) && !c1.get("req").equals(c2.get("req")) && "m1".equals(((Map<?, ?>) c1.get("args")).get("model")) && !c2.containsKey("args"), "commands carry req, by and args");

        // the page and what it remembers outlive the app and this object: no number is counted from 1 again
        Fake f2 = new Fake();
        f2.answer = f.answer;
        new BigTr(f2).command("stop", null, true);
        String r1 = (String) c1.get("req"), r2 = (String) ((Map<?, ?>) Json.read(f2.bodies.get(0))).get("req"), id = BigTr.newId("u");
        check(!r2.equals(r1) && !r2.equals(c2.get("req")) && r1.matches("c-[0-9a-z]{6,}-[0-9]+") && id.matches("u-[0-9a-z]{6,}-[0-9]+") && id.length() <= 64, "a new object goes on counting, with this start's own mark: " + r2);

        // ping: only with speech in the last two minutes, the screen on, a minute since the last
        check(BigTr.pingDue(200_000, 150_000, 100_000, true), "ping is due");
        check(!BigTr.pingDue(200_000, 150_000, 100_000, false) && !BigTr.pingDue(400_000, 150_000, 100_000, true) && !BigTr.pingDue(200_000, 150_000, 170_000, true) && !BigTr.pingDue(200_000, 0, 0, true), "no ping: screen off, no speech for two minutes, pinged just now, never heard");

        vectors();

        String serve = System.getProperty("bigtr.serve");
        if (serve != null) reference(serve);

        Fake over = new Fake();
        BigTr ended = new BigTr(over);
        check(ended.refresh().release == null, "nothing told about the machine");
        over.health = "{\"v\":1,\"boot\":\"b1\",\"phase\":\"stopped\",\"release\":{\"n\":1,\"last\":200,\"ago_s\":2}}";
        check("200".equals(ended.refresh().release), "the answer to giving the machine back: " + ended.health().release);
        over.health = "{\"v\":1,\"boot\":\"b1\",\"phase\":\"stopped\",\"release\":{\"n\":2,\"last\":\"timeout\"}}";
        check("timeout".equals(ended.refresh().release), "or why it gave none");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("BigTrTest OK" + (serve != null ? " (with the reference)" : ""));
    }

    /** the shared test data of both sides (made-up sentences only): counts, check numbers, and every message read and
     *  written back without a change */
    private static void vectors() throws Exception {
        List<String> lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("app/src/test/resources/bigtr/vectors.jsonl"), StandardCharsets.UTF_8);
        int texts = 0, talks = 0;
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            Map<?, ?> row = (Map<?, ?>) Json.read(line);
            check(row.equals(Json.read(Json.write(row))), "vector read, written and read again is the same: " + row.get("name"));
            if ("text".equals(row.get("kind"))) {
                texts++;
                String t = (String) row.get("text");
                check(BigTr.chars(t) == ((Number) row.get("cp")).intValue() && t.length() == ((Number) row.get("utf16")).intValue()
                        && t.getBytes(StandardCharsets.UTF_8).length == ((Number) row.get("utf8")).intValue()
                        && BigTr.crc(t) == ((Number) row.get("crc")).longValue(), "vector text " + row.get("name") + ": cp " + BigTr.chars(t) + " crc " + BigTr.crc(t));
            } else if ("talk".equals(row.get("kind"))) {
                talks++;
                check(row.get("body") instanceof Map && row.get("reply") instanceof Map && Double.valueOf(1).equals(((Map<?, ?>) row.get("reply")).get("v")), "vector talk " + row.get("name"));
            }
        }
        check(texts >= 14 && talks >= 10, "vectors read: " + texts + " texts, " + talks + " talks");
    }

    /** the same client against the other side's reference */
    private static void reference(String script) throws Exception {
        Process p = new ProcessBuilder("python3", script).redirectErrorStream(false).start();
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        BigTr.Carrier pipe = (path, body, wait) -> {
            w.write("{\"path\":" + Json.write(path) + ",\"body\":" + body + "}\n");
            w.flush();
            return r.readLine();
        };
        BigTr b = new BigTr(pipe);
        BigTr.Health h = b.refresh();
        check(h != null && !h.ready && "idle".equals(h.phase), "reference: idle at first");
        check("not_ready".equals(b.translate("u-1", "ja", "ne", "はい", null, null, null).reason), "reference: nothing translated before prepare");
        Map<String, Object> a = b.command("prepare", java.util.Collections.singletonMap("model", (Object) "plamo31"), false);
        check(a != null && "needs_user".equals(a.get("error")), "reference: prepare by the app is refused");
        a = b.command("prepare", java.util.Collections.singletonMap("model", (Object) "plamo31"), true);
        check(a != null && "accepted".equals(a.get("state")), "reference: prepare by the user is accepted: " + a);
        pipe.call("!advance", "{}", 0);
        check(!b.refresh().ready && "load".equals(b.health().phase), "reference: loading");
        pipe.call("!advance", "{}", 0);
        h = b.refresh();
        check(h.ready && "plamo31".equals(h.modelId) && h.caps.contains("history"), "reference: ready");
        List<Map<String, Object>> hist = new ArrayList<>();
        Map<String, Object> turn = new LinkedHashMap<>();
        turn.put("src", "ja"); turn.put("text", "前"); turn.put("tgt", "ne"); turn.put("out", "अघि");
        hist.add(turn);
        BigTr.Outcome o = b.translate("u-2", "ja", "ne", "お薬です", Arrays.asList(new String[][]{{"薬", "औषधि"}}), hist, null);
        check(o.remote() && o.text.endsWith("お薬です") && o.text.contains("g1") && "plamo31".equals(o.model) && o.used.contains("glossary") && o.used.contains("history"), "reference: translated with glossary and history: " + o.text + " " + o.used + " " + o.reason);
        check("lang".equals(b.translate("u-3", "ja", "ja", "はい", null, null, null).reason), "reference: same language refused");
        a = b.command("ping", null, false);
        check(a != null && a.get("idle_stop_at") != null, "reference: ping answered");
        a = b.command("stop", null, true);
        check(a != null && Boolean.TRUE.equals(a.get("bye")), "reference: stop says bye");
        check(b.refresh() == null || !b.health().ready, "reference: after stop not ready");
        w.close();
        p.destroy();
    }
}
