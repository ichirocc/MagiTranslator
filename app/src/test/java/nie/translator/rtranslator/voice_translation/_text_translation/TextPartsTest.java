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
        for (String m : new String[]{"・", "□ ", "※", "①", "1. ", "(2) ", "３）", "□①", "→"}) {
            p = TextParts.lines(m + "手を洗ってください").get(0);
            eq(sent(p) + p.translation(List.of("", "x")), "[null, 手を洗ってください]" + m.trim() + " x", "the mark of an item " + m);
        }
        eq(sent(TextParts.lines("・窓を閉める", s -> false).get(0)) + sent(TextParts.lines("① 窓を閉める", s -> false).get(0)), "[・窓を閉める][null, 窓を閉める]", "a sentence of no phrase book keeps ・, not ①");
        eq(sent(TextParts.lines("①の薬").get(0)), "[①の薬]", "a number that is a word");
        StringBuilder words = new StringBuilder();
        for (TextParts.Part w : TextParts.lines("1.5倍\n2)と3)の薬\n①②の部屋\n15分後\n7. 30 入浴\n○さん\n-2度")) words.append(sent(w));
        eq(words.toString(), "[1.5倍][2)と3)の薬][①②の部屋][15分後][7. 30 入浴][○さん][-2度]", "numbers and signs that are words");
        eq(sent(TextParts.lines("①もう一度").get(0)) + show(TextParts.lines("・ 128/76")), "[null, もう一度]=・ 128/76=", "words that begin like a particle, no words after the mark");
        eq(show(TextParts.lines("申し送り\n\n03-1234\n入浴は中止です。明日です。")), "<申し送り>/=03-1234=/<入浴は中止です。明日です。>", "a photo goes by line");
        if (failed > 0) throw new AssertionError(failed + " failed");
    }
}
