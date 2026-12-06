package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/**
 * Setting "compare Gemini and Whisper" (magi.166, Japanese): both recognise every part, this picks one. Gemini has
 * no score; so both texts are judged on the same points, after the care-word and name fixes:
 * <ul>
 * <li>registered names (Settings) +3 each: Gemini gets names right that Whisper breaks (伊藤美咲 / 糸を見下き);</li>
 * <li>a registered name that only the previous part had, and the other text lacks, -4: Whisper copies names from
 *     its prompt (device magi.162 194830: 田中 said, 鈴木 written after a 鈴木 part);</li>
 * <li>care words +1 each (移乗 vs Gemini's 移動), and words shared with the previous part +1 (the context);</li>
 * <li>Gemini: Latin letters -3 (「Then ちゃん」), a few characters from long audio -2 (「ピコ。」);</li>
 * <li>Whisper: its score below -0.5 -1, below -1 -3.</li>
 * </ul>
 * A tie goes to Gemini (no prompt to copy from). Plain Java, unit-tested (AsrArbiterTest).
 */
public final class AsrArbiter {
    private AsrArbiter() {}

    /** preference key (Settings): on with geminiJaAsr, both recognise every Japanese part */
    public static final String KEY = "asrCompareJa";

    static final String[] CARE_WORDS = {"移乗", "介助", "誘導", "居室", "褥瘡", "車椅子", "排泄", "口腔", "誤嚥", "嚥下", "清拭",
            "更衣", "臥床", "体位変換", "服薬", "摘便", "端座位", "おむつ", "トイレ", "ベッド", "食堂", "入浴"};

    /** the verdict: which text, and both points for the log */
    public static final class Pick {
        /** gemini: Gemini's text; drop: neither (Whisper heard noise, Gemini's text looks like noise too) */
        public final boolean gemini, drop;
        public final int geminiPoints, whisperPoints;
        Pick(boolean gemini, boolean drop, int g, int w) { this.gemini = gemini; this.drop = drop; this.geminiPoints = g; this.whisperPoints = w; }
    }

    private static final String LATIN = "(?s).*[A-Za-zＡ-Ｚａ-ｚ].*";

    /**
     * @param gemini   Gemini's text, care- and name-fixed (not empty)
     * @param whisper  Whisper's text, fixed the same way, or null when Whisper kept nothing (noise, silence)
     * @param score    Whisper's score (average log probability)
     * @param audioMs  length of the part
     * @param names    the registered names (NameHints.name of each entry)
     * @param previous the last kept Japanese text, or null
     */
    public static Pick pick(String gemini, String whisper, double score, long audioMs, List<String> names, String previous) {
        boolean tiny = letters(gemini) <= 3 && audioMs >= 4000;   //「ピコ。」 from 6 s of sound
        if (whisper == null || whisper.trim().isEmpty()) {
            //Whisper judged it noise or silence: Gemini's text stands unless it looks like noise as well
            boolean drop = tiny || gemini.matches(LATIN);
            return new Pick(!drop, drop, 0, 0);
        }
        int g = points(gemini, whisper, names, previous), w = points(whisper, gemini, names, previous);
        if (gemini.matches(LATIN) && !whisper.matches(LATIN)) g -= 3;
        if (tiny && letters(whisper) > letters(gemini)) g -= 2;
        if (score < -1.0) w -= 3; else if (score < -0.5) w -= 1;
        return new Pick(g >= w, false, g, w);
    }

    private static int points(String text, String other, List<String> names, String previous) {
        int p = 0;
        for (String n : names) {
            if (n.isEmpty()) continue;
            if (text.contains(n)) {
                p += 3;
                //copied from the previous part: the other recognizer heard no such name here
                if (previous != null && previous.contains(n) && !other.contains(n)) p -= 4;
            }
        }
        for (String c : CARE_WORDS) {
            if (!text.contains(c)) continue;
            p += 1;
            if (previous != null && previous.contains(c)) p += 1;
        }
        return p;
    }

    private static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) n++;
        return n;
    }
}
