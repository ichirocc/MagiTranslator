package nie.translator.rtranslator.jane.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts kanji numerals followed by a counter into Arabic digits (三時半 -> 3時30分) so that
 * the NMT copies numbers instead of guessing them, and QualityScorer can verify they survived.
 * Only numerals directly before a counter are converted, so words like 一緒 stay intact; idioms
 * whose numeral is followed by a counter-like kanji (三日月, 万年筆, 十分 = enough) are protected.
 */
public final class KanjiNumber {
    private static final String DIGITS = "〇一二三四五六七八九";
    private static final Pattern NUM_COUNTER = Pattern.compile(
            "((?:[〇一二三四五六七八九十百千万億兆]*[百千万億兆][〇一二三四五六七八九十百千万億兆]*(?=ドル|ユーロ|ウォン|ポンド|ルピー|件|店|社|台|株|世帯|軒|戸|トン))|[〇一二三四五六七八九十百千万億兆]+(?=時|分|秒|円|人|名|日|月|年|歳|才|個|回|本|枚|階|週間|時間|ヶ月|か月|キロ|メートル))");
    //magi.336 (review of magi.326): body temperatures only (34-42 度): もう一度五分後に became もう1.5度後に
    private static final Pattern KANJI_TEMP = Pattern.compile("(三十[四五六七八九]|四十[一二]?)度(?=[〇一二三四五六七八九]分)");
    private static final Pattern FRACTION = Pattern.compile("分の[〇一二三四五六七八九十0-9０-９]");
    private static final Pattern HALF_HOUR = Pattern.compile("(\\d+)時半");

    private KanjiNumber() {}

    // idioms whose numerals are not quantities (一度 = once, 一番 = most, 一人前 = full-fledged ...)
    private static final String[] IDIOMS = {"一時金", "何十", "も一日", "一人前", "一人っ子", "一人ひとり", "一日中", "一時的", "一回り", "二人三脚", "一枚岩", "十人十色", "一年中",
            "三日月", "三日坊主", "万年筆", "万年床", "一時停止", "一時期", "一時帰国", "一時保存", "二日酔い", "百人一首", "五月雨", "五月蝿",
            "一時中断", "一時外出", "一時退院", "一時預かり", "五分五分", "九分九厘"};
    // a bare 一時 before 、/は/の is "for a while / at one point" (いっとき), unless the text talks about clock
    // times (一時は空いていますが、二時は予約済み): decided here, before any numeral is converted
    private static final Pattern ICHIJI = Pattern.compile("(?<![〇一二三四五六七八九十百千0-9０-９])一時(?=[、,はの])");
    private static final Pattern CLOCK = Pattern.compile("午前|午後|時半|[0-9０-９]+分|(?<![〇一二三四五六七八九十百千0-9０-９])(?:[〇二三四五六七八九十0-9０-９][〇一二三四五六七八九十0-9０-９]*|一[〇一二三四五六七八九十0-9０-９]+)時(?!間|期|的|代)");
    // 十分 (じゅうぶん) means "enough"; it is 10 minutes only after an hour (三時十分) or before a
    // duration/relative marker (十分間, 十分後, 十分ほど ...); 十分間に合う is "in good time", not "in 10 minutes"
    private static final Pattern JUPPUN_AFTER = Pattern.compile("^分(?:間(?!に合|にあ)|後|前|以内|ほど|くらい|ぐらい|程度|おき|ごと)");

