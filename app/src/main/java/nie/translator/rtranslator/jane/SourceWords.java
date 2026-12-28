package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * モデルが別の言葉に読む書き方を、同じ意味の、モデルが読める書き方に直す（モデルが読む文だけ。画面と履歴は話したまま）。
 * いまの本番の翻訳モデルで測った結果（自作の文、2026-12-23）:
 * - 日本語: 「月の費用」→ お月さまの費用（चन्द्रमाको खर्च）、「たんが出ます」→ 血・尿・便が出る、「私に捕まってください」→ 逮捕される
 * - ネパール語: सिद्धियो（終わった・なくなった）→「証明されました」、आधा केजी →「50 キログラム」、36.5 डिग्री सेल्सियस →「36.5 度 60 センチ」、
 *   गाला सुनियो（頬が腫れた）→「陰口を聞かれました」
 * - ベトナム語: Mình đi rửa mặt nhé（顔を洗いましょう）→「顔を洗いますね」、Ăn cơm thôi（さあご飯に）→「ご飯だけ食べます」、Bác ngủ chưa?
 *   （もう寝ましたか）→「まだ眠っていますか」、Em bắt đầu được chưa ạ?（始めてもいいですか）→「赤ちゃんは生まれたのですか」、Bác lại đây ngồi →「また座って」
 */
final class SourceWords {
    private SourceWords() {}

