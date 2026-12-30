package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * What the recorder does with the recording at one read of the microphone: cut a part, drop silence, end, or go on.
 * The rule alone (no audio, no Android): the recorder gives the state and carries the answer out. The same rule is in
 * Rust (rtranslator-native src/flow/cut.rs {@code choose}); with the setting rustFlow (trial, off) the answer of Rust is
 * used, with this one beside it to count differences.
 */
public final class CutRule {
    public static final String KEY = "rustFlow";

    /** the answers; the numbers are those of flow::cut::Choice */
    static final int GO_ON = 0, CAP = 1, SKIP_ALL = 2, END_AT_CAP = 3, PART_CAP = 4, AUTO_CAP = 5, SENTENCE = 6, STOPPED = 7,
            IDLE_END = 8, SKIP_SILENCE = 9, QUIET_END = 10, PAUSE = 11;
    /** what is on: bits of {@code flags} */
    static final int MANUAL = 1, SPLITTING = 2, KEEP_LISTENING = 4, LATENCY_GUARDS = 8, END_AT_SENTENCE = 16, MID_SENTENCE = 32;
    /** what {@link #hear} answers (bits) */
    static final int HEAR_MID = 1, HEAR_AHEAD = 2;

    static final int MAX_SPEECH_LENGTH_MILLIS = 29 * 1000, AUTO_PART_CAP_MILLIS = 10 * 1000, MANUAL_SILENCE_END_MILLIS = 1500;

    /** the recording at this read: times in ms on one clock, 0 = never */
    static final class State {
        int flags, samples, sampleRate;
        long now, voiceStart, preRoll, speechTimeout, lastSpeech, lastCut, lastRecognised, sessionStart, aheadAt, sentenceFor, partSpeechStart;
        /** for {@link #hear}: the last hearing mid-speech and ahead, the speech time last heard ahead for, one is out */
        long lastMid, lastAhead, heardFor;
        boolean midBusy;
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

    /** conversation mode: whether the part so far is heard at this read, while somebody speaks (HEAR_MID) or once it went
     *  quiet (HEAR_AHEAD) */
    static int hear(State s) {
        int keep = MANUAL | SPLITTING | KEEP_LISTENING;
        if ((s.flags & keep) != keep) return 0;
        int r = 0;
        if ((s.flags & MID_SENTENCE) != 0 && s.partSpeechStart > s.lastCut && s.now - s.lastSpeech < PhraseSplit.HEAR_AHEAD_QUIET_MILLIS
                && PhraseSplit.hearMidSpeech(s.now, s.partSpeechStart, s.lastMid, s.midBusy, s.lastAhead)
                && !PhraseSplit.midTooLate(s.samples, s.sampleRate)) r |= HEAR_MID;
        if ((s.flags & END_AT_SENTENCE) != 0 && PhraseSplit.hearAhead(s.now, s.lastSpeech, s.lastCut, s.heardFor)) r |= HEAR_AHEAD;
        return r;
    }

    // ---- setting rustFlow ----
    private static volatile boolean rust;
    private static volatile String failed;
    private static long asked, different;

    static void set(boolean on) {
        rust = on && failed == null;
        RustSound.set(on);
    }

    static boolean on() { return rust; }

    /** the answer the recorder follows: of Rust with the setting on, otherwise {@link #choose} */
    static int next(State s) {
        int java = choose(s);
        if (!rust) return java;
        try {
            int r = nativeChoose(s.flags, s.samples, s.sampleRate, s.now, s.voiceStart, s.preRoll, s.speechTimeout, s.lastSpeech, s.lastCut,
                    s.lastRecognised, s.sessionStart, s.aheadAt, s.sentenceFor, s.partSpeechStart);
            synchronized (CutRule.class) { asked++; if (r != java) different++; }
            return r < 0 ? java : r;
        } catch (Throwable e) { return off(e, java); }
    }

    /** a native library of before, or a failure: the rule of Java for the rest of the run */
    private static int off(Throwable e, int java) {
        rust = false;
        failed = e.getClass().getSimpleName();
        return java;
    }

    private static long hearAsked, hearDifferent, quietAsked, quietDifferent;

    /** {@link #hear}, answered by Rust with the setting on */
    static int hearNow(State s) {
        int java = hear(s);
        if (!rust) return java;
        try {
            int r = nativeHear(s.flags, s.samples, s.sampleRate, s.now, s.lastSpeech, s.lastCut, s.partSpeechStart, s.lastMid, s.midBusy, s.lastAhead, s.heardFor);
            synchronized (CutRule.class) { hearAsked++; if (r != java) hearDifferent++; }
            return r < 0 ? java : r;
        } catch (Throwable e) { return off(e, java); }
    }

    /** where a part at the length cap is cut (PhraseSplit.quietestCut), answered by Rust with the setting on */
    static int quietest(float[] part, int sampleRate) {
        int java = PhraseSplit.quietestCut(part, sampleRate);
        if (!rust) return java;
        try {
            int r = nativeQuietest(part, sampleRate);
            synchronized (CutRule.class) { quietAsked++; if (r != java) quietDifferent++; }
            return r < 0 || r > part.length ? java : r;
        } catch (Throwable e) { return off(e, java); }
    }

    /** the counts since the app started, for the log; null when never on */
    public static synchronized String line() {
        return failed != null ? "off after " + failed : asked == 0 ? null : "cuts asked=" + asked + " different=" + different
                + ", hearings asked=" + hearAsked + " different=" + hearDifferent + ", quietest places asked=" + quietAsked + " different=" + quietDifferent + RustGate.line() + RustSound.line() + RustRecorder.line() + RustChoice.line() + HeldPart.line();
    }

    /** -1 after a panic */
    static native int nativeChoose(int flags, int samples, int sampleRate, long now, long voiceStart, long preRoll, long speechTimeout, long lastSpeech,
                                   long lastCut, long lastRecognised, long sessionStart, long aheadAt, long sentenceFor, long partSpeechStart);

    static native int nativeHear(int flags, int samples, int sampleRate, long now, long lastSpeech, long lastCut, long partSpeechStart, long lastMid,
                                 boolean midBusy, long lastAhead, long heardFor);

    static native int nativeQuietest(float[] part, int sampleRate);
}
