package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/**
 * Setting rustFlow: which language a two-language part is in and which models hear it, by Rust (flow::choose) beside
 * {@link Recognizer}, which decides the first {@link #COMPARE_FIRST} parts; when all were the same, Rust decides from then on. One object per part gathers what Recognizer found out about it; at its answer
 * Rust is asked with the same facts: the same answer, read from the same facts, counts as the same. A part whose model
 * failed or that was stopped is not compared. Recognizer thread only, but for the counts.
 */
final class RustChoice {
    /** languages, and the first three answers */
    static final int JA = 0, NE = 1, VI = 2;
    static final int NEED = 16;
    static final int UNHEARD = 3, NOTHING = 4, NO_MODEL = 5;
    /** facts, two bits each in {@link #facts}: 1 no, 2 yes */
    static final int ONLY = 0, MADE_UP = 3, VOICED = 6, ANY_VOICE = 7, NEPALI_START = 8;

    private static boolean failed;
    private static long asked, different, led;
    private static String firstOne;

    private final String[] text = new String[3];
    private final double[] score = new double[3];
    private boolean noVoice, soundsVietnamese;
    private int facts;
    private double loud = -1;
    private int answer = -1;
    private boolean skip;
    private int flags = -1, speechReads, read, failedModels;
    private long audioMs;
    /** after {@link #next}: how much of the start the Nepali model hears */
    int startMs;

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
    void skip(int language) {
        skip = true;
        failedModels |= 1 << language;
    }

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

    /** the part itself. {@code models}: the languages whose model is on; {@code first}: those that may take a part by themselves (bits by language) */
    void part(int one, int two, long audioMs, int speechReads, int models, int first, boolean guard, boolean ahead) {
        flags = one < 0 || two < 0 ? -1 : one | two << 2 | models << 4 | first << 7 | (guard ? 1 << 10 : 0) | (ahead ? 1 << 11 : 0);
        this.audioMs = audioMs;
        this.speechReads = speechReads;
    }

    private int ask() {
        return nativeTwo(flags | (noVoice ? 1 << 12 : 0) | (soundsVietnamese ? 1 << 13 : 0) | failedModels << 14, audioMs, speechReads, facts, loud,
                text[JA], score[JA], text[NE], score[NE], text[VI], score[VI]);
    }

    /** the answer, or NEED + the fact to find out next (startMs: how much of the start); below 0: Rust failed */
    int next() {
        try {
            int r = flags < 0 ? -1 : ask();
            read = r;
            if (r < 0) return -1;
            startMs = (r >> 21 & 1) == 0 ? 8000 : 3000;
            if ((r & 15) != 15) { synchronized (RustChoice.class) { led++; } return r & 15; }
            return NEED + (r >> 17 & 15);
        } catch (Throwable e) {
            failed = true;
            return -1;
        }
    }

    /** the answer came from weighing both texts (it read how much of the part is loud) */
    boolean weighed() { return (read >> 4 & 1 << 12) != 0; }

    /** Rust decides once this many parts in a row since the start were answered as Java answered them */
    static final int COMPARE_FIRST = 100;

    private static Boolean ledForTest;

    /** tests: who decides from now on */
    static synchronized void led(boolean rust) { ledForTest = rust; }

    static synchronized boolean leads() { return !failed && (ledForTest != null ? ledForTest : different == 0 && asked >= COMPARE_FIRST); }

    void compare() {
        if (skip || answer < 0 || flags < 0) return;
        try {
            int known = known();
            int r = ask() & 0x1FFFF;
            synchronized (RustChoice.class) {
                asked++;
                if (r != (answer | known << 4)) {
                    different++;
                    //numbers only: the answers, the facts read and the scores, never a text
                    if (firstOne == null) firstOne = "java " + answer + " " + Integer.toHexString(known) + ", rust " + (r & 15) + " " + Integer.toHexString(r >> 4)
                            + ", part " + Integer.toHexString(flags) + ", facts " + Integer.toHexString(facts) + ", scores " + Arrays.toString(score);
                }
            }
        } catch (Throwable e) {   //a native library of before
            failed = true;
        }
    }

    static synchronized String line() { return asked == 0 && !failed ? "" : ", choices by rust=" + led + " asked=" + asked + " different=" + different + (firstOne == null ? "" : " (" + firstOne + ")") + (failed ? " off" : ""); }

    /** the answer in the low 4 bits (15: a fact is missing), the facts read (13 bits), the missing fact (4 bits), whether only the
     *  first 3 s are wanted; -1 after a panic */
    static native int nativeTwo(int flags, long audioMs, int speechReads, int facts, double loud, String ja, double jaScore, String ne, double neScore, String vi, double viScore);
}
