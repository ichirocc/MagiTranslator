package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: magi.506 the count of a medicine that came out as days or times */
public class NePiecesTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        String[][] lost = {
                {"यो औषधि दुईवटा दिनुहोस्।", "この薬を２日分ください。", "2"},
                {"यो औषधि तीनवटा मात्र दिनुहोस्।", "この薬は3日分だけ飲ませてください。", "3"},
                {"औषधि दुईवटा दिनको दुई पटक दिनुहोस्।", "薬を２日おきに２回服用してください。", "2"},
                {"औषधि तीनवटा दिनको एक पटक दिनुहोस्।", "薬は三日に一度飲ませてください。", "3"},
                {"यो औषधि एउटा दिनुहोस्।", "この薬を1回服用してください。", "1"},
                {"यो दुईवटा दिनुहोस्।", "これを２日ください。", "2"},
                // right
                {"यो औषधि दुईवटा दिनुहोस्।", "この薬を2錠服用してください。", null},
                {"औषधि दुईवटा दिनको दुई पटक दिनुहोस्।", "薬を1日2回、1回2錠飲ませてください。", null},
                {"औषधि दुईवटा दिनको दुई पटक दिनुहोस्।", "薬を2錠、一日に2回飲ませてください。", null},
                {"औषधि एउटा दिनको एक पटक दिनुहोस्।", "薬は1日1回、1錠です。", null},
                {"औषधि दुईवटा दुई दिन दिनुहोस्।", "薬を2錠、2日分ください。", null},
                {"औषधि दुईवटा २ दिनमा एक पटक दिनुहोस्।", "薬を2錠、2日に1回飲ませてください。", null},
                {"यो औषधि दुईवटा दिनुहोस्।", "12日にこの薬を2錠ください。", null},
                {"यो औषधि दुईवटा दिनुहोस्।", "2日目の薬を2錠ください。", null},
                {"एउटा कुरा भन्छु।", "一回言います。", null},   // एउटा is "a" here
                {"दुई दिन आराम गर्नुहोस्।", "2日休んでください。", null},
        };
        for (String[] t : lost) {
            eq(NePieces.lost(t[0], t[1]), t[2], t[0] + " | " + t[1]);
            boolean marked = false;
            for (TranslationValidator.Issue i : TranslationValidator.validateNeToJa(t[0], t[1])) marked |= i.kind == TranslationValidator.Kind.COUNTER_MISMATCH && i.hard;
            eq(marked ? "marked" : "not marked", t[2] != null ? "marked" : "not marked", "the check: " + t[1]);
        }
        String[][] written = {   // the examples of MPtranslation's rewrite/pieces.rs
                {"यो औषधि एउटा दिनुहोस्।", "यो औषधि 1 थान दिनुहोस्।"},
                {"यो औषधि दुईवटा मात्र दिनुहोस्।", "यो औषधि 2 वटा मात्र दिनुहोस्।"},
                {"बिस्कुट एउटा दिनुहोस्।", "बिस्कुट 1 वटा दिनुहोस्।"},
                {"औषधि दुईवटा दिनको तीन पटक दिनुहोस्।", "औषधि दैनिक तीन पटक, एक पटकमा 2 वटा दिनुहोस्।"},
                {"औषधि दिनको तीन पटक दुईवटा दिनुहोस्।", "औषधि दैनिक तीन पटक, एक पटकमा 2 वटा दिनुहोस्।"},
                {"एउटा औषधि दिनुहोस्।", "एउटा औषधि दिनुहोस्।"},
                {"आमालाई एउटा दिनुहोस्।", "आमालाई एउटा दिनुहोस्।"},
                {"यो एउटा दिनुहोस्।", "यो एउटा दिनुहोस्।"},
                {"बिहान एउटा खानुहोस्।", "बिहान एउटा खानुहोस्।"},
                {"कुरा एउटा भन्नुहोस्।", "कुरा एउटा भन्नुहोस्।"},
        };
        for (String[] t : written) eq(NePieces.asDigits(t[0]), t[1], t[0]);
        // ३ लाख ५० हजार is one number
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("बजेट ३ लाख ५० हजार येन").toString(), "[350000]", "3 lakh 50 thousand");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("२ करोड ५० लाख ३ हजार").toString(), "[25003000]", "three scales");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("५० हजार ३ लाख").toString(), "[50000, 300000]", "going up: two numbers");
        eq(nie.translator.rtranslator.jane.text.Numbers.numbers("३ लाख, ५० हजार").toString(), "[300000, 50000]", "a comma between: two numbers");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
