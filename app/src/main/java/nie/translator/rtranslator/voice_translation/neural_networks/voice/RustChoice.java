package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/**
 * Setting rustFlow: which language a two-language part is in and which models hear it, by Rust (flow::choose) beside
 * {@link Recognizer}, which still decides. One object per part gathers what Recognizer found out about it; at its answer
 * Rust is asked with the same facts: the same answer, read from the same facts, counts as the same. A part whose model
 * failed or that was stopped is not compared. Recognizer thread only, but for the counts.
 */
final class RustChoice {
    /** languages, and the first three answers */
    static final int JA = 0, NE = 1, VI = 2;
    static final int UNHEARD = 3, NOTHING = 4, NO_MODEL = 5;
    /** facts, two bits each in {@link #facts}: 1 no, 2 yes */
    static final int ONLY = 0, MADE_UP = 3, VOICED = 6, ANY_VOICE = 7, NEPALI_START = 8;

    private static boolean failed;
    private static long asked, different;
    private static String firstOne;

    private final String[] text = new String[3];
    private final double[] score = new double[3];
    private boolean noVoice, soundsVietnamese;
    private int facts;
    private double loud = -1;
    private int answer = -1;
    private boolean skip;

    /** null: off */
    static RustChoice create(boolean on) { return on && !failed ? new RustChoice() : null; }

    static int of(String language) {
        return "ja".equals(language) ? JA : "ne".equals(language) ? NE : "vi".equals(language) ? VI : -1;
    }

    void heard(int language, String t, double s) {
        text[language] = t == null ? "" : t;
        score[language] = s;
    }

    void japanese(String t, double s, boolean withoutVoice, double vietnamese) {
        heard(JA, t, s);
        noVoice = withoutVoice;
        soundsVietnamese = vietnamese > 0;
    }

    /** @return {@code yes}, for the condition it stands in */
    boolean fact(int which, boolean yes) {
        facts |= (yes ? 2 : 1) << 2 * which;
        return yes;
    }

    double loud(double seconds) { return loud = seconds; }

    void answer(int a) { answer = a; }

    /** a model failed or was not there: the part goes another way in Rust */
    void skip() { skip = true; }

    /** what Rust reads, by the bits of flow::choose::Need */
    private int known() {
        int k = 0;
        for (int l = 0; l < 3; l++) {
            if (text[l] != null) k |= 1 << l;
            if (has(ONLY + l)) k |= 1 << 4 + l;
            if (has(MADE_UP + l)) k |= 1 << 9 + l;
        }
        return k | (has(NEPALI_START) ? 1 << 3 : 0) | (has(VOICED) ? 1 << 7 : 0) | (has(ANY_VOICE) ? 1 << 8 : 0) | (loud >= 0 ? 1 << 12 : 0);
    }

    private boolean has(int which) { return (facts >> 2 * which & 3) != 0; }

    /** @param models the languages whose model is on; @param first those that may take a part by themselves (bits by language) */
    void compare(int one, int two, long audioMs, int speechReads, int models, int first, boolean guard, boolean ahead) {
        if (skip || answer < 0 || one < 0 || two < 0) return;
        try {
            int known = known();
            int r = nativeTwo(one | two << 2 | models << 4 | first << 7 | (guard ? 1 << 10 : 0) | (ahead ? 1 << 11 : 0) | (noVoice ? 1 << 12 : 0)
                    | (soundsVietnamese ? 1 << 13 : 0), audioMs, speechReads, facts, loud, text[JA], score[JA], text[NE], score[NE], text[VI], score[VI]);
            synchronized (RustChoice.class) {
                asked++;
                if (r != (answer | known << 4)) {
                    different++;
                    //numbers only: the answers, the facts read and the scores, never a text
                    if (firstOne == null) firstOne = "java " + answer + " " + Integer.toHexString(known) + ", rust " + (r & 15) + " " + Integer.toHexString(r >> 4)
                            + ", langs " + one + two + ", facts " + Integer.toHexString(facts) + ", scores " + Arrays.toString(score);
                }
            }
        } catch (Throwable e) {   //a native library of before
            failed = true;
        }
    }

    static synchronized String line() { return asked == 0 && !failed ? "" : ", choices asked=" + asked + " different=" + different + (firstOne == null ? "" : " (" + firstOne + ")") + (failed ? " off" : ""); }

    /** the answer in the low 4 bits (15: a fact is missing), the facts read above them; -1 after a panic */
    static native int nativeTwo(int flags, long audioMs, int speechReads, int facts, double loud, String ja, double jaScore, String ne, double neScore, String vi, double viScore);
}
