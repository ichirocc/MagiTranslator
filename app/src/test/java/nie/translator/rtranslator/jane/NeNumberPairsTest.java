package nie.translator.rtranslator.jane;

/** Two number words side by side: "two or three", tens and ones said apart. Run with java, no JUnit needed. */
public class NeNumberPairsTest {
    private static int failed = 0;

    public static void main(String[] args) {
        String[][] rows = {
            {"दुई तीन मिनेट काँप्नुभयो", "2-3 मिनेट काँप्नुभयो"}, {"पाँच छ जना आउनुभयो", "5-6 जना आउनुभयो"}, {"पाँच सात जना आउनुभयो", "5-7 जना आउनुभयो"},
            {"दस पन्ध्र मिनेट पर्खनुहोस्", "10-15 मिनेट पर्खनुहोस्"}, {"चार पाँच बजे आउनुहोस्", "4-5 बजे आउनुहोस्"}, {"तीन चार घण्टासम्म नखानुहोस्", "3-4 घण्टासम्म नखानुहोस्"},
            {"दिनमा दुई तीन पटक", "दिनमा 2-3 पटक"}, {"दुई तीन सय जना", "2-3 सय जना"}, {"अक्सिजन नब्बे दुई प्रतिशत छ", "अक्सिजन 92 प्रतिशत छ"}, {"अक्सिजन 90 दुई प्रतिशत छ", "अक्सिजन 92 प्रतिशत छ"},
            {"दुई तीन चक्की नदिनुहोस्", "2-3 चक्की नदिनुहोस्"},
        };
        for (String[] r : rows) check(r[0], r[1]);
        for (String s : new String[]{"एक दुई तीन पटक", "कोठा दुई तीन जना", "कोठा नम्बर दुई तीन जना", "एक चक्की दुई पटक", "शून्य दशमलव दुई पाँच मिलिग्राम", "एक सय चालीस नब्बे", "दुई तीन", "तीन दुई दिन", "एक एक चक्की",
                "एक सय दुई तीन जना", "औषधि एक शून्य एक", "नब्बे दुई जना", "दुई छ दिन", "आठ बज्न दस मिनेट बाँकी", "यहाँ तीन छ", "चक्की एक दुई पटक दिनुहोस्"}) check(s, s);
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }

    private static void check(String in, String want) {
        String got = NeNumberPairs.write(in);
        if (!want.equals(got)) { failed++; System.out.println("FAIL " + in + " -> " + got + " (want " + want + ")"); }
    }
}
