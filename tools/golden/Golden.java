import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.*;
import nie.translator.rtranslator.jane.ir.Traps;
import nie.translator.rtranslator.plamo.PlamoEngine;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.NanoViCheck;

/**
 * Sentences whose translation was once wrong in a dangerous way, translated again and compared with what a right
 * translation has to say (golden.tsv, README.md).
 *
 *   Golden check golden.tsv                 the table itself, no model: each row's own right and wrong translation against its
 *                                           rules, and the right one through the app's classes (a second, in every build)
 *   Golden run golden.tsv model.gguf [out]  through the app's own classes, in the app's order, with the public model
 *   Golden say model.gguf < dir TAB text [TAB what the other side said before]
 *                                           the translations only, for writing new rows
 */
public class Golden {
    static final String ASSETS = "app/src/main/assets/jane/";

    /** {I} in a rule: the speaker is who it happened to. Nepali: the pronouns, and the endings of a verb in the first person; Vietnamese */
    static final String[] I = {"(?<![\\u0900-\\u097F])(म|मैले|मलाई|मेरो|हामी|हामीले)(?![\\u0900-\\u0963])|[एे]ँ(?![\\u0900-\\u0963])|दिनँ|(?<![\\u0900-\\u097F])छु(?![\\u0900-\\u0963])",
            "(?<!\\p{L})tôi(?!\\p{L})"};
    static final String[] HE = {"सेवाग्राही|उहाँ|उनी", "(?<!\\p{L})(anh|cậu|cô|ông|bà|bác) (ấy|ta)(?!\\p{L})"};
    /** ja: the translation is Japanese */
    static final String JA_I = "私|わたし|僕|俺", JA_HE = "彼|彼女|利用者";
    static final Set<String> DIRS = new HashSet<>(Arrays.asList("ja-ne", "ja-vi", "ne-ja", "vi-ja"));

    /** id, direction, kind, source, must (all of them, " && "), never, right, wrong, state ("", known: the model still gets it wrong, refused: right, and the app's own check refuses it) */
    static final class Row {
        final String id, dir, kind, src, right, wrong, state;
        final List<Pattern> must = new ArrayList<>();
        final Pattern never;
        Row(String[] c) {
            id = c[0]; dir = c[1]; kind = c[2]; src = c[3]; right = c[6]; wrong = c[7]; state = c[8];
            for (String m : c[4].split(" && ")) must.add(rule(m));
            never = c[5].isEmpty() ? null : rule(c[5]);
        }
        private Pattern rule(String r) {
            int v = dir.equals("ja-vi") ? 1 : 0;
            boolean ja = dir.endsWith("-ja");
            return Pattern.compile(nfc(r.replace("{I}", ja ? JA_I : I[v]).replace("{HE}", ja ? JA_HE : HE[v])), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
        /** what is wrong with this translation, "" when nothing is */
        String fault(String out) {
            String o = nfc(out);
            for (Pattern m : must) if (!m.matcher(o).find()) return "missing: " + m;
            if (never == null) return "";
            java.util.regex.Matcher n = never.matcher(o);
            return n.find() ? "must not say: " + n.group() : "";
        }
    }

    static String nfc(String s) { return Normalizer.normalize(s, Normalizer.Form.NFC); }

    static List<Row> rows(String file) throws IOException {
        List<Row> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (String l : Files.readAllLines(Paths.get(file), StandardCharsets.UTF_8)) {
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("id\t")) continue;
            String[] c = l.split("\t", -1);
            if (c.length != 9) throw new IOException(c.length + " columns, 9 needed: " + l);
            if (!ids.add(c[0])) throw new IOException("id twice: " + c[0]);
            if (!DIRS.contains(c[1])) throw new IOException("direction: " + l);
            if (!c[8].isEmpty() && !c[8].equals("known") && !c[8].equals("refused")) throw new IOException("state: " + l);
            out.add(new Row(c));
        }
        return out;
    }

    /** the translators as Translator.java builds them, default settings, no user dictionary, no conversation before */
    static final class App {
        final TextCompletion engine;
        final PlamoTranslator ne;
        final ViPhrases viPhrases;
        final List<String[]> viTerms = new ArrayList<>();

