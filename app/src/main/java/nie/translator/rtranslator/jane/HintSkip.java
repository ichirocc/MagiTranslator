package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 組み込みの用語集の言葉のうち、いまの翻訳モデルにはヒントとして付けない方がよいもの。
 * 介護の文を学んだ本番（2026-12-23）は、もう正しい言葉を知っている。そこへ用語集の訳を付けると、訳が悪くなる:
 * 「誤嚥に注意してください」→「食べ物が気管に入るのを忘れないでください」、「赤いボタン」→「赤い टाँक（服のボタン）」、
 * 「今度一緒に出かけましょう」→「いま一緒に」、「お盆を下げますね」→「お盆の行事（lễ Obon）を片付けます」。
 * 「कोठामा प्रकाश कम छ」（部屋の明かりが弱い）→「部屋のプラカシュが少ない」、「नर्स बन्दा」（看護師になったとき）→「看護師はキャベツを」。
 * 実際の文 9,700 行を、ヒントありとなしで訳して比べ、悪くなった言葉だけを、新しく書いた文でもう一度確かめて選んだ。
 * 用語集の行は消さない（音声認識の優先語と、ほかの翻訳エンジンはそのまま使う）。利用者が自分の辞書に別の訳を入れた言葉も、そのまま付ける。
 */
final class HintSkip {
    private HintSkip() {}

    private static final class Row {
        final String way, word, target;
        private final String unlessRegex;   // the hint stays when the text has this
        private volatile Pattern unless;
        Row(String way, String word, String target, String unless) { this.way = way; this.word = word; this.target = target; this.unlessRegex = unless; }
        boolean skips(String text) {
            if (unlessRegex == null) return true;
            Pattern p = unless;
            if (p == null) unless = p = Patterns.of(unlessRegex);
            return !p.matcher(text).find();
        }
    }

