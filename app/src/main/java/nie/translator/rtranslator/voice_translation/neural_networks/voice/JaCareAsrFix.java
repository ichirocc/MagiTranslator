package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Pattern;

/**
 * Care words Whisper hears as everyday homophones, fixed where the context leaves one reading.
 * Device (magi.29, 2026-12-02): 「ベッドに移乗して」 came out as 「ベッドに異常して」 and 「車椅子からベッドに上をしてください」,
 * and was translated as "in an abnormal state". 移乗 (いじょう, moving a person between bed / wheelchair / toilet) is
 * the most frequent care verb and sounds like 異常 / 以上 / 移譲. A rewrite needs a place before it (ベッドに, 車椅子から)
 * or 介助 after it, a person before it (さんの) or を+する after it; 「以上です」「異常はありません」 are left alone.
 * Also 目薬 heard as 目にすり. Plain Java, stateless.
 */
public final class JaCareAsrFix {
    private JaCareAsrFix() {}

    private static final String PLACE = "(ベッド|べッド|ベット|車椅子|車いす|くるまいす|車イス|クルマイス|くるま椅子|ポータブルトイレ|トイレ|便座|ストレッチャー|ソファ|椅子|いす|浴槽|シャワーチェア)";
    private static final String HOMOPHONE = "(異常|以上|移譲|委譲|異状|医常)";

    private static final Pattern[] FROM = {
            // ベッドに異常して / 車椅子へ以上する / ベッドから異常させ / トイレへの異常
            Pattern.compile(PLACE + "(に|へ|から|への|からの)" + HOMOPHONE + "(?=を|し|す|さ|介助|動作|時|、|。|$)"),
            // ベッドに上をして(ください): 移乗を heard as 上を
            Pattern.compile(PLACE + "(に|へ)上を(?=し|す|さ|手伝|お願い)"),
            // 異常介助 / 以上の介助 (care staff talk: transfer assistance)
            Pattern.compile(HOMOPHONE + "(の)?(?=介助|動作|支援|練習|方法|の仕方)"),
            // フルタさんの異常をしてください (device magi.50): someone's 移乗 to do or ask for
            Pattern.compile("(さん|様|さま|くん|君|ちゃん)の" + HOMOPHONE + "を(?=し|す|さ|お願い|手伝)"),
            // 異常をしてください: 異常 is not done (以上をして "do the above" is left alone)
            Pattern.compile("(異常|異状|医常)を(?=して|します|しま|する|させ)"),
            // 目にすりをしてください (device magi.50): 目薬 (めぐすり) heard as 目にすり
            Pattern.compile("目にすり(?=を|し|お願い|、|。|$)"),
    };
    private static final String[] TO = {"$1$2移乗", "$1$2移乗を", "移乗$2", "$1の移乗を", "移乗を", "目薬"};

    public static String fix(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        String out = ja;
        for (int i = 0; i < FROM.length; i++) out = FROM[i].matcher(out).replaceAll(TO[i]);   // an unmatched group is empty
        return out;
    }
}
