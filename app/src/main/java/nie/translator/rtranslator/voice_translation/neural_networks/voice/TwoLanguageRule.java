package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Which language a two-language part is in, when neither model's own rule took it at once (Recognizer.decideTwo): each model wrote
 * its text with a score (average log probability), a text counts from the score below, and the higher score is taken. It stands
 * where the built-in Whisper compared its two rows.
 * Far too few words for the sound's length are no speech: a model writes a word now and then for noise.
 * Chosen on one half of the recorded scores and checked on the other (ColabMagi runs 52412070778: 2,059 parts of Japanese and
 * Vietnamese; 51374466999 and 51387989081: 5,348 of Japanese and Nepali), Whisper -> this: Vietnamese told to be Vietnamese 98.4 ->
 * 99.0%, Japanese beside it 97.0 -> 98.7%; Nepali 93.3 -> 93.5%, Japanese beside it 96.5 -> 97.9%; text written for sounds
 * without a voice 2.7 -> 0.0% and 1.6 -> 2.1% (without the length 4.0 and 2.6%). Nepali beside Vietnamese was not measured.
 */
final class TwoLanguageRule {
    private TwoLanguageRule() {}

    static final double JA_FROM = -1.2, NE_FROM = -0.8, VI_FROM = -0.6;
    /** VietASR writes a word or two for sounds and for Japanese */
    static final int VI_WORDS = 3;
    /** fewer words count from this score: a reply of one or two words (vâng, không, dạ được). ColabMagi asr/lang_vi.py, run
     *  52675805978 (v4), chosen on machines 0-5 and checked on 6-11: Vietnamese replies of 1 or 2 words told to be Vietnamese
     *  14 -> 28 of 64 (written right 7 -> 15); Japanese taken for Vietnamese 2 of 897 before and after, sounds without a voice
     *  written 2 of 156 before and after; Japanese with a strong Vietnamese accent (synthetic voices, asr/vi_accent.py) 454 -> 460
     *  of 855 told to be Vietnamese */
    static final double VI_SHORT_FROM = -0.3;
    /** the Nepali model writes nothing for Japanese and noise: what it writes weighs this much more */
    static final double NE_LEAD = 0.2;

    /** the least words (Vietnamese) or characters (Nepali, Japanese) in a second of sound, after the quiet the recorder keeps */
    static final double VI_PACE = 1.2, NE_PACE = 4, JA_PACE = 1.5;
    static final double KEPT_SECONDS = 1.5, LEAST_SECONDS = 0.5;

    /** the seconds of 16 kHz sound at least a tenth as loud as its loudest 20 ms: in loud noise, all of it */
    static double loudSeconds(float[] pcm) {
        int frame = 320, n = pcm.length / frame;
        double[] level = new double[n];
        double top = 0;
        for (int i = 0; i < n; i++) {
            double sum = 0;
            for (int k = i * frame; k < (i + 1) * frame; k++) sum += pcm[k] * pcm[k];
            level[i] = Math.sqrt(sum / frame);
            top = Math.max(top, level[i]);
        }
        int loud = 0;
        for (double l : level) if (l > Math.max(0.1 * top, 0.002)) loud++;
        return loud * 0.02;
    }

    /** whether the text is too short for so much sound */
    static boolean tooFew(String language, String text, double loudSeconds) {
        double seconds = Math.max(LEAST_SECONDS, loudSeconds - KEPT_SECONDS);
        String t = text.trim();
        if ("vi".equals(language)) return t.split("\\s+").length < VI_PACE * seconds;
        return t.length() < ("ne".equals(language) ? NE_PACE : JA_PACE) * seconds;
    }

    /** a Japanese text under SHORT_LETTERS letters scoring under SHORT_FROM is a misheard word */
    static final int SHORT_LETTERS = 7;
    static final double SHORT_FROM = -0.6;

    /**
     * L-04 (device log of magi.627: five letters at -0.71, written for a sound beside a television, were translated):
     * whether a short Japanese text is too unsure to be taken. AsrDoubt leaves texts under 7 letters alone, and JA_FROM
     * lets every score through. Measured on the desk with the app's model: of 196 short replies of public speakers
     * and 40 of one voice in quiet none scores under the line (the lowest exactly right one -0.30, that voice -0.48);
     * with noise as loud as the voice 7 short texts fall under it (2 public, 5 of that voice), every one wrong by half
     * of its sounds or more. Asked by Recognizer.usable behind the setting dualGuard.
     */
    static boolean shortUnsure(String text, double score) {
        if (text == null || !(score < SHORT_FROM)) return false;   //a score that is not a number decides nothing
        int letters = 0;
        for (int i = 0; i < text.length(); i++) if (Character.isLetterOrDigit(text.charAt(i))) letters++;
        return letters > 0 && letters < SHORT_LETTERS;
    }

    /** whether the text counts as speech of the language */
    static boolean counts(String language, String text, double score, double loudSeconds) {
        if (language == null || text == null || text.trim().isEmpty() || tooFew(language, text, loudSeconds)) return false;
        switch (language) {
            case "ja": return score >= JA_FROM;
            case "ne": return score >= NE_FROM;
            case "vi": return score >= VI_FROM && (text.trim().split("\\s+").length >= VI_WORDS || score >= VI_SHORT_FROM);
            default: return false;
        }
    }

    /** 1 or 2: the row to take; 0: neither */
    static int pick(String language1, String text1, double score1, String language2, String text2, double score2, double loudSeconds) {
        boolean one = counts(language1, text1, score1, loudSeconds), two = counts(language2, text2, score2, loudSeconds);
        if (!one && !two) return 0;
        if (one != two) return one ? 1 : 2;
        double a = score1 + ("ne".equals(language1) ? NE_LEAD : 0), b = score2 + ("ne".equals(language2) ? NE_LEAD : 0);
        if (a == b) return "ja".equals(language2) ? 2 : 1;
        return a > b ? 1 : 2;
    }
}
