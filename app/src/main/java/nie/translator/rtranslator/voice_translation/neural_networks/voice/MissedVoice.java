package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Listening with a button, nobody heard yet: the recorder's VAD (Silero v4) answers by how loud the sound is and misses
 * quiet voices (public speech in a quiet room, its sound 250: no start within 1.5 s in 17 of 48 sentences; device
 * magi.652: 5 s over the gate "without a voice", 0.99 to Silero v5). While reads over the gate go without a voice, the
 * last {@link #WINDOW_MILLIS} are heard again every {@link #STEP_READS}, by v5 and by v4 made louder and from nothing.
 * A part starts when each hears a voice in {@link #MIN_FRAMES} frames or more: v5 alone takes music for a voice, the
 * louder v4 alone the sounds of a house and of a train.
 * <p>
 * Desk test on other speech than the line was set on (voice level work, 合格の線_始まりの聞き逃し_乗り物の音.md): late or
 * no start 25 -> 12 of 144 sentences, house, machines, train and music alone at most 4 reads a minute more. Plain Java, one
 * instance per recorder; audio thread only.
 */
final class MissedVoice {
    static final int WINDOW_MILLIS = 2000;
    /** as many reads of 1024 samples as the window holds, and how many of them must be over the gate without a voice */
    static final int WINDOW_READS = 32, MIN_MISSED = 6;
    static final int STEP_READS = 8;
    /** frames of 32 ms, of the 62 of the window */
    static final int MIN_FRAMES = 12;
    static final float VOICE = 0.5f;
    /** the last part's voice must have left the window: it would start another part */
    static final long AFTER_SPEECH_MILLIS = WINDOW_MILLIS + 300;
    /** the louder copy: its peak here, at most so many times */
    static final int PEAK = 16000, MAX_GAIN = 8;

    private final boolean[] missed = new boolean[WINDOW_READS];
    private int next = 0, sinceLook = 0;

    /** one read of the recorder; @return whether the window is to be heard again now */
    boolean read(int samples, boolean loudWithoutVoice) {
        for (int i = Math.max(1, Math.round(samples / 1024f)); i > 0; i--) {
            missed[next] = loudWithoutVoice;
            next = (next + 1) % WINDOW_READS;
            sinceLook++;
        }
        if (sinceLook < STEP_READS) return false;
        int n = 0;
        for (boolean m : missed) if (m) n++;
        if (n < MIN_MISSED) return false;
        sinceLook = 0;
        return true;
    }

    /** the last second's reads, one bit each: over the gate and no voice to the VAD */
    private int lately = 0;
    private volatile boolean likely = false;

    /** every read, also while {@link #reset} keeps the search back */
    void loud(int samples, boolean loudWithoutVoice) {
        for (int i = Math.max(1, Math.round(samples / 1024f)); i > 0; i--) lately = (lately << 1 | (loudWithoutVoice ? 1 : 0)) & 0xFFFF;
        likely = Integer.bitCount(lately) >= MIN_MISSED;
    }

    /** a sound as loud as a voice goes on that the VAD takes for none. Any thread */
    boolean likely() { return likely; }

    void reset() {
        java.util.Arrays.fill(missed, false);
        next = 0; sinceLook = 0;
    }

    /** the frames that are a voice */
    static int frames(float[] voices) {
        int n = 0;
        for (float p : voices) if (p > VOICE) n++;
        return n;
    }

    /** the first frame that is a voice, or -1 */
    static int first(float[] voices) {
        for (int i = 0; i < voices.length; i++) if (voices[i] > VOICE) return i;
        return -1;
    }

    /** the window's whole frames, louder (never softer, never clipped) */
    static short[][] louder(short[] window, int frame) {
        int peak = 1;
        for (short s : window) peak = Math.max(peak, Math.abs((int) s));
        float gain = Math.max(1f, Math.min(MAX_GAIN, PEAK / (float) peak));
        short[][] out = new short[window.length / frame][frame];
        for (int i = 0; i < out.length * frame; i++) out[i / frame][i % frame] = (short) Math.round(window[i] * gain);
        if (RustSound.on()) {
            short[] rust = window.clone();
            if (RustSound.louder(rust)) {
                boolean same = true;
                for (int i = 0; i < out.length * frame; i++) {
                    same &= out[i / frame][i % frame] == rust[i];
                    out[i / frame][i % frame] = rust[i];
                }
                RustSound.count(same);
            }
        }
        return out;
    }
}
