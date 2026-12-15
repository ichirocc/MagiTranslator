package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;
import java.util.List;

/** magi.332: the context words of the last minutes. Plain Java. */
public class AsrContextTermsTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        yes(AsrContextTerms.words("田中さんはベッドから車椅子に移乗します。").equals(Arrays.asList("田中", "ベッド", "車椅子", "移乗")), "magi.332: kanji and katakana words");
        yes(AsrContextTerms.words("薬を飲んでないです。").isEmpty(), "magi.332: one character and kana (negation) not taken");
        yes(AsrContextTerms.words("三錠と二回、37度").isEmpty(), "magi.332: numerals not taken");
        AsrContextTerms c = new AsrContextTerms();
        List<String> dict = Arrays.asList("嚥下", "移乗", "服薬", "一回");
        c.add("嚥下の様子を見ます。", -0.4, 1000);
        c.add("お金、お金。", -0.2, 2000);
        c.add("服薬の時間です。", -1.5, 3000);
        yes(c.terms(4000, dict).equals(Arrays.asList("嚥下")), "magi.338: a dictionary term said once is favoured; unsure texts not kept: " + c.terms(4000, dict));
        yes(c.terms(4000).isEmpty(), "magi.338: a word outside the dictionary said once is not");
        c.add("参謀員の様子です。", -0.3, 4500);
        yes(c.terms(5000, dict).equals(Arrays.asList("嚥下", "様子")), "magi.338: said in two texts: favoured; misheard once (参謀員): not: " + c.terms(5000, dict));
        c.add("移乗介助します。", -0.3, 5000);
        yes(c.terms(6000, dict).get(0).equals("移乗"), "magi.338: a dictionary term inside a longer word, newest first: " + c.terms(6000, dict));
        yes(c.hits("移乗の様子", 6000, dict) == 2, "magi.338: hits counted");
        yes(c.terms(4500 + AsrContextTerms.TTL_MILLIS + 1, dict).equals(Arrays.asList("移乗")), "magi.332: older than 3 minutes dropped");
        for (int i = 0; i < 20; i++) c.add("記録" + (char) ('ア' + i) + "です。", -0.1, 10000 + i);
        yes(c.terms(20000, dict).size() <= AsrContextTerms.MAX_TERMS, "at most " + AsrContextTerms.MAX_TERMS + " terms");
        c.clear();
        yes(c.terms(20000, dict).isEmpty(), "magi.332: cleared");
        System.out.println(failures == 0 ? "AsrContextTermsTest: all passed" : "AsrContextTermsTest: " + failures + " failed");
        if (failures > 0) System.exit(1);
    }
}
