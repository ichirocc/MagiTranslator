package nie.translator.rtranslator.jane;

/** magi.236 (plain Java, run by the release workflow): a verb term counts in its conjugated forms */
public class TermStemTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        yes(TranslationValidator.containsTermLoose("३ सेकेन्डसम्म अवस्था पक्का गर्नेछु।", "पक्का गर्नु"), "पक्का गर्नु in पक्का गर्नेछु");
        yes(TranslationValidator.containsTermLoose("अवस्था पक्का गरी भित्र पस्छु।", "पक्का गर्नु"), "पक्का गर्नु in पक्का गरी");
        yes(TranslationValidator.containsTermLoose("बेडमा सार्नुहोस्।", "सार्नु"), "सार्नु in सार्नुहोस्");
        yes(TranslationValidator.containsTermLoose("बेडबाट ह्वीलचियरमा सार्ने काम", "सार्नु"), "सार्नु in सार्ने");
        yes(!TranslationValidator.containsTermLoose("भात खान्छु।", "खानु"), "a 2-letter stem (खा) does not count");
        yes(!TranslationValidator.containsTermLoose("ढोका ढक्नुहोस्।", "पक्का गर्नु"), "another verb: missing");
        yes(!TranslationValidator.containsTermLoose("नियम अनुसार काम गर्छु।", "सार्नु"), "सार्नु not in अनुसार (a word start only)");
        yes(TranslationValidator.containsTermLoose("ठिक छ।सारेर राख्नुहोस्", "सार्नु"), "सार्नु right after the danda (a word start)");
        yes(TranslationValidator.containsTermLoose("ह्वीलचियर", "ह्वीलचियर"), "a noun as before");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
