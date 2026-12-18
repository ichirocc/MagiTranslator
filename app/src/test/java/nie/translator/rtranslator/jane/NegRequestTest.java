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
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
