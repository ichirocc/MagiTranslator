package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * What the recorder does with the recording at one read of the microphone: cut a part, drop silence, end, or go on.
 * The rule alone (no audio, no Android): the recorder gives the state and carries the answer out. The same rule is in
 * Rust (rtranslator-native src/flow/cut.rs {@code choose}); with the setting rustFlow (trial, off) the answer of Rust is
 * used, with this one beside it to count differences.
 */
public final class CutRule {
    static final String KEY = "rustFlow";

    /** the answers; the numbers are those of flow::cut::Choice */
    static final int GO_ON = 0, CAP = 1, SKIP_ALL = 2, END_AT_CAP = 3, PART_CAP = 4, AUTO_CAP = 5, SENTENCE = 6, STOPPED = 7,
            IDLE_END = 8, SKIP_SILENCE = 9, QUIET_END = 10, PAUSE = 11;
    /** what is on: bits of {@code flags} */
    static final int MANUAL = 1, SPLITTING = 2, KEEP_LISTENING = 4, LATENCY_GUARDS = 8, END_AT_SENTENCE = 16;

    static final int MAX_SPEECH_LENGTH_MILLIS = 29 * 1000, AUTO_PART_CAP_MILLIS = 10 * 1000, MANUAL_SILENCE_END_MILLIS = 1500;

    /** the recording at this read: times in ms on one clock, 0 = never */
    static final class State {
        int flags, samples, sampleRate;
        long now, voiceStart, preRoll, speechTimeout, lastSpeech, lastCut, lastRecognised, sessionStart, aheadAt, sentenceFor, partSpeechStart;
    }

    private CutRule() {}

    static int choose(State s) {
        boolean manual = (s.flags & MANUAL) != 0, splitting = manual && (s.flags & SPLITTING) != 0, keep = splitting && (s.flags & KEEP_LISTENING) != 0;
        long held = (long) s.samples * 1000;
        boolean said = PhraseSplit.saidSinceCut(s.lastSpeech, s.lastCut);
        int silence = PhraseSplit.silenceKeepSamples(s.sampleRate);
        if (s.now - (s.voiceStart - s.preRoll) > MAX_SPEECH_LENGTH_MILLIS || held > (long) MAX_SPEECH_LENGTH_MILLIS * s.sampleRate) {
            if (splitting && s.lastSpeech != 0 && said) return CAP;
            return keep && !PhraseSplit.idleTooLong(s.now, s.lastRecognised, s.sessionStart) ? SKIP_ALL : END_AT_CAP;
        }
        if (splitting && s.lastSpeech != 0 && said && PhraseSplit.partTooLong(s.samples, s.sampleRate)) return PART_CAP;
        if (!manual && (s.flags & LATENCY_GUARDS) != 0 && held > (long) AUTO_PART_CAP_MILLIS * s.sampleRate) return AUTO_CAP;
        if (keep && (s.flags & END_AT_SENTENCE) != 0 && said && PhraseSplit.cutAtSentence(s.aheadAt, s.sentenceFor, s.lastSpeech)) return SENTENCE;
        boolean stopped = manual && s.lastSpeech != 0 && s.now - s.lastSpeech > Math.max(s.speechTimeout, MANUAL_SILENCE_END_MILLIS);
        if (stopped && !keep) return QUIET_END;
        if (stopped) {
            if (said) return STOPPED;
            if (PhraseSplit.idleTooLong(s.now, s.lastRecognised, s.sessionStart)) return IDLE_END;
            return s.samples > silence ? SKIP_SILENCE : GO_ON;
        }
        if (keep && s.lastSpeech == 0 && s.samples > silence) return SKIP_SILENCE;
        return splitting && PhraseSplit.shouldCut(s.now, s.lastSpeech, s.lastCut, s.samples, s.sampleRate, s.partSpeechStart) ? PAUSE : GO_ON;
    }

    // ---- setting rustFlow ----
    private static volatile boolean rust;
    private static volatile String failed;
    private static long asked, different;

    static void set(boolean on) { rust = on && failed == null; }

    /** the answer the recorder follows: of Rust with the setting on, otherwise {@link #choose} */
    static int next(State s) {
        int java = choose(s);
        if (!rust) return java;
        try {
            int r = nativeChoose(s.flags, s.samples, s.sampleRate, s.now, s.voiceStart, s.preRoll, s.speechTimeout, s.lastSpeech, s.lastCut,
                    s.lastRecognised, s.sessionStart, s.aheadAt, s.sentenceFor, s.partSpeechStart);
            synchronized (CutRule.class) { asked++; if (r != java) different++; }
            return r < 0 ? java : r;
        } catch (Throwable e) {   //a native library of before
            rust = false;
            failed = e.getClass().getSimpleName();
            return java;
        }
    }

    /** the counts since the app started, for the log; null when never on */
    public static synchronized String line() {
        return failed != null ? "off after " + failed : asked == 0 ? null : "cuts asked=" + asked + " different=" + different;
    }

    /** -1 after a panic */
    static native int nativeChoose(int flags, int samples, int sampleRate, long now, long voiceStart, long preRoll, long speechTimeout, long lastSpeech,
                                   long lastCut, long lastRecognised, long sessionStart, long aheadAt, long sentenceFor, long partSpeechStart);
}
