package nie.translator.rtranslator.jane;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Other wordings of a translation (代案): which of the drawn ones are offered. A stand-in for the model, no PLaMo needed. */
public class AlternativesTest {
    private static int failed;

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + name);
        if (!ok) failed++;
    }

    /** draws {@code drawn} one after another; translates back and scores by the tables */
    private static class Fake implements Alternatives.Model {
        final String[] drawn;
        final Map<String, String> back = new HashMap<>();
        final Map<String, Float> score = new HashMap<>();
        int backs;
        Fake(String... drawn) { this.drawn = drawn; }
        Fake say(String t, String ja, float s) { back.put(t, ja); score.put(t, s); return this; }

        /** the prompt holds the sentence as it is or as the model reads it (130 trên 80 -> 130/80) */
        private static boolean asked(String prompt, String t) {
            return prompt.contains(">" + t + "<") || prompt.contains(">" + Alternatives.read("vi", "ja", t) + "<");
        }

        @Override
        public String complete(String prompt, int maxTokens, float temperature, long seed) {
            if (temperature > 0) return seed <= drawn.length ? drawn[(int) seed - 1] : "";
            backs++;
            for (Map.Entry<String, String> e : back.entrySet()) if (asked(prompt, e.getKey())) return e.getValue();
            return "";
        }

        @Override
        public float score(String prompt, String text) {
            for (Map.Entry<String, Float> e : score.entrySet()) if (asked(prompt, e.getKey())) return e.getValue();
            return Float.NaN;
        }
    }

    private static List<String> offered(Fake m, String src, String tgt, String text, String shown) throws Exception {
        List<String> out = new ArrayList<>();
        for (Alternatives.Choice c : Alternatives.find(m, src, tgt, Alternatives.read(src, tgt, text), new ArrayList<>(), shown, null, null)) out.add(c.text);
        return out;
    }

    public static void main(String[] args) throws Exception {
        // when the screens offer it
        check("offered ja>ne, ja>vi, ne>ja, vi>ja", Alternatives.offered("ja", "ne", "水を飲みますか？") && Alternatives.offered("ja", "vi", "水を飲みますか？")
                && Alternatives.offered("ne", "ja", "पानी खानुहुन्छ?") && Alternatives.offered("vi", "ja", "Bác uống nước không ạ?"));
        check("not without Japanese", !Alternatives.offered("ne", "vi", "पानी") && !Alternatives.offered("en", "ja", "water") && !Alternatives.offered("ja", "ja", "水"));
        check("not for nothing", !Alternatives.offered("ja", "ne", " ") && !Alternatives.offered("ja", "ne", null) && !Alternatives.offered(null, "ne", "水"));
        check("not for several lines or a long text", !Alternatives.offered("ja", "ne", "水\nお茶") && !Alternatives.offered("ja", "ne", "あ".repeat(Alternatives.MAX_TEXT + 1)) && Alternatives.offered("ja", "ne", "あ".repeat(Alternatives.MAX_TEXT) + "\n"));
        String shown = "Chúng ta nghỉ một chút nhé.", rest = "少し休みませんか。";
        Fake m = new Fake("Chúng ta nghỉ một chút nhé", "Mình nghỉ một lát nhé.", "Đợi tôi một chút nhé.", "Đừng nghỉ.", "Bạn có mệt không?")
                .say(shown, "少し休みましょう。", -8f).say("Mình nghỉ một lát nhé.", "ちょっと休みましょう。", -7.9f)
                .say("Đợi tôi một chút nhé.", "少し待ちましょう。", -11.8f).say("Đừng nghỉ.", "休まないでください。", -8.1f)
                .say("Bạn có mệt không?", "疲れましたか。", -8.2f);
        check("only the wording that says the same is offered", offered(m, "ja", "vi", rest, shown).equals(Arrays.asList("Mình nghỉ một lát nhé.")));
        check("a wording far from the source is not translated back", m.backs == 4);   // the shown one and three others

        m = new Fake("Mình nghỉ một lát nhé.").say(shown, "少し休みましょう。", Float.NaN).say("Mình nghỉ một lát nhé.", "少し休みましょう。", Float.NaN);
        check("without a score the Japanese decides", offered(m, "ja", "vi", rest, shown).size() == 1);

        // 逆翻訳
        m = new Fake().say("Mình nghỉ một lát nhé.", "ちょっと休みましょう。", 0f).say("Đừng nghỉ.", "休まないでください。", 0f).say("休まないでください。", "Đừng nghỉ.", 0f);
        check("translated back line by line, a number stays", "ちょっと休みましょう。\n12:30\n休まないでください。".equals(Alternatives.backTranslation(m, "vi", "ja", "Mình nghỉ một lát nhé.\n12:30\nĐừng nghỉ.", null)) && m.backs == 2);
        check("a Japanese translation back into Vietnamese", "Đừng nghỉ.".equals(Alternatives.backTranslation(m, "ja", "vi", "休まないでください。", null)));
        check("a line that does not come out: none of it is shown", Alternatives.backTranslation(m, "vi", "ja", "Đừng nghỉ.\nXin chào.", null) == null);
        check("stopped, empty or too long: null", Alternatives.backTranslation(m, "vi", "ja", "Đừng nghỉ.", () -> true) == null
                && Alternatives.backTranslation(m, "vi", "ja", " ", null) == null && Alternatives.backTranslation(m, "vi", "ja", "a".repeat(Alternatives.MAX_BACK_LINE + 1), null) == null);

        String bp = "Huyết áp là 130 trên 80.";
        m = new Fake("Huyết áp là 80 trên 130.", "Huyết áp 130 trên 80 ạ.", "Huyết áp là 130.")
                .say(bp, "血圧は130の80です。", -4f).say("Huyết áp là 80 trên 130.", "血圧は130のうち80です。", -4f)
                .say("Huyết áp 130 trên 80 ạ.", "血圧は130の80です。", -4f).say("Huyết áp là 130.", "血圧は130です。", -4f);
        check("numbers in another order, or lost, are not offered", offered(m, "ja", "vi", "血圧は130の80です。", bp).equals(Arrays.asList("Huyết áp 130 trên 80 ạ.")));

        String me = "Tôi sẽ cầm hành lý.";
        m = new Fake("Bạn cầm hành lý nhé.", "Để tôi cầm hành lý.").say(me, "私が荷物を持ちます。", -4f)
                .say("Bạn cầm hành lý nhé.", "あなたが荷物を持ちます。", -4f).say("Để tôi cầm hành lý.", "私が荷物を持ちます。", -4f);
        check("another person as the doer is not offered", offered(m, "ja", "vi", "私が荷物を持ちます。", me).equals(Arrays.asList("Để tôi cầm hành lý.")));

        String fell = "Bị ngã và trầy đầu gối.";
        m = new Fake("Tôi bị ngã và trầy đầu gối.", "Bị ngã nên trầy gối.").say(fell, "転んで膝をすりむきました。", -4f)
                .say("Tôi bị ngã và trầy đầu gối.", "転んで膝をすりむきました。", -4f).say("Bị ngã nên trầy gối.", "転んで膝をすりむきました。", -4f);
        check("\"I\" that nobody said is not offered", offered(m, "ja", "vi", "転んで膝をすりむきました。", fell).equals(Arrays.asList("Bị ngã nên trầy gối.")));

        m = new Fake("ゆっくり食べてください。", "ゆっくり食べないでください。", "ゆっくり召し上がってください。")
                .say("ゆっくり食べて下さい。", "", -4f).say("ゆっくり召し上がってください。", "", -4f);
        List<String> ja = offered(m, "vi", "ja", "Bác ăn từ từ nhé.", "ゆっくり食べてください。");
        check("into Japanese: a ban for a request is not offered", ja.equals(Arrays.asList("ゆっくり召し上がってください。")));

        m = new Fake("1日1錠お出しください。").say("1錠出してください。", "", -4f).say("1錠お出しください。", "", -4f);
        check("1日 that nobody said is taken out here too", offered(m, "ne", "ja", "यो औषधि एउटा चक्की दिनुहोस्।", "1錠出してください。").equals(Arrays.asList("1錠お出しください。")));

        check("Nepali spelled the other way is the same wording", Alternatives.key("नुहाऔँ।").equals(Alternatives.key("नुहाऔं"))
                && Alternatives.key("३ बजे").equals(Alternatives.key("3 बजे")) && !Alternatives.key("नुहाउने").equals(Alternatives.key("नुहाउनु")));

        check("a ban, need-not, must and may are four things", !Alternatives.sense("食べてはいけません。").equals(Alternatives.sense("食べなくてもいいです。"))
                && !Alternatives.sense("食べなければいけません。").equals(Alternatives.sense("食べてはいけません。"))
                && !Alternatives.sense("食べてもいいです。").equals(Alternatives.sense("食べなくてもいいです。")));
        check("休みませんか is no denial", Alternatives.sense("少し休みませんか。").equals(Alternatives.sense("少し休みましょう。")));

        List<Alternatives.Choice> got = new ArrayList<>();
        Fake two = new Fake("Mình nghỉ một lát nhé.", "Ta nghỉ tí nhé.").say(shown, "少し休みましょう。", -8f)
                .say("Mình nghỉ một lát nhé.", "少し休みましょう。", -8f).say("Ta nghỉ tí nhé.", "少し休みましょう。", -8f);
        Alternatives.Model cut = new Alternatives.Model() {
            @Override
            public String complete(String p, int n, float t, long seed) throws IOException {
                if (t > 0 && seed == 2) throw new IOException("cancelled");
                return two.complete(p, n, t, seed);
            }
            @Override
            public float score(String p, String t) { return two.score(p, t); }
        };
        List<Alternatives.Choice> kept = Alternatives.find(cut, "ja", "vi", rest, new ArrayList<>(), shown, () -> !got.isEmpty(), got::add);
        check("cut off by a conversation: what was found stays", kept.size() == 1 && got.size() == 1);

        Fake w = new Fake();
        String gown = "Hãy thay đồ ngủ nhé.";
        w.back.put("寝巻きを着替えてください。", gown);
        w.back.put(gown, "寝巻きを着替えてください。");
        Alternatives.Choice c = Alternatives.withWord(w, "ja", "vi", "寝巻きを着替えてください。", null, "寝巻き", "đồ ngủ");
        check("a chosen word: the sentence is written again around it", c != null && c.text.equals(gown) && c.back.equals("寝巻きを着替えてください。"));
        check("a chosen word the model did not write: nothing", Alternatives.withWord(w, "ja", "vi", "寝巻きを着替えてください。", null, "寝巻き", "pijama") == null);

        //magi.510: what is typed on the screen for one word
        String med = "薬は食後に飲まないでください。";
        check("a word of the sentence", Alternatives.wordProblem(med, "ne", "食後", "खानापछि") == null && Alternatives.wordProblem("CTを撮ります。", "ne", "CT", "CT") == null);
        check("an empty field", Alternatives.wordProblem(med, "ne", " ", "खानापछि") == Alternatives.WordProblem.EMPTY && Alternatives.wordProblem(med, "ne", "食後", "。") == Alternatives.WordProblem.EMPTY);
        check("a word that is not there", Alternatives.wordProblem(med, "ne", "食前", "खानाअघि") == Alternatives.WordProblem.NOT_IN_SENTENCE);
        check("the other language's letters", Alternatives.wordProblem(med, "vi", "食後", "खानापछि") == Alternatives.WordProblem.WRONG_SCRIPT
                && Alternatives.wordProblem(med, "ne", "食後", "ごはんのあと") == Alternatives.WordProblem.WRONG_SCRIPT
                && Alternatives.wordProblem("औषधि खानुहोस्।", "ja", "औषधि", "औषधि") == Alternatives.WordProblem.WRONG_SCRIPT);
        check("the glossary row, both ways", Arrays.asList(Alternatives.glossaryRow("ja", "ne", "食後", "खानापछि")).equals(Arrays.asList("食後", "", "खानापछि", ""))
                && Arrays.asList(Alternatives.glossaryRow("vi", "ja", "thuốc", "お薬")).equals(Arrays.asList("お薬", "", "", "thuốc")));
        check("a rewritten sentence that lost its ban is told", !Alternatives.senseKept("ja", "ne", med, new Alternatives.Choice("x", "薬は食後に飲んでください。"))
                && Alternatives.senseKept("ja", "ne", med, new Alternatives.Choice("x", "食後に薬を飲まないでください。"))
                && Alternatives.senseKept("ne", "ja", "x", new Alternatives.Choice("飲んでください。", "")));

        System.out.println(failed == 0 ? "AlternativesTest: all passed" : "AlternativesTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
