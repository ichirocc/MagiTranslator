package nie.translator.rtranslator.jane;

/** The owner's NG/OK table (dictionaries/review/humanitude_ng_ok_2026-12-02.tsv): NG in, OK out; and no change
 *  without the Japanese expression. Plain Java. */
public class CareRegisterTest {
    static int failures = 0;

    static void eq(String want, String got, String what) {
        if (want.equals(got)) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + "\n     want " + want + "\n     got  " + got); }
    }

    public static void main(String[] args) {
        eq("अन्तिम समयसम्म 'एक व्यक्ति' को रूपमा सम्मान गर्नु हो।",
                CareRegister.fix("最期の時まで、ひとりの人間として存在し続けられるようにすること", "अन्तिम समयसम्म 'एक मानिस' को रूपमा उपलब्ध राख्नु हो।"), "1 a person is respected, not kept available");
        eq("हेरचाह पाउने व्यक्तिलाई", CareRegister.fix("ケアを受ける人に", "पाउने मान्छेलाई"), "2 हेरचाह पाउने व्यक्ति");
        eq("नरम व्यवहार गर्ने तरिका", CareRegister.fix("優しい接し方のテクニック", "नरम व्यवहारको तकनीक"), "3 तकनीक -> व्यवहार गर्ने तरिका");
        eq("यो तरिकाको अभ्यास", CareRegister.fix("このテクニックの練習", "यो तकनीकको अभ्यास"), "3 तकनीकको -> तरिकाको (練習: अभ्यास kept)");
        eq("अरूसँग आँखा जुधाउनु", CareRegister.fix("他者と目を合わせること", "अरूसँग आँखा मिलाउनु"), "4 आँखा जुधाउनु");
        eq("आँखा जुधाएर कुरा गर्नुहोस्", CareRegister.fix("目を合わせて話してください", "आँखा मिलाएर कुरा गर्नुहोस्"), "4 any form (मिलाएर)");
        eq("आँखाको उचाइ मिलाएर हेर्नुहोस्", CareRegister.fix("目線を合わせて見てください", "आँखाको उचाइ मिलाएर हेर्नुहोस्"), "4 目線を合わせる (eye level) is not changed");
        eq("यी क्षमताहरू कमजोर हुँदै गएपछि", CareRegister.fix("これらの機能が失われると", "यी कार्यहरू हराएपछि"), "5 क्षमता कमजोर हुँदै जानु");
        eq("\"तपाईं र म दुवै समान मानिस हौं\" भन्ने सन्देश निरन्तर दिँदै",
                CareRegister.fix("「あなたも私も同じ人間です」というメッセージを送り続け", "\"तपाईं र म दुवै एउटै मानिस हौं\" भन्ने सन्देश निरन्तर पठाउँदै"), "6 समान मानिस, सन्देश दिनु");
        eq("इमेलबाट सन्देश पठाउनुहोस्", CareRegister.fix("メールでメッセージを送ってください", "इमेलबाट सन्देश पठाउनुहोस्"), "6 a mail is sent: पठाउनु kept");
        eq("एउटै मानिसले हेर्छ", CareRegister.fix("同じ人が担当します", "एउटै मानिसले हेर्छ"), "6 同じ人 (one person) is not changed");
        eq("हेरचाह गराउन नमान्नु", CareRegister.fix("ケアを嫌がること", "हेरचाह गराउन अनिच्छुक हुनु"), "7 नमान्नु");
        eq("हात पन्छाउनु", CareRegister.fix("手を払いのけること", "हात हटाएर टाढा गर्नु"), "8 हात पन्छाउनु");
        eq("रोगका कारण हुने अकारण आक्रमण", CareRegister.fix("病気による理不尽な攻撃", "रोगका कारण हुने अन्यायपूर्ण आक्रमण"), "9 अकारण");
        eq("पछाडिबाट शरीर समातेको वा लुगा फुकालिदिएको भएमा",
                CareRegister.fix("後ろから体をつかまれたり服を脱がされたりすれば", "पछाडिबाट शरीर समातेको वा लुगा उताराएको भएमा"), "10 लुगा फुकालिदिएको");
        eq("हेरचाह गर्ने पक्षले व्यवहार गर्ने तरिकामा समस्या छ",
                CareRegister.fix("ケアする側の関わり方に問題がある", "हेरचाह गर्ने पक्षले समाधान गर्ने तरिकामा समस्या छ"), "11 व्यवहार गर्ने तरिका");
        eq("समस्या समाधान गर्ने तरिका", CareRegister.fix("問題の解決の仕方と関わり方", "समस्या समाधान गर्ने तरिका"), "11 解決: kept");
        eq("मानसिक सोच मात्रैले पनि, कार्यस्थलको व्यस्तता",
                CareRegister.fix("精神論だけでは、現場の忙しさ", "मानसिक सिद्धान्त मात्रैले पनि, अभ्यासको व्यस्तता"), "12 मानसिक सोच, कार्यस्थल");
        eq("अभ्यासको समय", CareRegister.fix("練習の時間", "अभ्यासको समय"), "12 no 現場: अभ्यास kept");
        eq("अभ्यासमा जानुहोस्", CareRegister.fix("現場実習に行ってください", "अभ्यासमा जानुहोस्"), "12 現場実習 (practicum): kept");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
