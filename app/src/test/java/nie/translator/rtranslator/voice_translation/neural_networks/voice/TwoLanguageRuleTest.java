package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Which language a two-language part is in. Plain Java. */
public class TwoLanguageRuleTest {
    static int failures = 0;

    static void is(int expected, int got, String what) {
        if (expected == got) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + ": " + got); }
    }

    public static void main(String[] args) {
        is(1, TwoLanguageRule.pick("ja", "お茶をください", -0.3, "vi", "", 0, 1.5), "only the Japanese model wrote");
        is(2, TwoLanguageRule.pick("ja", "", 0, "vi", "tôi bị đau đầu", -0.3, 1.5), "only the Vietnamese model wrote");
        is(0, TwoLanguageRule.pick("ja", "", 0, "vi", "à", -0.4, 1.5), "one unsure Vietnamese word: not speech");
        is(2, TwoLanguageRule.pick("ja", "", 0, "vi", "vâng", -0.1, 1.5), "one sure Vietnamese word: a reply");
        is(2, TwoLanguageRule.pick("ja", "バン", -0.45, "vi", "vâng ạ", -0.2, 1.5), "a sure short reply over unsure Japanese");
        is(1, TwoLanguageRule.pick("ja", "はい", -0.25, "vi", "hai", -0.3, 1.5), "Japanese surer than one Vietnamese word");
        is(0, TwoLanguageRule.pick("ja", "あ", -1.3, "vi", "tôi bị đau", -0.7, 1.5), "both unsure: nothing");
        is(1, TwoLanguageRule.pick("ja", "お茶をください", -0.3, "vi", "ô cha ồ", -0.5, 1.5), "both wrote: the surer one");
        is(2, TwoLanguageRule.pick("ja", "トイビ", -0.5, "vi", "tôi bị đau đầu", -0.2, 1.5), "the same, Vietnamese");
        is(2, TwoLanguageRule.pick("ne", "तोई", -0.5, "ja", "お茶をください", -0.2, 1.5), "Japanese as the second row");
        is(2, TwoLanguageRule.pick("ja", "マライ", -0.4, "ne", "मलाई पानी दिनुहोस्", -0.5, 1.5), "Nepali weighs 0.2 more");
        is(1, TwoLanguageRule.pick("ja", "お水です", -0.2, "ne", "ओ", -0.5, 1.5), "but not when clearly behind");
        is(0, TwoLanguageRule.pick("ja", null, 0, "ne", "मलाई", -0.9, 1.5), "Nepali below its score, no Japanese");
        is(1, TwoLanguageRule.pick("ja", "はい", -0.3, "vi", "hai cái này", -0.3, 1.5), "a tie goes to Japanese");
        is(2, TwoLanguageRule.pick("vi", "hai cái này", -0.3, "ja", "はい", -0.3, 1.5), "a tie goes to Japanese, second row");
        is(0, TwoLanguageRule.pick("ja", "", 0, "vi", "à ừ ờ à", -0.35, 8), "four words in 8 s of loud sound: noise");
        is(2, TwoLanguageRule.pick("ja", "", 0, "vi", "tôi đau đầu", -0.35, 3.5), "three words with the quiet before them in a noisy room: speech");
        is(0, TwoLanguageRule.pick("ja", "んー", -0.4, "ne", "", 0, 5), "two letters in 5 s: noise");
        // L-04: a short Japanese text the model is not sure of
        is(1, TwoLanguageRule.shortUnsure("お茶です。", -0.71) ? 1 : 0, "four letters at -0.71: not taken");
        is(0, TwoLanguageRule.shortUnsure("お茶です。", -0.5) ? 1 : 0, "four letters at -0.5: taken");
        is(0, TwoLanguageRule.shortUnsure("お茶をください。", -0.71) ? 1 : 0, "seven letters at -0.71: the other rules decide");
        is(0, TwoLanguageRule.shortUnsure("。", -0.9) ? 1 : 0, "no letter: nothing to judge");
        is(0, TwoLanguageRule.shortUnsure("はい", Double.NaN) ? 1 : 0, "a score that is not a number: taken");
        is(0, TwoLanguageRule.shortUnsure("はい", -0.6) ? 1 : 0, "at the line: taken");
        float[] sound = new float[32000];
        for (int i = 8000; i < 16000; i++) sound[i] = 0.1f;
        is(50, (int) Math.round(TwoLanguageRule.loudSeconds(sound) * 100), "half a second of 2 s is loud");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
