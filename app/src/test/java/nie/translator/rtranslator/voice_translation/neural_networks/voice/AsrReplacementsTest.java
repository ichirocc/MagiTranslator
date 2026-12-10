package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/** magi.242 (plain Java, run by the release workflow): the user's replacement list for recognised Japanese */
public class AsrReplacementsTest {
    static int failures = 0;
    static void is(String what, Object want, Object got) {
        boolean ok = want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : " (want " + want + ", got " + got + ")"));
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        List<String[]> p = AsrReplacements.parse("かみいな→上伊那、ゆまにちゅーど->ユマニチュード\n異常=移乗, 上伊那ぐん→上伊那郡；あ→い、壊れた行、同じ→同じ");
        is("pairs read (one character and broken entries left out)", 4, p.size());
        is("plain replacement", "上伊那の施設です", AsrReplacements.apply("かみいなの施設です", p));
        is("katakana term", "ユマニチュードで介助", AsrReplacements.apply("ゆまにちゅーどで介助", p));
        is("longest first", "上伊那郡から", AsrReplacements.apply("上伊那ぐんから", p));
        is("several in one text", "異常なし → 移乗します".replace("異常なし → ", ""), AsrReplacements.apply("異常します", p));
        is("a replaced part is not replaced again", "上伊那", AsrReplacements.apply("かみいな", AsrReplacements.parse("かみいな→上伊那、上伊→X")));
        is("empty setting: unchanged", "テスト", AsrReplacements.apply("テスト", AsrReplacements.parse("")));
        is("null text", true, AsrReplacements.apply(null, p) == null);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
