package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;

/** Plain Java, run by the release workflow: magi.421 a number's zeros put back as said (setting numberRepair) */
public class NumberRepairTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    static String fix(String ja, String ne) {
        List<TranslationValidator.Issue> issues = TranslationValidator.validateJaToNe(ja, ne, Collections.emptyList());
        String out = NumberRepair.repair(ne, issues);
        if (out != null && TranslationValidator.hardCount(TranslationValidator.validateJaToNe(ja, out, Collections.emptyList())) > 0) return "still hard";
        return out;
    }

    public static void main(String[] args) {
        eq(fix("850000000円です。", "८५००००००००० येन हो।"), "८५००००००० येन हो।", "device: 850000000 written with two zeros more");
        eq(fix("5000円です。", "५०० येन हो।"), "५००० येन हो।", "a zero lost");
        eq(fix("5000円です。", "5,00,000 येन हो।"), null, "lakh grouping is not one run as Numbers reads it: left");
        eq(fix("5000円です。", "50,000 येन हो।"), "५००० येन हो।", "grouping comma read as one number");
        eq(fix("3時です。", "४ बजे हो।"), null, "another digit: not a zero slip");
        eq(fix("5000円です。", "५००० येन हो।"), null, "nothing wrong: nothing done");
        eq(NumberRepair.repair("५०० र ५००", TranslationValidator.validateJaToNe("5000と500", "५०० र ५०", Collections.emptyList())), null, "not one lost and one added");
        eq(NumberRepair.significant("8500"), "85", "significant digits");
        eq(NumberRepair.value("८५,०००"), "85000", "Devanagari run value");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
