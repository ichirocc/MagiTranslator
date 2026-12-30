package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Plain main: which hints go with a sentence to the larger model outside the phone. All sentences and own words are made up. */
public class SharedHintsTest {
    static int failures = 0;

    static void eq(Object want, Object got, String what) {
        if (want.equals(got)) return;
        failures++;
        System.out.println("FAIL " + what + ": expected [" + want + "] got [" + got + "]");
    }

    static Reader list(DictOverlay.Dict d) throws IOException { return Files.newBufferedReader(new File("app/src/main/assets/" + d.path).toPath(), StandardCharsets.UTF_8); }

    static Reader edited(DictOverlay.Dict d) throws IOException { return DictOverlay.open(d.id, Files.newInputStream(new File("app/src/main/assets/" + d.path).toPath())); }

    /** the phone's own glossary, as Translator builds it: the shipped lists with the user's changes, then the user's dictionary */
    static Glossary phone(String... own) throws IOException {
        Glossary g = Glossary.withDefaults();
        for (DictOverlay.Dict d : new DictOverlay.Dict[]{DictOverlay.TERMS_JA_NE, DictOverlay.TERMS_NE_JA}) try (Reader r = edited(d)) { UserDictionary.apply(UserDictionary.parse(r), g, null); }
        for (String o : own) UserDictionary.apply(UserDictionary.parse(new StringReader(o)), g, null);
        try (Reader r = edited(DictOverlay.TERMS_EXTRA_NE_JA)) { for (UserDictionary.Entry e : UserDictionary.parse(r).entries) g.putUserReverseIfAbsent(e.source, e.target); }
        return g;
    }