    private static final String HAN_KANA = "[\\p{IsHan}\\p{IsKatakana}ー0-9０-９円らちんれこ]";
    // what goes up, stops or is over by itself: 熱は3時に上がります, お風呂は何時に上がりますか, 雨は何時に上がりますか
    private static final String NOT_WORK = "(?<!(?:熱|血圧|体温|血糖|血糖値|気温|温度|値段|料金|給料|時給|雨|幕)(?:は|も|が|、|は、))(?<!(?:風呂|湯|入浴|シャワー|プール)[^。！!？?]{0,12})";
    /** 赤ちゃんの息をして(い), もう息をして(い); not 鼻で息をして, うまく息をして */
    private static final String DISHES = "卵|たまご|玉子|えび|エビ|海老|かに|カニ|そば|うどん|パン|おもち|お餅|餅|もち|納豆|グレープフルーツ|みかん|りんご|バナナ|刺身|お刺身|生もの|生魚|魚|肉|ピーナッツ|ナッツ|くるみ|チーズ|ヨーグルト|ゼリー|お菓子|おやつ|甘いもの|硬いもの|固いもの";
    private static final String NO_BREATH = "(?<=^|[。、！？!?…\\s]|[のはも]|もう|全然|全く|まったく)息をして(?:い)?";
    /** at the head of a sentence, after a word of time at most: nobody is named before it */
    private static final String NOBODY = "(?<=^|[。！!？?\\s]|(?:大変です|すみません|今|さっき|先ほど)、)";
    /** what the staff ask one another to do for the one in care (not 頭を打ったので、病院に行きます, said of oneself) */
    static final String CARE_FOR = "(?=[^。！!？?]{0,40}(?:入れ|動かさ|起こさ|立たせ|歩かせ|寝かせ|座らせ|飲ませ|食べさせ|冷や|呼ん|見守|見てい|様子を見|安静に|離れ)[^。！!？?]{0,16}(?:ください|下さい))";
    private static final Object[][] JA = {
            // Emergencies with nobody named (public model, 2026-12-28). 窒息しています came out as "is breathing" / "must be" in Nepali and "I am choking" in Vietnamese
            {Patterns.of(NOBODY + "(?=窒息し(?:て(?:い(?:ます|ました|る|た)|しま)|ました|た|そう))"), "利用者さんが"},
            // けいれんしているので、口に物を入れないで / やけどをしたので、冷やして: "you", "I" in Vietnamese
            {Patterns.of(NOBODY + "(?=(?:(?:けいれん|痙攣)(?:を?し|を起こし)て(?:い(?:る|ます))|(?:やけど|火傷)を?し(?:た|ている|ています|ました))(?:ので|から))" + CARE_FOR), "利用者さんが"},
            // 足が折れているかもしれないので、立たせないで: "your leg may be broken, do not let me stand" in Vietnamese
            {Patterns.of(NOBODY + "(?=(?:足|脚|腕|手|手首|足首|腰|肋骨|骨)(?:の骨)?が折れて)" + CARE_FOR), "利用者さんの"},
            // 胃ろうの方なので、口から食べさせないで: "you are a feeding tube" in Nepali, "as I have one" in Vietnamese
            {Patterns.of(NOBODY + "(胃ろう|胃瘻)の(?:方|人)(?=(?:なので|だから|ですから|ですので))"), "利用者さんは$1"},
            // 尿バッグは膀胱より低い位置に下げて: "take it away" in Nepali
            {Patterns.of("(?<=(?:尿|蓄尿|採尿)バッグ[はを])([^。、！!？?]{0,16}(?:位置|所|ところ|場所)に)下げて"), "$1つるして"},
            // 右側を下にしないでください (a pressure sore): "do not open it to the right" in Nepali
            {Patterns.of("([右左](?:側|半身)?を下に)しないで(?=ください|下さい|ね|[。！!]|$)"), "$1して寝かせないで"},
            // 尿は朝から350ミリリットル出ました came out as "drank the urine" in Vietnamese; with が it is right
            {Patterns.of("(?<=^|[。、！!？?\\s])(尿|お小水)は(?=[^。、！!？?]{0,12}[0-9０-９〇一二三四五六七八九十百千]{1,8}(?:ミリ|ml|mL|cc|㏄|リットル)[^。、！!？?]{0,8}出(?:ました|ています|た|て))"), "$1が"},
            // 奥さんに食べさせてもらっていました: "was eaten by his wife" in Vietnamese; who feeds is the subject. Not a request (〜てもらってください)
            {Patterns.of("((?:さん|さま|様|家族|職員|妻|夫|母|父|娘|息子|姉|妹|兄|弟|嫁|孫))に((?:ご飯|食事|お昼|朝食|昼食|夕食|おやつ)を)?食べさせてもらって(?=い(?:ます|ました|る|た)|ます|ました|る|た)"), "$1が$2食べさせてくれて"},
            {Patterns.of("((?:さん|さま|様|家族|職員|妻|夫|母|父|娘|息子|姉|妹|兄|弟|嫁|孫))に((?:ご飯|食事|お昼|朝食|昼食|夕食|おやつ)を)?食べさせてもら(?:い(ました)|っ(た))(?!ら|り)"), "$1が$2食べさせてくれ$3$4"},
            // 転んだところは誰も見ていません: "the place", in both languages
            {Patterns.of("(転んだ|倒れた|落ちた|転倒した|転落した)ところ[はを](?=(?:誰|だれ)も見て)"), "$1のを"},
            {Patterns.of("(?:転ぶ|こける)ところ[はを](?=(?:誰|だれ)も見て)"), "転んだのを"}, {Patterns.of("(?:倒れる)ところ[はを](?=(?:誰|だれ)も見て)"), "倒れたのを"},
            // 吊り上げたら heard as 釣り上げたら came out as catching a fish; for the lift, 持ち上げ is right in both languages. Fish and prices stay
            {Patterns.of("(?:釣|(?<![まきうい])つ)り(?=[上下]げ)(?![^。！!？?\\n]{0,30}(?:魚|釣り|(?:海|川|船)[でかにの]|竿))(?<!(?:魚|鯛|鯉|鮎|マグロ|(?:海|川|船)[でかにの]|竿|匹|価格|料金|値段|家賃|金利|相場|目を)[^。！!？?\\n]{0,20}(?:釣|つ)り)"), "吊り"},
            {Patterns.of("吊り上げ(?=ま[すし]|る|た|て|ると|れば)(?<!(?:価格|料金|値段|家賃|金利|相場|目を|眉)[^。！!？?\\n]{0,10}吊り上げ)"), "持ち上げ"},
            // リフトで吊って、車椅子に移します came out as pulling, or as hanging in the air
            {Patterns.of("(リフトで(?:体を)?|(?:体|からだ|身体)を(?:リフトで)?)[吊釣](?:り下げ(?=[てた])|っ(?=[てた]))"), "$1持ち上げ"},
            // 落ちるとかないよね？ came out as "it will not fall" said by the speaker: the check of the safety is a question, "no fear of falling, is there?"
            {Patterns.of("((?:落ち|転[びぶげが]|転落す|転倒す|倒れ|外れ|はずれ|ずれ|止ま|混ざ|切れ|抜け|漏れ|もれ|こぼれ|ぶつか|当た|挟ま|はさま|壊れ|破れ|滑|すべ|詰ま|つま|痛くな)る?)(?<=[るぶ])とか(?:は|って)?(?=(?:ない(?:です)?|ありません)よね)"), "$1心配は"},
            {Patterns.of("(?<=\\p{IsHan}\\p{IsHiragana}{0,2}[うくぐすつぬぶむる]|(?:す|な|れ|け|ね|て|げ)る)(?<!おむつ|くつ)とか(?:は|って)?(?=(?:ない(?:です)?|ありません|なかった(?:です)?|ありませんでした)よね)"), "ことは"},
            {Patterns.of("(?<=[うくぐすつぬぶむる](?:ことは|心配は))((?:ない(?:です)?|ありません|なかった(?:です)?|ありませんでした)よね)(?=。|$)。?"), "$1？"},
            {Patterns.of("(?<=[ただ]り)とか(?:は)?ない(?=(?:です)?よね)"), "しない"}, {Patterns.of("(?<=[ただ]りしない)((?:です)?よね)(?=。|$)。?"), "$1？"},
            // 抗生剤は、症状がなくなっても最後まで飲んで came out as "until the symptoms are gone" in Vietnamese; with the condition first it is right
            {Patterns.of("(?<=^|[。！!？?\\s])((?:この|その)?(?:お薬|薬|抗生剤|抗生物質|抗菌薬|抗菌剤|錠剤|粉薬|カプセル|シロップ))は、?([^。、！!？?は]{1,14}(?:なくなって|無くなって|下がって|治って|消えて|良くなって|よくなって|止まって|引いて|楽になって)も)、?最後まで(?=飲)"), "$2、$1は最後まで"},
            // お風呂を嫌がっています came out as "wants to bathe" in Nepali, シャワーを嫌がって as "does not want to drink the shower"
            {Patterns.of("お?風呂(?=を嫌が)"), "入浴"}, {Patterns.of("シャワー(?=を嫌が)"), "シャワーを浴びるの"},
            // 転んだところは見ていません: did not see it happen; read as "did not see the place"
            {Patterns.of("(転んだ|転倒した|倒れた|落ちた)(?:ところ|所)(?=[はを]見て(?:い)?(?:ません|ない|なかった))"), "$1瞬間"},
            // 卵のアレルギーがあるので、出さないで came out as "do not take it outside" in Vietnamese; おもちは…ので出しません as "does not come out"
            {Patterns.of("(アレルギー(?:が(?:ある|あります)|な)?(?:の|ん)で、?|(?:" + DISHES + ")(?:は|を|も)、?(?:絶対に?|決して)?)出さないで"), "$1あげないで"},
            {Patterns.of("((?:" + DISHES + ")は、?[^。、！？!?]{0,12}(?:ので|から)、?)出し(?=ません|ていません)"), "$1あげ"},
            // 看護師に確認してから came out as "after examining the nurse" in Nepali; asking is right in both languages
            {Patterns.of("(?<=(?:看護師|先生|医師|医者|ドクター|薬剤師|家族|職員|主任|リーダー|責任者)(?:さん|様)?に)確認して(?=から)"), "聞いて"},
            // ご飯がのどに詰まって came out as "Cơn sôi" (a boil) in Vietnamese: what chokes is the food
            {Patterns.of("(?:ご飯|ごはん)が(?=(?:のど|喉)に詰ま)"), "食べ物が"},
            // 吐いたものが気管に入ったかもしれません came out as "could go in" (later) in Nepali: what may already have happened
            {Patterns.of("((?:入|詰ま|落ち|打|飲み込ん|飲ん|ぶつけ|切れ)(?:っ|ん)?(?:た|だ))かもしれ(ません|ないです)"), "$1可能性があります"},
            // 一人で歩くかもしれません came out as "can walk alone" in Nepali: what may happen, not what somebody is able to do
            {Patterns.of("((?:一|1|１)人で[^。、！!？?]{0,10}?(?:立ち上が|起き上が|立|歩|起き|降り|下り|行|出|動|外|触|取|食べ|飲)[ぁ-ん]{0,3}[うくぐすつぬぶむる])かもしれ(ません|ないです)"), "$1可能性があります"},
            {Patterns.of("((?:一|1|１)人で[^。、！!？?]{0,10}?(?:立ち上が|起き上が|立|歩|起き|降り|下り|行|出|動|外|触|取|食べ|飲)[ぁ-ん]{0,3}[うくぐすつぬぶむる])かもしれない(?!です)"), "$1可能性がある"},
            // たん -> 痰, only as a word of its own (not 〜したんが, not 牛のたん)
            {Patterns.of("(?<=^|[。、！？!?\\s「・]|に|は|も|で|の|と|けど)(?<!牛の|豚の)たん(?=(?:が|を|は|も)(?:出|で|から|絡|吸|切|き|つま|詰|多|少|た|溜|ひ|あ|な|取|と|よく))"
                    + "|(?<=黄色い|白い|粘い|ねばい|固い|硬い|かたい|赤い|茶色い|緑色の|黄色の)たん(?=[がをはもので])|(?<=^|[。、！？!?\\s「・]|に|は|も|で|の|と|けど)(?<!牛の|豚の)たん(?=の(?:色|量|吸引|切れ|からみ|絡み|回数)|吸引)"), "痰"},
            {Patterns.of("トロミ"), "とろみ"},
            {Patterns.of("(?<![\\p{IsHan}0-9０-９かカヶケ]|ひと|ふた|この|その|あの|どの|ある|前の|次の|別の|最初の|最後の|今の|同じ|違う)月の(?=費用|利用料|料金|支払|給料|収入|食費|電気代|水道代|ガス代|家賃|回数|負担|予算|生活費|お?小遣い|保険料|手取り)"), "毎月の"},
            {Patterns.of("(?<=" + HAN_KANA + ")でございます(?!か)"), "です"},
            // もう着きましたか: arrived; read as "have you put it on"
            {Patterns.of("(?<=(?:もう|まだ|そろそろ|無事に|さっき|先ほど)、?)着(?:い(?=て|た)|き(?=ま))"), "到着し"},
            // 3日、お通じがありません: for three days, not on the 3rd (5日、何も食べないでください is on the 5th)
            {Patterns.of("(?<![0-9０-９月のと])([1-9１-９]|10)日(?=、?も?(?:お通じ|便|お風呂|風呂|何も食べ|食べて|飲んで|眠れ|寝て))(?=[^。]{0,16}(?:[てで]い?(?:ない|ません)|(?:通じ|便)[がはも]?(?:ない|無い|ありません|出ない|出ません)|眠れ(?:ない|ません))(?!で(?!す)|よう))"), "$1日間"},
            // 便は3日出ていません: for three days; read as "since the 3rd", in Vietnamese even as "has gone since the 3rd"
            {Patterns.of("(?<=お通じ|便|尿|おしっこ|風呂|シャワー|薬|シーツ|パッド|おむつ|オムツ|水分|食事|ご飯|リハビリ)([はがもをに])([1-9１-９]|10)日(?=(?:出(?:な|ません)|(?:出|入っ|浴び|飲ん|使っ|塗っ|替え|換え|変え|交換し|取っ|とっ|摂っ|食べ|し)[てで]い?(?:な(?!いで(?!す)|いよう)|ません)))"), "$1$2日間"},
            // いち、に、さんで立ちますよ
            {Patterns.of("(?:いち|1|１|一)[、,・ ]?(?:に|2|２|二)(?:い)?の?[、,・ ]?(?:さん|3|３|三)、?で、?([^。、！!]{1,14}?)(?:ます(?:よ|ね|からね)?|ましょう(?:か|ね)?)(?=[。！!]|$)"), "3つ数えたら、$1ましょう"},
            // 立ち上がりますよ, said to the person one helps up: let us; read as "I am standing up"
            {Patterns.of("(?<=^|[。！!？?\\s]|さあ、|はい、|じゃあ、|では、|さあ|はい|じゃあ)((?:立ち上がり|起き上がり|立ち|座り|横になり))ますよ(?=[。！!]|\\s*$)"), "$1ましょう"},
            // 佐藤さんに手伝ってもらってください: ask him; read as "he, please help"
            {Patterns.of("(?<=さん|くん|君|誰か|だれか|スタッフ|職員|家族|ヘルパー|看護師|先輩|リーダー|同僚|の人)に手伝ってもらって(?=ください|下さい|ね|[。！!]|$)"), "に手伝いを頼んで"},
            {Patterns.of("(?<!(?:子ども|子供|子|赤ちゃん|犬|猫|孫|母|父|さん)を[^。、]{0,12})(?<=看護師さん|看護師|職員さん|職員|スタッフ|リーダー|ヘルパーさん|家族)に見てもらって(?=ください|下さい)"), "に見せて"},
            // 田中さんの着替えをお願いします is said to the helper; read as "Tanaka-san, please change"
            {Patterns.of("(?<=さん|くん|君|様|さま)の(?:お風呂|風呂|入浴)をお願い(?=し|いた|致|でき)"), "のお風呂の介助をお願い"},
            {Patterns.of("(?<=さん|くん|君|様|さま)の(?:お?トイレ|お手洗い)をお願い(?:します|いたします|致します)"), "をトイレに連れていってください"},
            {Patterns.of("(?<=さん|くん|君|様|さま)の(?:お?着替え)をお願い(?:します|いたします|致します)"), "の着替えを手伝ってください"},
            {Patterns.of("(?<=さん|くん|君|様|さま)の((?:お?口腔ケア|お?口のケア|歯磨き|歯みがき|体位(?:交換|変換)|検温|血圧測定|バイタル(?:測定|チェック)?|爪切り|歩行介助|水分補給|服薬(?:介助)?|点眼|体操|リハビリ|身支度|整容|洗髪|清拭|耳掃除|ひげ剃り|髭剃り|誘導))をお願い(?:します|いたします|致します)"), "の$1をしてあげてください"},
            {Patterns.of("(?<=さん|くん|君|様|さま)に(お?薬)をお願い(?:します|いたします|致します)"), "に$1を渡してください"},
            {Patterns.of("(?<=さん|くん|君|様|さま)に(?:は)?、?とろみを(?=つけ|付け)"), "の飲み物にとろみを"},
            {Patterns.of("(?<=(?:さん|くん|君|様|さま)に)((?:お?薬|お?水|水分|お?茶|牛乳|スープ)を)飲んでもらって(?=ください|下さい|ね|[。！!]|$)"), "$1飲ませて"},
            {Patterns.of("(?<=(?:さん|くん|君|様|さま)に)(お?水分を)(?:取|摂|と)ってもらって(?=ください|下さい|ね|[。！!]|$)"), "$1飲ませて"},
            {Patterns.of("(?<=(?:さん|くん|君|様|さま)に)((?:(?:ご飯|ごはん|お?食事|お?昼|朝食|昼食|夕食|お?かゆ|おやつ)を)?)食べてもらって(?=ください|下さい|ね|[。！!]|$)"), "$1食べさせて"},
            // お皿を下げてください: clear it away; read as "rub it off", "put it down". 交代してください: take my turn, not "change it"
            {Patterns.of("(?<=(?:皿|食器|お膳|トレー|トレイ|お盆|コップ|茶碗|お椀|湯のみ|湯呑み)を)下げ(?=て|ま)"), "片付け"},
            {Patterns.of("(?<=^|[。、！!？?\\s]|私と|誰か)交代して(?=ください|下さい|もら|くれ)"), "代わって"},
            // 上がる = to finish work: お先に上がります, 5時に上がります; read as "I climb", "I set off"
            {Patterns.of("(?<=^|[。、！!？?\\s]|は)" + NOT_WORK + "(お先に|(?:午前|午後|朝|夜)?[0-9０-９]{1,2}時(?:半|[0-9０-９]{1,2}分)?に|定時[にで])上がり(?=ます(?!か))"), "$1帰り"},
            {Patterns.of("(?<=^|[。、！!？?\\s]|は)" + NOT_WORK + "何時に上がり(?=ます(?:か|？|\\?))"), "何時に仕事が終わり"},
            {Patterns.of("(?<!(?:風呂|湯)[^。、]{0,8})(?<=先に|今日は|今日はもう|今日はこれで)上がって(?=(?:も)?(?:いい|良い|大丈夫)(?:です|よ|[。！!]|$)|ください|下さい|ね)"), "帰って"},
            // もう上がっていいですよ: out of the bath, or done for today; read as "you may climb"
            {Patterns.of("(?<=^|[。、！!？?\\s]|もう|から|そろそろ|今日は)上がって(も)?(?=(?:いい|良い|大丈夫)(?:です|よ|[。！!]|$))"), "出て$1"},
            // どうぞ、上がってください: come in; not a meal (どうぞお上がりください, said over the food)
            {Patterns.of("(?<=どうぞ|どうぞ、)上がって(?=ください|下さい)"), "入って"}, {Patterns.of("(?<!(?:ご飯|料理|冷め|食べ|食事|お茶|菓子|果物|うち)[^。]{0,20})(?<=どうぞ|どうぞ、)お上がり(?=ください|下さい)"), "お入り"},
            // ご飯ですよ: it is time to eat; read as "this is rice"
            {Patterns.of("(?<=^|[。、！!？?\\s])((?:朝|昼|お昼|夕|晩)?ご飯|お食事|食事|おやつ|お風呂)です(?=よ[ー～〜]?[。！!\\s]*$)"), "$1の時間です"},
            {Patterns.of("(?<=もうすぐ|そろそろ|もう少しで)((?:朝|昼|お昼|夕|晩)?ご飯|お食事|食事)です"), "$1の時間です"},
            {Patterns.of("一緒について(?:い|行)って(?:あげて)?(?=ください|下さい|もら|ね)"), "一緒に行ってあげて"},
            // 薬を間違えて渡しました: the wrong medicine
            {Patterns.of("薬を間違えて(?=渡|飲|出し|配|塗)"), "間違った薬を"},
            // 私に捕まってください: hold on to me (not arrested)
            {Patterns.of("(?<!警察|警官|お巡りさん|おまわりさん|刑事|犯人|泥棒|敵|鬼)に捕まって(?=ください|下さい|いて(?:ください|下さい|ね|もら)|もら[えっい]|ね|よ)"
                    // 店員に捕まって、怒られた: caught; only what one holds on to may be followed by anything
                    + "|(?<=私|わたし|わたくし|僕|ぼく|俺|おれ|ここ|こっち|こちら|そこ|これ|それ|手すり|手摺り|手摺|柵|バー|棒|杖|歩行器|腕|肩|手|首|体|からだ|背中|椅子|いす|壁|ロープ|紐|ひも|つり革|吊革|取っ手)に捕まって"), "につかまって"},
            // 国では, 国に帰る: the speaker's own country, not "this country"
            {Patterns.of("(?<=^|[。、！？!?\\s「]|は、?)国(?=では|で(?:看護|介護|働|大学|勉強|結婚|先生)|に(?:帰|電話|送金|いる|います)|の(?:家族|両親|母|父|料理|食べ物|言葉|友達|祭))(?![^。、！？!?]{0,20}(?:制度|法律|政策|予算|補助|助成|基準|方針|決ま|決め|定め))"), "自分の国"},
            // everyday talk (2026-12-24): what came out as its opposite, or as something else
            // この料理はまずいです: "delicious" (Vietnamese), "difficult" (Nepali). Not それはまずい (that is bad)
            {Patterns.of("(?<=(?:料理|ご飯|ごはん|食事|おかず|弁当|給食|スープ|味噌汁|お茶|コーヒー|水|薬|パン|肉|魚|野菜|果物|麺|うどん|そば|ラーメン|カレー|酒|ビール|店|味)(?:は|が|も|って)、?(?:とても|すごく|かなり|ちょっと|少し|ちょい|本当に|めちゃくちゃ)?)(?:まず|不味)(?=い|かった|く(?!な[いか]))"), "おいしくな"},
            {Patterns.of("(?:まず|不味)(?=い(?:料理|ご飯|ごはん|食事|おかず|弁当|給食|スープ|味噌汁|お茶|コーヒー|水|薬|パン|肉|魚|野菜|果物|麺|うどん|そば|ラーメン|カレー|酒|ビール|店|食べ物|飲み物))"), "おいしくな"},
            // 昔は細かったです: one was thin; "very careful" (Vietnamese)
            {Patterns.of("(?<=(?:昔|前|以前|当時|頃|ころ|若い時|若いとき|結婚前)(?:は|も)、?(?:私は|私も)?(?:もっと|もう少し|とても|すごく|かなり|今より|ずっと)?)細かったです"), "痩せていました"},
            {Patterns.of("(?<=(?:昔|前|以前|当時|頃|ころ|若い時|若いとき|結婚前)(?:は|も)、?(?:私は|私も)?(?:もっと|もう少し|とても|すごく|かなり|今より|ずっと)?)細かった"), "痩せていた"},
            // 眠りが浅い: "sleeps deeply" (Nepali)
            {Patterns.of("(?:眠り|睡眠)[がはも]浅(?=い(?!二度寝|眠り|睡眠)|く|かった)"), "ぐっすり眠れな"},
            // 目が回りました: "felt lazy" (Nepali). Not 忙しくて目が回る
            {Patterns.of("(?<!忙し[^。、]{0,6}、?)目が回り(?=ます|まし|そう)"), "めまいがし"}, {Patterns.of("(?<!忙し[^。、]{0,6}、?)目が回っ(?=て|た)"), "めまいがし"},
            {Patterns.of("(?<!忙し[^。、]{0,6}、?)目が回る(?!ほど|くらい|ぐらい|よう)"), "めまいがする"},
            // 朝が苦手です, 朝に弱いんです: to get up early is hard; "I fall asleep easily in the morning"
            {Patterns.of("(?<=^|[。、！？!?\\s]|私は|僕は|実は)朝(?:が|は|に)(?:苦手|弱い(?=です(?!か)))"), "朝起きるのが苦手"}, {Patterns.of("(?<=^|[。、！？!?\\s]|私は|僕は|実は)朝(?:が|に)弱い(?=ん|の)"), "朝起きるのが苦手な"},
            {Patterns.of("(?<=^|[。、！？!?\\s]|私は|僕は|実は)朝(?:が|に)弱くて"), "朝起きるのが苦手で"},
            {Patterns.of("(?<![一二三四五六七八九十0-9０-９毎同前翌当休祝平])日に焼け(?=て|た|ま)"), "日焼けし"},
            {Patterns.of("猫舌(?=です|なん|なの|で|だ)"), "熱い食べ物が苦手"},
            // 足にタコができました: a callus, not an octopus
            {Patterns.of("(足の裏|足の指|足|手のひら|手|指|かかと|踵)に(?:も)?(?:タコ|たこ|胼胝)が(?:でき|出来)(?=ま)"), "$1の皮が硬くなり"}, {Patterns.of("(足の裏|足の指|足|手のひら|手|指|かかと|踵)に(?:も)?(?:タコ|たこ|胼胝)が(?:でき|出来)(?=て|た)"), "$1の皮が硬くなっ"},
            {Patterns.of("(足の裏|足の指|足|手のひら|手|指|かかと|踵)に(?:も)?(?:タコ|たこ|胼胝)があり(?=ます)"), "$1の皮が硬くなってい"}, {Patterns.of("(足の裏|足の指|足|手のひら|手|指|かかと|踵)に(?:も)?(?:タコ|たこ|胼胝)がある"), "$1の皮が硬くなっている"},
            // 野菜は嫌いじゃないです: "I do not like vegetables" (Nepali, 5 of 6). 嫌いなわけじゃない too with the model of 12-24. Not 食わず嫌い, 負けず嫌い, 人間嫌い
            {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)ない(?=です(?!か|よね))"), "わりと好き"}, {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)ありませんでした(?!か)"), "わりと好きでした"},
            {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)ありません(?!か|でし)"), "わりと好きです"}, {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)ない(?=ん(?!ですか|？|\\?)|の(?!ですか|か|？|\\?))"), "わりと好きな"},
            {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)ない(?=けど|から|し|[。！!]|と|$)"), "わりと好きだ"}, {Patterns.of("(?:(?:別に|べつに|全然|全く|そんなに|それほど)、?|(?<![\\p{IsHan}ず]))(?:嫌い|きらい)(?:なわけ|な訳)?(?:じゃ|では)なかったです(?!か)"), "わりと好きでした"},
            // 辛いものは平気です: "I do not eat spicy food" (Vietnamese). Not 平気で (as if it were nothing)
            {Patterns.of("平気(?=です(?!か(?!ら))|でし[たょ](?!か)|だ|な(?!く)|そう|みたい|って感じ|[。、！!]|よ|かな|じゃ|では[なあ]|$)"), "大丈夫"},
            // 好き嫌いはありません: no food one dislikes; "I have no hobby"
            {Patterns.of("(?<!(?:それは|これは|によって|本|映画|曲|音楽|作品|番組)[^。、]{0,12})(?:(?:食べ物|食べもの|食)[のに]は?)?好き嫌い(?=(?:は|が|も)?(?:ありません|ない(?!と)|なく|なし|多|激し|ありますか|ある(?:の|ん)?(?:ですか|？|\\?)))"), "嫌いな食べ物"},
            // 食べられないものはありません: "there is nothing I may leave out" (Nepali)
            {Patterns.of("(?<=^|[。！？!?\\s]|はい、|いいえ、|いや、|特に、)食べられない(?:もの|物|食べ物|食べもの)は(?:特に|とくに|別に|何も)?(?:ありません(?!でした)|ないです)(?!か)"), "何でも食べられます"},
            // 財布を落としました: lost, not let fall; お金を落としました came out as "spent" (Nepali). Not 床に財布を落とす
            {Patterns.of("(?<!に)(財布|お金|現金|切符|定期券|保険証|免許証|診察券|通帳|パスポート|カード)を落と(?=し(?:ま|た|て(?:し|$|[、。])|ちゃ))"), "$1をなく"},
            // 昨日が誕生日でした: "yours" (Vietnamese)
            {Patterns.of("(?<=(?:^|[。！？!?\\s]|実は|はい、)(?:今日|昨日|明日|明後日|今週|来週|先週|今月|来月|先月|[0-9０-９]{1,2}月[0-9０-９]{1,2}日)が)誕生日(?=(?:です|でした|なんです)(?![ねか？?]))"), "私の誕生日"},
            // 私は違うと思います: "I think I am different" (Vietnamese)
            {Patterns.of("私は違うと思います(?!か)"), "私はそうは思いません"},
            // 三人兄弟です: "I am three children" (Nepali)
            {Patterns.of("(?<=^|[。、！？!?\\s])(?:(?:私|僕|俺|うち)[はも])?([2-9２-９二三四五六七八九])人(兄弟|姉妹|きょうだい)(?=です(?!か)|なん(?!ですか)|だ)"), "$2は私を入れて$1人"},
            // ですね。/ ですよね！ at the start (one utterance in seventy): "isn't it?" (Vietnamese)
            {Patterns.of("^(?=です(?:ね|よね)[ー～〜。！!、])"), "そう"},
            // 一緒ですね。私も毎日食べています: the same as I, not "we are together"
            {Patterns.of("^一緒(?=ですね[ー～〜。！!、])"), "同じ"},
            // うわー大変ですね, おー釣りですか: an interjection run into the word after it; "damn", "change" (the money)
            {Patterns.of("^(おー+|へー+|うわー+|わー+|えー+|あー+)(?=[\\p{IsHan}\\p{IsKatakana}&&[^ー]])"), "$1、"},
            // 大事ですね。 alone: "how worrying" (Vietnamese), "very serious" (Nepali): read as 大事 (おおごと)
            {Patterns.of("(?<=^|[。！？!?…\\s])大事(?=(?:です|だ)(?:よ|ね|から|もの|もん|[ー～〜。！!、]|$))"), "大切"},
            // 年子の弟, うちの子は年子です: a year apart; "an elder younger brother" (Nepali), "born in different years" (Vietnamese). Not 今年子どもが
            {Patterns.of("(?<![\\p{IsHan}0-9０-９])年子(?=[のでなだがはとにを。、！？!?]|$)"), "1歳違い"},
            // 独語が多いです: talking to oneself; "speaks German" (both)
            {Patterns.of("(?<!\\p{IsHan})独語(?!学|圏|訳|辞|教|で(?:話|書|言))"), "独り言"},
            // 食べないと昼まで持ちません: cannot hold out; "will not reach lunch" (Vietnamese). Not of things (電池が昼まで持ちません)
            {Patterns.of("(?<=(?:食べ|飲ま|寝|休ま|取ら|とら)ない(?:と|では|まま(?:では)?|で)、?[^。、がは]{0,8}まで)(?:持ち|もち|保ち)ません"), "耐えられません"},
            {Patterns.of("(?<=(?:食べ|飲ま|寝|休ま|取ら|とら)ない(?:と|では|まま(?:では)?|で)、?[^。、がは]{0,8}まで)(?:持た|もた|保た)ない(?=です|ん(?:です|だ)|から|ので|し|よ|[。！!]|$)"), "耐えられない"},
            // calls for help (2026-12-24, 12 forms each). 息をしていません: "you do not breathe" (Vietnamese), "has not swallowed a breath" (Nepali)
            {Patterns.of("(?<=[^。、！？!?…\\s])が(?=息をして(?:い)?(?:な[いかけくさ]|ません))"), "の"},
            {Patterns.of(NO_BREATH + "(?:ませんでした|なかったです)"), "息が止まっていました"}, {Patterns.of(NO_BREATH + "(?:ません|ないです)"), "息が止まっています"},
            {Patterns.of(NO_BREATH + "なかった"), "息が止まっていた"}, {Patterns.of(NO_BREATH + "なければ"), "息が止まっていれば"}, {Patterns.of(NO_BREATH + "なくて"), "息が止まっていて"},
            {Patterns.of(NO_BREATH + "ない(?=よう|みたい|ん(?:です|だ|じゃ)|ので|から|とき|時|場合|[。！!？?…]|$)"), "息が止まっている"},
            // けいれんしました: "I" (Vietnamese), "mental weakness" (Nepali)
            {Patterns.of("(?<=けいれん|痙攣)(?:を)?し(?=[たてま]|そう|な[いか]|やす)"), "を起こし"}, {Patterns.of("(?<=けいれん|痙攣)(?:を)?する"), "を起こす"},
            {Patterns.of("あお(?:む|向)け(?=[のにでだはが、。！？!?]|$)"), "仰向け"},   // "on his back, pulled over him" (Nepali)
            // そばを離れないでください: "do not leave the noodles" (both languages)
            {Patterns.of("そば(?=(?:を|から)(?:離|はな)れ)"), "側"},
            // 次に来る日はいつですか: "when does the next day come" (both languages)
            {Patterns.of("次に来る日は(?=、?何曜日)"), "次回は"},
            {Patterns.of("次に来る日は(?=[^。]*(?:です|でしょう|だ|いつ|[？?]))"), "次に来るのは"}, {Patterns.of("次に来る日が(?=決ま|わか|分か)"), "次回の日が"},
            {Patterns.of("次に来る日を(?=教え|知らせ|決め|書|聞|確認)"), "次はいつ来るか、"},
            // 息が苦しくなったら、すぐに止めてください: "hold your breath" (Vietnamese)
            {Patterns.of("((?:息|呼吸)[^。！!？?を]{0,12}(?:苦し|くるし|つら|辛)[^。！!？?を]{0,14})止めて(?=くだ|下さ|ね|[。！!]|$)"), "$1やめて"},
            // 自分の名前が言えません is said of the patient, not of oneself: "I cannot say my name" (both languages)
            {Patterns.of("(?<=^|[。、！？!?…\\s])(?=(?:もう)?自分の(?:名前|なまえ)(?:が|も|を)(?:言え|いえ|答えられ|わから|分から|わかりま|分かりま|思い出せ)(?:な[いかく]|ません|せん)(?!か))"), "本人は"},
            // それで持ちますか？: "will you hold it?"; not 駅まで持ちますか (shall I carry it?)
            {Patterns.of("(?<=(?:なし|それ|これ|だけ)で|(?:昼|朝|夜|夕方|晩|明日|あした|今日|週末|夕食|昼食|[0-9]時)まで)持ちますか"), "大丈夫ですか"},
            // 家で寝ています。そちらは？: "where are you?"; the same as あなたは？, which has a hint in FixedTerms
            {Patterns.of("(?<=[。、！？!?…])(?<!" + JaSubject.THESE + ")(\\s?(?:ちなみに、?)?)(?:そちら|そっち)は(?=？$)"), "$1あなたは"},
            // --- everyday talk
    };

    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F\\u200D]", START = "(?<!" + LETTER + ")", END = "(?!" + LETTER + ")", LAST = "\\s*(?:[।.!?,]|$|(?:है|नि|त|रे|भने|होला|तर|किनभने)" + END + "|भन)";
    private static final String SWELLS = "(?:खुट्टा|गोडा|हात|घुँडा|घुंडा|गाला|आँखा|अनुहार|गिजा|औँला|औंला|पैताला|कुर्कुच्चा|ओठ|जोर्नी|काँध|घाँटी|जीउ|शरीर)(?:मा|हरू|हरु)?";
    // म हिजो काममा गइन (I did not go; written गइनँ) lost its last sound sign in most typed text and was read as "I went"; उनी गइन् is "she went"
    private static final String PAST = START + "न?(?:(?:गर|देख|सुन|भन|बोल|सुत|बस|उठ|हिँड|हिड|दौड|लड|भेट|चिन|बुझ|बिर्स|सम्झ|राख|किन|बेच|पढ|लेख|सिक|सक|पर्ख|कुर|खोल|छोड|छाड|समात|तान|हार|जित|हाँस|टेर|मान|मार|काट|फाल|फर्क|पुग|पस|निस्क|चढ|ओर्ल|घुम|खेल|नाच|तिर|माग|सोध|खोज|हेर|जाँच|नाप|फेर|सोच|रोज|छान|रोक|भाग|बाँच|चोर|चाह|जान|झर|डुल|लुक|थाक|भोग)ि"
            + "|(?:खा|पि|ग|आ|पा|दि|लि|थि|भ|रो|गा|छु|धु|नुहा|पका|ल्या|पठा|बना|देखा|सिका|बता|सुना|सुता|लगा|हरा|जिता|लुका|रिसा|निदा|चला|बिता|फर्का|हटा|बचा|भेटा|कमा|बजा|डरा|गुमा|जगा|उठा|खुवा|पिया|हिर्का|ठोक्का|घटा|बढा|मिला|सजा|बुझा|सुका|छुटा|छुट्या)इ)न";
    private static final String CLAUSE = "[^।.!?,\\n]", SHE = START + "(?:(?:उनी|तिनी|यिनी|आमा|दिदी|बहिनी|छोरी|भाउजू|भाउजु|काकी|फुपू|हजुरआमा|सासू|बुहारी|श्रीमती|बुढी|केटी|महिला|नर्स|साथी|डाक्टर|को|कोही)" + END + "|" + LETTER + "+(?<!" + START + "(?:मै|पहि|अहि|कहि|ऐ)|कारण|दुखाइ|डर|रोग|औषधि|चिन्ता|आवाज|गर्मी|जाडो|चिसो|ज्वरो|खोकी|थकाइ)ले" + END + ")",
            STOPS = "(?=\\s*(?:[।.!?,]|$)|\\s+(?:तर|किनभने|अनि|भने|नि|है|त|होला)" + END + ")";
    private static final String FIRST = "(?:हिजो|आज|अस्ति|राति|बिहान|दिउँसो|बेलुका|साँझ|अहिले|अहिलेसम्म|अझै|अझैसम्म|केही|केहि|कतै|कहिल्यै|राम्ररी|राम्रोसँग|खाना|भात|औषधि|पानी|चिया|फोन|कुरा|पैसा|चाबी|काम|बिदा|टिकट|समय|थाहा|यसपालि|यसपाली|किन|" + LETTER + "+(?:लाई|मा|बाट|सँग|सम्म|देखि)|(?:खान|जान|आउन|गर्न|भन्न|सुत्न|हेर्न|सुन्न|उठ्न|हिँड्न|बोल्न|भेट्न|दिन|लिन|पिउन|किन्न|पढ्न|लेख्न|बुझ्न|बस्न|निदाउन|सहन|चिन्न|सम्झन|सम्झिन))";
    private static final String HEAD_NE = "(?<=^|[।.!?,]\\s?)", HOW_LONG = "(?:(?:एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|दश|धेरै|निकै|केही|[0-9]+)\\s+(?:दिन|हप्ता|महिना|वर्ष|बर्ष|साल|घण्टा|समय)|लामो\\s+समय)",
            // नआएको, आउनु नभएको: has not come; not नाचेको (danced), नुहाएको (bathed), नजिकिएको
            NOT_YET = "(?!(?:हामी\\s+|हाम्रो\\s+)?भेट(?:घाट)?\\s+न)((?:(?!" + START + "न)[^\\s।.!?,]+\\s+){0,4}?)(?:([^\\s।.!?,]+नु)\\s+न(?=भएको)|न)(?![\\u093A-\\u094D\\u0901-\\u0903]|भेटेको|जिकि)([^\\s।.!?,]*(?:एको|ेको))";
    /** the end of a word, not in a question: फर्सी खाऊ कि? asks whether to eat it */
    private static final String ASKED = END + "(?!\\s*(?:कि|\\?))";
    /** not said of oneself, of a doctor or of the pharmacy */
    private static final String THEIR_DOSE = "(?<=^|[।.!?,]\\s?)((?:(?!" + START + "(?:म|मैले|मेरो|मलाई|हामी|हामीले|हाम्रो|डाक्टर|फार्मेसी|अस्पताल))[^।.!?,]){0,40}?" + START + "औषधि\\s+)";
    private static final Object[][] NE = {
            // Reports of the staff (public model, 2026-12-28). औषधि दिन बाँकी छ: still to be given; read as "the medicine has days left"
            {Patterns.of(THEIR_DOSE + "(?:दिन|खुवाउन)\\s+बाँकी\\s+छ" + END + "(?!\\s*\\?)"), "$1अझै दिएको छैन"},
            {Patterns.of(THEIR_DOSE + "खान\\s+बाँकी\\s+छ" + END + "(?!\\s*\\?)"), "$1अझै खानुभएको छैन"},
            // १० युनिट दिनुपर्नेमा २० युनिट दिएँ: the wrong dose was given; read as "when giving 10, I gave 20"
            {Patterns.of(START + "दिनु\\s?पर्नेमा(?=\\s[^।.!?,]{2,40}\\s(?:दिएँ|दिएछु|दिएँछु|दिइयो|दिइएछ|दिएको)" + END + ")"), "दिनुपर्ने थियो, तर"},
            // पानी बाक्लो नबनाई दिएँछु: given without the thickener
            {Patterns.of(START + "(पानी|चिया|जुस|दूध|सुप)\\s+बाक्लो\\s+नबनाई(?=\\s+(?:दि|खु))"), "बाक्लो नबनाई $1"},
            // अक्सिजन ८८ मा झर्यो: it fell to 88; read as 沈みました
            {Patterns.of("(" + START + "(?:अक्सिजन|प्रेसर|रक्तचाप)[^।.!?,0-9०-९]{0,20}[0-9०-९]{2,3}(?:\\s?(?:%|प्रतिशत))?)\\s?मा\\s+झर्\\x{200D}?यो" + END), "$1 सम्म घट्यो"},
            // औषधि अझै दिएको छैन: not given to the resident yet; read as "the medicine is not out yet"
            {Patterns.of("(?<=^|[।.!?,]\\s?)((?:(?!डाक्टर|अस्पताल|फार्मेसी)[^।.!?,]){0,40}?औषधि\\s+(?:अझै|अहिलेसम्म)\\s+(?:पनि\\s+)?)दिएको(?=\\s+छैन)"), "$1खुवाएको"},
            // पानी खाऊ, हात धोऊ है: drink it, said to a close person; read as "let us" (飲みましょう) or as "give me" (お水をください).
            // In the polite form it is read as the request it is; JaTone gives the tone back
            {Patterns.of(START + "खाऊ" + ASKED), "खानुहोस्"}, {Patterns.of(START + "पिऊ" + ASKED), "पिउनुहोस्"},
            {Patterns.of(START + "लेऊ" + ASKED), "लिनुहोस्"}, {Patterns.of(START + "धोऊ" + ASKED), "धुनुहोस्"},
            {Patterns.of(START + "(बस|गर|सुत|उठ|राख|खोल|हेर|भन)(?=\\s+(?:है|न)\\s*(?:[।!]|$))"), "$1\u094Dनुहोस्"},
            {Patterns.of(START + "पर्ख(?=\\s+(?:है|न)\\s*(?:[।!]|$))"), "पर्खनुहोस्"},
            // पानी खान मन छ के, मैले खाएँ के: के at the end only stresses it; read as a question (飲みたいですか, 何を食べたのですか)
            {Patterns.of("(?<=\\sमन\\s?(?:छ|छैन)|थाहा\\s?(?:छ|छैन)|(?:एको|ेको|िरहेको)\\s?(?:छ|छैन)|\\sलाग्यो|\\sदुख्यो|\\sछु|\\sछैनँ|[ेाि]ँ|एँ|इनँ)\\s+के(?=\\s*(?:[।!]|$))"), ""},
            // थकाइले मरेँ: very tired, nobody died
            {Patterns.of("(?<=^|[।!?,]\\s?)(?:म\\s+(?:त\\s+)?)?थकाइले\\s+मर(?:ेँ|ें|ियो|िसकेँ)" + END), "म धेरै थाकेँ"},
            {Patterns.of("(?<=^|[।!?,]\\s?)(?:म\\s+(?:त\\s+)?)?(भोक|निद्रा|तिर्खा)ले\\s+मर(?:ेँ|ें|ियो|िसकेँ)" + END), "मलाई धेरै $1 लाग्यो"},
            {Patterns.of("(?<=^|[।!?,]\\s?)(?:म\\s+(?:त\\s+)?)?(गर्मी|जाडो)ले\\s+मर(?:ेँ|ें|ियो|िसकेँ)" + END), "मलाई धेरै $1 भयो"},
            // सातो गयो: I was scared stiff; read as "went in July". Not होसै गयो, होस उड्यो: that may be somebody who lost consciousness
            {Patterns.of("(?<=^|[।!?,]\\s?)(?:मेरो\\s+)?(?:त\\s+)?(?:सातो|सातै)\\s+(?:गयो|उड्यो)" + END), "म त झस्किएँ"},
            {Patterns.of("(?<=^|[।!?]\\s?)(?:आ[त]?्?थु|अत्थु)(?=\\s*[,!।])"), "ऐया, तातो"},
            // धन्न केही भएन: luckily; read as "thank you"
            {Patterns.of("(?<=^|[।!?,]\\s?)धन्न(?=\\s)"), "भाग्यवश"},
            // बिचरी हजुरआमा: the poor thing; read as a grandmother without money
            {Patterns.of("(?<=^|[।!?,]\\s?)बिचर[ाीो]\\s+(" + LETTER + "+)(?=\\s*(?:[।!]|$))"), "$1 बिचरा"},
            // फोन बज्यो। उठाउनुहोस्: answer it; read as "wake him up"
            {Patterns.of("(" + START + "फोन\\s+(?:बज्यो|आयो|(?:बजिरहेको|आइरहेको|आएको)\\s?छ)[।,]?\\s+)(?=उठा(?:उ|इ|ऊ))"), "$1फोन "},
            // होस गर्नुहोस्: be careful; read as どうぞ or 意識を戻してください. विचार गरेर हिँड्नुहोस्: with care, not "think and walk"
            // हजुरलाई उठ्न सघाऔं? shall I help you up; read as "would you get up". एकचोटि सघाउनुस्: give me a hand; read as "one place at a time"
            {Patterns.of("(?<=न\\s)सघा(?:औ|ऊ|उ)[ँं](?=\\s*\\?)"), "मद्दत गरौं"},
            {Patterns.of(START + "(?:एक\\s?(?:चोटि|पटक|छिन)|एकछिन)\\s+सघा(?:उनु|इदिनु)(होस्|होला|स्)"), "अलि सघाइदिनु$1"},
            // त्यो औषधि मैले होइन, नर्सले दिनुभएको हो: who did it and who did not; read as "I did not take it, the nurse gave it to me"
            {Patterns.of("(?<=^|[।.!?]\\s?)([^।.!?,]{1,40}?\\s)(\\S{1,20}ले)\\s+होइन,?\\s+(\\S{1,20}ले\\s+[^।.!?,]{1,40}[ेए]को)\\s+हो(?=[।.!?]|\\s*$)"), "$1$3 हो, $2 होइन"},
            {Patterns.of(START + "होस\\s+(?:गर्नु|पुर्(?:\\u200d)?याउनु)(होस्|होला|स्)" + END), "ध्यान दिनु$1"},
            {Patterns.of(START + "होस\\s+(?:गर्नु|गरौ[ँं]?)(?=" + LAST + ")"), "ध्यान दिनुहोस्"}, {Patterns.of(START + "होस\\s+गर(?=" + LAST + ")"), "ध्यान देऊ"},
            {Patterns.of(START + "होस\\s+(?:गरेर|गरी|पुर्(?:\\u200d)?याएर)" + END + "|" + START + "विचार\\s+(?:गरेर|गरी|पुर्(?:\\u200d)?याएर)(?=\\s+(?:हिँड|हिड|उठ|झर|चढ|ओर्ल|उक्ल|बोक|काट|टेक|समात|चलाउ))"), "ध्यान दिएर"},
            // खाना नखाई औषधि खानु हुँदैन: no medicine on an empty stomach; read as "do not eat before the medicine"
            {Patterns.of(START + "(?:(?:खाना|भात|केही|केहि)\\s+)?नखा(?:ई|इ)(?:कन)?\\s+(?=औषधि\\s+(?:न?खान|न?खुवा|न?दिनु|न?दिन))"), "खाली पेटमा "},
            // राति को बस्छ?: who; after a time or a place को was read as "of" (夜のベッド), at the head it is not
            {Patterns.of("(?<=^|[।?!,]\\s)((?:" + NePunctuation.WHEN + "\\s+)+)(को(?:\\s+को)?)\\s+(?=" + NePunctuation.COMES + "\\s*\\?)"), "$2 $1"},
            {Patterns.of("(" + START + "(?:म|मैले)" + END + "(?:(?!" + SHE + ")" + CLAUSE + "){0,120}?" + PAST + ")" + STOPS), "$1ँ"},
            {Patterns.of("((?:^|(?<=[।.!?,\\n]))(?:(?!" + SHE + ")" + CLAUSE + "){0,60}?" + START + "मैले" + END + "(?:(?!" + SHE + "|" + START + "(?:पर्छ|पर्‍यो|छ|छन्|हो|कि)" + END + ")" + CLAUSE + "){0,120}?" + PAST + "(?<!थिइन))्" + STOPS), "$1ँ"},
            {Patterns.of("((?:^|(?<=[।.!?,\\n]))\\s*(?:" + FIRST + END + "(?:(?!" + SHE + ")" + CLAUSE + "){0,100}?)?" + PAST + ")" + STOPS), "$1ँ"},
            // म आज नुहाएँ (I had a bath today) was read as "I did not"; मैले बिर्सिनँ (I did not forget) is easily read as "I forgot", बिर्सेको छैन is not
            // औषधि खान नबिर्स्नुहोला (please do not forget) was read as "do not stop taking it", भोलि आउन नबिर्स्नुहोला as "do not come tomorrow"
            {Patterns.of(START + "नबिर्स(?:\\u094D\\u200D?)?नुहोला" + END), "नबिर्सनुहोस्"},
            {Patterns.of("(?<=^|[।.!?,]\\s?)(?:म\\s+)?आज\\s+(?=नुहाएँ" + END + ")"), "मैले आज "}, {Patterns.of(START + "बिर्सिन[ँं]" + END), "बिर्सेको छैन"},
            // दुई जना चाहिन्छ उठाउन: two are needed to lift; the verb said last was read as "two are needed, stand up"
            {Patterns.of("(?<=^|[।.!?,]\\s?)((?:एक|दुई|तीन|चार|\\d{1,2})\\s*जना)\\s+चाहिन्छ\\s+([^\\s।.!?,]{2,}न)" + STOPS), "$2 $1 चाहिन्छ"},
            // छोरा नआएको दुई महिना भयो: he has not come for two months; read as 息子が生まれてから2か月. धेरै दिन भयो बाहिर नगएको as 久しぶりのお出かけ
            {Patterns.of(HEAD_NE + NOT_YET + "\\s+(" + HOW_LONG + ")\\s+भयो" + STOPS), "$4देखि $1$2$3 छैन"},
            {Patterns.of(HEAD_NE + "(" + HOW_LONG + ")\\s+भयो\\s+" + NOT_YET + STOPS), "$1देखि $2$3$4 छैन"},
            // यहाँ आएको कति भयो?: how long have you been here; read as どれくらい来ましたか. अहिलेसम्म उठ्नुभएको छैन: not up yet, not "never"
            {Patterns.of("(?<=यहाँ\\s)आएको(?=\\s+कति\\s+(?:(?:समय|दिन|महिना|वर्ष|बर्ष)\\s+)?भयो)"), "आउनुभएको"},
            {Patterns.of(START + "अहिलेसम्म(?=\\s+(?:उठ|आउ|आए|फर्क|सुत|निदा)[^\\s।]*\\s+छैन)"), "अझै"},
            // म मासु खान्न (I do not eat meat) was read as "I eat meat"; ऊ खान्न: he does not. जान्न is also "to know" before another verb
            {Patterns.of("((?:^|(?<=[।.!?,\\n]))(?:(?!" + START + "(?:म|मैले|हामी|हामीले)" + END + ")[^।.!?,\\n]){0,80}?" + START + "(?:ऊ|को|कोही|बच्चा|छोरा|छोरी|भाइ|बहिनी|बिरामी|साथी)" + END + "(?:(?!" + START + "म" + END + ")[^।.!?,\\n]){0,60}?" + START + "(?:खा|ला|लि|जा(?=न्न" + LAST + ")))न्न" + END), "$1ँदैन"},
            {Patterns.of(START + "(खा|ला|लि|जा(?=न्न" + LAST + "))न्न[ँं]?" + END + "(?!\\s+सक)"), "$1ँदिनँ"},
            {Patterns.of(START + "(खा|जा|ला|लि)न्नौ([ँं]?)" + END), "$1ँदैनौ$2"},
            // जाती हुनु: to get well, read as dying or marrying; जाती मान्छे: a kind person. जाती is also the ethnic group (कुन जाती)
            {Patterns.of("(?<=^|[।.!?,]\\s?|" + START + "(?:छिट्टै|छिटो|चाँडै|चाँडो|अझै|अहिले|अब|अलि|पूरा|पूर्ण|बिरामी|म|उहाँ|उनी|ऊ|बुबा|आमा|राम्ररी|बिस्तारै|" + LETTER + "{1,12}(?:पछि|ले|लाई|रूपमा))\\s)जाती(?=\\s+(?:न?हुनुहोस्|न?हुनुस्|न?हुन्छ|हुनेछ|हुने|हुन|हुँदै|होला|होस्|भयो|भएँ|भए|भएको|भइ|भई|भा|हुनुभ))"), "निको"},
            {Patterns.of("(?<=" + START + "(?:धेरै|साह्रै|एकदम|निकै|अति)\\s)जाती(?=\\s+(?:मान्छे|मानिस|केटा|केटी|छोरा|छोरी|हुनुहुन्छ|छन्|छ)" + END + ")"), "असल"},
            // the egg; फुल is also how the flower (फूल) is often written
            {Patterns.of("(?<=" + NeSpelling.EGG_AFTER + "\\s)फुल(?=(?:को|हरू|हरु|लाई|मा)?" + END + ")|" + START + "फुल(?=(?:को|हरू|हरु)?" + NeSpelling.EGG_BEFORE + ")"), "अण्डा"},
            {Patterns.of(START + "भाउ(?=(?:को|मा|ले)?" + END + ")(?!\\s+खोज)"), "मूल्य"},   // यसको भाउ कति हो?: read as a space
            {Patterns.of(START + "अबेर\\s*सम्म" + END), "ढिलासम्म"},
            {Patterns.of(START + "अबेर" + END), "ढिलो"},   // late: read as "soon", "the day before yesterday"
            // यो काम मबाट हुन्न: I cannot do it; read as "it is not my job"
            {Patterns.of(START + "मबाट((?:\\s+(?:यो|त्यो|यति|यस्तो))?)\\s+(?:हुन्न|हुँदैन|हुदैन|हुन\\s+सक्दैन)(?=" + LAST + ")"), "म$1 गर्न सक्दिनँ"},
            // कति खेर आउनुहुन्छ?: at what time; खेर is also "wasted"
            {Patterns.of("(?<=" + START + "(?:औषधि|दवाई)\\s)(?:कतिखेर|कति\\s+खेर)" + END), "कहिले"},
            {Patterns.of(START + "(?:कतिखेर|कति\\s+खेर(?!\\s+(?:गयो|गएको|फाल)))(?=(?:सम्म|देखि|तिर|को)?" + END + "[^।.!?,\\n]*\\?)"), "कति बजे"},
            {Patterns.of(START + "(?:कतिखेर|कति\\s+खेर(?!\\s+(?:गयो|गएको|फाल)))(?=(?:सम्म|देखि|तिर|को)?" + END + ")"), "कहिले"},
            // मलाई एक्लै छाडिदेउ: leave me alone; most spellings were read as "do not leave me alone"
            {Patterns.of(START + "एक्लै\\s+(?:छोड|छाड)(?:ि(?:देउ|देऊ|दिनुस्|दिनुहोस्)|्नुहोस्|्नुस्)" + END + "(?:\\s+न" + END + ")?"), "एक्लै छाडिदिनुहोस्"},
            {Patterns.of("(?<=" + START + "सँगै\\s)(?:लाँदिनँ|लाँदिन|लान्न[ँं]?)" + END), "लैजाँदिनँ"},   // I will not take him along
            {Patterns.of(START + "यिनी(?=\\s+को\\s+हुन्" + END + ")"), "उनी"},
            {Patterns.of(START + "मैन\\s+बत्ती"), "मैनबत्ती"},
            {Patterns.of("(?<=" + START + "(?:तपाईंको|तपाईंकी|उसको|उसकी|उनको|उनकी|उहाँको|उहाँकी|दाइको|दाइकी|भाइको|भाइकी|छोराको|छोराकी)\\s)बुढी(?!\\s+(?:आमा|हजुरआमा|सासू|काकी|फुपू|दिदी|छिमेकी|मान्छे|महिला|आइमाई|भइ|भए|हुँ|र\\s+बुढा))" + END), "श्रीमती"},   // his wife; बुढी is also an old woman
            {Patterns.of(START + "सिद्धि(?=यो|एको|एका|एछ|एर|एपछि|सक्|न\\s+(?:लाग|आँट))"), "सकि"},
            {Patterns.of("(?<=" + START + SWELLS + "\\s(?:धेरै\\s|अलि\\s|अलिअलि\\s|निकै\\s|पनि\\s|दुवै\\s|किन\\s|एकदम\\s|फेरि\\s|झन्\\s|अझै\\s|बिहानै\\s|आज\\s)?)सुनि(?=यो|एको|एका|एछ|न्छ|एर)"), "सुन्नि"},
            {Patterns.of(START + "आधा\\s*(?:केजी|के\\.\\s*जी\\.?|किलोग्राम|किलो)(?!मिटर)"), "500 ग्राम"},
            {Patterns.of("(?<=[0-9]\\s?)डिग्री\\s*(?:सेल्सियस|सेल्सिअस|सेन्टिग्रेड)" ), "डिग्री"},
            // अगाडि पट्टि (in front): written apart, पट्टि was read as a bandage or a belt
            {Patterns.of("(?<=" + START + "(?:अगाडि|पछाडि|बायाँ|बायां|दायाँ|दायां|दाहिने|देब्रे|भित्र|बाहिर|माथि|तल))\\s+पट्टि" + "(?=(?:को|बाट)?" + END + ")"), "पट्टि"},
            {Patterns.of(START + "कराई\\s+(?=रह(?:नु|ेक|े|िन|न्छ|ँ|यो|े))"), "कराइ"},   // कराई is also a pan
            {Patterns.of(START + "नाउँ(?=(?:को|मा|ले|हरू|हरु|पछि|समेत|सहित)?" + END + ")"), "नाम"},
            // तपाईंको नाउ: the name; नाउ is also a barber
            {Patterns.of("(?<=" + START + "(?:मेरो|हाम्रो|आफ्नो|तिम्रो|उसको|कसको|" + LETTER + "{1,12}को)\\s)नाउ" + END + "|" + START + "नाउ(?=\\s+(?:के|लेख|भन|बता|राख|सोध|बोला|बिर्स|दर्ता))"), "नाम"},
            {Patterns.of("(?<=[,;]\\s?)मगर(?=\\s)(?!\\s+(?:समुदाय|जाति|जनजाति|भाषा|परिवार|थर|संस्कृति|दाइ|दाजु|भाइ|दिदी|बहिनी|सर|जी|हो|हुन्))"), "तर"},   // but; मगर is also a family name
            {Patterns.of("(?<=" + START + "(?:ओछ्यान|बेड|तन्ना|भुइँ|भुईं|बाटो|जमिन|डसना)\\s)सम्म(?=\\s+(?:पार|बनाउ|गर))"), "समतल"},   // level, elsewhere "until"
    };

    // Vietnamese: the words that begin and end a sentence, whoever speaks
    static final String OPEN = "(?<=^|[.!?,\\n]\\s?|(?<!\\p{L})ơi,?\\s)", CLOSE = "(?=\\s*(?:[.!…]|$))", W = "(?![\\p{L}\\p{M}])", ELDER = "(?:bác|ông|bà|cụ)", OTHERS = "(?:bác|ông|bà|cụ|cô|chú|anh|chị|bạn|mọi người|các (?:bác|anh|chị|bạn|em|cháu|cụ))";
    private static final String TOGETHER = "(?:cùng )?(?:đi (?:rửa|vệ sinh|nhà vệ sinh|toilet|tắm|dạo|ngủ|ăn|uống|bộ|khám|chơi)|tắm|dậy|ngồi dậy|đứng dậy|đứng lên|nằm xuống|ngủ|ăn|uống|thay|chuyển sang|ra (?:ngoài|vườn|sân)|vào (?:phòng|nhà)"
            + "|lên (?:giường|xe|phòng)|xuống (?:giường|xe|nhà)|đánh răng|rửa (?:mặt|tay|chân)|súc miệng|tập|hít|thở|hát|chơi)" + W;
    private static final String CAME = "\\s+(?:rồi(?:\\s+(?:ạ|à|á|hả|nè|này|đấy|đó|nhé|nha|bác|ông|bà|cụ|cô|chú|anh|chị|ơi))*\\s*(?:[.!?,…]|$)|(?:à|á|hả|nữa|chưa|từ|lúc|hôm|mỗi|thường|mấy|bao|lâu|bằng|làm gì|(?:một|hai|ba|bốn|năm|nhiều|vài|\\d+) lần|có (?:việc|chuyện) gì)" + W + ")"
            + "|(?![^.!?\\n]*(?<!\\p{L})(?:được không|nhé|nha|nhá)(?!\\p{L}))[^.!?\\n]*\\?";
    private static final String STOOL = "(?:bị )?(?:đi ngoài|đi cầu|đi tiêu|đại tiện) (?:bị )?", BLOOD = "(?:(?:có|thấy|ra|bị|lẫn) ){0,2}máu" + W;
    private static final String HOUR = "một|hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín|mười|mười một|mười hai|\\d{1,2}";
    private static final String B = "(?<!\\p{L})", COUNT = "một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|mấy|vài|\\d+", WHO = "(?:ông|bà|cô|chú|bác|anh|chị|em|mẹ|bố|ba|má|cháu|tôi)";
    private static final String PERSONS = "(?:em|cháu|con|tôi|mình|anh|chị|cô|chú|bác)", CALLED = "(?:anh chị|quý khách|anh|chị|cô|chú|bác|ông|bà|em|con|cháu|bạn|sếp|ngài)", SELF = "(?:em|cháu|con|tôi)";
    private static final String SPICE = "(?:đường|muối|nước mắm|tiêu|ớt|hành|tỏi|ngò|mì chính|đá|gừng)", FOOD = "(?:" + SPICE + "|rau|sữa|chanh|bột|dầu|trứng|thịt|cá|gia vị)";
    private static final String SOMEBODY = "(?:(?:con trai|con gái|con dâu|con rể|cháu trai|cháu gái|cháu|vợ|chồng|gia đình|người nhà) (?:của )?)?(?:" + CALLED + "|tôi|mình|cụ)";
    static final String OUTSIDE = "trời|đường|phố|sân|hành lang|hiên|vườn|ngõ|hẻm|cửa|cổng|chợ|ban công|công viên|bãi|biển|đồng|rừng|quán|nắng|mưa|gió|tuyết|chơi|dạo|hóng|hít|tập|mua|thăm|kia";
    // lâu không ạ, lâu chưa chị: a question of its own, no verb follows
    // what somebody does by himself once it is allowed; and what others may simply not have seen to yet (bà chưa được tắm)
    private static final String ALLOWED = "(?:(?:đi )?về(?: nhà| sớm)?|ra ngoài|ra vườn|xuống giường|(?:ngồi|đứng) (?:dậy|lên)|đi lại|đi bộ|đi một mình|uống nước|uống rượu|hút thuốc|lái xe|vào|bắt đầu)";
    private static final String SEEN_TO = "(?:nghỉ(?: làm)?|ăn(?: cơm)?|tắm(?: bồn)?|gội đầu|tháo băng)";
    // hôm nay bà không được (tắm). Not khỏe, vui (she is not well today), gọi, gặp (nobody called her)
    private static final String TODAY_NOT = "(?:về|ra|vào|xuống|lên|ngồi|đứng|nằm|ăn|uống|tắm|gội|hút|lái|xem|dùng|tập|mở|tháo|làm|chạy|leo|đi(?! (?:ngoài|cầu|tiểu|vệ sinh|ị|đại tiện)" + W + "))"
            + W + "(?: (?!(?:vì|nên|thì|mà|nhưng|do|không|chưa|đâu|ạ|nhé|nha|đấy|đó|nữa|để|à|hả|sao|rồi)" + W + ")[\\p{L}\\p{M}\\d]+){0,5}";
    private static final String A_VERB = "(?!(?:ạ|à|á|hả|hở|thế|vậy|nhỉ|nhé|nha|đấy|rồi)" + W + "|(?:cháu|" + CALLED + ")(?: (?:ạ|à|nhỉ|thế|vậy))?\\s*(?:[.?!…]|$))";
    private static final String DOING = "(?:ăn|uống|tắm|ngủ|làm|gọi|rửa|đo|thay|khóa|đánh|đi|lấy|mang|dọn|giặt|gội|viết|gửi|mua|nói|hỏi|báo|kiểm tra|tiêm|bôi|dán|tháo|mặc)" + W;   // what is asked after: uống chưa?
    /** what one denies with có ... đâu; not the verbs of going and putting: "có đi đâu" asks where */
    private static final String DENIED = "biết|hiểu|nhớ|quên|thấy|nghe|nói|làm|ăn|uống|ngủ|muốn|thích|cần|dám|sợ|đau|sốt|ho|nôn|ngã|mệt|khát|đói|buồn|khó|khỏe|ốm|bệnh|nóng|lạnh|phải|bị";
    /** a word before đâu that makes it "where": đi đâu, ở đâu, để đâu */
    private static final String WHERE_TO = "đi|ở|về|đến|tới|từ|chỗ|nơi|ra|vào|lên|xuống|qua|sang|để|nằm|ngồi|bên|phía|đằng|hướng|chạy|đặt|cất|bỏ|mua|lấy|học|sống|treo|rơi";
    /** the rest of a sentence that is told, not asked: no question mark, no "... không", "... hay ..." */
    private static final String TOLD_ON = "(?=[^.!?…\\n]*(?:[.!…\\n]|$))(?![^.!?…\\n]*" + B + "(?:không|chưa|hay)(?: (?:ạ|em|chị|anh|bác|cháu|con|cô|chú|vậy|thế))?\\s*(?:[.!…,]|$))";
    /** what one does not do, there being no reason or no means for it (magi.532) */
    private static final String NO_USE = "((?:ăn|uống|ngủ|nghỉ|nằm|tiêm|khám|đi)" + W + "(?: (?!(?:không|chưa|đâu|sao|đi|nhé|nha|với|ạ|thôi|rồi)" + W + ")[\\p{L}\\p{M}\\d]+){0,4})(?=(?: ạ)?" + CLOSE + ")";
    private static final Object[][] VI = {
            // Reports of the staff (public model, 2026-12-28). Huyết áp tụt xuống 80/50: came out as 50/80
            {words("(?<=" + B + "huyết áp[^.!?,\\n]{0,30} )(?:tụt|giảm|hạ) xuống(?: còn)?(?= (?:\\d{2,3} ?/|[\\p{L}\\d ]{2,24} trên) ?[\\p{L}\\d])"), "giảm còn"},
            // Đụng vào là bà kêu đau: it hurts when touched; read as "the one who bumped into me was a woman"
            {words(OPEN + "(?:cứ |hễ )?(?:đụng|chạm|sờ) vào((?: (?!là" + W + ")\\p{L}+){0,3}) là (?=(?:ông|bà|cụ)" + W + ")"), "khi chạm vào$1 thì "},
            // Bà kêu đau đầu: says that it hurts; read as "scratched her head", 胸を痛みました
            {words("(?<=" + B + "(?:ông|bà|cụ)(?: ấy)? )kêu (?:bị )?(?=(?:đau|khó thở|tức ngực|chóng mặt|buồn nôn)" + W + ")"), "nói là bị "},
            // Sợ là bà ngã rồi: it may have happened already; read as "I am afraid that she will"
            {words(OPEN + "(?:(?:tôi|em|cháu|con) )?sợ (?:là|rằng) ((?:ông|bà|cụ)(?: ấy)?) (?:đã )?(?=(?:ngã|té|nuốt|uống nhầm|sặc|gãy|hóc)" + W + "[^.!?,]{0,40} rồi\\s*(?:[.,]|$))"), "có lẽ $1 đã "},
            {words("(?<=có lẽ (?:ông|bà|cụ)(?: ấy)? đã nuốt) mất(?= )"), ""},
            // Tay phải của ông không cử động được: told of him; read as あなたの右手
            {words(B + "((?:tay|chân) (?:phải|trái) của ông)(?= không (?:cử động|nhấc|nhúc nhích|giơ)(?: lên)? được(?: nữa| rồi)?\\s*(?:[.,]|$))"), "$1 ấy"},
            // Ông bị ngã, gọi điều dưỡng ngay: call at once; read as 看護師を呼びました (2 of 4, public model, 2026-12-28). Not what the speaker did (tôi ..., đã gọi)
            {words("(?<=^|[.!?\\n]\\s?)((?:(?!" + B + "(?:tôi|em|mình|cháu|con|đã|sẽ|nên|để|nếu|khi|phải)" + W + ")[^.!?\\n]){2,60}, ?)(?=gọi (?:(?:xe )?cấp cứu|bác sĩ|điều dưỡng|y tá|11[59]) (?:ngay|liền|gấp|nhanh|mau)" + W + "[^.!?]{0,12}(?:\\.|$))"), "$1hãy "},
            // Tôi đưa nhầm thuốc của người khác cho ông: told of him; read as あなたに. Not an apology said to him (xin lỗi)
            {words(OPEN + "((?:tôi|em|cháu|con) (?:lỡ |đã )?(?:đưa|phát|tiêm|truyền) nhầm [^.!?,]{2,40} cho (?:ông|bà|cụ))(?=\\s*(?:rồi\\s*)?(?:[.,]|$))(?![^.!?]*xin lỗi)"), "$1 ấy"},
            {words(OPEN + "((?:tôi|em|cháu|con) (?:lỡ |đã )?cho (?:ông|bà|cụ))(?= (?:uống|ăn|dùng) nhầm" + W + ")(?![^.!?]*xin lỗi)"), "$1 ấy"},
            {words("(?<=" + "ấy (?:uống|ăn|dùng) nhầm )((?:thuốc|phần ăn|phần cơm) của (?:ông|bà|cụ))(?=\\s*(?:rồi\\s*)?(?:[.,]|$))"), "$1 ấy"},
            // chưa cho bà uống thuốc: not yet; read as "did not give it"
            {words(B + "(?<!(?:vẫn|còn) )chưa cho (" + WHO + "|người (?:ấy|đó))(?= (?:uống|ăn)" + W + ")"), "vẫn chưa cho $1"},
            // bảo con trai ông đến bệnh viện nhé: tell his son to come; read as "take his son there", "the daughter is coming"
            {words(OPEN + "bảo ((?:con trai|con gái|chồng|vợ|người nhà|gia đình)(?: (?:ông|bà|bác|cụ|cô|chú|anh|chị))?) (?=(?:đến|gọi|về|mang|đem|vào|ra|ký)(?!\\p{L}))"), "Hãy nói với $1 là "},
            // hết hồn, hú hồn: startled, a narrow escape; read as "wonderful", "I am out of breath"
            {words("(?<=(?<!\\p{L})làm )(tôi|em|tớ|mình|cháu|con) (?:hết hồn|giật cả mình)(?: luôn)?" + W), "$1 giật mình"},
            {words(B + "(?<!sợ )hết (?:cả )?hồn(?: (?:luôn|à|hà|vậy))?" + W + "(?! (?:nhiên|sức))"), "giật cả mình"},
            {words(OPEN + "hú (?:hồn|vía)(?=\\s*(?:[.!]|$))"), "may quá"},
            // đau quá trời luôn, đau quá đi: it hurts a lot; read as "hurts all over, always" and as somebody else's pain
            {words(B + "đau quá (?:đi mất|đi thôi|đi|trời luôn|trời ơi|trời|luôn)" + CLOSE), "đau quá"},
            {words(B + "sợ muốn chết" + CLOSE), "sợ quá"},
            {words(OPEN + "mừng quá(?: đi| trời)?" + CLOSE), "tôi mừng quá"},
            {words(OPEN + "tội (bà|ông|cụ|bác|cô|chú) quá" + CLOSE), "thương $1 quá"},
            {words(OPEN + "chết cha(?=\\s*[,.!])"), "chết rồi"},
            {words(OPEN + "đỉnh quá" + CLOSE), "tuyệt quá"}, {words(OPEN + "kinh quá" + CLOSE), "kinh khủng quá"},
            // mình uống nước đi, mình đi dạo không?: let us; read as "I drink", as "may I have"
            {words(OPEN + "mình(?= (?:" + TOGETHER + "|về|bắt đầu|nghỉ|đi" + W + ")(?![^.!?,]*\\s(?:trước|giúp|cho|lại|đã|được|có|đang|sắp|phải)" + W + ")[^.!?,]*\\s(?:đi" + CLOSE + "|không\\s*\\?))"), "chúng ta"},
            // magi.532: bà đâu có đau, con đâu có lấy: it is not so; read as where (どこで転んだのですか) or as never (決して). As không có it is read right
            // (public model, 22 sentences: 5 became questions, none after). Not where: ở đâu có, không biết đâu có, đau đâu có nói; nor đâu có gì, đâu có sao (never mind), nor a question
            {words("(?<!" + B + "(?:" + WHERE_TO + "|đau|biết|hỏi|tìm|xem|thấy|cứ|kỳ|kì|khắp|mọi|nào) )" + B + "đâu có (?=phải" + W + ")" + TOLD_ON), "không "},
            {words("(?<!" + B + "(?:" + WHERE_TO + "|đau|biết|hỏi|tìm|xem|thấy|cứ|kỳ|kì|khắp|mọi|nào) )" + B + "đâu có (?!(?:gì|chi|sao|phải)" + W + ")" + TOLD_ON), "không có "},
            // có ai đến đâu: nobody came; read as 誰か来てください
            {words("(?<!" + B + "(?:không|chưa|chẳng|chả) )" + B + "có ai (?!(?:biết|thấy|nhớ)" + W + ")((?:(?!(?:không|chưa|đâu|hay|sao)" + W + ")[\\p{L}\\p{M}\\d]+ ){1,5})(?<!" + B + "(?:đi|ở|về|để|đặt|cất|nằm|ngồi|từ|chỗ|bên) )đâu(?=(?: (?:ạ|mà))?" + CLOSE + ")"), "không có ai $1đâu"},
            // có thuốc đâu mà uống: there is none, so it cannot be done
            {words("(?<!" + B + "(?:không|chưa|chẳng|chả) )" + B + "(?:không )?có (thuốc|tiền|thời gian|thì giờ|cơm|nước) đâu mà " + NO_USE), "không có $1 nên không $2 được"},
            // bà có đau đâu, tôi có biết đâu, tôi có muốn đi viện đâu, tôi có cầm được đâu: it is not so; read as a question (どこか痛いですか) or as yes
            // Not after a denial (không phải là có đau đâu), nor where a thing was put (có nhớ để kính đâu).
            // (病院に行きたいです). As không ... đâu it is read right. Not a question (có đau ở đâu không?, có đi đâu?), nor có gì đâu (never mind)
            {words("(?<!" + B + "(?:không|chưa|chẳng|chả|đừng) " + "(?:[\\p{L}\\p{M}]{1,8} )?".repeat(5) + ")" + B + "có (?!(?:biết|nhớ|thấy) (?:[\\p{L}\\p{M}]+ ){0,3}(?:để|cất|đặt|treo|bỏ|mua) )(?=(?:" + DENIED + ")" + W + "|(?:[\\p{L}\\p{M}]+ ){1,5}(?:được|nổi) đâu" + W + ")"
                    + "((?:(?!(?:không|chưa|chẳng|chả|đừng|đâu|hay|sao)" + W + ")[\\p{L}\\p{M}\\d]+ ){1,7})(?<!" + B + "(?:" + WHERE_TO + ") )đâu(?=(?: (?:ạ|mà|em|chị|anh|bác|cháu|con|cô|chú))?" + CLOSE + "|,| mà (?!sao))"), "không $1đâu"},
            // magi.532: mẹ tôi (có ->) không khỏe đâu mà đi làm: she is not well and does not go; read as "is not well and goes" (10 of 10 sentences on the public model)
            {words(B + "không (?!(?:sao|lâu|xa)" + W + ")((?:(?!(?:không|chưa|đâu|hay|sao)" + W + ")[\\p{L}\\p{M}\\d]+ ){1,6})(?<!" + B + "(?:" + WHERE_TO + ") )đâu mà " + NO_USE), "không $1nên không $2"},
            // Rồi, tôi uống rồi: yes, already done; read as では、飲みます (I will take it). With đã: Vâng, ăn rồi is still read as いただきます,
            // cháu gọi rồi as お呼びです. Only for what one is asked about; not Rồi, tôi hiểu rồi, tôi sẽ uống rồi, nor news (ông ấy chết rồi, trời mưa rồi)
            {words("(?<=^|[.!?\\n]\\s?)rồi( ạ)?, ?((?>(?:" + SOMEBODY + "|mẹ|bố|má)(?: (?:tôi|ấy|em|cháu)(?= ))?(?-i: \\p{Lu}[\\p{L}\\p{M}]*)* )|(?=(?:đã )?" + DOING + "))"
                    + "(?:đã )?(?=(?!(?:đến|tới) (?:giờ|lúc|lượt)" + W + "|đi (?:thôi|nào|rồi)" + W + ")(?=" + DOING + "|(?:về|đến|tới|dậy|khỏe|no|đỡ)" + W + ")"
                    + "(?:(?!(?:chưa|không|sẽ|sắp|định|muốn|phải|cần|đang|nên|nhé|nha|thì|mà|để|mai|mốt|kia|lát|chiều|tối|sáng|trưa|giờ)" + W + ")\\p{L}[\\p{L}\\p{M}]*\\s+){1,6}rồi(?: ạ)?" + CLOSE + ")"), "vâng$1, $2đã "},
            // bà muốn đi ngoài chơi: go out; đi ngoài alone is to have a motion. đi ngoài đó can be both: out there only with words of going out, or after đừng
            {words(B + "đi ngoài (?=(?:(?:đó|đấy) )?(?:" + OUTSIDE + ")" + W + "|(?:thì )?(?:mất|tốn)(?: (?!máu)[\\p{L}\\p{M}]+){0,3} tiền" + W + "|(?:đó|đấy) (?:làm (?:gì|chi)|(?:mà )?(?:xem|coi)(?! (?:tã|bỉm|phân))|với(?! (?:máu|nhớt|phân)))" + W + ")|(?<=" + B + "đừng |" + B + "đừng có )đi ngoài (?=(?:đó|đấy)" + W + "(?! ra (?:quần|giường|tã|bỉm)))"), "đi ra ngoài "},
            // lâu rồi bà không ngủ ngon: she has not slept well for a long time; read as 久しぶりにぐっすり眠れました. Lâu rồi không gặp is the greeting
            {words(OPEN + "(?:đã |cũng )?lâu (?:lắm )?rồi (?:thì )?(" + SOMEBODY + " )(?:không|chưa) (?:được )?(?!gặp (?:nhau|" + CALLED + ")(?! (?:trai|gái|dâu|rể|ấy))" + W + "|còn" + W + ")"), "từ lâu $1không "},
            {words(OPEN + "(?:đã |cũng )?lâu (?:lắm )?(?:rồi )?(?:không|chưa) (?:được )?(?!gặp|thấy|nói chuyện|liên lạc|còn" + W + ")" + A_VERB), "từ lâu không "},
            {words(OPEN + "(" + SOMEBODY + ") (?:đã |cũng )?lâu (?:lắm )?(?:rồi )?(?:không|chưa) (?:được )?(?!gặp (?:nhau|" + CALLED + ")(?! (?:trai|gái|dâu|rể|ấy))" + W + "|còn" + W + ")" + A_VERB), "từ lâu $1 không "},
            // bà ba ngày chưa đi ngoài: for three days; read as 3日前
            {words(OPEN + "(" + SOMEBODY + ") (?:đã )?((?:" + COUNT + ") (?:ngày|hôm|đêm|tuần|tháng|năm|bữa)) (?:rồi )?chưa (?!từng)"), "$2 rồi $1 chưa "},
            {words(OPEN + "đến giờ (?=(?:" + SOMEBODY + " )?vẫn" + W + ")"), "đến bây giờ "},
            // bà mới ngủ: she has just fallen asleep; read as 寝起きです
            {words("(?<=" + B + CALLED + " )mới (ngủ|dậy|ăn|tắm|uống thuốc)(?: xong)?(?: thôi)?" + CLOSE), "vừa mới $1"},
            // sốt 39 độ hai ngày rồi: read as 39.25 degrees
            {words("(" + B + "sốt [^.!?,;\\n]{0,25}?(?:độ|°)(?: ?C" + W + ")?(?: rưỡi)?) (?=(?:" + COUNT + ") (?:ngày|hôm|đêm|tiếng|giờ|tuần|bữa|tháng)" + W + "(?! (?:trước|sau|tới)" + W + "))"), "$1, đã "},
            {words("(" + B + "sốt [^.!?,;\\n]{0,25}?(?:độ|°)(?: ?C" + W + ")?(?: rưỡi)?) (?=(?:" + COUNT + ") (?:lần|(?:ngày|hôm|tuần|tháng) trước)" + W + ")"), "$1, "},
            // đi với chú nào: come along, not "which uncle"
            {words(B + "đi với (" + WHO + ")(?: nào| nhé| nha)(?=\\s*[.!…])"), "đi cùng $1 nhé"},
            {words("((?:lại|đến) đây với " + WHO + ")(?: nào| nhé| nha)(?=\\s*[.!…])"), "$1"},
            {words("(?<=" + B + "(?:với|cạnh|bên|cùng) " + WHO + ") nào(?=\\s*[.!…])"), " nhé"},
            // lấy cho bà ly nước: a glass of water; read as "pour the sake"
            {words("(?<=" + B + "(?:cho|giúp) (?:ông|bà|cụ|bác|cô|chú|anh|chị|em|tôi|mẹ|bố|cháu|con) )(?=(?:ly|cốc|chén|tô|bát|tách) (?:nước|trà|sữa|cháo|cà phê|cơm|canh|súp|phở)" + W + ")"), "một "},
            // sao vậy?: what is wrong; read as "how was it"
            {words(OPEN + "(?:" + OTHERS + " |em |con |cháu )?(?:bị )?sao (?:vậy|thế)(?: " + OTHERS + "| ạ)?(?=\\s*\\?)"), "có chuyện gì vậy"},
            {words(OPEN + "(?:" + OTHERS + " |em |con |cháu )?(?:đang )?làm (?:cái )?gì (?:vậy|thế|đó|đấy)(?: " + OTHERS + "| ạ)?(?=\\s*\\?)"), "đang làm gì vậy"},
            // đường, sugar, is also the road; bỏ ... vào, to put in, was read as to throw away
            {words(B + "đường cát" + W + "(?! (?:bụi|trắng xóa|trắng xoá))"), "đường"},
            {words(B + "bỏ(?= (?:\\p{L}+ ){0,2}?" + FOOD + "(?: \\p{L}+)?(?: (?:vào|vô)" + W + "(?! (?:năm|ngày|tháng|lúc|thứ|buổi|dịp|tuần|cuối|đầu|mùa)" + W + ")))"), "cho"},
            {words("(?<=" + B + "(?:đừng|không) )bỏ(?= " + SPICE + "(?: (?:nhé|nha|nhá|ạ))?\\s*(?:[.!,…]|$))"), "cho"},
            // ông ăn gì chưa?: has he eaten; read as "what did he eat"
            {words("(?<=" + B + "ăn) gì(?= chưa" + W + ")"), ""},
            {words("(?<=" + B + "(?<!ăn )uống) gì(?= chưa" + W + ")"), " nước"},
            // bưng, to carry a bowl or tray; bưng mặt, tai, miệng: to cover
            {words("bưng(?= (?!(?:bít|tai|mắt|miệng|mặt|biền)" + W + ")\\p{L})"), "mang"},
            {words("xúc(?= miệng" + W + ")"), "súc"},
            // ăn cơm thôi bác ơi: called at the end, it is lost or read as somebody else
            {words("(?<=\\p{L})(?<!chào|ơn|gọi|kêu),?\\s+(?:bác|ông|bà|cụ|cô|chú|anh|chị|dì|cậu|em|con|cháu|bạn|sếp|mẹ|bố|ba|má|mọi người) ơi(?=\\s*(?:[.!?…]|$))"), ""},
            // xong rồi anh, em không biết chị ạ: the same without ơi; read as the one who is meant (彼女を知りません)
            {words("(?<=" + B + "(?:rồi|nhé|nha|nhá|quá|lắm|đâu|ngay|thôi|vậy|thế|hả|chưa|đấy|nữa))\\s+" + CALLED + "(?=(?:\\s+(?:ạ|à|nhé|nha))?\\s*(?:[.!?…]|$))"), ""},
            {words("(?<=" + B + "(?:không|chưa) (?:biết|hiểu|rõ|nhớ|được|thấy(?= (?:anh|chị|cô|chú|sếp))))\\s+" + CALLED + "(?=\\s+ạ\\s*(?:[.!…]|$))"), ""},
            // con ơi, giúp ông với: the elder one asks for himself
            {words("(?<=" + B + "(?:em|con|cháu) ơi,? )giúp (?:ông|bà|cụ|bác|cô|chú|anh|chị)(?=(?: (?:với|một tay|một chút|chút|tí|cái|nào|đi|nhé|nha))+" + CLOSE + ")"), "giúp tôi"},
            // thưa cô, thưa bác: politeness, read as "teacher", "father", and Dạ thưa cô as "goodbye"
            {words("(?:(?<=" + B + "(?:dạ|vâng|ừ|không|rồi|ạ|ơn|được|có)),?|(?<=\\p{L}),)\\s+thưa " + CALLED + "(?=\\s*(?:[,.!?…]|$))"), ""},
            {words("(?<=" + B + "(?:dạ|vâng|ừ)),?\\s+thưa " + CALLED + "\\s+(?=" + SELF + W + ")"), ", "},
            {words("(?<=^|[.!?]\\s)thưa " + CALLED + "(?:\\s*,\\s*|\\s+(?=" + SELF + W + "))(\\p{L}+)"), "$1"},
            // cẩn thận trượt: careful not to slip; read as "slip carefully" (気をつけて滑ってください), cẩn thận đứt tay as "cut the hand with care". With kẻo it is a warning
            {words("(?<!không )(?<!không được )" + B + "(?:cẩn thận|coi chừng)(?: là| kẻo)?(?: bị)? (?:té|ngã)" + W + "(?: (?:đó|đấy|nghe|nghen|kìa|nè)" + W + "(?: " + CALLED + ")?)?"), "cẩn thận kẻo ngã"},
            {words("(?<!không )(?<!không được )" + B + "(?:cẩn thận|coi chừng)(?: là| kẻo)? ((?:" + ELDER + "|anh|chị|cô|chú|em|bé|cháu|con)(?: ấy)?) (?:bị )?(?:té|ngã)" + W), "cẩn thận kẻo $1 ngã"},
            {words("(?<!không )(?<!không được )" + B + "(?:cẩn thận|coi chừng)(?: là| kẻo)?(?: bị)? (?:kẹt|kẹp) (tay|chân|ngón tay)" + W), "cẩn thận kẻo kẹp $1"},
            {words("(?<!không )(?<!không được )" + B + "(?:cẩn thận|coi chừng)(?: là| kẻo)?(?: làm| bị)? (đổ|rơi)" + CLOSE), "cẩn thận kẻo làm $1"},
            {words("(?<!không )(?<!không được )" + B + "(?:cẩn thận|coi chừng)(?: là)?(?: bị)? (?=(?:trượt|vấp|đụng (?:đầu|chân|tay)|va (?:đầu|vào đầu)|đứt tay|xước tay|sặc|nghẹn|hóc|ướt|lạnh|cảm lạnh|bỏng)" + W + ")"), "cẩn thận kẻo "},
            {words(B + "(?:cẩn thận|coi chừng) nóng(?: đấy| đó)?(?=(?: (?:nhé|nha|ạ))?" + CLOSE + ")"), "cẩn thận, nóng đấy"},
            {words(OPEN + "((?:\\p{L}+ ){0,3}?nóng (?:đấy|đó|lắm),? cẩn thận)(?=(?: (?:nhé|nha|ạ))?" + CLOSE + ")"), "$1 kẻo bỏng"},
            // khỏi uống: need not take it, read as "do not take it"; thôi khỏi: no, thank you, read as さようなら. khỏi is also to get well and out of
            {words(OPEN + "(?:thôi,? )?khỏi(?: cần| đi)?(?: (?:đâu|ạ|nhé|nha|em|chị|anh|cháu|con))*" + CLOSE), "không cần đâu"}, {words(OPEN + "thôi,? khỏi đi(?=\\s*,)"), "không cần đâu"},
            {words("(" + OPEN + "(?:(?:" + OTHERS + "|em|cháu|con|mình|tôi|hôm nay|bữa nay|ngày mai|mai|tối nay|sáng nay|giờ|lần này|thuốc|thuốc này|cái này|thôi,?) ){0,2})khỏi(?: cần| phải)? (?=(?:uống|ăn|tắm|đi|làm|mang|đem|lấy|mua|thay|gọi|chờ|đợi|rửa|dọn|đo|tiêm|chích|trả|đưa|giặt|nấu|đóng|mở|tắt|nói|ghi|nhắc|giúp|đỡ|chỉ|sợ)" + W + ")"), "$1không cần "},
            // hết muốn ăn: no longer wants to eat; read as お先に召し上がってください
            {words(B + "hết (muốn|thèm)((?: (?!rồi" + W + ")\\p{L}+){1,3})(?: rồi)?" + CLOSE), "không $1$2 nữa"}, {words(B + "hết ((?:\\p{L}+ ){1,2}nổi)(?: rồi)?" + CLOSE), "không $1 nữa rồi"},
            {words(B + "lỡ tay (?=làm" + W + ")"), "lỡ "},   // dropped it by accident: read as "dropped the hand"
            // Bà đi tất vào cho ấm, mặc áo vào kẻo lạnh: put them on; read as what she did
            {words("(" + OPEN + "(?:" + OTHERS + "|em|cháu|con) )(?=(?:mặc|đeo|đội|mang|xỏ|đắp|choàng|quàng|khoác|cài|đi (?:dép|giày|tất|vớ|ủng|bít tất))(?: (?!vào" + W + ")[\\p{L}\\p{M}]+){0,4} vào (?:cho|kẻo) (?:đỡ )?[\\p{L}\\p{M}]+(?: (?:ạ|nhé|nha))?" + CLOSE + ")"), "$1hãy "},
            // Mở cửa sổ được ạ: you may; read as "please open it". Not đi được ạ, ăn được ạ: they can. Bác về được rồi: you may go home now; read as お帰りなさい
            {words("(" + OPEN + "(?:hôm nay |bây giờ |giờ )?(?:(?:nghỉ|về|vào)|(?:mở|đóng|bật|tắt|để|tháo|dùng|gọi|lấy|đặt|kéo|thay|cắt|chụp|mang|mặc|cởi|bỏ|vứt|đến|tới|uống với|nằm|ngồi|đi(?= (?:dép|giày|tất|vớ))) (?:(?!(?:không|chưa|cũng|có thể|rồi|sao|thì|là|mới|mà|đâu|nào|gì)" + W + ")[\\p{L}\\p{M}\\d]+ ){0,5}?(?!(?:không|chưa|cũng|có thể|rồi|sao|thì|là|mới|mà|đâu|nào|gì)" + W + ")[\\p{L}\\p{M}\\d]+)) được(?=(?: (?:ạ|nhé|nha))" + CLOSE + ")"), "$1 cũng được"},
            {words("(?<=" + B + "(?:" + CALLED + "|mọi người) )((?:đi )?về(?: nhà)?|nghỉ|vào|mặc (?:quần )?áo(?: vào)?|(?:tháo|bỏ|cởi) khẩu trang(?: ra)?) được rồi(?=(?: (?:ạ|đấy|đó|nhé|nha))?" + CLOSE + ")"), "có thể $1 rồi"},
            {words(OPEN + "(về|vào|nghỉ|bắt đầu) được rồi(?=(?: (?:ạ|đấy|đó|nhé|nha))?" + CLOSE + ")"), "bác có thể $1 rồi"},   // read as "has come home", "has begun"
            // Bác chưa được về: not yet allowed; read as "has not gone home yet". Not ba ngày rồi bà chưa được tắm, chưa được ăn gì: nobody has seen to it
            {words("(" + OPEN + "(?:(?:hôm nay|bây giờ|giờ|lúc này),? )?(?:(?:" + CALLED + "|mọi người|tôi|mình) )?(?:vẫn )?chưa được )(?=(?:" + ALLOWED + "(?: (?:đâu|nhé|nha|ạ|nữa))*|" + SEEN_TO + " (?:đâu|nhé|nha)(?: (?:ạ|nhé|nha))?)" + CLOSE + ")"), "$1phép "},
            // Hôm nay bà không được ăn gì: read as 今日は何も食べていません; with "today" at the end it is read as what she must not do
            {words(OPEN + "hôm nay,? ((?:" + CALLED + "|mọi người|tôi|mình) không được nghỉ(?: làm)?)" + CLOSE), "$1 hôm nay"},
            {words(OPEN + "hôm nay,? ((?:bà|ông|bác|cụ|cô|chú|mọi người) không được " + TODAY_NOT + ")(?: (?:ạ|nhé|nha|đâu|đấy|đó))*" + CLOSE), "$1 hôm nay đâu ạ"},
            // mau khỏi nhé: get well soon; read as 早く出ていってください
            {words("(?<=^|[.!?,\\n]\\s?|(?<!\\p{L})(?:chúc|" + OTHERS + "|em|cháu|con)\\s)(?:mau|chóng|sớm|nhanh) khỏi(?: ốm| bệnh)?(?=(?: (?:nhé|nha|nhá|ạ))?" + CLOSE + ")"), "mau khỏe lại"}, {words(OPEN + "(cảm|ho|sốt) khỏi chưa"), "đã khỏi $1 chưa"},
            // nước tiểu không có máu: read as 血尿が出ました; phân không lẫn máu as "is mixed"
            {words(B + "(?:trong )?nước tiểu( (?:của )?" + OTHERS + "(?: ấy)?)? không (?:(?:có|thấy|bị) )?(?:lẫn )?máu" + W), "trong nước tiểu$1 không có máu"},
            {words(B + "(phân|đờm|đàm|nước mũi|nước bọt)( (?:của )?" + OTHERS + "(?: ấy)?)? không lẫn (máu|đờm|mủ|nhầy)" + W), "$1$2 không có $3"},
            // đi ngoài có máu: blood in the stool; read as bleeding while out, đi cầu as on a bridge, đại tiện không có máu as "had"
            {words(OPEN + "(" + OTHERS + "|em|cháu|con|tôi) " + STOOL + "không " + BLOOD), "phân của $1 không có máu"}, {words(OPEN + STOOL + "không " + BLOOD), "phân không có máu"},
            {words(OPEN + "(" + OTHERS + "|em|cháu|con|tôi) " + STOOL + "(?:có|ra) " + BLOOD), "phân của $1 có lẫn máu"}, {words(OPEN + STOOL + "(?:có|ra) " + BLOOD), "phân có lẫn máu"},
            // Tuần sau, thứ tư, em nghỉ / Thứ tư, chín giờ sáng, bác sĩ đến: after the comma the weekday stays small and Wednesday was read as Thursday
            {words(B + "tuần (này|sau|tới|trước|rồi), (thứ (?:hai|ba|tư|năm|sáu|bảy|bẩy))" + W), "$2 tuần $1"},
            {words("(?<=^|[.!?\\n]\\s?)(thứ (?:hai|ba|tư|năm|sáu|bảy|bẩy)), (?=(?:lúc )?(?:" + COUNT + ") giờ" + W + ")"), "vào $1, "},
            // cách một tuần khám một lần: every other week; came out as once a week even with the hint
            {words(B + "cách (?:một|1) tuần(?= [^.,!?\\n]{0,20}(?:một|1) lần" + W + ")"), "2 tuần"},
            // Bà đi khám ngày mấy?: what day of the month; read as the day of the week. Ngày mấy lần bà uống thuốc?: how many times a day
            {words("(?<=\\p{L} )(?<!(?<!\\p{L})(?:nay|mai|mốt|là|qua|vào|sinh|này) )ngày (?:mấy|bao nhiêu)(?=\\s*\\?)"), "vào ngày bao nhiêu"},
            {words("(?<=^|[.!?\\n]\\s?)ngày (mấy|bao nhiêu) (?=(?:lần|bữa|viên|cữ|tiếng)" + W + ")"), "mỗi ngày $1 "},
            // bảy rưỡi tối bà đi khám: half past seven; read as the day after tomorrow
            {words("(?<!\\p{L}|(?:tháng|năm|tuần|ngày|trăm|nghìn|ngàn|triệu) )(" + HOUR + ") rưỡi (?=(?:sáng|trưa|chiều|tối|đêm)" + W + ")"), "$1 giờ rưỡi "},
            // hôm kìa: three days ago; read as あさって even with the hint. mấy hôm kìa: the other day
            {words("(?<!\\p{L}|(?:mấy|vài|các|những|kia) )hôm kìa" + W), "3 ngày trước"},
            // Mấy hôm kia trời lạnh (some days ago) got the hint おととい, with kìa it came out as あさって. Phòng số năm kia (that room no. 5) as おととしの部屋; tổng số năm kia counts years
            {words("(?<=(?<!\\p{L})(?:mấy|vài) )hôm k[iì]a" + W), "hôm trước"}, {words("(?<=(?<!\\p{L})(?:phòng|buồng|giường|tầng|lầu|bàn|khu|nhà|dãy) số )năm(?= kia" + W + ")"), "5"},
            // chưa tắt ga: the gas; read as 麻酔 and as げっぷ. ga giường is a sheet, ga tàu a station, ga điều hòa the gas of the air conditioner
            {words(B + "(tắt|mở|bật) ga(?! (?:giường|trải|gối|tàu|xe|lạnh|lên|bếp|điều (?:hòa|hoà)|máy lạnh|tủ lạnh))" + W), "$1 bếp ga"},
            // Năm thứ ba em ở Nhật.: no verb "is"; read as 5年目
            {words("(?<=^|[.!?\\n]\\s?)năm thứ (" + COUNT + ") (?=(?:em|tôi|cháu|con|mình|anh|chị) (?:ở|làm|sống|học)(?: (?!rồi" + W + ")\\p{L}+){1,4}" + CLOSE + ")"), "đây là năm thứ $1 "},
            // mai mới về, tuần sau mới mở cửa: not before then; read as over already (ようやく帰ってきました). bác sĩ mới: a new doctor
            {words(B + "((?:(?:ngày )?(?-i:mai)|ngày kia|ngày mốt|tuần (?:sau|tới)|tháng (?:sau|tới)|sang năm|năm sau|(?:lát|chút|tí) nữa) (?:(?:" + OTHERS + "|em|cháu|con|mình|tôi)(?: ấy)? )?)mới (?=(?:về|đến|tới|đi|có|mở|bắt đầu|làm|ăn|xong|biết|được|gọi|tắm|mổ|khám|xuất viện|ra viện|gặp|lấy|nhận|uống|trả|giao)" + W + ")"), "$1sẽ "},
            // bao lâu rồi bà chưa tắm?: how long without; read as 久しぶりですか
            {words(OPEN + "(?:đã )?(bao lâu|mấy ngày|bao nhiêu ngày|mấy tuần|mấy tháng|mấy hôm)(?: nay)?(?: rồi)?(?: mà)? ((?:" + OTHERS + ")(?: ấy)?) (?:chưa|không) ((?:(?!(?:không|chưa|ạ|nhỉ)" + W + ")\\p{L}+ ?){1,4}?)( ạ| nhỉ)?(?=\\s*\\?)"), "$2 không $3 $1 rồi$4"},
            // mai em nghỉ: tomorrow; read as May (5月は休みです). Mai is a name as well: Mai đi đâu?
            {words(OPEN + "mai (?=(?:(?:em|anh|chị|bác|con|cháu|tôi|mình|ông|bà|cô|chú|chúng|bạn|tớ)" + W + "(?! ơi)|gặp|nhé|nha)" + W + ")"), "ngày mai "},
            // để mai em làm: I will do it tomorrow; read as 明日までにお願いします
            // con trai tôi mai đến: he comes tomorrow; read as 亡くなりました. Mai is a name
            {words("(?<=" + B + "(?:" + OTHERS + "|em|cháu|con|mình|tôi|trai|gái|dâu|rể) )(?-i:mai) (?=(?:đến|tới|về|đi|lên|xuống|qua|sang|làm|nghỉ|trực|khám|mổ|có|sẽ|phải|mới|vào|bay|tắm|gặp)" + W + ")"), "ngày mai "},
            {words(OPEN + "để (?:ngày )?mai (?:em|con|cháu|tôi|mình) (?!sẽ)(?=\\p{L})"), "ngày mai tôi sẽ "}, {words(OPEN + "để (lát nữa|tí nữa|chút nữa|lát|chiều nay|tối nay) (?:em|con|cháu|tôi|mình) (?!sẽ)(?=\\p{L})"), "$1 tôi sẽ "},
            // cháu đến ngay đây: I am coming; read as すぐこちらに来ます and すぐこちらへ来てください
            {words("((?:" + OPEN + "|(?<=,\\s))" + SELF + ") (đến|tới|ra|vào|qua|sang|lên|xuống|quay lại|về) (?:ngay|liền)(?: đây)?(?=(?: (?:ạ|nhé|nha))?" + CLOSE + ")"), "$1 sẽ $2 ngay"},
            // để em đi lấy khăn: I will fetch one; read as タオルを取ってきてください
            {words(OPEN + "để " + SELF + " đi (?=(?:hỏi|lấy|gọi|xem|coi|mua|tìm|báo|kiểm tra|pha|rót|nấu|giặt|đổ|cất)" + W + ")"), "tôi sẽ đi "},
            // em bận chút, chị chờ nhé: please wait; read as 待っていますね. Bà không ăn, bà chờ tells what she does
            {words("(?<=[,.!?]\\s)(" + OTHERS + ") (?=(?:chờ|đợi)(?: (?:em|cháu|con|tôi|mình))?(?:(?: (?:chút|một chút|tí|xíu|một lát))(?: (?:nhé|nha|ạ))?| (?:nhé|nha|ạ))" + CLOSE + ")"), "$1 hãy "},
            // bác ăn thêm cơm không ạ?, bác đi vệ sinh không ạ?: would you like; read as asking for leave or as a request
            {words(OPEN + "(" + OTHERS + ") (?:có )?(?=(?:ăn thêm|uống thêm|đi vệ sinh|đi toilet|đi nhà vệ sinh)" + W + "[^.!?\\n]* không(?: (?:ạ|bác|ông|bà|cụ))?\\s*\\?)"), "$1 muốn "},
            {words("(?<=" + B + "đau) có nhiều (?=không(?: ạ)?\\s*\\?)"), " nhiều "}, {words(OPEN + "có (?=đau nhiều không(?: ạ)?\\s*\\?)"), ""},
            // bà chỉ ăn có mấy miếng: only a few bites; read as 何口食べたか分かりますか
            {words("(?<=" + B + "chỉ (?:ăn|uống) )(?:được |có )?(?:mấy|vài) (?=(?:miếng|thìa|muỗng|ngụm|hớp|hạt|viên)" + W + ")"), "được vài "},
            {words("(?<=" + B + "nuốt )(?=chưa(?: ạ)?\\s*\\?)"), "xong "},
            // hôm nay làm gì ạ?: what do we do; hôm nay có những ai làm?: who works
            {words(OPEN + "(hôm nay|ngày mai|bây giờ|giờ|chiều nay|tối nay|sáng nay) làm gì(?=(?: ạ| nhỉ)?\\s*\\?)"), "$1 chúng ta làm gì"},
            {words("(?<=" + B + "(?:hôm nay|ngày mai|tối nay|chiều nay|sáng mai) )có những ai (?:đi )?làm(?= (?:ạ|vậy|thế)|\\s*\\?)"), "những ai đi làm"},
            // ca của em: my shift; read as お子さんの発作
            {words(B + "ca (?:làm |trực )?của (?:em|cháu|con)(?= [^.!?\\n]*(?:ạ)\\s*\\?)"), "ca làm của tôi"}, {words(B + "ca của (?=" + PERSONS + W + "[^.!?\\n]*(?:khi nào|mấy giờ|hôm nào|ngày nào|lúc nào|bao giờ|sáng|chiều|tối|đêm))"), "ca làm của "},
            {words("(?<=" + B + "(?:" + OTHERS + ") )(?:có )?(?:bỏ|cho|dùng|lấy|thêm) (?=" + SPICE + " không" + W + ")"), "có muốn thêm "},
            {words(OPEN + "có (?:bỏ|cho|dùng|lấy|thêm) (?=" + SPICE + " không" + W + ")"), "có muốn thêm "},
            // bác đi giày vào ạ: put on your shoes
            {words(OPEN + "(" + OTHERS + ") đi (?=(?:giày|giầy|dép|tất|vớ|ủng) vào(?: (?:ạ|đi|nhé|nha))*" + CLOSE + ")"), "$1 hãy đi "}, {words(OPEN + "đi (?=(?:giày|giầy|dép|tất|vớ|ủng) vào(?: (?:ạ|đi|nhé|nha))*" + CLOSE + ")"), "hãy đi "},
            // bà muốn giúp em nấu cơm: she wants to help; read as 手伝ってほしいそうです
            {words("(?<=" + B + "(?:muốn|thích|đòi) giúp )(?:em|cháu|con|tôi|mình) (?=(?:nấu|dọn|lau|rửa|giặt|gấp|phơi|xếp|bưng|bê|quét|gọt|nhặt|làm)" + W + ")"), ""},
            // nước có nóng không ạ?: is it too hot; read as お湯は出ますか
            {words("(?<=" + B + "(?<!có )nước )(?:có )?nóng(?= không(?: (?:ạ|" + OTHERS + "))*\\s*\\?)"), "có nóng quá"},
            // sáng rồi, bà dậy thôi: time to get up; read as 朝、彼女は起きました
            {words("(?<=[,.!?]\\s)(" + OTHERS + ") (dậy|ăn|uống thuốc|tắm|đi ngủ|ngủ|nghỉ) thôi" + CLOSE), "$1 hãy $2 nhé"},
            // mời bà ăn cơm: please eat; read as ご飯をお願いします
            {words(OPEN + "(?:(?:em|con|cháu) )?mời (" + OTHERS + "|cả nhà) (?:uống|dùng) (?=(?:trà|nước|cà phê|sữa|sinh tố)" + W + ")"), "$1 hãy uống "}, {words(OPEN + "(?:(?:em|con|cháu) )?mời (" + OTHERS + "|cả nhà) (?:ăn|dùng) (?=(?:cơm|cháo|bữa|phở|bún|xôi|bánh)" + W + ")"), "$1 hãy ăn "},
            // để ý bậc: mind the step; bác đi từ từ thôi: walk slowly, not "go home slowly"
            {words(B + "để ý(?= (?:bậc|cầu thang|bước chân|dưới chân|sàn))"), "chú ý"},
            {words(OPEN + "((?:" + ELDER + "|anh|chị|cô|chú) )(?:cứ )?đi từ từ thôi" + W), "$1hãy đi chậm thôi"}, {words(OPEN + "(" + ELDER + ") (?:cứ )?(ăn|uống|nhai|nuốt|thở|bước|ngồi xuống|ngồi dậy|đứng dậy|đứng lên) từ từ thôi" + W), "$1 hãy $2 từ từ thôi"},
            {words(OPEN + "(" + ELDER + ") (ra khỏi (?:giường|phòng|xe|bồn tắm|nhà vệ sinh)) đi(?=(?: ạ)?" + CLOSE + ")"), "$1 hãy $2"},
            // thôi: "let us", not "only"
            {words(OPEN + "(ăn(?: cơm| sáng| trưa| tối)?|uống thuốc|dậy(?: ăn (?:sáng|cơm))?|về(?: nhà)?|ngủ|nghỉ|tắm|làm(?: việc)?|học(?: bài)?|bắt đầu|đi(?: ngủ| tắm| ăn(?: cơm)?| làm| về)?) thôi(?: nào| nhé| ạ)?(?=\\s*(?:[.!…]|$|,(?!\\s*(?:không|chứ|đừng|chưa|chẳng|\\S+(?: \\S+)? thì (?:không|chưa|đừng|thôi))" + W + ")))"), "chúng ta $1 nhé"},
            // thuốc của bác đây ạ: here you are, not "you have it"
            {words(OPEN + "(?!đây" + W + "|đó" + W + "|kia" + W + ")((?:\\p{L}+\\s+){1,4})của (" + ELDER + ") đây(?: rồi)?(?: ạ| này| nhé)?" + CLOSE), "mời $2, đây là $1của $2"},
            // em bưng nước ra cho bà nhé: the speaker does it
            {words(OPEN + "(?:em|cháu) (mang|đem|rót|pha)((?: (?!(?:về|đi|không|rồi|đã)" + W + ")\\p{L}+){1,5} cho " + ELDER + ")(?= (?:nhé|nha|nhá)" + W + ")"), "tôi sẽ $1$2"},
            // bác đỡ chưa ạ?: is he better; đỡ is also "to hold up"
            {words(OPEN + "(" + OTHERS + ") (?:đã )?(?:thấy )?đỡ(?: hơn)? chưa(?=(?: ạ)?\\s*\\?)"), "$1 đã thấy đỡ hơn chưa"},
            {words(OPEN + "mình(?= " + TOGETHER + "(?![^.!?,]*\\s(?:trước|giúp|cho|lại|đã)" + W + ")[^.!?,]*\\s(?:nhé|nha|nhá|nào)" + W + ")"), "chúng ta"},
            // what time does it end?: a clock time was read into it
            {words(OPEN + "mấy giờ (?!(?:thì|rồi|là|cũng|nhỉ|vậy|thế|sáng|trưa|chiều|tối|đêm|ạ|được|hả|nữa|và|hay|hoặc|kém|rưỡi|nào|đâu|đó|đấy)" + W + ")(?=\\p{L}[^.!?]*\\?)"), "mấy giờ thì "},
            // bác ngủ chưa?: has he gone to sleep, not "is he still asleep"; em Mai ...: a name
            {words(OPEN + "(" + OTHERS + "(?: ấy)?|em) (?!(?-i:\\p{Lu})|(?:ấy|ơi|đã|có|được|vẫn|còn|chưa|vừa|mới|sắp|đang|thấy|biết|từng|bao|khỏe|khoẻ|đỡ|quen|cần|muốn)" + W + ")((?:(?!hay" + W + ")\\p{L}+\\s+){1,7}?)(?<!được )chưa(?= (?:ạ|vậy|thế|hả)" + W + "|\\s*\\?)"), "$1 đã $2chưa"},
            // may I ... now? With ạ the speaker is the younger one; "em ăn được chưa?" asks the younger one
            {words(OPEN + "(?:em|cháu|con) ((?:\\p{L}+\\s+){1,6}?)được chưa(?= ạ" + W + ")"), "tôi $1được chưa"},
            {words("(?<=(?<!\\p{L})" + OTHERS + " )có (?=muốn [^.?!,]*(?<!\\p{L})không(?: ạ)?\\s*\\?)"), ""},
            {words("(?<=(?<!\\p{L})" + ELDER + " )((?:cảm )?thấy)(?= (?:thế nào|ra sao|sao)(?: rồi)?(?: ạ)?\\s*\\?)"), "$1 trong người"},
            // chị chỉ em cách làm với: show me how
            {words(OPEN + "(?:" + OTHERS + " )?(?:chỉ|dạy|hướng dẫn) (?:em|cháu|con|tôi|mình)((?: (?:cách|làm|dùng) [^.?!,]*?)?)(?: (?:với|nhé|nha|đi|ạ))+" + CLOSE), "hãy chỉ cho tôi$1"},
            // bác vịn vào tay cháu nhé: cháu was read as the child
            {words("((?<!\\p{L})(?:" + ELDER + "|cô|chú)(?: hãy| cứ| nhớ)? (?:bám|vịn|nắm|tựa|dựa|ôm|khoác|quàng)(?: chặt| chắc)?(?: vào| lấy)?(?: tay| vai| người| cổ| cánh tay)? )(?:cháu|em|con)(?= (?:nhé|nha|nhá|ạ|này|đi|cho|để|rồi|và)" + W + "|\\s*(?:[.,!]|$))"), "$1tôi"},
            {words("(?<=(?<!\\p{L})lại đây )(ông|bà|mẹ|bố|ba|má|cô|chú|bác|anh|chị) (?:bảo|biểu)" + CLOSE), ", $1 có chuyện muốn nói"},
            // lại đây: come here. Cháu lại đây rồi ạ, em lại đây để đo huyết áp: the speaker has come
            {words(OPEN + "(?:(?:xin|mời) )?(" + OTHERS + " )?(?:hãy )?lại đây" + W + "(?!" + CAME + ")"), "$1hãy đến đây"},
            {words(OPEN + "((?:em|cháu|con) )(?:hãy )?lại đây" + W + "(?!" + CAME + "|\\s+(?:để|thăm|ạ)" + W + ")"), "$1hãy đến đây"},
            {words("(?<=đến đây) , "), ", "},
    };

    static Pattern words(String regex) { return Patterns.of(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    static String ja(String text) { return apply(JA, mayHappen(text)); }

    /** 立ち上がらないとは限りません came out as "need not stand up": said with one negative less, 立ち上がる可能性があります */
    private static final Pattern NOT_SURELY_NOT = Patterns.of("(?:(?<=\\p{IsHan}\\p{IsHiragana}?)([かがさたなばまわら])|(し)|(?<=[べれけげせてでめえねび見出寝着起]))ないとは限ら?(りません|ないです|ない)");
    private static final String NOT_FORM = "かがさたなばまわら", PLAIN_FORM = "くぐすつぬぶむうる";

    private static String mayHappen(String text) {
        if (text == null || !text.contains("ないとは限") || !Boolean.parseBoolean(System.getProperty("jane.sourceWords", "true"))) return text;
        return NOT_SURELY_NOT.matcher(text).replaceAll(m -> (m.group(1) != null ? String.valueOf(PLAIN_FORM.charAt(NOT_FORM.indexOf(m.group(1)))) : m.group(2) != null ? "する" : "る")
                + "可能性が" + (m.group(3).equals("ない") ? "ある" : "あります"));
    }

    static String ne(String text) { return apply(NE, text); }

    /** the Nepali for the model: its requests, then the misread words */
    static String neInput(String text) {
        return text == null ? null : MagiText.pick("nereq", () -> ne(NeRequests.rewrite(text)), text);
    }

    static String vi(String text) { return apply(VI, ViDialect.standard(text)); }

    static String apply(Object[][] rules, String text) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.sourceWords", "true"))) return text;
        String t = text;
        for (Object[] r : rules) t = anew((Pattern) r[0], t, (String) r[1]);
        return t;
    }

    /** replaceAll, but a capital stays at the head: Mình ... -> Chúng ta ..., Ăn cơm thôi -> Chúng ta ăn cơm nhé */
    private static String anew(Pattern p, String text, String by) {
        Matcher m = p.matcher(text);
        if (!m.find()) return text;
        StringBuilder b = new StringBuilder(text.length() + 16);
        int last = 0;
        do {
            boolean capital = Character.isUpperCase(text.charAt(m.start()));
            String r = by;
            for (int g = 1; g <= m.groupCount(); g++) {
                String s = m.group(g) == null ? "" : m.group(g);
                if (capital && !s.isEmpty() && m.start(g) == m.start()) s = Character.toLowerCase(s.charAt(0)) + s.substring(1);
                r = r.replace("$" + g, s);
            }
            if (capital && !r.isEmpty()) r = Character.toUpperCase(r.charAt(0)) + r.substring(1);
            b.append(text, last, m.start()).append(r);
            last = m.end();
        } while (m.find());
        return b.append(text, last, text.length()).toString();
    }
}
