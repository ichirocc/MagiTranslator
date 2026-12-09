package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.225: Whisper's habit of writing Japanese as subtitles of a drama: the whole text in 「」 quotes
 * (「おう」「じばん」「おう、わんわん」). On the device (12-09, TV sound) every text it wrote that way below -1.0 was made up
 * (「アデキダー」 -1.83, 「なお、落ちてな、あそこに」 -1.24, 「チュンキなあくん、ゆでなよ」 -1.22, 「おら、寝てください」 -1.36;
 * each translated); spoken sentences came without quotes. A quoted text that is surer keeps its words, without the
 * quotes (they went into the translation: "घर जाँदैन, तर तातोपानी हो।" with its quotation marks).
 */
public final class WhisperQuirks {
    private WhisperQuirks() {}

    /** below this a text all in 「」 quotes is taken as made up */
    public static final double QUOTED_MIN_SCORE = -1.0;

    private static final Pattern QUOTED_ONLY = Pattern.compile("^\\s*(?:「[^「」]*」[\\s、。,.!?！？]*)+$");
    private static final Pattern SEGMENT = Pattern.compile("「([^「」]*)」");

    /** whether the whole text is in 「」 quotes (one segment or several) */
    public static boolean quotedOnly(String text) {
        return text != null && QUOTED_ONLY.matcher(text).matches();
    }

    /** whether a text all in quotes is unsure enough to be taken as made up */
    public static boolean madeUpDialogue(String text, double score) {
        return quotedOnly(text) && score < QUOTED_MIN_SCORE;
    }

    /** the text without the quotes when it is all in quotes (segments joined as sentences; "" for empty quotes), else as it is */
    public static String unquoted(String text) {
        if (!quotedOnly(text)) return text;
        StringBuilder b = new StringBuilder();
        Matcher m = SEGMENT.matcher(text);
        while (m.find()) {
            String s = m.group(1).trim();
            if (s.isEmpty()) continue;
            if (b.length() > 0) {
                char last = b.charAt(b.length() - 1);
                if ("、。,.!?！？".indexOf(last) < 0) b.append('。');
            }
            b.append(s);
        }
        return b.toString();   //desk check: empty quotes 「」 were kept and translated
    }
}
