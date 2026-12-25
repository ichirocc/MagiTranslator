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
        // magi.503: with the scale word
        eq(fix("人口は50万人です。", "जनसंख्या ५० लाख छ।"), "जनसंख्या ५ लाख छ।", "50万 written 50 lakh");
        eq(fix("費用は4万5千円です。", "खर्च ४५ लाख येन हो।"), "खर्च ४५ हजार येन हो।", "another scale");
        eq(fix("売り上げは8億5000万円です。", "बिक्री ८.५ करोड येन हो।"), "बिक्री ८५ करोड येन हो।", "a decimal before the scale");
        eq(fix("売り上げは8500万円です。", "बिक्री ८५ करोड येन हो।"), "बिक्री ८.५ करोड येन हो।", "written with a decimal");
        eq(fix("給料は20万円です。", "तलब २० हजार येन हो।"), "तलब २ लाख येन हो।", "ten times too little");
        eq(fix("人口は50万人です。", "जनसंख्या ५ लाख छ।"), null, "right already");
        eq(fix("人口は50万人です。", "जनसंख्या ५ लाख ५० हजार छ।"), null, "a number of two scales is left");
        eq(fix("人口は50万人です。", "जनसंख्या ६ लाख छ।"), null, "another digit with a scale");
        eq(NumberRepair.withScale("123456"), "१२३४५६", "no round number of a scale");
        // a unit of measure after it: the unit may have been changed, which is right
        eq(fix("水を1000ミリリットル飲みました。", "१ लिटर पानी पिएँ।"), null, "1000 ml = 1 litre");
        eq(fix("水を1000ミリリットル飲みました。", "1 L पानी पिएँ।"), null, "1000 ml = 1 L");
        eq(fix("米を10000グラム買いました。", "१० किलो चामल किनेँ।"), null, "10000 g = 10 kg");
        // without the setting: five digits or more
        List<TranslationValidator.Issue> big = TranslationValidator.validateJaToNe("人口は50万人です。", "जनसंख्या ५० लाख छ।", Collections.emptyList());
        eq(NumberRepair.repair("जनसंख्या ५० लाख छ।", big, false), "जनसंख्या ५ लाख छ।", "a big number without the setting");
        List<TranslationValidator.Issue> small = TranslationValidator.validateJaToNe("5000円です。", "५०० येन हो।", Collections.emptyList());
        eq(NumberRepair.repair("५०० येन हो।", small, false), null, "a small number needs the setting");
        eq(NumberRepair.repair("५०० येन हो।", small, true), "५००० येन हो।", "a small number with the setting");
        eq(NumberRepair.significant("8500"), "85", "significant digits");
        eq(NumberRepair.value("८५,०००"), "85000", "Devanagari run value");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
