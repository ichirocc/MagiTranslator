package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Cleans Japanese input (often ASR output) before MT. Pure Java, no Android dependency. */
public final class JaNormalizer {
    // Spoken fillers. Only removed when followed by a pause mark, so "あの人" is kept.
    // うん (= yes) and なんか (= something / somehow) carry meaning and are never removed.
    private static final Pattern FILLERS = Patterns.of(
            "(?:^|(?<=[、。！？\\s]))(?:えーっと|ええっと|えっと|えーと|ええと|えー|あのー|あのう|あの|そのー|まあ|うーん|んー)[、,\\s]+");
    private static final Pattern LONG_MARKS = Patterns.of("[ー〜~]{2,}");
    // a wave dash after kana is a drawn-out sound (あ〜, え〜, そうですね〜), written ー; the model copied it as
    // "~" into the Nepali (आ~, उ~न्न) and did not see えー as the filler it is
    private static final Pattern WAVE_AFTER_KANA = Patterns.of("(?<=[ぁ-んァ-ヶー])[〜~]");
    private static final Pattern SPACES = Patterns.of("[\\s\\u3000]+");
    // speech recognition writes ?? for a stretch it could not read (南 ?? 村); the model copied it into the
    // translation (दक्षिण??). Only a free-standing run (space or start before it), so えっ？？本当 stays
    private static final Pattern UNREAD = Patterns.of("(?:^|\\s+)[?？]{2,}(?=\\s|[、。]|$)");
    private static final Pattern ONLY_PUNCT = Patterns.of("[、。！？,.\\s]");

    private JaNormalizer() {}

    /** The ?? speech recognition writes for an unread stretch, dropped (the ja->vi path does not normalize). */
    public static String dropUnread(String text) {
        return text == null ? "" : UNREAD.matcher(text).replaceAll("").trim();
    }

    public static String normalize(String text) {
        return text == null ? "" : MagiText.pick("norm", () -> normalizeJava(text), text);
    }

    private static String normalizeJava(String text) {
        String t = Normalizer.normalize(text, Normalizer.Form.NFKC);
        // NFKC turns "。" into itself but "！？" into ASCII; restore them first so that the filler rule
        // (which looks behind for 、。！？) and the segmenter both see the Japanese marks
        t = t.replace("!", "！").replace("?", "？");
        t = WAVE_AFTER_KANA.matcher(t).replaceAll("ー");
        t = UNREAD.matcher(t).replaceAll("");
        t = FILLERS.matcher(t).replaceAll("");
        t = LONG_MARKS.matcher(t).replaceAll("ー");
        t = SPACES.matcher(t).replaceAll(" ").trim();
        t = KanjiNumber.toDigits(JaAmounts.toDigits(t));
        // Only fillers / punctuation: there is nothing to translate. Returning the raw input here would
        // feed the filler itself to the NMT, so an empty string is returned instead.
        return ONLY_PUNCT.matcher(t).replaceAll("").isEmpty() ? "" : t;
    }

    /**
     * Older and literary forms rewritten in today's Japanese, for the text the model reads (the model was
     * trained on modern written text): お出でだ read as "came" (the sick father "is sleeping" became "I slept and
     * came"), 頂戴 / なすって / 〜たまえ / 〜ぬ / 居る were misread too. Only forms with one modern reading.
     */
    public static String modernize(String ja) {
        return ja == null || ja.isEmpty() ? "" : MagiText.pick("modern", () -> modernizeJava(ja), ja);
    }

    private static String modernizeJava(String ja) {
        String t = ja;
        //compiled once: replaceAll compiled the ~150 patterns on every call (about 170 KB of garbage per sentence)
        for (int i = 0; i < MODERN_P.length; i++) t = MODERN_P[i].matcher(t).replaceAll(MODERN[i][1]);
        return t;
    }
    private static final java.util.regex.Pattern[] MODERN_P;

