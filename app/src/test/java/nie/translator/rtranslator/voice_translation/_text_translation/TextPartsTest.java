package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.List;

/** The parts a typed or photographed text is translated in. */
public class TextPartsTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static String show(List<TextParts.Part> parts) {
        StringBuilder b = new StringBuilder();
        for (TextParts.Part p : parts) b.append(p.lead.replace("\n", "/")).append(p.copy ? "=" : "<").append(p.text).append(p.copy ? "=" : ">");
        return b.toString();
    }

    private static String sent(TextParts.Part p) {
        List<String> out = new java.util.ArrayList<>();
        for (TextParts.Ask a : p.asks) out.add(a.send);
        return out.toString();
    }

    public static void main(String[] args) {
        eq(show(TextParts.nepali("नमस्ते, म सीता हुँ। ज्वरो छैन।उहाँ आउनुभयो? डा. राम भोलि २.३० बजे आउनुहुन्छ. रु. ५०० छ")),
                "<नमस्ते, म सीता हुँ।><ज्वरो छैन।><उहाँ आउनुभयो?><डा. राम भोलि २.३० बजे आउनुहुन्छ.><रु. ५०० छ>", "sentences");
        eq(show(TextParts.nepali("१. औषधि खुवाउनुहोस्।")), "<१. औषधि खुवाउनुहोस्।>", "a number of a list");
        eq(show(TextParts.nepali("उहाँले \"म आउँछु। भोलि।\" भन्नुभयो। ठीक छ।")), "<उहाँले \"म आउँछु। भोलि।\" भन्नुभयो।><ठीक छ।>", "quoted speech");
        eq(show(TextParts.nepali("\nबिहान\r\nरक्तचाप: 140/90। ज्वरो छैन।\n---\n\n\n\nधन्यवाद।")),
                "<बिहान>/<रक्तचाप: 140/90।><ज्वरो छैन।>/=---=//<धन्यवाद।>", "lines are kept, a rule is copied");
        eq(show(TextParts.nepali("के भयो?! ठीक छ")), "<के भयो?!><ठीक छ>", "?! stay together");
        eq(TextParts.several(TextParts.nepali("ज्वरो छैन। 140/90।")), false, "one sentence and a number");
        eq(TextParts.several(TextParts.nepali("ज्वरो छैन। ठीक छ।")), true, "two sentences");
        eq(show(TextParts.nepali(null)) + show(TextParts.nepali(" \n ")), "", "nothing");
        eq(show(TextParts.lines("記録\n17:0口 入浴\n17:0口~18:00 夕食\n10:0口 128/76\n10:00 入浴")),
                "<記録>/=17:0口= <入浴>/=17:0口~18:00= <夕食>/=10:0口= =128/76=/<10:00 入浴>", "a misread time is copied, the words after it on the line are translated");
        eq(show(TextParts.lines("10:圓 入浴\n08：圓\n10:圓形\n004417 ﾐﾎﾝ ﾋﾉｷｵ\n004417 ﾐﾎﾝ ﾋﾟﾉｷｵ\n004417 ﾐﾎﾝ ﾋﾟﾉｷｵ\n004418 入浴\n2圓ml")),
                "<10:00 入浴>/=08：00=/<10:圓形>/=004417 ﾐﾎﾝ ﾋﾟﾉｷｵ=/=004417 ﾐﾎﾝ ﾋﾟﾉｷｵ=/=004417 ﾐﾎﾝ ﾋﾟﾉｷｵ=/<004418 入浴>/=2圓ml=", "minutes that can only be 00, one name for one number");
        TextParts.Part p = TextParts.lines("甲なし→【甲A】に変更").get(0);
        eq(sent(p), "[甲なし, null, 【甲A】に変更]", "cut at the arrow");
        eq(p.translation(List.of("ka छैन", "", "[ka A] मा ")), "ka छैन → 【ka A】 मा", "arrow and brackets come back");
        p = TextParts.lines("「入浴」").get(0);
        eq(sent(p) + p.translation(List.of("नुहाउने")), "[入浴]「नुहाउने」", "marks around the whole line");
        eq(sent(TextParts.lines("体温36→37に").get(0)) + sent(TextParts.lines("麦茶2圓mlとプリン").get(0)), "[体温36→37に][麦茶（量は不明）とプリン]", "numbers beside an arrow, an amount not read");
        eq(TextParts.nepali("ठीक छ।").get(0).translation(List.of(" x ")), " x ", "a Nepali sentence as the model gave it");
        eq(show(TextParts.lines("申し送り\n\n03-1234\n入浴は中止です。明日です。")), "<申し送り>/=03-1234=/<入浴は中止です。明日です。>", "a photo goes by line");
        if (failed > 0) throw new AssertionError(failed + " failed");
    }
}
