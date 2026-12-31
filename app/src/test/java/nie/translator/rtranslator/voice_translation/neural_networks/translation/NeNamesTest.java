package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.JaCareAsrFix;
import java.util.List;

/** NeNames (magi.211): names of the Japanese text checked in Nano's Nepali answer (device magi.172). */
public class NeNamesTest {
    static int failures = 0;

    static void eq(Object expected, Object actual, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) { failures++; System.out.println("FAIL " + what + ": expected " + expected + " got " + actual); }
    }

    static String miss(String ja, String ne) { return NeNames.missing(NeNames.found(ja, ""), ne); }

    public static void main(String[] args) {
        //device magi.172: Nano's wrong names rejected, PLaMo's right ones kept
        eq("name_missing", miss("古田さんをリフトでお風呂に入れてください", "कुतासालाई लिफ्टको प्रयोग गरेर न्हाउन दिनुहोस्।"), "कुतासा");
        eq("name_missing", miss("古田さんをストレッチャーから車椅子に上してください", "कुताडा ज्यूलाई स्ट्रेचरबाट व्हीलचेयरमा उठाउनुहोस्।"), "कुताडा");
        eq(null, miss("古田さんをストレッチャーから車椅子に移乗してください", "फुरुताजीलाई स्ट्रेचरबाट ह्वीलचियरमा चढाइदिनुहोस्।"), "फुरुताजी");
        eq(null, miss("伊藤さんをトイレに誘導してください。その後田中さんを真ん中のトイレに連れて行ってください",
                "इतोलाई शौचालयमा कतै लिएर जाने र त्यसपछि तनाकालाई मध्यमा भएको शौचालयमा लैजानुहोस्।"), "इतो तनाका");
        eq(null, miss("鈴木さんを居室にお連れしてください", "सुजुकीजीलाई कोठामा लैजानुहोस्।"), "सुजुकी");
        eq(null, miss("おはようございます", "सुप्रभात"), "no name");
        //a name without an honorific is not checked (田中 in 田中町 etc.)
        eq(0, NeNames.found("田中町に行きます", "").size(), "no honorific");
        //registered names count too
        List<String[]> reg = NeNames.found("大島さん、おはよう", "大島=おおしま");
        eq(1, reg.size(), "registered");
        eq("name_missing", NeNames.missing(reg, "शुभ प्रभात"), "registered missing");
        eq(null, NeNames.missing(reg, "ओशिमाजी, शुभ प्रभात"), "registered kept");
        //the full stop between two requests (JaCareAsrFix, magi.211)
        eq("伊藤さんをトイレに誘導してください。その後田中さんを", JaCareAsrFix.fix("伊藤さんをトイレに誘導してくださいその後田中さんを"), "split");
        eq("伊藤さんをトイレに誘導してください。その後", JaCareAsrFix.fix("伊藤さんをトイレに誘導してください。その後"), "already split");
        //magi.223: names in Latin letters for Nano
        java.util.List<String[]> fn = java.util.Arrays.asList(new String[]{"古田", "furuta"}, new String[]{"田", "ta"});
        eq("Furutaさんをベッドから車椅子に移乗してください。", NeNames.romanized("古田さんをベッドから車椅子に移乗してください。", fn), "romanized, longest first");
        eq("古田の畑", NeNames.romanized("古田の畑", fn), "no honorific: kept");
        //Hindi in Nano's answer (magi.211, device magi.172 08:30:41)
        eq("hindi आप", NeNames.hindi("यदि आप अंदर लाते हैं"), "hindi");
        eq(null, NeNames.hindi("तपाईंले भित्र ल्याउनुहुन्छ भने"), "nepali");
        eq(null, NeNames.hindi("स्वादिष्ट छ है।"), "nepali particle है");
        eq(null, NeNames.hindi("म भन्न चाहन्छु, गना ज्यू।"), "nepali 2");
        eq("hindi नहीं", NeNames.hindi("मुझको पता नहीं!"), "hindi with punctuation");
        eq(null, NeNames.hindi("तपाईं कहाँ जानुहुन्छ?"), "nepali कहाँ");
        eq(null, NeNames.hindi("उनीहरू त्यहाँ रहे।"), "nepali रहे");
        eq(true, NeNames.asName("古田さんをベッドへ", "古田"), "magi.239: 古田さん is a name");
        eq(false, NeNames.asName("古田の町へ", "古田"), "no honorific: no name");
        eq(false, NeNames.asName("目指す", "目"), "a word");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
