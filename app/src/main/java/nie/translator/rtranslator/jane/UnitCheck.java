package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import nie.translator.rtranslator.jane.text.KanjiNumber;

/**
 * The unit beside a number (2026-12-29): 64回/分 that became 64 minutes, 2錠 that became 2 days, 4単位 that became 4 ml. The number
 * is there, so NUMBER_LOST does not see it. A number that stands in the translation without a unit this table knows says
 * nothing. The four languages in one table; the same one is in magi-text/src/check/units.rs. Pure Java.
 */
public final class UnitCheck {
    private UnitCheck() {}

    /** a bit for each unit (度 is a temperature or a count, giờ an hour or a time of day), and how it is written; the longer first */
    private static final Object[][] UNITS = {
            {8, "mcg|μg|µg|㎍|マイクログラム|माइक्रो ?ग्राम|एमसीजी|microgam"},
            {16, "mg|㎎|ミリグラム|मि(?:लि|ली) ?ग्राम|मि\\.? ?ग्रा|एम\\.? ?जी|mi-?li-?gam|miligram"},
            {32, "kg|㎏|キログラム|キロ(?!メートル|カロリー)|कि(?:लो|ली) ?ग्राम|किलो(?!मिटर|मीटर)|के\\.? ?जी|ki-?lô-?gam|kilogam|cân|ký"},
            {64, "ml|cc|㎖|ミリリットル|シーシー|मि(?:लि|ली) ?लि?टर|मि\\.? ?लि|एम\\.? ?एल|सी ?सी(?!टी)|mi-?li-?lít"},
            {128, "g|グラム|ग्राम|gam|gram"},
            {256, "l|ℓ|リットル|लि?टर|लीटर|lít"},
            {1, "錠|カプセル|粒|包|चक्की|गोली|ट्याब्लेट|क्याप्सुल|पुरिया|viên|gói"},
            {2, "滴|थोपा|giọt"},
            {4, "単位|ユニット|युनिट|एकाइ|इकाई|đơn vị"},
            {512, "%|％|パーセント|प्रतिशत|phần trăm"},
            {1024, "℃|°|डिग्री|độ"},
            {3072, "度(?!目)"},
            {2048, "回|पटक|चोटि|चोटी|पल्ट|lần|nhịp"},
            {8192, "時間|घण्टा|घन्टा|tiếng"},
            {24576, "giờ"},
            {16384, "時|बजे|बज्"},
            {32768, "分(?!の[0-9０-９一二三四五六七八九十]|[0-9０-９])|मिनेट|मिनट|phút"},
            {65536, "秒|सेकेन्ड|सेकेण्ड|giây"},
            {131072, "週間|週|हप्ता|साता|tuần"},
            {262144, "(?:か|ヶ|カ|ヵ|ケ|箇)月|月|महिना|महीना|tháng"},
            {4096, "日|दिन(?!ु|े|्|छ|होस)|गते|ngày"},
    };
    static final int MASS_OR_VOLUME = 504, TIMES = 2048, HOUR = 8192, CLOCK = 16384, DAY = 4096, MONTH = 262144;
    private static final String[] WORDS = {"दुई", "दुइ", "तीन", "तिन", "चार", "पाँच", "सात", "आठ", "नौ", "दश", "दस", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín", "mười"};
    private static final int[] VALUES = {2, 2, 3, 3, 4, 5, 7, 8, 9, 10, 10, 2, 3, 4, 5, 6, 7, 8, 9, 10};
    private static final Pattern NUMBER, UNIT;
    static {
        NUMBER = Patterns.of("(?iu)([0-9](?:[0-9.,]*[0-9])?)|(?<![\\p{L}\\p{M}])(?<!(?:mười|mươi|trăm|सय|हजार) )(" + String.join("|", WORDS) + ")");
        StringBuilder b = new StringBuilder();
        for (Object[] u : UNITS) b.append(b.length() == 0 ? "" : "|").append('(').append(u[1]).append(')');
        UNIT = Patterns.of("(?iu)^[ -]?(?:" + b + ")(?![a-zA-Zà-ɏạ-ỹ\\u0300-\\u036F])");
    }
    private static final Pattern MORNING = Patterns.of("(?iu)^ ?giờ (?:sáng|trưa|chiều|tối|đêm|đúng)");

    /** a number, and the units it may stand for; 0: none that is known */
    private static final class Amount {
        final String number;
        final int units;
        Amount(String number, int units) { this.number = number; this.units = units; }
    }

    private static List<Amount> amounts(String text) {
        StringBuilder half = new StringBuilder();
        for (char c : text.toCharArray()) half.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c >= '०' && c <= '९' ? (char) (c - '०' + '0') : c == '．' ? '.' : c == '，' ? ',' : c >= 'Ａ' && c <= 'ｚ' ? (char) (c - 0xFEE0) : c);
        String t = KanjiNumber.toDigits(half.toString());
        List<Amount> found = new ArrayList<>();
        Matcher m = NUMBER.matcher(t);
        while (m.find()) {
            String before = t.substring(0, m.start()).toLowerCase(Locale.ROOT), after = t.substring(m.end());
            Matcher u = UNIT.matcher(after);
            int units = 0;
            if (u.find()) for (int i = 0; i < UNITS.length; i++) if (u.group(i + 1) != null) units = (Integer) UNITS[i][0];
            if (m.group(2) != null) {
                if (units != 0) found.add(new Amount(value(m.group(2)), units));   // a number word counts beside a unit only
                continue;
            }
            // 10:30 बजे, 1/2 चक्की, thứ 2 tuần này: the unit is not this number's own
            if (before.endsWith(":") || before.endsWith("：") || before.endsWith("/") || before.endsWith("thứ ")) units = 0;
            else if (before.endsWith("tháng ")) units = MONTH;
            else if (before.endsWith("ngày ") && units == MONTH) units = DAY;
            else if (before.endsWith("lần ") && units != 0) units |= TIMES;
            else if (units == (HOUR | CLOCK)) {
                if (before.endsWith("lúc ") || MORNING.matcher(after).find()) units = CLOCK;
                else if (before.endsWith("mỗi ") || before.endsWith("cách ") || before.endsWith("trong ")) units = HOUR;
            }
            found.add(new Amount(plain(m.group(1)), units));
        }
        return found;
    }

