package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Whether every number of the source is in its translation, for Japanese and Vietnamese (NanoViCheck, JaViTranslator). Plain Java. */
public final class SourceNumbers {
    private SourceNumbers() {}

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private static String halfDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); b.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c); }
        return b.toString();
    }

    /** 1 + a counter + ずつ (1文ずつ, 1つずつ, 1人ずつ): "one by one", written without the digit */
    private static final Pattern ONE_BY_ONE = Pattern.compile("(?<![0-9.,])1(?=[^0-9\\s]{0,2}ずつ)");

    private static final Pattern GROUPED = Pattern.compile("(?<=[0-9])[.,](?=[0-9]{3}(?![0-9]))");

    /** 1500000 as Japanese writes it: 150万; the number itself when it is written another way */
    private static String inMan(String n) {
        return n.length() > 4 && n.length() < 9 && n.endsWith("0000") ? n.substring(0, n.length() - 4) + "万" : n;
    }

    /**
     * A Japanese 1 that Vietnamese says in words: {after the 1, what the answer then says}. Only with its own unit, so that a
     * lost 1 is still found, and not for the time of day (1時). Before, "mỗi phút" for 1分間に, "một ngày" for 1日3回 and
     * "một giọt" for 1滴 were thrown away and the slow HY-MT translated again (tools/golden, 12-29).
     */
    private static final Pattern[][] ONE_IN_WORDS = {
            one("日(?!目)", "ngày"), one("分間?(?!目)", "phút"), one("時間(?!目)", "(?:giờ|tiếng)"), one("週間?(?!目)", "tuần"), one("[かカヵヶケ箇]月(?!目)", "tháng"),
            one("滴", "giọt"), one("[錠粒](?!目)", "viên"), one("回(?!目)", "lần"), one("杯", "(?:ly|cốc|chén|bát|tách|thìa|muỗng)"), one("人(?!目)", "người")};

    private static Pattern[] one(String unit, String said) {
        return new Pattern[]{Pattern.compile(unit), Pattern.compile("(?<![\\p{L}\\p{M}])(?:một|mỗi|hàng|hằng) " + said + "(?![\\p{L}\\p{M}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)};
    }

    /** the 1 that ends at {@code at} in the source is in the answer as a word */
    private static boolean oneInWords(String src, int at, String out) {
        for (Pattern[] p : ONE_IN_WORDS) if (p[0].matcher(src).region(at, src.length()).lookingAt()) return p[1].matcher(out).find();
        return false;
    }

    /** 1回1滴: the 1滴 is the amount and 1回 only "each time", which "nhỏ một giọt" leaves out rightly (PC thread, 2026-12-31). Not before 2 or more */
    private static final Pattern EACH_TIME = Pattern.compile("回(?:に|に?つき|あたり)?、?(?=1(?![0-9.,/〜~～]))");

    private static boolean eachTime(String src, int at, String out) {
        Matcher m = EACH_TIME.matcher(src).region(at, src.length()).useTransparentBounds(true);
        return m.lookingAt() && oneInWords(src, m.end() + 1, out);
    }

    /** the first number written in digits in the source that is not in the answer, null: all are there */
    public static String lost(String src, String out) {
        String o = halfDigits(out);
        //magi.438 (device 12-23 17:05): 「1文ずつ」 is "từng câu một" (one by one), not the number 1: both answers were
        //rejected and HY-MT took 278 s
        String read = ONE_BY_ONE.matcher(halfDigits(src)).replaceAll("");
        Matcher m = DIGITS.matcher(read);
        String joined = GROUPED.matcher(o).replaceAll("");   //32.500 yên, 1,000,000円
        while (m.find()) if (!o.contains(m.group()) && !joined.contains(m.group()) && !joined.contains(inMan(m.group()))
                && !(m.group().equals("1") && (oneInWords(read, m.end(), o) || eachTime(read, m.end(), o)))) return m.group();
        return null;
    }
}
