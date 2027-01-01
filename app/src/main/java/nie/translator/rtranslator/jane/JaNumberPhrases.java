package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日本語 -> ネパール語・ベトナム語の直前の前処理。PLaMo が読みちがえる日・時刻・量の言い方を、同じ意味の数字の形に直す
 * （モデルが読む文だけ。画面に出る原文は変えない）。いまの本番の翻訳モデルで測った結果（自作の文、2026-12-23）:
 * - 8時10分前（7時50分のこと）を 8:10 と訳す（6 文で正解 0 文）。7時50分なら 6 文とも正解
 * - 再来週を「来週」、1日おきを「毎日」「1日2回」と訳す。2週間後・2日ごとなら正しい
 * - 明後日・一昨日などの日の言葉は、数字にせず {@link FixedTerms} のヒントで直す
 * - くだけた頼み方（〜てもらっていい？）は {@link JaRequests} で直す
 * - 慣用句と古い言い方は {@link JaNormalizer#modernize} と {@link JaIdioms} で直す（ネパール語では先に済んでいて、二度目は何も変えない）
 */
public final class JaNumberPhrases {
    private JaNumberPhrases() {}

    /** //magi.432 what may follow a day word: a particle, a comma, the end. */
    private static final String RB = "(?=[にのはがでまか、。]|$)";

    private static final String RECORD = "(?<=^|[。！!？?\\n])(?![^。！!？?\\n]*(?:明日|あした|明朝|今夜|今晩|予定|後で|あとで|これから|来週|来月|次回|毎日|毎朝|毎晩|毎食|いつも|普段|よく(?!開け)|たら|れば|なら|ように|ため(?!込)|かも|でしょう|つもり|週に|日に|ごと|おき|(?:午前|午後|朝|昼|夕方|夜|時)から|時(?:半|[0-9０-９〇一二三四五六七八九十]+分)?に))";
    /** the units of a dose, up to the verb: 24単位, 5単位ずつお腹に. A credit of a school is 取る, not 打つ */
    private static final String UNITS_OF = "(?<=[0-9０-９〇一二三四五六七八九十百何]単位(?:ずつ|だけ|を|も|は|、)?(?:(?:お?腹|おなか|腕|太もも|おしり|お尻|皮下)に|ゆっくり|自分で|食[前後]に|(?:朝|昼|夕方|夜)に?)?)";
    private static final String TAKEN_OVER = "(?:(?:ください|下さい)|くれ(?:ま|る|た|ない)|もらえ|もらい|もらっ|いただ|頂|ほしい|欲しい)(?![^。！!？?]{0,8}(?:そうです|そうだ|と言|って言|とのこと|とお願い|と頼))";
    private static final String[][] WORDS = {
            {"翌々日|翌翌日", "2日後"},
            {"再来週", "2週間後"}, {"先々週|先先週", "2週間前"},
            {"再来月", "2か月後"}, {"先々月|先先月", "2か月前"},
            // in kana read as somebody's name
            {"(?:(?<![ぁ-んァ-ヶー])|(?<=[とのはがもに]))めいご(?=様|さま|さん)", "姪御"}, {"(?:(?<![ぁ-んァ-ヶー])|(?<=[とのはがもに]))おいご(?=様|さま|さん)", "甥御"},
            // a share kept for somebody: read as "a room is reserved"
            {"(?<=(?<!部)分[はも])((?:[^。、！!？?は]{1,8}に)?)取ってあ(?=る|り)", "$1残してあ"}, {"(?<=(?<!部)分[はも])(お?部屋|居室|冷蔵庫|棚|机)取ってあ(?=る|り)", "$1に残してあ"},
            {"再来年", "2年後"}, {"おととし|一昨年", "2年前"},
            // spoken numbers about the one in care (own sentences, 2026-12-29): 二、三回 came out as "200-300 times" (Nepali; 2〜3回 is right);
            // サチュレーション garbled in both; 血圧、上が九十切ってます as "around 90" (Vietnamese); 二錠ずつ as "2 a day" / "2 each person" (Vietnamese);
            // 入院してもう一か月になります as "one more month" (Vietnamese)
            {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[一1１]、[二2２](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "1〜2"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[二2２]、[三3３](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "2〜3"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[三3３]、[四4４](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "3〜4"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[四4４]、[五5５](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "4〜5"},
            {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[五5５]、[六6６](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "5〜6"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[六6６]、[七7７](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "6〜7"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[七7７]、[八8８](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "7〜8"}, {"(?<![0-9０-９〇一二三四五六七八九十百千.．])[八8８]、[九9９](?=回|日|人|個|錠|時間|分|週間|か月|ヶ月|杯|口|本|枚|粒|度)", "8〜9"},
            // 薬をつぶさないでください: "do not make the medicine tasteless" (Nepali); 細かくつぶさないで is read right in both
            {"(?<=薬を|錠剤を)(?:つぶさ|潰さ)(?=ないで)", "細かくつぶさ"},
            // 朝8昼5夕10水1200 (a care record, found by the Windows version): 水 read as Wednesday in both; 水分1200 is right. Not 月2水3 (a week plan)
            {"(?<=[0-9０-９](?:[、,，]|[ 　])?)水(?=[0-9０-９]{3,4}(?![0-9０-９時:：]))", "水分"},
            // 胸骨圧迫を代わってください: "do it together" (Nepali), "change it" (Vietnamese), 動かさずに、そのまま待って: "wait for the water there" (Nepali), "do not move" said to the
            // one who helps (Vietnamese), 吐かせないで: "do not let him vomit" (Vietnamese) (made-up sentences, the phone's own model and the public one, 2026-12-31)
            // 佐藤さんの夜勤を代わってください: the one replaced is 佐藤さん, not the speaker
            {"(さん|様|さま|先生|主任|リーダー|私|わたし|僕)の(夜勤|早番|遅番|日勤|当直|勤務|当番|シフト)を(?:代|替)わって(?=" + TAKEN_OVER + ")", "$1の代わりに$2をして"},
            {"((?:[^。、！!？?\\s]{1,10}の)?(?:胸骨圧迫|心臓マッサージ|心マ|人工呼吸|吸引|見守り|夜勤|早番|遅番|日勤|当直|勤務|当番|シフト))を(?:代|替)わって(?=" + TAKEN_OVER + ")", "私の代わりに$1をして"},
            // 受付を代わります: "you check the reception" (Nepali), "I change the receptionist" (Vietnamese)
            {"(?<=^|[。、！!？?])(受付|介助|見守り|配膳|片付け|掃除|記録|入浴介助|食事介助|運転|当番|夜勤|早番|遅番|日勤)を(?:代|替)わり(?=ます(?:[。！!よね]|$)|ましょうか)", "私が代わりに$1をし"},
            // the hearing writes small letters: qrコード came out as a word that is none, mri stayed as it is (own sentences, 2027-01-02); 100割る5: ten times 100 percent
            {"([0-9０-９]+)割る([0-9０-９]+)", "$1÷$2"}, {"(?<![A-Za-z0-9])chatgpt(?![A-Za-z0-9])", "ChatGPT"}, {"(?<![A-Za-z0-9])spo2(?![A-Za-z0-9])", "SpO2"},
            {"(?<![A-Za-z0-9])qr(?![A-Za-z0-9])", "QR"}, {"(?<![A-Za-z0-9])ct(?![A-Za-z0-9])", "CT"}, {"(?<![A-Za-z0-9])mri(?![A-Za-z0-9])", "MRI"}, {"(?<![A-Za-z0-9])pc(?![A-Za-z0-9])", "PC"}, {"(?<![A-Za-z0-9])dvd(?![A-Za-z0-9])", "DVD"},
            {"(?<![A-Za-z0-9])cd(?![A-Za-z0-9])", "CD"}, {"(?<![A-Za-z0-9])usb(?![A-Za-z0-9])", "USB"}, {"(?<![A-Za-z0-9])sns(?![A-Za-z0-9])", "SNS"}, {"(?<![A-Za-z0-9])gps(?![A-Za-z0-9])", "GPS"}, {"(?<![A-Za-z0-9])aed(?![A-Za-z0-9])", "AED"},
            {"(?<![A-Za-z0-9])ecg(?![A-Za-z0-9])", "ECG"}, {"(?<![A-Za-z0-9])led(?![A-Za-z0-9])", "LED"}, {"(?<![A-Za-z0-9])icu(?![A-Za-z0-9])", "ICU"}, {"(?<![A-Za-z0-9])pcr(?![A-Za-z0-9])", "PCR"}, {"(?<![A-Za-z0-9])bmi(?![A-Za-z0-9])", "BMI"},
            {"(?<![A-Za-z0-9])adl(?![A-Za-z0-9])", "ADL"}, {"(?<![A-Za-z0-9])qol(?![A-Za-z0-9])", "QOL"}, {"(?<![A-Za-z0-9])pdf(?![A-Za-z0-9])", "PDF"}, {"(?<![A-Za-z0-9])id(?![A-Za-z0-9])", "ID"}, {"(?<![A-Za-z0-9])ai(?![A-Za-z0-9])", "AI"},
            {"(?<![A-Za-z0-9])gpu(?![A-Za-z0-9])", "GPU"}, {"(?<![A-Za-z0-9])cpu(?![A-Za-z0-9])", "CPU"}, {"(?<![A-Za-z0-9])gpt(?![A-Za-z0-9])", "GPT"}, {"(?<![A-Za-z0-9])dna(?![A-Za-z0-9])", "DNA"}, {"(?<![A-Za-z0-9])rna(?![A-Za-z0-9])", "RNA"},
            // 数十人が来ました: "about ten" (Nepali)
            {"数(?:十|10)(?=人|名)", "何十"},
            {"(?<=^|[。、！!？?])動かさずに(?=、?[^。、！!？?]{0,10}待)", "動かさないで"},
            {"(?<!無理に|無理やり|むりに)吐かせないで(?=ください|下さい|ね|[、。!！]|$)", "吐かせようとしないで"},
            // ショックをします: "I am going into shock"; 救急車が来たら、玄関まで案内して: "take me to the door" (both, Vietnamese and Nepali)
            {"(?<!電気|シー|性|カルチャー|大)ショック(?=を(?:し|行い|かけ|与え|実行し)(?:ます|ました(?!か))|[がは](?:必要|不要))", "電気ショック"},
            {"(?:普通に|ふつうに|いつもどおりに?|いつも通りに?|正常に)(?:息|呼吸)を?(?=してい?(?:な|ませ))", "普段どおりの息を"},
            {"((?:疲れ|つかれ|きつくなっ)たら、?|(?:疲れる|つかれる)前に、?)(?:(?:ほかの人|他の人|誰か|だれか)と)?(?:交代して|代わって)(?=ください|下さい)", "$1ほかの人と交代して"},
            {"(あなたは[^。、！!？?]{1,20}て)、(?=あなたは)", "$1ください。"},
            {"(ベッドの)頭(?=を(?:[0-9０-９〇一二三四五六七八九十]{1,3}度|少し|もう少し|ゆっくり)?(?:上げ|あげ|下げ|さげ|起こ|高く|低く))", "$1頭側"},
            // 体を起こしてあげてください: "help him stand up" (Vietnamese), "lift the body" (Nepali)
            {"(?:上半身|上体|体|からだ|身体)を起こして(?=(?:あげ|やっ)て(?:ください|下さい|くれ|もらえ))", "体を起こして座らせて"},
            {"(?:上半身|上体|体|からだ|身体)を起こすのを(?=手伝って(?:あげて)?(?:ください|下さい|くれ|もらえ))", "体を起こして座るのを"},
            {"(救急車が[^。、！!？?を]{1,8}(?:たら|ので|から|とき|時)(?:に|は)?、?)([^。、！!？?を]{1,10}(?:まで|へ))案内して(?=ください|下さい|もらえ|くれ)", "$1救急隊の人を$2案内して"},
            {"サチュレーション|サチュ(?=[、がはもを]|[0-9０-９〇一二三四五六七八九])", "酸素飽和度"},
            {"血圧(?:は|、|が)?上が([0-9０-９〇一二三四五六七八九十百]+)を?切って", "上の血圧が$1を下回って"},
            // 1日半錠, 1回半錠: "1.5 tablets" in both languages, 夜半錠 "at midnight", 毎食後半錠 "the last half tablet of each meal" (Nepali);
            // 1日に半錠 is right (made-up sentences, the phone's own model, 2026-12-31)
            {"(?<=[0-9０-９一二三四五六七八九十][日回]|[後前朝昼夕夜晩])半(?=錠(?!剤)|カプセル|包(?![帯丁装まみむめん]))", "に半"}, {"(?<=[0-9０-９一二三四五六七八九十][日週]間)半(?=錠(?!剤))", "は半"},
            // 今日は24単位打ってください: "play 24 credits", 血糖が250を超えたら4単位打って "feed 4 units" (Nepali), "bấm 5 đơn vị" (Vietnamese); 注射する is right
            // in both with the hint for 単位 (made-up sentences, the phone's own model and the public one, 2026-12-31)
            {UNITS_OF + "打っ(?=[てた])", "注射し"}, {UNITS_OF + "打ち忘れ(?=[たてまるち])", "注射するのを忘れ"}, {UNITS_OF + "打ち(?=ま[すしせ]|た[いくか]|ながら|に|終|、)", "注射し"},
            {UNITS_OF + "打た(?=な)", "注射し"}, {UNITS_OF + "打たず", "注射せず"}, {UNITS_OF + "打た(?=[れせ])", "注射さ"}, {UNITS_OF + "打つ", "注射する"},
            {UNITS_OF + "打とう", "注射しよう"}, {UNITS_OF + "打てば", "注射すれば"}, {UNITS_OF + "打て(?=ます|る|ない|ません|なかった)", "注射でき"},
            // 血糖値が100未満なら打たないで、100以上なら4単位打って, 低ければ打たなくていい: "do not vaccinate", "need not come off" (Nepali), "need not grant" (Vietnamese)
            {"(?<=(?:血糖|インスリン|インシュリン|単位)[^。！!？?\\n]{0,40}(?:なら|たら|れば|ときは|時は|場合は|日は)、?)打た(?=な)|(?<=(?:インスリン|インシュリン)[はも]?)打た(?=なく)", "注射し"},
            // 今日はインスリンは打たなくていいです: "must not inject" (Nepali)
            {"(?<=(?:インスリン|インシュリン)[はも]?、?)注射しなくても?(?:いい|良い|よい|大丈夫)(?:です)?(?=[よねわ。、！!]|$)", "注射する必要はありません"},
            // 酸素を1リットル上げて: one more, read as "up to one" (Vietnamese)
            {"(?<=[0-9０-９一二三四五六七八九十]リットル(?:だけ)?)上げ(?=[てたま])", "増やし"}, {"(?<=[0-9０-９一二三四五六七八九十]リットル(?:だけ)?)下げ(?=[てたま])", "減らし"},
            // 薬を半分に割って、片方だけ: "one of them" (Vietnamese một chiếc), 次の薬まで4時間はあけて "about 4 hours"
            {"(?<=半分に(?:割って|切って|折って|して)、?)片方(?=だけ|を|は)", "半分"}, {"(?<=[0-9０-９一二三四五六七八九十]時間)は(?=、?(?:必ず|最低)?(?:あ|空|開)け(?!て(?:お|待)|とい))", "以上"},
            // not a step of a dose change anywhere later in the sentence: 1錠ずつ減らしていきます, 1錠ずつ減量, 1錠ずつ、1週間ごとに減らす
            {"([0-9０-９一二三四五六七八九十]+)錠ずつ(?![^。！!？?]*(?:減|増|漸|追加|足す|足し|へら|ふや|抜い|抜き|やめ|止め))", "1回$1錠"},
            // written care records (made-up sentences, the phone's own model, 2027-01-01): 左記量召し上がる "eat the amount on the left" (an order),
            // 開口よく "with the mouth open", 声掛けするも "contact them too", 検温するも "to take the temperature too", 鈴木CW "C W" (Nepali)
            {"左記量|(?<![\\p{IsHan}])左量(?=[をがは、]|召し|摂取|服薬)", "左に書いた量"}, {"左に書いた量(?=召し上が|飲ま|食べ|摂取|服薬)", "左に書いた量を"}, {"左に書いた量が(?=食べ終わ|飲み終わ)", "左に書いた量を"},
            {"開口(?:よく|良く)、?", "口をよく開けて、"}, {"開口は、?ゆっくり(?=[で、だ])", "口を開けるのがゆっくり"}, {"開口し(?=な[くいか]|てくだ|て下さ|ます|ません|まし)", "口を開け"}, {"開口でき(?=な|ず|ま)", "口を開けられ"}, {"開口が?(?:悪く|悪い)(?=[、。]|$)", "口の開きが悪く"}, {"口の開きが悪く(?=。|$)", "口の開きが悪い"}, {"開口が(?=良[くい]|よ[くい])", "口の開きが"}, {"開口され(?=[るたず]|ま[すし])", "口を開けられ"},
            {"開口は、?しっかりして(?=くだ|下さ|い[るまた])", "口はしっかり開けて"},
            // a meal said with とられない / 手をつけられない: "was not asked for", "I could not eat"; ベッドから起きずに … came out as a breakfast eaten
            {"((?:朝食|昼食|夕食|朝ごはん|昼ごはん|夕ごはん|晩ごはん|食事|おやつ|水分)[はをも][^。！!？?\\n]{0,12}?)[と取摂]られ(?=なか|ず|ませ)", "$1召し上がら"},
            {"(朝食|昼食|夕食|朝ごはん|昼ごはん|夕ごはん|晩ごはん|食事|おやつ)(?:に(?:は|も)?|は|も)、?(ほとんど|全く|まったく|全然)?、?手を(?:つけ|付け)られ(?=なか|ず|ませ)", "$1は$2召し上がら"},
            {"両(?:脇|わき)(?=を?(?:クーリング|冷や))", "両方のわきの下"},
            {"([0-9０-９一二三])点クーリング(?!オフ|ダウン|タワー)", "体の$1か所を冷やす処置"}, {"クーリング(?=を?(?:交換|外))", "体を冷やす保冷剤"}, {"(?<=を)クーリングする(?=[。、]|$)", "冷やす"}, {"(?<=を)クーリングし(?=[てたまな])", "冷やし"},
            {"(?<![ァ-ヶー])クーリング(?=し[てたまな]|する)", "体を冷やす処置を"}, {"(?<![ァ-ヶー])クーリング中", "体を冷やす処置をしているところ"},
            {"(?<!体を|[ァ-ヶー])クーリング(?=[をでとはの継開])(?!オフ|ダウン|タワー)", "体を冷やす処置"},
            {"(?:じっと)?注視され(?=[るたまて])", "じっと見られ"}, {"(?:じっと)?注視(?:し|せ)(?=[なてたまず])", "じっと見"}, {"こまめに(?=、?(?:様子|観察|確認|見))", "何度も"}, {"延食の(?=利用者|方|人)", "食事の時間を遅らせている"}, {"延食(?:対応)?(?=[。、]|$|と|の|で|に)", "食事の時間を遅らせる対応"},
            {"(夜勤|日勤|早番|遅番|担当|当直|他|別)の?(?:CW|cw|Cw)(?:さん)?(?![A-Za-z])", "$1の職員"}, {"(?<=[\\p{IsHan}ァ-ヶー]{2})(?:CW|cw|Cw)(?:さん)?(?![A-Za-z])", "さん"},
            {"(?:声掛け|声かけ|声がけ)してもらうも、?", "声をかけてもらいましたが、"}, {"(?:声掛け|声かけ|声がけ)するも、?(?!の|し|よし|良し|何も|いい)", "声をかけましたが、"},
            {"((?:検温|測定|確認|説明|訪室|誘導|再検|巡視|介助|提供|依頼|相談|連絡|報告))するも、?(?!の|し|よし|良し|何も|いい)", "$1しましたが、"},
            // more of a record's words (2027-01-01): 咽る "the throat opened" (Nepali), ナースコールあり "there is a call button", 高めで "good",
            // 熟睡 "slowly fell asleep", 赤身 (red meat, written for 赤み) "red fat"; 咽が渇く, 嗚咽, 咽び泣く and 赤身の魚 stay
            {"(?<!\\p{IsHan})[咽噎]せ?(?=る|た(?!め)|て|な[いくかどし]|ま[すしせ]|られ|込|こ[みむん]|あり|やす)", "むせ"},
            {"ナースコール(?:が|も)?あり(?=[、。]|$)", "ナースコールが鳴り"}, {"ナースコールが鳴り(?=。|$)", "ナースコールが鳴りました"},
            {"脈拍(?:は|が)?HR(?=[0-9０-９])", "脈拍は"}, {"(?<=[0-9０-９%％度])と(?=(?:高|低)めで)", "で"},
            {"((?:脈拍?|血圧|体温|熱|血糖値?|酸素|呼吸|[Ss][Pp][Oo]2)[^。、！!？?\\n]{0,10}?)(高|低)め(?:で(?=[、いあ])|に(?=て、))", "$1少し$2く"},
            {"((?:脈拍?|血圧|体温|熱|血糖値?|酸素|呼吸|[Ss][Pp][Oo]2)[^。、！!？?\\n]{0,10}?)(高|低)め(?=です|。|$)", "$1少し$2い"},
            {"((?:脈拍?|血圧|体温|熱|血糖値?|酸素|呼吸|[Ss][Pp][Oo]2)[^。、！!？?\\n]{0,10}?)(高|低)めで(?:した|あった)", "$1少し$2かったです"},
            {"負荷量?が?強く", "体への負担が大きく"},
            {"熟睡(?:されて|して|なさって)(?=い|お)", "ぐっすり眠って"},
            {"((?:背中|背部|皮膚|肌|お尻|臀部|仙骨|かかと|踵|腕|足|腹部|首|顔|陰部)[^。！!？?\\n]{0,12}?)赤身(?!の?(?:魚|肉))", "$1赤み"},
            {"無理に起床を促す(?=こと|の)", "無理に起こす"}, {"(?:全量|全部)の?摂取を促す(?=こと|の)", "全部食べるように勧める"},
            {"(朝食|昼食|夕食|食事|おやつ|入浴)の(?:声掛け|声かけ|声がけ)のため(?=、|に|[\\p{IsHan}])", "$1の時間だと知らせるため"},
            {RECORD + "(?![^。！!？?\\n]*(?:が|毎|いつ|どこ|何))([^。！!？?\\n]*?に)おいでになる(?=[。．]|$)", "$1来られました"},
            // a care record in the honorific present (長女が面会される, 全量召し上がる, 良眠される): "will visit", "must eat", "sleep!" in
            // both languages; the past (面会されました) is read right. Only at the sentence end, and not with a time ahead or a habit
            {RECORD + "([^。！!？?\\n]*?)(?<!癒)される(?=[。．]|$)", "$1されました"},
            {RECORD + "([^。！!？?\\n]*?)召し上がる(?=[。．]|$)", "$1召し上がりました"},
            // なると as an item of a list of foods (なると、ラーメン、餃子。) was read as "then" (そうなると): なると巻き.
            // Only as a whole item among bare nouns (no particle or verb ending), so 大人になると、… and なると、大変。 stay
            // 熱は下がりましたが、…: "I brought the fever down" (Vietnamese, fix_1, made-up sentences, 2026-12-31); 熱が is right in both
            {"(?<=^|[。、！!？?\\s])熱は(?=下がり)", "熱が"},
            // a word with two senses, chosen by the words around it (own sentences, 2026-12-31): 薬が切れて…痛がって came out as "ran out of medicine",
            // 痛み止めが切れる時間 as "expires" (Vietnamese); ran out (もらって, 注文, 処方 ... in the sentence) stays
            {"(?<!\\p{IsHan})((?:お?薬|痛み止め|鎮痛剤|眠剤|睡眠薬|眠り薬|座薬|坐薬))が(?:切れ|きれ)(?=(?:て|る|た|かけ|そう)[^。！!？?]*(?:痛|眠れ|苦し|効|うなって|うなされ|唸)|(?:る|た)(?:時間|頃|ころ))(?![^。！!？?]*(?:もら|取りに|とりに|買|注文|処方|補充|受診|足りな|在庫|薬局|頼ん|届))", "$1の効き目が切れ"},
            // 痰が切れません, 切れなかったので: "phlegm comes out" (Vietnamese, the negation lost); お腹が下っています: "the stomach is empty" (Nepali), "overflowing" (Vietnamese)
            {"痰が切れません(?!でした)", "痰を出しにくいです"}, {"痰が切れ(?:ない(?!よう|で)|にくい)", "痰を出しにくい"},
            {"痰が切れなかった", "痰が出せなかった"}, {"痰が(?:切れ|出せ)ませんでした", "痰を出しにくかったです"},
            {"(?:お腹|おなか)が下って(?=い|て|しま)", "下痢をして"},
            // 容体は峠を越えました: "crossed the mountain pass" (Vietnamese)
            {"((?:容体|容態|病状|症状)は)峠を越え", "$1危ない時期を越え"},
            // 今夜が峠だそうです: "it ends tonight" (PC thread, 2026-12-31); of work or the weather it stays
            {"^(?![^。！!？?]*(?:仕事|作業|工事|試験|残業|渋滞|雨|雪|風|暑さ|寒さ|猛暑|選挙|交渉))([^。！!？?]*?(?:今夜|今晩|今日|明日|明朝|今週|ここ数日|ここ2、3日|ここ二、三日|この数日))が峠(?=です|だ|でしょう|かも|と(?:言|い)われ)", "$1が命に関わる一番危ない時"},
            // 一命を取り留めました: "I escaped death" (Vietnamese), with 利用者さんが "the resident succeeded in saving a life" (Nepali); 命が助かりました is right in both
            {"^一命を取り留めました(?=[。！!]|$)", "利用者さんの命が助かりました"},
            // 利用者さんが瞳孔が開いています: "the pupils are swollen" (Nepali, the phone's model); with の right in both
            {"^(急に|突然|今|いま)?、?瞳孔が(?=(?:開いて|散大して)います(?:[。！!]|$))", "利用者さんの瞳孔が$1"},
            // 主治医の指示で、明日の朝食は抜きです: "the doctor will skip breakfast" (Vietnamese), おかず抜き "need not skip" (Nepali); なし is right
            // in both. Only with an order or a test: 朝ごはん抜きです of one's own habit stays
            {"(?<=(?:指示|検査|絶食|手術|医師|先生)[^。！!？?]{0,20}(?:朝食|昼食|夕食|食事|おやつ|朝ご飯|昼ご飯|夕ご飯|朝ごはん|昼ごはん|夕ごはん|ご飯|ごはん|おかず|主食)は)抜き(?=です|になります|でお願いします|で[。、])", "なし"},
            {"^なると(?=(?:、[^、。！!？?はがをにでとてたすまもよねかる]{1,8}){2,}[。！!]?$)", "なると巻き"},
            {"(?<=、)なると(?=(?:、[^、。！!？?はがをにでとてたすまもよねかる]{1,8})+[。！!]?$)", "なると巻き"},
            {RECORD + "([^。！!？?\\n]*?)(飲ま|読ま|休ま|入ら|戻ら|帰ら|行か|歩か|座ら|話さ|笑わ)れる(?=[。．]|$)", "$1$2れました"},
            // 野菜ジュースを飲まれました, 新聞を読まれました with nobody named: "you drank" (ne तपाईंले, vi Bạn); with ご本人が both read the
            // one in care (own sentences x ne/vi). Not with が/は/も, a person, a question, nor されました / 見られました (passives in talk)
            {"(?<=^|[。！!？?\\n])(?![」』])(?![^。！!？?\\n]*(?:が|は|も|さん|様|私|僕|自分|あなた|皆|方|か[。？?]|か$))((?:[^。！!？?\\n、]{1,12}、)?)"
                    + "(?=[^。！!？?\\n、]*(?:(?:飲ま|読ま|休ま|入ら|戻ら|帰ら|行か|歩か|座ら)れ|召し上がり)ました(?:[。．]|$))", "$1ご本人が"},
            {"(?<=て)もう([0-9０-９一二三四五六七八九十]+)(か月|ヶ月|カ月|年|週間|日)にな(?=り|る)", "から$1$2にな"},
            // 十分間に合います: "within ten minutes" in both languages (vi 2 of 3, ne 3 of 3); 余裕で間に合います is right
            {"(?<![0-9０-９一二三四五六七八九十百千])[十充]分間に(?=合|あ[いうえわ])", "余裕で間に"},
            // 痛み止めは、あと四時間空けてください: "keep it firm for 4 hours", "4 hours are left" (Nepali, both models)
            {"((?:薬|くすり|痛み止め|鎮痛剤|解熱剤|睡眠薬|頓服|眠剤)(?:は|を|、|を飲むのは)、?(?:次まで)?)あと([0-9０-９一二三四五六七八九十]+時間)(?:は|ほど|くらい)?(?:空け|開け|あけ)てください", "$1あと$2たってから飲んでください"},
            {"(?<![0-9０-９])[1１一]日おき", "2日ごと"}, {"隔日で|隔日に", "2日ごとに"}, {"隔日", "2日ごと"},
            // //magi.432 every day word needs a right boundary: 今月はつかれた (tired) is not 今月20日れた
            {"(?<=月の?)ついたち" + RB, "1日"}, {"(?<=月の?)ふつか" + RB, "2日"}, {"(?<=月の?)みっか" + RB, "3日"}, {"(?<=月の?)よっか" + RB, "4日"}, {"(?<=月の?)むいか" + RB, "6日"},
            {"(?<=月の?)ようか" + RB, "8日"}, {"(?<=月の?)とおか" + RB, "10日"}, {"(?<=月の?)はつか" + RB, "20日"},
    };
    private static final Pattern[] WORD_P = new Pattern[WORDS.length];
    static { for (int i = 0; i < WORDS.length; i++) WORD_P[i] = Patterns.of(WORDS[i][0]); }

    // 8時10分前 = 7時50分, as the clock is read; 8時10分前後 is about ten past eight
    private static final Pattern BEFORE = Patterns.of("(?<![0-9])([0-9]{1,2})時の?([0-9]{1,2})分前(?!後)");
    // 八時十分前 in kanji: Vietnamese got "before 8:10" (for Nepali KanjiNumber has made it 8時10分前 before this)
    private static final Pattern KANJI_BEFORE = Patterns.of("(?<![0-9０-９〇一二三四五六七八九十百])(?:十[一二]?|[一二三四五六七八九])時の?(?:五|十五|十|二十)分前(?!後)");
    /** 血圧が上百八十、下百十です: the lower one came out as 11 (Nepali, the phone's own model) */
    private static final Pattern PRESSURE = Patterns.of("(?<=血圧[^。！!？?]{0,16}[上下](?:が|は|の)?)[一二三四五六七八九]?百(?:[一二三四五六七八九]?十)?[一二三四五六七八九]?(?![一二三四五六七八九十百千万])|(?<=血圧[^。！!？?]{0,16}[上下](?:が|は|の)?)[四五六七八九]十[一二三四五六七八九]?(?![一二三四五六七八九十百千万])");
    private static final Pattern SHARE = Patterns.of("(?<![0-9])([0-9]{1,2})分の([0-9]{1,2})(?![0-9])(?!セット|回|本|錠|秒|個|枚|杯|粒|包|日|人|時|種|袋|件|歩|キロ|km|kg|mg|ml|cm)");
    // //magi.432 not when a counter follows: 30分の3セット is three sets of 30 minutes, not 3/30
    /** 4分の3錠: "4/3 tablets" in Nepali (made-up sentences, both small models, 2026-12-31); 3/4錠 is right in both languages */
    private static final Pattern SHARE_OF_ONE = Patterns.of("(?<![0-9])([2-4])分の([1-3])(?=錠|粒|包|カプセル|枚|個|杯|本|袋)");

    // 薬を3錠半: "3 टोक एक चक्की", 1時間半 "1 hour 3 minutes" in Nepali, 粉薬を1包半 "some packs", お茶を1杯半 "wine" in Vietnamese; 3.5錠 is right
    // (own sentences, the phone's own model, 2026-12-31). Not 1日半錠 (half a tablet a day), 2個半額, 明日半休
    private static final String SOME = "(?<![0-9０-９〇一二三四五六七八九十百千.．,，:：/／\\-])([0-9０-９]{1,3}|[一二三四五六七八九])";
    private static final String HALF = "(?:半|と半分)(?!泣き(?!続|ま)|[錠袋杯枚分量額年月日粥端数袖角期周切丁玉ばズ]|包(?!帯)|休(?![みんもむま憩])|減(?![りっらるれ少])|本(?![をが人])|個(?![室人])"
            + "|熟(?!睡)|身(?!体)|生(?![き活])|焼(?![いきく])|煮(?![てこまる込])|世(?!話)|透(?!析)|開(?![けい始])|面(?![会談倒])|カップ|コップ|パック)";
    private static final Pattern HALVED = Patterns.of(SOME + "((?<=[二三四五六七八九])錠|包|杯|袋|本|枚|合|キロ(?:グラム|メートル)?|単位)" + HALF);
    private static final Pattern HALVED_NE = Patterns.of(SOME + "(錠|個|粒|切れ|カプセル|時間|日間?|週間|(?:か|ヶ|カ|ケ|ヵ|箇)月間?|年間?|分)" + HALF);

    /** 3錠半 -> 3.5錠, 一杯半 -> 1.5杯, 1分半 -> 1分30秒 */
    private static String halves(String t, Pattern p) {
        return !t.contains("半") ? t : p.matcher(t).replaceAll(m -> {
            int kanji = "一二三四五六七八九".indexOf(m.group(1)) + 1;
            String n = kanji > 0 ? String.valueOf(kanji) : m.group(1);
            return "分".equals(m.group(2)) ? n + "分30秒" : n + ".5" + m.group(2);
        });
    }

    /** The text for the model. Never throws: on any failure the text comes back as it was. */
    public static String apply(String ja) { return MagiText.pick("phr", () -> applyJava(ja), ja); }

    private static String applyJava(String ja) {
        if (ja == null || ja.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.jaPhrases", "true"))) return ja;
        try {
            // idioms and older words in plain Japanese: done for Nepali before this, for Vietnamese only here (顔が広い, 耳が遠い, 手が離せません)
            String t = SourceWords.ja(JaRequests.rewrite(JaIdioms.rewrite(JaNormalizer.modernize(ja))));
            for (int i = 0; i < WORDS.length; i++) t = WORD_P[i].matcher(t).replaceAll(WORDS[i][1]);
            t = halves(t, HALVED);
            if (t.contains("分前")) t = KANJI_BEFORE.matcher(t).replaceAll(m -> Matcher.quoteReplacement(KanjiNumber.toDigits(m.group())));
            if (t.contains("血圧")) t = PRESSURE.matcher(t).replaceAll(m -> String.valueOf(KanjiNumber.parse(m.group())));
            return share(before(t));
        } catch (RuntimeException e) {
            return ja;
        }
    }

    /** {@link #apply} for Nepali, with the requests that only Nepali gets wrong. Never throws. */
    static String forNepali(String ja) { return MagiText.pick("whone", () -> forNepaliJava(ja), ja); }

    private static String forNepaliJava(String ja) {
        String t = apply(ja == null || !Boolean.parseBoolean(System.getProperty("jane.jaPhrases", "true")) ? ja : JaRequests.notButDo(ja));
        if (t == null || t.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.jaPhrases", "true"))) return t;
        try {
            return JaSubject.givenTo(JaSubject.watched(JaSubject.foundDown(JaSubject.aloneMay(JaBans.forNepali(JaRequests.forNepali(JaSubject.onARound(grouped(halves(t, HALVED_NE)))))))));
        } catch (RuntimeException e) {
            return t;
        }
    }

    // 3000万円 (made 30000000円 by KanjiNumber) came out as 300,000,000 येन, 250万円 as 250,000, 1500万円 garbled; with thousands
    // commas (30,000,000円) all were right (own sentences, production model, 2026-12-29). An amount of four digits and more only
    private static final Pattern UNGROUPED = Patterns.of("(?<![万億千百0-9０-９.,．，:：/\\-])[1-9][0-9]{3,}(?![0-9])(?=円|ドル|ユーロ|ウォン|ルピー|人|名)");

    static String grouped(String t) {
        if (t == null) return t;
        Matcher m = UNGROUPED.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            StringBuilder g = new StringBuilder(m.group());
            for (int i = g.length() - 3; i > 0; i -= 3) g.insert(i, ',');
            m.appendReplacement(sb, g.toString());
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 37度5分, 三十七度八分: "37 độ 5 phút" (five minutes). Body temperatures only, as in {@link KanjiNumber}; for Nepali that class has done it before */
    private static final Pattern TENTHS = Patterns.of("(?<![0-9０-９一二三四五六七八九十百])(?:三十[四五六七八九]|四十[一二]?|[3３][4-9４-９]|[4４][0-2０-２])度[〇一二三四五六七八九0-9０-９]分(?![間後前おほ]|以内)");

    /** 包帯はまだ外さないでください lost its "yet" in 3 of 7 sentences, 今は包帯は外さないでください in none (public model, measured in the Windows version,
     *  its rewrite::ja_model_input_vi, 2026-12-26). 車椅子から降りないで is a place, 痛いから a reason */
    private static final Pattern NOT_YET = Patterns.of("(^|[。！!？?、]\\s*)((?:(?!ので|(?<![一-龯々ァ-ヶー])から|のに|けど|ため|ても|でも|なら|今|いま)[^。、！!？?まだ]){0,14})まだ"
            + "(?=(?:(?!ので|(?<![一-龯々ァ-ヶー])から|のに|けど|ため|ても|でも|なら)[^。、！!？?]){1,14}ないで(?:ください|下さい|ね|よ|[。！!]|$))");

    /** {@link #apply} for Vietnamese: also says who acts in an offer (窓を閉めましょうか -> 私が窓を閉めましょうか). Never throws. */
    public static String forVietnamese(String ja) { return MagiText.pick("whovi", () -> forVietnameseJava(ja), ja); }

    private static String forVietnameseJava(String ja) {
        String t = apply(JaAmounts.toDigits(ja));
        if (t == null || t.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.jaPhrases", "true"))) return t;
        try {
            t = TENTHS.matcher(t).replaceAll(m -> KanjiNumber.toDigits(java.text.Normalizer.normalize(m.group(), java.text.Normalizer.Form.NFKC)));
            return JaBans.forVietnamese(NOT_YET.matcher(JaSubject.add(JaSubject.givenTo(JaSubject.watched(JaSubject.foundDown(JaSubject.aloneMay(JaSubject.takesMedicine(JaRequests.forVietnamese(JaSubject.onARound(t))))))), null, null)).replaceAll("$1今は$2"));
        } catch (RuntimeException e) {
            return t;
        }
    }

    private static final Pattern OPEN = Patterns.of("(?:ください|下さい|ます|ません|ました|ませんでした|です|でした|ないで|いけない|だめ|ダメ)(?:よ|ね|よね)?$");

    /**
     * A finished sentence with 。 at its end, for the model: typed and read off a photo it often has none, and トイレに行ってもいいです came out as "may I go to the toilet"
     * in Vietnamese (public model, 2026-12-29). Not a piece that goes on (来ますから、), a word or a reading of a table.
     */
    public static String closed(String ja) { return ja != null && OPEN.matcher(ja).find() ? ja + "。" : ja; }

    private static String before(String t) {
        Matcher m = BEFORE.matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), x = Integer.parseInt(m.group(2));
            // only the round minutes that are said this way (8時13分前 is a moment before 8:13)
            boolean clock = h >= 1 && h <= 24 && (x == 5 || x == 10 || x == 15 || x == 20);
            m.appendReplacement(b, clock ? (h == 1 ? 12 : h - 1) + "時" + (60 - x) + "分" : Matcher.quoteReplacement(m.group()));
        }
        return m.appendTail(b).toString();
    }

    /** 4分の3 -> 3/4 */
    private static String share(String t) { return share(share(t, SHARE_OF_ONE), SHARE); }

    private static String share(String t, Pattern p) {
        Matcher m = p.matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int of = Integer.parseInt(m.group(1)), n = Integer.parseInt(m.group(2));
            m.appendReplacement(b, n >= 1 && n < of ? n + "/" + of : Matcher.quoteReplacement(m.group()));
        }
        return m.appendTail(b).toString();
    }
}
