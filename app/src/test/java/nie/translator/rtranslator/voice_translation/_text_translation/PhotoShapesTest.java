package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/** Readings whose shape gives them away: times without their colon, values no body has, half-width katakana. */
public class PhotoShapesTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** each place as before>after, or before? when it is only to be looked at */
    private static String shown(String text) {
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Candidate c : PhotoShapes.find(text, new ArrayList<>())) {
            if (!text.startsWith(c.before, c.start)) return "wrong place " + c.start;
            b.append(b.length() > 0 ? " " : "").append(c.onlyDoubtful() ? c.before + "?" : c.before + ">" + c.after);
        }
        return b.toString();
    }

    public static void main(String[] args) {
        eq(shown("12/3\n06 45\t起床\n13|15\t入浴\n9.30\t散歩"), "06 45>06:45 13|15>13:15 9.30>09:30", "a time in boxes, its colon lost or read as the rule");
        eq(shown("記録者\t004417\n12:00\t昼食\n0645\t起床"), "0645?", "four digits alone are a time only to be looked at when the page has times");
        eq(shown("番号 1319\n0645"), "", "four digits on a page without times are left alone");
        eq(shown("0645\t起床\n0930\t健康\n0800\t申し送り"), "0645? 0930? 0800?", "several cells of four digits make a page of times");
        eq(shown("12/4\t0 13 | 15 ロ\t入浴\nC) 08 ・ 00 ロ"), "13 | 15>13:15 08 ・ 00>08:00", "a time beside an icon read as one character");
        eq(shown("13|15 に入浴した"), "", "a time inside a sentence is not a cell");
        eq(shown("25:10\n36.5\n12.5"), "", "no hour 25, no minutes of one digit");
        eq(shown("体温\t36.5\t℃\n体温 B6.6\n体温 88.80"), "B6.6? 88.80?", "a temperature no body has");
        eq(shown("血圧(高/低)\t128/76\tmmHg\n124779 mmHg\n128/7 mmHg\n血圧 76/128"), "124779? 128/7? 76/128?", "blood pressure: upper over lower, both possible");
        eq(shown("SpO2\t97\t%\nSpO2 9336\nSp02 93"), "9336?", "oxygen saturation up to 100");
        eq(shown("脈拍 72 回/分\n脈拍 720 回/分"), "720?", "a pulse no body has");
        eq(shown("保湿クリームを塗り、ｶﾞｰｾﾞで保護する。\nﾈﾊﾟｰﾙ"), "ｶﾞｰｾﾞ>ガーゼ ﾈﾊﾟｰﾙ>ネパール", "half-width katakana as full-width");
        List<PhotoFix.Candidate> nano = new ArrayList<>();
        nano.add(new PhotoFix.Candidate(0, "13|15", "13:15", "13|15", "13:15", true, 0));
        eq(PhotoShapes.find("13|15\t入浴", nano).size(), 0, "a place Gemini Nano already offers is not offered twice");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 10; i++) many.append("ｶﾞｰｾﾞ\n");
        eq(PhotoShapes.find(many.toString(), new ArrayList<>()).size(), PhotoShapes.MAX, "at most " + PhotoShapes.MAX + " places");
        System.out.println(failed == 0 ? "all ok" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