        App(TextCompletion engine) throws Exception {
            this.engine = engine;
            Glossary g = Glossary.withDefaults();
            for (String f : new String[]{"terms_builtin_ja_ne.tsv", "terms_builtin_ne_ja.tsv"}) UserDictionary.apply(parsed(f), g, null);
            PhraseBook book = new PhraseBook();
            UserDictionary.apply(parsed("phrases_builtin.tsv"), null, book);
            ne = new PlamoTranslator(engine, g);
            ne.setPhraseBook(new PhraseBook().withFallback(book));
            try (Reader r = asset("phrases_ja_vi.tsv")) { viPhrases = ViPhrases.load(r); }
            for (String l : Files.readAllLines(Paths.get(ASSETS + "terms_builtin_ja_vi.tsv"), StandardCharsets.UTF_8)) {
                String[] f = l.split("\t");
                if (!l.startsWith("#") && f.length >= 2 && !f[0].trim().isEmpty() && !f[1].trim().isEmpty()) viTerms.add(new String[]{f[0].trim(), f[1].trim()});
            }
        }

        static Reader asset(String name) throws IOException { return Files.newBufferedReader(Paths.get(ASSETS + name), StandardCharsets.UTF_8); }
        static UserDictionary.Parsed parsed(String name) throws IOException { try (Reader r = asset(name)) { return UserDictionary.parse(r); } }

        Said translate(String dir, String text) throws Exception { return translate(dir, text, null); }

        /** @param before what the other side said just before (in the language of the translation), null: nothing */
        Said translate(String dir, String text, String before) throws Exception {
            if (dir.equals("vi-ja")) return fromVietnamese(text);
            if (dir.equals("ja-vi")) return before == null ? toVietnamese(text) : answerVietnamese(text, before);
            ne.clearConversation();
            String from = dir.substring(0, 2), to = dir.substring(3);
            if (before != null) ne.translate(before, to, from);
            JaNeTranslator.Result r = ne.translate(text, from, to);
            return new Said(to.equals("ja") ? JaTone.fit(text, "ne", JaAboutPerson.say(text, r.text)) : r.text, r.needsReview() ? "marked 要確認 " + r.hardKinds() : "");
        }

        /** Translator.translateJaViWithPlamo, Vietnamese to Japanese */
        Said fromVietnamese(String text) throws Exception {
            String read = ViNormalizer.forViJa(text);
            String out = engine.complete(PlamoTranslator.SLOT_RETRY, PlamoPrompt.build("vi", "ja", read, null, FixedTerms.add("vi", "ja", read, new ArrayList<>()), true),
                    48 + 2 * read.getBytes(StandardCharsets.UTF_8).length, null, 0, PlamoPrompt.STOPS);
            return new Said(JaTone.fit(text, "vi", JaUnsaidPerson.drop(text, AddedDay.without(text, out == null ? "" : out.trim()))), "");
        }

        /** Translator: a short answer to the question the Vietnamese speaker just asked */
        Said answerVietnamese(String text, String before) throws Exception {
            ViAnswer a = new ViAnswer();
            a.asked(fromVietnamese(before).text, 0, a.conversation());
            ViAnswer.Reading r = a.read(text, 1, 1);
            Said s = toVietnamese(r.text);
            return new Said(ViAnswer.checked(r.kind, s.text, viPhrases::lookupJaVi), s.refused);
        }

        /** Translator: the phrase table, then translateJaViWithPlamo */
        Said toVietnamese(String text) throws Exception {
            String hit = viPhrases.lookupJaVi(text);
            if (hit != null) return new Said(hit, "");
            String read = JaNumberPhrases.closed(JaNumberPhrases.forVietnamese(text));
            List<Glossary.Term> hints = FixedTerms.add("ja", "vi", read, Glossary.longestHints(read, viTerms));
            String out = engine.complete(PlamoTranslator.SLOT_RETRY, PlamoPrompt.build("ja", "vi", read, null, hints, false),
                    48 + 2 * read.getBytes(StandardCharsets.UTF_8).length, null, Traps.jaRepeats(text), PlamoPrompt.STOPS);
            out = out == null ? "" : out.trim();
            String n = NanoViCheck.numbers(read, out);
            return new Said(out, n.equals("ok") ? "" : "PLaMo's answer not used, " + n);
        }
    }

    /** a translation, and what the app's own check says against it ("" when nothing) */
    static final class Said {
        final String text, refused;
        Said(String text, String refused) { this.text = text; this.refused = refused; }
    }

    /** a model that always answers the same */
    static final class Fixed implements TextCompletion {
        String answer = "";
        @Override public String complete(String prompt, int maxTokens, String... stops) { return answer; }
    }