    private static String value(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        for (int i = 0; i < WORDS.length; i++) if (WORDS[i].equals(w)) return Integer.toString(VALUES[i]);
        return "";
    }

    /** 1,000 is 1000; 38,5 (Vietnamese) is 38.5; 5.0 is 5 */
    private static String plain(String n) {
        String s = n.replaceAll(",(?=[0-9]{3}(?![0-9]))", "").replace(',', '.');
        if (s.indexOf('.') >= 0) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.replaceAll("^0+(?=[0-9])", "");
    }

    /** the first number of `source` that stands in `out` with other units only, or null */
    public static String wrong(String source, String out) {
        if (source == null || out == null) return null;
        List<Amount> there = amounts(out);
        for (Amount a : amounts(source)) {
            // 1日1回 is often said "daily": a 1 counts for a mass or a volume only
            if (a.units == 0 || a.number.equals("1") && (a.units & MASS_OR_VOLUME) == 0) continue;
            boolean found = false, fine = false;
            for (Amount b : there) {
                if (!b.number.equals(a.number)) continue;
                found = true;
                fine |= b.units == 0 || (b.units & a.units) != 0;
            }
            if (found && !fine) return a.number;
        }
        return null;
    }

    /** Where a number and the unit after it stand in the text as it is written: {number, start, end, units}. */
    private static List<Object[]> places(String text) {
        StringBuilder half = new StringBuilder();   // one character for each: the places stay those of the text
        for (char c : text.toCharArray()) half.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c >= '०' && c <= '९' ? (char) (c - '०' + '0') : c == '．' ? '.' : c == '，' ? ',' : c);
        List<Object[]> out = new ArrayList<>();
        Matcher m = NUMBER.matcher(half);
        while (m.find()) {
            Matcher u = UNIT.matcher(half.substring(m.end()));
            int units = 0, end = m.end();
            if (u.find()) for (int i = 0; i < UNITS.length; i++) if (u.group(i + 1) != null) { units = (Integer) UNITS[i][0]; end = m.end() + u.end(); }
            if (m.group(2) == null) out.add(new Object[]{plain(m.group(1)), m.start(), end, units});
            else if (units != 0) out.add(new Object[]{value(m.group(2)), m.start(), end, units});
        }
        return out;
    }

    /**
     * For the screen: where the number that {@link #wrong} names stands in the source and in the translation, each with its
     * unit, as {start, end}; null where it is not found (a number written in kanji).
     */
    static int[][] where(String source, String out, String number) {
        List<Object[]> from = places(source), to = places(out);
        for (Object[] a : from) {
            if (!a[0].equals(number) || (int) a[3] == 0) continue;
            boolean kept = false;
            int[] other = null;
            for (Object[] b : to) {
                if (!b[0].equals(number)) continue;
                if ((int) b[3] == 0 || ((int) b[3] & (int) a[3]) != 0) kept = true;
                else if (other == null || !taken(from, number, (int) b[3])) other = new int[]{(int) b[1], (int) b[2]};
            }
            if (!kept) return new int[][]{{(int) a[1], (int) a[2]}, other};
        }
        return new int[][]{null, null};
    }

    /** the source has this number with this unit too (2回、2錠): that one is not the mistake */
    private static boolean taken(List<Object[]> from, String number, int units) {
        for (Object[] a : from) if (a[0].equals(number) && ((int) a[3] & units) != 0) return true;
        return false;
    }

    /** where a number of the source that the translation does not have at all stands, or null */
    static int[] lost(String source, String out) {
        List<Object[]> to = places(out);
        for (Object[] a : places(source)) {
            boolean there = false;
            for (Object[] b : to) there |= b[0].equals(a[0]);
            if (!there) return new int[]{(int) a[1], (int) a[2]};
        }
        return null;
    }
}
