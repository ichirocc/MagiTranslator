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

    /** magi.233: the first pass is kept from at least this score */
    public static final double KEEP_PROMPTED_SCORE = -0.3;

    /**
     * magi.233: whether the prompted first pass is kept over its retry without the prompt: it was sure (score at least
     * {@link #KEEP_PROMPTED_SCORE}) and surer than the retry, and the retry heard the same words (at least half of its
     * character pairs are in the first pass), so the speech was real and said again, not the prompt written out on
     * silence (then the retry finds a tag, a syllable or other words).
     */
    public static boolean keepPrompted(String prompted, double promptedScore, String retry, double retryScore) {
        if (prompted == null || retry == null || promptedScore < KEEP_PROMPTED_SCORE || promptedScore <= retryScore) return false;
        String a = letters(prompted), b = letters(retry);
        if (b.length() < 4 || a.length() < 4) return false;
        java.util.Set<String> pairs = new java.util.HashSet<>();
        for (int i = 0; i + 1 < a.length(); i++) pairs.add(a.substring(i, i + 2));
        int shared = 0, all = 0;
        for (int i = 0; i + 1 < b.length(); i++) { all++; if (pairs.contains(b.substring(i, i + 2))) shared++; }
        return all > 0 && shared * 2 >= all;
    }

    private static String letters(String s) {
        StringBuilder b = new StringBuilder();
        s.codePoints().filter(Character::isLetterOrDigit).forEach(b::appendCodePoint);
        return b.toString();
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
        //magi.421 (BUG-05): the closing 」 ended the sentence: kept ended, not held as mid-sentence and joined to the next
        if (b.length() > 0 && "、。,.!?！？".indexOf(b.charAt(b.length() - 1)) < 0) b.append('。');
        return b.toString();   //desk check: empty quotes 「」 were kept and translated
    }

    /** magi.296: patterns of texts Whisper makes up (data: /jane/whisper_made_up.txt) */
    private static final java.util.List<Pattern> MADE_UP = loadMadeUp();

    private static java.util.List<Pattern> loadMadeUp() {
        java.util.List<Pattern> out = new java.util.ArrayList<>();
        try (java.io.InputStream in = WhisperQuirks.class.getResourceAsStream("/jane/whisper_made_up.txt")) {
            if (in == null) return out;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try { out.add(Pattern.compile(line)); } catch (RuntimeException ignored) { }   //a broken line is skipped
            }
        } catch (java.io.IOException ignored) { }
        return out;
    }

    /** magi.296: whether the text has one of Whisper's made-up forms (the whole text is then dropped) */
    public static boolean madeUpText(String text) {
        if (text == null) return false;
        for (Pattern p : MADE_UP) if (p.matcher(text).find()) return true;
        return false;
    }

    /** magi.310: Whisper's score below which its text for a part Parakeet left empty is dropped */
    public static final double AFTER_EMPTY_MIN_SCORE = -1.2;

    /**
     * magi.310 (device 12-13 18:20:54 「2番線は「鶴山海」」 -1.71, 18:28:56 a shop clerk heard as 「アリオタルグラム…」 -1.30):
     * Parakeet wrote nothing and Whisper's text is unsure: made up, dropped. Speech Whisper recovered scored -0.47.
     */
    public static boolean madeUpAfterEmpty(boolean parakeetEmpty, double score) {
        return parakeetEmpty && score < AFTER_EMPTY_MIN_SCORE;
    }

    /**
     * magi.312 (field clip: 「ご視聴ありがとうございました」 at -1.09 on a part Parakeet left empty, above the -1.2 of
     * madeUpAfterEmpty): Whisper's known endings on silence ({@link AsrArbiter#WHISPER_ENDINGS}) are dropped whatever
     * the score when Parakeet wrote nothing. 「字幕」 alone is left out here: a short word real speech can hold.
     */
    public static boolean endingAfterEmpty(boolean parakeetEmpty, String text) {
        if (!parakeetEmpty || text == null) return false;
        for (String e : AsrArbiter.WHISPER_ENDINGS) if (!"字幕".equals(e) && text.contains(e)) return true;
        return false;
    }
}
