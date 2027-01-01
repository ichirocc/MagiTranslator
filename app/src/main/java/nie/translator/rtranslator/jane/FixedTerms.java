package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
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
        private final String regex, unlessRegex;   // unless: words in the text with which the expression is another one
        private volatile Pattern p, unless;        // made when the direction is first used: several hundred rules, one direction needs about half of them
        Rule(String src, String tgt, String regex, String out) { this(src, tgt, regex, out, null); }
        Rule(String src, String tgt, String regex, String out, String unless) {
            this.src = src; this.tgt = tgt; this.regex = regex; this.out = out; this.unlessRegex = unless;
        }
        Matcher in(String text) {
            Pattern q = p;
            if (q == null) p = q = Patterns.of(regex);
            return q.matcher(text);
        }
        /** the words with which it is another expression are not in {@code text} */
        boolean applies(String text) {
            if (unlessRegex == null) return true;
            Pattern q = unless;
            if (q == null) unless = q = Patterns.of(unlessRegex);
            return !q.matcher(text).find();
        }
    }

    /** every rule can be read (they are made on first use): the number of rules, for the test */
    static int check() {
        for (Rule[] rules : new Rule[][]{RULES, More.RULES})
            for (Rule r : rules) { Pattern.compile(r.regex); if (r.unlessRegex != null) Pattern.compile(r.unlessRegex); }
        return RULES.length;
    }

    /** magi.517: the rules of resources/jane/fixed_terms_more.tsv, the same rows as in the Windows version; read on first use */
    static final class More {
        private More() {}
        static final Rule[] RULES = read();
        static int count() { return RULES.length; }

        private static Rule[] read() {
            List<Rule> all = new ArrayList<>();
            try (InputStream in = FixedTerms.class.getResourceAsStream("/jane/fixed_terms_more.tsv")) {
                if (in == null) return new Rule[0];
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] c = line.split("\t", -1);
                    if (c.length >= 4) all.add(new Rule(c[0], c[1], c[2], c[3], c.length < 5 || c[4].isEmpty() ? null : c[4]));
                }
            } catch (IOException e) {
                return new Rule[0];   // the translation goes on without these hints
            }
            return all.toArray(new Rule[0]);
        }
    }

    // a Nepali word on its own: no Devanagari letter before it, only a case ending after it
    private static final String NB = "(?<![\\u0900-\\u0963\\u0966-\\u097F])", NE = "(?=(?:को|का|की|सम्म|देखि|नै|मात्र)?(?![\\u0900-\\u0963\\u0966-\\u097F]))";
    private static final String COUNT = "(?:[0-9]|एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|दश|वटा|ओटा)";
    private static final String SPAT_OUT = "(?:खाना|भात|औषधि|दबाई|चक्की|पानी|दूध|झोल|रगत|खकार|कफ)";
    private static final String PILLS = "(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:औषधि|औषधी|दबाई|दवाई|दवा|चक्की|ट्याब्लेट|ट्याबलेट)";
    /** Food that somebody may be given; "in the food" (मा) is only what the medicine is mixed into. */
    private static final String FOOD = "(?:खाना|भात|दाल|खाजा|जाउलो|फलफूल|झोल|सुप|दही|रोटी|बिस्कुट|अण्डा)(?!मा)";
    /** Before, after or with a meal: a time, not the thing that is given. */
    private static final String MEALTIME = "(?:खाना|भात|खाजा)(?:\\s|)(?:(?:खानु|खानुभन्दा|भन्दा|)(?:\\s|)(?:अघि|अगाडि|पहिले)|पछि|सँग|खाएपछि|खाए पछि|खाइसकेपछि)(?![\\u0900-\\u0963])";
    /** Between the meal and खुवा only who gives it or to whom (मैले, उहाँलाई): any other word may be the thing that is given. */
    private static final String WHO = "(?:\\s[^\\s।?!,]{1,14}(?:ले|लाई)|\\s(?:पनि|मात्र|बिस्तारै|तुरुन्तै)|)";
    /** what the medicine is taken with, or how often: पानीसँग, मनतातो पानीले, सधैं */
    private static final String TAKEN_WITH = "(?:(?:\\s(?:मनतातो|तातो|चिसो|एक गिलास)|)\\sपानी(?:\\s|)(?:सँग|सित|ले)|\\s(?:सधैं|सधैँ|सधै|नियमित)|)";
    private static final String TABLET = "(?:चक्की|ट्याब्लेट|ट्याबलेट|गोली)";
    private static final String AFTER_2 = "(?<!し)あさって(?!の方)|明後日(?!の方)", BEFORE_2 = "(?<!さき)(?:おととい|おとつい)(?!来い|きやがれ)|一昨日(?!来い)",
            AFTER_3 = "しあさって|明々後日|明明後日", BEFORE_3 = "さきおととい|さきおとつい|一昨々日|一昨昨日";

    // a clause of its own (HEAD ... ALONE): Không có gì ạ is "not at all", tủ không có gì is "nothing"
    private static final String HEAD = "(?<=^|^\\s|[.!?,] |ơi |[Dd]ạ |[Vv]âng |[Ừừ] )", ALONE = "(?=(?: (?:ạ|à|nhé|nha|nhá|nhỉ|đấy|đó|mà|thôi|luôn|rồi|chị|anh|cô|chú|bác|em|cháu|con|bạn))*\\s*(?:[.!?…,]|$))";
    private static final String OPENS = "(?<=^|^\\P{L}|[.!?] |(?:^|[.!?] )(?:[Dd]ạ|[Vv]âng|[Ồồ]|[Àà]|[Oo]h|[Ôô]i|[Tt]hôi|[Kk]hông|[Nn]ày|[Ừừ]|[Rr]ồi),? |ơi,? )";
    // not Em về trước nhé, chị làm nốt cho: said by the one who stays
    private static final String LEAVES = "(?![^.!?]*,? (?:chị|anh|cô|chú|bác) (?:sẽ |còn |phải )?(?:làm|ở lại|trực|lo|dọn|trông|coi)(?![^.!?]*(?:giúp|hộ|cho) (?:em|cháu|con|tôi)))(?=(?: (?:đây|luôn|nhé|nha|nhá|ạ|nghen))*\\s*(?:[.!…,]|$))";
    private static final String BEFORE_BOSS = "आज|हिजो|भोलि|अहिले|अनि|र|तर|मैले|हामीले|म|हामी|हाम्रो|मेरो|तपाईंको|त्यो|यो|कि|पनि|बिहान|बेलुका|राति|अब|हाम्रा|तपाईंले|नयाँ|कुरा|अर्को|सबै",
            BEFORE_VERB = "(?:आज|हिजो|भोलि|पर्सि|अहिले|बिहान|बेलुका|राति|कहिले|कहाँ|कति|बजे|किन|पनि|त|घर|बिरामी|एकछिन|ढिलो|छिटो|सँगै|मलाई|हामीलाई|काम|फोन|[०-९0-9]+|[\\u0900-\\u097F]+मा)";
    /** a question about what somebody has done before: …たことがありますか？ */
    private static final String EVER = "(?=(?:が|は|って)?(?:ありますか|あるんですか|ございますか|(?:あります|ある)？))";
    private static final String BITTEN = "(?:(?<!つ)か|噛|咬)まれ(?:ました|た|て)", NEVER_BITTEN = "(?:か|噛|咬)まれ(?:て(?=い?(?:ない|ませ))|た(?=こと))",
            DOG = "(?<=(?:犬|イヌ)に[^。、]{0,10})", CAT = "(?<=(?:猫|ネコ)に[^。、]{0,10})",
            SNAKE = "(?<=(?:蛇|ヘビ|へび)に[^。、]{0,10})", TAY = "(?<!\\p{L})[Tt]ay(?!\\p{L})",
            CASE = "(?=(?:मा|को|का|की|ले|लाई|सँग)?(?![\\u0900-\\u0963\\u0966-\\u097F]))",
            BITER = "(?<=(?:कुकुर|बिरालो|साँप|सर्प|मुसा|बाँदर)(?:ले|हरूले)[^।]{0,24}\\s)", REST = "[^\\s।,?!]*",
            HOARSE = "声が(?:(?:か|枯)れ|かすれ)(?:ました|ています|ている|て|た)", LEAKED = "(?<=(?:トイレ|間に合)[^。]{0,16})(?:も|漏)らし(?:ました|た|て)", URINE = "(?:おしっこ|お小水|尿)[をが](?:も|漏)らし";

    private static final String SCAFFOLD = "足場(?!が(?:悪|わる|不安|ぬかる|滑)|の悪)", HAIL = "雹|ひょう(?=が(?:降|ふ))", DIED = "亡くな(?:られました|りました|られた|った)",
            SON_S_WIFE = "(?<![\\p{IsHan}お])嫁(?!い[でだ]|[ぐぎげ]|がせ|さん|入り|\\p{IsHan})", WORN = "(?:ズボン|服|パンツ|靴|スカート|ウエスト|パジャマ|シャツ|セーター|靴下|下着|指輪|おむつ|袖|洗濯物)";
    /** お盆 with dishes on it, carried, wiped: the tray, not the festival in August */
    // 〜てもらってください; with somebody named (田中さんに座ってもらってください) the Vietnamese is right without a hint
    private static final String AWAITED = "薬|結果|連絡|返事|電話|荷物|ご飯|ごはん|食事|朝食|昼食|夕食|お昼|お茶|料理|書類|報告", RIDE = "タクシー|バス|車|迎え|送迎|救急車";
    // お花の先生, リハビリの先生 stay as they are; so does 先生 beside words of a school
    private static final String DOCTOR = "(?:(?<=[こそあど]の|うちの|担当の|当直の|夜勤の|昨日の|今日の|明日の|病院の|施設の|いつもの)|(?<!の))先生",
            TEACHER = "学校|幼稚園|保育|大学|塾|教室|授業|クラス|担任|校長|教頭|園長|宿題|試験|テスト|レッスン|ピアノ|日本語|英語|語学|ネパール語|ベトナム語|数学|国語|音楽|体操|ヨガ|書道|習字|茶道|生徒|学生|部活|運動会|遠足|登校|下校|卒業|入学|進学|ほめ|褒め|教え|勉強|習[いうっ字]|実習|研修|講師|講義|教授|ケアマネ|教わ|合格|受験|元先生|(?:息子|娘|母|父|夫|妻|主人|兄|弟|姉|妹|孫|私|わたし|僕|彼|彼女|お母さん|お父さん)(?:さん)?[はも]、?(?:昔|以前)?、?先生|先生(?:に?なり|になる|をして|をやって|を目指|でした|だった|(?:と|って)お?(?:呼|よ[ばびぶべんぼ]|言|い[わいうっ]))";
    // sáu tháng sau nữa: six months from now, hai tuần trước nữa: two weeks before that. A count before the word is no 再来月 / 先々週;
    // thứ Năm tuần sau nữa (Thursday), tháng sáu năm sau nữa (June), ngày mười tháng sau nữa (the 10th) are
    private static final String VI_COUNT = "(?<!(?:[Tt]hứ|[Tt]háng|[Nn]gày|[Mm]ùng|[Mm]ồng) )(?:[Nn]ửa|[Mm]ột|[Mm]ốt|[Hh]ai|[Bb]a|[Bb]ốn|[Tt]ư|[Nn]ăm|[Ll]ăm|[Ss]áu|[Bb]ảy|[Bb]ẩy|[Tt]ám|[Cc]hín|[Mm]ười|[Mm]ươi|[Cc]hục|[Tt]răm|[Nn]ghìn|[Nn]gàn)",
            VI_SPAN = "(?<!\\p{L}|(?:[Hh]ết|[Cc]ả|[Tt]hêm|[Mm]ấy|[Vv]ài|[Dd]ăm|[Nn]hiều|[Nn]hiêu|[Íí]t|[0-9]|" + VI_COUNT + ") )";
    private static String afterNext(String span) { return VI_SPAN + span + " sau nữa(?!\\p{L}| (?:là|thì) (?:đủ|hết|tròn|được|xong|vừa))"; }
    private static String beforeLast(String span) { return VI_SPAN + span + " trước nữa(?!\\p{L})"; }
    // phòng số năm kia: that room no. 5; người thứ năm kia: that fifth one
    private static final String YEAR_BEFORE_LAST = beforeLast("[Nn]ăm") + "|(?<!(?:[Ss]ố|[Tt]hứ|[Pp]hòng|[Gg]iường|[Tt]ầng|[Ll]ầu|[Bb]àn|[Kk]hu|[Nn]hà|[Tt]rang) )" + VI_SPAN + "[Nn]ăm kia(?!\\p{L})";
    private static final String HAVE_THEM = "もらって(?=ください|下さい|ね|[。！!]|$)", NAMED = "(?:さん|くん|君|様|看護師|先生|医師|医者|家族|息子|娘|職員|スタッフ|誰か|だれか|ヘルパー|業者|みんな|皆|人|子|方)に";
    static final String NAIL_CLIPPER = "爪切り(?=は(?:どこ|ありま)|が(?:ない|ありま|見つか)|を(?:取|貸|持|使|渡|探|買|借|返))";
    static final String TRAY = "お盆(?=は(?:どこ|ありま|いりま|洗)|に(?:食器|茶碗|お茶|湯|薬|コップ|料理|皿|お皿|載|の[せっ]|乗|置|並|戻)|の上|を(?:下げ|持|運|拭|片付|片づ|取|落|置|渡|返|戻|受|洗|重ね|出)|で(?:運|持)|ごと)|(?<=(?:載せた|のせた|乗せた|この|その|あの|丸い|四角い|大きな|小さな))お盆";
    /** सुजन is a name, and beside a part of the body the swelling */
    static final String SWOLLEN = "(?<=(?:खुट्टा|गोडा|हात|घुँडा|घुंडा|अनुहार|आँखा|गिजा|पैताला|औँला|औंला|कुर्कुच्चा|गाला)(?:मा|को|का)?\\s)सुजन(?![\\u0900-\\u0963\\u0966-\\u097F])|(?<![\\u0900-\\u0963\\u0966-\\u097F])सुजन(?=\\s+(?:अलि\\s+|धेरै\\s+)?(?:घट|बढ|कम|निको))";

    // con trai bà: somebody else's son, whoever is spoken to; cháu trai tôi may be a nephew, so only an old person's is a grandchild.
    // Not con trai ông Sharon, con gái của bạn tôi (the hint would hide whose), nor tôi là con gái bà ấy (said of oneself)
    // con trai em mấy tuổi rồi?: em is then the listener
    private static final String IN_A_QUESTION = "[^.!?,;\\n]*(?:\\?|(?<!\\p{L})(?:mấy|bao nhiêu|bao giờ|khi nào|thế nào|đâu|gì|không|chưa)(?: (?:ạ|rồi|tuổi|nhỉ|thế|vậy|anh|chị|em|cháu))*\\s*(?:[.,;]|$))";
    private static final String WHOSE = "(?!\\p{L})(?: (?:ấy|ta)(?!\\p{L}))?(?! (?:\\p{Lu}|(?:tôi|em|mình|cháu|con|bè|thân|học|nội|ngoại)(?!\\p{L})))",
            YOURS = " (?:của )?(?:ông bà|anh chị|cô chú|bà|ông|bác|cụ|cô|chú|anh|chị|bạn|(?:em|cháu)(?=" + IN_A_QUESTION + "))" + WHOSE, MINE = " (?:của )?(?:tôi|mình|tui|(?:em|cháu)(?!" + IN_A_QUESTION + "))(?! (?:ấy|ta|nó|gái|trai|họ|út|dâu|rể)(?!\\p{L}))(?!\\p{L})",
            NOT_EM = "(?<!\\p{L})(?:[Tt]ôi|(?:[Aa]nh|[Cc]hị) sẽ)(?!\\p{L})",   // tôi speaks to em: her son
            I_MY = " (?:của )?(?:tôi|mình|tui)(?!\\p{L})", EM_MY = " (?:của )?(?:em|cháu)(?!" + IN_A_QUESTION + ")(?! (?:ấy|ta|nó|gái|trai|họ|út|dâu|rể)(?!\\p{L}))(?!\\p{L})",
            AN_ELDER_S = " (?:của )?(?:ông bà|bà|ông|bác|cụ)" + WHOSE, CHILD = "(?<!\\p{L})(?<!(?:[Tt]ôi|[Ee]m|[Cc]háu|[Cc]on|[Mm]ình) là )";
    private static final String IN_PEACE = "[Đđ]ể (?:tôi|em|cháu|con|mình|ông|bà|bác|cụ|cô|chú|anh|chị) yên(?! (?:tâm|lòng|ổn|nghỉ|giấc|thân|tĩnh|ắng|vị)(?!\\p{L}))(?!\\p{L})";
    private static final String TIMES_TABLE = "(?<![0-9０-９〇一二三四五六七八九十百千.．第])九九(?![0-9０-９〇一二三四五六七八九十百千万億年月日時分度歳才%％パ.．点人個回番・]|です|でし|だった)";   //酸素は九九です is 99
    private static final String NE_LETTER = "[\\u0900-\\u0963\\u0966-\\u097F]";
    /** 打 said of insulin, not of a head that was hit in the same sentence */
    private static final String BODY_PART = "(?:顔|おでこ|頭|腰|膝|ひざ|肘|ひじ|肩|胸|背中|お尻|足|腕|体)を",
            INSULIN = "(?<=(?:インスリン|インシュリン)[^。！!？?]{0,14})(?<!" + BODY_PART + ")(?<!" + BODY_PART + "強く)打";
    private static final String LISTLESS = "元気が(?:ありません|ない(?!ら)|なく(?!な))", WHICH_FOOT = "(?:どちら|どっち)の(?:お?足|脚)(?!\\p{IsHan})", WHICH_HAND = "(?:どちら|どっち)のお?手(?!\\p{IsHan}|伝|すり)",
            BUMPED = "(?<=(?:顔|顔面|頭|おでこ|腰|膝|ひざ|肘|ひじ|肩|胸|背中|お尻|足|腕|体|どこか)を?(?:強く)?)打",
            GAVE_WAY = "っ(?=[てた])(?!て(?:もら|いただ|頂|くだ|下さ|くれ|あげ|おき|おい|ほし|欲し))",   // 肩を打ってもらいました: an injection
            ETC = "(?:[Ee][Tt][Cc]|ＥＴＣ|ｅｔｃ)\\s*カード", WELL_DONE = "偉いです(?=ね)|えらいです(?=ね)|(?:偉|えら)い(?=ね[。、！!]|ね$)",
            ARRIVED = "(?<!落ち|追い|\\p{IsHan})着いたら", CAUGHT = "警察|警官|犯人|泥棒|逮捕|鬼";
    private static final String FALLEN = "(?:आमा|बुबा|बुवा|बाबा|हजुरआमा|हजुरबुबा|हजुरबा|बाजे|बज्यै|बिरामी|दिदी|दाइ|दाजु|भाइ|बहिनी|छोरा|छोरी|श्रीमान|श्रीमती|सान|जी|ज्यू|उहाँ|बच्चा|नानी)",
            SLIPPERY = "(?:बाथरुममा|शौचालयमा|ट्वाइलेटमा|भान्सामा|कोठामा|करिडोरमा|बाटोमा|आँगनमा|भुइँमा|भुइँ|चिप्लो|चिप्लेर|चिप्लिएर|ठेस\\sलागेर|चक्कर\\sलागेर|रिँगटा\\sलागेर|झन्डै|झण्डै|[\\u0900-\\u0963]{1,14}बाट)",
            // before "fell": the family, a resident, myself, a place; before "falls", which is mostly "fights": not myself alone
            FALLS = "(?<=" + NB + "(?:म|मैले|" + FALLEN + "|" + SLIPPERY + ")\\s[^।,?!]{0,30})(?<=\\s)", FALLS_AGAIN = "(?<=" + NB + "(?:" + FALLEN + "(?:लाई)?|" + SLIPPERY + "|उठ्दा|हिँड्दा|झर्दा|ओर्लँदा|चढ्दा|एक्लै|नत्र|राति|बारम्बार|धेरै\\sपटक)\\s[^।,?!]{0,30})(?<=\\s)",
            FIGHTS = "(?:सँग|संग|सित)(?!" + NE_LETTER + ")|प्रयोग\\sग|विरुद्ध|बिरुद्ध|विपक्ष|" + NB + "(?:लागि|लडा[इई]|युद्ध|झगडा|शत्रु|दुश्मन|चुनाव|हामी|उनीहर|तिनीहर|मुद्दा|अदालत|सेना|सिपाही|सैनिक|खेलमा|खेलाडी|म्याच|स्वतन्त्र|अधिकार|न्याय|देश|राजा|तरबार|तरवार|हतियार|बहादुर|वीर|जित्|जिते|हार्|हारे|मैदान|दुवै|दुई\\sजना(?!\\s(?:बिरामी|बाजे|बज्यै|हजुरआमा|हजुरबुबा|बच्चा|नानी))|एकअर्का|एक\\sआपस)|\\sर\\s\\S+\\sलड";

    private static final String BEANS = NB + "(?:दाल|चना|राजमा|भटमास|गहत|मास|मुग|मुगी|केराउ|सिमी|बोडी|चामल|मस्याङ|क्वाँटी)";

    // 鼻をかまれました (blew her nose), よく噛まれて (chewed well): the polite form, nobody was bitten
    // not băng keo (sticky tape), băng vệ sinh (pads), băng cá nhân (plaster), băng đạn (magazine); cuốn băng is a tape, đường băng a runway
    private static final String BANDAGE = "(?!\\p{L}| (?:keo|dính|vệ sinh|cá nhân|đạn|đĩa|video|ghi|nhạc|chuyền|rôn|hình|từ|tần|lại phim)(?!\\p{L}))";
    private static final String ASKED = "(?:ください|下さい|(?=ね|よ|[。！!」]|$))", TO_CHEW = "(?:薬|錠剤|カプセル|ガム|飴|アメ|グミ|キャラメル|粒|氷)[をはも]?";
    // 背中を押さないで: push; ボタンを, 傷口を押さないで: press
    private static final String PUSHED = "(?:背中|車いす|車椅子|人|後ろ|ベッド|ドア|扉|台車|カート|荷物|列)[^。、]{0,8}押さないで";
    private static final String CHEWED = "唇|舌|鼻|よく|ゆっくり|しっかり|食べ|ご飯|飲み込";
    private static final String NOT_YET = "まだ(?=(?:(?!ので|から|のに|けど|ため|ても|でも|なら)[^。、！!？?]){1,14}ないで(?:ください|下さい|ね|よ|[。！!]|$))", MEDICINE = NB + "औषधि\\s+(?:खान\\s+)?",
            NEARLY_FELL = "(?:転|ころ)びそうにな", LIFT_HIPS = "(?:腰|お?尻|おしり)を(?:少し|ちょっと)?(?:浮かせ|浮かし|浮かす|うかせ)", ARMS_ROUND = "首に(?:両?手|両?腕)を(?:回|まわ)(?=[しすさ])", TRIPPED = "(?:足|つま先)を(?:引っ?掛け|引っかけ|ひっかけ)",
            REGARDS = "よろしくと?(?:お伝え|おつたえ|伝えて|つたえて|言って|いって)(?:おいて)?(?:ください|下さい|ね|よ)?",
            // an electric cord, not a code (QRコード, コードを書く)
            CORD = "(?<![\\p{IsKatakana}ー\\p{IsHan}A-Za-zＡ-Ｚａ-ｚ0-9０-９])コード(?=(?:が|に|を|は|で|も)[^。]{0,10}(?:抜け|抜い|抜か|つまず|躓|引っか|引っ掛|ひっか|足|邪魔|じゃま|踏|絡|からま|差し|挿し|危な|転))",
            BED_RAIL = "(?<!\\p{IsHan})(?:ベッドの?)?柵(?=を(?:上げ|あげ|下げ|さげ|下ろ|おろ|降ろ|付け|つけ|外し|外さ|外す|外そ|はず|握|にぎ|持|つか|しっかり))",
            HURT_BY = "(?<=(?:さん|さま|様|くん|人|方|者)に(?:急に|突然|また|今日|さっき)?(?:顔を|腕を|手を|足を|頭を|背中を|お腹を)?)", WAS = "(?:ました|まして|た|て)",
            DO_BUTTON = "ボタンを(?:留め|とめ|止め|かけ|掛け|はめ|閉め)(?!違|ちが)", UNDO_BUTTON = "ボタンを(?:外|はず)(?=[しすさ])", CALL_BUTTON = "ナースコール|リモコン|呼び出し|非常|緊急|スイッチ|機械|エレベーター|押",
            // 田中さんの息子さん, その娘さん: somebody else's; a family word at the head of its clause is the listener's
            THEIR = "(?<=^|[。、！？!?\\s「]|今日は|今日|昨日は|昨日|明日は|明日|さっき|先ほど|今|もうすぐ)", FAMILY_END = "(?=(?:が|は|に|から|も|へ|と|の(?:お名前|電話|お仕事|写真|お話)|を|、|です|って)(?!亡|なくし))",
            DAUGHTER_IN_LAW = "お?嫁さん", WEDDING = "結婚|花嫁|もら|なりた|なって|になる|欲し|ほし|きれい|綺麗|美し|式";

    private static final Rule[] RULES = {
            // 九九: the times table, not 99 (九九パーセント) nor a list of nines; 氷点下5度 is written -5度 before (JaBelowZero)
            new Rule("ja", "ne", TIMES_TABLE, "गुणन तालिका"), new Rule("ja", "vi", TIMES_TABLE, "bảng cửu chương"),
            new Rule("ja", "ne", "氷点下(?!\\s?[0-9０-９〇一二三四五六七八九十])", "शून्यभन्दा तल"),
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
            // そうなんですよ！ at the start: yes, that's right; it came out as "is that so?". Not そうなんですね, which asks that
            new Rule("ja", "ne", "(?<=^|^(?:はい|ええ|うん|いや)、)そうなんです(?:よね|よ(?!ね))?(?=[ー～〜。！!、]|$)", "हो नि"),
            new Rule("ja", "ne", "(?<=(?:バンド|グループ|ユニット|コンビ|アイドル|チーム|会社|組合|国会|議会)[^。、]{0,12})解散", "विघटन", "警察|警官|群衆|デモ|集会"),
            new Rule("ja", "ne", "(?!" + NEVER_BITTEN + ")" + BITTEN, "टोक्यो", CHEWED), new Rule("ja", "ne", NEVER_BITTEN, "टोकेको", CHEWED), new Rule("ja", "vi", DOG + BITTEN, "bị chó cắn", "唇|舌"),
            new Rule("ja", "vi", CAT + BITTEN, "bị mèo cắn", "唇|舌"), new Rule("ja", "vi", SNAKE + BITTEN, "bị rắn cắn", "唇|舌"),
            new Rule("ja", "vi", BITTEN, "bị cắn", CHEWED + "|(?:犬|イヌ|猫|ネコ|蛇|ヘビ|へび)に"),
            new Rule("ne", "ja", BITER + "टोकेर", "かまれて"), new Rule("ne", "ja", BITER + "टोक(?:्यो|ेको|ेछ|ेका)" + REST, "かまれた"),
            new Rule("ne", "ja", BITER + "टोक(?!ेर|्यो|ेको|ेछ|ेका)" + REST, "かむ"),
            new Rule("ja", "vi", "蚊に刺され(?:ました|た|て)", "bị muỗi đốt"),
            new Rule("ja", "ne", "(?<=(?:蜂|ハチ|はち)に[^。、]{0,8})刺され(?:ました|た|て)", "चिल्यो"),
            new Rule("ja", "ne", HOARSE, "स्वर बसेको"), new Rule("ja", "vi", HOARSE, "khàn giọng"),
            new Rule("ja", "ne", "(?:体|身体|からだ)がだる(?:いです|い|くて|く)", "जीउ गलेको"),
            new Rule("ja", "ne", LEAKED, "लुगामै पिसाब"), new Rule("ja", "vi", LEAKED, "són tiểu"), new Rule("ja", "vi", URINE + "(?:ました|ちゃい?|た|て)", "són tiểu"),
            new Rule("ja", "ne", URINE + "(?:てしまいました|てしまった|ちゃいました|ちゃった|ました|た)", "लुगामै पिसाब भयो"), new Rule("ja", "ne", URINE + "て(?!しま|い)", "लुगामै पिसाब भएर"),
            new Rule("ja", "vi", "胸が(?:しめつけられる|締めつけられる|締め付けられる)", "tức ngực"),
            // 薬をやめないで came back as "please don't not-stop", 電気がついたまま as "is not on"
            new Rule("ja", "ne", "(?:(?:や|辞)めないで|(?<=(?:薬|くすり|クスリ|内服|治療|リハビリ|飲むの)を)止めないで)(?:ください|下さい)?", "नछोड्नुहोस्"),
            new Rule("ja", "vi", "点滴を抜(?=[かいきけ])", "rút kim truyền dịch"), new Rule("ja", "vi", "点滴(?=を(?:引っ?張|ひっぱ|外|はず|触|さわ))", "dây truyền dịch"), new Rule("ja", "vi", "洗濯機を(?:回|まわ)(?=[しすさせ])", "chạy máy giặt"),
            new Rule("ja", "ne", "押さないで" + ASKED, "नथिच्नुहोस्", PUSHED),
            // 噛む: to bite is टोक्नु, to chew चपाउनु; the model takes the second for both
            new Rule("ja", "ne", "噛まないで" + ASKED, "नटोक्नुहोस्", TO_CHEW + "噛まないで"), new Rule("ja", "ne", "(?<=" + TO_CHEW + ")噛まないで" + ASKED, "नचपाउनुहोस्"),
            new Rule("ja", "vi", "噛まないで" + ASKED, "đừng cắn", TO_CHEW + "噛まないで"), new Rule("ja", "vi", "(?<=" + TO_CHEW + ")噛まないで" + ASKED, "đừng nhai"),
            new Rule("ja", "ne", "噛みつ(?=[いきくけ]|かれ)|(?<=(?:舌|唇|口の中|頬|指|爪|手|腕|足|人)[をにも])噛(?:んで|んだ|み|む)", "टोक्नु"), new Rule("ja", "vi", "噛まずに|噛まないで(?=飲|のん|お?水で|そのまま|、)", "không nhai"),
            new Rule("ja", "ne", "重い(?:物|もの)を持(?=っ(?:て|ちゃ)|[つた])", "गह्रौँ सामान बोक्नु"),
            new Rule("ja", "ne", "ナースコールを抜(?=[かいきけ])", "नर्स बोलाउने बटनको तार निकाल्नु"), new Rule("ja", "vi", "ナースコールを抜(?=[かいきけ])", "rút dây chuông gọi y tá"),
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
            // everyday talk (2026-12-24)
            // to be thin / to lose weight: words that do not exist (मेसुष्ठ) or "underweight"
            new Rule("ja", "ne", "(?:痩|や)せ(?=てい|てる|てて|てた)", "दुब्लो"),
            // 海外に行ったことがありません: "I never know" (a word that does not exist); 朝ご飯は食べません: "you do not eat", "need not eat"
            new Rule("ja", "ne", "行った(?:こと|事)[がはも]?(?:ありません|ない|無い)(?!か)", "कहिल्यै गएको छैन"), new Rule("ja", "ne", "食べ(?:ません(?!か|でし)|ない(?=です(?!か|ね)))", "खाँदिनँ"),
            // 私は元気ですが、あなたは？: "where are you?". The mark belongs to the hint, which is not followed without it. After a full stop: JaSubject.withoutBack
            new Rule("ja", "ne", "(?<=、)(?:あなた|そちら|そっち)は？$", "तपाईं नि?"),
            // 海外に行ったことがありますか？: "have you not been abroad?"
            new Rule("ja", "ne", "行(?:った|かれた)こと" + EVER, "जानुभएको"), new Rule("ja", "ne", "入院(?:した|された)こと" + EVER, "भर्ना हुनुभएको"),
            // 実家は遠いです: the house of one's parents, not "my house"
            new Rule("ja", "ne", "実家(?!の(?:お?(?:母|父|兄|姉|弟|妹)|両?親|祖[父母]))", "आमाबाबुको घर"),
            // きのこ: not 手続きのこと, そのときのこと
            new Rule("ja", "ne", "(?:(?<![ぁ-ん])|(?<=[をがにはでともへやの]))きのこ(?!と(?:は|が|も|を|だ|で|に|[、。]|なん|じゃ|の|って|か|し|い|$))", "च्याउ"),
            // 兄弟はいますか: sisters too; not 双子の兄弟, 彼の兄弟
            new Rule("ja", "ne", "兄弟(?=(?:は|が|も|って|、)?(?:何人|[0-9０-９一二三四五六七八九十]+人|私を入れて|い(?:ます|ません|ない|る|らっしゃ)|おられ|おりま)|(?:とは?|と(?:とても|すごく)|の)仲)", "दाजुभाइ दिदीबहिनी"),
            // 嫌いな食べ物はありません: "there is no food I like" (the model of 2026-12-24)
            new Rule("ja", "ne", "嫌いな(?!わけ|訳|の|ん|ら)", "मन नपर्ने"),
            new Rule("ja", "vi", "嫌いな(?=人)", "ghét"),
            // お腹が苦しい after a meal: "the stomach trembles"
            new Rule("ja", "ne", "(?:お腹|おなか)が(?:苦|くる)し(?=[いくか])", "पेट भारी"), new Rule("ja", "ne", "二度寝(?=し)", "फेरि सुत्नु"),
            new Rule("ja", "vi", "苦い(?:物|もの|食べ物|食べもの)", "đồ đắng"),   // "spicy food"
            new Rule("ja", "ne", "定期券|定期(?=を(?:忘れ|買|更新|見せ))", "रेलको पास"), new Rule("ja", "vi", "定期券|定期(?=を(?:忘れ|買|更新|見せ))", "vé tháng"),
            new Rule("ja", "ne", "朝?寝坊(?!の)", "ढिलो उठ्नु"), new Rule("ja", "ne", "虫歯(?!が?(?:あり|ある|でき|出来)|に(?:なり|なっ|なる))", "कीराले खाएको दाँत"),
            new Rule("ja", "vi", "(?:ダラダラ|だらだら)(?=し(?!た(?:汗|血))|過ご|と過ご)", "lười biếng"), new Rule("ja", "vi", "(?:イガイガ|いがいが)", "ngứa rát"),
            new Rule("ja", "ne", "(?:お腹|おなか|腹)(?:が|も)?出(?=て(?:き|い|る|ま)|ちゃ|[たま])", "भुँडी लागेको", "おへそ"), new Rule("ja", "vi", "(?:お腹|おなか|腹)(?:が|も)?出(?=て(?:き|い|る|ま)|ちゃ|[たま])", "bụng phệ", "おへそ"),
            new Rule("ja", "vi", "足[がはも](?:速|早)(?=[いくか])", "chạy nhanh"), new Rule("ja", "vi", "(?<=(?:粥|かゆ)[がは](?:少し|ちょっと)?)薄(?=[いくか])", "loãng"),
            new Rule("ja", "ne", "几帳面", "सबै काम मिलाएर गर्ने स्वभाव"), new Rule("ja", "ne", "涙もろ(?=[いくか])", "सजिलै आँसु आउने"),
            // trực: on duty. "is awake now", "stays three nights", "a registered nurse"
            new Rule("vi", "ja", "(?i)(?<=(?:đang|đi|phải) )trực(?= *(?:ạ|rồi|ở đây|hôm nay)?(?:[.!?]|$))", "当直"), new Rule("vi", "ja", "(?i)y tá trực", "当直の看護師"), new Rule("vi", "ja", "(?i)phòng trực", "当直室"),
            new Rule("vi", "ja", "(?i)trực (?:hai|2) đêm", "夜勤2回"), new Rule("vi", "ja", "(?i)trực (?:ba|3) đêm", "夜勤3回"), new Rule("vi", "ja", "(?i)trực (?:bốn|4) đêm", "夜勤4回"),
            // --- everyday talk
            // a cousin: Nepali says whose child it is; in everyday talk कजिन. Not 遠いとこ, いいとこ (a place)
            new Rule("ja", "ne", "(?<=^|[\\s、。「（のがはもにとや])(?:いとこ|従兄弟|従姉妹)(?=[がはにをのともでや、。！？?]|から|同士|って|たち|$)", "कजिन"),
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
            // दिउँसोको औषधि मैले खुवाएँ, a carer's report: I gave the medicine; read as 私が飲みました, "I took it"
            new Rule("ne", "ja", "(?<=" + PILLS + "(?:(?!" + FOOD + ")[^।?!,]){0,40}\\s)(?<!(?:दूध|पानी)\\s)खुवा" + REST, "飲ませる"),
            new Rule("ne", "ja", "(?<=" + PILLS + "(?:(?!" + FOOD + "|\\s(?:र|अनि|तथा|एवं|साथै)\\s|\\sन(?:दि|खा|खुवा|हु|लि|पिला)|बन्द|रोक)[^।?!,]){0,30}" + MEALTIME + WHO + TAKEN_WITH + WHO + "\\s)खुवा" + REST, "飲ませる"), new Rule("ne", "ja", NB + "पिला" + REST, "飲ませる"),
            new Rule("ne", "ja", "(?<=" + NB + "मलाई(?:\\sपनि)?\\s)सर(?:्यो|ेको|ेछ)" + REST, "うつる"),   // the cold, from somebody; read as "I moved house"
            // अर्को सेवाग्राहीको औषधि खुवाइयो, somebody else's medicine; read as the NEXT resident's
            new Rule("ne", "ja", NB + "अर्को(?=\\s+(?:सेवाग्राही|बिरामी|बासिन्दा|प्रयोगकर्ता|व्यक्ति|मान्छे)को\\s+(?:औषधि|औषधी|दबाई|दवाई|दवा|चक्की|इन्सुलिन))", "別の"),
            new Rule("ne", "ja", NB + "झोक्रा" + REST, "元気がない"), new Rule("ne", "ja", NB + "सघाऊ[ँं]" + REST, "手伝いましょうか"),
            // the false teeth of the person cared for; दाँत झिक्नुहोस् was read as 歯を抜いてください. A real tooth is a matter for the dentist
            new Rule("ne", "ja", NB + "(?<!नक्कली\\s)दाँत(?=\\s+(?:(?:अब|पहिला|बिस्तारै|यहाँ|यसमा|पानीमा)\\s+)?(?:(?:झिक्|निकाल्|फुकाल्|हाल्|लगाउ|राख्)नु(?:होस्?|स्|होला)|(?:झिक|निकाल|फुकाल|हाल|राख)ि(?:दिन्छु|दि[ऊउ][ँं]|दिनुहोस्)|(?:झिक|निकाल|फुकाल)ेर))", "入れ歯", "डाक्टर|डेन्ट|दन्त|कीरा|किरा|दुख|हल्लि|भाँचि|कुहि|अस्पताल"),
            // thickener against choking: पानी बाक्लो बनाउनु was read as making it strong (濃くする)
            new Rule("ne", "ja", NB + "पानी(?:लाई)?\\s+(?:अलि\\s+)?बाक्लो(?=\\s+(?:बना|पार|गर))", "水にとろみ"), new Rule("ne", "ja", NB + "चिया(?:लाई)?\\s+(?:अलि\\s+)?बाक्लो(?=\\s+(?:बना|पार|गर))", "お茶にとろみ"),
            new Rule("ne", "ja", NB + "जुस(?:लाई)?\\s+(?:अलि\\s+)?बाक्लो(?=\\s+(?:बना|पार|गर))", "ジュースにとろみ"), new Rule("ne", "ja", NB + "बाक्लो\\s+(?:बनाउने|पार्ने)\\s+(?:पाउडर|धुलो|औषधि)", "とろみ剤"),
            new Rule("ne", "ja", NB + "पेट\\s+(?:अलि\\s+|धेरै\\s+)?कडा(?=\\s+(?:छ|भ|हु|देखि|लाग))", "お腹が硬い"),
            // मलाई घर पठाइदिनुहोस्: let me go home; read as 家に私を派遣してください. Money and parcels are sent
            new Rule("ne", "ja", "(?<=घर\\s)पठाइदिनु(?:होस्?|स्|होला)", "帰してください", "पैसा|रुपैयाँ|रकम|तलब|सामान|चिठी|पार्सल|झोला|लुगा|खाना|औषधि|मोबाइल"),
            // एकछिन बुबालाई हेरिदिनुहोस्: keep an eye on him; read as 目を通してください
            new Rule("ne", "ja", "(?<=(?:बुबा|आमा|हजुरआमा|हजुरबुबा|बाजे|बज्यै|बच्चा|बिरामी|उहाँ|उनी|नानी|बाबु)लाई\\s)(?:(?:एकछिन|अलि|केहीबेर)\\s+)?हेरिदिनु(?:होस्?|स्|होला)", "見ていてください", "डाक्टर"),
            // heavy: of a person read as 気が利きます, of a bag as 底がでこぼこ
            new Rule("ne", "ja", NB + "(?:ग(?:ह्)?रु(?:ङ्|ँ|ं|ङ)गो|गह्रौ[ँं]?)" + REST, "重い"),
            new Rule("ne", "ja", NB + "चिसो\\s+भ(?:यो|एछ|इसक्यो)(?=\\s+(?:म\\s+)?तता)", "冷めました"),
            // whose brother: आज तपाईंको भाइ was read as お兄さん
            new Rule("ne", "ja", "(?<=(?:तपाई|तपाईं|हजुर|उहाँ|वहाँ|उन)को\\s)भाइ(?=" + CASE + ")", "弟さん"), new Rule("ne", "ja", "(?<=(?:मेरो|हाम्रो)\\s)भाइ(?=" + CASE + ")", "弟"),
            new Rule("ne", "ja", NB + "(?:तपाई[ंँ]?|हजुर|उहाँ|वहाँ|उन)को\\s+नातिनी(?=" + CASE + ")", "お孫さん"),
            new Rule("ne", "ja", "(?<!(?:तपाई|तपाईं|तपाईँ|हजुर|उहाँ|वहाँ|उन)को\\s|नाति[\\s-])" + NB + "नातिनी(?=" + CASE + ")", "孫娘"), new Rule("ne", "ja", "(?<=(?:श्रीमती|छोरी|बुहारी|बहिनी|दिदी|भाउजू|साथी)को\\s)बच्चा\\s+भ(?:यो|एको\\s+छ|एछ)", "赤ちゃんが生まれました"),
            new Rule("ne", "ja", NB + "खबर(?=\\s+छो(?:ड्|डे|डि|डी))", "伝言"),
            // मलाई समातेर हिँड्नुहोस्: hold on to me; read as 私を抱っこして歩いてください
            new Rule("ne", "ja", NB + "मलाई\\s+समातेर" + REST, "私につかまって"), new Rule("ne", "ja", NB + "मलाई\\s+समात्नु(?:होस्?|स्|होला)", "私につかまってください", "खेल|भने"),
            // lifting together: at three
            new Rule("ne", "ja", NB + "(?:तीन|तिन|3)\\s+भनेपछि(?=\\s+(?:उठा|उचाल|सार|ठेल|तान|बोक))", "3と言ったら"), new Rule("ne", "ja", "(?<=(?:तीन|तिन|3)\\sभनेपछि\\s)(?:उठाउ|उचाल्)नु(?:होस्?|स्|होला)", "持ち上げてください"),
            new Rule("ne", "ja", NB + "पट्टी(?=\\s+(?:फेर|बाँध|लगा|खोल|हटा|बदल|खुस्कि|खस|भिज|चुँडि|निस्कि|निकाल))", "包帯"),
            new Rule("ne", "ja", "(?<=" + NB + "(?:लुगा|कपडा)[^।]{0,20}\\s)फेरि(?:दि|दे)" + REST, "取り替える"),   // read as फेरि (again) or "give back"
            new Rule("ne", "ja", NB + "कोल्टे\\s+फेर्[^\\s।,?!]*", "寝返り"), new Rule("ne", "ja", NB + "कोल्टे\\s+फेरा[^\\s।,?!]*", "体の向きを変える"),
            new Rule("ne", "ja", NB + "सन्चो\\s+(?:छैन|हुँदैन|भएन|लागेन)", "具合が悪い"), new Rule("ne", "ja", NB + "सन्चो\\s+(?:भयो|हुँदै|भएको|भए|हुन्छ)", "具合が良くなる"), new Rule("ne", "ja", NB + "झर्को", "イライラ"),
            new Rule("ne", "ja", NB + "पिसाब\\s+(?:आएको\\s+छैन|आएन|आउँदैन|आइरहेको\\s+छैन)", "おしっこが出ない"),
            new Rule("ne", "ja", NB + "पिसाब\\s+रोकि" + REST, "おしっこが出ない"),
            // काम्नु: to shiver (read as to be tired, to work); काम छ: there is work
            new Rule("ne", "ja", NB + "(?:काम्(?:छ|छन्|छु|दै|दैछ|यो|न)|काँप्(?:छ|दै|यो)|काम(?:ेको|िरहेको|ेर|िरहनु))(?![\\u0900-\\u0963])", "震える"),
            new Rule("ne", "ja", NB + "(?:खाना|खान|केही\\s+खान)\\s+(?:रुच्दैन|रुचेन|रुचेको\\s+छैन|मन\\s+रुच्दैन)", "食欲がない", "(?:यो|त्यो|यस्तो|त्यस्तो)\\s+खाना"),
            new Rule("ne", "ja", "(?<=(?:हात|खुट्टा|शरीर|जिउ|जीउ|घाँटी|बच्चा|नानी|बिरामी|उहाँ)\\s)लुलो", "ぐったり"),
            new Rule("ne", "ja", NB + "बिहे(?=\\s+(?:छ|छैन|हुँदै|हो)(?![\\u0900-\\u0963])|को\\s+(?:दिन|लागि|निम्तो|भोज))", "結婚式"), new Rule("ne", "ja", NB + "सुत्केरी\\s+(?:भएको|भइन्|भएकी)", "出産した"), new Rule("ne", "ja", NB + "सुत्केरी(?!\\s+(?:भएको|भइन्|भएकी))", "産後"),
            // ढल्नु: to collapse (read as to fail); घाम ढल्नु: the sun goes down
            new Rule("ne", "ja", NB + "ढल(?:्नुभ|्यो|ेँ|ें|ेको|्छ|्ने)" + REST, "倒れる", "घाम|सूर्य|जोवन|उमेर|रूख|रुख|पर्खाल"),
            new Rule("ne", "ja", "(?<=^|[।?!]\\s)अघि(?!\\s+(?:बढ|सर|सार|जा|ला|आ))(?=\\s)", "さっき"), new Rule("ne", "ja", NB + "बेलैमा", "早めに"), new Rule("ne", "ja", NB + "कति\\s*बेला(?=\\s+(?:पिसाब|दिसा))", "何時ごろ"),
            // short sentences of the care room (measured 2026-12-23, 78 sentences)
            new Rule("ne", "ja", "(?<=" + NB + "(?:ओठ|कुर्कुच्चा|पैताला|हत्केला|छाला)\\s)फुट(?:्यो|ेको|्छ|्न)" + REST, "ひび割れる"), new Rule("ne", "ja", NB + "अक्कि" + REST, "こわばる"), new Rule("ne", "ja", NB + "पेट\\s+कस्सि" + REST, "お腹が張る"),
            new Rule("ne", "ja", NB + "पाद(?=\\s+(?:आ|छोड|निस्क))", "おなら"), new Rule("ne", "ja", "(?<=" + NB + "दिसा\\s(?:अलि\\s|धेरै\\s|निकै\\s)?)पातलो", "ゆるい"), new Rule("ne", "ja", NB + "लोला(?:उ|य|ए|इ)" + REST, "うとうとする"),
            new Rule("ne", "ja", NB + "करा(?:उनु|एर|यो|ए|इर|उँ|उन)" + REST, "大声を出す", "पेट|कुकुर|बिरालो|चरा|कान|गाई|भाले|मोबाइल|फोन"), new Rule("ne", "ja", NB + "डुल्न", "散歩"), new Rule("ne", "ja", NB + "डुलि(?:र|ह)" + REST, "歩き回る"),
            new Rule("ne", "ja", "(?<=" + SPAT_OUT + "[^।,?!]{0,14}\\s)थुक(?:्यो|्छ|्नुभ|्नुहुन्छ|ेर|ेको|िदि)" + REST, "吐き出す"),
            new Rule("ne", "ja", NB + "थुक(?:्यो|्छ|्नुभ|्नुहुन्छ|ेको)" + REST, "つばを吐く", SPAT_OUT), new Rule("ne", "ja", NB + "नथुक्नु(?:होस्|होला|स्)", "つばを吐かないでください"), new Rule("ne", "ja", NB + "चपाउनु(?:होस्|स्)", "噛んでください"), new Rule("ne", "ja", NB + "चपा(?!उनु(?:होस्|स्))(?:उ|ए|इ|य)" + REST, "噛む"),
            new Rule("ne", "ja", NB + "न(?:कोतर्|कन्याउ)नु(?:होस्|होला|स्)", "引っかかないでください"), new Rule("ne", "ja", NB + "(?:कोतर|कन्या(?:उ|ए|इ|य))" + REST, "引っかく", "कन्यादान"), new Rule("ne", "ja", NB + "पर्दा\\s+लगाउनु(?:होस्|स्)", "カーテンを閉めてください"), new Rule("ne", "ja", NB + "खन्याउनु(?:होस्|स्)", "注いでください"),
            // called out in an emergency (measured 2026-12-23, 138 short calls): 意識が戻りました was read as "has fainted", 頭を守って as "put on a mask"
            new Rule("ja", "ne", "意識が(?:戻|もど)(?:りました|った|って)", "होस आयो"), new Rule("ja", "ne", "(?:誰|だれ)か(?=来て|きて|助けて|手伝って|呼んで|いませんか|いますか)", "कोही"),
            new Rule("ja", "ne", "(?<=(?:ここ|傷|傷口|血管|ガーゼ|患部|針の跡|針のあと)を(?:強く|しっかり|しばらく)?)(?:押|お)さえて(?!もら)(?:いて)?(?:ください|下さい)?", "थिचिराख्नुहोस्"),
            new Rule("ja", "ne", "(?<=(?:頭|首|体|身)を)守って(?:ください|下さい)?", "जोगाउनुहोस्"), new Rule("ja", "ne", "(?:のど|喉|ノド)に(?:詰|つ)ま(?:りました|った|って|らせ(?!ない))", "घाँटीमा अड्कियो"),
            new Rule("ja", "ne", "避難(?=して|しま|した|する|を(?:して|しま|お願い))", "सुरक्षित ठाउँमा जाने"),
            // 脇に挟んでください was read as "put it over your shoulder"
            new Rule("ja", "ne", "(?<!\\p{IsHan})(?:脇|わき|ワキ)(?=に(?:[^。、]{1,8}を)?(?:挟|はさ|入れ|当て)|が(?:痛|かゆ|痒|蒸れ)|を(?:上|あ|開|拭|ふ|洗|しめ|締め|閉じ|見せ))", "काखी"),
            new Rule("ja", "ne", "(?<=(?:脇|わき|ワキ|脇の下|わきの下|膝|ひざ|足|脚|腕)(?:の間|のあいだ)?に(?:[^。、]{1,8}を)?)(?:挟|はさ)んで(?:ください|下さい)", "च्याप्नुहोस्"),
            new Rule("ja", "vi", "(?:(?<=外に|外へ)|(?<![にへ]))逃げて(?:ください|下さい)?(?=[。！!、]|$)", "chạy thoát ra ngoài"), new Rule("ja", "vi", "火を消して", "dập lửa"), new Rule("ja", "vi", "胸が(?:苦|くる)し(?:い|く)", "tức ngực"),
            new Rule("ne", "ja", NB + "करेन्ट(?:ले)?\\s+(?:लाग्यो|लागे|लागि|समात्यो|समाते)" + REST, "感電した", "स्ट्याटिक|स्टाटिक|स्थिर"), new Rule("ne", "ja", NB + "करेन्ट(?:ले)?\\s+(?:लाग्(?!यो)|समात्(?!यो))" + REST, "感電する", "स्ट्याटिक|स्टाटिक|स्थिर"),
            // पिरो नदिनुहोस्: spicy food; पिरो छ stays (it is spicy)
            new Rule("ne", "ja", NB + "पिरो(?=\\s+(?:न)?(?:दिनु|दिन|खानु|खान(?!ा)|खुवा|पकाउ|राख्नु)" + REST + ")", "辛いもの"), new Rule("ne", "ja", NB + "होस\\s+(?:हरा(?!उ)|गुम(?!ाउ))" + REST, "意識がない"), new Rule("ne", "ja", NB + "होस\\s+(?:हराउ|गुमाउ)" + REST, "意識を失う"),
            // बाथ: also English "bath"; सुई: also a sewing needle and the hand of a clock
            new Rule("ne", "ja", NB + "बाथ(?=\\s+(?:हुन|भएको|भयो|लागेको|छ|रोग|बढे|बढ्)|को\\s+(?:रोग|बिरामी|औषधि|औषधी|दुखाइ)|ले)", "リウマチ"),
            new Rule("ne", "ja", NB + "सुई(?=\\s+(?:लगा|लाग|दि|छ|हान|ठोक|घोच|बाँकी|सकि|कहिले))", "注射", "घडी|धागो|लुगा|सिउ|सिला"), new Rule("ne", "ja", NB + "रगत\\s+चढा" + REST, "輸血"),
            new Rule("ne", "ja", "(?<=^|[।?!]\\s)पट्टी(?=\\s+(?:कहाँ|ल्या|चाहि|सकि|दिनु))", "包帯"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:[Tt]huốc|để|giúp|làm|cách|nhằm) )(?:[Bb]ị )?[Hh]ạ đường huyết(?!\\p{L})", "低血糖"), new Rule("vi", "ja", "(?<!\\p{L})(?<![Mm]áy )[Hh]út (?:đờm|đàm)(?!\\p{L})", "痰の吸引"), new Rule("vi", "ja", "(?<!\\p{L})[Mm]áy hút (?:đờm|đàm)(?!\\p{L})", "吸引器"),
            // ठेल्नु is read as "lend", "knock over"; गुडाउनु (to wheel) only with a wheelchair, a bed or a cart
            new Rule("ne", "ja", NB + "न(?:ठेल्|धकेल्)नु(?:होस्|होला|स्)", "押さないでください"), new Rule("ne", "ja", NB + "(?:ठेल(?!ा|मठेल)|धकेल)" + REST, "押す"),
            new Rule("ne", "ja", "(?<=(?:चेयर|चियर|बेड|खाट|गाडा|ट्रली)[^।,?!]{0,12}\\s)गुड(?:ाउ|ाइ|ाए)" + REST, "押す"),
            new Rule("ne", "ja", NB + "खुस्कि" + REST, "外れる", "चप्पल|जुत्ता|मोजा|स्लिपर"), new Rule("ne", "ja", NB + "फुकेर(?=\\s+(?:खा|पिउ|पिइ|दिनु))", "吹いて冷まして"), new Rule("ne", "ja", NB + "हाजिर\\s+गर" + REST, "打刻する"), new Rule("ne", "ja", NB + "मन\\s+दुख(?!ी)" + REST, "気持ちが傷つく"),
            new Rule("ne", "ja", NB + "घाँटी(?=\\s+(?:दुख|सुक|खस्ख|खसख|पोल|चिला|बस)|\\s+(?:निकै|धेरै|अलि|साह्रै)\\s+(?:दुख|सुक))", "のど"),
            new Rule("ne", "ja", NB + "घाँटीमा(?=[^।]{0,24}(?:अड्क|काँडा))", "のどに"),
            new Rule("ne", "ja", NB + "टाउको\\s+निहुराउनु(?:होस्|होला|स्)", "頭を下げてください"),
            new Rule("ne", "ja", NB + "कुर्नु(?=प|\\s+पर)", "待つ"),
            new Rule("ne", "ja", NB + "(?:धन्दा\\s+नमान्नु|(?:पीर|पिर)\\s+न(?:लि|गर्)नु)(?:होस्|होला|स्)", "心配しないでください"), new Rule("ne", "ja", NB + "(?:पीर|पिर)\\s+(?:पर्|परे|लाग्|लागे)" + REST, "心配になる"),
            // भरे: later today (read as to charge); पानी भरे: filled
            new Rule("ne", "ja", NB + "भरे(?=\\s+(?:फेरि|बेलुका|बेलुकी|साँझ|राति|आउ|जा|भेट|कुरा|फोन|खा))", "今晩", "(?:पानी|हावा|तेल|फारम|फाराम)\\s+भरे"),
            // everyday verbs of the body and the house (measured 2026-12-23, 210 sentences): read as another word when the training text has them never or once
            new Rule("ne", "ja", NB + "अघा(?:उनुभ|एँ|एको|यो|ए|उँछ|इसक)" + REST, "お腹がいっぱいになる"), new Rule("ne", "ja", NB + "उँघ" + REST, "うとうとする"),
            new Rule("ne", "ja", NB + "ग(?:न्हा|ना)(?:उ|य|ए|इ)" + REST, "臭い"), new Rule("ne", "ja", NB + "गुहार(?=\\s*[!！।,]|\\s*$|\\s+गुहार)", "助けて"),
            new Rule("ne", "ja", "(?<=" + NB + "घाउ\\s)चर्कि" + REST, "ズキズキ痛む"), new Rule("ne", "ja", NB + "चस्(?:कि|क्)" + REST, "ズキッと痛む"),
            new Rule("ne", "ja", NB + "चोपेर", "浸して"), new Rule("ne", "ja", NB + "चोप्नु(?:होस्|स्)", "浸してください"),
            new Rule("ne", "ja", NB + "जचाउनु(?:होस्|स्)", "診てもらってください"), new Rule("ne", "ja", NB + "जचा(?!उनु(?:होस्|स्))(?:उ|ए|य|इ)" + REST, "診てもらう"),
            // लाटो alone: a person who cannot speak
            new Rule("ne", "ja", "(?<=" + NB + "(?:हात|खुट्टा|औँला|औंला|जिब्रो|गाला|ओठ|भाग|छाला)\\s(?:पनि\\s|अलि\\s|अझै\\s)?)लाटो\\s+(?:भ|हु)" + REST, "しびれる"),
            new Rule("ne", "ja", NB + "टक्टक्याउनु(?:होस्|स्)", "はたいてください"), new Rule("ne", "ja", NB + "टाँका\\s+(?:काट|निकाल|झिक)" + REST, "抜糸"),
            new Rule("ne", "ja", NB + "([0-9]+)\\s*(?:वटा\\s+)?टाँका", "$1針"), new Rule("ne", "ja", NB + "टाँका\\s+(?:लाग|लगा|हाल)" + REST, "縫った", "[0-9]\\s*(?:वटा\\s+)?टाँका"),
            new Rule("ne", "ja", NB + "नाक\\s+थुनि" + REST, "鼻が詰まる"),
            // बगल: also "beside"
            new Rule("ne", "ja", NB + "बगल(?=(?:मा|को|मुनि)?[^।]{0,30}(?:थर्मामिटर|थर्मोमिटर|ज्वरो|पसिना|दुख|धुनु|धोइ|रौँ|साबुन))", "わきの下"),
            new Rule("ne", "ja", NB + "बरबराउ" + REST, "うわごとを言う"), new Rule("ne", "ja", NB + "म[ुू]र्छा(?:\\s+(?:पर|भ|हु)" + REST + ")?", "気を失う"),
            // सारो: hard, stuck; elsewhere "very", "a lot"
            new Rule("ne", "ja", "(?<=" + NB + "(?:ढक्कन|बिर्को|ढोका|झ्याल|दिसा|पेट|बोतल|धारा|टाँक|चेन|जुत्ता|ओछ्यान|सिरानी|मासु|रोटी)\\s(?:धेरै\\s|अलि\\s|निकै\\s)?)सारो(?=\\s+(?:छ|भ|हु))", "固い"),
            new Rule("ne", "ja", NB + "सुर्ता\\s+न(?:लि|गर्)नु(?:होस्|होला|स्)", "心配しないでください"), new Rule("ne", "ja", NB + "सुस्तरी(?=\\s+(?:बोल|कुरा))", "小さな声で"),
            new Rule("ne", "ja", NB + "पिसाब\\s+(?:गर्दा\\s+)?पोल(?:्छ|्यो|्दै|्ने|ेको|्न)" + REST, "おしっこをすると痛い"),
            new Rule("ne", "ja", NB + "पिसाब\\s+ला(?:ग्यो|गेको|ग्छ|गे)" + REST, "おしっこがしたい"),
            new Rule("ne", "ja", "(?<=(?:देखि|पटक|दिन|धेरै)[^।]{0,12}\\s)दिसा\\s+लाग" + REST, "下痢をする"), new Rule("ne", "ja", "(?<!(?:देखि|पटक|दिन|धेरै)[^।]{0,12}\\s)" + NB + "दिसा\\s+(?:लाग्यो|लाग" + REST + "(?=।?[^।]{0,16}(?:शौचालय|ट्वाइलेट|ट्वाईलेट|चर्पी|कमोड)))", "便意がある"),
            new Rule("ne", "ja", NB + "ताला(?=\\s+(?:लगा|लाग|खोल|खुल|नखुल|बिग्रि|फुट|फोर|भाँचि|जाँच|हरा))", "鍵"),
            new Rule("ne", "ja", "(?<!पोषण\\s|औषधि\\s|औषधी\\s)" + NB + "झोल(?=\\s+(?:मात्र\\s+)?(?:खुवा|खान|खाने|खाइ|पिउ|पिइ|दिनु|दिन|बनाउ|तताउ))", "スープ"),
            new Rule("ne", "ja", NB + "ताछ्नु(?:होस्|स्)", "皮をむいてください", "काठ|पेन्सिल|सिसाकलम"), new Rule("ne", "ja", NB + "ताछ(?:ेर|ेको|्न(?!ु)|िदि|्दै)" + REST, "皮をむく", "काठ|पेन्सिल|सिसाकलम"),
            // दम: also "strength, nerve"
            new Rule("ne", "ja", "(?<=लाई\\s)दम(?=\\s+(?:छ|भएको|लागेको))|" + NB + "दम(?=को\\s+(?:रोग|बिरामी|औषधि|औषधी|समस्या)|\\s+रोग)", "喘息"), new Rule("ne", "ja", NB + "(?:सास|दम)\\s+फुल" + REST, "息が切れる"),
            // हाई आउनु: to yawn; हाई स्कूल, हाई प्रेसर: high
            new Rule("ne", "ja", NB + "हाई(?=\\s+(?:आउ|आयो|आइ|आएको|काढ))", "あくび"), new Rule("ne", "ja", NB + "थाङ्ना(?=\\s+(?:फेर|बदल))", "おむつ"),
            new Rule("ne", "ja", "(?<=(?:हात|खुट्टा|गोडा|हड्डी|भाँचि)[^।]{0,24}\\s)प्लास्टर(?=\\s+(?:गर|काट|खोल|निकाल|कहिले|राख|हाल))", "ギプス"), new Rule("ne", "ja", NB + "घिस्र(?:ँदै|ंदै|ेर|िएर|नु|न)" + REST, "這う"),
            new Rule("ne", "ja", NB + "हडबड(?:ी)?\\s+नगर्नु(?:होस्|होला|स्)", "慌てないでください"), new Rule("ne", "ja", NB + "हडबड(?:ी)?(?!\\s+नगर्नु)" + REST, "慌てる"),
            new Rule("ne", "ja", NB + "केलाउनु(?:होस्|स्)", "より分けてください"), new Rule("ne", "ja", NB + "काँटा(?=(?:ले|चम्चा)?[^।]{0,20}(?:खान|खाने|खानु|चम्चा))", "フォーク", "माछा|घडी|घाँटी"),
            new Rule("ne", "ja", NB + "मज्जाले(?=\\s+(?:समात|पक्ड|थिच|बाँध|धुनु|माझ|पुछ))", "しっかり"),
            new Rule("ne", "ja", NB + "नदुख्ने\\s*गरी", "痛くないように"), new Rule("ne", "ja", NB + "अनिदो(?:\\s+ब(?:स|सि|से)" + REST + ")", "眠らずに過ごす"), new Rule("ne", "ja", NB + "अनिदो(?!\\s+बस)", "寝不足"),
            new Rule("ne", "ja", NB + "तिरमिरा" + REST, "目がくらむ"), new Rule("ne", "ja", NB + "कान\\s+(?:बज्|बजे|बजि|गुन्गुना)" + REST, "耳鳴りがする"),
            // धारा: also an article of a law
            new Rule("ne", "ja", NB + "धारा(?=\\s+(?:बन्द|खोल|चुहि|बिग्र|खुल्लै)|मा\\s+हात)", "蛇口"), new Rule("ne", "ja", NB + "धारा(?=को\\s+पानी|मा\\s+पानी)", "水道"),
            new Rule("ne", "ja", "(?<=" + NB + "(?:पानी|चिया|दूध|दुध|तेल|झोल|जुस)\\s)छान्नु(?:होस्|स्)", "こしてください"),
            new Rule("ne", "ja", NB + "जीउ\\s+(?:गलेर|गलेको|गल्यो|गल्छ)", "体がだるい"),
            new Rule("ne", "ja", NB + "जीउ\\s+उठा" + REST, "体を起こす"), new Rule("ne", "ja", NB + "स्वर\\s+बस" + REST, "声がかれる"),
            new Rule("ne", "ja", NB + "मर्क(?:ि|े|्)" + REST, "捻挫"),
            new Rule("ne", "ja", "(?<=(?:यहाँ|कागज|कागजमा|कागजात|कागजातमा|फाराम|फाराममा|फर्ममा|दस्ताबेजमा|दस्तावेजमा|सम्झौतामा|रसिदमा|चेकमा|तल|नामको)\\s)सही\\s+गर[^\\s।,?!]*", "サイン"),
            new Rule("ja", "vi", "(?:のど|喉|ノド)に(?:詰|つ)ま(?:りました|って|った|りそう)", "mắc ở cổ họng"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Hh]óc xương cá(?!\\p{L})", "魚の骨がのどに刺さった"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Hh]óc xương(?!\\p{L}| cá(?!\\p{L}))", "骨がのどに刺さった"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ị hóc(?!\\p{L}| xương)", "のどに詰まった"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Nn]ấc cụt|(?:[Bb]ị|cơn|hết) nấc(?! cụt))(?!\\p{L})", "しゃっくり", "khóc"),   // khóc nấc: to sob
            new Rule("vi", "ja", "(?<!\\p{L})(?<![Hh]út )[Đđ]ờm(?!\\p{L})|(?<=(?:khạc|ra|nhiều|có) )đàm(?!\\p{L}| (?:phán|thoại|đạo))", "痰"),
            new Rule("vi", "ja", "(?<!\\p{L})[Nn]gồi dậy(?!\\p{L})", "起き上がる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ỡ sốt(?!\\p{L})", "熱が下がる"), new Rule("vi", "ja", "(?<=(?:[Ăă]n|[Uu]ống|[Hh]úp)[^.,?!]{0,24} )cho nóng(?!\\p{L})", "温かいうちに"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?khê(?= (?:rồi|mất|hết)|\\s*[.,?!]|\\s*$)", "焦げた"), new Rule("vi", "ja", "(?<!\\p{L})[Ll]âu lâu(?= (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|mới|lại|một))", "たまに"),
            new Rule("vi", "ja", "(?<!\\p{L})[Xx]ích lại(?: gần)?(?: đây)?(?!\\p{L})", "こちらに寄る"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gả lưng ra (?:đằng |phía )?sau(?!\\p{L})", "後ろにもたれる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:[Uu]ống|[Đđ]ổ|[Rr]ót|[Hh]úp|[Tt]át) )[Hh]ết nước(?= (?:rồi|mất)|\\s*[.,?!]|\\s*$)", "水がなくなる"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]ỉnh lại(?!\\p{L})", "意識が戻る"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ắt mạch(?!\\p{L})", "脈を取る"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gủ (?:gật|gà ngủ gật|gà gật)(?!\\p{L})", "うとうとする"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Tt]rẹo|[Vv]ẹo|[Ss]ái) cổ(?!\\p{L}| (?:tay|chân))", "首を寝違える"), new Rule("vi", "ja", "(?<=(?:[Vv]ai|[Gg]áy|[Cc]ổ)(?: tôi| em| cháu| bác| bà| ông)? (?:bị |hơi )?)mỏi(?!\\p{L})|(?<!\\p{L})[Mm]ỏi(?= (?:vai|cổ|gáy)(?!\\p{L}))", "こる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê lại gối(?!\\p{L})", "枕を直す"), new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê cao gối(?!\\p{L})", "枕を高くする"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]uông tay(?!\\p{L}| vịn)", "手を離す"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]hổ ra(?!\\p{L})", "吐き出す"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]âm lại(?!\\p{L})", "温め直す"), new Rule("vi", "ja", "(?<!\\p{L})[Hh]âm(?: nóng(?!\\p{L})|(?= (?:sữa|canh|cơm|cháo|súp|nước|trà|thức ăn|đồ ăn|hộp|bát|tô|nồi|cho)(?!\\p{L})))", "温める"),
            new Rule("vi", "ja", "(?<=(?:[Hh]âm|[Hh]âm lại|[Hh]âm nóng|[Ăă]n|[Hh]úp|[Nn]ấu|[Uu]ống|[Bb]át|[Cc]hén|[Tt]ô|[Nn]ồi|[Mm]úc|[Tt]hìa|[Mm]uỗng|[Mm]ang|[Tt]hêm|[Cc]han|với|và|lẫn) )canh(?!\\p{L}| (?:miso|gác|giữ|chừng|phòng))", "スープ"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]anh(?= (?:mặn|nhạt|nguội|nóng|chua|này|còn|hết))", "スープ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp vai(?!\\p{L})", "肩をもむ"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp chân(?!\\p{L})", "足をもむ"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp tay(?!\\p{L})", "手をもむ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]óp lưng(?!\\p{L})", "背中をもむ"),
            new Rule("vi", "ja", "(?<!\\p{L}|gối |túi |miếng |khăn )[Cc]hườm (?:đá|lạnh)(?!\\p{L})", "冷やす"), new Rule("vi", "ja", "(?<!\\p{L}|gối |túi |miếng |khăn )[Cc]hườm (?:nóng|ấm)(?!\\p{L})", "温める"),
            // đỡ chưa, đỡ hơn: better (read as to hold up); đỡ bà ngồi dậy: to hold up
            new Rule("vi", "ja", "(?<!\\p{L}|nâng |giúp |che |chống |phụ )(?!(?<=thấy )đỡ hơn chưa)[Đđ]ỡ(?: hơn)?(?= (?:chưa|hơn|rồi|nhiều|chút|phần nào|một chút|một phần)(?!\\p{L}))(?: hơn)?", "良くなる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Nn]ặng tai|[Ll]ãng tai|[Nn]ghễnh ngãng)(?!\\p{L})", "耳が遠い"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Bb]í tiểu(?!\\p{L})", "尿が出ない"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Ll]ên máu|(?:[Bb]ị |[Ll]ên )?[Tt]ăng xông)(?!\\p{L})", "血圧が上がる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Tt]ụt huyết áp(?!\\p{L})", "血圧が下がる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị lẫn|[Ll]ú lẫn)(?= (?:rồi|nhiều|hẳn)|\\s*[.,?!]|\\s*$)", "認知症がある"), new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ãng trí(?!\\p{L})", "忘れっぽい"),
            new Rule("vi", "ja", "(?<!\\p{L}|sẽ )[Gg]iúp (?:tôi|em|cháu|mình|anh|chị|con|bác) một tay(?!\\p{L})", "手伝ってください"), new Rule("vi", "ja", "(?<=sẽ )giúp (?:anh|chị|bác|ông|bà|cô|chú|bạn|mẹ|bố|ba|má) một tay(?!\\p{L})", "手伝います"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Tt]rúng gió(?!\\p{L})", "急に具合が悪くなる"),
            // the same from the Vietnamese side (measured 2026-12-23, 135 sentences): "I feel faint" came back as "I want to die", "enema" as "to undress"
            new Rule("vi", "ja", "(?<!\\p{L})(?:(?:như )?[Mm]uốn|[Ss]ắp|[Ss]uýt) (?:xỉu|ngất)(?: xỉu| đi)?(?!\\p{L})", "気を失いそう"), new Rule("vi", "ja", "(?<!\\p{L}|muốn |sắp |suýt |ngất )(?:[Bb]ị )?[Xx]ỉu(?!\\p{L})", "気を失う"),
            // bữa: a day in the south, a meal elsewhere
            new Rule("vi", "ja", "(?<!\\p{L}|sau |trước |từ )(?:[Bb]ữa (?:trước|kia|nọ)|[Hh]ôm bữa)(?!\\p{L})", "この前"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ướng(?: bỉnh)?(?!\\p{L})", "頑固"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]ắp đùi(?!\\p{L})", "太もも"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]ủn rủn(?!\\p{L})", "力が入らない"),
            new Rule("vi", "ja", "(?<!\\p{L})[Cc]o chân(?: lên| lại| vào)?(?!\\p{L})", "足を曲げる"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]o tay(?: lên| lại| vào)?(?!\\p{L})", "ひじを曲げる"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]o (?:đầu )?gối(?: lên| lại| vào)?(?!\\p{L})", "膝を曲げる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Cc]ài (?:nút|cúc|khuy)(?: áo| quần)?(?!\\p{L})", "ボタンを留める"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]ắt chỉ(?!\\p{L}| (?:thừa|may|khâu áo))", "抜糸", "may vá|máy may"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Ll]ấy |[Đđ]ưa |[Mm]ua |[Mm]ượn |[Cc]ái |[Cc]ây )[Cc]ặp (?:nhiệt độ|sốt)(?= (?:cho|đi|giúp|hộ|xem|lại)(?!\\p{L}))|(?<=(?:để|tôi|em|cháu|đi|phải|hãy|nhớ|đã|vừa|chưa|mới) )cặp (?:nhiệt độ|sốt)(?!\\p{L})", "体温を測る"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Cc]ái |[Cc]ây )?[Cc]ặp sốt(?= (?:để|đâu|ở|hỏng|bị|hết|này|của|mới)(?!\\p{L}))|(?<=(?:[Ll]ấy|[Cc]ái|[Cc]ây|[Mm]ua|[Đđ]ưa|cần|[Mm]ượn) )cặp sốt(?!\\p{L})", "体温計"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Hh]oa|[Nn]ảy đom đóm) mắt(?!\\p{L})", "目がくらむ"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Mm]ê|[Nn]ói) sảng(?!\\p{L})", "うわごとを言う"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]ói (?:mê|mớ)(?!\\p{L}| sảng)", "寝言を言う"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Nn]ổi (?:mẩn|ban) đỏ(?!\\p{L})", "赤い発疹が出る"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Nn]ổi (?:mẩn|ban)(?!\\p{L}| đỏ)", "発疹が出る"), new Rule("vi", "ja", "(?<!\\p{L}|nổi )[Mm]ẩn đỏ(?!\\p{L})", "赤い発疹"),
            // người tôi mệt: my body, not "my person / my family"
            new Rule("vi", "ja", "(?<!\\p{L})[Nn]gười(?= (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|mình|bé)(?: thấy| hơi| cứ| rất| lại| đang| bị| vẫn)? (?:mệt|uể|nóng|lạnh|đau|ngứa|run|rét|khó chịu|ớn|nặng nề|nhức|sốt|yếu|mỏi|ê ẩm|toát|hâm|rã rời|bủn rủn|ướt|sưng|gầy)(?!\\p{L}))", "体"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Rr]ét|[Ll]ạnh) run(?!\\p{L})", "寒くて震える"), new Rule("vi", "ja", "(?<!\\p{L})[Rr]ặn(?!\\p{L})", "いきむ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ss]iêng(?: năng)?(?!\\p{L})", "働き者"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Ss]ổ|[Cc]hảy(?: nước)?) mũi(?!\\p{L})", "鼻水が出る"),
            new Rule("vi", "ja", "(?<!\\p{L}|lạnh |vắng |nguội )[Tt]anh(?: tưởi)?(?!\\p{L})", "生臭い"), new Rule("vi", "ja", "(?<!\\p{L}|buồn |thiu )(?:[Bb]ị |ôi )?thiu(?!\\p{L}| thiu)", "傷んだ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt]huốc (?:xổ|nhuận tràng|tẩy ruột)(?!\\p{L})", "下剤"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Tt]iểu|[Đđ]ái) (?:buốt|rát)(?!\\p{L})", "おしっこをすると痛い"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Tt]iểu són|[Ss]ón tiểu|[Ss]ón đái)(?!\\p{L})", "尿漏れ"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Tt]iểu|[Đđ]ái) rắt(?!\\p{L})", "頻尿"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Tt]ức ngực(?!\\p{L})", "胸が苦しい"),
            new Rule("vi", "ja", "(?<=(?:[Mm]ột|[Hh]ai|[Bb]a|[Bb]ốn|[Nn]ăm|[Mm]ấy|[Nn]ửa|[Cc]ả|[Nn]guyên|[0-9]) )vỉ(?!\\p{L}| nướng)|(?<!\\p{L})[Vv]ỉ(?= thuốc)", "シート"),
            // xót: smarts; elsewhere to pity
            new Rule("vi", "ja", "(?<=(?:hơi|bị|thấy|hay|rất|sẽ|có) )xót(?!\\p{L}| (?:xa|thương|lòng|ruột|của|tiền))", "しみる"), new Rule("vi", "ja", "(?<!\\p{L}|[Tt]huốc )[Nn]hỏ thuốc(?!\\p{L}| (?:mắt|mũi|tai|hơn|nhất))", "薬をさす"),
            // đi cầu: to pass a stool; cầu: a bridge, cầu nguyện: to pray
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:[Bb]uồn|[Mm]ắc) )[Đđ]i cầu(?!\\p{L}| (?:nguyện|siêu|an|kinh|vượt|thang|xin|may|duyên|tài|lộc|cứu))", "便が出る"), new Rule("vi", "ja", "(?<!\\p{L})[Đđ]i (?:đái|tè)(?!\\p{L})", "おしっこをする"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ứứ]ng (?:trước )?(?:tiền )?lương(?!\\p{L})", "給料を前借りする"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Bb]ó bột(?!\\p{L})", "ギプス"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]ăng ca(?!\\p{L})", "残業"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt]hụt (?:tháo|hậu môn|phân|rửa)(?!\\p{L})", "浣腸"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]rằn trọc(?!\\p{L}| về)", "寝つけない"),
            new Rule("vi", "ja", "(?<!\\p{L})[Vv]ắt(?= (?:cái |chiếc )?(?:khăn|giẻ|quần áo|áo|đồ|nước cam|cam|chanh|kiệt|ráo|khô)(?!\\p{L}))", "しぼる", "[Vv]ắt[^.,?!]{0,14} (?:lên|qua|ngang)"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Cc]hướng bụng(?!\\p{L})|(?<!\\p{L})[Bb]ụng (?:bị )?chướng(?!\\p{L})", "お腹が張る"), new Rule("vi", "ja", "(?<=[Bb]ụng [^.,?!]{1,14} )chướng(?!\\p{L})", "張り"),
            // spoken words for the time of day and the last days; ho: to cough (read as to laugh, to nurse)
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Hh]ổm (?:rày|nay|giờ)|[Hh]ôm rày|[Bb]ữa (?:giờ|rày)|[Mm]ấy bữa (?:nay|rày))(?!\\p{L})", "ここ数日"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]ãy giờ(?!\\p{L})", "さっきからずっと"),
            new Rule("vi", "ja", "(?<!\\p{L}|đêm )[Kk]huya(?= rồi(?!\\p{L}))", "夜遅い"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Tt]ảng|[Rr]ạng|[Mm]ờ|[Tt]ờ mờ|[Gg]ần) sáng(?!\\p{L})", "明け方"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Cc]hập (?:choạng )?tối|[Cc]hạng vạng|[Nn]há nhem(?: tối)?|[Xx]ế chiều)(?!\\p{L})", "夕方"), new Rule("vi", "ja", "(?<!\\p{L})[Hh]ồi hôm(?!\\p{L}| (?:qua|kia))", "昨夜"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Mm]ột |[Cc]hốc |cắt )[Ll]át(?= (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|mình|cô|chú)(?!\\p{L}))", "あとで"),
            // hay ho: interesting; bà hay ho: she often coughs; ho gà: whooping cough
            new Rule("vi", "ja", "(?<!\\p{L}|-|hay )[Hh]o(?!\\p{L}|-| (?:he|Chi|sặc|gà|lao|khan)(?!\\p{L}))|(?<=(?:[Bb]à|[Ôô]ng|[Bb]ác|[Cc]ụ|[Tt]ôi|[Ee]m|[Cc]háu|[Bb]é|[Cc]on|[Cc]hị|[Aa]nh) hay )ho(?!\\p{L}|-| khan(?!\\p{L}))", "咳"), new Rule("vi", "ja", "(?<!\\p{L}|-)[Hh]o khan(?!\\p{L})", "乾いた咳"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Tt]hịt |[Bb]ăm |[Vv]ết |[Đđ]ám |[Mm]ảng )(?:[Bb]ị )?[Bb]ầm(?: tím)?(?!\\p{L})", "あざができる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Tt]hở )?[Kk]hò khè(?!\\p{L})", "ゼーゼーする"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Ss]ặc nước(?!\\p{L})", "水でむせる"),
            // thuốc tê, gây tê: an anaesthetic
            new Rule("vi", "ja", "(?<!\\p{L}|[Tt]huốc |[Gg]ây |[Tt]iêm )(?:[Bb]ị )?[Tt]ê(?= (?:chân|tay|mặt|môi|đầu|nửa|cả|hết|rồi|quá)(?!\\p{L})|\\s*[.,?!]|\\s*$)", "しびれる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Ùù] tai(?!\\p{L})|(?<=[Tt]ai (?:tôi |bà |ông |bác |cụ |em |cháu )?(?:bị |hơi |cứ )?)ù(?!\\p{L})", "耳鳴りがする"),
            // short sentences of the care room (measured 2026-12-23, 160 sentences); most are known in long sentences and lost in short ones
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Xx]ây xẩm(?: mặt mày| mặt mũi)?(?!\\p{L})", "めまいがする"), new Rule("vi", "ja", "(?<!\\p{L}|ích |lãi |tiện |thuận |quyền |có |tiền |bất )[Ll]ợi(?=[^.,?!]{0,16} (?:chảy máu|sưng|đau|viêm|đỏ|rỉ máu)(?!\\p{L}))", "歯ぐき"),
            new Rule("vi", "ja", "(?<!\\p{L})[Mm]ắt(?: (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình))?(?: bị| hơi| cứ| thấy)? cộm(?: cộm)?(?!\\p{L})", "目がゴロゴロする"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]ai(?= (?:trái|phải|bị|tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình)(?!\\p{L}))", "耳"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]ổ(?=(?: (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình))?(?: bị| hơi| rất)? (?:rát|khô|ngứa|vướng|có đờm)(?!\\p{L}))", "のど"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?[Cc]o quắp(?!\\p{L})", "拘縮"), new Rule("vi", "ja", "(?<!\\p{L}|sạt |lỡ )(?:[Bb]ị )?[Ll]ở(?: loét)?(?!\\p{L}| (?:đất|tuyết|núi|miệng|mồm))", "ただれる"),
            // gối: the knee, elsewhere a pillow
            new Rule("vi", "ja", "(?<!\\p{L}|[Đđ]ầu |[Cc]ái |[Cc]hiếc )[Gg]ối(?= (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình)(?: bị| hơi| cứ| hay| đang)? (?:kêu|đau|sưng|nhức|mỏi|yếu|run|tê)(?!\\p{L}))", "膝"), new Rule("vi", "ja", "(?<=[Bb]ụng (?:(?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình) )?(?:bị |cứ |hay |đang |lại )?)sôi(?!\\p{L})", "鳴る"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]i )?[Ịị](?= (?:rồi|chưa|ra|đùn|không|xong)(?!\\p{L}))", "うんちをする"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Đđ]ái|[Tt]è) dầm(?!\\p{L})", "おねしょをする"), new Rule("vi", "ja", "(?<!\\p{L})[Pp]hân (?:cứng|rắn)(?!\\p{L})", "硬い便"),
            new Rule("vi", "ja", "(?<=[Mm]ặt(?: mày)?(?: (?:tôi|em|cháu|bác|ông|bà|cụ|anh|chị|con|bé|mình))?(?: bị| hơi| rất)? )tái(?: mét| nhợt| xanh| đi)?(?!\\p{L})|(?<!\\p{L})(?:[Xx]anh xao|[Nn]hợt nhạt|[Tt]ái (?:mét|nhợt))(?!\\p{L})", "青白い"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Mm]ệt )?[Ll]ả(?: đi| người)?(?=(?: rồi| ra)?\\s*(?:[.,?!]|$))", "ぐったりする"), new Rule("vi", "ja", "(?<!\\p{L})[Ll]ờ đờ(?!\\p{L})", "ぼんやりする", "[Mm]ắt"), new Rule("vi", "ja", "(?<!\\p{L}|ngủ )[Ll]ơ mơ(?!\\p{L})", "意識がもうろうとする"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gủ lơ mơ(?!\\p{L})", "うとうとする"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Cc]ằn nhằn|[Cc]àu nhàu)(?!\\p{L})", "ぶつぶつ文句を言う"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]i )?[Ll]ang thang(?!\\p{L})", "歩き回る"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]ỏ ăn(?!\\p{L})", "食べなくなる"),
            new Rule("vi", "ja", "(?<!\\p{L}|khóc )[Nn]hè(?=(?: thuốc| cơm| cháo| thức ăn)?(?: ra| hết)|\\s*[.,?!])", "吐き出す"), new Rule("vi", "ja", "(?<!\\p{L})[Dd]ây truyền(?: dịch| nước)?(?!\\p{L})", "点滴の管"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Đđ]ừng |[Kk]hông |[Cc]hớ |[Đđ]ừng có )[Gg]ãi(?!\\p{L}| (?:đầu|tai|ngứa|lưng (?:giúp|giùm|hộ|cho)))", "かきむしる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Đđ]ập|[Vv]a|[Cc]ụng|[Đđ]ụng) đầu(?!\\p{L})", "頭を打つ"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị |[Ss]ưng )?[Uu] đầu(?!\\p{L}| óc)", "頭にこぶができる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ll]ật(?= (?:bà|ông|cụ|bác|bé|người|bệnh nhân)(?!\\p{L}))", "体の向きを変える"), new Rule("vi", "ja", "(?<!\\p{L}|ạt |âng |[Hh]ạ |ập |ở |ái |ấm |ệ |ỗ )[Gg]ác chân(?!\\p{L}| (?:xe|ghế))", "足を乗せる"),
            new Rule("vi", "ja", "(?<=(?:[Gg]ạt|[Nn]âng|[Hh]ạ|[Gg]ập|[Mm]ở|[Cc]ái|[Tt]ấm|[Bb]ệ|[Cc]hỗ) )gác chân(?!\\p{L})", "フットレスト"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]út|[Xx]úc|[Bb]ón)(?: cơm)?(?= (?:cho|thức ăn|đồ ăn|súp|canh|từng|bà|ông|cụ|bác)(?!\\p{L}))|(?<=(?:cần|phải|tự|đang|sẽ|để) (?:tôi |em |cháu |con )?)đút(?=\\s*(?:[.,?!]|$))", "食べさせる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]út|[Xx]úc|[Bb]ón) cháo(?!\\p{L})", "お粥を食べさせる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]út|[Bb]ón) ăn(?!\\p{L})", "食事介助をする"), new Rule("vi", "ja", "(?<!\\p{L})[Rr]ót(?!\\p{L})", "注ぐ"), new Rule("vi", "ja", "(?<!\\p{L})[Kk]huấy(?!\\p{L}| động)", "かき混ぜる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Pp]ha(?= sữa(?!\\p{L}))", "作る"), new Rule("vi", "ja", "(?<!\\p{L})[Pp]ha(?= nước (?:ấm|tắm|nóng)(?!\\p{L}))", "用意する"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Bb]ị )?(?:[Kk]ẹt xe|[Tt]ắc đường|[Kk]ẹt đường)(?!\\p{L})", "渋滞"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]hấm công(?!\\p{L})", "タイムカードを押す"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ưng(?!\\p{L}| (?:bít|mủ))", "運ぶ"), new Rule("vi", "ja", "(?<=(?:[Tt]hay|[Gg]iặt|[Tt]rải|[Cc]ái|[Pp]hơi) )ga(?: trải)?(?: giường)?(?!\\p{L})", "シーツ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Kk]ê gối(?!\\p{L})", "枕を当てる"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Kk][ỳì]|[Cc]hà) lưng(?!\\p{L})", "背中を洗う"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ll]au người(?!\\p{L})", "体を拭く"), new Rule("vi", "ja", "(?<!\\p{L}|nhúc )[Nn]hích(?!\\p{L})", "体をずらす"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ồn chồn(?!\\p{L})", "そわそわする"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]hay băng(?: gạc)?" + BANDAGE, "包帯を交換する"),
            // băng alone was read as ice, tape, a drip, and tháo băng as something indecent
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Tt]háo|[Gg]ỡ) băng(?: gạc)?" + BANDAGE, "包帯を外す"), new Rule("vi", "ja", "(?<!\\p{L})[Qq]uấn băng(?: gạc)?" + BANDAGE, "包帯を巻く"), new Rule("vi", "ja", "(?<!\\p{L})[Bb]ăng bó(?!\\p{L})", "包帯を巻く"),
            new Rule("vi", "ja", "(?<!\\p{L}|(?:đường|tảng|cục|lớp|núi|sân|trên|cuốn|cuộn) )[Bb]ăng(?= (?:(?:này|đó|của (?:bà|ông|bác)) )?(?:(?:bị|đã|hơi) )?(?:tuột|lỏng|chặt|ướt|bẩn|bung|dơ)(?!\\p{L}))", "包帯"), new Rule("vi", "ja", "(?<=(?:thấm|dính) (?:(?:ra|vào) )?)băng" + BANDAGE, "包帯"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Cc]huẩn )(?:bị|được|đang) băng(?= (?:rồi|lại|kín)(?!\\p{L}))", "包帯を巻いている"),
            // kẻo cảm: or you will catch a cold; read as 気休めに. quàng khăn: a scarf, not a towel
            new Rule("vi", "ja", "(?<=kẻo )(?:bị )?cảm(?: lạnh)?(?!\\p{L}| (?:thấy|giác|động|nhận))", "風邪をひく"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Qq]uàng|[Cc]hoàng) khăn(?! (?:tắm|giấy|tay|mặt|trải|đỏ))(?!\\p{L})", "マフラーを巻く"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt][íý] nữa(?!\\p{L}| (?:là|thì))", "あとで"), new Rule("vi", "ja", "(?<!\\p{L})[Mm]ai (?:mốt|kia|này)(?!\\p{L})", "そのうち"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Mm]ột )[Nn]gày kia(?!\\p{L})", "あさって"),   // một ngày kia: one day
            // tuần sau nữa: the week after next; read as next week. Tuần sau nữa là đủ một tháng: with next week it makes a month
            new Rule("vi", "ja", afterNext("[Tt]uần"), "再来週"), new Rule("vi", "ja", afterNext("[Tt]háng"), "再来月"), new Rule("vi", "ja", afterNext("[Nn]ăm"), "再来年"),
            new Rule("vi", "ja", beforeLast("[Tt]uần"), "先々週"), new Rule("vi", "ja", beforeLast("[Tt]háng"), "先々月"),
            new Rule("vi", "ja", YEAR_BEFORE_LAST, "おととし"),
            // mùi ga: the smell of gas; read as wind that was passed
            new Rule("vi", "ja", "(?<!\\p{L})[Mm]ùi (?:khí )?gas?(?!\\p{L}| (?:giường|trải|gối))", "ガスのにおい"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ss]au mỗi bữa(?: ăn)?(?!\\p{L})", "毎食後"), new Rule("vi", "ja", "(?<!\\p{L})[Tt]rước mỗi bữa(?: ăn)?(?!\\p{L})", "毎食前"),
            new Rule("vi", "ja", "(?<!\\p{L})gộp (?:hai|2) (?:lần|liều)(?!\\p{L})", "2回分をまとめて"),   // two doses at once, not "all at once"
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kia(?!\\p{L})", "おととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày mốt(?!\\p{L})", "あさって"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ôm kìa(?!\\p{L})", "さきおととい"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]gày kìa(?!\\p{L})", "しあさって"),
            // 実際の会話と介護の文 22,971 文の調べ（2026-12-23）で見つかった読み違い。1 語で済むものは hint_words.tsv にある
            new Rule("ja", "ne", "トランプ(?!大統領|氏|さん|政権|タワー|前)", "तास"), new Rule("ja", "ne", "どうしても(?![^。]*(?:ない|ません|なかった|無理|だめ|ダメ))", "जसरी भए पनि"),
            new Rule("ja", "ne", SCAFFOLD, "मचान"), new Rule("ja", "vi", SCAFFOLD, "giàn giáo"), new Rule("ja", "ne", SON_S_WIFE, "बुहारी"), new Rule("ja", "vi", SON_S_WIFE, "con dâu"),
            new Rule("ja", "ne", "(?<=(?:花|桜|葉|葉っぱ|紅葉|もみじ|花びら)(?:は|が|も)[^。]{0,10})散(?:って|る|り|った)", "झर्नु"),   // 気が散って: something else
            new Rule("ja", "ne", "(?<!タクシーを)拾(?:って|い|う|った)", "टिप्नु"), new Rule("ja", "ne", DIED, "बित्नुभयो"),
            new Rule("ja", "ne", "(?<=(?:蚊|虫|ダニ|ブヨ|ブユ|ノミ)に[^。]{0,8})刺され(?:ました|た)", "टोक्यो"), new Rule("ja", "ne", "(?<=(?:蚊|虫|ダニ|ブヨ|ブユ|ノミ)に[^。]{0,8})刺されて", "टोकेर"),
            new Rule("ja", "ne", "櫛|くし(?=で(?:髪|毛|とか)|を(?:貸|使)|(?:は|が)(?:どこ|あり|ない))", "काइँयो"),
            new Rule("ja", "ne", "茄子|焼きなす|なす(?=の(?:味噌汁|みそ汁|煮|漬|炒|天ぷら|お浸し|皮)|と(?:ピーマン|トマト|きゅうり|ひき肉)|を(?:焼|煮|切|炒|買|植|収穫|揚げ))", "भण्टा"),
            new Rule("ja", "ne", HAIL, "असिना"), new Rule("ja", "vi", HAIL, "mưa đá"),
            new Rule("ja", "ne", "お?布団を敷(?:い|き|く)", "ओछ्यान लगाउनु"), new Rule("ja", "ne", "(?<!\\p{IsHan})お?布団(?!を敷|\\p{IsHan}|カバー|乾燥)", "सिरक"),
            new Rule("ja", "vi", "(?<!\\p{IsHan})腰(?=の(?:具合|調子)|に(?:負担|コルセット|湿布|手)|を(?:支え|さす|もん|揉|伸ば|温め|冷や))", "thắt lưng"),
            new Rule("ja", "vi", "[足脚]を組(?=[まむみんも])", "vắt chéo chân"),
            new Rule("ja", "vi", "バッテリーが上が(?:りました|って|った|り)", "hết bình ắc quy"),
            new Rule("ja", "vi", "(?<=" + WORN + "(?:が|は|も)(?:少し|ちょっと|だいぶ|かなり)?)(?:ゆる[いくす]|緩[いくす]|ぶかぶか)", "rộng"),
            new Rule("ja", "vi", "(?<=" + WORN + "(?:が|は|を|も))裏返(?:し|って)", "lộn trái"),
            new Rule("ja", "vi", "(?<=[\\p{IsHan}ァ-ヶー])売り場", "quầy bán"),   // 野菜売り場: the table has the word on its own
            // お盆: the tray (the glossary has the festival)
            new Rule("ja", "ne", TRAY, "ट्रे"), new Rule("ja", "vi", TRAY, "khay"),
            // दियो: the oil lamp, and "gave"
            new Rule("ne", "ja", NB + "दियो(?=\\s+(?:बाल|निभ|बल))", "灯明"), new Rule("ne", "ja", NB + "खादा(?=\\s+(?:लगा|ओढा|पहिर|चढा))", "お祝いの布"),   // खादा: often खाँदा without its sign
            new Rule("ne", "ja", "(?:^|(?<=(?:को|यो|लागि)\\s))प्रसाद(?=\\s+(?:खा|लि|दि|बाँड|हो))", "お供え物"),   // also a name (राम प्रसाद)
            new Rule("ne", "ja", NB + "सगुन(?=\\s+(?:दि|खा|लि|पठा|ल्या))", "お祝いの品"),   // also a name
            new Rule("ne", "ja", "(?<!(?:को|यस|त्यस|कुन|यो|त्यो)\\s)" + NB + "बारी(?=(?:मा|बाट|को|का)(?![\\u0900-\\u0963\\u0966-\\u097F]))", "畑"), new Rule("ne", "ja", NB + "(?:करेसाबारी|करेसा\\s+बारी)", "家庭菜園"),
            new Rule("ne", "ja", "(?<=" + NB + "भुइँ[^।]{0,20}\\s)टिप(?:िदिनु|्नु)(?:होस्|स्)", "拾ってください"), new Rule("ne", "ja", SWOLLEN, "むくみ"),
            new Rule("ne", "ja", NB + "साहु(?=(?:ले|लाई|को|सँग|जी)?(?![\\u0900-\\u0963\\u0966-\\u097F]))", "雇い主", "ऋण|ब्याज|सापट|धितो|उधार"),
            new Rule("ne", "ja", "(?<=" + NB + "(?:शौचालय|ट्वाइलेट|ट्वाईलेट|पाइप|नाली|बेसिन|कमोड)\\s)टालि(?:यो|ए)" + REST, "詰まる"),
            new Rule("ne", "ja", NB + "कक्षा\\s+([0-9]{1,2})(?=(?:मा|को|का|की)?(?![0-9\\u0900-\\u0963\\u0966-\\u097F]))", "$1年生"),
            new Rule("ne", "ja", "(?<!(?:पोषण|औषधि|औषधी|किटाणुनाशक|कीटाणुनाशक|साबुन|साबुनको|औषधिको|गर्ने|धुने|मार्ने|राख्ने|भिजाउने)\\s)" + NB + "झोल(?=(?:मा|को|ले)?(?![\\u0900-\\u0963\\u0966-\\u097F]))(?!\\s+(?:औषधि|औषधी|पदार्थ|खाना|दिसा|मल))", "スープ"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ác ấy(?!\\p{L})", "あの方"),   // read as "my husband"
            // ô: the umbrella, not the car (ô tô); kéo: the scissors, elsewhere "to pull"
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Cc]ái|[Mm]ang|[Cc]he|[Cc]ây|[Qq]uên|[Cc]ầm|[Cc]hiếc|[Mm]ở|[Mm]ượn|[Xx]ếp|[Gg]ấp) )ô(?!\\p{L}| tô)", "傘"),
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Đđ]ể|[Cc]ái|[Cc]ây|[Cc]hiếc|[Dd]ùng|[Bb]ằng|[Mm]ượn) )kéo(?=(?: (?:trên|ở|cho|đây|vào|ra đây|trong|cắt|của|này|kia|xa|ngoài)(?!\\p{L}))|\\s*(?:[.,?!]|$))"
                    + "|(?<=(?<!\\p{L})(?:[Ll]ấy|[Đđ]ưa|[Cc]ất|[Cc]ầm|[Mm]ang|[Gg]iấu|[Tt]rả|số|dao (?:và|với)|dao,?) )kéo(?!\\p{L}| (?:tay|chân|người|ông|bà|cụ|áo|quần|chăn|ga|rèm|cửa|khóa|khoá|dây|ghế|giường|xe|bàn|co|dài|lê|theo)(?!\\p{L}))", "はさみ"),
            // 日本語の決まった動きの言い方。直し方を並べて試し、本番が正しく読めた訳だけを書いた（2026-12-23）
            new Rule("ja", "ne", "意識が(?:もうろう|朦朧)", "होस राम्रोसँग नभएको"), new Rule("ja", "ne", "(?<=を)さす(?:る|り(?=ま|な))|(?<!\\p{IsHan}|か|ほ)さすって", "सुमसुम्याउनु"),
            new Rule("ja", "ne", "口を(?:ゆす|すす|濯|漱)(?:い|ぎ|ぐ)", "कुल्ला गर्नु"), new Rule("ja", "ne", "息を(?:吐|は)(?:い|く|き)", "सास फाल्नु"),
            new Rule("ja", "ne", LISTLESS, "फूर्ति छैन"), new Rule("ja", "vi", LISTLESS, "trông không khỏe"),
            new Rule("ja", "ne", "(?:飲んで|食べて)くれ(?:ません|ない)(?!か|でし|の(?![でに]))", "खान मान्नुहुन्न", "水|お茶|ジュース|牛乳|スープ|コーヒー|飲み物"),
            new Rule("ja", "ne", "飲んでくれ(?:ません|ない)(?!か|でし|の(?![でに]))", "पिउन मान्नुहुन्न", "薬|錠|カプセル"),
            new Rule("ja", "ne", WHICH_FOOT, "कुन खुट्टा"), new Rule("ja", "vi", WHICH_FOOT, "chân nào"), new Rule("ja", "ne", WHICH_HAND, "कुन हात"), new Rule("ja", "vi", WHICH_HAND, "tay nào"),
            new Rule("ja", "ne", "乗り遅れ(?:ました|た)", "छुट्यो"), new Rule("ja", "ne", "泣いて", "रुनु"),
            new Rule("ja", "ne", "(?<!を|これは|それは|" + WORN + "は)洗濯(?=(?:を|は|も)(?:する|します|して|した|お願い|手伝|終)|が(?:終|済)|(?:する|します|して|しま|した)|の(?:時間|当番|仕方|やり方))", "लुगा धुनु"),
            new Rule("ja", "ne", "(?<!愚痴を|グチを|ぐちを|涙を|不満を)こぼし(?=ま|て|た)", "पोखाउनु"),
            new Rule("ja", "ne", ARRIVED, "पुगेपछि"), new Rule("ja", "vi", ARRIVED, "khi đến nơi"),   // 落ち着いたら: once he has calmed down
            new Rule("ja", "ne", "ブレーキを(?:外|はず|解除)", "ब्रेक खोल्नु"), new Rule("ja", "vi", "ブレーキを(?:外|はず|解除)", "nhả phanh"),
            new Rule("ja", "ne", "つかまって(?=ください|下さい|いて|ね|よ|[。！!]|$)", "समात्नु", CAUGHT), new Rule("ja", "ne", "つかまって(?=、?(?:ゆっくり)?(?:立|歩|起|移))", "समातेर", CAUGHT),
            new Rule("ja", "vi", "しっかりつかまって", "bám chắc", CAUGHT), new Rule("ja", "vi", "(?<!しっかり)つかまって", "bám vào", CAUGHT),
            new Rule("ja", "ne", "(?:鍵|カギ|かぎ)を(?:か|掛)け", "ताल्चा लगाउनु"), new Rule("ja", "ne", "(?:鍵|カギ|かぎ)を開け(?=て(?:ください|下さい|もら|いただ|くれ))", "ताल्चा खोल्नु"),
            // 目がゴロゴロ: something in the eye; 家でゴロゴロ: lying about
            new Rule("ja", "ne", "目が(?:ゴロゴロ|ごろごろ)", "आँखा बिझाउँछ"), new Rule("ja", "ne", "(?:ゴロゴロ|ごろごろ)(?=し(?:て|た|ま|な))", "पल्टिरहनु", "目|腹|なか|雷|喉|のど"),
            new Rule("ja", "ne", "気持ち悪(?=い(?!虫|人|男|女|音|色|夢|話|映像|写真|奴|やつ|もの)|く|か)", "वाकवाकी लाग्छ"),
            new Rule("ja", "ne", "じっとし(?=て(?:いて|て|ください|下さい|、|ね))", "नचल्नु"), new Rule("ja", "ne", "じっと(?=[^。、]{0,10}(?:見|みつめ))", "एकोहोरो"),
            // インスリンを4単位打ってください came out as खुराउनुहोस्, "give it by mouth"; 注射を打つ and ワクチンを打つ are right without a hint
            new Rule("ja", "ne", INSULIN + "って(?=ください|下さい)", "सुई लगाउनुहोस्"), new Rule("ja", "ne", INSULIN + "たないで", "सुई नलगाउनुहोस्"),
            new Rule("ja", "ne", INSULIN + "ち忘れ", "सुई लगाउन बिर्सनु"),
            new Rule("ja", "ne", INSULIN + "(?!って(?:ください|下さい)|たないで|ち(?:忘れ|合|身|切))(?=[たちつてっと])", "सुई लगाउनु"),
            // 水を200ml飲ませてください came out as "let me drink" (मलाई पिउन दिनुहोस्). Only with an amount or a name:
            // 水を飲ませてください alone may be the resident's own wish, and there the hint made the model leave out the water
            new Rule("ja", "ne", "(?:(?<=(?:水|お湯|白湯|お?茶|水分|牛乳|ジュース|スープ|経口補水液)を[0-9０-９.]{1,6}(?:ml|mL|ｍｌ|cc|ミリリットル|ミリ))|(?<=(?:さん|さま|様|くん|君|ちゃん)に(?:水|お湯|白湯|お?茶|水分|牛乳|ジュース|スープ|経口補水液)を))飲ませて(?=ください|下さい)", "पिउन दिनुहोस्", "私に|わたしに|僕に|自分で"),
            // mmHg came out as मिलीहाइटर in a conversation
            new Rule("ja", "ne", "mmHg", "mmHg"),
            // 腰を打ちました, どこか打ちましたか after a fall: "hit (somebody)", "typed"; not 注射を打ちました, 手を打ちました
            new Rule("ja", "ne", BUMPED + "ち(?=ま)", "ठोक्कियो"), new Rule("ja", "ne", BUMPED + GAVE_WAY, "ठोक्किएर"), new Rule("ja", "vi", BUMPED + "(?:ち(?=ま)|" + GAVE_WAY + ")", "bị va đập"),
            new Rule("ja", "ne", "今更|今さら|いまさら", "अब त"), new Rule("ja", "ne", "(?:ギリギリ|ぎりぎり)(?=間に合)", "बल्लतल्ल"),
            new Rule("ja", "ne", "片方(?=(?:が|は|しか|だけ)?(?:ありません|ない|見つか|見当た))", "एउटा"), new Rule("ja", "ne", "勘弁して", "माफ गर्नु"), new Rule("ja", "vi", "勘弁して", "tha cho"),
            // the motorway toll card; etc alone is "and so on"
            new Rule("ja", "ne", ETC, "ETC कार्ड"), new Rule("ja", "vi", ETC, "thẻ ETC"),
            // 担当は一人にしてください: how many, not "leave me alone"
            new Rule("ja", "ne", "(?<=^|[。！？!?\\s「]|(?:私|わたし|僕|俺)を|(?:しばらく|しばらくは|少し|すこし|ちょっと|今は|いまは|今日は|今だけ|今だけは|から|ので|ごめんなさい|すみません)、?)(?:[一1１]人|ひとり)にして(?=ください|下さい|ほしい|欲しい|もら|くれ|おいて(?:ください|下さい|ほしい|くれ))", "मलाई एक्लै छोड्नु"),
            // ねぎ is also inside ねぎらう (to thank)
            new Rule("ja", "ne", "(?<![ぁ-んァ-ヶー一-龥])ねぎ(?=[をがはもとのやだ、。]|$)", "हरियो प्याज"),
            new Rule("ja", "ne", "(?<![ァ-ヶー]|ガスの|水道の|元の)コック(?=さん|です|でし[たょ]|をして|として|にな|の仕事)", "कुक"),
            // sugar, spring onion, radio: đường is also the road, hành and đài begin many other words
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Ll]ấy|[Mm]ua|[Bb]ớt|[Gg]iảm|[Kk]iêng|[Hh]ũ|[Ll]ọ|[Gg]ói|[Tt]hêm|[Mm]uỗng|[Tt]hìa) )đường(?!\\p{L}| (?:huyết|ruột|tiểu|dây|phố|bộ|sắt|hầm|cao|đi|tới|đến|ra|này|kia|đó|nào|xa|gần|trơn|ướt|xấu|hẹp|rộng|đông|vắng|tắc|cấm|hàng|truyền|thở|kính|cong|thẳng|tròn|chéo|may|nét|lối|mật|niệu|máu|chỉ|trong máu)(?!\\p{L}))|(?<=(?<!\\p{L})[Hh]ết )đường(?= rồi(?!\\p{L}))|(?<=(?<!\\p{L})(?:[Cc]ho|[Bb]ỏ|nhiều|ít) )đường(?= (?:vào|vô|quá|thôi|nhé|nha)(?!\\p{L})|\\s*[.!,…]|$)", "砂糖"),
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Cc]ho|ít|nhiều|[Tt]hái|[Bb]ỏ|[Tt]hêm|không|ăn|[Mm]ua|[Cc]ắt|[Xx]ắt|[Bb]óc|củ|nhánh|với) )hành(?= (?:vào|vô|thôi|nhé|nha|nhá|quá|lá|hoa|với|và|cho|giúp|nữa|rồi|ạ)(?!\\p{L})|\\s*[.!?,…]|$)", "ねぎ"),
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Bb]ật|[Mm]ở|[Tt]ắt|[Nn]ghe|[Cc]ái|[Ss]ửa|[Vv]ặn) )đài(?!\\p{L}| (?:truyền hình|phát thanh|các|sen|phun|tưởng|liệt)(?!\\p{L}))", "ラジオ"),
            new Rule("ja", "ne", "歩かない(?=ように(?:言|注意|指示|伝))", "नहिँड्नु"), new Rule("ne", "ja", "मही(?=\\s+(?:पिउ|पिन|खान|खाँ|खाइ|दिनु|बनाउ))", "バターミルク"),
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Tt]ôi|[Ee]m|[Cc]on|[Cc]háu|[Mm]ình|[Bb]à|[Ôô]ng|[Bb]ác|[Cc]ụ|[Aa]nh|[Cc]hị) )hết hơi(?!\\p{L})", "息が切れる"),
            // the pulse, not a blood vessel or the wrist; blood sugar, not the sugar in the kitchen
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Đđ]o|[Bb]ắt|[Xx]em|[Kk]iểm tra|[Đđ]ếm|[Ss]ờ) )mạch(?!\\p{L}| (?:máu|điện|nước|vành|não)(?!\\p{L}))|(?<!\\p{L})(?<!(?:động|tĩnh|mao|tim|lúa|vi|bạch|huyết|ngắn) )[Mm]ạch(?= (?:của (?:tôi|em|con|cháu|mình|bà|ông|bác|cụ|cô|chú|anh|chị)|đập|nhanh|chậm|yếu|mạnh|bình thường|ổn định|không đều|bao nhiêu|hơi|rất|thấp|cao|\\d)(?!\\p{L}))", "脈"),
            new Rule("vi", "ja", "(?<!\\p{L})[Nn]hịp thở(?!\\p{L})", "呼吸数"),
            new Rule("ne", "ja", "(?<!" + NE_LETTER + ")नाडी(?=\\s+(?:धेरै\\s+|अलि\\s+|निकै\\s+)?(?:बढी|कम|ठीक|ठिक|छिटो|ढिलो|कमजोर|तेज|सामान्य|चल|छाम|हेर|नाप|जाँच|गन|कति))", "脈"),
            new Rule("ne", "ja", "(?<=(?:तपाईंको|हजुरको|मेरो|उहाँको|बुबाको|आमाको|बिरामीको|रगतमा|रगतको)\\s)चिनी(?=\\s+(?:धेरै\\s+|अलि\\s+|निकै\\s+)?(?:(?:बढी|कम)(?!\\s+(?:हाल|राख|घोल|मिसा))|बढ|घट|ठीक|ठिक|नाप|जाँच|कति|सामान्य|को मात्रा))|(?<!" + NE_LETTER + ")चिनी(?=\\s+जाँच)", "血糖値"),
            new Rule("ne", "ja", "(?<!(?:सामानको|झोलाको|बाकसको|पार्सलको)\\s)(?<!" + NE_LETTER + ")तौल(?=\\s+(?:नाप|जोख|लि|घट|बढ))", "体重"),
            new Rule("ja", "ne", WELL_DONE, "धेरै राम्रो"), new Rule("ja", "vi", WELL_DONE, "giỏi quá"), new Rule("ja", "vi", "食べに行きましょう", "chúng ta đi ăn"),
            new Rule("ja", "vi", "(?<!\\p{IsHan})外に出(?=[たるてなまら])", "ra ngoài"), new Rule("ja", "vi", "(?:お?体|身体|からだ)を(?:拭|ふ)(?=[いきくか])", "lau người"),
            new Rule("ja", "vi", "体重を(?:測|計|量|はか)", "đo cân nặng"), new Rule("ja", "vi", "ベッドを倒(?=[しすさ])", "hạ đầu giường"),
            new Rule("ja", "vi", "(?<!車)(?:椅子|いす|イス|リクライニング|背もたれ)を倒(?=[しすさ])", "ngả ghế"), new Rule("ja", "vi", "舌を出(?=[しすさ])", "thè lưỡi"),
            new Rule("ja", "vi", "(?<!袋[^。]{0,12})口を閉(?=[じめ])", "ngậm miệng"), new Rule("ja", "vi", "袖に(?:手|腕)を通", "xỏ tay vào tay áo"),
            new Rule("ja", "vi", "聞いて(?:きます|来ます)", "đi hỏi"), new Rule("ja", "vi", "頭をぶつけ", "bị đụng đầu"), new Rule("ja", "vi", "焦らないで", "đừng nôn nóng"),
            // everyday care speech from Japanese: 250 own sentences translated by production, 2026-12-23 (腰を浮かせて was "lift", コード a code, そっとしておいて "slowly")
            new Rule("ja", "ne", LIFT_HIPS, "कम्मर उठाउनु"), new Rule("ja", "vi", LIFT_HIPS, "nâng mông lên"),
            new Rule("ja", "ne", ARMS_ROUND, "घाँटीमा हातले समात्नु"), new Rule("ja", "vi", ARMS_ROUND, "vòng tay qua cổ"),
            new Rule("ja", "ne", "腰が抜け", "खुट्टा लुलो भएर उठ्न नसक्नु"), new Rule("ja", "vi", "腰が抜け", "chân tay bủn rủn, không đứng dậy được"),
            new Rule("ja", "ne", REGARDS, "मेरो सम्झना सुनाइदिनुहोस्"), new Rule("ja", "vi", REGARDS, "cho tôi gửi lời hỏi thăm"),
            new Rule("ja", "ne", "(?:そっち|そちら)(?:側|がわ)?を持(?=[っちつ])", "त्यतापट्टि समात्नु"), new Rule("ja", "vi", "(?:そっち|そちら)(?:側|がわ)?を持(?=[っちつ])", "cầm bên đó"),
            new Rule("ja", "ne", "(?:こっち|こちら)(?:側|がわ)?を持(?=[っちつ])", "यतापट्टि समात्नु"), new Rule("ja", "vi", "(?:こっち|こちら)(?:側|がわ)?を持(?=[っちつ])", "cầm bên này"),
            new Rule("ja", "ne", "そっとしてお(?=[いきくこ])", "एक्लै छोडिदिनु"), new Rule("ja", "vi", "そっとしてお(?=[いきくこ])", "để cho bác yên"),
            new Rule("ja", "ne", CORD, "बिजुलीको तार"), new Rule("ja", "vi", CORD, "dây điện"),
            new Rule("ja", "ne", TRIPPED + "ないで", "खुट्टा नअल्झाउनु"), new Rule("ja", "ne", TRIPPED + "(?=[てたるま])", "खुट्टा अल्झिनु"), new Rule("ja", "vi", TRIPPED, "vướng chân"),
            new Rule("ja", "ne", BED_RAIL, "खाटको रेलिङ"), new Rule("ja", "vi", BED_RAIL, "thanh chắn giường"),
            new Rule("ja", "ne", "お?休んで(?=しまって|(?:ごめん|すみま|申し訳))", "बिदा लिएर"),
            new Rule("ja", "ne", "(?<=(?:トイレ|お手洗い|便所)(?:に|が|は)(?:もう)?)間に合(?:いませんでした|わなかった)", "पुग्न नभ्याउनु"),
            new Rule("ja", "ne", "自分で食べさせ(?=て)", "आफैँ खान दिनु"), new Rule("ja", "ne", "(?<=もう少し|もうちょっと|このまま|まだ)寝かせ(?=て)", "सुत्न दिनु"),
            new Rule("ja", "ne", "行かせない(?=で|よう)", "जान नदिनु"), new Rule("ja", "vi", "勝手に(?:外に|外へ|一人で)?(?:行かせ|出さ)ない(?=で|よう)", "không để bác ấy tự ý ra ngoài"),
            new Rule("ja", "ne", HURT_BY + "(?:叩|たた)かれ" + WAS, "हिर्काउनुभयो"), new Rule("ja", "ne", HURT_BY + "(?:蹴|け)られ" + WAS, "लात हान्नुभयो"),
            new Rule("ja", "ne", HURT_BY + "(?:つね|抓)られ" + WAS, "चिमोट्नुभयो"), new Rule("ja", "vi", HURT_BY + "(?:つね|抓)られ" + WAS, "véo"),
            new Rule("ja", "ne", "様子を見て(?:きて|来て)(?=ください|下さい|もら|くれ|ね|[。！!]|$)", "कस्तो छ हेरेर आउनु"), new Rule("ja", "vi", "様子を見て(?:きて|来て)(?=ください|下さい|もら|くれ|ね|[。！!]|$)", "đi xem bác ấy thế nào"),
            new Rule("ja", "ne", "気を(?:つか|使|遣)わない(?=で|ように)", "संकोच नमान्नु"), new Rule("ja", "vi", "気を(?:つか|使|遣)わない(?=で|ように)", "đừng khách sáo"),
            new Rule("ja", "ne", "謝らなくて(?:も)?(?:いい|良い|大丈夫)", "माफी माग्नु पर्दैन"), new Rule("ja", "ne", "自分でできますか", "आफैँ गर्न सक्नुहुन्छ"),
            new Rule("ja", "ne", NEARLY_FELL + "ったら", "लड्न लागेमा"), new Rule("ja", "ne", "(?<=[がはも][^。]{0,12})" + NEARLY_FELL + "(?!った(?:ら|時|とき|場合|際))", "झन्डै लड्नु"), new Rule("ja", "ne", "(?<![がはも][^。]{0,12})" + NEARLY_FELL + "(?=りました|った(?!ら|時|とき|場合|際))", "झन्डै लडेँ"), new Rule("ja", "ne", "残さず(?:に)?、?(?:食べ|召し上が)", "सबै खानु"),
            new Rule("ja", "ne", "鼻を(?:かん(?=で|だ)|かみ(?=ま|た)|かむ|かも)", "सिँगान फाल्नु"), new Rule("ja", "ne", "背もたれに(?:寄り|より)?(?:かか|掛か|もたれ)(?=[っらりる])", "ढाड अडाएर बस्नु"),
            new Rule("ja", "ne", "(?:かゆい|痒い)(?:ところ|所|場所)", "चिलाउने ठाउँ"), new Rule("ja", "ne", "のぼせ(?:て(?:しまい|い)ました|てしまった|ちゃいました|ちゃった|ました|た)", "तातोले रिंगटा लाग्यो"),
            new Rule("ja", "ne", "背中を流しましょうか", "ढाड धोइदिऊँ"), new Rule("ja", "ne", "背中を流(?=[しすさ])(?!しましょうか)", "ढाड धोइदिनु"), new Rule("ja", "vi", "背中を流(?=[しすさ])", "kỳ lưng"),
            new Rule("ja", "ne", "うなされ(?=[てたまる])", "नराम्रो सपनाले छटपटाउनु"), new Rule("ja", "vi", "うなされ(?=[てたまる])", "gặp ác mộng"),
            new Rule("ja", "ne", "折り?紙を(?:折|お)(?=[っらりろる])", "कागज पट्याएर ओरिगामी बनाउनु"), new Rule("ja", "ne", "お客(?:様|さま|さん)を(?:ご)?案内(?=し)", "पाहुनालाई बाटो देखाउनु"),
            new Rule("ja", "ne", "毛布", "कम्बल", "電気毛布"), new Rule("ja", "ne", "(?<=を)さすりましょうか", "मुसारिदिऊँ"),
            // offers: read as "will you help him change"
            new Rule("ja", "ne", "(?<=を)手伝いましょうか", "मद्दत गरिदिऊँ"), new Rule("ja", "ne", "(?<=(?:毛布|布団|タオルケット)を)(?:かけ|掛け)ましょうか", "ओढाइदिऊँ"),
            // care records: 検温を行う, 血圧測定を行う were read as "must measure"; 声掛け is 声かけ (the glossary has only that form)
            new Rule("ja", "ne", "検温(?![器計表])", "तापक्रम जाँच"), new Rule("ja", "ne", "血圧測定(?!器)", "रक्तचाप जाँच"),
            new Rule("ja", "ne", "声掛け(?=を)", "बोलेर जानकारी दिने"),
            // read as "failure": 後遺症; a shop's customer: お客様 who comes to see somebody
            new Rule("ja", "ne", "後遺症", "दीर्घकालीन असर"),
            new Rule("ja", "ne", "クローゼットの中(?=に|の|を|へ|で|は)", "अलमारीभित्र"),
            // the plain form of a record: "will come"
            new Rule("ja", "ne", "来て(?:くだ|下)さる(?=[。！!]|$)", "आउनुहुन्छ"),
            new Rule("ja", "ne", "(?<!店に|店の|店は)お客(?:様|さま|さん)(?=(?:が|は|も|と|の)?[^。！!？?店]{0,12}(?:来(?!店|場)|いらっしゃ|お見え|見えま|お帰り|帰られ|面会|お茶|居室|部屋|泊ま))", "पाहुना"),
            new Rule("ja", "ne", "(?<!お)着替え(?=[はも](?:ご?家族|職員|看護師|娘|息子|奥)[^。]{0,8}(?:渡|届|預))", "फेर्ने लुगा"),
            new Rule("ja", "ne", "(?<!\\p{IsHan})湿布", "दुखाइ कम गर्ने प्याच"), new Rule("ja", "ne", "(?<=(?:湿布|絆創膏|テープ)を)(?:貼|は)りましょうか", "टाँसिदिऊँ"),
            new Rule("ja", "vi", "(?<=(?:コード|プラグ|コンセント|充電器)を)(?:抜|ぬ)(?=[いかき])", "rút ra"),
            new Rule("ja", "vi", "右(?:手|腕|袖)から(?:脱|ぬ)(?=[がいぎ])", "cởi tay phải trước"), new Rule("ja", "vi", "左(?:手|腕|袖)から(?:脱|ぬ)(?=[がいぎ])", "cởi tay trái trước"),
            new Rule("ja", "vi", "右(?:手|腕|袖)から(?:着|通)(?=[せてまし])", "mặc tay phải trước"), new Rule("ja", "vi", "左(?:手|腕|袖)から(?:着|通)(?=[せてまし])", "mặc tay trái trước"),
            new Rule("ja", "vi", UNDO_BUTTON, "cởi cúc áo", CALL_BUTTON), new Rule("ja", "vi", DO_BUTTON, "cài cúc", CALL_BUTTON),
            new Rule("ja", "vi", "(?<!\\p{IsKatakana}|ー)(?<!AEDの|電極)パッド(?=[がをはに])(?![がをは][^。！!？?]{0,12}(?:貼|剥が|はが))(?!を[^。！!？?]{0,20}(?:胸|わき腹|脇腹|肋骨|鎖骨)[^。！!？?]{0,12}(?:貼|はっ))", "miếng lót"), new Rule("ja", "vi", "せーの(?:っ)?で", "một, hai, ba cùng"),
            new Rule("ja", "vi", "(?:昨日|きのう)より", "so với hôm qua"), new Rule("ja", "vi", "先週より", "so với tuần trước"),
            // उहाँले मास्क लगाउन बिर्सनुभएन (did not forget the mask) came out as "did not forget to take it off"
            new Rule("ne", "ja", "मास्क लगाउन(?=\\s+(?:बिर्सनुभएन|नबिर्सनुहोस्))", "マスクを着ける"),
            new Rule("ja", "vi", "ブレーキを(?:かけ|掛け)", "khóa phanh", "急ブレーキ|車を|運転|自転車|バイク|ペダル|踏|彼|彼女"), new Rule("ja", "vi", "耳掃除", "lấy ráy tai"),
            new Rule("ja", "vi", "お?風呂に入(?=って(?:い)?(?:ませ|ない|な))", "tắm"),
            new Rule("ja", "vi", "髪を切って(?=もら)", "nhờ người cắt tóc"), new Rule("ja", "vi", "(?:咳|せき)(?=が(?:なかなか)?(?:止|と)ま)", "ho"),
            new Rule("ja", "vi", "お見送り(?=を?(?:お願い|し))", "tiễn khách ra về", "最期|最後|亡|葬|遺体|霊|逝去|死|エンゼル|グリーフ"), new Rule("ja", "vi", "交代(?=の時間)", "đổi ca"),
            new Rule("ja", "vi", "手伝って(?=ください|下さい)", "giúp tôi với", "てあげて|さんを手伝|さんが手伝|の人を手伝"),
            new Rule("ja", "vi", "(?<=茶を)飲ませて(?=ください|下さい|あげ)", "cho bác ấy uống"),
            // 先生はまだですか: is he not here yet; read as "has he still come?"
            new Rule("ja", "ne", "(?<=(?:先生|さん|くん|君|様|ちゃん|看護師|職員|スタッフ|家族)は)まだですか", "अझै आउनुभएको छैन"), new Rule("ja", "ne", "(?<=(?:" + AWAITED + "|" + RIDE + ")は)まだですか", "अझै आएको छैन"),
            new Rule("ja", "vi", "(?<=(?:" + AWAITED + ")は)まだですか", "vẫn chưa có à"), new Rule("ja", "vi", "(?<=(?:" + RIDE + ")は)まだですか", "vẫn chưa đến à"),
            // the doctor: read as a teacher (शिक्षक, giáo viên) in 先生を呼んでください too. Called 先生、 in Nepali it is "sir", right for both
            new Rule("ja", "ne", DOCTOR + "(?!方|がた|[、,！!。]|\\s*$)", "डाक्टर", TEACHER), new Rule("ja", "ne", DOCTOR + "(?:方|がた)", "डाक्टरहरू", TEACHER),
            new Rule("ja", "vi", DOCTOR + "(?!方|がた)", "bác sĩ", TEACHER), new Rule("ja", "vi", DOCTOR + "(?:方|がた)", "các bác sĩ", TEACHER),
            new Rule("ja", "ne", "(?<=(?:水|お湯|湯|シャワー|水道|蛇口)(?:が|は|を)?)出しっぱなし(?!にし)", "खुल्लै छोडिएको"), new Rule("ja", "ne", "(?<=(?:水|お湯|湯|シャワー|水道|蛇口)(?:が|は|を)?)出しっぱなしにしない", "खुल्लै नछोड्नु"), new Rule("ja", "ne", "(?:転|ころ)ばないように", "नलड्ने गरी"), new Rule("ja", "ne", "(?:滑|すべ)らないように", "नचिप्लने गरी"),
            new Rule("ja", "ne", "(?<=(?:誰|何|いつ|どこ|どれ|だれ|なに)[^。]{0,8}か(?:を)?)覚えていますか", "सम्झनुहुन्छ"), new Rule("ja", "ne", HURT_BY + "(?:唾|つば)を(?:吐|は)かれ" + WAS, "थुक्नुभयो"),
            new Rule("ja", "vi", "取ってあげ(?=て)", "lấy giúp bác ấy"), new Rule("ja", "vi", "(?:眠|ねむ)そう(?=です|だ|に|で|な|[。！]|$)", "trông buồn ngủ"), new Rule("ja", "vi", "(?:苦|くる)しそう(?=です|だ|に|で|な|[。！]|$)", "trông khó chịu", "息|喉|のど|窒息|咳"),
            new Rule("ja", "vi", "薬を出してお(?=い)", "lấy sẵn thuốc ra"), new Rule("ja", "vi", "(?<!さん(?:が|は)[^。]{0,8})帰りたがって", "bác ấy muốn về"), new Rule("ja", "vi", "来なくて(?:も)?(?:いい|良い|大丈夫)(?:です|でしょう)か", "tôi không đến có được không"),
            new Rule("ja", "vi", "お?風呂を(?:沸か|わか)", "chuẩn bị nước tắm nóng"), new Rule("ja", "vi", "飲まない(?:ほう|方)がいいですか", "không nên uống"),
            new Rule("ja", "ne", "口を(?:大きく|おおきく)(?:開|あ)け", "मुख ठूलो गरी खोल्नु"), new Rule("ja", "ne", "(?:ごっくん|ゴックン)(?=し|と|$)", "निल्नु"), new Rule("ja", "ne", "(?:もぐもぐ|モグモグ)し", "चपाउनु"), new Rule("ja", "vi", "(?:もぐもぐ|モグモグ)し", "nhai"),
            new Rule("ja", "ne", "せーの(?!で)", "एक, दुई, तीन"), new Rule("ja", "vi", "せーの(?!っ?で)", "một, hai, ba"), new Rule("ja", "ne", "ボタンを押(?=[しすさそ])(?!さないで)", "बटन थिच्नु"),
            new Rule("ja", "ne", "かぶれて", "रातो भएर चिलाउनु", "外国|西洋"), new Rule("ja", "ne", "かぶれ(?=ま|た|や)", "छालामा बिबिरा आउनु", "外国|西洋"),
            // いつから痛みますか: since when does it hurt; came out as "since when does it NOT hurt"
            // staff to staff: leaving early, paid leave, how it is done, somebody in one's place, the wrong person's medicine, unconscious
            new Rule("ja", "ne", "早退", "चाँडै घर जानु"), new Rule("ja", "ne", "有給(?:休暇)?", "तलबी बिदा"), new Rule("ja", "ne", "在留カード", "रेसिडेन्स कार्ड"),
            new Rule("ja", "ne", "(?<![ァ-ヶー])リーダー(?![ァ-ヶー])", "लिडर", "党|議席|議会|首相|大統領|大臣|政府|政権|政治|軍|戦争|選挙|国家|国際|世界|宗教|テロ|革命|民族|運動の|組織"), new Rule("ja", "ne", "(?<=(?:私|わたし|僕|俺)が)代わりに", "सट्टामा"),
            new Rule("ja", "ne", "やり方(?=を(?:教|見|覚)|が(?:分|わか))", "गर्ने तरिका"), new Rule("ja", "ne", "手指?を消毒", "हात स्यानिटाइजरले सफा गर्नु"),
            new Rule("ja", "ne", "飲み込み(?=が(?:悪|わる))", "निल्न", "仕事|覚え|理解"), new Rule("ja", "ne", "上着", "ज्याकेट"),
            new Rule("ja", "ne", "そばに(?:い|つい)て(?:いて)?あげ(?=て)", "उहाँको छेउमा बस्नु"), new Rule("ja", "ne", "一緒に行ってあげ(?=て)", "उहाँसँगै जानु"),
            new Rule("ja", "ne", "倒れてい(?=ます|る|た|ました)", "लडिरहनु", "木|台風|ビル|看板|自転車|塀|花瓶"), new Rule("ja", "ne", "(?<!(?:とき|時|場合)は)いつでも(?=[^。、]{0,10}(?:呼|声|言っ|電話|連絡|聞|来て|来ます|どうぞ|大丈夫|いい|良い|相談|頼|行け|使|押|[おご](?:気軽|電話|連絡|相談|声)))", "जुनसुकै बेला"),
            new Rule("ja", "ne", "辛い(?=もの|物|食べ物|料理|カレー|味)", "पिरो"), new Rule("ja", "ne", "(?:燃える|可燃)(?:ゴミ|ごみ)", "जल्ने फोहोर"), new Rule("ja", "ne", "(?<=(?:明細|書類|証)を)見せて", "देखाउनु"),
            new Rule("ja", "ne", "(?<=(?:爪|つめ)[^。]{0,10})切ってきて", "काटेर आउनु"), new Rule("ja", "ne", "(?<=(?:爪|つめ)[^。]{0,10})切って(?!き)", "काट्नु"), new Rule("ja", "vi", "(?<=(?:爪|つめ)[^。]{0,10})切ってきて", "cắt rồi hãy đến"),
            new Rule("ja", "ne", "点眼", "आँखामा औषधि हाल्नु"), new Rule("ja", "ne", "(?<=^|[。、！!？?\\s])(?:あと|後|残り)はお願いします", "बाँकी काम तपाईंले गरिदिनुहोस्"),
            new Rule("ja", "vi", "(?<=^|[。、！!？?\\s])(?:あと|後)はお願いします", "phần còn lại nhờ bạn nhé"), new Rule("ja", "vi", "(?<=^|[。、！!？?\\s])(?:これ|こちら)をお願いします", "nhờ bạn cái này"),
            // 大きな声でゆっくり話してください was read as "in a low voice"
            new Rule("ja", "vi", "大きな声で(?=[^。]{0,8}(?:話|言|しゃべ|喋|呼|お願い))", "nói to"), new Rule("ja", "vi", "(?<=まで|そばで|近くで|ちゃんと|しっかり)見ていて(?=ください|下さい|ね)", "theo dõi bác ấy"),
            new Rule("ja", "vi", "吐いた(?:もの|物)", "chất nôn"), new Rule("ja", "vi", "(?<=^|[。、])動かさないで", "đừng di chuyển bác ấy"), new Rule("ja", "vi", "(?<=(?:冷まして|温めて)(?:から)?)出して", "mang ra"),
            new Rule("ja", "vi", "(?<=(?:ゴミ|ごみ)[はを](?:ちゃんと|きちんと)?)分けて", "phân loại"), new Rule("ja", "vi", "あっち(?=[にへ]行)", "đằng kia"),
            // 座ってもらってください: have the person do it; read as "please sit down", said to the helper
            new Rule("ja", "ne", "座って" + HAVE_THEM, "बस्न लगाउनु"), new Rule("ja", "vi", "座って" + HAVE_THEM, "bảo bác ấy ngồi xuống", NAMED), new Rule("ja", "ne", "待って" + HAVE_THEM, "पर्खन लगाउनु"),
            new Rule("ja", "vi", "(?:乗り)?移って" + HAVE_THEM, "nhờ bác ấy chuyển sang", NAMED),   // left out who moves
            new Rule("ja", "vi", "待って" + HAVE_THEM, "bảo bác ấy đợi", NAMED), new Rule("ja", "ne", "(?:お?着替えて|お?着替えをして)" + HAVE_THEM, "लुगा फेर्न लगाउनु"),
            new Rule("ja", "vi", "(?:お?着替えて|お?着替えをして)" + HAVE_THEM, "bảo bác ấy thay quần áo", NAMED), new Rule("ja", "ne", "書いて" + HAVE_THEM, "लेख्न लगाउनु"),
            new Rule("ja", "vi", "書いて" + HAVE_THEM, "bảo bác ấy viết", NAMED), new Rule("ja", "ne", "起きて" + HAVE_THEM, "उठ्न लगाउनु"), new Rule("ja", "vi", "起きて" + HAVE_THEM, "gọi bác ấy dậy", NAMED),
            new Rule("ja", "ne", "(?:横になって|寝て)" + HAVE_THEM, "सुत्न लगाउनु"), new Rule("ja", "vi", "(?:横になって|寝て)" + HAVE_THEM, "cho bác ấy nằm xuống", NAMED),
            new Rule("ja", "ne", "(?:立って|立ち上がって)" + HAVE_THEM, "उभिन लगाउनु"), new Rule("ja", "vi", "(?:立って|立ち上がって)" + HAVE_THEM, "bảo bác ấy đứng dậy", NAMED),
            new Rule("ja", "ne", "(?<!見に|手伝いに)来て" + HAVE_THEM, "आउन भन्नु"), new Rule("ja", "vi", "(?<!見に|手伝いに)来て" + HAVE_THEM, "bảo bác ấy đến", NAMED),
            new Rule("ja", "ne", "(?:(?<=風呂に|シャワーに)入って|入浴して|シャワーを浴びて)" + HAVE_THEM, "नुहाउन लगाउनु"), new Rule("ja", "vi", "(?:(?<=風呂に|シャワーに)入って|入浴して|シャワーを浴びて)" + HAVE_THEM, "cho bác ấy tắm", NAMED),
            new Rule("ja", "ne", "うがいを?して" + HAVE_THEM, "कुल्ला गर्न लगाउनु"), new Rule("ja", "vi", "うがいを?して" + HAVE_THEM, "bảo bác ấy súc miệng", NAMED),
            new Rule("ja", "ne", "(?:歯を(?:磨|みが)いて|歯磨きを?して)" + HAVE_THEM, "दाँत माझ्न लगाउनु"), new Rule("ja", "vi", "(?:歯を(?:磨|みが)いて|歯磨きを?して)" + HAVE_THEM, "bảo bác ấy đánh răng", NAMED),
            new Rule("ja", "ne", "脱いで" + HAVE_THEM, "फुकाल्न लगाउनु"), new Rule("ja", "vi", "脱いで" + HAVE_THEM, "bảo bác ấy cởi", NAMED), new Rule("ja", "ne", "履いて" + HAVE_THEM, "लगाउन भन्नु"),
            new Rule("ja", "vi", "履いて" + HAVE_THEM, "bảo bác ấy mang", NAMED), new Rule("ja", "ne", "手を洗って" + HAVE_THEM, "हात धुन लगाउनु"), new Rule("ja", "vi", "手を洗って" + HAVE_THEM, "bảo bác ấy rửa tay", NAMED),
            new Rule("ja", "ne", "帰って" + HAVE_THEM, "घर जान भन्नु"), new Rule("ja", "vi", "(?<!持って|連れて)帰って" + HAVE_THEM, "bảo bác ấy về", NAMED),
            // the nail clipper, not the cutting; 家賃について教えてください was read as "let me tell you about the rent"
            new Rule("ja", "ne", NAIL_CLIPPER, "नेलकटर"), new Rule("ja", "vi", NAIL_CLIPPER, "cái bấm móng tay"), new Rule("ja", "vi", "(?<=について)教えて(?:ください|下さい)", "cho tôi biết"),
            // the right hand (came out as teeth, as both hands), not 右手に見えます; the wet floor, not the feet; the bulb has gone
            new Rule("ja", "ne", "右手(?!に(?:見え|あり|あっ|ある|進|曲|向|は、))", "दायाँ हात"), new Rule("ja", "ne", "足元(?=が(?:濡れ|ぬれ|(?:滑|すべ)(?:る|り(?!ました))|つるつる|びしょ|ツルツル))", "भुइँ"), new Rule("ja", "vi", "足元(?=が(?:濡れ|ぬれ|(?:滑|すべ)(?:る|り(?!ました))|つるつる|びしょ|ツルツル))", "sàn nhà"),
            new Rule("ja", "vi", "電球が切れ", "bóng đèn bị cháy"), new Rule("ja", "vi", "入れ歯を(?:洗(?!浄)|あら)", "rửa răng giả"), new Rule("ja", "ne", "戻りましょうか", "फर्कौं"), new Rule("ja", "ne", "干してき(?=ます|て)", "सुकाएर आउनु"),
            new Rule("ja", "ne", "(?:もう少し|少し|ちょっと)?残れ(?=ますか|る[？?])", "अलिक बेर बस्न सक्नु"),
            // a charm (came out as a coffin), not to protect; the money sent home; warm water, not a warm country
            new Rule("ja", "ne", "仕送り(?=は|が|の|額)", "घर पठाउने पैसा"), new Rule("ja", "vi", "仕送り(?=は|が|の|額)", "tiền gửi về nhà"), new Rule("ja", "ne", "(?<!\\p{IsHan})お守り(?!し|いた|する)", "ताबिज"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!vùng )[Nn]ước ấm(?!\\p{L}| (?:quá|lắm|rồi)(?!\\p{L}))", "お湯"),
            // to fail an exam; cuộc thi trượt băng: a skating contest
            new Rule("vi", "ja", "(?<!\\p{L})[Tt]hi trượt(?!\\p{L}| (?:băng|tuyết|ván|patin|nước|cỏ|cát|tự do|nghệ thuật)(?!\\p{L}))", "試験に落ちる"), new Rule("ne", "ja", "भौ[ँं]तारि[^\\s।?!,]*", "歩き回る"),
            new Rule("ja", "ne", "もうすぐ(?=終わり)", "अब चाँडै"), new Rule("ja", "ne", "(?<=^(?:さっき|先ほど|今|いま|ついさっき)まで(?:は)?)ここにいました", "यहाँ हुनुहुन्थ्यो"),
            new Rule("ja", "ne", "足を(?:踏|ふ)まれ(?:ました|た)", "खुट्टा कुल्चियो"), new Rule("ja", "vi", "寒そう", "trông có vẻ bị lạnh"),
            new Rule("ja", "vi", "(?:違う|別の|ほかの|他の|間違えて他の)人の薬(?=を[^。]{0,6}(?:飲ませ|渡し)て(?:しま|い))", "nhầm thuốc của người khác"),
            new Rule("ja", "vi", "意識が(?:ありません|ない)(?!か|ので|と|時|とき|まま|人)", "bất tỉnh"), new Rule("ja", "vi", "(?<=^(?:あっち|あちら|そっち|そちら|向こう)[にへ])(?:持っていって|持って行って|運んで)", "mang đi"),
            new Rule("ja", "ne", "いつから(?:が|は)?(?:痛みますか|痛いですか|痛いの|痛むの|痛みがありますか)", "कहिलेदेखि दुखिरहेको छ"), new Rule("ja", "ne", "補聴器", "सुन्ने मेसिन"), new Rule("ja", "ne", "段差", "खुड्किलो"),
            new Rule("ja", "vi", "湯加減", "độ ấm của nước"), new Rule("ja", "vi", "ぬる(?:い|く|かっ)", "hơi nguội"), new Rule("ja", "ne", "ぬる(?:い|く|かっ)", "मनतातो"), new Rule("ja", "vi", "(?:眼鏡|めがね|メガネ)(?=は?どこ)", "kính"),
            new Rule("ja", "vi", "(?<![のたてだぐ\\p{IsHan}])(?:あとで|後で)(?=、?[^。、すし])", "lát nữa", "[ただ][。！!」]*\\s*$"), new Rule("ja", "vi", "目薬を(?:さ|差|点)(?=[しすせさそ])", "nhỏ thuốc mắt"), new Rule("ja", "vi", "目薬(?!を(?:さ|差|点)[しすせさそ])", "thuốc nhỏ mắt"),
            new Rule("ja", "vi", "(?<=[とがはも]|(?:目|傷|傷口|喉|のど|鼻)に)しみ(?=ます|る|て)", "xót", "汗|雨|味|水が|胸|心|歯|冷たい|食べ|飲"),
            // calls for help and care (2026-12-24): 脈がありません was "no blood vessels", 手をはさまないで "do not roll up your sleeve", 点滴が終わるまで "the drip as far as you can"
            new Rule("ja", "vi", "(?<!\\p{IsHan})脈(?=[がはも](?:とても|少し|ちょっと|かなり|だいぶ|すごく)?(?:弱|強|速|早|遅|あり|な|乱|止))", "mạch đập"), new Rule("ja", "vi", "泡を(?:吹|ふ)(?=[いきくか])", "sùi bọt mép"),
            new Rule("ja", "vi", "(?<!相)手を(?:はさ|挟)(?=[まみんむ])(?!んで(?:くだ|下|お))", "kẹp tay"), new Rule("ja", "vi", "袖(?=(?:を)通)", "tay áo"),
            new Rule("ja", "vi", "(?<=まで)入院(?=して)|入院(?=は[0-9０-９一二三四五六七八九十]+(?:日|週|か月))", "nhập viện"),
            new Rule("ja", "ne", "意識(?=[はが]あ(?:ります|る))", "होस"),
            // 明日の朝 came out as भोलिपहिले, भोलिपहिच्छेद, which are no words (public model, 2026-12-29)
            new Rule("ja", "ne", "明日の朝", "भोलि बिहान"),
            new Rule("ja", "ne", "(?<=[手指足腕]を)(?:はさ|挟)みました(?!か)", "च्यापियो"), new Rule("ja", "ne", "(?<=[手指足腕]を)(?:はさ|挟)んで(?=、|(?:けが|怪我|し(?:まい|まっ)|痛))", "च्यापिएर"),
            new Rule("ja", "ne", "(?<=[手指足腕]を)(?:はさ|挟)まないで(?:くだ|下)さい", "नच्याप्नुहोस्"), new Rule("ja", "ne", "(?<!相)手を(?:はさ|挟)ま(?=ないように)", "हात च्यापिनु"),
            new Rule("ja", "ne", "(?<=[がは])終わるまで(?=、|待|寝|動|ここ|そのまま)", "सकिन्जेलसम्म"), new Rule("ja", "ne", "食べ終わるまで", "खाइनसकेसम्म"),
            new Rule("ja", "ne", "呼ばれるまで", "बोलाउन्जेलसम्म"), new Rule("ja", "ne", "いいと言うまで", "हुन्छ नभनेसम्म"), new Rule("ja", "ne", "(?<=迎えに)来るまで", "नआएसम्म"),
            // 朝は何も食べないで来てください: "do not eat and come" (Nepali)
            new Rule("ja", "ne", "何も食べないで(?=、?(?:来|行|いらっしゃ|お越し))", "केही नखाईकन"),
            // 円座: the cushion with a hole, not sitting in a circle
            new Rule("ja", "ne", "円座(?!に(?:なっ|なり|なる|座|組)|で(?:座|話)|を(?:組|作))", "बीचमा प्वाल भएको गद्दी"),
            new Rule("ja", "vi", "円座(?!に(?:なっ|なり|なる|座|組)|で(?:座|話)|を(?:組|作))", "đệm tròn có lỗ"),
            // whose wife, whose daughter: read as the speaker's own (娘さんから電話 = "my daughter called")
            new Rule("ja", "vi", THEIR + "(?:奥さん|奥様)" + FAMILY_END, "vợ bác"), new Rule("ja", "vi", THEIR + "ご主人" + FAMILY_END, "chồng bác"),
            new Rule("ja", "vi", THEIR + "息子さん" + FAMILY_END, "con trai bác"), new Rule("ja", "vi", THEIR + "娘さん" + FAMILY_END, "con gái bác"),
            new Rule("ja", "vi", THEIR + "お孫さん" + FAMILY_END, "cháu của bác"),
            new Rule("ja", "vi", THEIR + "弟さん" + FAMILY_END, "em trai bác"), new Rule("ja", "vi", THEIR + "妹さん" + FAMILY_END, "em gái bác"),
            // 寒くないですか: asked of the person; read as a remark on the weather
            new Rule("ja", "vi", "(?:寒|さむ)くないですか", "có lạnh không ạ"), new Rule("ja", "vi", "(?<!\\p{IsHan})(?:暑|熱|あつ)くないですか", "có nóng không ạ"),
            new Rule("ja", "vi", "(?:苦|くる)しくないですか", "bác có khó chịu không"), new Rule("ja", "vi", "きつくないですか", "có chật không ạ"),
            // दाल भिजाउनुहोस्: soak the lentils, read as "wet"
            new Rule("ne", "ja", "(?<=" + BEANS + "(?:लाई)?\\s(?:राति\\s|रातभर\\s|बेलुका\\s|पहिले\\s|पानीमा\\s)?)भिजाउनु(?:होस्|होला|स्)", "水に浸してください"),
            new Rule("ne", "ja", "(?<=" + BEANS + "(?:लाई)?\\s(?:राति\\s|रातभर\\s|बेलुका\\s|पहिले\\s|पानीमा\\s)?)भिजा(?:एको|एका|इएको|एर)" + "(?![\\u0900-\\u0963\\u0966-\\u097F])", "水に浸した"),
            new Rule("ne", "ja", "(?<=" + NB + "पेट(?:मा|को)?\\s[^।]{0,12})जुका(?![\\u0900-\\u0963\\u0966-\\u097F])", "寄生虫"), new Rule("ne", "ja", "(?<=" + NB + "आँखा(?:मा|को)\\s[^।]{0,8})फुली(?![\\u0900-\\u0963\\u0966-\\u097F])", "白い濁り"),
            // bác đi được không ạ? asks whether he can walk; tôi không đi được: cannot come
            new Rule("vi", "ja", "(?<=(?:[Bb]ác|[ÔôO]ng|[Bb]à|[Cc]ụ) (?:có )?)đi được(?= (?:không|chưa)(?: ạ)?\\s*\\?)", "歩ける"),
            // सर, म्याम: the boss one speaks of; read as a husband, a mother, Sarah, a teacher. थापा सर is a name with its title, सर जेम्स a lord
            new Rule("ne", "ja", "(?:(?<=^|[।?!,]\\s?)|(?<=" + NB + "(?:" + BEFORE_BOSS + ")\\s))(?:सर|म्याम|म्याडम)(?=(?:लाई|ले|को|सँग|संग|बाट|कहाँ)(?![\\u0900-\\u0963\\u0966-\\u097F])|\\s+(?:" + BEFORE_VERB + "\\s+){0,4}(?:\\S*नु(?:हुन्छ|हुन्न|भयो|भएन|भएको|हुँदैछ|हुनेछ|हुँदैन))|\\s+(?:म|मैले|मलाई|मेरो)\\s[^।?!]{1,60}भन्नु(?:भयो|हुन्छ|भएको))", "上司"),
            // लड्नु is to fall and to fight. बुबा हिजो लड्नुभयो was read as 亡くなりました, बुबा लड्न सक्नुहुन्छ as 死んでしまうかもしれません, म हिजो लडेँ as 負けました
            new Rule("ne", "ja", "(?:(?<=^|[।!?]\\s?)लड्नुहोला|(?<=(?:नुहोस्|\\sछ|है)[।,!]?\\s)लड्नुहुन्छ)(?=(?:\\s+है)?\\s*(?:[।!.]|$))", "転びますよ"),
            new Rule("ne", "ja", NB + "झ[नण]्डै\\s+लड(?:ेँ|ें|िन्|े|्यो|ेको|ेका|ेकी|्नुभ(?:यो|एको|एकी))(?!" + NE_LETTER + ")", "転びそうになった", FIGHTS),
            new Rule("ne", "ja", FALLS + "(?<!झन्डै\\s)(?<!झण्डै\\s)लड(?:ेँ|ें|िन्|े|्यो|ेको(?!\\s+(?:वा\\s+\\S+\\s+|(?:कसैले|कसले|मैले|हामीले)\\s+(?:पनि\\s+)?)?(?:देख|भेट|फेला))|ेका|ेकी|ेछ|ेछन्|ेपछि)(?!" + NE_LETTER + ")", "転んだ", FIGHTS),
            new Rule("ne", "ja", FALLS_AGAIN + "लड्(?:नुहुन्छ|छ|छु|छन्|ला|लान्|न|नु|नुहोला|नबाट|नुअघि)(?!" + NE_LETTER + ")|" + NB + "लड्ने(?=\\s+(?:जोखिम|खतरा|सम्भावना|डर))|" + NB + "लड्नबाट(?=\\s+(?:जोगा|बचा|रोक))", "転ぶ", FIGHTS),
            new Rule("ne", "ja", "(?<=^|[।!?]\\s?|" + NB + "(?:बिस्तारै|फेरि|होसियार)\\s)नलड्नु(?:होस्|होला|स्)", "転ばないで", FIGHTS), new Rule("ne", "ja", NB + "नलड[िी](?:कन)?(?!" + NE_LETTER + ")", "転ばないように", FIGHTS),
            // लडेँ said without "I", with the place or the head: fell; read as 戦いました (public model, own sentences, 2026-12-31)
            new Rule("ne", "ja", "(?<=^|[।!?]\\s?)लड(?:ेँ|ें)(?=,?\\s+तर\\s+(?:टाउको|कहीँ|कतै|चोट|दुखेको))|(?<=" + NB + "(?:भर्याङमा|सिँढीमा|शौचालयमा|बाथरुममा|बाथरूममा|भुइँमा|बाटोमा)\\s)लड(?:ेँ|ें)(?!" + NE_LETTER + ")", "転んだ", FIGHTS),
            // Care words both models misread in own sentences (2026-12-31). जुलाब दिनुहोस् came out as "give me yoghurt", "breakfast", 下痢をさせないで;
            // not जुलाब लाग्यो (has diarrhoea)
            new Rule("ne", "ja", NB + "जुलाब(?=\\s+(?:न)?(?:दि|खुवा|खान|खाए|खाँ|लिनु|लिए)|को\\s+(?:औषधि|चक्की))", "下剤"),
            // नढल्किनुहोस् after a meal: 吐かないで, 消化させないで, 潰さないで. Not of leaning to one side
            new Rule("ne", "ja", "(?<=" + NB + "(?:खाएपछि|तुरुन्तै|घण्टासम्म|मिनेटसम्म|घण्टा|मिनेट)\\s(?:तुरुन्तै\\s)?)नढल्किनु(?:होस्|होला|स्)", "横にならないで", "तिर|अगाडि|पछाडि|कुर्सी|ह्वील"),
            // रोक्न जानुहोस्: go and stop them; read as "stand still", "go away"
            new Rule("ne", "ja", NB + "रोक्न\\s+जानु(?:होस्|होला|स्)", "止めに行く"),
            // सार्नुअघि ब्रेक लागेको छ कि छैन: read as "whether there is a break"
            new Rule("ne", "ja", NB + "ब्रेक(?=\\s+(?:लागेको|लगाएको|लाग्यो)\\s*(?:छ\\s+)?(?:कि|छैन|भनेर))", "ブレーキ", "टिभी|समाचार|खाजा"),
            new Rule("ne", "ja", NB + "(?:हातमुख|हात-मुख)(?=\\s+(?:धो|धु|पुछ|सफा))", "手と顔"),
            new Rule("ne", "ja", "(?<=" + NB + "कानले\\s(?:राम्रोसँग\\s|राम्ररी\\s|त्यति\\s)?)सुन्नुहुन्न(?!" + NE_LETTER + ")", "聞こえない"),
            new Rule("ne", "ja", NB + "मद्दत\\s+चाहिन्छ(?=\\s*(?:\\?|कि(?!" + NE_LETTER + ")))", "手伝いが必要"),
            // चिनी घट्छ after insulin or without food: the sugar in the blood; read as 砂糖が減ります
            new Rule("ne", "ja", "(?<=" + NB + "(?:खाए|खाँदा|खाएमा|बिहान|राति|उहाँको|अचानक)\\s)चिनी(?=\\s+(?:धेरै\\s+|निकै\\s+)?घट(?:्छ|्यो|ेको|्न\\s))", "血糖値", "चिया|कफी|दूध|डिब्बा|पसल|मूल्य|दाम"),
            // निद्रा नलागेमा: if you cannot sleep; read as 眠くなったら. निद्रा लाग्ने औषधि as 眠気を覚ます薬
            new Rule("ne", "ja", NB + "निद्रा\\s+(?:न(?:लागे|परे)(?:मा|को)?|नलाग्ने|नपर्ने|लाग्दैन|पर्दैन)(?!" + NE_LETTER + ")", "眠れない", "औषधि|दबाई|दवाई"),
            new Rule("ne", "ja", NB + "निद्रा\\s+(?:लागेन|परेन)(?!" + NE_LETTER + ")", "眠れなかった", "औषधि|दबाई|दवाई"),
            new Rule("ne", "ja", "(?<=" + NB + "(?:राति|राम्ररी|राम्रोसँग|राम्रो)\\s)निद्रा\\s+लाग्छ(?!" + NE_LETTER + ")", "眠れる", "औषधि|दबाई|दवाई"),
            new Rule("ne", "ja", NB + "निद्रा\\s+(?:लाग्ने|लगाउने)\\s+(?:औषधि|दबाई|दवाई)(?!" + NE_LETTER + ")", "睡眠薬"),
            new Rule("ne", "ja", "(?<=नुहोस्[।,!]?\\s)तातो\\s+छ(?=\\s*(?:[।!.]|$))", "熱いです"),
            // गुम्म: no air in the room; read as むせて, 散らかっています. गुम्म बस्नु is to sit without a word
            new Rule("ne", "ja", "(?<=" + NB + "(?:कोठा|यहाँ|भित्र)\\s(?:धेरै\\s|अलि\\s|एकदम\\s)?)गुम्म(?=\\s+(?:छ|भयो|भएको|हुन्छ)(?!" + NE_LETTER + "))|" + NB + "गुम्म(?=\\s+(?:छ|भयो|भए)[^।]{0,30}(?:निद्रा|झ्याल|हावा|पङ्खा|पंखा|एसी|गर्मी))", "蒸し暑い"),
            new Rule("ne", "ja", NB + "छाती\\s+पोल(?:्छ|्यो|्दै|्ने(?!\\s+समस्या)|ेको)" + REST, "胸やけがする"), new Rule("ne", "ja", NB + "(?:पेट|आमाशय)\\s+पोल(?:्छ|्यो|्दै|्ने|ेको)" + REST, "胃が焼けるように痛い"),
            new Rule("ne", "ja", "(?<=" + NB + "घाउ\\s)पोल(?:्छ|्यो|्दै|्ने|ेको)" + REST + "|(?<=" + NB + "छाला\\s)पोल(?:्छ|्दै)" + REST, "ヒリヒリする"), new Rule("ne", "ja", "(?<=" + NB + "छाला\\s)पोल(?:्यो|ेको)" + REST, "やけどする"), new Rule("vi", "ja", "(?<=kẻo )làm đổ(?!\\p{L})", "こぼす"),
            // भ्याउनु: to have time for, to make it; read as "was not called", "sold", "treat me"
            new Rule("ne", "ja", "(?<=" + NB + "(?:पुग्न|बस|रेल|ट्रेन|समयमा)\\s)भ्या(?:इन[ँं]?|इएन|एन|उनुभएन)(?!" + NE_LETTER + ")", "間に合わなかった"), new Rule("ne", "ja", NB + "भ्याइँदैन(?!" + NE_LETTER + ")", "間に合わない"),
            new Rule("ne", "ja", "(?<!" + NB + "(?:पुग्न|बस|रेल|ट्रेन|समयमा)\\s)" + NB + "भ्या(?:इन[ँं]?|इएन|एन|एको\\s+छैन|उनुभएन)(?!" + NE_LETTER + ")", "時間がなかった"), new Rule("ne", "ja", NB + "भ्या(?:उँदिन[ँं]?|उँदैन|उनुहुन्न)(?!" + NE_LETTER + ")", "時間がない"),
            new Rule("ne", "ja", NB + "भ्या(?:उँछ|उँछु|उनुहुन्छ|इन्छ|इयो|एँ)(?!" + NE_LETTER + ")", "間に合う"),
            new Rule("ne", "ja", NB + "(?:भिज्न\\s+नदिनु|नभिजाउनु)(?:होस्|होला|स्)", "濡らさないでください"),
            new Rule("ne", "ja", "(?<=" + NB + "औषधि\\s)फरक\\s+पर्(?:यो|\\u200dयो|ेछ|ेको)(?!" + NE_LETTER + ")", "違っていた"),
            new Rule("vi", "ja", "(?<=(?:[Qq]uên|[Nn]hớ) )cho (?:(?:bác|ông|bà|cụ|anh|chị|cô|chú|bé|bệnh nhân)(?: ấy| \\p{Lu}\\p{L}*)? )uống thuốc", "薬を飲ませる"),
            new Rule("vi", "ja", "(?<=(?:[Ôô]ng|[Bb]à|[Cc]ụ|[Bb]ác)(?: ấy)? (?:hơi |đã )?)lẫn(?=(?: (?:rồi|nặng|lắm|nhiều))*\\s*(?:[.!?,]|$))", "認知症がある"),
            // khỏi rồi: got well; read as 元気です, bao giờ thì khỏi? as 今何時に出発しますか. ra khỏi phòng: out of
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Bb]ác|[Ôô]ng|[Bb]à|[Cc]ụ|[Aa]nh|[Cc]hị|[Cc]ô|[Cc]hú|[Ee]m|[Cc]háu|[Cc]on|ấy|đã|sắp|sẽ|là|thì|có|không|[Cc]hưa|[Ss]ắp|bệnh|thương) )khỏi(?: ốm| bệnh)?(?= (?:chưa|rồi|hẳn|không|thôi|hoàn toàn|ạ)(?!\\p{L})|\\s*(?:[.!?,]|$))", "治る"),
            new Rule("vi", "ja", "(?:" + OPENS + "|(?<=, ))[Cc]ó (?:con|cháu|em|tôi) (?:ở )?đây(?=(?: (?:rồi|mà|nè|ạ|với (?:bà|ông|bác|cụ|mẹ|bố)))*\\s*(?:[.!,]|$))", "私がここにいます"),
            new Rule("vi", "ja", "(?<=(?:[Cc]on|[Cc]háu|[Ee]m|[Tt]ôi) (?:luôn |vẫn |sẽ )?)ở đây với (?:bà|ông|bác|cụ|mẹ|bố)(?=(?: (?:rồi|mà|nè|ạ|đây|nhé))*\\s*(?:[.!,]|$))", "そばにいます"),
            new Rule("vi", "ja", "(?<!\\p{L})[Ởở] (?:lại )?đây với (?:em|con|cháu|tôi|mình|chị|anh)(?=(?: (?:một lát|một lúc|chút))?(?: (?:nhé|nha|đi|ạ|nào))+\\s*(?:[.!,]|$))", "ここに一緒にいて"),
            new Rule("vi", "ja", "(?<!\\p{L})[Hh]ết sốt(?!\\p{L})", "熱が下がる"),
            new Rule("vi", "ja", "(?<!\\p{L})[Xx]in (?:được )?(?:thành thật )?chia buồn(?!\\p{L})|(?<=^|[.!?]\\s?)[Cc]hia buồn(?= (?:cùng|với)(?!\\p{L}))", "お悔やみ申し上げます"),
            // what is stuck on the skin or put in from behind; read as 鎮痛剤を塗る, 肛門の薬を処方する, 薬を注射する. thuốc đặt trên bàn: the medicine on the table
            new Rule("vi", "ja", "(?<!\\p{L})[Mm]iếng (?:dán )?giảm đau(?!\\p{L})|(?<!\\p{L})[Cc]ao dán(?!\\p{L})", "湿布"), new Rule("vi", "ja", "(?<!\\p{L})[Dd]án cao(?!\\p{L}| (?:lên|hơn|quá|thêm|su|dán)(?!\\p{L}))", "湿布を貼る"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]ặt|[Nn]hét) thuốc (?:đặt |đạn |vào )?hậu môn(?!\\p{L})", "座薬を入れる"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:đặt|nhét) )[Tt]huốc đặt hậu môn(?!\\p{L})|(?<!\\p{L})[Vv]iên đặt(?= (?:hậu môn|hạ sốt|chưa|rồi|không|nhé|ạ)(?!\\p{L})|\\s*(?:[.!?,]|$))", "座薬"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt]hả lỏng(?!\\p{L}| (?:tâm trạng|tinh thần|quản lý|kỷ luật|kiểm soát|chính sách|hơn)(?!\\p{L}))", "力を抜く"),
            new Rule("ne", "ja", NB + "समवेदना(?!" + NE_LETTER + ")", "お悔やみ"), new Rule("ne", "ja", NB + "(?:स्याबास|श्याबास|शाबास|साबास)(?!" + NE_LETTER + ")", "よくできました"),
            new Rule("ne", "ja", "(?<=^|[।!?]\\s?)(?:मैले\\s+)?दुखा(?:एँ|एं|एको|इदिएँ|इदिएको)(?=मा(?!" + NE_LETTER + ")|(?!" + NE_LETTER + "))", "痛くした"),
            // सन्चो होस्: get well; read as お誕生
            new Rule("ne", "ja", NB + "सन्चो(?=\\s+(?:होस्|हुनुहोस्|हुनुस्|हुनुहोला)(?!" + NE_LETTER + "))", "元気"),
            // कुरा मान्नुहुन्न: does not do as he is told; read as 言うことを聞いてはいけません
            new Rule("ne", "ja", NB + "कुरा\\s+मान्(?:नुहुन्न|नुभएन|दैन|दैनन्|दिनन्)(?!" + NE_LETTER + ")", "言うことを聞かない"), new Rule("ne", "ja", NB + "कुरा\\s+मान्नु(?:होस्|स्)", "言うことを聞いてください"),
            new Rule("ne", "ja", "(?<=(?:^|[।!?]\\s?)(?:उहाँ|बिरामी|हजुरआमा|हजुरबुबा|आमा|बुबा)\\s)मान्(?:नुहुन्न|नुभएन)(?!" + NE_LETTER + ")|(?<=(?:खान|पिउन|नुहाउन|सुत्न|उठ्न|जान|आउन|लगाउन|गर्न)\\s)(?:मान्दै\\s)?मान्नुहुन्न(?!" + NE_LETTER + ")", "嫌がる"), new Rule("ne", "ja", "(?<=(?:खान|पिउन|नुहाउन|सुत्न|उठ्न|जान|आउन|लगाउन|गर्न)\\s)(?:मान्दै\\s)?मान्नुभएन(?!" + NE_LETTER + ")", "嫌がった"),
            new Rule("ne", "ja", NB + "पोल्ने(?=\\s(?:चिया|पानी|खाना|सुप|झोल|भात|दूध))", "やけどするほど熱い"),
            new Rule("ne", "ja", "(?<!(?:सफलता|सफलताको|जीवनको|प्रगतिको|उन्नतिको|विकासको)\\s)" + NB + "खुड्किलो(?!\\s+भर्याङ)", "段差"), new Rule("ne", "ja", NB + "खुड्किलो\\s+भर्याङ", "脚立"), new Rule("ne", "ja", "(?:(?<=^|[।!?]\\s?)|(?<=" + NB + "(?:हात|मुख|जिब्रो|खुट्टा|औँला|औंला)\\s))पोल्ला(?!" + NE_LETTER + ")", "やけどします"),
            // पञ्जा खै?: where are the gloves; read as "how are the gloves"
            new Rule("ne", "ja", "(?<=[\\u0900-\\u097F]\\s)(?<!(?:ने|छ|छैन|थाहा|के|कसरी)\\s)खै(?=\\s*(?:[।?!.]|$))", "どこですか"),
            new Rule("vi", "ja", "(?<=(?:này|đó|ấy|kia) (?:thì |phải )?)làm thế nào(?!\\p{L})", "どうやる"),
            // Chị ơi, Cô ơi: "excuse me"; read as a sister, an uncle and "thank you"
            new Rule("vi", "ja", "(?<!\\p{L}|[Cc]ác |(?:[Cc]hị|[Ee]m|[Cc]ô|[Bb]ạn|[Cc]háu|[Bb]ác|[Bb]à) \\p{Lu}\\p{Ll}{0,6} )(?:[Aa]nh chị|[Cc]hị|[Aa]nh|[Cc]ô|[Cc]hú|[Bb]ác|[Dd]ì|[Cc]ậu|[Bb]ạn|[Ss]ếp) ơi(?!\\p{L})", "すみません"),   // not chị Mai Anh ơi
            new Rule("vi", "ja", "(?<!\\p{L}|[Cc]ác |[Aa]nh |[Cc]hị |[Bb]à )(?:[Ee]m|[Cc]on|[Cc]háu) ơi(?!\\p{L})", "ねえ"),
            // said on their own, read word by word: A lô as "A アル ロ", Không có gì as 何もありませんでした, Thế à as さて, Bó tay as リストカット, Lẹ lên as a fart
            new Rule("vi", "ja", "(?<!\\p{L})[Aa] ?l[ôo](?!\\p{L}| \\p{Lu}\\p{L}* là(?!\\p{L}))", "もしもし"),
            new Rule("vi", "ja", OPENS + "[Kk]hông có (?:gì|chi)(?: đâu)?(?=,? (?:chỉ|tại) )", "何でもありません"),
            new Rule("vi", "ja", OPENS + "(?:[Kk]hông có (?:gì|chi)(?: đâu)?|[Cc]ó (?:gì|chi) đâu)(?! à|,? (?:chỉ|tại) )" + ALONE + "(?![^.!,]*\\?)", "いいえ、大丈夫です"),
            new Rule("vi", "ja", HEAD + "(?<![Dd]ạ )[Ổổ]n" + ALONE, "大丈夫です"),
            new Rule("vi", "ja", HEAD + "(?:[Tt]hế|[Vv]ậy)(?: sao| hả| à| ạ)+(?=\\s*(?:[.!?…]|$))", "そうなんですか"),
            new Rule("vi", "ja", HEAD + "(?:[Mm]ấy giờ rồi|[Bb]ây giờ (?:là )?mấy giờ(?: rồi)?)" + ALONE, "何時ですか"),
            new Rule("vi", "ja", HEAD + "[Cc]hứ sao(?: nữa)?" + ALONE, "もちろんです"),
            new Rule("vi", "ja", HEAD + "(?:[Kk]ệ (?:đi|nó(?: đi)?|họ)|[Tt]hôi kệ)" + ALONE, "気にしないで"),
            new Rule("vi", "ja", HEAD + "[Hh]èn (?:chi|gì)(?!\\p{L})", "だからですね"),
            // not Ông ấy ngã, chết rồi (he fell and died), Không, chết rồi
            new Rule("vi", "ja", "(?<=^|^\\P{L}|[.!?] |(?:^|[.!?] )(?:[Ồồ]|[Àà]|[Oo]h|[Ôô]i|[Úú]i|[Áá]|[Tt]hôi),? |ơi,? )" + "(?:[Cc]hết (?:rồi|chưa|thật)|[Tt]hôi chết(?: rồi)?|[Cc]hết(?=,))(?=\\s*[.!,])", "しまった"),
            new Rule("vi", "ja", HEAD + "[Xx]ong (?:ngay|liền)(?: đây)?" + ALONE, "すぐ終わります"),
            new Rule("vi", "ja", HEAD + "[Đđ]ỡ (?:cho (?:em|tôi|cháu|con|mình) )?quá" + ALONE, "助かります"),
            new Rule("vi", "ja", "(?:" + HEAD + "|(?<=(?<!\\p{L})(?:[Vv]ậy|[Tt]hế|[Tt]hôi) ))[Nn]hờ (?:anh|chị|bạn|cô|chú|bác|em|mọi người|các (?:anh|chị|bạn))(?=(?: (?:nhé|nha|nhá|đấy|ạ|vậy|với))+\\s*(?:[.!,]|$))", "お願いします"),
            new Rule("vi", "ja", HEAD + "[Cc]ó điện thoại(?=(?: (?:ạ|kìa|nè|này|đấy|gọi|của (?:anh|chị|cô|chú|bác|ông|bà|em|sếp)))*\\s*(?:[.!,]|$))", "電話です"),
            new Rule("vi", "ja", "(?<=(?:nay|nãy giờ|[Aa]nh|[Cc]hị|[Bb]ác|[Cc]ô|[Cc]hú|[Bb]ạn|[Mm]ọi người) )vất vả (?:rồi|quá)" + ALONE, "お疲れさまでした"),
            // said to the guest: not lễ chào mừng (a ceremony), chào mừng họ (them)
            new Rule("vi", "ja", "(?<=^|^\\P{L}|[.!?,\"] |[Xx]in |[Dd]ạ |[Vv]à )[Cc]hào mừng(?=\\s*(?:[.!?,…\"]|$)| (?:anh|chị|em|cô|chú|bác|ông|bà|bạn|cháu|con|các|mọi người|quý|hai|cả|tất cả|đến|tới|trở lại|trở về|quay lại|đã|\\p{Lu}))", "ようこそ"),
            new Rule("vi", "ja", "(?<=(?:[Nn]ếu|[Mm]uốn)[^.!?]{0,40} cứ )tự nhiên(?=(?: (?:ạ|nhé|nha|nhá|đi))*\\s*(?:[.!,]|$))", "ご自由に"),
            new Rule("vi", "ja", "(?<!(?:[Nn]ếu|[Mm]uốn)[^.!?]{0,40} cứ )(?<=(?:[Cc]ứ|[Mm]ời|[Mm]ời (?:anh|chị|bác|cô|chú|bạn)) )tự nhiên(?=(?: (?:ạ|nhé|nha|nhá|đi|như ở nhà))*\\s*(?:[.!,]|$))", "ごゆっくり"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:[Gg]iữ|[Nn]ắm|[Bb]uộc|[Bb]ám|[Cc]ầm|[Vv]ặn|[Cc]ột|[Kk]hóa|[Dd]án|[Vv]ịn|[Đđ]óng)[^.!?,]{0,20} )[Cc]ho chắc(?: ăn| chắn)?(?!\\p{L}| (?:tay|bụng))", "念のため"),
            new Rule("vi", "ja", "(?<=(?:[Đđ]ừng|không|chẳng|chớ) )để bụng(?!\\p{L}| (?:đói|no|rỗng|trống))", "気にする"),
            new Rule("vi", "ja", "(?<!\\p{L})[Bb]ó tay(?=(?: (?:rồi|luôn|thôi|thật|với))*\\s*(?:[.!,]|$)|(?: \\p{L}+)? trước(?! (?:đã|rồi|nhé|nha|khi|đi)|\\s*(?:[.!?,]|$)))", "お手上げ"),
            new Rule("vi", "ja", "(?<!\\p{L})nhẹ cả người(?!\\p{L})", "ほっとする"),
            new Rule("vi", "ja", "(?<=(?:[Đđ]ừng|[Kk]hông (?:cần|phải|nên)|[Kk]hỏi) (?:có |phải )?)sốt ruột(?!\\p{L})", "焦る"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<!(?:[Đđ]ừng|[Kk]hông (?:cần|phải|nên)|[Kk]hỏi) (?:có |phải )?)sốt ruột(?!\\p{L})", "落ち着かない"),
            new Rule("vi", "ja", "(?<!\\p{L})ấm ức(?!\\p{L})", "悔しい"),
            new Rule("vi", "ja", "(?<=^|[.!?,] |ơi |(?:[Dd]ạ|[Vv]âng|[Xx]in|[Vv]ui lòng|[Hh]ãy|[Ll]àm ơn|[Cc]ứ|[Aa]nh|[Cc]hị|[Cc]ô|[Cc]hú|[Bb]ác|[Ôô]ng|[Bb]à|[Bb]ạn|[Kk]hách) )[Gg]iữ máy(?=(?: (?:nhé|nha|ạ|giúp|một|chút|chờ|đợi))|\\s*(?:[.!,]|$))", "電話を切らずにお待ちください"),
            new Rule("vi", "ja", "(?<=(?:[Tt]ôi|[Ee]m|[Cc]háu|[Bb]ác|[Bb]à|[Ôô]ng|[Cc]ụ|[Cc]on|[Cc]hị|[Aa]nh|[Cc]ô|[Cc]hú|[Mm]ình|ăn) (?:đã |thấy |cũng )?)no(?: căng(?: bụng)?)?(?= (?:quá|rồi|lắm|chưa)(?!\\p{L}))", "お腹いっぱい"),
            new Rule("vi", "ja", "(?<=(?:[Cc]ơm|[Mm]ón|[Tt]huốc|[Cc]anh|[Cc]háo|[Pp]hở|[Ss]úp|[Tt]rà|ăn|uống|[Cc]à phê|[Bb]ánh|[Ss]ữa)[^.!?,]{0,16} )dở(?= (?:quá|lắm|thật|tệ|ghê|ẹc)(?!\\p{L}))", "まずい"),
            new Rule("vi", "ja", HEAD + "[Ấấ]m áp(?= (?:quá|thật|ghê|lắm)(?!\\p{L}))", "暖かい"),
            new Rule("vi", "ja", "(?<!\\p{L})nước lọc(?!\\p{L})", "水"),
            new Rule("vi", "ja", "(?<!\\p{L})[Tt]ính tiền(?=(?: (?:giúp|cho|đi|ạ|nhé|nha|với|luôn|xong|chưa|rồi|riêng|chung|bàn|ở đâu|hộ))|\\s*(?:[.!?,]|$))", "お会計"),
            new Rule("vi", "ja", "(?<!\\p{L})hóa đơn đỏ(?!\\p{L})", "領収書"),
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ếm (?:đến|tới) (?:ba|3),? (?:thì|là|rồi)(?!\\p{L})", "3つ数えたら"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]i )?(?:[Tt]è|[Tt]iểu|[Đđ]ái) ra (?:giường|ga|nệm|đệm|chăn)(?!\\p{L})", "ベッドでおしっこをする"), new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]i )?(?:[Tt]è|[Tt]iểu|[Đđ]ái) ra (?:quần|tã|bỉm)(?!\\p{L})", "おしっこを漏らす"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:[Đđ]i )?(?:ngoài|cầu|tiêu|ị|ỉa) ra (?:quần|giường|tã|bỉm)(?!\\p{L})", "便を漏らす"), new Rule("vi", "ja", "(?<!\\p{L}|bị )(?<!(?:[Bb]uồn|[Mm]ắc) )(?<!(?:[Đđ]ừng|[Đđ]ừng có) (?=đi ngoài (?:đó|đấy)(?!\\p{L})))[Đđ]i ngoài(?! (?:ra|" + SourceWords.OUTSIDE + "|(?:đó|đấy)(?![^.!?]*(?<!\\p{L})(?:tã|bỉm)(?!\\p{L})))(?!\\p{L}))(?!\\p{L})", "便が出る"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:rơi |bắn |dính )?vào mắt(?= rồi|\\s*[.!?,]|\\s*$)", "目に入る", "(?<!\\p{L})(?:[Nn]hìn|[Nn]gó|[Ll]iếc|[Nn]hỏ|[Tt]ra|[Bb]ôi|[Tt]hoa|[Xx]ịt|[Cc]hườm|[Đđ]ắp|[Rr]ọi|[Cc]hiếu|[Ss]oi|[Đđ]ánh|[Đđ]ấm|[Cc]học|[Cc]ho thuốc)(?!\\p{L})"),   // not looking into the eyes, not eye drops
            new Rule("vi", "ja", HEAD + "(?:(?:[Cc]ó )?(?:[Mm]ất )?)[Ll]âu (?:lắm )?không" + ALONE, "時間がかかりますか"), new Rule("vi", "ja", HEAD + "(?:[Đđ]ã )?[Ll]âu chưa" + ALONE, "もう長いですか"),
            new Rule("vi", "ja", HEAD + "(?:[Pp]hải )?(?:[Cc]hờ|[Đđ]ợi) (?:có )?lâu không" + ALONE, "長く待ちますか"), new Rule("vi", "ja", "(?:(?<=^)|(?<=[.!?,]\\s)|(?<=(?:[Hh]ãy|[Xx]in|[Ll]àm ơn|[Cc]ứ) ))" + IN_PEACE, "そっとしておいてください"),
            new Rule("vi", "ja", "(?<=[^.!?,\\s]\\s)(?<!(?:[Hh]ãy|[Xx]in|[Ll]àm ơn|[Cc]ứ|không|chẳng|đừng|chưa|chịu) )" + IN_PEACE, "そっとしておく"),
            new Rule("vi", "ja", "(?<!\\p{L})nhổ (?:hết )?(?:thuốc|viên thuốc)(?: hết)? ra(?!\\p{L})", "薬を吐き出す"), new Rule("vi", "ja", "(?<!\\p{L})(?:không|chẳng|chả) muốn làm gì(?: cả| hết)?(?= nữa| ạ|\\s*[.!?,]|\\s*$)", "何もしたくない"),
            new Rule("vi", "ja", "(?<=muốn thêm )đá(?!\\p{L})", "氷"), new Rule("vi", "ja", "(?<!\\p{L})(?:mang|đi|xỏ) (?:vớ|tất)(?!\\p{L}| (?:cả|nhiên|yếu|bật|thảy))", "靴下を履く"),
            // whose son, whose daughter: con trai bà khi nào đến? was read as 娘さんはいつ来ますか, con rể bà as お嫁さん
            new Rule("vi", "ja", CHILD + "[Cc]on trai" + YOURS, "息子さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on trai" + I_MY, "息子"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on trai" + EM_MY, "私の息子", NOT_EM),
            new Rule("vi", "ja", CHILD + "[Cc]on gái" + YOURS, "娘さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on gái" + I_MY, "娘"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on gái" + EM_MY, "私の娘", NOT_EM),
            new Rule("vi", "ja", CHILD + "[Cc]on trai (?:cả|lớn|đầu|trưởng)" + YOURS, "長男さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on trai (?:cả|lớn|đầu|trưởng)" + MINE, "長男"),
            new Rule("vi", "ja", CHILD + "[Cc]on gái (?:cả|lớn|đầu)" + YOURS, "上の娘さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on gái (?:cả|lớn|đầu)" + MINE, "上の娘"),
            new Rule("vi", "ja", CHILD + "[Cc]on trai út" + YOURS, "末の息子さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on trai út" + MINE, "末の息子"),
            new Rule("vi", "ja", CHILD + "[Cc]on gái út" + YOURS, "末の娘さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on gái út" + MINE, "末の娘"),
            new Rule("vi", "ja", "(?<!\\p{L})sinh em bé(?!\\p{L})", "赤ちゃんを産む"),
            new Rule("vi", "ja", CHILD + "[Cc]háu trai" + AN_ELDER_S, "お孫さん"),
            new Rule("vi", "ja", CHILD + "[Cc]háu gái" + AN_ELDER_S, "お孫さん（女の子）"),
            new Rule("vi", "ja", CHILD + "[Cc]on dâu" + YOURS, "お嫁さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on dâu" + MINE, "嫁"),
            new Rule("vi", "ja", CHILD + "[Cc]on rể" + YOURS, "お婿さん"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]on rể" + MINE, "婿"),
            new Rule("vi", "ja", "(?<!\\p{L})(?<![Cc]húng )(?:[Cc]háu(?= (?:của )?(?:ông|bà|cụ|bác) (?:khi nào|bao giờ|mấy giờ|hôm nay|ngày mai|gọi|đến|tới|có (?:đến|tới|gọi)|sắp|vừa|đã|sẽ|đang)(?!\\p{L}))|(?<=[Kk]hi nào )cháu(?= (?:của )?(?:ông|bà|cụ|bác) (?:đến|tới|gọi|về)(?!\\p{L}))|(?<=[Hh]ôm nay )cháu(?= của (?:ông|bà|cụ|bác) )|(?<=(?:[Ôô]ng|[Bb]à|[Cc]ụ|[Bb]ác) có (?:mấy|bao nhiêu) )(?:đứa |người )?cháu(?!\\p{L}))", "お孫さん"),
            new Rule("vi", "ja", "(?:(?<=^)|(?<=[.!?,]\\s))[Cc]háu (?:của )?(?:ông|bà|cụ|bác)(?= (?:dễ thương|xinh|giỏi|ngoan|lớn|cao|đáng yêu|học|làm|mấy|bao nhiêu|có khỏe|sống|ở)(?!\\p{L}))", "お孫さん"),
            // nhớ con trai lắm: misses him; read as 覚えています. Not còn nhớ tôi không: do you remember me
            new Rule("vi", "ja", "(?<!\\p{L}|còn |không |chẳng |chưa |hãy |luôn )[Nn]hớ(?= (?:con|các con|cháu|các cháu|mẹ|bố|ba|má|chồng|vợ|em|anh|chị|bà|ông|bạn|mọi người)(?!\\p{L})[^.!?,]* (?:lắm|quá|ghê|nhiều|da diết|vô cùng)(?!\\p{L}))", "会いたい"),
            new Rule("vi", "ja", "(?<!\\p{L}|còn |không |chẳng |chưa |hãy |luôn )[Nn]hớ(?= (?:gia đình|quê|quê hương|nhà)(?!\\p{L}))", "恋しい"),
            // em mời chị ăn tối nhé: I am treating you
            new Rule("vi", "ja", "(?<=(?:[Ee]m|[Tt]ôi|[Aa]nh|[Cc]hị|[Mm]ình) )mời(?= (?:em|anh|chị|bạn|cậu|mọi người)(?: đi)? (?:ăn|uống|cà phê)(?!\\p{L})[^.!?]* (?:nhé|nha)(?!\\p{L}))", "ごちそうする"),
            new Rule("vi", "ja", "(?:(?<=^)|(?<=[.!?,]\\s))[Đđ]ể đó(?: đi| nhé| nha| ạ)*(?=\\s*[.!?,]|\\s*$)", "そのまま置いておいてください"),
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]út thuốc(?!\\p{L})", "薬を口に入れる"),
            new Rule("ne", "ja", "(?<=(?:औषधि|दबाई|दबाइ|नुन|चिनी|तेल|मसला|भात|खाना|झोल|पानी)\\s)धेरै\\s+भयो(?=\\s*(?:[।.!?,]|$))", "多すぎます"),
            new Rule("vi", "ja", "(?<!\\p{L})dở tay(?!\\p{L})", "手が離せない"), new Rule("vi", "ja", "(?<!\\p{L})(?:(?:mắc|buồn) đi (?:vệ sinh|toilet|nhà vệ sinh)(?!\\p{L})|muốn đi (?:vệ sinh|toilet|nhà vệ sinh)(?= không(?: ạ)?\\s*\\?))", "トイレに行きたい"),
            new Rule("vi", "ja", "(?<!\\p{L}|[Ss]ắp )[Nn]guội(?: mất| hết| ngắt)? rồi(?= ạ|\\s*[,.!]|\\s*$)", "冷めてしまいました"), new Rule("vi", "ja", "(?<!\\p{L}|[Đđ]ể |đợi |chờ |cho )[Nn]guội(?= (?:rồi|mất|hết)(?!\\p{L}))(?!(?: mất| hết)? rồi(?: ạ|\\s*[,.!]|\\s*$))", "冷めた"), new Rule("vi", "ja", "(?<!\\p{L})[Nn]guội ngắt(?!\\p{L}| rồi)", "冷めきっている"),
            new Rule("vi", "ja", "(?:(?<=^)|(?<=[.!?]\\s))(?:Trời )?[Ss]áng rồi(?= ạ|\\s*[,.!])", "朝ですよ"), new Rule("vi", "ja", "(?<!\\p{L})[Cc]úi (?:người(?: xuống)?|xuống|gập người)(?!\\p{L})", "前にかがむ"), new Rule("vi", "ja", "(?<!\\p{L})tháo răng(?: giả)?(?!\\p{L})", "入れ歯を外す"),
            new Rule("vi", "ja", "(?<!\\p{L})(?:đeo|lắp|gắn) răng(?: giả)?(?!\\p{L})", "入れ歯をつける"),
            new Rule("vi", "ja", "(?<!\\p{L})[Đđ]ếm (?:đến|tới) (?:ba|3)(?!\\p{L}| (?:mươi|trăm|nghìn|ngàn|\\d)|,? (?:thì|là|rồi)(?!\\p{L}))", "3つ数える"),
            new Rule("vi", "ja", "(?<=(?:[Ee]m|[Tt]ôi|[Cc]háu|[Cc]on) (?:bị |đã |lại )?)nhầm(?=(?: (?:rồi|mất|ạ))*\\s*(?:[.!,]|$))", "間違えました"),
            new Rule("vi", "ja", "(?<=(?:[Ee]m|[Tt]ôi|[Cc]háu|[Cc]on) )đi đây(?! đó)" + ALONE, "もう行きます"),
            // em về trước nhé, em xin phép về: said when leaving work; read as "you may go home"
            new Rule("vi", "ja", "(?<=(?<!\\p{L}|[Cc]ó lẽ |[Cc]hắc |[Nn]ếu |[Kk]hi )(?:[Ee]m|[Cc]háu|[Cc]on|[Tt]ôi) )(?:xin )?về (?:trước|đây)" + LEAVES
                    + "|(?<=(?:^|[.!?,] |(?:[Tt]hôi|[Dd]ạ|[Vv]âng|[Vv]ậy|[Tt]hế|[Gg]iờ|rồi|ơi|ạ) )(?:[Ee]m|[Cc]háu|[Cc]on|[Tt]ôi) )về (?:nhé|nha|nhá)" + LEAVES + "|(?<!\\p{L})xin phép (?:được )?về(?: trước)?" + LEAVES, "お先に失礼します"),
            new Rule("vi", "ja", "(?<!\\p{L})[Nn]hổ(?= (?:đi|vào)(?!\\p{L}))", "吐き出す"),
            new Rule("vi", "ja", "(?<!(?:kiểm|điều|thanh|khám) )(?<!\\p{L})[Tt]ra(?= (?:giúp |giùm |hộ )?(?:em |cháu |tôi |mình )?(?:số|chuyến|địa chỉ|đường|từ|nghĩa|lịch|mạng|trên mạng|bản đồ|thông tin|tuyến)(?!\\p{L}))", "調べる"),
            // ủy ban: the town office where one goes, not a committee; tựa lưng: the back of the chair, not "to lean"
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:[Ởở]|[Tt]ại|[Rr]a|[Ll]ên|[Đđ]ến|[Tt]ới|[Đđ]i|[Qq]ua|[Tt]ừ|[Tt]rên) )[Ủủ]y ban(?!\\p{L}| (?:quản|châu|quốc))", "役所"),
            new Rule("vi", "ja", "(?<=(?<!\\p{L})(?:độ căng|phần|của|[Hh]ạ|[Nn]âng|[Nn]gả|[Dd]ựng|[Cc]hỉnh) )tựa lưng(?!\\p{L})", "背もたれ"),
            // xuống giường: out of bed; nằm / ngồi / đặt cụ xuống giường: onto the bed
            new Rule("vi", "ja", "(?<!(?:[Nn]ằm|[Nn]gồi|[Đđ]ặt|[Cc]hống|[Qq]uỳ|[Rr]ơi|[Rr]ớt|[Nn]gã|[Tt]é|[Gg]ục|[Nn]gả|[Tt]hả|[Nn]ém|[Vv]ứt|[Qq]uăng|[Đđ]ổ|[Gg]ieo|[Bb]uông|[Ll]ăn|[Đđ]è|[Ấấ]n|[Đđ]ẩy|[Kk]éo|[Tt]rải|[Úú]p|[Nn]hảy|[Tt]ựa|[Dd]ựa|[Hh]ạ (?:người|lưng|đầu|mông))[^.!?,;]{0,24} )(?<!\\p{L})[Xx]uống (?:khỏi )?giường(?!\\p{L})", "ベッドから降りる"),
            new Rule("ne", "ja", NB + "कराइरह" + REST, "叫んでいる"),   // read as crying
            // भात बसाल्नु: to put the rice on; elsewhere to seat somebody
            new Rule("ne", "ja", NB + "भात\\s+बसाल" + REST, "ご飯を炊く"), new Rule("ne", "ja", NB + "दाल\\s+बसाल" + REST, "ダルを火にかける"),
            // जुवा: gambling, and the yoke of the oxen
            // ग्यासको गन्ध alone was read as another smell; चिलाएको छैन as かいません
            new Rule("ne", "ja", NB + "ग्यासको\\s+गन्ध" + CASE, "ガスのにおい"), new Rule("ne", "ja", NB + "चिलाएको\\s+छैन(?![\\u0900-\\u0963])", "かゆくない"),
            new Rule("ne", "ja", NB + "जुवा" + CASE, "賭け事", "गोरु|नार्न|नारे|हलो"), new Rule("ne", "ja", NB + "जुवा(?=मा\\s+(?:गोरु|नार))", "くびき"),
            // टीका on the forehead is a ティカ; against an illness it is the vaccine
            new Rule("ne", "ja", "(?<=(?:दादुरा|कोरोना|कोभिड|फ्लु|फ्लू|इन्फ्लुएन्जा|टिटानस|टाइफाइड|हेपाटाइटिस|निमोनिया|रेबिज|पोलियो|रुबेला|धनुष्टङ्कार)(?:को|\\sविरुद्धको|\\sविरुद्ध)?\\s)(?:टीका|टिका)(?![\\u0900-\\u0963\\u0966-\\u097F])", "ワクチン"),
            new Rule("ne", "ja", "(?<=(?:सोबा|रोमेन|रामेन|उदोन|उडोन|सोमेन|थुक्पामा)\\s)चाउचाउ" + CASE, "麺"),   // elsewhere the instant noodles
    };

    /** 足がつりました, 足がよくつる, 足がつって; not 足がつるつる (smooth) */
    private static Rule cramp(String src, String tgt, String part, String word, int form) {
        String[] end = {"(?:りました|った(?!ら))", "(?:って|ったら)", "(?:ります|る(?!つる)|りそう|りやす)"}, verb = {"बाउँडियो", "बाउँडिएर", "बाउँडिन्छ"};
        return new Rule(src, tgt, part + "(?:よく|急に|また|すぐ)?(?:つ|攣)" + end[form], word + " " + verb[form]);
    }

    /** {@code terms} and the hints for the fixed expressions and the everyday words ({@link HintWords}) of {@code text};
     *  {@code terms} itself when there is none. */
    public static List<Glossary.Term> add(String src, String tgt, String text, List<Glossary.Term> terms) {
        return UserGlossary.first(src, tgt, text,   // the user's own words win over every other hint
                MagiTerms.pick("hints", () -> HintWords.add(src, tgt, text, PersonNames.add(src, tgt, text, addFixed(src, tgt, text, HintSkip.filter(src, tgt, text, terms)))),
                        terms, src, tgt, text));
    }

    private static String digits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) b.append(Character.digit(s.charAt(i), 10));
        return b.toString();
    }

    /** the hints of the rules written here alone, which nothing in Settings changes (SharedHints) */
    static List<Glossary.Term> own(String src, String tgt, String text) {
        List<Glossary.Term> out = addFixed(src, tgt, text, null);
        return out == null ? new ArrayList<>() : out;
    }

    private static List<Glossary.Term> addFixed(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.fixedTerms", "true"))) return terms;
        if (src.equals("vi")) text = Normalizer.normalize(text, Normalizer.Form.NFC);   // họ in two characters is not "ho"
        ViNames.Unnamed bare = src.equals("vi") ? ViNames.unnamed(text) : null;
        List<Glossary.Term> out = null;
        for (Rule[] rules : new Rule[][]{RULES, More.RULES}) for (Rule r : rules) {
            if (!r.src.equals(src) || !r.tgt.equals(tgt)) continue;
            String in = text;
            Matcher m = r.in(text);
            if (!m.find() && (bare == null || !bare.find(m = r.in(in = bare.text))) || !r.applies(in)) continue;
            boolean known = false;   // a glossary entry for the same words is kept instead
            if (terms != null) for (Glossary.Term t : terms) if (t.source.contains(m.group())) known = true;
            if (known) continue;
            if (out == null) out = terms == null ? new ArrayList<>() : new ArrayList<>(terms);
            out.add(Glossary.Term.hint(m.group(), r.out.contains("$1") ? r.out.replace("$1", digits(m.group(1))) : tgt.equals("ne") ? NeVerbHint.fit(text, m.group(), r.out) : r.out));
        }
        return out == null ? terms : out;
    }
}
