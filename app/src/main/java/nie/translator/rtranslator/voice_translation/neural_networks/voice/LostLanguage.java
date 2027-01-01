package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * One part of the centre mic with Japanese and Vietnamese in it, one after the other: it is answered in one language and the
 * other one is lost. The part is looked at again in windows of two seconds; the stretch of the lost language is cut out and
 * heard by its own model as a row of its own. Plain Java, tested without the device.
 *
 * Desk (Parakeet v5, VietASR v4; public voices, a Vietnamese and a Japanese sentence in one part of 3 to 14 s): the app wrote
 * one language of all 500 and lost the other, the Vietnamese one 432 times. With this
 * 374 of the 500 get the other one back (Vietnamese 341 of 432, Japanese 33 of 68). Of 1,846 parts in one language (one and two
 * speakers, 1 to 14 s) none gets a row; of 220 with Japanese in a strong Vietnamese accent (synthetic) 4 do.
 */
final class LostLanguage {
    static final int RATE = SecondVoice.RATE, WINDOW = SecondVoice.WINDOW, STEP = SecondVoice.STEP;
    static final int NONE = 0, JA = 1, VI = 2;
    /** a window is Japanese when its text is this sure (CTC head) and its sound this far from Vietnamese */
    static final double JA_SURE = SecondVoice.SURE, JA_SOUND = -4;
    /** a window is Vietnamese when it sounds so and VietASR writes so many words this sure */
    static final double VI_SCORE = -0.3;
    static final int VI_WORDS = 3;
    /** the lost Japanese stretch is a row from this sureness on (CTC head) */
    static final double JA_ROW = -0.25;
    /** a part answered in Japanese is looked at only when VietASR wrote this much for all of it */
    static final double VI_WHOLE = -0.6;
    private static final int FRAME = RATE / 50, QUIET = RATE / 5;

    private LostLanguage() { }

    /** where the windows begin; none for a part that is one window itself */
    static int[] windows(int length) {
        if (length <= WINDOW) return new int[0];
        int[] starts = new int[(length - STEP + STEP - 1) / STEP];
        for (int i = 0; i < starts.length; i++) starts[i] = i * STEP;
        return starts;
    }

    static boolean japanese(String text, double ctcSure, double sounds) {
        return sounds <= JA_SOUND && ctcSure >= JA_SURE && SecondVoice.bare(text).length() >= SecondVoice.MIN_LETTERS;
    }

    static boolean soundsVietnamese(double sounds) { return sounds > 0; }

    static boolean vietnamese(String text, double score) { return score >= VI_SCORE && AsrDoubt.words(text) >= VI_WORDS; }

    static boolean worthLooking(String text, double score) { return score >= VI_WHOLE && AsrDoubt.words(text) >= VI_WORDS; }

    /**
     * The longest stretch of the language {@code lost}, as samples {from, to}; null: there is none, or no window is surely of
     * the other language (Japanese with a strong Vietnamese accent sounds Vietnamese here and there).
     * A side with a window of the other language is cut at the quietest place near it, the other side runs to the end.
     */
    static int[] stretch(int[] kinds, int lost, float[] audio) {
        int from = -1, to = -1;
        for (int i = 0; i < kinds.length; i++) {
            if (kinds[i] != lost) continue;
            int end = i;
            for (int j = i + 1; j < kinds.length && (kinds[j] == lost || kinds[j] == NONE); j++) if (kinds[j] == lost) end = j;
            if (from < 0 || end - i > to - from) { from = i; to = end; }
            i = end;
        }
        if (from < 0) return null;
        boolean before = false, after = false;
        for (int i = 0; i < kinds.length; i++) {
            boolean other = kinds[i] != NONE && kinds[i] != lost;
            before |= other && i < from;
            after |= other && i > to;
        }
        if (!before && !after) return null;
        int begin = before ? quietest(audio, from * STEP - STEP, from * STEP + STEP) : 0;
        int windowEnd = Math.min(audio.length, to * STEP + WINDOW);
        int end = after ? quietest(audio, windowEnd - STEP - QUIET, windowEnd + STEP - QUIET) : audio.length;
        return end - begin >= STEP ? new int[]{begin, end} : null;
    }

    /** the middle of the quietest 0.2 s that begins between the two places */
    private static int quietest(float[] audio, int low, int high) {
        low = Math.max(0, low);
        high = Math.min(audio.length - QUIET, high);
        int best = low;
        double least = Double.MAX_VALUE;
        for (int at = low; at < high; at += FRAME) {
            double sum = 0;
            for (int i = at; i < at + QUIET; i++) sum += (double) audio[i] * audio[i];
            if (sum < least) { least = sum; best = at; }
        }
        return best + QUIET / 2;
    }
}
