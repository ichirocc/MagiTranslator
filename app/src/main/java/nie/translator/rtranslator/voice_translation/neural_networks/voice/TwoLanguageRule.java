package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Which language a two-language part is in, when neither model's own rule took it at once (Recognizer.decideTwo): each model wrote
 * its text with a score (average log probability), a text counts from the score below, and the higher score is taken. It stands
 * where the built-in Whisper compared its two rows.
 * Chosen on one half of the recorded scores and checked on the other (ColabMagi runs 52412070778: 2,059 parts of Japanese and
 * Vietnamese; 51374466999 and 51387989081: 5,348 of Japanese and Nepali), Whisper -> this: Vietnamese told to be Vietnamese 98.4 ->
 * 99.0%, Japanese beside it 97.0 -> 98.7%; Nepali 93.3 -> 93.6%, Japanese beside it 96.5 -> 97.9%; text written for sounds
 * without a voice 2.7 -> 4.0% and 1.6 -> 2.6%. Nepali beside Vietnamese was not measured.
 */
final class TwoLanguageRule {
    private TwoLanguageRule() {}

    static final double JA_FROM = -1.2, NE_FROM = -0.8, VI_FROM = -0.6;
    /** VietASR writes a word or two for sounds and for Japanese */
    static final int VI_WORDS = 3;
    /** the Nepali model writes nothing for Japanese and noise: what it writes weighs this much more */
    static final double NE_LEAD = 0.2;

    /** whether the text counts as speech of the language */
    static boolean counts(String language, String text, double score) {
        if (language == null || text == null || text.trim().isEmpty()) return false;
        switch (language) {
            case "ja": return score >= JA_FROM;
            case "ne": return score >= NE_FROM;
            case "vi": return score >= VI_FROM && text.trim().split("\\s+").length >= VI_WORDS;
            default: return false;
        }
    }

    /** 1 or 2: the row to take; 0: neither */
    static int pick(String language1, String text1, double score1, String language2, String text2, double score2) {
        boolean one = counts(language1, text1, score1), two = counts(language2, text2, score2);
        if (!one && !two) return 0;
        if (one != two) return one ? 1 : 2;
        double a = score1 + ("ne".equals(language1) ? NE_LEAD : 0), b = score2 + ("ne".equals(language2) ? NE_LEAD : 0);
        if (a == b) return "ja".equals(language2) ? 2 : 1;
        return a > b ? 1 : 2;
    }
}
