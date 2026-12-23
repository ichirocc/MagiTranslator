package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: the same cases as MPtranslation's core-rs/src/neg_request.rs tests. */
public class NegRequestTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }
    static void eq(String got, String want, String what) { yes(want == null ? got == null : want.equals(got), what + " -> " + got); }

    public static void main(String[] args) {
        for (String s : new String[]{"この薬は今は飲ませないでください。", "気にしないでね。", "1ケアごとに手袋を替えて、そのまま他の人に触れないで。",
                "ここで走ってはいけません。", "触っちゃだめだよ。", "勝手に出さないで下さい"})
            yes(NegRequest.jaAsksNotTo(s), "asks not to: " + s);
        for (String s : new String[]{"色々やらなくちゃいけないですね。", "書かなくてはいけません。", "声をかけずに座ります。", "薬を飲みませんでした。",
                "食べないでいると体に悪いです。"})
            yes(!NegRequest.jaAsksNotTo(s), "no request: " + s);
        for (String s : new String[]{"यो औषधि अहिले नखुवाउनुहोस्।", "आफ्नो बिरामी कार्ड नबिर्सनुहोस्।", "अघि सिनियरले भन्नुभएको कुरामा धेरै चिन्ता नलेऊ है।",
                "सङ्कोच नमान है।", "कतै पनि काट्न बाँकी ठाउँ छोड्नु हुँदैन।", "कृपया सेवाग्राहीको जानकारी बाहिर नचर्चा गर्नुहोला।"})
            yes(NegRequest.neAsksNotTo(s), "ne asks not to: " + s);
        for (String s : new String[]{"यो औषधि अहिले खुवाउनुहोस्।", "उहाँले खाना खानुभएन, औषधि खुवाउनुहोस्।", "नमस्ते, बस्नुहोस्।", "कोठा नयाँ गर्नुहोस्।",
                "नर्स गर्नुहोस्।"})
            yes(!NegRequest.neAsksNotTo(s), "ne no request: " + s);
        yes(NegRequest.lost("薬を飲ませないでください。", "औषधि खुवाउनुहोस्।"), "lost");
        yes(NegRequest.lost("食事中は話しかけないでください。", "खाना नखाएको बेला कुरा गर्नुहोस्।"), "lost, another negation");
        yes(!NegRequest.lost("薬を飲ませないでください。", "औषधि नखुवाउनुहोस्।"), "kept");
        yes(!NegRequest.lost("薬を飲ませてください。", "औषधि खुवाउनुहोस्।"), "no request");
        eq(NegRequest.repair("謝らないでください。", "अह, होइन, त्यस्तो कुरा, माफी माग्नुहोला न।"), "अह, होइन, त्यस्तो कुरा, माफी नमाग्नुहोस्।", "repair नुहोला न");
        eq(NegRequest.repair("絶対触らないでね。", "बटनलाई कदापि छुन न।"), "बटनलाई कदापि नछुनुहोस्।", "repair न न");
        eq(NegRequest.repair("無理にあげないでください", "जबरजस्ती दिनुहोला न"), "जबरजस्ती नदिनुहोस्", "repair, no danda");
        eq(NegRequest.repair("触らないでね。", "नछुनुहोस् है।"), null, "kept: no repair");
        eq(NegRequest.repair("食べてね。", "खानुहोस् न।"), null, "no request: no repair");
        eq(NegRequest.repair("触らないでね。", "छुनुहोस्।"), null, "no particle: no repair");
        // two negations ("you must open it"), "you need not", and a request nobody says: the plain negative request
        String[][] plain = {
            {"窓を開けてはいけません。", "झ्याल नखोल्नु हुँदैन।", "झ्याल नखोल्नुहोस्।"},
            {"窓を閉めないでください。", "झ्याल नबन्द गर्नु नहुन्छ।", "झ्याल बन्द नगर्नुहोस्।"},
            {"ドアを閉めないでね。", "ढोका नबन्द गर्नुहुन्न है।", "ढोका बन्द नगर्नुहोस् है।"},
            {"今日は起こさないでください。", "आज नउठाउनु हुँदैन।", "आज नउठाउनुहोस्।"},
            {"ここで食べないでください。", "यहाँ खानु नपर्छ।", "यहाँ नखानुहोस्।"},
            {"起き上がらないでください", "उठ्नु नगर्नुहोस्", "नउठ्नुहोस्"},
            {"薬を飲んだら運転しないでください。", "औषधि खाएपछि गाडी चलाउनु कृपया नगर्नुहोस्।", "औषधि खाएपछि गाडी नचलाउनुहोस्।"},
            {"ここで食べないでください。あちらで食べてください。", "यहाँ खानु नपर्छ। उता खानुहोस्।", "यहाँ नखानुहोस्। उता खानुहोस्।"},
            {"2回分を一度に飲まないでください。", "2 पटकको एकैपटक निल्नु नगर्नु", "2 पटकको एकैपटक ननिल्नुहोस्"},
            // the negation on the noun, or on both words; नहुन्छ is written हुँदैन
            {"寒くてもドアを閉めないでください。", "चिसो भए पनि ढोका नबन्द गर्नुहोस्।", "चिसो भए पनि ढोका बन्द नगर्नुहोस्।"},
            {"薬をやめないでください。", "औषधि नबन्द नगर्नुहोस्।", "औषधि बन्द नगर्नुहोस्।"},
            {"ドアを閉めないようにしてください。", "ढोका नबन्द गर्नु नगर्नुहोस्।", "ढोका बन्द नगर्नुहोस्।"},
            {"急に起き上がらないようにしてください。", "अचानक नउठ्नु नगर्नुहोस्।", "अचानक नउठ्नुहोस्।"},
            {"水を飲まないようにお願いします。", "पानी खानु नपर्छ।", "पानी नखानुहोस्।"},
            {"右手を使わないようにしてください。", "दाहिने हात प्रयोग नगर्नुहोस्।", null},
            {"転ばないように気をつけてください。", "नलड्ने गरी हिँड्नु नपर्छ।", null},
            {"お腹がすかないようにしてください。", "भोक नलाग्ने बनाउनुहोस्।", null},
            {"テレビを消さないでください。", "टिभी निभाउनु नहुन्छ।", "टिभी निभाउनु हुँदैन।"},
            {"ドアを閉めてください。", "ढोका नबन्द गर्नुहोस्।", null},
            // one negation is right, and निकाल्नु, नष्ट have none in front
            {"管を外してはいけません。", "पाइप निकाल्नु हुँदैन।", null},
            {"機械を壊してはいけません。", "मेसिन नष्ट गर्नु हुँदैन।", null},
            {"ドアを閉めてはいけません。", "ढोका बन्द गर्नु हुँदैन।", null},
            {"心配しないでください。", "चिन्ता नगर्नुहोस्।", null},
            // not a request, or about another sentence
            {"薬を飲まないではいけません。", "औषधि नखानु हुँदैन।", null},
            {"今日は飲まなくてもいいです。", "आज खानु नपर्छ।", null},
            {"心配しないでください。今日は飲まなくてもいいです。", "चिन्ता नगर्नुहोस्। आज खानु नपर्छ।", null},
            {"触らないでと言われたので、触りませんでした。", "नछुनु हुँदैन।", null},
        };
        for (String[] p : plain) eq(NegRequest.repair(p[0], p[1]), p[2], p[0] + " " + p[1]);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
