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
    private static final Object[][] JA = {
            // たん -> 痰, only as a word of its own (not 〜したんが, not 牛のたん)
            {Pattern.compile("(?<=^|[。、！？!?\\s「・]|に|は|も|で|の|と|けど)(?<!牛の|豚の)たん(?=(?:が|を|は|も)(?:出|で|から|絡|吸|切|き|つま|詰|多|少|た|溜|ひ|あ|な|取|と|よく))"
                    + "|(?<=黄色い|白い|粘い|ねばい|固い|硬い|かたい|赤い|茶色い|緑色の|黄色の)たん(?=[がをはもので])|(?<=^|[。、！？!?\\s「・]|に|は|も|で|の|と|けど)(?<!牛の|豚の)たん(?=の(?:色|量|吸引|切れ|からみ|絡み|回数)|吸引)"), "痰"},
            {Pattern.compile("トロミ"), "とろみ"},
            {Pattern.compile("(?<![\\p{IsHan}0-9０-９かカヶケ]|ひと|ふた|この|その|あの|どの|ある|前の|次の|別の|最初の|最後の)月の(?=費用|利用料|料金|支払|給料|収入|食費|電気代|水道代|ガス代|家賃|回数|負担|予算|生活費|お?小遣い|保険料|手取り)"), "毎月の"},
            {Pattern.compile("(?<=" + HAN_KANA + ")でございます(?!か)"), "です"},
            // 私に捕まってください: hold on to me (not arrested)
            {Pattern.compile("(?<!警察|警官|お巡りさん|おまわりさん|刑事|犯人|泥棒|敵|鬼)に捕まって(?=ください|下さい|いて(?:ください|下さい|ね|もら)|もら[えっい]|ね|よ)"
                    // 店員に捕まって、怒られた: caught; only what one holds on to may be followed by anything
                    + "|(?<=私|わたし|わたくし|僕|ぼく|俺|おれ|ここ|こっち|こちら|そこ|これ|それ|手すり|手摺り|手摺|柵|バー|棒|杖|歩行器|腕|肩|手|首|体|からだ|背中|椅子|いす|壁|ロープ|紐|ひも|つり革|吊革|取っ手)に捕まって"), "につかまって"},
            // 国では, 国に帰る: the speaker's own country, not "this country"
            {Pattern.compile("(?<=^|[。、！？!?\\s「]|は、?)国(?=では|で(?:看護|介護|働|大学|勉強|結婚|先生)|に(?:帰|電話|送金|いる|います)|の(?:家族|両親|母|父|料理|食べ物|言葉|友達|祭))"), "自分の国"},
    };

    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F\\u200D]", START = "(?<!" + LETTER + ")", END = "(?!" + LETTER + ")";
    private static final String SWELLS = "(?:खुट्टा|गोडा|हात|घुँडा|घुंडा|गाला|आँखा|अनुहार|गिजा|औँला|औंला|पैताला|कुर्कुच्चा|ओठ|जोर्नी|काँध|घाँटी|जीउ|शरीर)(?:मा|हरू|हरु)?";
    private static final Object[][] NE = {
            {Pattern.compile(START + "सिद्धि(?=यो|एको|एका|एछ|एर|एपछि|सक्|न\\s+(?:लाग|आँट))"), "सकि"},
            {Pattern.compile("(?<=" + START + SWELLS + "\\s(?:धेरै\\s|अलि\\s|अलिअलि\\s|निकै\\s|पनि\\s|दुवै\\s|किन\\s|एकदम\\s|फेरि\\s|झन्\\s|अझै\\s|बिहानै\\s|आज\\s)?)सुनि(?=यो|एको|एका|एछ|न्छ|एर)"), "सुन्नि"},
            {Pattern.compile(START + "आधा\\s*(?:केजी|के\\.\\s*जी\\.?|किलोग्राम|किलो)(?!मिटर)"), "500 ग्राम"},
            {Pattern.compile("(?<=[0-9]\\s?)डिग्री\\s*(?:सेल्सियस|सेल्सिअस|सेन्टिग्रेड)" ), "डिग्री"},
            // अगाडि पट्टि (in front): written apart, पट्टि was read as a bandage or a belt
            {Pattern.compile("(?<=" + START + "(?:अगाडि|पछाडि|बायाँ|बायां|दायाँ|दायां|दाहिने|देब्रे|भित्र|बाहिर|माथि|तल))\\s+पट्टि" + "(?=(?:को|बाट)?" + END + ")"), "पट्टि"},
            {Pattern.compile(START + "कराई\\s+(?=रह(?:नु|ेक|े|िन|न्छ|ँ|यो|े))"), "कराइ"},   // कराई is also a pan
            {Pattern.compile(START + "नाउँ(?=(?:को|मा|ले|हरू|हरु|पछि|समेत|सहित)?" + END + ")"), "नाम"},
            // तपाईंको नाउ: the name; नाउ is also a barber
            {Pattern.compile("(?<=" + START + "(?:मेरो|हाम्रो|आफ्नो|तिम्रो|उसको|कसको|" + LETTER + "{1,12}को)\\s)नाउ" + END + "|" + START + "नाउ(?=\\s+(?:के|लेख|भन|बता|राख|सोध|बोला|बिर्स|दर्ता))"), "नाम"},
            {Pattern.compile("(?<=[,;]\\s?)मगर(?=\\s)"), "तर"},   // but; मगर is also a family name
            {Pattern.compile("(?<=" + START + "(?:ओछ्यान|बेड|तन्ना|भुइँ|भुईं|बाटो|जमिन|डसना)\\s)सम्म(?=\\s+(?:पार|बनाउ|गर))"), "समतल"},   // level, elsewhere "until"
    };

    // Vietnamese: the words that begin and end a sentence, whoever speaks
    private static final String OPEN = "(?<=^|[.!?,\\n]\\s?|(?<!\\p{L})ơi,?\\s)", CLOSE = "(?=\\s*(?:[.!…]|$))", W = "(?!\\p{L})", ELDER = "(?:bác|ông|bà|cụ)", OTHERS = "(?:bác|ông|bà|cụ|cô|chú|anh|chị|bạn|mọi người|các (?:bác|anh|chị|bạn|em|cháu|cụ))";
    private static final String TOGETHER = "(?:cùng )?(?:đi (?:rửa|vệ sinh|nhà vệ sinh|toilet|tắm|dạo|ngủ|ăn|uống|bộ|khám|chơi)|tắm|dậy|ngồi dậy|đứng dậy|đứng lên|nằm xuống|ngủ|ăn|uống|thay|chuyển sang|ra (?:ngoài|vườn|sân)|vào (?:phòng|nhà)"
            + "|lên (?:giường|xe|phòng)|xuống (?:giường|xe|nhà)|đánh răng|rửa (?:mặt|tay|chân)|súc miệng|tập|hít|thở|hát|chơi)" + W;
    private static final String CAME = "\\s+(?:rồi(?:\\s+(?:ạ|à|á|hả|nè|này|đấy|đó|nhé|nha|bác|ông|bà|cụ|cô|chú|anh|chị|ơi))*\\s*(?:[.!?,…]|$)|(?:à|á|hả|nữa|chưa|từ|lúc|hôm|mỗi|thường|mấy|bao|lâu|bằng|làm gì|có (?:việc|chuyện) gì)" + W + ")"
            + "|(?![^.!?\\n]*(?<!\\p{L})(?:được không|nhé|nha|nhá)(?!\\p{L}))[^.!?\\n]*\\?";
    private static final Object[][] VI = {
            // bưng, to carry a bowl or tray; bưng mặt, tai, miệng: to cover
            {words("bưng(?= (?!(?:bít|tai|mắt|miệng|mặt|biền)" + W + ")\\p{L})"), "mang"},
            {words("xúc(?= miệng" + W + ")"), "súc"},
            // ăn cơm thôi bác ơi: called at the end, it is lost or read as somebody else
            {words("(?<=\\p{L})(?<!chào|ơn|gọi|kêu),?\\s+(?:bác|ông|bà|cụ|cô|chú|anh|chị|mẹ|bố|ba|má|mọi người) ơi(?=\\s*(?:[.!?…]|$))"), ""},
            // thôi: "let us", not "only"
            {words(OPEN + "(ăn(?: cơm| sáng| trưa| tối)?|uống thuốc|dậy(?: ăn (?:sáng|cơm))?|về(?: nhà)?|ngủ|nghỉ|tắm|làm(?: việc)?|học(?: bài)?|bắt đầu|đi(?: ngủ| tắm| ăn(?: cơm)?| làm| về)?) thôi(?: nào| nhé| ạ)?(?=\\s*(?:[.!…]|$|,(?!\\s*(?:không|chứ|đừng|chưa|chẳng)" + W + ")))"), "chúng ta $1 nhé"},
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
            {words(OPEN + "(" + OTHERS + "(?: ấy)?|em) (?!(?-i:\\p{Lu})|(?:đã|có|được|vẫn|còn|chưa|vừa|mới|sắp|đang|thấy|biết|từng|bao|khỏe|khoẻ|đỡ|quen|cần|muốn)" + W + ")((?:(?!hay" + W + ")\\p{L}+\\s+){1,7}?)(?<!được )chưa(?= (?:ạ|vậy|thế|hả)" + W + "|\\s*\\?)"), "$1 đã $2chưa"},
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

    private static Pattern words(String regex) { return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    static String ja(String text) { return apply(JA, text); }

    static String ne(String text) { return apply(NE, text); }

    static String vi(String text) { return apply(VI, text); }

    private static String apply(Object[][] rules, String text) {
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