    private static final Row[] ROWS = {
            new Row("ja>ne", "誤嚥", "खाना वा पानी श्वासनलीमा जानु", null),
            new Row("ja>ne", "とろみ", "खाना बाक्लो बनाउने (थिकनर)", null),
            new Row("ja>ne", "目を合わせ", "आँखा जुधाउनु", null),
            new Row("ja>ne", "立ち上がり", "उभिने", null),
            // a button to push is बटन; टाँक is the one on a shirt
            new Row("ja>ne", "ボタン", "टाँक", "(?:服|シャツ|上着|パジャマ|ブラウス|コート|ズボン|スカート|袖|襟|胸元|首元)の[^、。]{0,8}?ボタン|ボタン(?:を|が|は|も)?(?:縫|ぬ[いうっ]|取れ|とれ|付け|つけ|外|はず|留|とめ|掛|かけ|ほつ)"),
            new Row("ja>ne", "上着", "माथिल्लो लुगा", null),   // hint_words.tsv: ज्याकेट
            new Row("ja>ne", "直します", "मिलाउँछु", null),
            new Row("ja>ne", "今度", "अब", null),   // 今度は = अब is a row of its own
            // できました。 alone is "finished"; ご飯ができました is ready, 自分でできました was able to
            new Row("ja>ne", "できました", "सकियो", "^(?:はい、?|もう|やっと|全部|これで|、|\\s)*できました[。！!\\s]*$"),
            // the clothes; 着替えが終わったら, お着替えしましょう: the changing
            new Row("ja>ne", "着替え", "फेर्ने लुगा", "着替え(?:を(?:持|用意|準備|出|入れ|買|洗|置|取|たた|畳|忘れ|渡|届|借|貸)|は(?:どこ|あり|ここ|持|足り|いりま|何)|が(?:ない|なく|ありま|足り|入って|濡|必要)|も(?:持|あり|用意)|の(?:用意|準備|服|シャツ|袋|枚数))"),
            new Row("ja>ne", "直してます", "मिलाउँदैछु", null), new Row("ja>ne", "なおします", "मिलाउँछु", null),
            new Row("ja>ne", "お熱", "ज्वरो", "お熱(?![いくめ])"),   // お熱いのでお気をつけください: hot, not a fever
            new Row("ja>ne", "ゴロゴロ", "गडगड", "腹|なか|雷|喉|のど|カミナリ"),   // 家でゴロゴロする: to laze about
            new Row("ja>ne", "ぐるぐる", "रिंगटा लागेर घुमेजस्तो", "目|頭|天井|世界|部屋|めまい"),   // 腕をぐるぐる回す
            new Row("ja>ne", "じっと", "चुपचाप", "じっと(?!し|見|みつめ)"),   // FixedTerms has じっとして, じっと見る
            new Row("ja>ne", "気持ち悪い", "वाकवाकी लाग्ने", null),   // FixedTerms: वाकवाकी लाग्छ, but not for 気持ち悪い虫
            new Row("ja>ne", "検温", "शरीरको तापक्रम नाप्ने", null),
            new Row("ja>ne", "シーティング", "बसाइ मिलाउने हेरचाह (सिटिङ)", null),   // hint_words.tsv: सिटिङ
            new Row("ja>ne", "うがい", "कुल्ला", "(?<![ほよど])うがい"),   // 横になったほうがいい: better to
            new Row("ja>ne", "爪切り", "नङ काट्ने", "爪切り(?!は(?:どこ|ありま)|が(?:ない|ありま|見つか)|を(?:取|貸|持|使|渡|探|買|借|返))"),   // FixedTerms has the clipper
            new Row("ja>ne", "ごしたい", "थाकेको", "(?<![過す])ごしたい"), new Row("ja>vi", "ごしたい", "mệt", "(?<![過す])ごしたい"),   // 家族と過ごしたい: to spend time
            new Row("ja>ne", "ナースコール", "नर्स बोलाउने बटन", "ナースコール(?!を抜[かいきけ])"), new Row("ja>vi", "ナースコール", "chuông gọi y tá", "ナースコール(?!を抜[かいきけ])"),   // FixedTerms: to pull it out
            new Row("ja>vi", "とろみ", "độ sệt", null),
            new Row("ja>vi", "インフルエンザ", "cúm mùa", null),
            new Row("ja>vi", "夜勤明け", "ngày tan ca đêm", null),
            new Row("ja>vi", "排泄", "bài tiết", null),
            new Row("ja>vi", "食べてもらう", "mời ăn / cho ăn", null),
            new Row("ja>vi", "配膳", "phát cơm", null),
            new Row("ja>vi", "驚かせ", "làm giật mình", null),
            new Row("ja>vi", "軟膏", "thuốc mỡ bôi da", null),
            new Row("ja>vi", "二人介助", "hỗ trợ 2 người", null),
            new Row("ja>vi", "見守り", "trông chừng quan sát", null),
            // 今朝はしみる (Nagano: bitterly cold) stays; おしっこをするとしみる, 目にしみる came out as icy cold, freezing (PLaMo 8B, 2026-12-31)
            new Row("ja>vi", "しみる", "lạnh buốt", "(?:^|[。、！!？?\\s]|今朝|今日|今夜|昨日|昨夜|朝|夜|外|風|空気|冬)(?:は|が|も)?(?:本当に|ほんとに|とても|よく|ずいぶん|だいぶ)?しみる"),
            new Row("ja>vi", "お盆", "lễ Obon", "(?s)^(?!.*(?:" + FixedTerms.TRAY + "))"),   // the festival stays
            new Row("ne>ja", "कोल्टे", "横向き", "कोल्टे(?!\\s+फेर)"),   // कोल्टे फेर्नु, to turn over: FixedTerms
            // the word has another sense beside these words: a doctor sent, a pan, sobbing, the bus back, cold air, chlorine, the tongue, soap, a nun, a roundabout.
            // fixed_terms_more.tsv gives the right word there (own sentences, both models, 2026-12-31)
            new Row("ja>ne", "派遣", "म्यानपावर कम्पनीबाट पठाइएको काम", "派遣(?!し|さ|する|会社)"),
            new Row("ja>ne", "誘導", "डोर्याएर लैजाने", "(?<!避難)誘導"),
            new Row("ja>ne", "熱が", "ज्वरो", "(?<!(?:鍋|フライパン|やかん|お湯|スープ|料理|おかゆ|お茶|アイロン|ストーブ|オーブン|お皿|器)の)熱が(?!伝わ)"),
            new Row("ja>ne", "しくしく", "हल्का तर लगातार", "しくしく(?!と?泣)"),
            new Row("ja>ne", "シクシク", "हल्का तर लगातार", "シクシク(?!と?泣)"),
            new Row("ja>ne", "折り返し", "फेरि फोन गर्ने", "(?<![袖裾]の)折り返し(?!の(?:バス|電車))"),
            new Row("ja>ne", "寒気", "जाडो लागेर काम्ने", "寒気(?!が、?(?:日本|上空|南下|流れ|入[っり]|北|大陸|居座))"),
            new Row("ja>ne", "カルキ", "कार्की", "カルキ(?!の?(?:臭|にお|匂)|抜き)"),
            new Row("ja>ne", "シタ", "सीता", "シタ(?!を(?:出|見せ|噛|かん))"),
            new Row("ne>ja", "चक्की", "錠剤", "(?<!साबुनको\\s)चक्की"),
            new Row("ne>ja", "सिस्टर", "看護師さん", "(?<!चर्चको\\s)सिस्टर"),
            new Row("ne>ja", "सर्कल", "〇印", "सर्कल(?!(?:मा)?\\s(?:गाडी|बस|ट्याक्सी|पुगे|मोड))"),
            new Row("ne>ja", "तरकारी", "タルカリ", null),   // 野菜, おかず
            // पूजा is also a name: she came, she said, पूजालाई
            new Row("ne>ja", "पूजा", "プジャ", "पूजा(?:ले|लाई|जी|सँग)(?![\\u0900-\\u097F])|(?:इन्|छिन्|िन्)(?![\\u0900-\\u0963\\u0966-\\u097F])|पूजा\\s+(?:दिदी|बहिनी|म्याडम|मिस)"),
            new Row("ne>ja", "साहु", "金貸し", "ऋण|ब्याज|सापट|धितो|उधार"),   // the employer, the owner of the shop
            // सुजन is a name, and the swelling of a leg
            new Row("ne>ja", "सुजन", "スジャン", "(?s)^(?!.*(?:" + FixedTerms.SWOLLEN + "))"),
            // names that are words as well: light, an official, royal, a blessing
            new Row("ne>ja", "प्रकाश", "プラカシュ", "(?s)^(?!.*(?:(?:सूर्य|घाम|चन्द्रमा|बत्ती|बिजुली|कोठा|झ्याल|प्राकृतिक|कृत्रिम|पराबैंगनी|लेजर)[^।]{0,12}प्रकाश|प्रकाश(?:मा|को\\s+(?:गति|किरण|स्रोत)|\\s+(?:कम|धेरै|तेज|मधुरो|चाहि|बाल|निभ|फाल|हाल|पार(?!्क)|छिर|पर्[\\u200D\\u200C]?[यद]))))"),
            new Row("ne>ja", "अधिकारी", "アディカリ", "अधिकारी\\s*(?:सर|जी|ज्यू|म्याडम|मिस|दाइ|दाई|भाइ|दिदी|बहिनी|काका|थर)|(?:नाम|थर)[^।]{0,16}अधिकारी|(?:राम|हरि|सीता|गीता|सरिता|अनिता|सुनिता|राजु|राजेश|सुरेश|रमेश|दिनेश|प्रकाश|कृष्ण|बिष्णु|सञ्जय|आशिष|सुजन|बिनोद|लक्ष्मी|पूजा|सबिना|अस्मिता|बिक्रम)\\s+अधिकारी"),
            new Row("ne>ja", "शाही", "シャヒ", "(?s)^(?!.*शाही\\s+(?:परिवार|दरबार|महल|राज|भोज|खाना|सेना|शासन))"),
            new Row("ne>ja", "आशिष", "アシシュ", "(?s)^(?!.*आशिष\\s+(?:दि|लि|पा|मा|थाप))"),
            // the tablet; गोली लाग्यो: was shot
            new Row("ne>ja", "गोली", "錠剤", "(?s)^(?!.*(?:(?<![0-9]\\s?)गोली\\s+(?:हान|चल|लाग्[\\u200D\\u200C]?यो|लागे|लागी|प्रहार)|बन्दुक|युद्ध))"),
            // nearly fell: FixedTerms has 転びそうになった
            new Row("ne>ja", "लड्नुभयो", "転倒", "(?s)^(?!.*झ[नण]्डै\\s+लड्नुभयो)"), new Row("ne>ja", "लड्नुभएको", "転倒", "(?s)^(?!.*झ[नण]्डै\\s+लड्नुभएको)"),
            // the leech; in the stomach a worm (FixedTerms)
            new Row("ne>ja", "जुका", "ヒル", "(?s)^(?!.*(?:पेट|औषधि|औषधी|दिसा|आन्द्रा))"),
            new Row("ne>ja", "फुली", "鼻ピアス", "(?s)^(?!.*आँखा)"),   // on the eye: a white spot
            new Row("ne>ja", "कराई", "中華鍋", "(?s)^(?!.*कराई\\s+(?:रह|दि|हाल|राख|कराई))"),   // कराई रहनुभएको छ: is shouting
            // the cabbage; घर बन्दा, नर्स बन्दा: when it is built, when she becomes
            new Row("ne>ja", "बन्दा", "キャベツ", "काट|किन|पका|तरकारी|सलाद|खान|खाने|खाइ|अचार|झोल|सुप|केजी|किलो|रोप|धो|पात|वटा|बारी|मिसा|भुट|उमा|फ्रिज|ताजा|आलु|गोलभेँडा|गोलभेंडा|प्याज"),
            // the sweet of January; elsewhere a knife (hint_words.tsv)
            new Row("ne>ja", "चाकु", "チャク", "घिउ|घ्यू|माघ|तिल|गुड|मीठो|मिठो|खाइन्छ|पाउन|पाइ"),
            // today's kitchen has a コンロ (hint_words.tsv); with firewood the かまど
            new Row("ne>ja", "चुलो", "かまど", "दाउरा|अगेना|माटो|गाउँ|खरानी"),
            new Row("ne>ja", "सुकुटी", "スクティ", null), new Row("ne>ja", "गोलीगाँठो", "くるぶし", null), new Row("ne>ja", "थाल", "大皿", null),   // hint_words.tsv: 干し肉, 足首, お皿
    };

    static int rows() { for (Row r : ROWS) r.skips(""); return ROWS.length; }

    /** {@code terms} without the entries the model is better off without; {@code terms} itself when all stay. */
    static List<Glossary.Term> filter(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (terms == null || terms.isEmpty() || text == null || !Boolean.parseBoolean(System.getProperty("jane.hintSkip", "true"))) return terms;
        String way = src + ">" + tgt;
        List<Glossary.Term> out = null;
        for (int i = 0; i < terms.size(); i++) {
            Glossary.Term t = terms.get(i);
            boolean skip = false;
            if (!t.required) for (Row r : ROWS) if (r.way.equals(way) && r.word.equals(t.source) && r.target.equals(t.target) && r.skips(text)) { skip = true; break; }
            if (skip && out == null) out = new ArrayList<>(terms.subList(0, i));
            else if (!skip && out != null) out.add(t);
        }
        return out == null ? terms : out;
    }
}
