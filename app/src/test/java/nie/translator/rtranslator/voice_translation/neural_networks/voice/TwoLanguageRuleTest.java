package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Which language a two-language part is in. Plain Java. */
public class TwoLanguageRuleTest {
    static int failures = 0;

    static void is(int expected, int got, String what) {
        if (expected == got) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + ": " + got); }
    }

    public static void main(String[] args) {
        is(1, TwoLanguageRule.pick("ja", "お茶をください", -0.3, "vi", "", 0), "only the Japanese model wrote");
        is(2, TwoLanguageRule.pick("ja", "", 0, "vi", "tôi bị đau đầu", -0.3), "only the Vietnamese model wrote");
        is(0, TwoLanguageRule.pick("ja", "", 0, "vi", "à", -0.1), "one Vietnamese word: not speech");
        is(0, TwoLanguageRule.pick("ja", "あ", -1.3, "vi", "tôi bị đau", -0.7), "both unsure: nothing");
        is(1, TwoLanguageRule.pick("ja", "お茶をください", -0.3, "vi", "ô cha ồ", -0.5), "both wrote: the surer one");
        is(2, TwoLanguageRule.pick("ja", "トイビ", -0.5, "vi", "tôi bị đau đầu", -0.2), "the same, Vietnamese");
        is(2, TwoLanguageRule.pick("ne", "तोई", -0.5, "ja", "お茶をください", -0.2), "Japanese as the second row");
        is(2, TwoLanguageRule.pick("ja", "マライ", -0.4, "ne", "मलाई पानी दिनुहोस्", -0.5), "Nepali weighs 0.2 more");
        is(1, TwoLanguageRule.pick("ja", "お水です", -0.2, "ne", "ओ", -0.5), "but not when clearly behind");
        is(0, TwoLanguageRule.pick("ja", null, 0, "ne", "मलाई", -0.9), "Nepali below its score, no Japanese");
        is(1, TwoLanguageRule.pick("ja", "はい", -0.3, "vi", "hai cái này", -0.3), "a tie goes to Japanese");
        is(2, TwoLanguageRule.pick("vi", "hai cái này", -0.3, "ja", "はい", -0.3), "a tie goes to Japanese, second row");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
