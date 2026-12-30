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
        // the forms the rules made into no word
        eq("तकनीकी समस्या छ", CareRegister.fix("技術的な問題があります", "तकनीकी समस्या छ"), "3 तकनीकी (technical) is not तरिकाी");
        eq("नरम व्यवहारको तकनीकी पक्ष", CareRegister.fix("優しい接し方のテクニック", "नरम व्यवहारको तकनीकी पक्ष"), "3 व्यवहारको तकनीकी is not cut");
        eq("सन्देश दिनुहोस्", CareRegister.fix("メッセージを送ってください", "सन्देश पठाउनुहोस्"), "6 पठाउनुहोस् -> दिनुहोस् (not दिउनुहोस्)");
        eq("म हरेक दिन सन्देश दिन्छु", CareRegister.fix("毎日メッセージを送ります", "म हरेक दिन सन्देश पठाउँछु"), "6 पठाउँछु -> दिन्छु (not दिँछु)");
        eq("सन्देश दिने व्यक्ति", CareRegister.fix("メッセージを送る人", "सन्देश पठाउने व्यक्ति"), "6 पठाउने -> दिने");
        eq("सन्देश दिएँ", CareRegister.fix("メッセージを送った", "सन्देश पठाएँ"), "6 पठाएँ -> दिएँ");
        eq("सन्देश पठाउँला", CareRegister.fix("メッセージを送るつもりです", "सन्देश पठाउँला"), "6 पठाउँला: no rule, kept");
        eq("नुहाउन अनिच्छुक हुनुहुन्छ", CareRegister.fix("お風呂を嫌がっています", "नुहाउन अनिच्छुक हुनुहुन्छ"), "7 हुनुहुन्छ is not नमान्नुहुन्छ");
        eq("हेरचाह पाउने व्यक्ति", CareRegister.fix("介護を受ける人", "सेवा पाउने मान्छे"), "2 सेवा पाउने मान्छे is not सेवा हेरचाह ...");
        eq("लौरो, चस्मा, डेन्चर", CareRegister.fix("杖、眼鏡、入れ歯", "लिङ्ग, चस्मा, डेन्चर"), "cane: list");
        eq("लौरो", CareRegister.fix("杖", "लिङ्ग्रा"), "cane: alone");
        eq("लौरोले हिँड्ने", CareRegister.fix("杖歩行", "लिङ्गले हिँड्ने"), "cane: case ending kept");
        eq("लौरो प्रयोग गरेर हिँडिरहेको छु।", CareRegister.fix("杖を使って歩いています。", "लिङ्ग्रो प्रयोग गरेर हिँडिरहेको छु।"), "cane: made-up word");
        eq("लौरो, चस्मा", CareRegister.fix("杖、眼鏡、入れ歯", "लिङ्गडोरी, चस्मा"), "cane: made-up word 2");
        eq("छडी प्रवेशद्वारमा छ।", CareRegister.fix("杖は玄関にあります。", "छडी प्रवेशद्वारमा छ।"), "cane: another right word stays");
        eq("लिङ्ग धोएर लौरो दिनुहोस्।", CareRegister.fix("陰部を洗ってから、杖を渡してください。", "लिङ्ग धोएर लौरो दिनुहोस्।"), "cane: the body part stays");
        eq("लिङ्ग लेख्नुहोस्।", CareRegister.fix("性別を書いてください。", "लिङ्ग लेख्नुहोस्।"), "cane: gender stays");
        eq("लिङ्गीय", CareRegister.fix("杖が必要です。", "लिङ्गीय"), "cane: a longer word stays");
        eq("लिङ्गमा क्याथेटर हाल्ने भएकाले लौरो छेउमा राख्नुहोस्।", CareRegister.fix("尿道カテーテルを入れるので、杖は横に置いてください。", "लिङ्गमा क्याथेटर हाल्ने भएकाले लौरो छेउमा राख्नुहोस्।"), "cane: medical talk of the body part stays");
        eq("लिङ्गको टुप्पो रातो भएको छ।", CareRegister.fix("亀頭が赤くなっています。", "लिङ्गको टुप्पो रातो भएको छ।"), "cane: medical talk of the body part stays");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
