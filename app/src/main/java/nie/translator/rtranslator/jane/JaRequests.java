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
    private static final Pattern MAY = Patterns.of("(?<=[てで])" + MAY_I + "(?:(?:(?:です|でしょう)?か(?:ね|な|なあ|なぁ)?|かしら)?(?=[？?])|(?:(?:です|でしょう)か(?:ね|な)?|か(?:な|なあ|なぁ)|かしら)" + STOP + ")");
    // 熱が下がってほしいんだけど is a wish, not something the listener can do
    private static final Pattern WANT = Patterns.of("(?<!が[^、。]{0,20})(?<!(?:治っ|直っ|なっ|降っ|止ま|止まっ|減っ|増え|終わっ|下がっ|上がっ|効い|晴れ|続い|届い|見つかっ|決まっ|始まっ|乾い|冷め)て|[止や]んで)(?<=[てで])"
            + "(?:ほしい|欲しい)(?:ん|の)(?:だ|です)(?:けど|けれど|けれども|が)(?:さ|ね)?" + STOP);
    /** things one hands over; not what is worn or lies on somebody (帽子, マスク, 入れ歯, 眼鏡, 布団: 取って there means take off), nor 電話を取る, メモを取る, 水を取る */
    private static final Pattern HAND = Patterns.of("(?<=タオル|おしぼり|ティッシュ|ちり紙|ふきん|布巾|お茶|コーヒー|コップ|湯のみ|湯呑み|箸|スプーン|フォーク|お皿|茶碗|お椀|リモコン|杖|塩|砂糖|醤油|しょうゆ|ソース|ドレッシング|はさみ|ハサミ|ペン|鉛筆|消しゴム"
            + "|新聞|雑誌|書類|携帯|スマホ|かばん|カバン|鞄|バッグ|傘|鍵|カギ|財布|体温計|血圧計|洗面器|バケツ|歯ブラシ|石けん|石鹸|シャンプー|ブラシ|爪切り|懐中電灯|充電器"
            + "|くし|櫛|ドライヤー|ひげそり|ひげ剃り|髭剃り|かみそり|カミソリ|剃刀|シェーバー|軟膏|目薬|綿棒|尿器|尿瓶|薬箱|体重計|聴診器|ストロー|お盆|トレー|急須|ポット|水筒|ファイル|メモ帳|ハンガー|スリッパ|電池|(?:ゴミ|ごみ|ビニール|ポリ)袋|トイレットペーパー|ぞうきん|雑巾|ほうき|モップ"
            + "|それ|あれ)を?取って"
            + "(?=(?:ください|下さい|くれ|もら|いただ|頂|ちょうだい|頂戴|ほしい|欲しい|[ねよ]?" + STOP + "))");
    // 先生に診てもらっていいですか: the doctor does it, so nothing is asked of the listener; 田中さんに伝えてもらっていい: the listener does
    private static final Pattern OTHER = Patterns.of("(?:先生|医師|医者|息子|娘|家族|父|母|妻|夫|主人|旦那|兄|弟|姉|妹|孫|子ども|子供|(?:この|その|あの|うちの|男の|女の)子|友達|友人|知人|ヘルパー|看護師|介護士|職員|店員|駅員|社員|スタッフ|ボランティア|ケアマネ|リーダー|業者|担当者?|新人|上司|部下|同僚|警察"
            + "|彼|彼女|彼ら|あいつ|みんな|皆|全員|本人|誰か|だれか|人|(?:人|子|子ども|子供|さん|生徒|学生)(?:たち|達)|さん|くん|君|ちゃん|様|さま)(?:に|から|が)"
            + "(?!.*(?:伝え|言っ|電話し|連絡し|知らせ|渡し|届け|返し|見せ|頼ん)[てで](?:もら|ほし|欲し))");
    // 来てほしいんだけど、無理かな: the speaker is not sure, so it stays as it is
    private static final Pattern UNSURE = Patterns.of("^[^。！!？?]*(?:無理|むり|だめ|ダメ|駄目|難し|むずかし|厳し)");
    private static final Pattern CLAUSE = Patterns.of("(?<=[。！!？?、\\s])");
    // Vietnamese only: 窓を閉めましょうか (shall I) was read as "will you close it", 体を拭きましょうか as "wipe me". What the helper does
    private static final Pattern OFFER = Patterns.of("(?<=^|[。！!？?、\\s])(?<!(?:自分|自身|一人|ひとり|独り|二人|ふたり|みんな|皆|皆さん|みなさん|皆様|みなさま|全員|家族|本人)で?、|一緒に、|いっしょに、)(?<!(?:私|わたし|わたくし|僕|ぼく|俺)[がは]?、[^。！!？?]{0,20})(?<!(?:こちら|たち|スタッフ|さん)が、)(?=[^。！!？?、\\sはがも]{0,16}(?:開け|あけ|閉め|しめ|消し|(?:電気|明かり|テレビ|エアコン|暖房|冷房|ラジオ)をつけ|(?:シーツ|枕カバー|布団カバー|お?むつ|オムツ|包帯|湿布)を(?:替え|換え|交換し)|(?:食器|お?皿|お?膳|お盆)を(?:下げ|片付け|片づけ)|音を(?:小さくしてあげ|大きくしてあげ)|髪(?:の毛)?を(?:乾かし|洗い)|(?:背中|頭|体|身体|からだ|足|お尻|おしり|陰部)を洗い"
            + "|(?:電話|連絡|予約)(?:を)?し|(?:体|身体|からだ|背中|顔|手|足|口|汗)を(?:拭|ふ)き|(?:血圧|熱|体温|脈|体重|血糖値?|酸素)を(?:測|計|量|はか)り|(?:爪|つめ|髪)を切り|(?:髭|ひげ|ヒゲ)を(?:剃|そ)り"
            + "|(?:入れ歯|食器|お皿|コップ|服|下着|シーツ|タオル)を洗い|(?:新聞|本|手紙|説明書)を読み|(?:薬|軟膏|クリーム)を(?:塗|ぬ)り|(?:湿布|絆創膏|テープ)を貼り|写真を撮り|迎えに行き|耳掃除(?:を)?し|背中を流し|(?:髪|髪の毛)を(?:とか|梳か)し"
            + "|(?:ベッド|体|背もたれ|頭)を(?:起こ|上げ|下げ)し?|(?:小さく|細かく)切り|温め|冷まし)ましょう?っ?か(?!、?(?:一緒|いっしょ|みんなで|皆で|二人で|自分で|ご自分で)))"
            // the person does it, or all together: 自分で薬を塗りましょうか
            + "(?![^。！!？?、\\s]{0,16}(?:(?:自分|自身|一人|ひとり|独り|二人|ふたり|[0-9０-９]人|みんな|皆|皆さん|みなさん|全員|家族|本人)で|一緒|いっしょ))(?!私|わたし|みんな|皆)");
    // what the person does, with the helper beside them: 歯を磨きましょうか was read as "brush my teeth", 寝ましょうか as "I go to sleep"
    private static final Pattern TOGETHER = Patterns.of("(?<=休み|休憩し|寝|眠り|起き|座り|着替え|帰り|(?:顔|手|お顔)を洗い|歯を(?:磨|みが)き|歯磨きし|うがいし|うがいをし|を(?:履き|はき|着|脱ぎ|かぶり|被り))ましょう?っ?か(?:ね)?(?:[？?]|(?=[。！!]|\\s*$))");

    // 早く飲まないと冷めますよ was read as "drink early and it gets cold", 気をつけないと転びますよ as "be careful and you fall"; at the end it means "must"
    private static final Pattern WARNING = Patterns.of("(?<=早く[^。、はが]{1,10}|気を(?:つ|付)け)(?:ないと|なければ|なきゃ|なくちゃ)、?(?=[^。、！!？?\\sいなだダ駄ね・…])");

    // 田中さんのお風呂の介助をお願いします (SourceWords wrote it so), 田中さんの食事をお願いします: said to the helper; read as "Tanaka-san, please"
    private static final Pattern BATHE = Patterns.of("(?<=さん|くん|君|様|さま)のお風呂の介助をお願い(?:します|いたします|致します)");
    private static final Pattern FEED = Patterns.of("(?<=さん|くん|君|様|さま)の(?:お?食事|ご飯|(?:朝|昼|夕|晩)(?:ご飯|食))をお願い(?=し|いた|致)");

    // 上着を脱いでもかまいません, 薬をやめても大丈夫です: read as "no need to take it off", "no need to stop"; with いいですよ right
    private static final Pattern MAY_TAKE_OFF = Patterns.of("(?<=(?:外し|はずし|脱い|ぬい|取っ|やめ|止め|中止し|仕事を休ん)[てで]も)(?<![歳年]を取っても)(?:(?:かまいません|構いません|かまわないです|構わないです|大丈夫です)よ?(?=ね?(?:[。！!]|$))"
            + "|(?:かまわない|構わない|大丈夫だ?)(?=よね?(?:[。！!]|$)))");
    private static final Pattern STOP_IT = Patterns.of("(?<=薬|くすり|クスリ|リハビリ)をやめても(?=いい)");
    // 帰ってもいいです: you may go home; without よ read as "I may" (10 of 20). 休んでもいい, お風呂に入ってもいい alone came out broken
    private static final Pattern YOU_MAY = Patterns.of("(?<=(?:て|[んい]で)も)(?<!くても|とっても|とても)いいです(?=[。！!]|$)"), SELF = Patterns.of("私|僕|俺|わたし|ぼく|自分");
    private static final Pattern REST = Patterns.of("((?:^|(?<=[。、！!？?\\s]|少し|ちょっと))休んでも|(?:^|(?<=[。！!？?\\s]))お風呂に入っても)いい(?:です)?(?=よ|ね|[。！!]|$)");
    // 10分くらい遅れても大丈夫です: read as "ten minutes less"
    private static final Pattern LATE = Patterns.of("((?:^|(?<=[。、！!？?\\s]|明日は|今日は|くらい|ぐらい|ほど|[分間]))(?:(?:少し|ちょっと)(?:くらい|ぐらい)?)?遅れて)も(?=いい|大丈夫|かまいません|構いません|かまわない)");

    // いい、自分でやるで (no thanks, I do it myself): "do it for yourself". 自分でやるからいい, too. Not 自分でやるでしょう, a question, nor 一人で立つな, a ban, nor 自分でできるね / 大丈夫、自分でできるよ, said to the other
    private static final String MYSELF = "((?:自分|一人|ひとり|独り|1人)で)、?(やる|する|できる|食べる|飲む|着る|着替える|脱ぐ|洗う|歩く|行く|起きる|立つ)", SO = "(?:で|から|し|わ|よ|もんで|もので|ので)?";
    private static final Pattern DECLINE = Patterns.of("(?<=^|[。！!？?「])(?:いい|大丈夫(?!(?:です)?よ?、?(?:自分|一人|ひとり|独り|1人)で、?できるよ))(?:です)?よ?、" + MYSELF + SO + "(?=[。！!」]|$)"
            + "|(?<=^|[。！!？?「])" + MYSELF + "(?:で|から|もんで|ので)、?(?:いい|大丈夫)(?:です)?よ?(?=[。！!」]|$)");
    // テーブル拭きを手伝ってくださる (a record: the resident helps): "you will help". Housework only: 薬を塗ってくださった is a nurse. Not with somebody named, nor a question
    private static final Pattern KIND = Patterns.of("(?<=^|[。！!])((?=[^。、！!？?「」を]{0,20}(?:テーブル|机|食器|皿|お盆|洗濯|おしぼり|掃除|片付け|片づけ|配膳|下膳))[^。、！!？?「」がはもにと]{1,20}を[^。、！!？?「」がはもにと]{0,10}(?<=手伝っ|たたん|畳ん|拭い|片付け|片づけ|干し|洗っ|並べ|下げ|を)し?[てで])くださ(る|った)(?=[。]|$)");

    // 職員を手招きで呼ばれる (a record: the resident does it, said politely): "is called". With を it cannot be the passive
    private static final Pattern CALLS = Patterns.of("(?<=^|[。！!、でに])((?:職員|看護師|介護士|スタッフ|ヘルパー|ナース)(?:さん)?を[^。、！!？?「」をがは]{0,10})呼ばれ(る|た|ます|ました|(?=、))(?=[。、！!]|$)");

    // 隣の利用者様に職員を呼ばれる: the neighbour called them; Vietnamese reads "the staff called the neighbour"
    private static final Pattern CALLED_BY = Patterns.of("(?<=^|[。！!、])([^。、！!？?「」はがもをに]{0,12}(?:様|さま|さん))に((?:職員|看護師|介護士|スタッフ|ヘルパー|ナース)(?:さん)?を)呼ばれ(る|た|ます|ました)(?=[。！!]|$)");

    /** Says who called: ご本人が, unless the sentence has named somebody before. */
    private static String calls(String t) {
        if (!t.contains("呼ばれ")) return t;
        t = CALLED_BY.matcher(t).replaceAll(m -> m.group(1) + "が" + m.group(2) + (m.group(3).startsWith("ま") ? "呼び" + m.group(3) : m.group(3).equals("た") ? "呼びました" : "呼びます"));
        String all = t;
        return CALLS.matcher(all).replaceAll(m -> {
            String e = m.group(2), before = all.substring(all.lastIndexOf('。', m.start()) + 1, m.start());   //奥様は、廊下で職員を呼ばれました: named before the comma
            if (before.matches(".*(?:様|さま|さん|方|人|者|族)に[^、]{0,8}")) return java.util.regex.Matcher.quoteReplacement(m.group());   //somebody else called them (息子様に大声で職員を呼ばれる)
            return (before.contains("は") || before.contains("が") || before.contains("も") ? "" : "ご本人が") + m.group(1)
                    + (e.isEmpty() ? "呼び" : e.startsWith("ま") ? "呼び" + e : e.equals("た") ? "呼びました" : "呼びます");
        });
    }

    private static final String START = "(?<=^|[。、！!？?…\\s])";
    // 意識はあります: "I am awake"; 家に帰りたいと言っています: "the child says"
    private static final Pattern PATIENT = Patterns.of(START + "(?=(?:まだ|今は|いまは|今も)?、?意識[はが](?:あり?ます(?!か)|ある(?=[。！!よ]|けど|$))|(?:早く|はやく|もう)?(?:お?うち|家|自宅|国|故郷|実家)[にへ]帰りたいと言って)");
    // ずっとそばにいますからね: "because you are beside me"
    private static final Pattern BESIDE = Patterns.of(START + "(?=(?:ずっと|いつも|いつでも|すぐ)?(?:そば|側|隣|となり|近く|横|そこ)に(?:ずっと)?(?:い|おり)ますから)");
    // 一人でトイレに行かせないでください: "do not let me go". 一人にしないでください is what the patient says, too
    private static final Pattern ALONE = Patterns.of(START + "(?=(?:夜は|夜中に|絶対に|決して)?、?(?:一人|1人|１人|ひとり|独り)で[^。、を！!？?]{0,8}(?:行かせ|歩かせ|入らせ|出さ|立たせ|食べさせ|飲ませ|入浴させ|外出させ)ないで)");
    // 呼んでも目を開けないので came out as "call me" (gọi tôi); 声をかけても is read right
    // 起きたら、すぐ教えてください came out as "when I wake up I will tell you" (Vietnamese, own sentences 2026-12-29); 起きたのが分かったら is read right
    private static final Pattern WOKEN = Patterns.of(START + "(?:(?:朝|夜中に|夜中|朝方)、?)?(?:起き|目が覚め|目を覚まし)(?=たら、?(?:すぐ(?:に)?)?、?(?:教え|知らせ|呼ん|連絡し)て(?:ください|下さい|ね|ほしい|もらえ))");
    private static final Pattern CALLED = Patterns.of("(?<![をがはもに])(?:呼びかけて|呼んで)も(?=、?(?:返事|反応|応答|答え|目を(?:開け|あけ)))");

    // ブレーキをかけないで、離れないでください: read as two bans ("do not lock the brake, do not leave"); with ずに it is one. 走らないで、押さないで are two
    private static final Pattern WITHOUT = Patterns.of("(ブレーキを(?:かけ|掛け)|手を洗わ|手袋を(?:し|せ|つけ|着け|はめ))(?:ないで|ずに)、?(?:(?:そば|側)を(?=離れ))?"
            + "(?=[^、。！!？?]{0,12}(?:離れ|食べ|触ら|さわら|触れ|料理|調理|立た)[^、。！!？?]{0,4}ないで)");
    // 鍵をかけないで出かけないでください: "do not lock and go out". With 、 it can be two bans, and 出かけないで済みました is no request: both stay
    private static final Pattern LOCK = Patterns.of("(鍵を(?:かけ|掛け|閉め))(?:ないで|ずに)(出かけ|外出し)ないで(?=(?:ください|下さい)(?!ま)|[ね。！!]|$)");

    // 朝のインスリンは8単位です: "drink the insulin of the morning", also a name (Uyên insulin); 何錠飲ませればいいですか: "... , right?" (made-up sentences, 2026-12-31)
    private static final Pattern UNITS_ARE = Patterns.of("(?<=インスリン)[はが]、?(?=約?(?:何|[0-9０-９〇一二三四五六七八九十]{1,3})単位(?:です|でした|だ|に|で|[。？?]|$))"),
            HOW_MANY_GIVEN = Patterns.of("(?<=何(?:錠|包|滴|個|カプセル)(?:ずつ|を)?飲ませ)(?:れば|たら|ると)いい(?=です|の|でしょ|[？?]|$)");

    /** 薬だけ飲んでいません, 水だけ飲みませんでした: "not only the medicine", "not even water" in Vietnamese (training thread's and own sentences on both models,
     *  2027-01-01). Things to take, measure, write or close; a person (田中さんだけ), a bath and a question are right as they are */
    static final String THING_LEFT = "(?:薬|くすり|クスリ|錠|剤|湿布|軟膏|インスリン|サプリ|水|お茶|牛乳|ジュース|汁|スープ|おかず|ご飯|ごはん|お粥|おかゆ|パン|野菜|魚|肉|果物|デザート|おやつ|主食|副食|主菜|副菜|血圧|体温|熱|脈|脈拍|体重|血糖値|名前|日付|時刻|記録|窓|ドア|鍵|カーテン)";
    private static final String NOT_DONE = "(?=(?:まだ|今日は|今朝は|昨日は)?、?(?:飲[んまみ]|食べ|さし|入れ|塗[っらり]|貼[っらり]|打[っちた]|測[っらり]|計[っらり]|はか[っらり]|書[いかき]|記入し|閉め|開け|かけ)(?:[てで](?:い|き)?)?(?:ません(?:でした)?|ない|なかった)(?:です|んです|の(?=で))?(?:[。！!よね]|が、|けど|ので|から|$))";
    private static final Pattern ONLY_NOT = Patterns.of("(?:(?<=[はが]、?)([^。、！!？?はがをもに]{0,8}" + THING_LEFT + ")だけは?、?|(?<=" + THING_LEFT + ")だけは?、?)" + NOT_DONE);

    // 新聞を読みましょうか: "I read it, help me"; テレビの音を下げましょうか: "could you turn it down" (Vietnamese, own sentences, 2027-01-01)
    private static final Pattern READ_OUT = Patterns.of("(新聞|本|手紙|説明書|メニュー|献立)を、?読み(?=ましょうか)"), SOUND = Patterns.of("(?:音|音量|ボリューム)を、?(?:下げ|小さくし|上げ|大きくし)(?=ましょうか)");
    // 来月の希望休は、十日までに出してください: "on the 10th of next month"
    private static final Pattern MONTH_OF = Patterns.of("(?<=^|[。！!？?、\\s])(来月|再来月|翌月)の([^。、！!？?はがを]{1,10})は、?(?=(?:[0-9０-９]{1,2}|[一二三四五六七八九十]{1,3})日までに)");
    // 十五日までに書いてください: "write on the 15th", "until the 15th"; with 出して, 教えて right
    private static final Pattern WRITTEN_BY = Patterns.of("(?<=(?:日|曜|末|時|時半)までに、?)書いて(?=ください|下さい|ね|くれ|もら)");
    // 午後、ご家族がいらっしゃいます: "somebody of the family is here in the afternoon"; 受付にご家族がいらっしゃいます is there now
    private static final Pattern WILL_COME = Patterns.of("(?<=(?:午後|明日|あした|明後日|あさって|今晩|今夜|夕方|来週|来月|あとで|後で|これから|もうすぐ|まもなく|[0-9０-９一二三四五六七八九十]時(?:半)?(?:ごろ|頃)?)(?:に|は)?、?[^。、！!？?に]{0,14}[がはも]、?)いらっしゃいます(?=[。！!よ]|$|ので|から|が、)");

    /** Vietnamese only (Nepali reads these right): the one who acts in an offer, "let us", warnings with ないと, whom to help, what one may do. */
    static String forVietnamese(String ja) {
        if (ja.contains("ましょ")) ja = READ_OUT.matcher(SOUND.matcher(ja).replaceAll(m -> m.group().contains("下") || m.group().contains("小") ? "音を小さくしてあげ" : "音を大きくしてあげ")).replaceAll("$1を読んであげ");
        if (ja.contains("までに")) ja = WRITTEN_BY.matcher(MONTH_OF.matcher(ja).replaceAll("$1の$2を、")).replaceAll("書き終えて");
        if (ja.contains("いらっしゃいます")) ja = WILL_COME.matcher(ja).replaceAll("来られます");
        String t = ja.contains("ましょ") ? OFFER.matcher(TOGETHER.matcher(ja).replaceAll(m -> m.group().endsWith("？") || m.group().endsWith("?") ? "ましょう。" : "ましょう")).replaceAll("私が") : ja;
        if (t.contains("ても") || t.contains("でも")) {
            t = MAY_TAKE_OFF.matcher(t).replaceAll(m -> m.group().endsWith("い") || m.group().endsWith("大丈夫") || m.group().endsWith("だ") ? "いい" : "いいですよ");
            t = REST.matcher(LATE.matcher(STOP_IT.matcher(t).replaceAll("を中止しても")).replaceAll("$1来ても")).replaceAll("$1かまいません");
            if (!SELF.matcher(t).find()) t = YOU_MAY.matcher(t).replaceAll("いいですよ");
        }
        if (t.contains("ないで")) {
            t = WITHOUT.matcher(t).replaceAll(m -> (m.group(1).endsWith("し") ? "手袋をせ" : m.group(1)) + "ずに");
            t = LOCK.matcher(t).replaceAll("$1てから$2て");
            t = LEFT_THERE.matcher(LEFT_ALONE.matcher(t).replaceAll("$1一人きりに")).replaceAll("$1利用者さんを一人きりに");
        }
        t = ALONE.matcher(BESIDE.matcher(PATIENT.matcher(t).replaceAll("本人は")).replaceAll("私は")).replaceAll("この人を");
        t = WOKEN.matcher(CALLED.matcher(t).replaceAll("声をかけても")).replaceAll(m -> m.group() + "たのが分かっ").replace("離設", "無断外出");
        if (t.contains("お願い")) t = FEED.matcher(BATHE.matcher(t).replaceAll("をお風呂に入れてください")).replaceAll("の食事介助をお願い");
        if (t.contains("くださ")) t = KIND.matcher(t).replaceAll(m -> "ご本人が" + m.group(1) + (m.group(2).equals("る") ? "くれます" : "くれました"));
        if (t.contains("いい") || t.contains("大丈夫"))
            t = DECLINE.matcher(t).replaceAll(m -> "大丈夫です、私は" + (m.group(1) != null ? m.group(1) + polite(m.group(2)) : m.group(3) + polite(m.group(4))));
        if (t.contains("電気ショック")) t = SHOCK.matcher(t).replaceAll("患者さんに");
        t = fell(t);
        if (t.contains("と言")) t = SAYS_IF.matcher(t).replaceAll("利用者さんが$1");
        if (t.contains("単位")) t = UNITS_ARE.matcher(t).replaceAll("の量は");
        if (t.contains("飲ませ")) t = HOW_MANY_GIVEN.matcher(t).replaceAll("るべき");
        if (t.contains("十分ずつ")) t = JUPPUN_EACH.matcher(t).replaceAll("10分");
        if (t.contains("まで")) t = ONE_EACH.matcher(t).replaceAll("$1回に$2$3だけ使います");
        if (t.contains("だけで、")) t = ONLY_HERE.matcher(t).replaceAll("だけです。");
        if (t.contains("だけ")) t = ONLY_NOT.matcher(t).replaceAll(m -> m.group(1) == null ? "だけは、" : "ただ" + m.group(1) + "だけは");
        if (t.contains("エアコンを")) t = AIRCON.matcher(t).replaceAll(m -> "エアコンの温度を" + ("一1１".indexOf(m.group(1)) >= 0 ? 1 : "二2２".indexOf(m.group(1)) >= 0 ? 2 : 3) + "度" + m.group(2));
        if (t.contains("ないと")) t = NEXT_DOSE.matcher(t).replaceAll("$1あけてから次を飲みます");
        if (t.contains("酸素")) t = OXYGEN_NOW.matcher(OXYGEN_SET.matcher(t).replaceAll("酸素の流量は毎分$1リットルにしてください")).replaceAll("酸素の流量は毎分$1リットルです");
        return t.contains("早く") || t.contains("気を") ? WARNING.matcher(t).replaceAll("なかったら") : t;
    }

    // 足踏みを十分ずつ: "evenly", "bit by bit", "every second" (3 of 4); 10分ずつ is right. 十分おき / 以内 / 程度 / 間 / ごと are read right
    private static final Pattern JUPPUN_EACH = Patterns.of("(?<![0-9０-９一二三四五六七八九十百千])十分(?=ずつ)");

    // 廊下で転んで、膝を擦りむきました / 夜中にベッドから落ちていました / 昼ご飯は手をつけていません with nobody named came out as "Tôi" (I fell, I did not eat);
    // with 利用者さんが (as JaSubject.foundDown writes for ていました) it is the one in care
    private static final Pattern FELL = Patterns.of("(?<!寝)転ん(?=で(?!も)|だ(?!ら))|(?<!寝)転び(?=まし)|転倒し(?=て|た|まし)|(?:ベッド|ベット|車いす|車椅子|車イス|椅子|いす|便座)から(?:ずり)?落ち(?=て|た|まし)"
            + "|手を(?:つけ|付け)(?:て(?:い)?ません|ませんでした|ていない|てない|なかった)");
    // in care, not a fall told of oneself in everyday talk (職場で転倒しまして, 駅に行く途中で転んで)
    private static final Pattern WHERE = Patterns.of("ベッド|ベット|車いす|車椅子|車イス|トイレ|便座|廊下|居室|部屋|食堂|浴室|お風呂|風呂場|脱衣所|ホール|歩行器|手すり|夜中|夜間|(?:頭|腰|お尻)を(?:強く)?打|尻もち|しりもち|擦りむ|骨折|[てで]いました");
    // 駅の階段で転んで, 家で転んで…明日休みます, 休憩中に椅子から落ちて: staff about themselves
    private static final Pattern OWN_FALL = Patterns.of("駅|道で|道路|歩道|通勤|出勤|帰り道|帰宅|(?<!ご)(?:自宅|家)で|休憩|自転車|バイク|バス停|雪道|買い物|職場|(?:子ども|子供|こども)の(?:頃|ころ|とき|時)|昔"), DAY_OFF = Patterns.of("(?:今日|明日|あした|明後日|仕事を?|お)休(?:み|ませ)");
    private static final Pattern MEAL = Patterns.of("ご飯|ごはん|食事|朝食|昼食|夕食|おやつ|お茶|おかず|食べ物|お膳|主食|副食|汁|パン|果物|弁当|ゼリー|牛乳");
    private static final Pattern NAMED = Patterns.of("が|私|わたし|僕|ぼく|俺|自分|本人|あなた|[？?]|(?:さん|様|さま|ちゃん|くん|君|方|人|者|夫|妻|母|父|息子|娘|孫|職員|看護師|先生|女性|男性|子|たち|達)(?:は|も|に)");
    private static final Pattern SENTENCE = Patterns.of("(?<=[。！!？?])");
    // 坐薬は一回一個までです: "may be used once at most"; 一回に一個だけ使います is one at a time
    private static final Pattern ONE_EACH = Patterns.of("([一1１])回(?:に)?([一1１])(個|錠|枚|包|本)まで(?:です|になります)");
    // 目薬は右目だけで、左目にはささないでください came out reversed (not the right eye, the left); 右目だけです。 is read right
    // Not 一人だけで、トイレには行かないでください, 片手だけで、持ち上げないでください, where だけで is how it is done
    // エアコンを一度上げました: "turned it up once"; エアコンの温度を1度上げました is one degree
    private static final Pattern AIRCON = Patterns.of("エアコンを([一二三1-3１-３])度(上げ|下げ)");
    // 痛み止めは6時間あけないと次を飲めません came out garbled ("not resting 6 hours"); 6時間あけてから次を飲みます is read right
    private static final Pattern NEXT_DOSE = Patterns.of("([0-9０-９一二三四五六七八九十]+時間)(?:を)?(?:あけ|空け|たた|経た)ないと、?次(?:を|は|の(?:薬|分)(?:を|は)?)?飲め(?:ません|ないです)");
    private static final Pattern ONLY_HERE = Patterns.of("(?<!(?:人|ひとり|自分|職員|スタッフ|家族|手|力|勘|見た目|言葉|それ|これ))だけで、(?=[^。]{1,12}(?:は|に)[^。]{0,16}(?:ないでください|ないで下さい|ません))");
    // 酸素は二リットルで流しています: "discharges oxygen every 2 litres"; 酸素の流量は毎分二リットルです is the flow
    private static final String LITRES = "([0-9０-９.．一二三四五六七八九十]+)リットル";
    private static final Pattern OXYGEN_NOW = Patterns.of("酸素(?:は|を|、)" + LITRES + "(?:で)?流して(?:い)?ます"),
            OXYGEN_SET = Patterns.of("酸素(?:は|を)" + LITRES + "(?:で流して|にして)ください");
    // the same with what is told of the one in care: 夕食は半分食べました, 同じことを何度も聞いてきます, 着替えは自分でできるので, 疲れたら車いすに乗せて,
    // お風呂に入らず, 体操には参加しませんでした, うがいはできませんでした, 入浴は控えるように言われました, 財布を盗まれたと言っています
    private static final Pattern CARED = Patterns.of("(?:朝食|昼食|夕食|朝ご飯|昼ご飯|夕ご飯|おやつ|汁物|主食|副食|おかず)は(?:半分|全部|[一二三四五六七八九十0-9]+割|少し|ほとんど)"
            + "|(?:何度も|何回も|同じことを)[^。、]{0,10}(?:聞いて|言って)(?:きま|くる)|(?:着替え|食事|トイレ|歯磨き|歩行|移乗|入浴|洗顔|排泄)は自分で[^。、]{0,10}でき(?:る|ます)?(?:ので|から)"
            + "|(?:疲れ|痛が|嫌が|眠くなっ|むせ)たら(?=[^。]{0,20}(?:乗せ|休ませ|寝かせ|座らせ|戻し|連れ)て)"
            + "|(?:お?風呂|シャワー)(?:に|には)入らず|(?:体操|レク|レクリエーション|行事|散歩|集まり|カラオケ)(?:に|には|にも)参加(?:しませんでした|しなかった|されませんでした)"
            + "|うがい(?:は|が)(?:でき|し)ませんでした|(?:入浴|お風呂|食事|水分|運動|散歩|外出)(?:は|を)控えるように言われ"
            + "|(?:財布|お金|物|眼鏡|メガネ|通帳|指輪|服)を盗まれたと言っ"
            // 寝る前の薬は、もう飲みました: "I took it", and the one in care may be given it again
            + "|(?:朝|昼|夜|夕方?|寝る前|食前|食後|朝食後|昼食後|夕食後)のお?薬は、?(?:もう|すでに)?飲(?:みました|んでいます|んだ)(?![かの？?])"
            // 柵を外そうとするので / 自分でスプーンを持てるので: "you" or "I"
            + "|(?:柵|点滴|管|チューブ|おむつ|オムツ|ベルト|胃ろう|マスク)を(?:外|はず|抜|取)そうと|自分で(?:スプーン|箸|はし|コップ|歯ブラシ)を持て"
            // 玄関から外に出ようとするので: "you"; 入れ歯を外したまま寝てしまった: "I"
            + "|(?:外に出よ|出て行こ|出ていこ)うと(?:する|して)|(?:入れ歯|眼鏡|メガネ|補聴器)を(?:外し|はずし|つけ|付け)たまま(?:寝|眠)"
            // 頭を打ったので、動かさないで看護師を呼んでください: "I hit my head"; in Nepali it is read right, and with 利用者さんが as "shook his head"
            + "|頭を(?:強く)?(?:打っ|ぶつけ)(?:た|ている|ています)(?:ので|から)" + SourceWords.CARE_FOR);

    // 息が苦しいと言ったら、すぐに私を呼んでください: "if you say"; not after someone named (私が, 田中さんが、)
    private static final Pattern SAYS_IF = Patterns.of("(?<=^|[。、！!？?\\s])(?<![がは]、)((?:息が苦しい|苦しい|胸が痛い|お腹が痛い|おなかが痛い|頭が痛い|気分が悪い|気持ちが悪い|吐きそう|めまいがする)と言(?:ったら|えば))");

    // 離れてください。電気ショックをします: "I will give you a shock" (public model, 2026-12-28)
    private static final Pattern SHOCK = Patterns.of("(?<=^|[。！!？?\\s])(?=(?:今から|これから)?、?電気ショックを(?:し|行い|かけ)ます)");
    // 利用者さんを一人にしないで: "do not leave one resident in the bath"; お風呂で一人にしないで: "do not leave me". 一人にしないで alone may be said by the resident
    private static final Pattern LEFT_ALONE = Patterns.of("(?<=(?:さん|さま|様|方)を)([^。！!？?]{0,20}?)(?:一|1|１)人に(?=しないで)"),
            LEFT_THERE = Patterns.of("(?<=^|[。！!？?\\s])((?:お?風呂|浴室|トイレ|車(?:椅子|いす|イス)|ベッド|食堂|ホール|廊下)[^。、！!？?をがは]{0,12}(?:で|まま|中|とき|時)(?:は|に|には)?、?)(?:一|1|１)人に(?=しないで)");

    private static String fell(String t) {
        StringBuilder b = new StringBuilder();
        for (String s : SENTENCE.split(t)) {
            Matcher m = FELL.matcher(s);
            boolean fell = m.find() && (m.group().startsWith("手") ? MEAL.matcher(s).find() : WHERE.matcher(s).find());
            if (!fell) m = CARED.matcher(s);
            // ますが、 joins two clauses (田中さんが、 names one), 自分で is how the one in care does it, うがい and 歯みがき have no subject
            if ((fell || m.find()) && !OWN_FALL.matcher(s).find() && !DAY_OFF.matcher(t).find() && !NAMED.matcher(s.replaceAll("(?<=[すただるい])が、", "、").replace("自分で", "").replace("うがい", "").replace("みがき", "")).find()) {
                int at = s.lastIndexOf('、', m.start()) + 1;
                while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++;
                s = s.substring(0, at) + "利用者さんが" + s.substring(at);
            }
            b.append(s);
        }
        return b.toString();
    }

    /** the verbs of {@link #MYSELF} with ます. */
    private static String polite(String verb) {
        if (verb.equals("する")) return "します";
        String stem = verb.substring(0, verb.length() - 1);
        int u = "うくぐむつ".indexOf(verb.charAt(verb.length() - 1));
        // やる is the only る verb of the list that takes り
        return (u >= 0 ? stem + "いきぎみち".charAt(u) : verb.equals("やる") ? "やり" : stem) + "ます";
    }

    // 窓は閉めたままにしておいてください was read as "keep the window not closed", 開けたままに as "not opened"
    private static final String LEFT = "(?:[開あ]け|[閉し]め|[付点つ]け|消し|[上あ]げ|[下さ]げ|[掛か]け|入れ|出し|(?:外|はず)し|立て|倒し|止め|敷い|置い)";
    private static final Pattern LEAVE = Patterns.of("(?<=" + LEFT + ")たまま(?:に(?:しておいて|しといて|して(?=ください|下さい|ね|よ|[。！!]|$))|で(?=(?:いい|大丈夫|かまい|かまわ|構い|構わ)(?![^。！!]*[か？?])))");
    // 腰をひねらないようにしてください came out as "do not die", 右足に体重をかけないように as "hold it"; with other verbs (ぬらさない, 動かさない, 頭を打たない) it is right as it stands
    private static final Pattern SO_THAT_NOT = Patterns.of("(?<=(?:体重を(?:かけ|掛け)|を(?:ひねら|捻ら|はさま|挟ま|触ら|さわら|触れ|待たせ)))ないようにして(?=ください|下さい)");
    // 勝手に薬をやめないでください: "do not swallow the medicine as you like". Not 目薬, 塗り薬, 湿布薬: nobody drinks them
    private static final Pattern QUIT = Patterns.of("(勝手に)?((?<![\\p{IsHan}りみけお])(?<!目の|塗る|貼る|ぬる|はる)お?(?:薬|くすり|クスリ)を)(?:飲むのを)?(?:やめ|止め)(?=ないで|ては|ちゃ|ても|たら|ると)");

    /** Nepali only (Vietnamese reads these right): what is left open or shut, 〜ないようにしてください, giving up a medicine. */
    // records: 「眠れない」と言われる, 帰りたいと言われる are what the resident says ("is said", "will say"). A wish or a complaint at the start of a sentence only: 主治医に電話し、「薬は飲ませないで」と言われる is the doctor, よく若いと言われる is passive
    private static final Pattern SAID = Patterns.of("((?<=^|[。！!])「[^「」]{0,40}(?:(?<!させ|せて|連れて帰り)たい|痛い|眠れない|寒い|暑い|苦しい|だるい|しんどい|空いた|すいた|疲れた)」|(?<=^|[。！!])[^。、！!？?「」はも]{0,20}(?:(?<!させ|せて|連れて帰り)たい|痛い|眠れない|寒い|暑い|苦しい|だるい|しんどい|空いた|すいた|疲れた))(?<!(?:医師|先生|職員|看護師|家族|娘|息子|妻|夫|さん|様)(?:に|から)[^。]{1,20})と言われる(?=[。！!]|$)");
    // 主治医に電話し、「薬は飲ませないでください」と言われる: the doctor says it; it came out as "I told the doctor"
    private static final Pattern TOLD_BY = Patterns.of("(?<=^|[。、！!])((?:主治医|医師|先生|看護師|ナース|薬剤師|ケアマネ(?:ジャー)?|ご?家族|娘|息子|奥|ご主人)(?:さん|さま|様)?)(に(?:電話|報告|連絡|相談|確認)(?:し|して|したところ|すると)、?「[^「」]{1,60}」)と言われ(る|た|ました)(?=[。！!]|$)");
    // プリンを冷蔵庫に入れてもらう: "put it in", "I put it in for you"
    private static final Pattern HAVE_DONE = Patterns.of("((?<=^|[。、！!])[^。、！!？?「」]{0,30}を[^。、！!？?「」]{0,12}(?:入れ|留め|止め|開け|閉め|かけ|掛け|つけ|付け|替え|変え|届け|片付け|片づけ|温め))てもらう(?=[。！!]|$)");

    // everyday words that only Nepali gets wrong (device magi.434, still wrong in magi.481): what the model reads instead
    private static final String COUNT = "((?<=^|[。、！!？?])(?:[0-9０-９]{1,3}|[一二三四五六七八九十]{1,3}))";
    private static final String PLACE = "(?:会社|職場|事務所|家|自宅|実家|病院|部屋|居室|寮|車|店|食堂|トイレ|お?風呂場?|浴室|脱衣所|ロッカー|更衣室|休憩室|玄関|駅|バス|電車|タクシー|施設|学校|デイ|デイサービス|どこか)",
            THING = "(?!(?:お?歌|漢字|お?名前|言葉|顔|道|住所|場所|約束|番号|暗証番号|予定|時間|話|連絡|報告|予約|返事|相談|申請|申し送り)を)[\\p{IsHan}ァ-ヶーA-Za-z]{1,8}";
    private static final Object[][] WORDS = {
            // まだ飲んでいないのは、夜の薬だけです: "only the evening medicine was taken" (the plain forms: SourceWords)
            {Patterns.of("(?<=^|[。、！!？?])([^。、！!？?はがをもに]{1,10}(?:さん|さま|様|くん|君|ちゃん))が、?まだ(飲んで|食べて|さして|塗って|貼って|打って|測って|計って|はかって|書いて|記入して|閉めて|開けて)(?:い)?ない(?:の|もの)は、?" + SourceWords.LEFT_ONE), "$1は、$3だけまだ$2いません"},
            {Patterns.of("(?<=^|[。、！!？?])まだ(飲んで|食べて|さして|塗って|貼って|打って|測って|計って|はかって|書いて|記入して|閉めて|開けて)(?:い)?ない(?:の|もの)は、?" + SourceWords.LEFT_ONE), "$2だけまだ$1いません"},
            {Patterns.of("(?<=^|[。、！!？?])(飲め|食べられ)なかった(?:の|もの)は、?" + SourceWords.LEFT_ONE), "$2だけ$1ませんでした"},
            // Words of written care records (own sentences, both models, 2026-12-31). 体動はあるも協力得られず lost its "not": "no activity without
            // help"; 上肢 came out as the face, 腸骨 as the gut, 踵部 as the armpit
            {Patterns.of("(?<=[はが])あるも、?(?=協力|同意|了承|理解|拒否|返答|返事|意欲|指示|自力|自発|発語|疎通|全介助)"), "ありますが、"},
            {Patterns.of("(協力|同意|了承|許可|理解)[がはも]?得られず(?!に)、?(?=[^。])"), "$1が得られないため、"},
            {Patterns.of("(?:姿勢変換|体位変換)(?=実施|介助)"), "体位変換の"},
            {Patterns.of("(車椅子|車いす)(?:にて|で)移動して来られる(?=。|$)"), "$1に乗って来られました"},
            {Patterns.of("(車椅子|車いす)(?:にて|で)移動して来られ"), "$1に乗って来られ"},
            {Patterns.of("リフト(?:にて|で)継続(?:実施)?し、?"), "リフトを使って続け、"},
            {Patterns.of("(?<=^|。)家族対応(?=。|$)"), "家族が対応します"},
            {Patterns.of("上肢(?!帯|装具|機能)"), "腕"},
            {Patterns.of("上後腸骨棘部?"), "腰の後ろの骨のあたり"},
            {Patterns.of("(?<![前後下])腸骨(?:稜|部)部?"), "腰骨のあたり"},
            {Patterns.of("大転子部?"), "足の付け根の外側の骨のあたり"},
            {Patterns.of("(?:踵骨|踵|かかと)部"), "かかと"},
            // 眠剤は飲まれず。 at the end of a record came out as "was not given to drink", without 。 as "does not take"; before 、 it is right.
            // お飲みにならず、 came out as "do not take it" (an order). 両踵 as the toes (no hint inside a longer word); 朝食は抜きで as nonsense
            {Patterns.of("(?<=[はもを])(飲ま|服用さ|内服さ)れず(?=。|$)"), "$1れませんでした"},
            {Patterns.of("(?<=[薬剤])(飲ま|服用さ|内服さ)れず(?=。|$)"), "は$1れませんでした"},
            {Patterns.of("お飲みにならず(?=、)"), "飲まれず"},
            {Patterns.of("(左右|両|左|右)(?:の?踵|かかと)(?!骨)"), "$1のかかと"},
            {Patterns.of("(?:左右|両)のかかと"), "両方のかかと"},
            {Patterns.of("(朝食|昼食|夕食|朝ご飯|昼ご飯|夕ご飯|晩ご飯|朝ごはん|昼ごはん|夕ごはん|晩ごはん|おやつ)は?(?:抜き|なし)で(?=お願いします|お願いいたします)"), "$1は出さないで"},
            {Patterns.of("(?<=(?:朝食|昼食|夕食|朝ご飯|昼ご飯|夕ご飯|晩ご飯|朝ごはん|昼ごはん|夕ごはん|晩ごはん|おやつ)は出さないで)お願い(?:し|いたし)ます"), "ください"},
            // The toilet: 失敗 is wetting or soiling oneself; "no failure", "I made a mistake" on both models (own sentences, 2026-12-31).
            // 夜勤者から came out as "from the children of the night shift"
            {Patterns.of("トイレの失敗は(?=ありませんでした|なかった|ありません)"), "トイレで服を汚すことは"},
            {Patterns.of("(トイレ[^。！!？?]{0,14})失敗は(ありませんでした|なかった|ありません)"), "$1服を汚すことは$2"},
            {Patterns.of("トイレの失敗(?=が)"), "便や尿を漏らすこと"},
            {Patterns.of("(トイレに間に合わ(?:ず|なくて)、?)失敗(?=し)"), "$1漏ら"},
            {Patterns.of("(?<=[夜日])勤者(?=[はがもにかの、])"), "勤の職員"},
            // 水分は1日1500ミリリットルまでです: "a day" was lost before a second sentence (the phone's own model, 2026-12-31)
            {Patterns.of("(水分|お?水|塩分)は1日に?([0-9]{1,5}(?:\\.[0-9])?(?:ml|mL|cc|ミリリットル|リットル|グラム|g))(?=まで)"), "1日の$1は$2"},
            // 水を200ml飲ませてください: "drink", said to the staff (Issue 195)
            {Patterns.of("(水|お湯|白湯|お?茶|水分|牛乳|ジュース|スープ|経口補水液)を([0-9０-９.]{1,6}(?:ml|mL|ｍｌ|cc|ミリリットル|ミリ))(?=飲ませて(?:あげて)?(?:ください|下さい))"), "$2の$1を"},
            // 10ccを注入してください: "10 centimetres" (the phone's own model), 2吸入してください "breathe twice", 今日から3錠に増えました "3 tablets more"
            // (made-up sentences, the phone's own model and the public one, 2026-12-31)
            {Patterns.of("(?<=[0-9０-９])\\s?(?:cc|CC|ｃｃ|ＣＣ|シーシー)(?![A-Za-zＡ-Ｚａ-ｚ])"), "ml"},
            {Patterns.of("(?<![0-9０-９.．〇一二三四五六七八九十])([1-9１-９一二三四])吸入(?!器|薬|剤|口)"), "$1回吸入"},
            {Patterns.of("([0-9０-９]{1,3}(?:[.．][0-9０-９])?(?:錠|包|単位|カプセル|滴))に増え(?=ました|ます)"), "増えて$1になり"},
            // 点滴は1時間に60ミリです: "60 millimetres"; 水分 and 尿 are read right, 点滴の針は25ミリ is a length
            {Patterns.of("(?<=(?:点滴|輸液|経管栄養|栄養剤|流動食|注入|シロップ)[^。！!？?針管長太径幅厚ブ]{0,20}[0-9０-９何])ミリ(?!グラム|リットル|メートル|ｍ|m)"), "ml"},
            // 3日便が出なかったら: "if there is no stool on the 3rd"; 3日便が届かない is the post
            {Patterns.of("(?<=(?<![0-9０-９月一二三四五六七八九十])[1-9１-９一二三四五六七八九十]日)(?=(?:お?便(?![がはも]、?[^。、！!？?]{0,8}(?:届|着|欠航|飛|遅|予約|満席|間に合))|お?通じ|排便|おしっこ|尿|排尿)[がはも]、?[^。、！!？?]{0,8}(?:な|ませ))"), "間"},
            // 酸素を3リットルに上げて "3 litres more", 点滴を1時間40mlに落として "by 40 ml"; まで is read right
            {Patterns.of("(?<=[0-9０-９一二三四五六七八九十]\\s?(?:リットル|ml|mL|ｍｌ|ミリ|ミリリットル))に(?=上げ|下げ|増や|減ら|落と)"), "まで"},
            {Patterns.of("バグって(?=い?(?:る|ます|ない|ません|た|ました))|バグっちゃって"), "不具合が起きて"},   // "is flowing"
            {Patterns.of("バグ(?:った|りました)(?=[。、！!]|$|ので|から|みたい)"), "不具合が起きました"},
            // left behind at a place: "forgot and brought it". Only a place and a thing: 歌を忘れてきました, 家に帰る道を忘れてきた is a fading memory
            {Patterns.of("(?<=" + PLACE + "に|" + PLACE + "に" + THING + "を)忘れてき(?:てしまった|てしまいました|ちゃった|ちゃいました|た|ました)(?=[。、！!]|$|ので|から|けど|よ|みたい)"), "置き忘れました"},
            {Patterns.of(COUNT + "匹目(?=です|[。、！!？?]|$)"), "$1番目"},   // "the fifth meat", "the fifth person"
            {Patterns.of("積雪[はが]?、?ゼロ(?:です)?(?=[。、！!？?]|$|ので|から)"), "雪は積もっていません"},   // "there is no place where snow fell"
            {Patterns.of("(?<=^|[。、！!？?]|[はも])触らないよ(?=[。、！!]|ね|$)"), "触りませんよ"},
            // which bag is for when: 薬は白い袋が朝、青い袋が夜です came out as "medicine morning blue grinding night", the white bag left out;
            // 白い袋の薬は朝、青い袋の薬は夜です is right (fix_1 in the app's form, 2026-12-28)
            {Patterns.of("(?<=^|[。！!？?])(?:お?薬|くすり)は、?([^。、！!？?はが]{1,6}(?:袋|箱|包))が([^。、！!？?はが]{1,8})、([^。、！!？?はが]{1,6}(?:袋|箱|包))が"), "$1の薬は$2、$3の薬は"},
            // うがい薬は飲み込まないで、吐き出してください: "do not swallow, do not take it off" (न on the second verb); 口から出して is right
            {Patterns.of("(?<=(?:飲み込ま|のみこま|飲ま)(?:ないで|ずに)、?)吐き出して"), "口から出して"},
            // 歩く練習は1日2回、十分ずつ: 十分 read as "enough", the minutes lost; 10分ずつ is right. Not 十分間に合う
            {Patterns.of("(?<![0-9０-９一二三四五六七八九十百千])十分(?=ずつ|おき|ごと|以内|程度|間(?!に合|にあ))"), "10分"},
            // 息を吸うたびに: "in the hand" in 4 of 4 sentences; 息を吸うとき is read right
            {Patterns.of("(?<=息を(?:吸|す|吐|は)う|息をする|呼吸する)たびに"), "とき"},
            // お薬手帳を、ご家族に持ってきてもらってください: "bring it to the family"; ご家族に、お薬手帳を持ってきてくださいと頼んでください is right
            {Patterns.of("(?<=^|[。！!？?])([^。、！!？?]{1,12})[をは]、?((?:ご家族|家族|娘さん|息子さん|奥さん|ご主人|旦那さん|お嫁さん|お孫さん)に)、?(持ってきて|持って来て|届けて|用意して)もらってください"), "$2、$1を$3くださいと頼んでください"},
            // 呼んでもぼんやりしています: "restless" or "unconscious"; 呼んでも反応がはっきりしません is right (reading round 5, 2026-12-28)
            {Patterns.of("(?<=(?:呼んでも|声をかけても|話しかけても)、?)(?:意識が)?ぼんやりしています"), "反応がはっきりしません"},
            {Patterns.of("(?<=(?:呼んでも|声をかけても|話しかけても)、?)(?:意識が)?ぼんやりしていました"), "反応がはっきりしませんでした"},
            // 足がむくんで、靴がはけなくなりました: "I could not put on"; 靴が入らなく is right
            {Patterns.of("(?<=むくんで、?|むくみで、?)靴がはけなく"), "靴が入らなく"},
            // 一度も起きませんでした about sleep: "never slept" (the meaning reversed); 一度も目を覚ましませんでした is right; a sentence with any other subject before it (発作は, 痛みは, 転倒、) stays (reading round 6, 2026-12-29)
            {Patterns.of("((?:^|(?<=[。！？!?]))(?:(?:昨夜|今夜|夜間|夜中|夜勤の間|夜勤中|夜|朝まで|[^、。！？!?はがも]{1,8}さん|利用者|本人|方)[はがも]?、?|[^、。！？!?はがも]|(?<=[てでくにばらとず])、){0,40}?(?:^|(?<=[、はもてでに]|まで))(?:一度も|一回も|1度も|1回も))(?<=(?:夜|眠|寝|朝まで)[^。！!？?]{0,20}(?:一度も|一回も|1度も|1回も))起きませんでした"), "$1目を覚ましませんでした"},
            {Patterns.of("((?:^|(?<=[。！？!?]))(?:(?:昨夜|今夜|夜間|夜中|夜勤の間|夜勤中|夜|朝まで|[^、。！？!?はがも]{1,8}さん|利用者|本人|方)[はがも]?、?|[^、。！？!?はがも]|(?<=[てでくにばらとず])、){0,40}?(?:^|(?<=[、はもてでに]|まで))(?:一度も|一回も|1度も|1回も))(?<=(?:夜|眠|寝|朝まで)[^。！!？?]{0,20}(?:一度も|一回も|1度も|1回も))起きなかった"), "$1目を覚まさなかった"},
            // 一人だけで、トイレには行かないで: "do not go alone; going to the toilet is not allowed" (PC version, MPtranslation Issue 68)
            {Patterns.of("(?:1人|一人)(?:だけ)?で、?(トイレ|お風呂|風呂|外|廊下)には行かないで"), "$1には1人で行かないで"},
            // グレープフルーツジュースで飲まないで: the medicine dropped out ("do not drink grapefruit juice")
            {Patterns.of("(?:^|(?<=[。！!？?]))グレープフルーツジュースで飲ま(?=ないで)"), "薬をグレープフルーツジュースと一緒に飲ま"},
            {Patterns.of("グレープフルーツジュースで飲(?=ま|む|み|ん)"), "グレープフルーツジュースと一緒に飲"},
            // 麦茶を2口飲まれる (two sips): 口 was read as a mouthful of food (2 गाँस); すすり with its hint is read as 2 घुट्को; ほど and ずつ cut the hint off, so 約N and no ずつ (PC version, 2026-12-29)
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)(?:ひと|一)口(?=(?:ずつ|だけ|ほど|程|くらい|ぐらい)?(?:飲|すす|召し上が))"), "1口"},
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)(?:ふた|二)口(?=(?:ずつ|だけ|ほど|程|くらい|ぐらい)?(?:飲|すす|召し上が))"), "2口"},
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)(?:み|三)口(?=(?:ずつ|だけ|ほど|程|くらい|ぐらい)?(?:飲|すす|召し上が))"), "3口"},
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)([0-9０-９]{1,2})口(?:ほど|程)(?=(?:飲|すす|召し上が))"), "約$1すすり"},
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)([0-9０-９]{1,2})口ずつ(?=(?:飲|すす|召し上が))"), "$1すすり"},
            {Patterns.of("(?<=(?:茶|(?:^|[^鼻])(?:水|汁)|ジュース|牛乳|ミルク|コーヒー|スープ|湯|ドリンク|飲み物)(?:を|は|も)?、?)([0-9０-９]{1,2})口(?=(?:ずつ|だけ|ほど|程|くらい|ぐらい)?(?:飲|すす|召し上が))"), "$1すすり"},
            // swallowing record (PC version photo, 2026-12-29): とろみA was read as "without thickening A", とろみあり as "melted water"; とろみ剤 (with its hint थिकनर) is read right
            {Patterns.of("トロミ"), "とろみ"},
            {Patterns.of("とろみ(?:剤)?(?:の段階)?([A-CＡ-Ｃ])(?![A-Za-zＡ-Ｚａ-ｚ])"), "とろみ剤$1段階"},
            {Patterns.of("とろみ(?=なし|無し|あり|有り)"), "とろみ剤"},
            {Patterns.of("とろみ(?:付き|つき)の"), "とろみ剤を入れた"},
            {Patterns.of("とろみ(?:付き|つき)(?=で|に)"), "とろみ剤あり"},
            {Patterns.of("とろみを(?:付け|つけ)(?=て|な|ま|る|た)"), "とろみ剤を入れ"},
            {Patterns.of("とろみの(?=濃さ|量|強さ|具合|程度)"), "とろみ剤の"},
            // 髭もそれた was read as "the beard got attached"
            {Patterns.of("(?<=(?:髭|ひげ|ヒゲ)[もをは]?)それ(?=た|まし|て)"), "剃れ"},
            // 残留音もクリア was read as "the remaining sound is also clear"
            {Patterns.of("残留音([もは]?)クリアでした"), "残留音$1ありませんでした"},
            {Patterns.of("残留音([もは]?)クリアです"), "残留音$1ありません"},
            {Patterns.of("残留音([もは]?)クリア(?=。|、|$)"), "残留音$1なし"},
            // reading round 8 (2026-12-30): ふらつきがあります on standing was read as an unclear word; 足元がふらつきます (with its hint) is read right
            {Patterns.of("(?<=(?:立ち上がる|立つ|歩く|歩行|起き上がる|移乗)[^。！!？?]{0,8})ふらつきがあります"), "足元がふらつきます"},
            {Patterns.of("(?<=(?:立ち上がる|立つ|歩く|歩行|起き上がる|移乗)[^。！!？?]{0,8})ふらつきがある"), "足元がふらつく"},
            // 酸素は2リットルで続けて: "feed the oxygen"; のまま続けて is read right
            {Patterns.of("(?<=酸素は[0-9.]{1,4}(?:リットル|L))で続け"), "のまま続け"},
            // 肩で息をしている: "breathing in the shoulder"
            {Patterns.of("肩で息を(?=し|す)"), "肩を大きく動かして苦しそうに息を"},
            // 洗濯物を…戻してください: "change it"
            {Patterns.of("(?<=洗濯物[^。！!？?]{0,30}[てら]、?)戻して(?=ください|下さい|ね|。)"), "元の場所に戻して"},
            // この方は…食べ過ぎないようにしてください: "you do not eat much" (fix_1), "do not forget to eat a lot" (public model)
            {Patterns.of("(?<=(?:方|さん|利用者)[はがも][^。！!？?]{0,25})食べ過ぎないようにして(?=ください|下さい)"), "食べ過ぎさせないで"},
            // 勝手に薬を飲まないように注意して: "be careful not to take medicine yourself" (said to the carer)
            {Patterns.of("(?<=^|[、。])勝手に薬を飲まないように注意して"), "利用者さんが勝手に薬を飲まないように気をつけて"},
            // 話がかみ合いません: an unclear phrase; つじつまが合いません is read right
            {Patterns.of("話が(?:かみ|噛み)合(?=わ|い)"), "話のつじつまが合"},
            // OJT phrases (2026-12-31): 看護師に代わって (hand over to the nurse) was read as "speak in place of the nurse" on both models
            {Patterns.of("電話を((?:看護師|ナース|リーダー|主任|先輩|上司|医師|先生)(?:さん)?)に代わって(?=ください|下さい)"), "電話を$1に渡して"},
            {Patterns.of("(?<=(?:看護師|ナース|リーダー|主任|先輩|上司|医師|先生)(?:さん)?)に代わって(?=ください|下さい)"), "に答えてもらって"},
            // インスリンの前に: "before eating insulin"; インスリンを打つ前に is read right (reading round 7, 2026-12-29)
            {Patterns.of("(?<=インスリン)の前に(?!ある|あった|置)"), "を打つ前に"},
            // この方は糖尿病なので、甘いものは控えて: "please eat fewer sweets" (said to the carer); 食べさせないで is right
            {Patterns.of("(?<=(?:方|さん|利用者)は[^。！!？?]{0,15}ので、?)甘いもの([はを])控えて(?=ください|下さい|ね|ほしい|欲しい|もらえ|。|！|!|$)"), "甘いもの$1あまり食べさせないで"},
            // この薬を飲むと、ふらつくことがあります: "may fall and get angry"; 足元がふらつく is read right (with its hint)
            {Patterns.of("(?<=と、?|て、?)(?<!足元が)ふらつく(?=ことがあ|かもしれ|おそれ|可能性)"), "足元がふらつく"},
            // 目薬と塗り薬を間違えないで: "do not forget the eye drops and the ointment" (also for two people's medicines);
            // 取り違えないで with its hint is read right
            {Patterns.of("(?<=と[^。、！!？?うくすつぬむるたいだ]{1,20}を、?)間違えない(?=で|よう)"), "取り違えない"},
            // reading round 9 (2026-12-30): 佐藤さんを担当してください was read as "give Sato the responsibility"; の担当をして is read right
            {Patterns.of("(?<=さん|様|さま)を担当して(?=ください|下さい|ね|。|$)"), "の担当をして"},
            // 粉薬は…水で飲んでもらってください: "drink it" (said to the carer); 飲ませてください is read right.
            // Not when the person takes it alone or someone else takes it (自分, 一人, 本人, 家族 anywhere before)
            {Patterns.of("((?:^|[。！!？?])(?:(?!自分|自身|一人|ひとり|独り|本人|家族|ご家族)[^。！!？?])*?薬(?:(?!自分|自身|一人|ひとり|独り|本人|家族|ご家族)[^。！!？?]){0,20})飲んでもらってください"), "$1飲ませてください"},
            // 夜は眠れなかったのではなく、トイレが近かった: "the toilet was near"; said of the night or sleep, where the place is not meant
            {Patterns.of("((?:^|[。！!？?])(?![^。！!？?]*(?:部屋|席|便利|場所|階|ベッドの位置))[^。！!？?]{0,20}?(?:夜|眠|寝|最近|このところ)[^。！!？?]{0,20}?)トイレが近かった"), "$1何度もトイレに行きたくなった"},
            {Patterns.of("((?:^|[。！!？?])(?![^。！!？?]*(?:部屋|席|便利|場所|階|ベッドの位置))[^。！!？?]{0,20}?(?:夜|眠|寝|最近|このところ)[^。！!？?]{0,20}?)トイレが近くて"), "$1何度もトイレに行きたくなって"},
            {Patterns.of("((?:^|[。！!？?])(?![^。！!？?]*(?:部屋|席|便利|場所|階|ベッドの位置))[^。！!？?]{0,20}?(?:夜|眠|寝|最近|このところ)[^。！!？?]{0,20}?)トイレが近い"), "$1何度もトイレに行きたくなる"},
            // お風呂から出てください came out as "please take a bath" (reversed), 浴室から出て is right (own sentences, 2027-01-01)
            {Patterns.of("お?風呂場?から、?(?:上が|あが)り(?=ま|た[いくかが]|に|ながら|、)"), "浴室から出"},
            {Patterns.of("お?風呂場?から、?(?:上が|あが)っ(?=て|た)"), "浴室から出"},
            {Patterns.of("お?風呂場?から、?(?:上が|あが)る"), "浴室から出る"},
            {Patterns.of("お?風呂場?から、?出(?=て|ま|る|た|よう|ら)"), "浴室から出"},
            // ろうそくは、本物を使わないで: "do not use the real thing for the candle"
            {Patterns.of("(?<=^|[。、！!？?])([^、。！!？?はがをも]{1,8})は、?本物を使わ(?=ない|ず)"), "本物の$1は使わ"},
            // 折り返し電話してほしいそうです: "wants to call again"; もっとゆっくり話してほしいそうです: "wants to be called slowly"
            {Patterns.of("折り返し、?お?電話(?:を)?(?:し|かけ)(?=て(?:ほしい|欲しい))"), "こちらから電話をかけ直し"},
            {Patterns.of("(?<=(?:話し|しゃべっ|喋っ|言っ|説明し|教え)て(?:ほしい|欲しい))そうです(?=[。！!よ]|$|ので|が、)"), "と言っています"},
            {Patterns.of("(?<=^|[。、！!？?\\s])(?=(?:ゆっくり(?:と)?|大きな声で|大きい声で|はっきり(?:と)?)、?(?:話し|しゃべっ|喋っ|言っ|説明し)て(?:ほしい|欲しい)と言っています)"), "もう少し"},
            // お弁当を利用者さんに持たせました: "to a friend", ジュースを利用者さんに: "you carry it, to him"
            {Patterns.of("((?:保険証|診察券|お薬手帳|薬手帳|着替え(?:の服)?|替えの服|水筒|お?弁当|連絡帳|連絡ノート|上着|ハンカチ|ティッシュ|傘|(?:ハンド)?タオル|荷物|お?薬|飲み物|お茶|お水|ジュース|ブドウ糖|ぶどう糖|おやつ|お菓子|手袋|帽子|マスク|(?:眼鏡|めがね|メガネ)|補聴器|杖|ナースコール|リモコン|ぬいぐるみ|携帯|スマホ|財布|お金|鍵|カギ|名札|書類|手紙|メモ|ペン|クッション|ボール|スプーン|お?箸|コップ)を)、?利用者さんに持たせ"), "利用者さんに$1持たせ"},
            // 財布は預かれません: "my purse is not kept"
            {Patterns.of("(?<!お)預かれ(?=ません)"), "お預かりでき"},
            // 暖房をつけましょうか, 食器を下げましょうか: "will you"
            {Patterns.of("(?<=^|[。！!？?\\s]|そろそろ|そろそろ、|では、|じゃあ、)(?=(?:(?:暖房|冷房|エアコン|ヒーター|ストーブ|扇風機|電気毛布)を(?:つけ|付け)|(?:食器|お?皿|お?膳|お盆|コップ)を(?:下げ|片付け|片づけ)|(?:代わりに|かわりに)、?[^。、！!？?はが]{0,8}(?:書き|読み|やり|持ち|行き|押し)|もう(?:一|1)枚、?(?:毛布を|布団を)?(?:かけ|掛け))ましょうか(?!、?(?:一緒|いっしょ)))"), "私が"},
            // 手荒れがひどいです: "scratched"
            {Patterns.of("手荒れが、?ひどいです"), "手がひどく荒れています"},
            {Patterns.of("手荒れが、?ひどい(?=[。！!]|$|ので|から)"), "手がひどく荒れている"},
            {Patterns.of("手荒れが、?ひどく(?=なっ|なり|て)"), "手がひどく荒れるように"},
    };
    private static final Pattern BIRDS = Patterns.of("(?<![がはも]、)" + COUNT + "羽(が?(?=いま|いる|いた)|(?=[。！!？?]|$))");   // 六羽: "six chicks"; right as 6羽の鳥, wrong as 六羽の鳥

    /** //magi.534 一人で立たず、呼んでください: "please stand alone, call me"; 電気を消さず、そのままに: "turn off the light". 〜ないで、 is read right.
     *  Only before a request, and not words that end in ず (必ず, まず, 思わず, 相変わらず). ずに is read right as it is */
    private static final Pattern NOT_BUT_DO = Patterns.of("(?<!思わ|構わ|かまわ|問わ|関わら|かかわら|変わら|かわら|残ら|足ら|知ら|から|なら|おら|居ら|あら|あしから)"
            + "(?<=\\p{IsHan}[かがさたなばまらわ]|\\p{IsHan}[きぎちにびみりいじけげてでねべめれえ]|(?:動|触|起)[か-ん]{1,2}|(?:上|下)がら|(?:出|で)かけ|[寝出見着])ず(?:、|(?=呼|待|ナース|看護|スタッフ|私|わたし|介助))"
            + "(?=[^。！!？?]*(?:(?:くだ|下)さい|お願い|てね|でね)(?!ました|まし)(?:ね|よ)?(?:[。！!]|$))");

    /** before {@link #rewrite}, which puts 立たないで、待って in its own order */
    static String notButDo(String ja) { return ja.contains("ず") ? NOT_BUT_DO.matcher(ja).replaceAll("ないで、") : ja; }

    // 〜てもいいです: "I can ..." or "can I ...?" in 17 of 30 sentences, 〜てもいいですよ in 6, 〜てもかまいません in one (先に帰って); public model, 2026-12-27
    private static final Pattern YOU_MAY_NE = Patterns.of("(?:(?<=(?:て|[んい]で)も)(?<!くても|とっても|とても)|(?<=て|[飲読休]んで)(?<!くて|安心して|ゆっくりして))いい(?:です)?よ?(?=[。！!]|$)"),
            I_DO = Patterns.of("(?:私|僕|俺|わたし|ぼく|自分)(?:たち|達)?[はがも]");
    private static String youMay(String ja) {
        if (!ja.contains("いい")) return ja;
        StringBuilder out = new StringBuilder(ja.length() + 8);
        for (String s : ja.split("(?<=[。！!？?\\n])"))
            out.append(I_DO.matcher(s).find() ? s : YOU_MAY_NE.matcher(s).replaceAll(m -> {
                String before = s.substring(0, m.start());
                return before.endsWith("帰っても") || before.endsWith("帰って") ? "いいですよ" : before.endsWith("も") ? "かまいません" : "もかまいません";
            }));
        return out.toString();
    }

    private static final Pattern OUT_OF = Patterns.of("(部屋|居室|病室|玄関|施設|建物|家|食堂|ホール|トイレ|浴室|フロア|病棟)(?:から|を)(?:外[にへ])?(?:出て(?:行|い)か|出)ないで");
    private static final Pattern OUT_TO = Patterns.of("(廊下|ベランダ|庭|玄関|道路|部屋の外)([にへ])(?:出て(?:行|い)か|出)ないで");

    /** 黙って出て行かないで: "stay quiet and do not go", 黙って部屋を出ないで: "stay quiet, leave the room" */
    private static final Pattern SILENTLY = Patterns.of("(?:黙って|だまって)(?=[^。、！!？?]{0,10}(?:出|行か|帰ら|離れ|いなくなら|外出し)(?:て(?:行|い)か)?ないで)");

    /**
     * Not to go out of a room, for Nepali: 部屋から出て行かないでください came out as "leave the room, please do not", 廊下に出ないでください as "will perhaps
     * not go" (public model, 2026-12-27; the Windows version's rewrite::requests::do_not_leave). Said with 行かないで it is right. Only of places: not 電話に出ないで.
     */
    static String doNotLeave(String ja) {
        return ja.contains("ないで") ? OUT_TO.matcher(OUT_OF.matcher(SILENTLY.matcher(ja).replaceAll("何も言わずに")).replaceAll("$1から外へ行かないで")).replaceAll("$1$2行かないで") : ja;
    }

    // ドアの前には立たないようにして: "do not become one who may stand"; 薬を机の上に置いたままにしないで: "do not let them put it" (public model, 2026-12-28).
    // Only of things on a table or the floor: not 車いすに置いたままに, of a person.
    private static final Pattern NOT_IN_FRONT = Patterns.of("前には?立たないようにして(?=ください|下さい)"),
            LEFT_OUT = Patterns.of("((?:机|テーブル|台|棚|床|枕元|洗面台)(?:の上)?に)置いたままにしないで");

    static String forNepali(String ja) {
        ja = youMay(ja);
        if (ja.contains("立たないようにして")) ja = NOT_IN_FRONT.matcher(ja).replaceAll("前に立たないで");
        if (ja.contains("置いたままにしないで")) ja = LEFT_OUT.matcher(ja).replaceAll("$1出しっぱなしにしないで");
        // 酸素、2リットル流してます came out as "oxygen in plenty"
        if (ja.contains("酸素")) ja = OXYGEN_NOW.matcher(ja).replaceAll("酸素の流量は毎分$1リットルです");
        for (Object[] w : WORDS) ja = ((Pattern) w[0]).matcher(ja).replaceAll((String) w[1]);
        String all = ja;
        if (ja.contains("羽")) ja = BIRDS.matcher(ja).replaceAll(m -> (m.group(1).matches("[0-9０-９]+") ? m.group(1) : Long.toString(KanjiNumber.parse(m.group(1)))) + "羽の鳥"
                + (m.end() < all.length() && all.charAt(m.end()) == 'い' ? "が" : ""));
        String t = ja.contains("たまま") ? LEAVE.matcher(ja).replaceAll("ておいて") : ja;
        if (t.contains("」と言われ")) t = TOLD_BY.matcher(t).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + m.group(2) + "と" + m.group(1) + "が" + (m.group(3).equals("る") ? "言っています" : "言っていました")));
        if (t.contains("と言われる")) t = SAID.matcher(t).replaceAll("$1とご本人が言っています");
        if (t.contains("てもらう")) t = HAVE_DONE.matcher(t).replaceAll("$1るように頼みます");
        if (t.contains("ないようにして")) t = SO_THAT_NOT.matcher(t).replaceAll("ないで");
        return JaSubject.takesMedicine(t.contains("薬を") || t.contains("くすりを") || t.contains("クスリを") ? QUIT.matcher(t).replaceAll(m -> (m.group(1) == null ? "" : "自分の判断で、") + m.group(2) + "飲むのをやめ") : t);
    }

    // 立たないで待っていてください: "stand and wait" (Vietnamese), "wait without having put to stand" (Nepali); as two requests right in 13 of 13.
    // Not 一人で行かないで待って, 食べないで待って: right as they are, and "wait alone" in two
    private static final Pattern WAIT = Patterns.of("(?:(?<=まで)、)?(?<![にを]|人で|自分で|とりで|人では|自分では|とりでは)((?:(?:自分|一人|1人|１人|ひとり)では?、?)?(?:(?:ベッド|車(?:いす|イス|椅子)|椅子|いす|イス|布団|ふとん|ソファー?|トイレ|便座|便器|台|階段|そこ|ここ|席|床)から)?(?:勝手に|急に)?"
            + "(?:立た|立ち上がら|動か|降り|おり|下り|起き上がら|起き))ないで、?(?:そのまま|じっと)?、?"
            + "((?:(?:ここ|そこ)で|座って|横になって)?(?:待って(?:(?:い)?て)?(?:(?:(?:くだ|下)さい|もらえま(?:すか|せんか)|いただけま(?:すか|せんか)|頂けま(?:すか|せんか))|(?=ね?(?:[。！!]|$)))|お待ち(?:くだ|下)さい))(ね)?([。！!？?]|$)");

    // 待っていてもらえますか gets 立たないでください, too: 立たないでもらえますか came out as "could you stop there" (Vietnamese)
    private static String waitFirst(String ja) {
        return WAIT.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(m.group(2) + (m.group(3) == null ? "" : "ね") + (m.group(4).isEmpty() ? "。" : m.group(4))
                + m.group(1) + "ないで" + (m.group(2).endsWith("て") ? "" : "ください") + (m.group(3) == null ? "" : "ね") + "。"));
    }

    /** The text for the model; the text itself when nothing is asked this way. */
    static String rewrite(String ja) {
        ja = calls(ja);
        if (ja.contains("ないで") && ja.contains("待")) ja = waitFirst(ja);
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
