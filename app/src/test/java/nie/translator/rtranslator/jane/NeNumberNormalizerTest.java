package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: Nepali number words become digits before ne->ja translation */
public class NeNumberNormalizerTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = java.util.Objects.equals(want, got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        eq(NeNumberNormalizer.normalize("मैले सत्तरी मिनेट आराम गरें।"), "मैले 70 मिनेट आराम गरें।", "मैले सत्तरी मिनेट आराम गरें।");
        eq(NeNumberNormalizer.normalize("पचहत्तर मिनेट"), "75 मिनेट", "पचहत्तर मिनेट");
        eq(NeNumberNormalizer.normalize("सतहत्तर वटा"), "77 वटा", "सतहत्तर वटा");
        eq(NeNumberNormalizer.normalize("सत्र दिन"), "17 दिन", "सत्र दिन");
        eq(NeNumberNormalizer.normalize("असी प्रतिशत"), "80 प्रतिशत", "असी प्रतिशत");
        eq(NeNumberNormalizer.normalize("सवा दुई घण्टा लाग्छ।"), "2 घण्टा 15 मिनेट लाग्छ।", "सवा दुई घण्टा लाग्छ।");
        eq(NeNumberNormalizer.normalize("सवा दुई बजे आउनुहोस्।"), "2:15 बजे आउनुहोस्।", "सवा दुई बजे आउनुहोस्।");
        eq(NeNumberNormalizer.normalize("पौने तीन बजे"), "2:45 बजे", "पौने तीन बजे");
        eq(NeNumberNormalizer.normalize("साढे चार बजे"), "4:30 बजे", "साढे चार बजे");
        eq(NeNumberNormalizer.normalize("डेढ घण्टा"), "डेढ घण्टा", "डेढ घण्टा");
        eq(NeNumberNormalizer.normalize("अढाई किलो"), "अढाई किलो", "अढाई किलो");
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
        // magi.419 (§132): the danda is not part of a word
        eq(NeNumberNormalizer.normalize("उनी सत्तरी।"), "उनी 70।", "danda after a number word");
        eq(NeNumberNormalizer.normalize("दुई सय।"), "200।", "danda after a scale word");
        eq(NeNumberNormalizer.normalize("पचास॥"), "50॥", "double danda");
        // never throws, falls back to the text
        eq(NeNumberNormalizer.normalize("साढे 99999999999"), "साढे 99999999999", "a huge number after साढे");
        eq(NeNumberNormalizer.normalize("साढे 99999999999 बजे"), "साढे 99999999999 बजे", "a huge clock hour");
        StringBuilder longIn = new StringBuilder();
        for (int i = 0; i < 600; i++) longIn.append("एक सय ");
        String got = NeNumberNormalizer.normalize(longIn.toString());
        eq(got, longIn.toString(), "600 x एक सय: no StackOverflowError (an ambiguous run stays as written)");
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 20000; i++) huge.append("सत्तरी ");
        eq(NeNumberNormalizer.normalize(huge.toString()).startsWith("70 70 ") ? "ok" : "bad", "ok", "20000 words");
        eq(NeNumberNormalizer.normalize("१२३४५६७८९०१२३४५६७८९० करोड"), "12345678901234567890 करोड", "too many digits stay");
        eq(NeNumberNormalizer.normalize(null), null, "null");
        // halves that are not a clock stay as words; clock forms convert
        eq(NeNumberNormalizer.normalize("डेढ महिना"), "डेढ महिना", "डेढ महिना stays");
        eq(NeNumberNormalizer.normalize("साढे छ महिना"), "साढे छ महिना", "साढे छ महिना stays");
        eq(NeNumberNormalizer.normalize("साढे पचास किलो"), "साढे पचास किलो", "no half-converted साढे 50");
        eq(NeNumberNormalizer.normalize("पौने एघार बजे"), "10:45 बजे", "पौने एघार बजे");
        eq(NeNumberNormalizer.normalize("पौने एक बजे"), "12:45 बजे", "पौने एक बजे");
        eq(NeNumberNormalizer.normalize("डेढ बजे"), "1:30 बजे", "डेढ बजे");
        eq(NeNumberNormalizer.normalize("अढाई बजेसम्म"), "2:30 बजेसम्म", "अढाई बजेसम्म");
        eq(NeNumberNormalizer.normalize("सवा ३ बजे"), "3:15 बजे", "सवा ३ बजे");
        // a half with a scale: a whole number or nothing (no "1.5 लाख", no "1.5 सय")
        eq(NeNumberNormalizer.normalize("1.5 लाख रुपैयाँ"), "150000 रुपैयाँ", "1.5 लाख");
        eq(NeNumberNormalizer.normalize("डेढ सय"), "150", "डेढ सय");
        eq(NeNumberNormalizer.normalize("अढाई हजार"), "2500", "अढाई हजार");
        eq(NeNumberNormalizer.normalize("सवा दुई सय"), "225", "सवा दुई सय");
        eq(NeNumberNormalizer.normalize("1.333 सय"), "1.333 सय", "not a whole number: stays");
        // a quarter more or less: the models misread it, so lengths, weights and sums are written out (2026-12-23)
        String[][] quarters = {
            {"सवा दुई घण्टापछि आउँछु।", "2 घण्टा 15 मिनेटपछि आउँछु।"},
            {"पौने तीन घण्टाको बाटो", "2 घण्टा 45 मिनेटको बाटो"},
            {"पौने एक घण्टासम्म", "45 मिनेटसम्म"},
            {"सवा ३ घन्टा", "3 घन्टा 15 मिनेट"},
            {"सवा दस घण्टा", "10 घण्टा 15 मिनेट"},
            {"सवा घण्टा ढिलो भयो", "1 घण्टा 15 मिनेट ढिलो भयो"},
            {"पौन घण्टा लाग्यो", "45 मिनेट लाग्यो"},
            {"सवा दुई किलो घट्यो", "2.25 किलो घट्यो"},
            {"पौने दुई लिटर पानी", "1.75 लिटर पानी"},
            {"पौने एक किलोमिटर टाढा", "0.75 किलोमिटर टाढा"},
            {"सवा किलो आलु", "1.25 किलो आलु"},
            {"पौन लिटरमा", "0.75 लिटरमा"},
            {"सवा सय जना", "125 जना"},
            // as speech recognition writes what is said: एक left out, an ending written on the last number
            {"मेरो प्रेसर सय १८ छ।", "मेरो प्रेसर 118 छ।"},
            {"प्रेसर सय २० ८० छ।", "प्रेसर 120/80 छ।"},
            {"सय ५० रुपैयाँ", "150 रुपैयाँ"},
            {"सय जना आए", "सय जना आए"},
            {"सय २ सय रुपैयाँ", "सय 200 रुपैयाँ"},
            {"केही सय १८", "केही सय 18"},
            {"हजार ५ सय रुपैयाँ लाग्यो।", "1500 रुपैयाँ लाग्यो।"}, {"हजार पाँच सय पचास", "1550"}, {"२ हजार ५ सय", "2500"}, {"केही हजार पाँच सय", "केही हजार 500"}, {"हजार रुपैयाँ", "हजार रुपैयाँ"},
            {"म २ हजार ११मा जन्मेको।", "म 2011मा जन्मेको।"},
            {"२ हजार ५ सय २०को", "2520को"},
            // the ending on the last scale word
            {"२ हजार ५ सयमा किनेको", "2500मा किनेको"}, {"दुई हजार पाँच सयको बिल आयो।", "2500को बिल आयो।"}, {"तीन लाख बीस हजारमा बेचेँ।", "320000मा बेचेँ।"}, {"हजारको नोट छ?", "हजारको नोट छ?"},
            {"१ सय २०मा", "120मा"},
            {"२ हजार ११ मा", "2011 मा"},
            {"१ सय २०", "120"},
            {"३७ दशमलव ५ डिग्री", "37.5 डिग्री"},
            {"सवा लाख रुपैयाँ", "125000 रुपैयाँ"},
            {"पौने दुई सय", "175"},
            // left as said: no unit, a unit that is not written with quarters, or not a whole number
            {"सवा दुई महिना भयो", "सवा दुई महिना भयो"},
            {"पौने दुई वर्ष", "पौने दुई वर्ष"},
            {"सवा दुई", "सवा दुई"},
            {"सवा। घण्टा बज्यो", "सवा। घण्टा बज्यो"},
            {"पौन", "पौन"},
            {"सवा 1.5 किलो", "सवा 1.5 किलो"},
            {"सवा 1000 किलो", "सवा 1000 किलो"},
            {"सवा 0 घण्टा", "सवा 0 घण्टा"},
            // the models read these halves right: the words stay
            {"साढे तीन घण्टा", "साढे तीन घण्टा"},
            {"साढे दुई किलो", "साढे दुई किलो"},
            {"डेढ लिटर", "डेढ लिटर"},
            // but not a temperature
            {"साढे सैंतीस डिग्री ज्वरो छ।", "37.5 डिग्री ज्वरो छ।"},
            // 2026-12-23: छ after a number is "is", not a six to add (a blood sugar of 200 became 206)
            {"सुगर दुई सय छ।", "सुगर 200 छ।"},
            {"प्रेसर एक सय चालीस छ।", "प्रेसर 140 छ।"},
            {"दुई सय छ जना", "206 जना"},
            {"एक हजार छ सय", "1600"},
            // other ways to say a number that the models misread
            {"आठ बज्न दस मिनेट बाँकी छ।", "7:50 बजे छ।"},
            {"एक बज्न पाँच मिनेट बाँकी", "12:55 बजे"},
            {"तीन चौथाइ खायो", "3/4 खायो"},
            {"दुई तिहाइ", "2/3"},
            {"ज्वरो अठतीस दशमलव दुई छ।", "ज्वरो 38.2 छ।"},
            {"रक्तचाप एक सय चालीस नब्बे छ।", "रक्तचाप 140/90 छ।"},
            {"प्रेसर एक सय तीस बाइ असी", "प्रेसर 130/80"},
            {"मेरो घर 140 90 नम्बर", "मेरो घर 140 90 नम्बर"},
            {"पाँच गते आउनुहोस्।", "5 गते आउनुहोस्।"},
            {"आधा लिटर पानी", "500 मिलिलिटर पानी"},
            // the hints of FixedTerms need these as they are
            {"आधा चक्की दिनुहोस्।", "आधा चक्की दिनुहोस्।"},
            {"पर्सि आउँछु।", "पर्सि आउँछु।"},
        };
        for (String[] p : quarters) eq(NeNumberNormalizer.normalize(p[0]), p[1], p[0]);
        // compound multipliers
        eq(NeNumberNormalizer.normalize("दुई सय तीन हजार"), "203000", "दुई सय तीन हजार");
        eq(NeNumberNormalizer.normalize("उनान्सय हजार"), "99000", "उनान्सय हजार");
        eq(NeNumberNormalizer.normalize("दुई करोड करोड"), "दुई करोड करोड", "repeated scale stays");
        eq(NeNumberNormalizer.normalize("पचास हजार हजार"), "पचास हजार हजार", "repeated हजार stays");
        eq(NeNumberNormalizer.normalize("एक हजार पाँच"), "1005", "एक हजार पाँच");
        eq(NeNumberNormalizer.normalize("दुईसय रुपैयाँ"), "200 रुपैयाँ", "scale written on");
        eq(NeNumberNormalizer.normalize("एक लाख पच्चीस हजार"), "125000", "एक लाख पच्चीस हजार");
        // सत्र only with a numeric context
        eq(NeNumberNormalizer.normalize("यो सत्र राम्रो थियो।"), "यो सत्र राम्रो थियो।", "सत्र = session stays");
        eq(NeNumberNormalizer.normalize("सत्र।"), "सत्र।", "सत्र alone stays");
        eq(NeNumberNormalizer.normalize("सत्र जना"), "17 जना", "सत्र जना");
        eq(NeNumberNormalizer.normalize("सत्र मिनेटमा"), "17 मिनेटमा", "सत्र मिनेटमा");
        eq(NeNumberNormalizer.normalize("सत्र सय"), "1700", "सत्र सय");
        // variants
        eq(NeNumberNormalizer.normalize("अट्ठाईस दिन"), "28 दिन", "अट्ठाईस");
        eq(NeNumberNormalizer.normalize("अट्\u200Dठाइस दिन"), "28 दिन", "ZWJ inside");
        eq(NeNumberNormalizer.normalize("सत्\u200Cतरी मिनेट"), "70 मिनेट", "ZWNJ inside");
        // the ne->ja check reads the normalised source: natural Japanese keeps every number (no NUMBER_LOST)
        String[][] pairs = {
            {"डेढ घण्टा लाग्छ।", "1時間半かかります。"},
            {"अढाई दिन बस्नुहोस्।", "2日半いてください。"},
            {"साढे छ महिना भयो।", "6か月半になりました。"},
            {"सवा दुई बजे आउनुहोस्।", "2時15分に来てください。"},
            {"सवा दुई घण्टा लाग्छ।", "2時間15分かかります。"},
            {"पौन घण्टा पर्खनुहोस्।", "45分お待ちください。"},
            {"सवा दुई किलो घट्यो।", "2.25キロ減りました。"},
            {"पौने तीन बजे खाना।", "2時45分にご飯です。"},
            {"सत्तरी मिनेट आराम गरें।", "70分休みました。"},
            {"डेढ सय रुपैयाँ।", "150ルピーです。"},
        };
        for (String[] p : pairs) {
            String src = NeNumberNormalizer.forNeJa(p[0]);
            boolean lost = false;
            for (TranslationValidator.Issue i : JaNeTranslator.validate(src, p[1], java.util.Collections.emptyList(), "ja"))
                if (i.hard && i.kind == TranslationValidator.Kind.NUMBER_LOST) lost = true;
            eq(lost ? "NUMBER_LOST " + src : "ok", "ok", "check: " + p[0] + " / " + p[1]);
        }
        // how often: 3 चोटि was read as 35 minutes or four o'clock, दुई दिनमा एक पटक as twice a day
        String[][] often = {
            {"दिनको 3 चोटि आँखामा औषधि हाल्छु।", "दिनको 3 पटक आँखामा औषधि हाल्छु।"},
            {"राति दुई चोटि उठेँ।", "राति दुई पटक उठेँ।"},
            {"पन्ध्र चोटि", "15 पटक"},
            {"कति चोटि बान्ता भयो?", "कति पटक बान्ता भयो?"},
            {"हिमालको चोटि", "हिमालको चोटि"},
            {"यो औषधि दुई दिनमा एक पटक खानुहोस्।", "यो औषधि हरेक दुई दिनमा एक पटक खानुहोस्।"},
            {"३ हप्तामा एक चोटि जाँच हुन्छ।", "हरेक 3 हप्तामा एक पटक जाँच हुन्छ।"},
            {"बाह्र घण्टामा एक पटक", "हरेक 12 घण्टामा एक पटक"},
            {"हरेक दुई दिनमा एक पटक", "हरेक दुई दिनमा एक पटक"},
            {"एक दिनमा दुई पटक", "एक दिनमा दुई पटक"},
            {"3 दिनमा एक पटक मात्र दिसा भयो।", "3 दिनमा एक पटक मात्र दिसा भयो।"},
            {"3 दिनमा एक पटक पनि दिसा भएन।", "3 दिनमा एक पटक पनि दिसा भएन।"},
            // every two hours was read as "two hours and two minutes"
            {"दुई-दुई घण्टामा दूध खुवाउनुहोस्।", "हरेक दुई घण्टामा दूध खुवाउनुहोस्।"},
            {"तीस तीस मिनेटमा हेर्नुहोस्।", "हरेक 30 मिनेटमा हेर्नुहोस्।"},
            {"हरेक २-२ घण्टामा", "हरेक 2 घण्टामा"},
            {"2-3 घण्टामा आउँछु।", "2-3 घण्टामा आउँछु।"},
            {"दिनमा 3 पटक 2-2 चक्की", "दिनमा 3 पटक 2-2 चक्की"},
            // two hours since the medicine was read as taking it for two hours
            {"औषधि खाएको दुई घण्टा भयो।", "औषधि खाएपछि दुई घण्टा भयो।"},
            {"मैले कुरेको दुई घण्टा भयो।", "मैले कुरेको दुई घण्टा भयो।"},
            // the polite "you" was read as "the day before yesterday" or "mother-in-law"; as an answer or a call it stays
            {"हजुरलाई तिर्खा लाग्यो?", "तपाईंलाई तिर्खा लाग्यो?"},
            {"हजुर कहाँ दुख्छ?", "तपाईं कहाँ दुख्छ?"},
            {"हुन्छ हजुर।", "हुन्छ हजुर।"},
            {"हुन्छ हजुर म आउँछु।", "हुन्छ हजुर म आउँछु।"},
            {"हजुर, एकछिन पर्खनुहोस्।", "हजुर, एकछिन पर्खनुहोस्।"},
            {"हजुरआमा र हजुरबुबालाई भन्नुहोस्।", "हजुरआमा र हजुरबुबालाई भन्नुहोस्।"},
            //magi.435: spaced grandparents and unpunctuated answers keep हजुर
            {"हजुर आमा आउनुभयो।", "हजुर आमा आउनुभयो।"},
            {"हजुर बुबालाई भन्नुहोस्।", "हजुर बुबालाई भन्नुहोस्।"},
            {"हजुर ठिक छ", "हजुर ठिक छ"},
            {"हजुर ठीक छ", "हजुर ठीक छ"},
            {"हजुर बुझें", "हजुर बुझें"},
            {"हजुर बुझेँ", "हजुर बुझेँ"},
            {"हजुर हुन्छ", "हजुर हुन्छ"},
            {"हजुर हो", "हजुर हो"},
            {"हजुर अँ", "हजुर अँ"},
            {"हजुर हजुर", "हजुर हजुर"},
            // "morning evening" lost the evening
            {"बिहान बेलुका औषधि खानुहोस्।", "बिहान र बेलुका औषधि खानुहोस्।"},
            {"बिहान बेलुकाको औषधि", "बिहान र बेलुकाको औषधि"},
            {"साँझ बिहान हिँड्नुहोस्।", "बिहान र बेलुका हिँड्नुहोस्।"},
            {"बिहान दिउँसो बेलुका खानुहोस्।", "बिहान दिउँसो र बेलुका खानुहोस्।"},
            {"बिहान र बेलुका", "बिहान र बेलुका"},
        };
        for (String[] p : often) eq(NeNumberNormalizer.normalize(p[0]), p[1], p[0]);
        // the hook of both engines
        eq(NeNumberNormalizer.forNeJa("सत्तरी मिनेट"), "70 मिनेट", "forNeJa on by default");
        System.setProperty("jane.neNumbers", "false");
        eq(NeNumberNormalizer.forNeJa("सत्तरी मिनेट"), "सत्तरी मिनेट", "forNeJa off");
        System.clearProperty("jane.neNumbers");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