    /** the hints the phone's own model is given (PlamoTranslator.terms, Translator.jaViHints) */
    static List<Glossary.Term> used(Glossary g, String src, String tgt, String text) throws IOException {
        if (src.equals("ja") && tgt.equals("vi")) {
            List<String[]> rows = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(edited(DictOverlay.TERMS_JA_VI))) {
                for (String l; (l = r.readLine()) != null; ) if (!l.startsWith("#") && l.split("\t").length >= 2) rows.add(l.split("\t"));
            }
            return FixedTerms.add(src, tgt, text, Glossary.longestHints(text, rows));
        }
        if (src.equals("vi")) return FixedTerms.add(src, tgt, text, new ArrayList<>());
        return FixedTerms.add(src, tgt, text, src.equals("ja") ? PlamoTranslator.withSurnames(text, g.termsJaNe(text, null, 24)) : g.termsNeJa(text, 24));
    }

    static String show(List<String[]> rows) {
        StringBuilder b = new StringBuilder();
        for (String[] r : rows) b.append(r[0]).append('=').append(r[1]).append(';');
        return b.toString();
    }

    static String shown(List<Glossary.Term> terms) {
        List<String[]> rows = new ArrayList<>();
        for (Glossary.Term t : terms) rows.add(new String[]{t.source, t.target});
        return show(rows);
    }

    public static void main(String[] args) throws Exception {
        SharedHints s = new SharedHints(list(DictOverlay.TERMS_JA_NE), list(DictOverlay.TERMS_NE_JA), list(DictOverlay.TERMS_EXTRA_NE_JA), list(DictOverlay.TERMS_JA_VI));
        Glossary g = phone();

        // the app as installed: every hint of a sentence without a name goes along
        String[][] plain = {{"ja", "ne", "車椅子を押して、誤嚥に気をつけてください。"}, {"ja", "ne", "ほうきで床を掃いて、ゴミを拾いました。"}, {"ja", "vi", "車椅子のブレーキをかけてください。"},
                {"ne", "ja", "भोलि पर्सि छुट्टी छ।"}, {"ne", "ja", "भान्सामा भाँडा माझ्नुहोस्।"}, {"vi", "ja", "Bà bị ho và sổ mũi."}, {"ja", "vi", "補聴器の電池を替えてください。"}};
        int some = 0;
        for (String[] p : plain) {
            List<Glossary.Term> u = used(g, p[0], p[1], p[2]);
            some += u.size();
            eq(shown(u), show(s.of(p[0], p[1], p[2], u)), p[0] + ">" + p[1] + " " + p[2]);
        }
        eq(true, some >= 5, "the sentences have hints (" + some + ")");
        eq("", show(s.of("ja", "ne", "はい。", new ArrayList<>())), "no hint");
        eq("", show(s.of("ja", "ne", null, null)), "nothing at all");

        // every row of the everyday words is known as one of the shipped list
        int rows = 0;
        try (InputStream in = HintWords.class.getResourceAsStream("/jane/hint_words.tsv"); BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] c = Normalizer.normalize(line, Normalizer.Form.NFC).split("\t", -1);
                if (line.startsWith("#") || c.length < 6) continue;
                for (String[] w : new String[][]{{"ja", "ne", c[0]}, {"ja", "vi", c[0]}, {"ne", "ja", c[4]}, {"vi", "ja", c[5]}}) for (String form : w[2].split("\\|")) {
                    if (form.isEmpty() || form.equals("-")) continue;
                    String text = form.replace("~", "नु") + (w[0].equals("ja") ? "。" : w[0].equals("ne") ? " ।" : ".");
                    for (Glossary.Term t : HintWords.add(w[0], w[1], text, new ArrayList<>())) {
                        rows++;
                        if (!HintWords.isShipped(w[0], w[1], text, t)) eq("shipped", "not", w[0] + ">" + w[1] + " " + t);
                    }
                }
            }
        }
        eq(true, rows > 2500, "words looked up (" + rows + ")");

        // names stay out, whichever list they come from
        List<Glossary.Term> u = used(g, "ja", "ne", "田中さんの車椅子です。");
        eq(true, shown(u).contains("田中="), "the phone has the reading");
        eq(false, show(s.of("ja", "ne", "田中さんの車椅子です。", u)).contains("田中"), "a surname");
        u = used(g, "ne", "ja", "आशा दिदी आउनुभयो।");
        eq(true, shown(u).contains("アシャ"), "the phone has the name");
        eq("", show(s.of("ne", "ja", "आशा दिदी आउनुभयो।", u)), "a Nepali name");
        eq("", show(s.of("ja", "ne", "魑魅さんです。", Collections.singletonList(Glossary.Term.hint("魑魅", "चिमी")))), "a registered name");

        // the user's own word table
        UserGlossary.set(UserGlossary.parse(new StringReader("#!jane my-words\nひだまりの間\t\tहिदामारी कोठा\tphòng Hidamari\n車椅子\t\tपाङ्ग्रे कुर्सी\txe riêng\n")));
        for (String tgt : new String[]{"ne", "vi"}) {
            String text = "車椅子をひだまりの間に置いて、誤嚥に注意してください。";
            u = used(g, "ja", tgt, text);
            eq(true, shown(u).contains("ひだまりの間=") && (shown(u).contains("पाङ्ग्रे") || shown(u).contains("riêng")), "the phone uses them, " + tgt);
            String out = show(s.of("ja", tgt, text, u));
            eq(false, out.contains("ひだまり") || out.contains("車椅子"), "the user's words, and the shipped word one stands in for, stay: " + tgt + " " + out);
        }
        u = used(g, "vi", "ja", "phòng Hidamari ở đâu?");
        eq(true, shown(u).contains("ひだまりの間"), "from Vietnamese");
        eq(false, show(s.of("vi", "ja", "phòng Hidamari ở đâu?", u)).contains("ひだまり"), "from Vietnamese, it stays");
        UserGlossary.set(new ArrayList<>());

        // an imported dictionary
        Glossary own = phone("#!jane ja-ne-terms\n車椅子\tपाङ्ग्रे कुर्सी\nつばめ棟\tचुबामे भवन\n", "#!jane ne-ja-terms\nपर्सि\tあさっての日\nचुबामे भवन\tつばめ棟\n");
        u = used(own, "ja", "ne", "つばめ棟の車椅子です。");
        eq("つばめ棟=चुबामे भवन;車椅子=पाङ्ग्रे कुर्सी;", shown(u), "the phone uses the imported words");
        eq("", show(s.of("ja", "ne", "つばめ棟の車椅子です。", u)), "they stay");
        u = used(own, "ne", "ja", "पर्सि चुबामे भवन बन्द हुन्छ।");
        eq(true, shown(u).contains("あさっての日") && shown(u).contains("つばめ棟"), "the other way round " + shown(u));
        eq("", show(s.of("ne", "ja", "पर्सि चुबामे भवन बन्द हुन्छ।", u)), "they stay too");

        // rows the user added or changed in the shipped lists
        File dir = Files.createTempDirectory("shared").toFile();
        DictOverlay.init(dir);
        Map<String, String> hw;
        try (InputStream in = HintWords.class.getResourceAsStream("/jane/hint_words.tsv")) { hw = DictOverlay.builtinRows(DictOverlay.HINT_WORDS, DictOverlay.readAll(in)); }
        String gum = shown(used(phone(), "ja", "ne", "歯ぐきが腫れています。"));
        eq(gum, show(s.of("ja", "ne", "歯ぐきが腫れています。", used(phone(), "ja", "ne", "歯ぐきが腫れています。"))), "as shipped");
        DictOverlay.save(DictOverlay.HINT_WORDS, hw, "0\t歯ぐき", new String[]{"歯ぐき|歯茎|歯肉", "मेरो गिजा", "nướu của tôi", "", "", ""});
        DictOverlay.save(DictOverlay.HINT_WORDS, hw, null, new String[]{"ぽかぽか体操", "पोकापोका व्यायाम", "thể dục Pokapoka", "", "", ""});
        for (String[] w : new String[][]{{"ne", "मेरो गिजा", "पोकापोका"}, {"vi", "nướu của tôi", "Pokapoka"}}) {
            String text = "歯ぐきが腫れています。ぽかぽか体操は休みです。";
            u = used(phone(), "ja", w[0], text);
            eq(true, shown(u).contains(w[1]) && shown(u).contains(w[2]), "the phone uses the changed rows " + shown(u));
            String out = show(s.of("ja", w[0], text, u));
            eq(false, out.contains(w[1]) || out.contains(w[2]) || out.contains("歯ぐき") || out.contains("ぽかぽか"), "they stay: " + out);
        }
        Map<String, String> tn;
        try (InputStream in = Files.newInputStream(new File("app/src/main/assets/" + DictOverlay.TERMS_JA_NE.path).toPath())) { tn = DictOverlay.builtinRows(DictOverlay.TERMS_JA_NE, DictOverlay.readAll(in)); }
        DictOverlay.save(DictOverlay.TERMS_JA_NE, tn, null, new String[]{"つばめ棟", "चुबामे भवन"});
        u = used(phone(), "ja", "ne", "つばめ棟です。");
        eq("つばめ棟=चुबामे भवन;", shown(u), "a term added to the shipped list");
        eq("", show(s.of("ja", "ne", "つばめ棟です。", u)), "it stays");

        System.out.println(failures == 0 ? "SharedHintsTest OK (" + rows + " words)" : failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
