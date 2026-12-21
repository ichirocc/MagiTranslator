package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.422 (setting jaBelowZero, off by default; device: 氷点下5度 -> "५ डिग्री माथि", "5 degrees above", the sign
 * lost and not flagged): 氷点下 / 零下 before one number of degrees is written -N度 in the Japanese PLaMo reads, so the
 * minus is in the source and the validator sees a lost sign (NUMBER_LOST -5). A range (氷点下5〜10度, 氷点下5度から10度)
 * is left as it is. Pure Java; the text is the normalised Japanese (digits after KanjiNumber.toDigits; a kanji number
 * it leaves before 度 is read here).
 */
public final class JaBelowZero {
    public static final String KEY = "jaBelowZero";
    /** set by Translator from the setting before each translation (JaNormalizer and PlamoTranslator use it statically) */
    public static volatile boolean enabled = false;

    // 氷点下5度 / 零下 5.5 度; not when another number follows as the end of a range (から10度, 〜10度, -10度)
    private static final Pattern BELOW = Pattern.compile(
            "(?:氷点下|零下)\\s?(\\d+(?:\\.\\d+)?|[〇一二三四五六七八九十百]+)\\s?度(?!\\s*(?:から|〜|~|～|-|－|ー|より)\\s*\\d)");

    private JaBelowZero() {}

    /** the rewrite when {@link #enabled}, the text unchanged otherwise */
    public static String apply(String ja) { return enabled ? rewrite(ja) : ja; }

    /** 氷点下N度 / 零下N度 -> -N度 (one number only); null stays null */
    public static String rewrite(String ja) {
        if (ja == null || (ja.indexOf('氷') < 0 && ja.indexOf('零') < 0)) return ja;
        Matcher m = BELOW.matcher(ja);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            //a kanji number is left by KanjiNumber.toDigits before 度 (一度 = once): read here, after 氷点下 it is degrees
            String n = m.group(1);
            if (!Character.isDigit(n.charAt(0))) {
                long v = nie.translator.rtranslator.jane.text.KanjiNumber.parse(n);
                if (v < 0) { m.appendReplacement(b, Matcher.quoteReplacement(m.group())); continue; }
                n = Long.toString(v);
            }
            m.appendReplacement(b, Matcher.quoteReplacement("-" + n + "度"));
        }
        m.appendTail(b);
        return b.toString();
    }
}
