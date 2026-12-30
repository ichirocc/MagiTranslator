package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;

/** Plain Java, run by the release workflow: magi.422 氷点下 as a minus (jaBelowZero), a minus in Nepali words read
 *  as a sign, and the busy rule without examples (plamoBusyNoExamples) */
public class JaBelowZeroTest {
    static int failures = 0;
    static void eq(Object got, Object want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    static boolean lost(String ja, String ne, String n) {
        List<TranslationValidator.Issue> issues = TranslationValidator.validateJaToNe(ja, ne, Collections.emptyList());
        for (TranslationValidator.Issue i : issues) if (i.kind == TranslationValidator.Kind.NUMBER_LOST && n.equals(i.detail)) return true;
        return false;
    }

    public static void main(String[] args) {
        eq(JaBelowZero.rewrite("明日は氷点下5度です。"), "明日は-5度です。", "device: 氷点下5度");
        eq(JaBelowZero.rewrite(JaNormalizer.normalize("今朝は氷点下五度でした")), "今朝は-5度でした", "kanji number after normalising");
        eq(JaBelowZero.rewrite("零下 3.5度"), "-3.5度", "零下, a space, a decimal");
        eq(JaBelowZero.rewrite("氷点下5〜10度"), "氷点下5〜10度", "a range: left");
        eq(JaBelowZero.rewrite("零下十二度"), "-12度", "a kanji number left before 度");
        eq(JaBelowZero.rewrite("氷点下5度から10度"), "氷点下5度から10度", "a range with 度 twice: left");
        eq(JaBelowZero.rewrite("5から10度"), "5から10度", "no 氷点下: left");
        eq(JaBelowZero.rewrite("氷点下になります"), "氷点下になります", "no number: left");
        JaBelowZero.enabled = false;
        eq(JaBelowZero.apply("氷点下5度"), "氷点下5度", "setting off: unchanged");
        JaBelowZero.enabled = true;
        eq(JaBelowZero.apply("氷点下5度"), "-5度", "setting on: rewritten");
        JaBelowZero.enabled = false;

        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("तापक्रम माइनस ५ डिग्री हुन्छ।"), java.util.Arrays.asList("-5"), "माइनस ५ read as -5");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("शून्यभन्दा तल पाँच डिग्री"), java.util.Arrays.asList("-5"), "शून्यभन्दा तल + a number word");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("ऋण ५ डिग्री"), java.util.Arrays.asList("-5"), "ऋण before degrees");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("ऋण ५ लाख"), java.util.Arrays.asList("500000"), "ऋण as a loan: not a sign");
        eq(lost("-5度です。", "माइनस ५ डिग्री हो।", "-5"), false, "src -5度 vs माइनस ५ डिग्री: no NUMBER_LOST");
        eq(lost("-5度です。", "५ डिग्री माथि हो।", "-5"), true, "src -5度 vs ५ डिग्री माथि: NUMBER_LOST(-5)");
        eq(lost(JaBelowZero.rewrite("氷点下5度です。"), "५ डिग्री माथि हो।", "-5"), true, "device sentence rewritten: the lost sign is flagged");

        eq(PlamoTranslator.busyNoExamples(0, 2), true, "2 behind: no examples");
        eq(PlamoTranslator.busyNoExamples(10_000, 0), true, "10 s waited: no examples");
        eq(PlamoTranslator.busyNoExamples(9_999, 1), false, "less busy: examples kept");
        // magi.428: one example with plamoOneExample; the parts log line never throws
        eq(PlamoTranslator.maxExamples(false), 3, "examples: 3 by default");
        eq(PlamoTranslator.maxExamples(true), 1, "examples: 1 with plamoOneExample");
        List<PlamoPrompt.Turn> h = new java.util.ArrayList<>();
        h.add(null);
        h.add(new PlamoPrompt.Turn("あ", "a"));
        eq(PlamoTranslator.partsLine(PlamoTranslator.SLOT_RETRY, h, 0, java.util.Arrays.asList((Glossary.Term) null), null, null),
                "parts slot=2 conversation=0/0c examples=2/2c glossary=1/0c input=0c prompt=0c", "parts line: nulls counted as empty");
        eq(PlamoTranslator.partsLine(0, null, 5, null, "x", "yz"),
                "parts slot=0 conversation=0/0c examples=0/0c glossary=0/0c input=1c prompt=2c", "parts line: no history");
        // magi.638 log: the retry slot's turn just before is not named an example
        eq(PlamoTranslator.retryLabel(0, 0), "plamo", "retry label: nothing");
        eq(PlamoTranslator.retryLabel(3, 0), "plamo+examples", "retry label: examples");
        eq(PlamoTranslator.retryLabel(1, 1), "plamo+last", "retry label: turn just before only");
        eq(PlamoTranslator.retryLabel(4, 1), "plamo+last+examples", "retry label: turn just before and examples");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
