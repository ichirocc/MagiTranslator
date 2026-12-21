package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: Nepali number words become digits before ne->ja translation */
public class NeNumberNormalizerTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        eq(NeNumberNormalizer.normalize("मैले सत्तरी मिनेट आराम गरें।"), "मैले 70 मिनेट आराम गरें।", "मैले सत्तरी मिनेट आराम गरें।");
        eq(NeNumberNormalizer.normalize("पचहत्तर मिनेट"), "75 मिनेट", "पचहत्तर मिनेट");
        eq(NeNumberNormalizer.normalize("सतहत्तर वटा"), "77 वटा", "सतहत्तर वटा");
        eq(NeNumberNormalizer.normalize("सत्र दिन"), "17 दिन", "सत्र दिन");
        eq(NeNumberNormalizer.normalize("असी प्रतिशत"), "80 प्रतिशत", "असी प्रतिशत");
        eq(NeNumberNormalizer.normalize("सवा दुई घण्टा लाग्छ।"), "2.25 घण्टा लाग्छ।", "सवा दुई घण्टा लाग्छ।");
        eq(NeNumberNormalizer.normalize("सवा दुई बजे आउनुहोस्।"), "2:15 बजे आउनुहोस्।", "सवा दुई बजे आउनुहोस्।");
        eq(NeNumberNormalizer.normalize("पौने तीन बजे"), "2:45 बजे", "पौने तीन बजे");
        eq(NeNumberNormalizer.normalize("साढे चार बजे"), "4:30 बजे", "साढे चार बजे");
        eq(NeNumberNormalizer.normalize("डेढ घण्टा"), "1.5 घण्टा", "डेढ घण्टा");
        eq(NeNumberNormalizer.normalize("अढाई किलो"), "2.5 किलो", "अढाई किलो");
        eq(NeNumberNormalizer.normalize("यो राम्रो छ।"), "यो राम्रो छ।", "यो राम्रो छ।");
        eq(NeNumberNormalizer.normalize("एक कप चिया"), "एक कप चिया", "एक कप चिया");
        eq(NeNumberNormalizer.normalize("पचास हजार रुपैयाँ"), "50000 रुपैयाँ", "पचास हजार रुपैयाँ");
        eq(NeNumberNormalizer.normalize("अठतीस करोड रुपैयाँ"), "380000000 रुपैयाँ", "अठतीस करोड रुपैयाँ");
        eq(NeNumberNormalizer.normalize("तीन करोड असी लाख"), "38000000", "तीन करोड असी लाख");
        eq(NeNumberNormalizer.normalize("दुई सय पचास मिलिलिटर"), "250 मिलिलिटर", "दुई सय पचास मिलिलिटर");
        eq(NeNumberNormalizer.normalize("एक हजार पाँच सय"), "1500", "एक हजार पाँच सय");
        eq(NeNumberNormalizer.normalize("साढे तीन लाख"), "350000", "साढे तीन लाख");
        eq(NeNumberNormalizer.normalize("३ करोड ८० लाख"), "38000000", "३ करोड ८० लाख");
        eq(NeNumberNormalizer.normalize("तापक्रम ३७.५ डिग्री"), "तापक्रम 37.5 डिग्री", "तापक्रम ३७.५ डिग्री");
        eq(NeNumberNormalizer.normalize("सत्तरीको दशक"), "सत्तरीको दशक", "सत्तरीको दशक");
        eq(NeNumberNormalizer.normalize("छ जना आउनुभयो।"), "छ जना आउनुभयो।", "single small number stays");
        eq(NeNumberNormalizer.normalize(""), "", "empty");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
