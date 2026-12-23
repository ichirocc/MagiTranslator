package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 決まった言い方の用語のヒント。PLaMo が別の意味に訳す日・量の言葉に、正しい訳を用語として添える（読ませる文は変えない）。
 * スマホと同じ形で測った結果（自作の文、2026-12-23）:
 * - 明後日・一昨日など -> ネパール語・ベトナム語: 14/24 -> 24/24（「明後日」を「明日」、「おととい」を「昨日」と訳していた）
 * - अस्ति・पर्सि・निकोर्सि -> 日本語、आधा चक्की（半錠）-> 「50錠」、एक दिन बिराएर（1日おき）
 * 数字に直す（2日後）より、訳した先でふつうに使う言葉（पर्सि, あさって）が出て、数字の検査にもかからない。
 */
public final class FixedTerms {
    private FixedTerms() {}

    private static final class Rule {
        final String src, tgt, out;
        final Pattern p, unless;   // unless: words in the text with which the expression is another one
        Rule(String src, String tgt, String regex, String out) { this(src, tgt, regex, out, null); }
        Rule(String src, String tgt, String regex, String out, String unless) {
            this.src = src; this.tgt = tgt; this.p = Pattern.compile(regex); this.out = out; this.unless = unless == null ? null : Pattern.compile(unless);
        }
    }

    // a Nepali word on its own: no Devanagari letter before it, only a case ending after it
    private static final String NB = "(?<![\\u0900-\\u0963\\u0966-\\u097F])", NE = "(?=(?:को|का|की|सम्म|देखि|नै|मात्र)?(?![\\u0900-\\u0963\\u0966-\\u097F]))";
    private static final String COUNT = "(?:[0-9]|एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|दश|वटा|ओटा)";
    private static final String TABLET = "(?:चक्की|ट्याब्लेट|ट्याबलेट|गोली)";
    private static final String AFTER_2 = "(?<!し)あさって(?!の方)|明後日(?!の方)", BEFORE_2 = "(?<!さき)(?:おととい|おとつい)(?!来い|きやがれ)|一昨日(?!来い)",
            AFTER_3 = "しあさって|明々後日|明明後日", BEFORE_3 = "さきおととい|さきおとつい|一昨々日|一昨昨日";

    private static final String BITTEN = "(?:か|噛|咬)まれ(?:ました|た|て)", DOG = "(?<=(?:犬|イヌ)に[^。、]{0,10})", CAT = "(?<=(?:猫|ネコ)に[^。、]{0,10})",
            SNAKE = "(?<=(?:蛇|ヘビ|へび)に[^。、]{0,10})", TAY = "(?<!\\p{L})[Tt]ay(?!\\p{L})",
            BITER = "(?<=(?:कुकुर|बिरालो|साँप|सर्प|मुसा|बाँदर)(?:ले|हरूले)[^।]{0,24}\\s)", REST = "[^\\s।,?!]*",
            HOARSE = "声が(?:(?:か|枯)れ|かすれ)(?:ました|ています|ている|て|た)", LEAKED = "(?<=(?:トイレ|間に合)[^。]{0,16})(?:も|漏)らし(?:ました|た|て)", URINE = "(?:おしっこ|お小水|尿)[をが](?:も|漏)らし";

    // 鼻をかまれました (blew her nose), よく噛まれて (chewed well): the polite form, nobody was bitten
    private static final String CHEWED = "唇|舌|鼻|よく|ゆっくり|しっかり|食べ|ご飯|飲み込";
    private static final String NOT_YET = "まだ(?=(?:(?!ので|から|のに|けど|ため|ても|でも|なら)[^。、！!？?]){1,14}ないで(?:ください|下さい|ね|よ|[。！!]|$))", MEDICINE = NB + "औषधि\\s+(?:खान\\s+)?",
            DAUGHTER_IN_LAW = "お?嫁さん", WEDDING = "結婚|花嫁|もら|なりた|なって|になる|欲し|ほし|きれい|綺麗|美し|式";

