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
        c.add("嚥下の様子を見ます。", -0.4, 1000);
        c.add("お金、お金。", -0.2, 2000);
        c.add("服薬の時間です。", -1.5, 3000);
        List<String> t = c.terms(4000);
        yes(t.equals(Arrays.asList("嚥下", "様子")), "magi.332: unsure and fragment texts not kept: " + t);
        c.add("移乗します。", -0.3, 5000);
        yes(c.terms(6000).get(0).equals("移乗"), "magi.332: newest first");
        yes(c.terms(1000 + AsrContextTerms.TTL_MILLIS + 1).equals(Arrays.asList("移乗")), "magi.332: older than 3 minutes dropped");
        for (int i = 0; i < 20; i++) c.add("記録" + (char) ('ア' + i) + "です。", -0.1, 10000 + i);
        yes(c.terms(20000).size() <= AsrContextTerms.MAX_TEXTS, "magi.332: at most " + AsrContextTerms.MAX_TEXTS + " texts");
        c.clear();
        yes(c.terms(20000).isEmpty(), "magi.332: cleared");
        System.out.println(failures == 0 ? "AsrContextTermsTest: all passed" : "AsrContextTermsTest: " + failures + " failed");
        if (failures > 0) System.exit(1);
    }
}