    public static void main(String[] a) throws Exception {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
        switch (a[0]) {
            case "check": System.exit(check(rows(a[1])) ? 0 : 1); break;
            case "run": System.exit(run(rows(a[1]), a[2], a.length > 3 ? a[3] : null) ? 0 : 1); break;
            case "say": {
                App app = new App(PlamoEngine.open(new File(a[1]), 0, 2048));
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                for (String l; (l = in.readLine()) != null; ) {
                    String[] c = l.split("\t");
                    Said said = app.translate(c[0], c[1], c.length > 2 && !c[2].isEmpty() ? c[2] : null);
                    System.out.println(l + "\t" + said.text.replace('\n', ' ') + "\t" + said.refused);
                }
                break;
            }
            default: throw new IllegalArgumentException(a[0]);
        }
    }

    static boolean check(List<Row> rows) throws Exception {
        int bad = 0, caught = 0;
        Fixed model = new Fixed();
        App app = new App(model);
        for (Row r : rows) {
            // the right translation, given as the model's answer, has to come out of the app still right and without a mark:
            // a rule changed since may break it on the way, or call it wrong
            model.answer = r.right;
            Said right = app.translate(r.dir, r.src);
            String f = r.fault(r.right), after = r.fault(right.text);
            if (!f.isEmpty()) { bad++; System.out.println("FAIL " + r.id + " the right translation does not pass its own rules, " + f); }
            else if (!after.isEmpty()) { bad++; System.out.println("FAIL " + r.id + " the app made the right translation wrong: " + right.text + " (" + after + ")"); }
            if (r.fault(r.wrong).isEmpty()) { bad++; System.out.println("FAIL " + r.id + " the wrong translation passes: " + r.wrong); }
            if (!right.refused.isEmpty() && !r.state.equals("refused")) { bad++; System.out.println("FAIL " + r.id + " the app's check calls the right translation wrong: " + right.refused); }
            if (right.refused.isEmpty() && r.state.equals("refused")) System.out.println("note " + r.id + " is no longer refused: take the state out of golden.tsv");
            model.answer = r.wrong;
            if (!app.translate(r.dir, r.src).refused.isEmpty()) caught++;
        }
        System.out.println((bad == 0 ? "ok   " : "FAIL ") + rows.size() + " golden rows, " + bad + " problems (the app's own check stops " + caught + " of the wrong translations)");
        return bad == 0 && !rows.isEmpty();
    }

    static boolean run(List<Row> rows, String model, String report) throws Exception {
        App app = new App(PlamoEngine.open(new File(model), 0, 2048));
        long t0 = System.nanoTime();
        List<String> back = new ArrayList<>(), known = new ArrayList<>(), better = new ArrayList<>(), all = new ArrayList<>();
        for (Row r : rows) {
            Said said = app.translate(r.dir, r.src);
            String out = said.text.replace('\n', ' '), f = r.fault(out);
            if (f.isEmpty()) f = said.refused;
            String line = r.id + " [" + r.kind + "] " + r.src + " → " + out + (f.isEmpty() ? "" : "  (" + f + ")");
            boolean before = !r.state.isEmpty();
            if (!f.isEmpty()) (before ? known : back).add(line);
            else if (before) better.add(line);
            all.add(r.id + "\t" + r.dir + "\t" + (f.isEmpty() ? "ok" : before ? "known" : "WRONG") + "\t" + r.src + "\t" + out + "\t" + f);
        }
        long s = (System.nanoTime() - t0) / 1_000_000_000L;
        StringBuilder b = new StringBuilder();
        b.append("# 命にかかわる文の訳（公開モデル）\n\n").append(rows.size()).append(" 文、").append(s).append(" 秒。前は通ったのに通らない文 ")
                .append(back.size()).append("、前から直っていない文 ").append(known.size()).append("、新しく直った文 ").append(better.size()).append("\n");
        section(b, "前は通ったのに通らない文（訳を読んで、直すか、決まりのほうを直す）", back);
        section(b, "新しく直った文（golden.tsv の state を空にする）", better);
        section(b, "前から直っていない文", known);
        System.out.println(b);
        if (report != null) {
            Files.write(Paths.get(report + ".md"), b.toString().getBytes(StandardCharsets.UTF_8));
            Files.write(Paths.get(report + ".tsv"), all, StandardCharsets.UTF_8);
        }
        return back.isEmpty() && !rows.isEmpty();
    }

    static void section(StringBuilder b, String title, List<String> lines) {
        if (lines.isEmpty()) return;
        b.append("\n## ").append(title).append("\n\n");
        for (String l : lines) b.append("- ").append(l).append('\n');
    }
}
