package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Pattern;

/**
 * Care words Whisper hears as everyday homophones, fixed where the context leaves one reading.
 * Device (magi.29, 2026-12-02): 「ベッドに移乗して」 came out as 「ベッドに異常して」 and 「車椅子からベッドに上をしてください」,
 * and was translated as "in an abnormal state". 移乗 (いじょう, moving a person between bed / wheelchair / toilet) is
 * the most frequent care verb and sounds like 異常 / 以上 / 移譲. A rewrite needs a place before it (ベッドに, 車椅子から)
 * or 介助 after it, a person before it (さんの) or を+する after it; 「以上です」「異常はありません」 are left alone.
 * Also 目薬 heard as 目にすり, and the same kind of care words: 介助 (解除), 清拭 (正式), 口腔 (航空), 誤嚥 (ご縁), 嚥下 (園芸),
 * 更衣 (行為), 端座位 (単座位), 摘便 (適便), 胃ろう (慰労), each only where the next word leaves the care reading.
 * Plain Java, stateless.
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
            // the same kind (care words whose reading is an everyday word), each only before a word that leaves
            // the care reading:
            // 介助 (かいじょ) heard as 解除: 食事解除 / 入浴の解除 (トイレのロック解除 is left alone: not adjacent)
            Pattern.compile("(食事|入浴|排泄|排せつ|歩行|移乗|移動|更衣|着替え|トイレ|口腔ケア|服薬|体位変換|起き上がり|立ち上がり|見守り)(の)?解除"),
            // 清拭 (せいしき) heard as 正式: 全身正式 / 正式をして / 正式介助 (正式に, 正式な are left alone)
            Pattern.compile("(全身|部分|陰部|背中の)?正式(?=を|し|介助|の介助|タオル)"),
            // 口腔 (こうくう) heard as 航空: 航空ケア / 航空内
            Pattern.compile("航空(?=ケア|内|清掃|体操|衛生)"),
            // 誤嚥 (ごえん) heard as ご縁: ご縁性肺炎 / ご縁に注意 / ご縁しやすい
            Pattern.compile("(ご縁|御縁|誤演|ゴエン)(?=性|に注意|に気をつけ|しない|しやす|して|した|しま|のリスク|の危険|予防|防止)"),
            // 嚥下 (えんげ) heard as 園芸: 園芸障害 / 園芸機能 / 園芸食
            Pattern.compile("園芸(?=障害|機能|困難|食|体操|訓練|評価|状態|力)"),
            // 更衣 (こうい) heard as 行為 / 好意: 行為介助 / 好意を手伝って
            Pattern.compile("(行為|好意|厚意|校医)(?=介助|の介助|を手伝)"),
            // 端座位 (たんざい) heard as 単座位, 摘便 (てきべん) as 適便 (neither is a word)
            Pattern.compile("単座位"),
            Pattern.compile("適便(?=を|し|介助|処置|の)"),
            // 胃ろう (いろう) heard as 慰労 / 遺漏: 慰労から栄養 / 慰労のチューブ
            Pattern.compile("(慰労|遺漏|胃廊)(?=から(栄養|注入)|の(管|チューブ|交換|周囲|ケア)|チューブ|カテーテル|栄養|注入)"),
            // cooking with the residents (device magi.86, spices said aloud): Whisper wrote names that are no
            // words, so they are replaced wherever they appear
            Pattern.compile("キャパティ"),
            Pattern.compile("カーメリック|カーメリク|ターメリク"),
            Pattern.compile("シリパウダー"),
            // 夕食後 (ゆうしょくご) heard as 有職後 / 優食後 (device magi.91: 夕食後のお薬 -> 有職後のお届け)
            Pattern.compile("(有職|優食|夕職|有色|遊食)(?=後|前)"),
            // the lift (リフト) heard as リュフト, not a word (device magi.98: リュフトが動いてますよ)
            Pattern.compile("リュフト"),
            // ベット is the common spoken form of ベッド (bed); written as the word itself so the glossary matches
            Pattern.compile("ベット(?=に|で|を|から|の|へ|が|は|柵|上|横|サイド|周り)"),
            // frequent in the test recordings (none of these is a word where it is replaced):
            // ネパール後 / ベトナムゴ (語), 本役アプリ (翻訳), 食語 (食後), 二条飲んで (錠), 両金 (料金), もしわけ (申し訳)
            Pattern.compile("(ネパール|ベトナム|ネパル)(?:後|ゴ|ご)(?=の|を|が|は|も|で|に|と|、|。|版|翻訳|$)"),
            Pattern.compile("本役(?=アプリ|機|する|して|した|され|ソフト|ツール|結果|エンジン)"),
            Pattern.compile("食語"),
            Pattern.compile("([0-9０-９一二三四五六七八九十百千])(?:条|常|情|上|場|致|状)(?=ずつ|を?飲|を?服用|を?複用|を?含用)"),
            Pattern.compile("両金|両筋"),
            Pattern.compile("もしわけ(?=あり|ござい|ない|なか)"),
            // 午前 heard as 、前 before a time (明日の会議は、前10時から)
            Pattern.compile("(?:[、,]\\s*)前(?=[0-9０-９一二三四五六七八九十]+時)"),
            // 気温 heard as 基本 before a temperature, 書類 as 処理 before 〜に渡して
            Pattern.compile("基本(?=は?[0-9０-９一二三四五六七八九十マイナス-]+度)"),
            Pattern.compile("処理(?=を[^。、]{1,12}に(?:渡|届け|出し|提出))"),
            // second test set (correction_dict_candidates): forms that are no word where they are replaced
            Pattern.compile("雪の(?=電車|バス|新幹線|便|飛行機|特急)"),          // 東京雪の電車 (行きの)
            Pattern.compile("分後とに"),                                          // 3分後とに (ごとに)
            Pattern.compile("(?:起温|記音|基温)(?=は)"),                          // 今日の起温は (気温)
            Pattern.compile("(?:万号|盤号|版号|半号)(?=は)"),                     // 万号は12番 / 部屋盤号は (番号)
            Pattern.compile("([0-9０-９])号(?:出|質|失)"),                        // 101号出 (号室)
            Pattern.compile("(?:含用|複用)(?=して|する|し)"),                     // 一錠を含用して (服用)
            Pattern.compile("ゲネツ(?:材|剤|ざい)"),                              // 解熱剤
            Pattern.compile("構成物質(?=は?、?(?:食[後前物]|植物に|一日|毎食)|を(?:飲|服用))"),  // 抗生物質 (medicine context)
            Pattern.compile("本訳"),                                              // 翻訳
            Pattern.compile("チーズ(?=アプリ)"),                                  // 地図アプリ
            Pattern.compile("(?<![0-9０-９])5(?:個|号)\\s?(?=[0-9０-９]{1,2}時)"),  // 5個3時 / 5号1時 (午後)
            // room number read digit by digit: 8例8号室 / 3.05室 (例=れい=0)
            Pattern.compile("(?<=番号は、?)([1-9])(?:例|令|礼|零|れい|レイ)、?([1-9])号室"),
            Pattern.compile("(?<=番号は、?)([1-9])\\.0([1-9])号?室"),
            // magi.107: question words, 行き/駅, 先生, 正午, kana times, counts, 食後, 一錠, quoted word
            Pattern.compile("(?<=(?:車|バス|便)は、?)(?:あいつ|いつ|一|つ|継ぎ|ツニー)に?(?=出ますか|でますか)"),  // 電車はいつに出ますか (何時に)
            Pattern.compile("(?:勇気|イキ|行機)の(?=電車|バス|新幹線)"),  // 勇気の電車 (行きの)
            Pattern.compile("(?:生き|期|決|エキ)(?=までの道)"),  // 先大生きまでの道 (駅)
            Pattern.compile("(?:のお|の)?(?:視線性|季節性)(?=に|は|が|を|へ)"),  // 移動へまさる視線性に (先生)
            Pattern.compile("(?<=(?:予約|会議|到着|飛行機)は、?\\s?)(?:生徒|総合|商務|少々|商語|生後|証拠|しょうご)(?=で|に|から)"),  // 予約は生徒で (正午)
            Pattern.compile("お前(?=くじ|[0-9０-９]{1,2}時)"),  // お前くじ (午前)
            Pattern.compile("(?<=は|夕方|午前|午後|朝)くじ(?=半|に|から|です|まで)"),  // 時間はくじです
            Pattern.compile("(?<=は|夕方|午前|午後|朝)ごじ(?=半|に|から|です|まで)"),  // 夕方ごじに
            Pattern.compile("(?<=数量は)いっこ"),  // 数量はいっこ
            Pattern.compile("(?<=数量は)(?:発壊|発雇)"),  // 数量は発壊
            Pattern.compile("(?:食物|植物)に(?=[^。]{0,6}(?:飲|塗|服用|含用))"),  // 食物に塗って (食後に)
            Pattern.compile("一(?:致|情|常)(?=を?(?:服用|含用|飲))"),  // 一致を含用 (一錠)
            Pattern.compile("(?<=語で、?)([^「」、。]{1,12}?)は(?=(?:何|なん)と言いますか)"),  // 語でこんにちははなんと (quote the word)
            Pattern.compile("は、?\\s*スカン性(?=し)"),  // は、スカン性しましたか (いつ完成)
            // magi.111 (device 22:10): お先に失礼します heard as お尻にセスマース / で、付近性します (no words)
            Pattern.compile("^で、?(?=付近性します)"),
            Pattern.compile("(?:お尻に|お先に)?(?:セスマース|セスマス|付近性します)"),
            // magi.112: daily set phrases shortened by fast speech, only forms that are no words
            Pattern.compile("(お疲れ|おつかれ)さ(?:ま|ん)?ました"),  // おつかれさました (no word)
            Pattern.compile("(?<!お)おねがします|お願います"),  // おねがします / お願います (no word)
            Pattern.compile("ありがと(?:う)?ござ(?:い)?ます(?<!ありがとうございます)"),  // ありがとござます (no word)
            Pattern.compile("しつれします|失礼ます"),  // しつれします (no word)
            // magi.113: casual speech in the device logs, only forms that are no words
            Pattern.compile("こりゃさい"),  // こりゃさい (no word)
            Pattern.compile("(づら|にく)こな(?=っ|る|い)"),  // やりづらこなってきてる (no word)
            Pattern.compile("つめかく(?=な)"),  // つめかくないよ (no word)
            // magi.114: general set phrases, only forms that are no words
            Pattern.compile("(?:申し訳|もしわけ)ござ(?:い)?ません"),  // 申し訳ござません (no word)
            Pattern.compile("ありがと(?:う)?ござ(?:い)?ました(?<!ありがとうございました)"),  // ありがとござました (no word)
            Pattern.compile("長食後"),  // 長食後 (no word)
            Pattern.compile("貸し困りました"),  // 貸し困りました (no word)
            // magi.122: onomatopoeia, care words and office goods heard as other kanji, only forms that are no words
            Pattern.compile("癌々"),  // ガンガン痛い -> 癌々痛い
            Pattern.compile("比例比例"),  // ヒリヒリ
            Pattern.compile("向か向か"),  // ムカムカ
            Pattern.compile("傘々"),  // カサカサ
            Pattern.compile("放置キス"),  // ホッチキス
            Pattern.compile("焼きん|野菌"),  // 夜勤
            Pattern.compile("乳欲"),  // 入浴
            Pattern.compile("(朝食|昼食|夕食|主食|副食|ご飯|水分)(は|を|も)?善良"),  // 全量 heard as 善良
            Pattern.compile("就職(?=(?:は|を|も)?(?:全量|半量|[0-9０-９一二三四五六七八九十]割|完食|摂取))"),  // 主食
            Pattern.compile("耳の友達"),  // 耳の遠い人たち
            // magi.138 (device magi.137 13:26, said 「車椅子を介助して」): 車椅子 written in kana went to PLaMo as
            // クルマイス (-> कुलिया बेड), and 介助 after a care thing came out as 解除 (-> हटाएर, "remove": the opposite)
            Pattern.compile("クルマイス|くるまいす|クルマ椅子|くるま椅子|車イス|車いす"),
            Pattern.compile("(車椅子|ストレッチャー|入浴|お風呂|シャワー|着脱|移動|排便|排尿)(を|の)?解除(?=し|す|さ|を|お願い|、|。|$)"),
            // magi.153 (device magi.150 18:38, said 「入浴室へお連れして…入浴の介助をします」): 入浴 heard as ニューヨーク by
            // Whisper and Gemini; only with 室 or a care noun after it (a real New York is not followed by those)
            Pattern.compile("ニューヨーク(?=室|の(?:介助|解除|会場|準備|時間))"),
            // 介助をします heard as 会場をします / 解除をします after a care word (会場を+する is no phrase)
            Pattern.compile("(入浴|食事|排泄|移乗|更衣|着替え|トイレ)の(会場|解除)を(?=し|す|さ|お願い)"),
            // magi.172 (device logs): 居室 (きょしつ, the resident's room) heard as 今日室, no word (教室 only in a care phrase frame: CareFrameFix, magi.173)
            Pattern.compile("今日室(?!温|内|外|長)"),   //今日、室温 / 室内 written together
            // magi.203 (device 12-08 16:26-16:27): 勤務 heard as 金無 / 金ム before a duty word (no word there), then sent
            // to PLaMo as a name (金無交代 -> किनामु बदल्ने); 届 heard as と時計 after シフト (金ムシフトと時計を提出)
            Pattern.compile("(?:金無|金ム|金む|キンム|筋務|勤無)(?=交代|変更|シフト|表|時間|形態|届|日|地)"),
            Pattern.compile("(?<=シフト|変更|休暇|欠勤)と?(?:時計|とけい|トケイ)(?=を?(?:提出|出し|お願い))"),
            // magi.210 (settings test 12-09 02:37, the two the rules missed): 「おむつ交換の解除をお願いします」 (介助) and
            // 褥瘡 written in kana (じょくそう: Whisper rarely knows the kanji; the glossary has 褥瘡 only)
            Pattern.compile("(おむつ交換|オムツ交換|おむつ|オムツ|清拭|体位変換|洗髪|整容|口腔ケア)(の)?解除(?=を|し|す|さ|お願い|、|。|$)"),
            Pattern.compile("じょくそう|ジョクソウ|褥そう|じょく瘡"),
            // magi.212 (device 12-09 04:26, said 「…ベッドに移乗してください」): Gemini 「ベッド2上して」 (に as 2, 移乗 as 上),
            // Whisper 「ベッドに上乗せください」; neither is a phrase after a bed or a chair
            //magi.232 (device 12-10 09:41:41, said 「伊藤さんをベッドに移乗してください」): Whisper 「ベットに上して」 at -0.31,
            //translated as उठाउनुहोस् (lift up); 「上して」 is no verb form (上げて is)
            Pattern.compile(PLACE + "(?:[2２]|に|へ)上(?=し|す|さ)"),
            Pattern.compile(PLACE + "(に|へ)上乗せ(?:して)?(?=ください|お願い)"),
            // magi.211 (device magi.172 08:18:00): two requests heard without the full stop between them
            // (…誘導してくださいその後田中さんを…): the translation of the joined sentence lost its form
            Pattern.compile("(ください|します|しました)(?=その後|それから)"),
            // magi.232 (device 12-10 09:42-09:51, Ken's care sentences, Whisper):
            // 「リフトを使ってペットに移動してください」 -> लिफ्ट प्रयोग गरेर पाल्तु जनावरलाई (a pet) सार्नुहोस्
            Pattern.compile("ペット(?=(?:に|へ)(?:移動|移乗|寝|戻|座|横|上)|から(?:車|移|起)|柵|上で)"),
            // 「…確認できれば入出します」 (入室) -> भित्र पस्नुहोस् वा बाहिर निस्कनुहोस् (enter or leave); 入出 alone is no word
            Pattern.compile("入出(?!金|庫|国|力|荷|港|場|口|管|門|者|記録)"),
            // 「ノックは3回行い様相3秒確認します」 (様子を3秒)
            Pattern.compile("様相を?(?=[0-9０-９一二三四五六七八九十]+秒)"),
            // 「車い水」 (車いす)
            Pattern.compile("車[いイ]水"),
            // 「イマニチュードの地方を使って」 (ユマニチュードの技法), translated इमानिट्युडको क्षेत्र (region)
            Pattern.compile("イマニチュード|ユマニチュウド"),
            Pattern.compile("(?<=ユマニチュードの)地方(?=を)"),
            // magi.233 (Ken's table of the 12-10 recordings): 「今に移動の技法」「今に中止の技法」 (ユマニチュードの技法)
            Pattern.compile("(?:今に|いまに)(?:移動|中止|チュード|ニチュード)?の技法"),
            // 「リュフトを使ってベッドに動してください」 (リフト, 移動して): に+動して is no phrase
            Pattern.compile("リュフト"),
            Pattern.compile(PLACE + "(に|へ)動(?=し|す|さ)"),
            // 「前の5人式に引きずられます」 (誤認識, ごにんしき)
            Pattern.compile("[5５五]人式"),
            // 「1人用の商工テーブル」 (昇降テーブル, a height-adjustable table; Ken's table, 10:00:38)
            Pattern.compile("商工(?=テーブル|台|机)"),
            // magi.237 (device 12-10 12:06:18, Whisper chosen on a tie): 「物価高等や燃料高等」 (高騰, a price rise)
            Pattern.compile("(?<=物価|燃料|価格|原油|地価|電気代|ガソリン)高等"),
    };
    private static final String[] TO = {"$1$2移乗", "$1$2移乗を", "移乗$2", "$1の移乗を", "移乗を", "目薬",
            "$1$2介助", "$1清拭", "口腔", "誤嚥", "嚥下", "更衣", "端座位", "摘便", "胃ろう",
            "チャパティ", "ターメリック", "チリパウダー", "夕食", "リフト", "ベッド",
            "$1語", "翻訳", "食後", "$1錠", "料金", "申し訳", "午前", "気温", "書類",
            "行きの", "分ごとに", "気温", "番号", "$1号室", "服用", "解熱剤", "抗生物質", "翻訳", "地図", "午後",
            "$10$2号室", "$10$2号室",
            "何時に", "行きの", "駅", "先生", "正午", "午前", "9時", "5時", "1個", "8個", "食後に", "一錠", "「$1」は", "はいつ完成",
            "では、", "お先に失礼します",
            "$1様でした", "お願いします", "ありがとうございます", "失礼します",
            "ください", "$1くな", "冷たく",
            "申し訳ございません", "ありがとうございました", "朝食後", "かしこまりました",
            "ガンガン", "ヒリヒリ", "ムカムカ", "カサカサ", "ホッチキス", "夜勤", "入浴", "$1$2全量", "主食", "耳の遠い人たち",
            "車椅子", "$1$2介助",
            "入浴", "$1の介助を", "居室",
            "勤務", "届",
            "$1$2介助", "褥瘡",
            "$1に移乗", "$1$2移乗して", "$1。",
            "ベッド", "入室", "様子を", "車椅子", "ユマニチュード", "技法",
            "ユマニチュードの技法", "リフト", "$1$2移動", "誤認識", "昇降", "高騰"};

    /** the rules here, then the care phrase frames (magi.173, CareFrameFix) */
    /**
     * magi.203: Whisper's caption tags inside real speech: a speaker or a sound in brackets before or between the words
     * (device 12-08: 「(人)ありがとうございます」「(徳島新聞社) 11日どっちに…(知事) 先に…」「お寿司を…(バクの音)」), learnt
     * from subtitles; nobody speaks brackets. Removed only when words are left (a tag alone is judged as before).
     */
    public static String stripCaptionTags(String text) {
        if (text == null || (text.indexOf('(') < 0 && text.indexOf('（') < 0)) return text;
        String out = CAPTION_TAG.matcher(text).replaceAll(" ").replaceAll("\\s{2,}", " ").trim();
        int letters = 0;
        for (int i = 0; i < out.length(); i++) if (Character.isLetter(out.charAt(i))) letters++;
        return letters >= 2 ? out : text;
    }

    private static final java.util.regex.Pattern CAPTION_TAG = java.util.regex.Pattern.compile("[(（][^()（）\\n]{1,10}[)）]");

    public static String fix(String ja) { return CareFrameFix.fix(fixRules(ja), null); }

    /** the rules here only (Recognizer logs the frame changes apart) */
    public static String fixRules(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        //desk check magi.203: here, so the recent texts kept for Whisper's next prompt (fix(), rememberJa) lose the tags
        //too: a 「(知事)」 left in the prompt invites more tags
        String out = stripCaptionTags(ja);
        for (int i = 0; i < FROM.length; i++) out = FROM[i].matcher(out).replaceAll(TO[i]);   // an unmatched group is empty
        return out;
    }
}