    private static final Rule[] RULES = {
            new Rule("ja", "ne", AFTER_2, "पर्सि"), new Rule("ja", "vi", AFTER_2, "ngày kia"),
            new Rule("ja", "ne", BEFORE_2, "अस्ति"), new Rule("ja", "vi", BEFORE_2, "hôm kia"),
            new Rule("ja", "ne", AFTER_3, "3 दिनपछि"), new Rule("ja", "vi", AFTER_3, "3 ngày nữa"),
            new Rule("ja", "ne", BEFORE_3, "3 दिनअघि"), new Rule("ja", "vi", BEFORE_3, "3 ngày trước"),
            new Rule("ja", "ne", "半錠", "आधा चक्की"),
            // 2日おき: with two days between; it was made "every two days"
            new Rule("ja", "ne", "(?<![0-9０-９])([2-9２-９])日おき", "$1 दिन बिराएर"), new Rule("ja", "vi", "(?<![0-9０-９])([2-9２-９])日おき", "cách $1 ngày một lần"),
            // हिजो अस्ति (lately), भोलि पर्सि (some day soon), अस्ति भर्खर (just the other day), अस्तिको हप्ता (the week before last) are other expressions
            new Rule("ne", "ja", NB + "(?<!हिजो )अस्ति" + NE + "(?!\\s*भर्खर|\\s+अस्ति|को\\s+(?:हप्ता|महिना|साल|वर्ष))", "おととい"),
            new Rule("ne", "ja", NB + "(?<!भोलि )पर्सि" + NE + "(?!\\s+पर्सि|को\\s+(?:हप्ता|महिना|साल|वर्ष))", "あさって"),
            new Rule("ne", "ja", NB + "निकोर्सि" + NE, "しあさって"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*" + TABLET, "半錠"), new Rule("ne", "ja", NB + "डेढ\\s*" + TABLET, "1錠半"),
            // 2 चक्की (two tablets) was read as two hours, meals or sheets; a bar of soap or a piece of garlic is चक्की too
            new Rule("ne", "ja", "(?<=" + COUNT + "\\s{0,2})चक्की(?=(?:को|मा|बाट|भन्दा|ले|लाई|सम्म|देखि|नै|मात्र)*(?![\\u0900-\\u0963\\u0966-\\u097F]))", "錠",
                    "साबुन|मिठाई|चकलेट|चक्लेट|केक|लसुन|अदुवा|पिठो|पिस्ने|पिँध|पिन्ध"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*कप", "半カップ"), new Rule("ne", "ja", NB + "(?<!र )आधा\\s*गिलास", "コップ半分"),
            new Rule("ne", "ja", NB + "(?<!र )आधा\\s*चम्चा", "スプーン半分"),
            new Rule("ne", "ja", NB + "(?<![0-9])(?:एक|1)\\s*दिन\\s*(?:बिराएर|बिराई|छोडेर|छाडेर)", "1日おき"),
            // symptoms and care: the word changes its ending, or means this only beside another word
            // the part of the body belongs to the hint: "cramped" alone is not followed; a dog's bite came back as a kick
            cramp("ja", "ne", "(?:足|脚)が", "खुट्टा", 0), cramp("ja", "ne", "(?:足|脚)が", "खुट्टा", 1), cramp("ja", "ne", "(?:足|脚)が", "खुट्टा", 2),
            cramp("ja", "ne", "ふくらはぎが", "पिँडुला", 0), cramp("ja", "ne", "ふくらはぎが", "पिँडुला", 1), cramp("ja", "ne", "ふくらはぎが", "पिँडुला", 2),
            cramp("ja", "ne", "手が", "हात", 0), cramp("ja", "ne", "手が", "हात", 1), cramp("ja", "ne", "手が", "हात", 2),
            cramp("ja", "ne", "指が", "औँला", 0), cramp("ja", "ne", "指が", "औँला", 1), cramp("ja", "ne", "指が", "औँला", 2),
            new Rule("ne", "ja", NB + "खुट्टा\\s+बाउँडि" + REST, "足がつる"), new Rule("ne", "ja", NB + "पिँडुला\\s+बाउँडि" + REST, "ふくらはぎがつる"),
            new Rule("ne", "ja", NB + "हात\\s+बाउँडि" + REST, "手がつる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?chuột rút(?!\\p{L})", "足がつる", TAY),
            new Rule("vi", "ja", "(?<=" + TAY + "[^.]{0,30})(?:bị )?chuột rút(?!\\p{L})|(?<!\\p{L})(?:[Bb]ị )?chuột rút(?=[^.]{0,20}" + TAY + ")", "手がつる"),
            new Rule("ja", "ne", "(?<=首を|足を|指を)くじ(?:きました|いた|いて)", "मर्कियो"),
            new Rule("ja", "vi", "(?<=足を|首を|指を)(?:ひね|捻)(?:りました|った)", "bị trẹo"),
            new Rule("ja", "ne", BITTEN, "टोक्यो", CHEWED), new Rule("ja", "vi", DOG + BITTEN, "bị chó cắn", "唇|舌"),
            new Rule("ja", "vi", CAT + BITTEN, "bị mèo cắn", "唇|舌"), new Rule("ja", "vi", SNAKE + BITTEN, "bị rắn cắn", "唇|舌"),
            new Rule("ja", "vi", BITTEN, "bị cắn", CHEWED + "|(?:犬|イヌ|猫|ネコ|蛇|ヘビ|へび)に"),
            new Rule("ne", "ja", BITER + "टोकेर", "かまれて"), new Rule("ne", "ja", BITER + "टोक(?:्यो|ेको|ेछ|ेका)" + REST, "かまれた"),
            new Rule("ne", "ja", BITER + "टोक(?!ेर|्यो|ेको|ेछ|ेका)" + REST, "かむ"),
            new Rule("ja", "vi", "蚊に刺され(?:ました|た|て)", "bị muỗi đốt"),
            new Rule("ja", "ne", "(?<=(?:蜂|ハチ|はち)に[^。、]{0,8})刺され(?:ました|た|て)", "चिल्यो"),
            new Rule("ja", "ne", HOARSE, "स्वर बसेको"), new Rule("ja", "vi", HOARSE, "khàn giọng"),
            new Rule("ja", "ne", "(?:体|身体|からだ)がだる(?:いです|い|くて|く)", "जीउ गलेको"),
            new Rule("ja", "ne", LEAKED, "लुगामै पिसाब"), new Rule("ja", "vi", LEAKED, "són tiểu"), new Rule("ja", "vi", URINE + "(?:ました|ちゃい?|た|て)", "són tiểu"),
            new Rule("ja", "ne", URINE + "(?:てしまいました|てしまった|ちゃいました|ちゃった|ました|た)", "लुगामै पिसाब भयो"), new Rule("ja", "ne", URINE + "て(?!しま)", "लुगामै पिसाब भएर"),
            new Rule("ja", "vi", "胸が(?:しめつけられる|締めつけられる|締め付けられる)", "tức ngực"),
            // 薬をやめないで came back as "please don't not-stop", 電気がついたまま as "is not on"
            new Rule("ja", "ne", "(?:(?:や|辞)めないで|(?<=(?:薬|内服|治療|リハビリ|飲むの)を)止めないで)(?:ください|下さい)?", "नछोड्नुहोस्"),
            // まだ立たないで: अझै (still) asks to go on not standing up, "đừng … nữa" not to do it any more
            new Rule("ja", "ne", NOT_YET, "अहिले"), new Rule("ja", "vi", NOT_YET, "lúc này"),
            // the medicine: "do not stop" was read as "do not leave any", "do not miss" as "do not spill"
            new Rule("ne", "ja", MEDICINE + "नछोड्नु(?:होस्|होला|स्)", "薬をやめないでください"), new Rule("ne", "ja", MEDICINE + "छोड्नु\\s+(?:हुँदैन|हुन्न)", "薬をやめてはいけない"),
            new Rule("ne", "ja", MEDICINE + "नछुटाउनु(?:होस्|होला|स्)", "薬を飲み忘れないでください"), new Rule("ne", "ja", MEDICINE + "छुटाउनु\\s+(?:हुँदैन|हुन्न)", "薬を飲み忘れてはいけない"),
            new Rule("ne", "ja", MEDICINE + "छुट(?:्यो|ेको|ेछ|ायो|ाए|ाउनुभ)" + REST, "薬を飲み忘れた", "(?:घर|कोठा|बस|ट्याक्सी|ट्रेन|अफिस|अस्पताल|पसल|होटल|झोला)मा"), new Rule("ne", "ja", MEDICINE + "नछोडी(?:कन)?", "薬を欠かさず"),
            new Rule("ne", "ja", "(?<=औषधि\\s)(?:एक|1)\\s+(?:छाक|पटक|चोटि|खुराक)\\s+छुट(?:्यो|ेको|ेछ)" + REST, "1回飲み忘れた"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ỏ thuốc(?!\\p{L}| (?:lá|lào|phiện|vào|trong|ra|lên|xuống|độc|mê))", "薬をやめる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ỏ|[Qq]uên|[Bb]ỏ quên) (?:một |1 )?(?:liều|cữ)(?!\\p{L})", "薬を飲み忘れる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Uu]ống bù(?!\\p{L}| (?:nước|điện|khoáng|dịch))", "忘れた分をまとめて飲む"), new Rule("vi", "ja", "(?<!\\p{L})[Uu]ống thuốc đều(?: đặn)?(?!\\p{L})", "薬を欠かさず飲む"),
            new Rule("vi", "ja", "(?<!\\p{L})hết thuốc mới thôi(?!\\p{L})", "薬がなくなるまで"),
            // eye drops were read as blinking or blurred eyes; thuốc nhỏ mắt is the medicine itself
            new Rule("vi", "ja", "(?<!\\p{L}|[Tt]huốc )(?:[Nn]hỏ|[Tt]ra)(?: thuốc)? mắt(?!\\p{L})", "目薬をさす"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]huốc (?:nhỏ|tra) mắt(?!\\p{L})", "目薬"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Tt]huốc )[Nn]hỏ(?: thuốc)? mũi(?!\\p{L})", "点鼻薬をさす"), new Rule("vi", "ja", "(?<!\\p{L}|[Tt]huốc )[Nn]hỏ(?: thuốc)? tai(?!\\p{L})", "点耳薬をさす"),
            // cuống, luống cuống: to panic (read as to push in, to pass water); cuống rốn, cuống họng: a stalk
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Ll]uống )?[Cc]uống(?: lên| quýt| cuồng)?(?!\\p{L})", "慌てる", "[Cc]uống (?:rốn|họng|lưỡi|phổi|lá|hoa|rau|quả|trái|sen|nhau|tim|vé|phiếu|biên|dạ|hành|cỏ|cây|bông)|(?:những|các|cái|phần|cắt|bỏ) cuống(?!\\p{L})"),
            // a cousin: Nepali says whose child it is; in everyday talk कजिन. Not 遠いとこ, いいとこ (a place)
            new Rule("ja", "ne", "(?<=^|[\\s、。「（のが])(?:いとこ|従兄弟|従姉妹)(?=[がはにのをともで、。！？?]|$)", "कजिन"),
            new Rule("ja", "ne", "(?<=^|[\\s、。「（のが])おじ(?=[がはにのをとも])", "काका"), new Rule("ja", "ne", "(?<=^|[\\s、。「（のが])おば(?=[がはにのをとも])", "काकी"),
            // blood pressure and blood sugar are "pressure" and "sugar" in everyday Nepali
            new Rule("ne", "ja", NB + "(?:हाई|उच्च)\\s+प्रेसर", "高血圧"), new Rule("ne", "ja", NB + "(?:लो|न्यून)\\s+प्रेसर", "低血圧"),
            new Rule("ne", "ja", NB + "प्रेसरको\\s+औषधि", "血圧の薬"),
            new Rule("ne", "ja", NB + "(?<!(?:हाई|उच्च|लो|न्यून) )प्रेसर(?!को\\s+औषधि|मा|\\s+न?दि)", "血圧", "काम|पढाइ|अफिस|कुकर|पानी|हावा|टायर|मानसिक|समय|दबाब"),
            new Rule("ne", "ja", NB + "सुगरको\\s+औषधि", "糖尿病の薬"), new Rule("ne", "ja", NB + "सुगर\\s+(?:लागे|लाग्)" + REST, "糖尿病"),
            new Rule("ne", "ja", NB + "सुगर(?=को\\s+(?:रोग|बिरामी))", "糖尿病"),
            new Rule("ne", "ja", NB + "सुगर(?!को\\s+(?:औषधि|रोग|बिरामी)|\\s+(?:लागे|लाग्))", "血糖値", "चिया|कफी|हाल|मिसा|चम्चा|किलो|किन्|कप|गुलियो"),
            new Rule("ne", "ja", NB + "आफ[ुू]खु[सश]ी", "勝手に"),   // of one's own accord; read as "happy"
            new Rule("ja", "ne", "点滴の(?:管|チューブ)", "सलाइनको पाइप"), new Rule("ja", "ne", "(?<![\\p{IsHan}\\u30A1-\\u30FAー]|点滴の)管(?=[をがはにのもで])", "पाइप"),
            new Rule("ja", "ne", "(?<!\\p{IsHan})主人(?!公|たち|役|\\p{IsHan})", "श्रीमान", "犬|しもべ|奴隷|召使|(?:店|宿|屋|館)の"),   // read as the owner
            // the bride of a house is the daughter-in-law; at the wedding she is a bride
            new Rule("ja", "ne", DAUGHTER_IN_LAW, "बुहारी", WEDDING), new Rule("ja", "vi", DAUGHTER_IN_LAW, "con dâu", WEDDING),
            new Rule("vi", "ja", "(?<!\\p{L})[Cc]on cả(?= (?:tôi|của|đang|đã|là|bác|ông|bà|anh|chị)(?!\\p{L}))", "一番上の子"),   // con cả ngày: all day
            new Rule("ja", "ne", "(?<=(?:電気|明かり|灯り|ライト|照明|電灯|ランプ)が)(?:つ|点)いたまま", "बलिरहेको"),
            new Rule("ja", "ne", "(?<=(?:テレビ|エアコン|クーラー|暖房|冷房|扇風機|ラジオ|パソコン|加湿器|機械|ストーブ)が)(?:つ|点)いたまま", "चलिरहेको"),
            new Rule("ja", "ne", "(?:開|あ)いたまま", "खुलै", "席"),
            new Rule("ja", "ne", "(?:ひっ|引っ|引)(?:か|掻)かれ(?:ました|た|て)", "चिथोर्यो"),
            new Rule("ne", "ja", NB + "ओक(?:ल|्य|्छ|्द|्न|ेको|ेका|ेर|िर)" + REST, "吐く"),   // ओके is OK
            new Rule("ne", "ja", NB + "सघाइदिनु(?:होस्|होला|स्)", "手伝ってください"), new Rule("ne", "ja", NB + "सघा(?!इदिनु(?:होस्|होला|स्))(?:उ|इ|ए|य)" + REST, "手伝う"), new Rule("ne", "ja", NB + "छटपटा" + REST, "落ち着かない"),
            new Rule("ne", "ja", NB + "झोक्रा" + REST, "元気がない"),
            new Rule("ne", "ja", NB + "पट्टी(?=\\s+(?:फेर|बाँध|लगा|खोल|हटा|बदल))", "包帯"),
            new Rule("ne", "ja", "(?<=" + NB + "(?:लुगा|कपडा)[^।]{0,20}\\s)फेरि(?:दि|दे)" + REST, "取り替える"),   // read as फेरि (again) or "give back"
            new Rule("ne", "ja", NB + "कोल्टे\\s+फेर्[^\\s।,?!]*", "寝返り"), new Rule("ne", "ja", NB + "कोल्टे\\s+फेरा[^\\s।,?!]*", "体の向きを変える"),
            new Rule("ne", "ja", NB + "सन्चो\\s+(?:छैन|हुँदैन|भएन|लागेन)", "具合が悪い"), new Rule("ne", "ja", NB + "सन्चो\\s+(?:भयो|हुँदै|भएको|भए|हुन्छ)", "具合が良くなる"), new Rule("ne", "ja", NB + "झर्को", "イライラ"),
            new Rule("ne", "ja", NB + "पिसाब\\s+(?:आएको\\s+छैन|आएन|आउँदैन|आइरहेको\\s+छैन)", "おしっこが出ない"),
            new Rule("ne", "ja", NB + "पिसाब\\s+रोकि" + REST, "おしっこが出ない"),
            // काम्नु: to shiver (read as to be tired, to work); काम छ: there is work
            new Rule("ne", "ja", NB + "(?:काम्(?:छ|छन्|छु|दै|दैछ|यो|न)|काँप्(?:छ|दै|यो)|काम(?:ेको|िरहेको|ेर|िरहनु))(?![\\u0900-\\u0963])", "震える"),
            new Rule("ne", "ja", NB + "(?:खाना|खान|केही\\s+खान)\\s+(?:रुच्दैन|रुचेन|रुचेको\\s+छैन|मन\\s+रुच्दैन)", "食欲がない", "(?:यो|त्यो|यस्तो|त्यस्तो)\\s+खाना"),
            new Rule("ne", "ja", NB + "घाँटीमा(?=[^।]{0,24}(?:अड्क|काँडा))", "のどに"),
            new Rule("ne", "ja", NB + "टाउको\\s+निहुराउनु(?:होस्|होला|स्)", "頭を下げてください"),
            new Rule("ne", "ja", NB + "कुर्नु(?=प|\\s+पर)", "待つ"),
            new Rule("ne", "ja", NB + "(?:धन्दा\\s+नमान्नु|(?:पीर|पिर)\\s+न(?:लि|गर्)नु)(?:होस्|होला|स्)", "心配しないでください"), new Rule("ne", "ja", NB + "(?:पीर|पिर)\\s+(?:पर्|परे|लाग्|लागे)" + REST, "心配になる"),
            // भरे: later today (read as to charge); पानी भरे: filled
            new Rule("ne", "ja", NB + "भरे(?=\\s+(?:फेरि|बेलुका|बेलुकी|साँझ|राति|आउ|जा|भेट|कुरा|फोन|खा))", "今晩", "(?:पानी|हावा|तेल|फारम|फाराम)\\s+भरे"),
            new Rule("ne", "ja", NB + "नाडी(?=\\s+(?:छाम|हेर|नाप|चल))", "脈"),
            new Rule("ne", "ja", NB + "जीउ\\s+(?:गलेर|गलेको|गल्यो|गल्छ)", "体がだるい"),
            new Rule("ne", "ja", NB + "जीउ\\s+उठा" + REST, "体を起こす"), new Rule("ne", "ja", NB + "स्वर\\s+बस" + REST, "声がかれる"),
            new Rule("ne", "ja", NB + "मर्क(?:ि|े|्)" + REST, "捻挫"),
            new Rule("ne", "ja", "(?<=(?:यहाँ|कागज|कागजमा|कागजात|कागजातमा|फाराम|फाराममा|फर्ममा|दस्ताबेजमा|दस्तावेजमा|सम्झौतामा|रसिदमा|चेकमा|तल|नामको)\\s)सही\\s+गर[^\\s।,?!]*", "サイン"),
            new Rule("ja", "vi", "(?:のど|喉|ノド)に(?:詰|つ)ま(?:りました|って|った|りそう)", "mắc ở cổ họng"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Hh]óc xương cá(?!\\p{L})", "魚の骨がのどに刺さった"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Hh]óc xương(?!\\p{L}| cá(?!\\p{L}))", "骨がのどに刺さった"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ị hóc(?!\\p{L}| xương)", "のどに詰まった"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Nn]ấc cụt|(?:[Bb]ị|cơn|hết) nấc(?! cụt))(?!\\p{L})", "しゃっくり", "khóc"),   // khóc nấc: to sob
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ờm(?!\\p{L})|(?<=(?:khạc|ra|nhiều|có|hút) )đàm(?!\\p{L}| (?:phán|thoại|đạo))", "痰"),
            new Rule("vi", "ja", "(?<!\\p{L})[Nn]gồi dậy(?!\\p{L})", "起き上がる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ỡ sốt(?!\\p{L})", "熱が下がる"), new Rule("vi", "ja", "(?<=(?:[Ăă]n|[Uu]ống|[Hh]úp)[^.,?!]{0,24} )cho nóng(?!\\p{L})", "温かいうちに"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?khê(?= (?:rồi|mất|hết)|\\s*[.,?!]|\\s*$)", "焦げた"), new Rule("vi", "ja", "(?<!\\p{L})[Ll]âu lâu(?= (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|mới|lại|một))", "たまに"),
            new Rule("vi", "ja", "(?<!\\p{L})[Xx]ích lại(?: gần)?(?: đây)?(?!\\p{L})", "こちらに寄る"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gả lưng ra (?:đằng |phía )?sau(?!\\p{L})", "後ろにもたれる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ết nước(?= (?:rồi|mất)|\\s*[.,?!]|\\s*$)", "水がなくなる"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]ỉnh lại(?!\\p{L})", "意識が戻る"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ắt mạch(?!\\p{L})", "脈を取る"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gủ (?:gật|gà ngủ gật|gà gật)(?!\\p{L})", "うとうとする"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Tt]rẹo|[Vv]ẹo|[Ss]ái) cổ(?!\\p{L}| (?:tay|chân))", "首を寝違える"), new Rule("vi", "ja", "(?<=(?:[Vv]ai|[Gg]áy|[Cc]ổ)(?: tôi| em| cháu| bác| bà| ông)? (?:bị |hơi )?)mỏi(?!\\p{L})|(?<!\\p{L})[Mm]ỏi(?= (?:vai|cổ|gáy)(?!\\p{L}))", "こる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê lại gối(?!\\p{L})", "枕を直す"), new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê cao gối(?!\\p{L})", "枕を高くする"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]uông tay(?!\\p{L})", "手を離す"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]hổ ra(?!\\p{L})", "吐き出す"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]âm lại(?!\\p{L})", "温め直す"), new Rule("vi", "ja", "(?<!\\p{L})[Hh]âm(?: nóng)?(?!\\p{L}| lại| nóng)", "温める"),
            new Rule("vi", "ja", "(?<=(?:[Hh]âm|[Hh]âm lại|[Hh]âm nóng|[Ăă]n|[Hh]úp|[Nn]ấu|[Uu]ống|[Bb]át|[Cc]hén|[Tt]ô|[Nn]ồi|[Mm]úc|[Tt]hìa|[Mm]uỗng) )canh(?!\\p{L})", "スープ"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]anh(?= (?:mặn|nhạt|nguội|nóng|chua|này|còn|hết))", "スープ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp vai(?!\\p{L})", "肩をもむ"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp chân(?!\\p{L})", "足をもむ"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp tay(?!\\p{L})", "手をもむ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp lưng(?!\\p{L})", "背中をもむ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Cc]hườm (?:đá|lạnh)(?!\\p{L})", "冷やす"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]hườm (?:nóng|ấm)(?!\\p{L})", "温める"),
            // đỡ chưa, đỡ hơn: better (read as to hold up); đỡ bà ngồi dậy: to hold up
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ỡ(?: hơn)?(?= (?:chưa|hơn|rồi|nhiều|chút|phần nào|một chút|một phần)(?!\\p{L}))(?: hơn)?", "良くなる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Nn]ặng tai|[Ll]ãng tai|[Nn]ghễnh ngãng)(?!\\p{L})", "耳が遠い"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Bb]í tiểu(?!\\p{L})", "尿が出ない"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Ll]ên máu|(?:[Bb]ị |[Ll]ên )?[Tt]ăng xông)(?!\\p{L})", "血圧が上がる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Tt]ụt huyết áp(?!\\p{L})", "血圧が下がる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị lẫn|[Ll]ú lẫn)(?= (?:rồi|nhiều|hẳn)|\\s*[.,?!]|\\s*$)", "認知症がある"), new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ãng trí(?!\\p{L})", "忘れっぽい"),
            new Rule("vi", "ja", "(?<!\\p{L})[Gg]iúp (?:tôi|em|cháu|mình|anh|chị|con|bác) một tay(?!\\p{L})", "手伝ってください"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Tt]rúng gió(?!\\p{L})", "急に具合が悪くなる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê gối(?!\\p{L})", "枕を当てる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Kk][ỳì]|[Cc]hà) lưng(?!\\p{L})", "背中を洗う"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ll]au người(?!\\p{L})", "体を拭く"), new Rule("vi", "ja", "(?<!\\p{L}|nhúc )[Nn]hích(?!\\p{L})", "体をずらす"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ồn chồn(?!\\p{L})", "そわそわする"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]hay băng(?!\\p{L})", "包帯を交換する"),
            new Rule("vi", "ja", "(?<!\\p{L}|bị )đi ngoài(?= (?:được )?(?:chưa|không)(?!\\p{L}))|(?<=chưa )đi ngoài(?!\\p{L})", "便が出る"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt][íý] nữa(?!\\p{L}| (?:là|thì))", "あとで"), new Rule("vi", "ja", "(?<!\\p{L})[Mm]ai mốt(?!\\p{L})", "そのうち"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Mm]ột )[Nn]gày kia(?!\\p{L})", "あさって"),   // một ngày kia: one day
            new Rule("vi", "ja", "(?<!\\p{L})[Ss]au mỗi bữa(?: ăn)?(?!\\p{L})", "毎食後"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]rước mỗi bữa(?: ăn)?(?!\\p{L})", "毎食前"),
            new Rule("vi", "ja", "(?<!\\p{L})gộp (?:hai|2) (?:lần|liều)(?!\\p{L})", "2回分をまとめて"),   // two doses at once, not "all at once"
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kia(?!\\p{L})", "おととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày mốt(?!\\p{L})", "あさって"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kìa(?!\\p{L})", "さきおととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày kìa(?!\\p{L})", "しあさって"),
    };

    /** 足がつりました, 足がよくつる, 足がつって; not 足がつるつる (smooth) */
    private static Rule cramp(String src, String tgt, String part, String word, int form) {
        String[] end = {"(?:りました|った(?!ら))", "(?:って|ったら)", "(?:ります|る(?!つる)|りそう|りやす)"}, verb = {"बाउँडियो", "बाउँडिएर", "बाउँडिन्छ"};
        return new Rule(src, tgt, part + "(?:よく|急に|また|すぐ)?(?:つ|攣)" + end[form], word + " " + verb[form]);
    }

    /** {@code terms} and the hints for the fixed expressions and the everyday words ({@link HintWords}) of {@code text};
     *  {@code terms} itself when there is none. */
    public static List<Glossary.Term> add(String src, String tgt, String text, List<Glossary.Term> terms) {
        return HintWords.add(src, tgt, text, addFixed(src, tgt, text, terms));
    }

    private static List<Glossary.Term> addFixed(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.fixedTerms", "true"))) return terms;
        List<Glossary.Term> out = null;
        for (Rule r : RULES) {
            if (!r.src.equals(src) || !r.tgt.equals(tgt) || (r.unless != null && r.unless.matcher(text).find())) continue;
            Matcher m = r.p.matcher(text);
            if (!m.find()) continue;
            boolean known = false;   // a glossary entry for the same words is kept instead
            if (terms != null) for (Glossary.Term t : terms) if (t.source.contains(m.group())) known = true;
            if (known) continue;
            if (out == null) out = terms == null ? new ArrayList<>() : new ArrayList<>(terms);
            out.add(Glossary.Term.hint(m.group(), r.out.contains("$1") ? r.out.replace("$1", String.valueOf(Character.digit(m.group(1).charAt(0), 10))) : r.out));
        }
        return out == null ? terms : out;
    }
}