    /** Where かむ in hiragana is to bite or to chew: not つかむ, はにかむ, 鼻をかむ, それでかまない (I do not mind). */
    private static final String BITE = "(?<=^|[をはがくりに、。！？!?\\s「]|[っんりぐゃ]と|[^で]も|[歯左右側口方う奥]で)(?<!なんと)(?<!鼻[をもはが])(?<!はな[をもは])(?<!はに)";
    private static final String[][] MODERN = {
            // Shinshu (Nagano) dialect, for the model only (the shown text keeps the words): read in the standard
            // sense these turn the meaning around (せつない "sad", えらい "great", こわい "scary", おやす "sleep")
            {"ぶちゃっといて", "捨てておいて"}, {"ぶちゃっ(?=て|た)", "捨て"}, {"ぶちゃる", "捨てる"},
            {"(?<![ぁ-ゖ&&[^れのをはがもにでとっ]])かたしとい(?=て|た)", "片付けておい"}, {"(?<![ぁ-ゖ&&[^れのをはがもにでとっ]])かたし(?=て|た|ます)", "片付け"}, {"(?<![ぁ-ゖ&&[^れのをはがもにでとっ]])かたす(?=[。！？、よね]|$)", "片付ける"},
            {"ずくなし", "怠け者"}, {"(?:(?<![ぁ-ゖ&&[^れのをはがにでとっ]])(?<![気近片色根勘子力腕金得算談意知柄])|(?<=なんだか|なんか))ずく(?=が|を|の|も|は|出)", "やる気"},
            // かじる: to scratch (Nagano), read as to bite
            {"(?<=(?:爪|つめ)で|(?:傷口?|背中|頭|腕|足|かさぶた|皮膚)を)かじっ(?=ちゃ|て|た)", "掻い"}, {"(?<=(?:爪|つめ)で|(?:傷口?|背中|頭|腕|足|かさぶた|皮膚)を)かじる", "掻く"}, {"(?<=(?:爪|つめ)で|(?:傷口?|背中|頭|腕|足|かさぶた|皮膚)を)かじら(?=な|ず)", "掻か"}, {"(?<=(?:爪|つめ)で|(?:傷口?|背中|頭|腕|足|かさぶた|皮膚)を)かじり(?=ま|た)", "掻き"},
            {"(?<![\\p{IsHan}ぁ-ゖ])ごし(?:たい|た|てー)(?=[。！？、わよねな…]|$)", "疲れた"},
            {"しょんない", "仕方ない"},
            {"(?<=(?:体|からだ|息|胸|腰|足|腹|背中)(?:が|は|も)?)せつな(?=い|く|かっ)", "苦し"},
            {"(?<=(?:今日|きょう|体|からだ|仕事|もう|あー|ああ)(?:は|が|も)?、?)えら(?=い|く|かっ)", "しんど"},
            {"(?<=(?:肉|ご飯|ごはん|お米|米|餅|もち|野菜|大根|パン|麺|ご飯粒)(?:は|が|も)?(?:ちょっと|少し|すごく)?)こわ(?=い|く|かっ)", "硬"},
            {"(?<=(?:テレビ|電気|ラジオ|機械|エンジン|ストーブ|スイッチ|火|仕事)(?:を|は)?)おやし(?=て|た|ます|とい)", "止め"},
            {"(?<=(?:テレビ|電気|ラジオ|機械|エンジン|ストーブ|スイッチ|火|仕事)(?:を|は)?)おやす(?=[。！？、よね]|$)", "止める"},
            // slang of the 1970s-2010s, for the model only; read word by word they come out as cancer (ガン見),
            // a dog (ワンチャン), gods and salt (神対応 / 塩対応), knives (キレる)
            {"ドタキャン", "直前のキャンセル"}, {"ガン見", "じっと見"}, {"ガン無視", "完全に無視"},
            {"テンパっ", "焦っ"}, {"テンパる", "焦る"},
            {"ムカつい(?=て|た)", "腹が立っ"}, {"ムカつく", "腹が立つ"},
            {"ググっ", "検索し"}, {"ググる", "検索する"},
            {"ディスっ", "けなし"}, {"ディスる", "けなす"},
            // 薬がキレて, 電池がキレた, 頭がキレる: 切れる, not angry
            {"(?<=[頭薬息糸紐酒筋線庫池電限果素滴]が|(?:時間|ガス|インスリン)が|頭の)キレ(?=[てたるなそまち])", "切れ"},
            {"(?<![ァ-ヶー])(?:ブチ)?キレ(?=た|て)", "怒っ"}, {"(?<![ァ-ヶー])キレる", "怒る"}, {"(?<![ァ-ヶー])キレちゃ", "怒っちゃ"},
            {"ワンチャン(?=ある|あり|いける|行ける|、)", "もしかしたら"},
            {"神対応", "とても親切な対応"}, {"塩対応", "冷たい対応"},
            {"空気(?:を)?読め(?=ない|ねえ|よ)", "雰囲気を察せ"},
            {"(?<![ァ-ヶ])イケメン", "かっこいい男性"}, {"イケてる", "かっこいい"},
            {"キモい", "気持ち悪い"}, {"(?<![ぁ-ゖ&&[^れのをはがもにでとっ]])うざい(?!ま)", "うっとうしい"},
            {"マジで", "本当に"}, {"ガチで", "本気で"}, {"びみょー", "微妙"},
            {"ドンマイ", "気にしないで"}, {"チョベリバ", "最悪"}, {"チョベリグ", "最高"},
            {"バッチグー", "完璧"}, {"ナウい", "今風の"}, {"リア充", "充実した生活の人"},
            {"パリピ", "パーティー好きの人"}, {"ジモティー", "地元の人"}, {"ダサい", "かっこ悪い"},
            // magi.122: body-feeling onomatopoeia, wasei-eigo and idioms, for the model only; read word by word
            // テンション is "stress", 首になる "the neck is cut", 腹が立つ "the belly stands up"
            {"(?:ガンガン|がんがん)(?:と)?(?=痛)", "ひどく"}, {"(?<=頭が)(?:ガンガン|がんがん)する", "ひどく痛む"}, {"(?<=頭が)(?:ガンガン|がんがん)します", "ひどく痛みます"},
            {"(?:胸|胃|お腹|おなか|むね|気持ち)(?:が|は)?(少し|ちょっと|すごく)?(?:ムカムカ|むかむか)(?=する|し)", "$1吐き気が"},   // 胃が吐き気がします was read as an upset stomach
            {"(?:頭|あたま)(?:が|は)?(少し|ちょっと|すごく)?(?:フラフラ|クラクラ|ふらふら|くらくら)(?=する|して|します|した)", "$1めまいが"},
            {"(?<!を|を、|こち|こっち|そこら)(?:フラフラ|クラクラ|ふらふら|くらくら)(?=する|して|します|した)", "めまいが"},   // 廊下をふらふらしています: walks about
            {"(?:カサカサ|かさかさ)(?=して|し|する)", "乾燥"},
            // 膝がガクガクします: read as "hurts badly"; お腹がゆるい: read as a loose belly
            {"(?:ガクガク|がくがく)し(?=ます|まし|て|た)", "震え"}, {"(?:ガクガク|がくがく)する", "震える"}, {"(?<=膝が|ひざが|足が|脚が)(?:ガクガク|がくがく)(?:です|だ)(?=[。！よねけ、]|$)", "震えています"},
            {"(?:お腹|おなか|腹)(が|は|も)(少し|ちょっと|とても)?(?:緩|ゆる)(?=い|く|か)", "便$1$2ゆる"},
            {"(?:パンパン|ぱんぱん)に(?=むく|浮腫|腫|はれ|張)", "ひどく"},
            {"(?<=(?:足|脚|ふくらはぎ|むくみ)(?:が|は)?)(?:パンパン|ぱんぱん)", "ひどくむくんだ状態"},
            {"(?<=(?:お腹|おなか|腹)(?:が|は)?)(?:パンパン|ぱんぱん)", "ひどく張った状態"},
            {"テンション(?:が)?(?:高|たか)(?=い|く|かっ)", "元気が良"}, {"テンション(?:が)?(?:低|ひく)(?=い|く|かっ)", "元気がな"},
            {"テンション(?:が)?(?:上が|あが)(?=っ|る|ら|り)", "気分が上が"}, {"テンション(?:が)?(?:下が|さが)(?=っ|る|ら|り)", "気分が下が"},
            {"(?<![ァ-ヶー])テンション(?![ァ-ヶー])", "気分"}, {"マイペース", "自分のペース"}, {"クレーム(?!ブリュ|・)", "苦情"},
            {"首にな(?=っ|る|り|ら)", "解雇にな"}, {"首にされ", "解雇され"}, {"首を切られ", "解雇され"}, {"首を切る", "解雇する"},
            {"腹が立っ", "怒っ"}, {"腹が立つ", "怒る"}, {"腹黒い", "意地が悪い"}, {"腹を割って", "本音で"},
            {"顔が広い", "知り合いが多い"}, {"(?<!から|より|窓|布団|外に)顔を出して", "立ち寄って"}, {"(?<!から|より|窓|布団|外に)顔を出す", "立ち寄る"}, {"(?<!から|より|窓|布団|外に)顔を出しま", "立ち寄りま"},
            {"手が離せな(?=い|く|かっ)", "忙しくて対応できな"}, {"手が離せませ(?=ん)", "忙しくて対応できませ"}, {"(?<![右左両片]|[右左]の)手を貸して", "手伝って"}, {"(?<![右左両片]|[右左]の)手を貸す", "手伝う"},
            {"耳が遠(?=い|く|かっ)", "耳がよく聞こえな"},
            {"油を売っ", "さぼっ"}, {"油を売る", "さぼる"},
            // words written half in kana (交ぜ書き, as speech recognition and newspapers write kanji outside the common list):
            // こん身 / 誤えん / 吸たん / 失きん were read as other words (吸たん came out as "change the urine"). The kanji;
            // a word starting with kana only after a particle or a non-kana (から致します is not ら致)
            {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])こん身", "渾身"}, {"誤えん", "誤嚥"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])えん下(?![さろりが])", "嚥下"}, {"(?<=脳|心筋)こうそく", "梗塞"}, {"褥そう", "褥瘡"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])じょくそう", "褥瘡"},
            {"浮しゅ", "浮腫"}, {"骨そしょう症", "骨粗鬆症"}, {"吸たん", "吸痰"}, {"喀たん", "喀痰"}, {"失きん", "失禁"}, {"拘しゅく", "拘縮"}, {"脱きゅう", "脱臼"}, {"打ぼく", "打撲"},
            {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])おう吐", "嘔吐"}, {"嘔と", "嘔吐"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])とう痛(?![みいくかむめ])", "疼痛"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])そう痒(?![いくかみ])", "瘙痒"}, {"進ちょく", "進捗"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])ひっ迫", "逼迫"},
            {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])ばん回(?!数)", "挽回"}, {"改ざん", "改竄"}, {"漏えい", "漏洩"}, {"破たん", "破綻"}, {"隠ぺい", "隠蔽"}, {"危ぐ", "危惧"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])ら致", "拉致"},
            {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])ねつ造", "捏造"}, {"(?<![ぁ-ゖ&&[^のをはがもにでとへや]])けん引", "牽引"}, {"覚せい剤", "覚醒剤"}, {"誘かい", "誘拐"}, {"補てん", "補填"},
            {"(?<=うとしたら、?)(?:止めて|とめて)(?=ください|下さい|ね)", "制止して"},
            {"猫の手も借りたいほど", "とても"}, {"猫の手も借りたい", "人手が足りない"},
            // proverbs, in kanji or in the kana speech recognition writes: word by word they came out as gods and curses,
            // a monkey falling from a tree, three years on a stone, or the sound alone (さわらぬ神にたたりなし)
            {"(?:触|さわ)らぬ(?:神|かみ)に(?:祟|たた)り(?:なし|無し)", "余計なことに関わらなければ災いは起きない"},
            {"(?:急|いそ)がば(?:回|まわ)れ", "急ぐときほど遠回りでも確かな方法がよい"},
            {"(?:猿|さる)も(?:木|き)から(?:落|お)ちる", "上手な人でも失敗することがある"},
            {"(?:石|いし)の(?:上|うえ)にも(?:三|3|３|さん)(?:年|ねん)", "我慢して続ければいつか報われる"},
            {"(?:転|ころ)ばぬ(?:先|さき)の(?:杖|つえ)", "失敗しないように前もって用心すること"},
            {"(?<=(?:チーム|みんな|皆|人|仲間|他の人)の)足を引っ張って", "邪魔をして"}, {"(?<=(?:チーム|みんな|皆|人|仲間|他の人)の)足を引っ張る", "邪魔をする"},
            // いまだによく眠れません, からだによい, お風呂はまだで。 are no dialect
            {"(?<!いま|から|は|未|今)だに(?:よ(?=[ぇえー。！？!?、\\s]|$)|(?=[。！？、]|ね(?:[ぇえー。！？!?、\\s]|$)|$))", "だよ"}, {"(?<!ま|た|む|は|から|あい)だで(?=[。！？]|$)", "だから"},
            {"(?<!いた)ずら(?=[。！？]|$)", "でしょう"},
            {"てお出で?です", "ていらっしゃいます"}, {"てお出で?だ", "ていらっしゃる"},   // also written お出だ
            {"お出でです", "いらっしゃいます"}, {"お出でだ", "いらっしゃる"},
            {"て頂戴(?=[。！？、]|$)", "てください"},
            {"(?<=[壁床柵]に|シーツに|布団に|すりに|便を|うんちを)なすっ(?=[てた])", "塗りつけ"}, {"(?<=軟膏を|クリームを)なすっ(?=[てた])", "塗っ"}, {"(?<!こ)なすっ(?=[てた])", "なさっ"},
            {"(?<=[しせ])たまえ(?=[。！？、]|$)", "なさい"},
            // negative ぬ after an a-row kana (言わぬ, 行かぬ); 死ぬ (to die) is not negative
            {"(?<=[わらかさたまばがなや])ぬ(?=よう|[。！？、]|$|と|が|の|か|ので)", "ない"},
            {"(?<!\\p{IsHan})居(?=[るたてれまな])", "い"}, {"居らずに", "いないで"}, {"居らず", "いないで"}, {"居らない", "いない"},
            {"^時に(?=[、]?[^間はもよ])", "ところで"},   // 時に、 = "by the way"; not 時には / 時にも (sometimes)
            {"仰山", "大げさ"},
            // care words often written in hiragana (forms, plain Japanese): ねつがあります came out as "it has a
            // feeling", うごかない as "not shaken"; only spellings with no other reading
            {"(?<![ぁ-ん])(お)?ねつ(?=[がはもをの]|$)", "$1熱"},
            {"うご(か(?=な|せ|さ)|き(?=ま|た|が)|く(?=[。、]|$|と|の)|け(?=な|ま|る))", "動$1"},
            {"さん歩(?![かきくけこい])", "散歩"},
            // spoken contractions, at the end of a clause only (きっとくる, ちょっとくらい are not contractions):
            // こっちでやっとくよ came out as "here alone is enough"
            // くらっときました: dizzy; 友達がふらっと来ました dropped in
            {"(?<!が|は)(?:ふらっ|くらっ|フラッ|クラッ|フラっ|クラっ)とき(?=(?:まし)?た)", "めまいがし"}, {"(?<!が|は)(?:ふらっ|くらっ|フラッ|クラッ|フラっ|クラっ)と(?=し(?:まし)?(?:た(?![いくが])|て))", "めまいが"},
            // ふらっときました, いらっときました: it came over me; しんどくね
            {"(?<=[っい])(?<!ずっ|きっ|ちょっ|そっ|もっ)と(く|いた|いて)(?=よ|ね|わ|から|けど|[。！？!?、…]|$)", "てお$1"},
            {"(?<=[っい])(?<!ずっ|きっ|ちょっ|そっ|もっ)(?<!ーっ|(?:ふら|くら|ぐら|いら|うる|ほろ|ぞく|どき|びく|ちく|がく|かく|ずき|ぴり|びり|ずし|じわ|もわ|むわ|ふわ|ひや|むか|びび|ぐき|ざわ|ぞわ|フラ|クラ|グラ|イラ|ウル|ホロ|ゾク|ドキ|ビク|チク|ガク|カク|ズキ|ピリ|ビリ|ズシ|ジワ|モワ|ムワ|フワ|ヒヤ|ムカ|ビビ|グキ|ザワ|ゾワ)っ|[^も]どっ|^どっ|[^ぬ]ぐっ|^ぐっ)と(きます|きました)(?=よ|ね|わ|から|けど|[。！？!?、…]|$)", "てお$1"},
            {"(?<=ん)(?<!しん|めん)ど(く|いた|いて|きます|きました)(?=よ|ね|わ|から|けど|[。！？!?、…]|$)", "でお$1"},
            {"ちゃった", "てしまった"}, {"じゃった", "でしまった"},
            // spoken reports of the one in care (own sentences, 2026-12-29): 起きちゃってました came out as "I woke" in Vietnamese (起きていました: bác),
            // 吐いちゃって as "spilled" (吐いてしまって: vomited). Only after a verb's stem: おもちゃって, かぼちゃって, お茶って, だったんじゃって stay, and バグっちゃって (JaRequests)
            {"(?<=[\\p{IsHan}いきしちにひみりえけせてねべめれっ])(?<![ァ-ヺー]っ)ちゃって(?:い)?(?=ました|ます|た|る)", "てい"},
            {"(?<=[\\p{IsHan}いぎじびみにんえげぜべめれ])(?<![たなるだ]ん)じゃって(?:い)?(?=ました|ます|た|る)", "でい"},
            {"(?<=[\\p{IsHan}いきしちにひみりえけせてねべめれっ])(?<![ァ-ヺー]っ)ちゃって", "てしまって"}, {"(?<=[\\p{IsHan}いぎじびみにんえげぜべめれ])(?<![たなるだ]ん)じゃって", "でしまって"},
            {"(?<=[\\p{IsHan}いきしちにひみりえけせてねべめれっ])(?<![ァ-ヺー]っ)ちゃいました", "てしまいました"}, {"(?<=[\\p{IsHan}いぎじびみにんえげぜべめれ])じゃいました", "でしまいました"},
            // ムセ込みあり (a care record) came out as "the mouth may come out" (Nepali), "may choke" (Vietnamese); むせ込み is read right.
            // 手指振戦 as "convulsions" (Vietnamese); 手の震え is right. ご飯のときむせて as "while cooking rice" (Vietnamese)
            // 呼んでくれなきゃ困ります as "calling the resident is hard" (not 効いてくれないと困ります), お口、あーんして as "put the mouth", 転んじゃうから as "slip up" (Vietnamese)
            {"(?:お口、?|口を?)?あーん(?:って)?して", "口を開けて"}, {"(呼んで|言って|教えて|押して|待って|知らせて)くれな(?:きゃ|いと)困ります(?!よね|けど|し)", "$1ください"},
            {"転んじゃう(?=から)|転んでしまう(?=から)", "転ぶといけない"},
            // マヒ was an unreadable word (Nepali), "a disease of the vessels" (Vietnamese) (PC thread, 2026-12-31); not the マヒ of ヒマヒマ, nor まひるさん
            {"(?<![ァ-ヶー])マヒ(?![ァ-ヶー])|(?<=[片左右半])まひ(?!る)", "麻痺"},
            {"(?<![ァ-ヶー])ムセ(?![ァ-ヶー])", "むせ"}, {"(?:手指|手の)?振戦", "手の震え"}, {"(?<![炊作])ご飯の(とき|時|最中)(?=[、にむ])", "食事の$1"},
            {"(?:なきゃ|なくちゃ)(?=いけない|ならない)", "なければ"},
            {"(?:なきゃ|なくちゃ)(?=よ|ね|[。！？!?、…]|$)", "なければならない"},
            // よくかんで食べて, かまないで飲んで, 手をかまれました: "do not drink it", "shook hands"; 噛む is read right
            {BITE + "かん(?=で(?!いる人))", "噛ん"}, {"(?<=[をくり]|[歯奥]で)(?<!鼻を|はなを)かん(?=だ(?:[。！!らりのがけとから]|$))", "噛ん"},
            {"(?<=^|[。、！!？?\\s])かみを?(?=ください|下さい|ちょうだい|頂戴)", "紙を"}, {"(?<=[^っんりぐゃ]とか|なにか)み(?=ます|まし|ませ|てい)|(?<=なにか)み(?=たい(?![なにだで]))", "見"},
            // 映画とかみますか, なにかまずい, ラーメンとかまれに, だったら行くかみたいな, かみください (paper) are not to bite
            {BITE + "かま(?=ない|なか|なく|ず(?![いくかそけ])|れ)", "噛ま"}, {BITE + "かむ(?=[とのよ力回な。！!]|こと|から|ので|んです|とき|時|$)", "噛む"},
            {"(?<=^|[をはがくりともて、。！？!?\\s「]|[歯左右側口方う奥]で)かめ(?=ません|ない|なく|なか|ます|まし|る|ば)", "噛め"},
            {"(?<=^|[をはがくりもてに、。！？!?\\s「]|[っんりぐゃ]と|[歯左右側口方う奥]で)(?<!なんと|なに)(?<!鼻[をもはが])(?<!はな[をもは])かみ(?=ます|まし|ませ|にく(?!っ)|づら|切|続け|つ[いくかけき]|砕|くだ(?!さ)|しめ|締|合|あわ|たい(?![なに])|やす(?!り)|ながら)", "噛み"},
            {"(?<=と)かみ(?=合[わっいう]|あわ|あっ)", "噛み"},
    };
    static {
        MODERN_P = new java.util.regex.Pattern[MODERN.length];
        for (int i = 0; i < MODERN.length; i++) MODERN_P[i] = Patterns.of(MODERN[i][0]);
    }

    /** Adds an explicit sentence end; Madlad translates complete sentences more faithfully. */
    public static String ensureSentenceEnd(String s) {
        String t = s.trim();
        if (t.isEmpty()) return t;
        char last = t.charAt(t.length() - 1);
        return "。！？".indexOf(last) >= 0 ? t : t + "。";
    }
}
