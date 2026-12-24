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
    // Vietnamese only: 窓を閉めましょうか (shall I) was read as "will you close it", 体を拭きましょうか as "wipe me". What the helper does
    private static final Pattern OFFER = Pattern.compile("(?<=^|[。！!？?、\\s])(?<!(?:自分|自身|一人|ひとり|独り|二人|ふたり|みんな|皆|皆さん|みなさん|皆様|みなさま|全員|家族|本人)で?、|一緒に、|いっしょに、)(?<!(?:私|わたし|わたくし|僕|ぼく|俺)[がは]?、[^。！!？?]{0,20})(?<!(?:こちら|たち|スタッフ|さん)が、)(?=(?:(?!カーテン)[^。！!？?、\\sはがも]){0,16}(?:開け|あけ|閉め|しめ|消し|(?:電気|明かり|テレビ|エアコン|暖房|冷房|ラジオ)をつけ"
            + "|(?:電話|連絡|予約)(?:を)?し|(?:体|身体|からだ|背中|顔|手|足|口|汗)を(?:拭|ふ)き|(?:血圧|熱|体温|脈|体重|血糖値?|酸素)を(?:測|計|量|はか)り|(?:爪|つめ|髪)を切り|(?:髭|ひげ|ヒゲ)を(?:剃|そ)り"
            + "|(?:入れ歯|食器|お皿|コップ|服|下着|シーツ|タオル)を洗い|(?:新聞|本|手紙|説明書)を読み|(?:薬|軟膏|クリーム)を(?:塗|ぬ)り|(?:湿布|絆創膏|テープ)を貼り|写真を撮り|迎えに行き|耳掃除(?:を)?し|背中を流し|(?:髪|髪の毛)を(?:とか|梳か)し"
            + "|(?:ベッド|体|背もたれ|頭)を(?:起こ|上げ|下げ)し?|(?:小さく|細かく)切り|温め|冷まし)ましょう?っ?か(?!、?(?:一緒|いっしょ|みんなで|皆で|二人で|自分で|ご自分で)))"
            // the person does it, or all together: 自分で薬を塗りましょうか
            + "(?![^。！!？?、\\s]{0,16}(?:(?:自分|自身|一人|ひとり|独り|二人|ふたり|[0-9０-９]人|みんな|皆|皆さん|みなさん|全員|家族|本人)で|一緒|いっしょ))(?!私|わたし|みんな|皆)");
    // what the person does, with the helper beside them: 歯を磨きましょうか was read as "brush my teeth", 寝ましょうか as "I go to sleep"
    private static final Pattern TOGETHER = Pattern.compile("(?<=休み|休憩し|寝|眠り|起き|座り|着替え|帰り|(?:顔|手|お顔)を洗い|歯を(?:磨|みが)き|歯磨きし|うがいし|うがいをし|を(?:履き|はき|着|脱ぎ|かぶり|被り))ましょう?っ?か(?:ね)?(?:[？?]|(?=[。！!]|\\s*$))");

    // 早く飲まないと冷めますよ was read as "drink early and it gets cold", 気をつけないと転びますよ as "be careful and you fall"; at the end it means "must"
    private static final Pattern WARNING = Pattern.compile("(?<=早く[^。、はが]{1,10}|気を(?:つ|付)け)(?:ないと|なければ|なきゃ|なくちゃ)、?(?=[^。、！!？?\\sいなだダ駄ね・…])");

    // 田中さんのお風呂の介助をお願いします (SourceWords wrote it so), 田中さんの食事をお願いします: said to the helper; read as "Tanaka-san, please"
    private static final Pattern BATHE = Pattern.compile("(?<=さん|くん|君|様|さま)のお風呂の介助をお願い(?:します|いたします|致します)");
    private static final Pattern FEED = Pattern.compile("(?<=さん|くん|君|様|さま)の(?:お?食事|ご飯|(?:朝|昼|夕|晩)(?:ご飯|食))をお願い(?=し|いた|致)");

    // 上着を脱いでもかまいません, 薬をやめても大丈夫です: read as "no need to take it off", "no need to stop"; with いいですよ right
    private static final Pattern MAY_TAKE_OFF = Pattern.compile("(?<=(?:外し|はずし|脱い|ぬい|取っ|やめ|止め|中止し|仕事を休ん)[てで]も)(?<![歳年]を取っても)(?:(?:かまいません|構いません|かまわないです|構わないです|大丈夫です)よ?(?=ね?(?:[。！!]|$))"
            + "|(?:かまわない|構わない|大丈夫だ?)(?=よね?(?:[。！!]|$)))");
    private static final Pattern STOP_IT = Pattern.compile("(?<=薬|リハビリ)をやめても(?=いい)");
    // 帰ってもいいです: you may go home; without よ read as "I may" (10 of 20). 休んでもいい, お風呂に入ってもいい alone came out broken
    private static final Pattern YOU_MAY = Pattern.compile("(?<=(?:て|[んい]で)も)(?<!くても|とっても)いいです(?=[。！!]|$)"), SELF = Pattern.compile("私|僕|俺|わたし|ぼく|自分");
    private static final Pattern REST = Pattern.compile("((?:^|(?<=[。、！!？?\\s]|少し|ちょっと))休んでも|(?:^|(?<=[。！!？?\\s]))お風呂に入っても)いい(?:です)?(?=よ|ね|[。！!]|$)");
    // 10分くらい遅れても大丈夫です: read as "ten minutes less"
    private static final Pattern LATE = Pattern.compile("((?:^|(?<=[。、！!？?\\s]|明日は|今日は|くらい|ぐらい|ほど|[分間]))(?:(?:少し|ちょっと)(?:くらい|ぐらい)?)?遅れて)も(?=いい|大丈夫|かまいません|構いません|かまわない)");

    /** Vietnamese only (Nepali reads these right): the one who acts in an offer, "let us", warnings with ないと, whom to help, what one may do. */
    static String forVietnamese(String ja) {
        String t = ja.contains("ましょ") ? OFFER.matcher(TOGETHER.matcher(ja).replaceAll(m -> m.group().endsWith("？") || m.group().endsWith("?") ? "ましょう。" : "ましょう")).replaceAll("私が") : ja;
        if (t.contains("ても") || t.contains("でも")) {
            t = MAY_TAKE_OFF.matcher(t).replaceAll(m -> m.group().endsWith("い") || m.group().endsWith("大丈夫") || m.group().endsWith("だ") ? "いい" : "いいですよ");
            t = REST.matcher(LATE.matcher(STOP_IT.matcher(t).replaceAll("を中止しても")).replaceAll("$1来ても")).replaceAll("$1かまいません");
            if (!SELF.matcher(t).find()) t = YOU_MAY.matcher(t).replaceAll("いいですよ");
        }
        if (t.contains("お願い")) t = FEED.matcher(BATHE.matcher(t).replaceAll("をお風呂に入れてください")).replaceAll("の食事介助をお願い");
        return t.contains("早く") || t.contains("気を") ? WARNING.matcher(t).replaceAll("なかったら") : t;
    }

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
