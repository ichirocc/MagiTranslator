package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日本語 -> ネパール語・ベトナム語: くだけた頼み方を、同じ意味の「〜てもらえますか」「〜てください」「〜を渡して」に直す。
 * {@link JaNumberPhrases#apply} の中で使う（モデルが読む文だけ。画面に出る原文は変えない）。
 * いまの本番の翻訳モデルで測った結果（自作の文、2026-12-23）:
 * - 「〜てもらっていい？」は「（私が）〜してもいい？」になる（ネパール語 12 文で正解 4 文）。「〜てもらえますか」なら 11 文
 * - 「〜てほしいんだけど」は「〜してくださいと言いたいです」になる
 * - 「タオルを取ってください」は「タオルをどけてください」になる。「渡してください」なら正しい
 */
final class JaRequests {
    private JaRequests() {}

    private static final String MAY_I = "もらって(?:も)?(?:いい|良い|よい|よろしい|構わない|かまわない)", STOP = "(?=[。！!？?、\\s…]|$)";
    private static final Pattern MAY = Pattern.compile("(?<=[てで])" + MAY_I + "(?:(?:(?:です|でしょう)?か(?:ね|な|なあ|なぁ)?|かしら)?(?=[？?])|(?:(?:です|でしょう)か(?:ね|な)?|か(?:な|なあ|なぁ)|かしら)" + STOP + ")");
    // 熱が下がってほしいんだけど is a wish, not something the listener can do
    private static final Pattern WANT = Pattern.compile("(?<!が[^、。]{0,20})(?<!(?:治っ|直っ|なっ|降っ|止ま|止まっ|減っ|増え|終わっ|下がっ|上がっ|効い|晴れ|続い|届い|見つかっ|決まっ|始まっ|乾い|冷め)て|[止や]んで)(?<=[てで])"
            + "(?:ほしい|欲しい)(?:ん|の)(?:だ|です)(?:けど|けれど|けれども|が)(?:さ|ね)?" + STOP);
    /** things one hands over; not what is worn or lies on somebody (帽子, マスク, 入れ歯, 眼鏡, 布団: 取って there means take off), nor 電話を取る, メモを取る, 水を取る */
    private static final Pattern HAND = Pattern.compile("(?<=タオル|おしぼり|ティッシュ|ちり紙|ふきん|布巾|お茶|コーヒー|コップ|湯のみ|湯呑み|箸|スプーン|フォーク|お皿|茶碗|お椀|リモコン|杖|塩|砂糖|醤油|しょうゆ|ソース|ドレッシング|はさみ|ハサミ|ペン|鉛筆|消しゴム"
            + "|新聞|雑誌|書類|携帯|スマホ|かばん|カバン|鞄|バッグ|傘|鍵|カギ|財布|体温計|血圧計|洗面器|バケツ|歯ブラシ|石けん|石鹸|シャンプー|ブラシ|爪切り|懐中電灯|充電器|それ|あれ)を?取って"
            + "(?=(?:ください|下さい|くれ|もら|いただ|頂|ちょうだい|頂戴|ほしい|欲しい|[ねよ]?" + STOP + "))");
    // 先生に診てもらっていいですか: the doctor does it, so nothing is asked of the listener; 田中さんに伝えてもらっていい: the listener does
    private static final Pattern OTHER = Pattern.compile("(?:先生|医師|医者|息子|娘|家族|父|母|妻|夫|主人|旦那|兄|弟|姉|妹|孫|子ども|子供|(?:この|その|あの|うちの|男の|女の)子|友達|友人|知人|ヘルパー|看護師|介護士|職員|店員|駅員|社員|スタッフ|ボランティア|ケアマネ|リーダー|業者|担当者?|新人|上司|部下|同僚|警察"
            + "|彼|彼女|彼ら|あいつ|みんな|皆|全員|本人|誰か|だれか|人|(?:人|子|子ども|子供|さん|生徒|学生)(?:たち|達)|さん|くん|君|ちゃん|様|さま)(?:に|から|が)"
            + "(?!.*(?:伝え|言っ|電話し|連絡し|知らせ|渡し|届け|返し|見せ|頼ん)[てで](?:もら|ほし|欲し))");
    // 来てほしいんだけど、無理かな: the speaker is not sure, so it stays as it is
    private static final Pattern UNSURE = Pattern.compile("^[^。！!？?]*(?:無理|むり|だめ|ダメ|駄目|難し|むずかし|厳し)");
    private static final Pattern CLAUSE = Pattern.compile("(?<=[。！!？?、\\s])");

    /** The text for the model; the text itself when nothing is asked this way. */
    static String rewrite(String ja) {
        if (!ja.contains("もらって") && !ja.contains("しい") && !ja.contains("取って")) return ja;
        StringBuilder out = new StringBuilder(ja.length() + 8);
        int end = 0;
        for (String part : CLAUSE.split(ja)) {
            end += part.length();
            String t = HAND.matcher(part).replaceAll("を渡して");
            if (OTHER.matcher(t).find()) { out.append(t); continue; }
            Matcher may = MAY.matcher(t);   // 〜てもらってもよろしいでしょうか keeps its politeness
            if (may.find()) t = may.replaceAll(may.group().matches(".*(?:よろしい|でしょう).*") ? "いただけますか" : "もらえますか");
            out.append(UNSURE.matcher(ja.substring(end)).find() ? t : WANT.matcher(t).replaceAll("ください"));
        }
        return out.toString();
    }
}
