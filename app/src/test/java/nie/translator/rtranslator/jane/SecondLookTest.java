package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/** High-accuracy mode: an answer of the larger model that fails a check is not asked for again there; the phone's own model
 *  translates the sentence, and the one with fewer problems stays. Plain Java */
public class SecondLookTest {
    static int failed;
    static final List<String> FAR = new ArrayList<>(), OWN = new ArrayList<>();
    static String far, own;

    static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    /** the sentence through the app's rules, with one answer for the larger model and one for the phone's own */
    static JaNeTranslator.Result go(PlamoTranslator t, String src, String tgt, String text, String farAnswer, String ownAnswer) throws Exception {
        FAR.clear();
        OWN.clear();
        far = farAnswer;
        own = ownAnswer;
        t.clearConversation();
        return t.translate(text, src, tgt);
    }

    static String asks() { return FAR.size() + "/" + OWN.size(); }

    public static void main(String[] args) throws Exception {
        PlamoTranslator t = new PlamoTranslator((prompt, max, stops) -> { OWN.add(PlamoPrompt.source(prompt)); return own; }, Glossary.withDefaults());
        PlamoTranslator.remote = (src, tgt, text, conversation) -> { FAR.add(text); return far; };
        String ban = "熱が38度を超えたら入らないでください。";
        String bathe = "ज्वरो 38 डिग्रीभन्दा बढी भएमा भित्र जानुहोस्।", not = "ज्वरो 38 डिग्रीभन्दा बढी भएमा भित्र नजानुहोस्।";

        JaNeTranslator.Result r = go(t, "ja", "ne", ban, bathe, not);
        check(r.text.equals(not) && !r.needsReview() && asks().equals("1/1"), "a lost \"do not\": the phone's own: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, not, bathe);
        check(r.text.equals(not) && asks().equals("1/0"), "a right answer: the phone's own is not asked: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, "ज्वरो 38 डिग्रीभन्दा बढी भएमा भित्र जानुहोस् न।", bathe);
        check(r.text.equals(not) && asks().equals("1/0"), "what the app's rule puts right needs no second look: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, bathe, bathe);
        check(r.text.equals(bathe) && r.needsReview() && asks().equals("1/1"), "both wrong: the larger model's, marked: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, bathe, "");
        check(r.text.equals(bathe) && r.needsReview() && asks().equals("1/1"), "nothing from the phone's own: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, null, not);
        check(r.text.equals(not) && asks().equals("1/1"), "no answer from outside: as without the mode: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", "薬は1日に3回です。", "औषधि दिनमा 5 पटक हो।", "औषधि दिनमा 3 पटक हो।");
        check(r.text.contains("3") && !r.text.contains("5") && asks().equals("1/1"), "a changed number: " + asks() + " " + r.text);
        r = go(t, "ne", "ja", "औषधि दिनमा 3 पटक खानुहोस्।", "薬は1日に5回飲んでください。", "薬は1日に3回飲んでください。");
        check(r.text.contains("3") && asks().equals("1/1"), "from Nepali too: " + asks() + " " + r.text);
        r = go(t, "ja", "ne", ban, bathe, not);
        check(r.text.equals(not) && asks().equals("1/1"), "the next sentence asks outside again: " + asks());

        t.addTurnJaNe("お風呂の時間です。", "नुहाउने समय भयो।");
        FAR.clear();
        OWN.clear();
        far = own = bathe;
        r = t.translate(ban, "ja", "ne");
        check(r.text.equals(bathe) && asks().equals("1/1"), "in a conversation too, one call each: " + asks() + " " + r.text);

        PlamoTranslator.only.set((src, tgt, text, conversation) -> { FAR.add(text); return far; });
        try {
            r = go(t, "ja", "ne", ban, bathe, not);
            check(r.text.equals(bathe) && r.needsReview() && OWN.isEmpty(), "a kept sentence (batch): never the phone's own: " + asks() + " " + r.text);
        } finally {
            PlamoTranslator.only.remove();
        }
        PlamoTranslator.remote = null;
        if (failed > 0) System.exit(1);
        System.out.println("SecondLookTest: all passed");
    }
}
