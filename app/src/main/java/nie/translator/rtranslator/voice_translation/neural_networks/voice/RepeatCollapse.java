package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whisper sometimes writes one sentence twice or more (「お薬を飲みましょう。お薬を飲みましょう。」): the whole transcript is
 * then one unit repeated, and it is translated and read once. The unit is at least 6 characters, so a short spoken
 * repetition such as 「はいはい」 or 「ゆっくりゆっくり」 is kept as said.
 */
public final class RepeatCollapse {
    private static final Pattern WHOLE_REPEAT = Pattern.compile("^(.{6,}?)(?:[。．.、,！？!?\\s]*\\1)+[。．.！？!?]?$");

    private RepeatCollapse() {}

    public static String collapse(String text) {
        if (text == null || text.length() < 12) return text;
        Matcher m = WHOLE_REPEAT.matcher(text);
        if (!m.matches()) return text;
        String unit = m.group(1).trim();
        char last = text.charAt(text.length() - 1);
        boolean endMark = "。．.！？!?".indexOf(last) >= 0;
        return endMark && unit.indexOf(last) != unit.length() - 1 ? unit + last : unit;
    }
}