    /** 一時 that means a period of time, rewritten to 一時期 (一時の stays 一時の); null-safe. */
    public static String ichijiPeriod(String text) {
        if (text == null || !text.contains("一時") || CLOCK.matcher(text).find()) return text;
        Matcher m = ICHIJI.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, text.startsWith("の", m.end()) ? "\uE002" : "一時期");
        m.appendTail(sb);
        return sb.toString();
    }

    public static String toDigits(String text) {
        text = ichijiPeriod(text);
        java.util.List<String> saved = new java.util.ArrayList<>();
        for (String idiom : IDIOMS) {
            if (text.contains(idiom)) {
                saved.add(idiom);
                text = text.replace(idiom, "\uE000" + (saved.size() - 1) + "\uE001");
            }
        }
        String converted = toDigitsRaw(mixed(text));   //magi.239: 4万5千 first (5千 alone became 5 1000)
        for (int i = 0; i < saved.size(); i++) converted = converted.replace("\uE000" + i + "\uE001", saved.get(i));
        return sameValue(converted.replace("\uE002", "一時"));
    }

    //magi.336: a body temperature only (34-42 度): もう1度5分後に is "once more, 5 minutes later", not 1.5度
    private static final Pattern TEMP_BU = Pattern.compile("(?<![0-9])(3[4-9]|4[0-2])度(\\d)分");
    // か: 時間を割かれる; 8割から is a share. 100割る5 is a division (came out as 1000%, 2027-01-02). Not a team's age limit: ユー23割と話題 (U-23, 割と = rather) became ユー230%
    private static final String WARI_END = "割(?![引増合りるれっ0-9０-９]|か(?!ら))";
    private static final Pattern WARI = Pattern.compile("(?<![0-9]|[UuＵｕ][-‐－]?|ユー|アンダー)(\\d+)" + WARI_END);
    // 3-10割, 3割～8割, 3から8割: both ends are shares ("3-100%" reads as almost nothing to all of it); 3、4割, too
    private static final Pattern WARI_RANGE = Pattern.compile("(?<![\\d/:.,．，])(\\d|10)(割?)([-－‐–—−ー~～〜、]|から)(\\d|10)" + WARI_END);

    /** The same value as Nepali writes it: 38度2分 -> 38.2度 (body temperature), 8割 -> 80%. */
    private static String sameValue(String t) {
        t = TEMP_BU.matcher(t).replaceAll("$1.$2度");
        t = WARI_RANGE.matcher(t).replaceAll(m -> {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(4));
            String to = m.group(3), from = a * 10 + "";
            //2、3割 is about two or three; 居室1、8割 is a room and a share, 8割、10割 two shares
            if (to.equals("、") && (b != a + 1 || !m.group(2).isEmpty())) return m.group();
            return from + (to.equals("から") ? "%から" : to.equals("、") ? "、" : "-") + b * 10 + "%";
        });
        Matcher m = WARI.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, Long.parseLong(m.group(1)) * 10 + "%");
        m.appendTail(sb);
        return sb.toString();   //magi.326: 半年 stays (6か月 made आधा वर्ष fail with NUMBER_LOST(6))
    }

    /** magi.239: digits with 万 / 千 / 百 / 億 (4万5千円, 50万, 1億2000万) as one number, as Nepali writes it (४५,०००,
     *  ५ लाख): device 12-10 13:45 「4万5千円」 read as 4 and 51000, so Nano's right ४५,००० was rejected (NUMBER_LOST)
     *  and PLaMo took 13 s; 「50万」 read as 50 against ५ लाख. Two units together are one, too: 2億5千万 became 200005000万 */
    //magi.485: a bare 千 / 百 is a unit only before 万 / 億 (5万千葉 is 50000 and Chiba, 50万百合さん is a name); a kanji part after digits
    //belongs to the number when it has a unit of its own (2億五千万) and is not the start of a word (3万八千代さん, 5万三千代さん)
    private static final String AMOUNT = "[0-9０-９]+(?:[.．][0-9０-９]+)?", KANJI_DIGIT = "[一二三四五六七八九]",
            COUNTED = "(?=[円人名個枚本年日歳歩件回台冊食杯分])";   //what is counted after it: 1万千円, 3百六十五日
    private static final Pattern MIXED = Pattern.compile("(?<![0-9０-９.,．])(" + AMOUNT + "(?:[千百]?[億万]|[千百])"
            + "(?:" + AMOUNT + "(?:[千百]?[億万]|[千百十])|(?:" + KANJI_DIGIT + "?[十百千][億万]|" + KANJI_DIGIT + "[億万十百千])(?![葉代鳥合貨屋里])(?:" + KANJI_DIGIT + COUNTED + ")?|" + KANJI_DIGIT + "?[千百十](?=[一二三四五六七八九千百十]*" + COUNTED + ")(?:" + KANJI_DIGIT + COUNTED + ")?)*"
            + "[0-9０-９]*)(?![0-9０-９])");

    // 1億9,200万円 became 100000009,200万円, 3万2,000円 30002,000円: thousands commas next to 万 / 億 / 兆 go first
    private static final Pattern GROUPED = Pattern.compile("(?<![0-9０-９.,，．])[0-9]{1,3}(?:[,，][0-9]{3})+(?![0-9０-９,，])(?=[千百]?[万億兆])|(?<=[万億兆])[0-9]{1,3}(?:[,，][0-9]{3})+(?![0-9０-９,，．.])");

    static String mixed(String t) {
        if (t.indexOf('万') < 0 && t.indexOf('千') < 0 && t.indexOf('百') < 0 && t.indexOf('億') < 0) return t;
        if (t.indexOf(',') >= 0 || t.indexOf('，') >= 0) t = GROUPED.matcher(t).replaceAll(g -> g.group().replace(",", "").replace("，", ""));
        Matcher m = MIXED.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            java.math.BigDecimal total = java.math.BigDecimal.ZERO, man = java.math.BigDecimal.ZERO, section = java.math.BigDecimal.ZERO;
            StringBuilder num = new StringBuilder();
            for (char c : m.group(1).toCharArray()) {
                if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
                if (c == '．') c = '.';
                if ("一二三四五六七八九".indexOf(c) >= 0) c = (char) ('0' + DIGITS.indexOf(c));
                if ((c >= '0' && c <= '9') || c == '.') { num.append(c); continue; }
                java.math.BigDecimal n = num.length() == 0 ? (c == '万' || c == '億' ? java.math.BigDecimal.ZERO : java.math.BigDecimal.ONE) : new java.math.BigDecimal(num.toString());
                num.setLength(0);
                switch (c) {
                    case '十': section = section.add(n.multiply(java.math.BigDecimal.TEN)); break;
                    case '百': section = section.add(n.multiply(java.math.BigDecimal.valueOf(100))); break;
                    case '千': section = section.add(n.multiply(java.math.BigDecimal.valueOf(1000))); break;
                    case '万': man = man.add(section.add(n).multiply(java.math.BigDecimal.valueOf(10000))); section = java.math.BigDecimal.ZERO; break;
                    default: total = total.add(man.add(section).add(n).multiply(java.math.BigDecimal.valueOf(100000000L))); man = section = java.math.BigDecimal.ZERO; break;
                }
            }
            if (num.length() > 0) section = section.add(new java.math.BigDecimal(num.toString()));
            java.math.BigDecimal v = total.add(man).add(section).stripTrailingZeros();
            m.appendReplacement(sb, v.scale() < 0 ? v.setScale(0).toPlainString() : v.toPlainString());
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String toDigitsRaw(String text) {
        //magi.326: a kanji body temperature (三十七度五分): the degrees too, so that 37度5分 becomes 37.5度 like digits
        Matcher t = KANJI_TEMP.matcher(text);
        StringBuffer tb = new StringBuffer();
        while (t.find()) { long v = parse(t.group(1)); t.appendReplacement(tb, (v < 0 ? t.group(1) : Long.toString(v)) + "度"); }
        t.appendTail(tb);
        text = tb.toString();
        Matcher m = NUM_COUNTER.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String k = m.group(1);
            long v = isQuantity(text, m) ? parse(k) : -1;
            m.appendReplacement(sb, v < 0 ? k : Long.toString(v));
        }
        m.appendTail(sb);
        return HALF_HOUR.matcher(sb.toString()).replaceAll("$1時30分");
    }

    private static boolean isQuantity(String text, Matcher m) {
        String k = m.group(1);
        // a bare 万 is not "10000" (万年筆, 万一): real amounts are written 一万
        if (k.equals("万") || k.equals("億") || k.equals("兆")) return false;   //億万長者: a bare unit is not an amount
        //a bare 千 before 歳 / 才 is a given name (千歳), not an age of 1000
        if (k.equals("千") && (text.startsWith("歳", m.end()) || text.startsWith("才", m.end()))) return false;
        //magi.326: a fraction (三分の一 = one third) is not minutes
        if (FRACTION.matcher(text).region(m.end(), text.length()).lookingAt()) return false;
        if (k.equals("十") && text.startsWith("分", m.end())) {
            boolean afterHour = m.start() > 0 && text.charAt(m.start() - 1) == '時';
            return afterHour || JUPPUN_AFTER.matcher(text.substring(m.end())).lookingAt();
        }
        return true;
    }

    /** Parses 二千三百十五 -> 2315, 二〇二六 -> 2026; -1 when malformed. */
    public static long parse(String k) {
        boolean positional = k.indexOf('十') < 0 && k.indexOf('百') < 0 && k.indexOf('千') < 0 && k.indexOf('万') < 0 && k.indexOf('億') < 0 && k.indexOf('兆') < 0;
        if (positional) {
            long v = 0;
            for (char c : k.toCharArray()) {
                int d = DIGITS.indexOf(c);
                if (d < 0) return -1;
                v = v * 10 + d;
            }
            return v;
        }
        //total: whole 億 / 兆 groups; man: the 万 part below the next 億 (一億二千万 = 1e8 + 2000e4)
        long total = 0, man = 0, section = 0, num = 0;
        for (char c : k.toCharArray()) {
            int d = DIGITS.indexOf(c);
            if (d >= 0) { num = d; continue; }
            switch (c) {
                case '十': section += (num == 0 ? 1 : num) * 10; num = 0; break;
                case '百': section += (num == 0 ? 1 : num) * 100; num = 0; break;
                case '千': section += (num == 0 ? 1 : num) * 1000; num = 0; break;
                case '万': man += (section + num == 0 ? 1 : section + num) * 10000; section = 0; num = 0; break;
                case '億': total += (man + section + num == 0 ? 1 : man + section + num) * 100000000L; man = 0; section = 0; num = 0; break;
                case '兆': total += (man + section + num == 0 ? 1 : man + section + num) * 1000000000000L; man = 0; section = 0; num = 0; break;
                default: return -1;
            }
        }
        return total + man + section + num;
    }
}
