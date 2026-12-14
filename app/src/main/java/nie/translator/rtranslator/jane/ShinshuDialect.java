package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.234: Shinshu (Nagano) dialect words put into standard Japanese before translation, so PLaMo, HY-MT and Nano
 * translate the meaning instead of writing the sound (「ごしたい」 is "tired", not a word they know). Only words whose
 * dialect form is not also a standard word with another meaning (こわい, かじる, きのどくな are left: Ken to decide).
 * The text shown on the screen stays as said; only what goes to the translator changes. Plain Java.
 */
public final class ShinshuDialect {
    private ShinshuDialect() {}

    private static final String END = "(?=[。、！!？?…\\s」]|$|ね|よ|な|わ)";

    private static final Pattern[] FROM = {
            Pattern.compile("ごした(?:い|ぁ|ー|ぇ)|ごしてぇ|ごしてー|ごしてえ"),
            Pattern.compile("ごしたかった"),
            Pattern.compile("しゃっこい"),
            Pattern.compile("しゃっこく"),
            Pattern.compile("ぬくとい|ぬくい"),
            Pattern.compile("ぬくとく|ぬくく"),
            Pattern.compile("ちょびっと"),
            Pattern.compile("こちょばい"),
            Pattern.compile("かたしといて"),
            Pattern.compile("かたして"),
            Pattern.compile("かたす" + END),
            Pattern.compile("ずくなし"),
            Pattern.compile("ずく(?=が|を|は|も|出|だ)"),
            Pattern.compile("(?<=[ぁ-んァ-ヶ一-龯ー])ずらか" + END),
            Pattern.compile("(?<=[ぁ-んァ-ヶ一-龯ー])ずら" + END),
            Pattern.compile("(?<=[ぁ-んァ-ヶ一-龯ー])だに(?=[。！!？?…\\s」]|$|ね|な)"),
            Pattern.compile("だもんで|そいだで"),
            Pattern.compile("おらほ"),
            Pattern.compile("おいでなんし"),
            Pattern.compile("おあがりなんし"),
            Pattern.compile("じっちゃん"),
            Pattern.compile("ばっちゃん"),
    };
    private static final String[] TO = {
            "疲れた",
            "疲れた",
            "冷たい",
            "冷たく",
            "暖かい",
            "暖かく",
            "少し",
            "くすぐったい",
            "片付けておいて",
            "片付けて",
            "片付ける",
            "面倒くさがり",
            "やる気",
            "だろうか",
            "だろう",
            "だね",
            "だから",
            "私たち",
            "いらっしゃい",
            "召し上がれ",
            "おじいさん",
            "おばあさん",
    };

    /** the text with the dialect words in standard Japanese (the same object when nothing changed) */
    public static String toStandard(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        String out = ja;
        for (int i = 0; i < FROM.length; i++) {
            Matcher m = FROM[i].matcher(out);
            if (m.find()) out = m.replaceAll(Matcher.quoteReplacement(TO[i]));
        }
        return out.equals(ja) ? ja : out;
    }
}
