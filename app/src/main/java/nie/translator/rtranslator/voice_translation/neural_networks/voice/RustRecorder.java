package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Setting rustFlow: the recording in Rust (flow::recorder) beside {@link Recorder}, which still does the work. It gets
 * the same sound and the same answers of the detectors, and after each read the two states are compared: where the part
 * begins, the times, the counts, and what was handed on. A difference is counted once per field and the comparing stops
 * for that recording (one wrong step makes every later one differ). One per run of the audio thread; audio thread only.
 */
final class RustRecorder {
    static final int SPECULATE = 64, STEADY = 128;
    static final int VOICE = 1, SPEECH = 2, HOLD = 4, IN_VOICE = 8, MID_BUSY = 16, GATE_OPEN = 32, MUTED = 64, MISSED = 128, MID_FOUND = 256;
    /** what {@link #compare} is given, in this order */
    static final String[] FIELDS = {"recording", "held", "started", "last voice", "last speech", "part speech", "last cut", "recognised", "speech reads",
            "voiced reads", "carried", "lead spoken", "mid token", "ahead token", "since end", "handed", "handed samples", "handed sound"};

    private static volatile boolean failed;
    private static long asked, different;
    private static String firstDifferent;

    private long recorder;
    /** this read, set while the detectors are asked */
    long speechAt, missedStart, missedReads, missedVoiced;
    double voicing;
    boolean speech, missed, gateOpen = true;
    private long handedTimes, handedSamples, handedSound;

    static RustRecorder create(boolean on, int sampleRate, int ring, long sessionStart) {
        if (!on || failed) return null;
        try {
            RustRecorder r = new RustRecorder();
            r.recorder = nativeNew(sampleRate, ring, sessionStart);
            return r.recorder == 0 ? null : r;
        } catch (Throwable e) {   //a native library of before
            failed = true;
            return null;
        }
    }

    /** what the microphone gave: ring[from..to), circular */
    void push(float[] ring, int from, int to) {
        if (recorder == 0) return;
        if (from <= to) nativePush(recorder, ring, from, to);
        else { nativePush(recorder, ring, from, ring.length); nativePush(recorder, ring, 0, to); }
    }

    /** the user ended the recording, or it is dropped */
    void end(boolean manual) { if (recorder != 0) nativeEnd(recorder, manual); }

    void dismiss() { if (recorder != 0) nativeDismiss(recorder); }

    void handed(float[] sound) {
        handedTimes++;
        handedSamples = sound.length;
        handedSound = sound.length == 0 ? 0 : (long) Float.floatToRawIntBits(sound[0]) << 32 | Float.floatToRawIntBits(sound[sound.length - 1]) & 0xffffffffL;
    }

    /** the recorder's step for this read; {@code bits} without SPEECH, MISSED and GATE_OPEN, {@code own} without what was handed on */
    void compare(int samples, int flags, long preRoll, long timeout, long now, int bits, long sentenceFor, long[] midFound, long... own) {
        if (recorder == 0) return;
        bits |= (speech ? SPEECH : 0) | (missed ? MISSED : 0) | (gateOpen ? GATE_OPEN : 0) | (midFound != null ? MID_FOUND : 0);
        long[] in = {samples, flags, preRoll, timeout, now, speechAt, bits, Double.doubleToRawLongBits(voicing), missedStart, missedReads, missedVoiced,
                sentenceFor, midFound != null ? midFound[0] : 0, midFound != null ? midFound[1] : 0};
        long[] rust = new long[FIELDS.length];
        speech = missed = false;
        gateOpen = true;
        if (!nativeRead(recorder, in, rust)) { failed = true; release(); return; }
        long[] mine = java.util.Arrays.copyOf(own, FIELDS.length);
        mine[15] = handedTimes; mine[16] = handedSamples; mine[17] = handedSound;
        synchronized (RustRecorder.class) {
            asked++;
            for (int i = 0; i < mine.length; i++) {
                if (mine[i] == rust[i]) continue;
                different++;
                if (firstDifferent == null) firstDifferent = FIELDS[i] + " by " + (rust[i] - mine[i]);
                release();
                return;
            }
        }
    }

    void release() {
        long r = recorder;
        recorder = 0;
        if (r != 0) nativeFree(r);
    }

    static synchronized String line() {
        return asked == 0 && !failed ? "" : ", reads asked=" + asked + " different=" + different + (firstDifferent != null ? " (" + firstDifferent + ")" : "") + (failed ? " off" : "");
    }

    static native long nativeNew(int sampleRate, int ring, long sessionStart);
    static native void nativeFree(long recorder);
    static native void nativePush(long recorder, float[] ring, int from, int to);
    static native void nativeEnd(long recorder, boolean manual);
    static native void nativeDismiss(long recorder);
    static native boolean nativeRead(long recorder, long[] in, long[] state);
}
