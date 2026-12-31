package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Where an automatic recording begins and ends with the setting micSteadyCut (trial, off by default; off: the recorder
 * works as before). Measured on public speech and household sounds replayed through the recorder's rules (tools/mic_cut):
 * a shorter pre-roll and a shorter wait for every recording (350 ms / 500 ms) left as many recordings without speech as
 * before and cut the beginning of about 70% of what was said (now: 36%), so these are not simply made shorter:
 * <ul>
 * <li>the pre-roll counts from the first read of near speech, not from the read that confirmed it (three reads later:
 *     up to 0.4 s of the pre-roll was used up by the confirmation);</li>
 * <li>the wait after speech is shorter only once the recording is long, and what was recorded since such a cut goes into
 *     the next recording, so nothing between the two is lost;</li>
 * <li>a recording with {@link #NO_VOICE_MIN_MILLIS} of "speech" and not one voiced read is not recognised.</li>
 * </ul>
 * Plain Java (no Android), no state.
 */
public final class AutoCut {
    private AutoCut() {}

    public static final String KEY = "micSteadyCut";
    /** a recording this long ends at a shorter pause */
    static final int LONG_MILLIS = 8000;
    /** ...of this much (the voice detector itself has waited 300 ms before it) */
    static final int LONG_WAIT_MILLIS = 600;
    /** after such a cut, speech starting within this time takes everything since the cut with it */
    static final int CARRY_MILLIS = 3000;
    /** near speech this long has a vowel in it; a few reads less tell nothing (quiet short replies had 0 of 3 voiced) */
    static final int NO_VOICE_MIN_MILLIS = 800;

    /** the quiet that ends a recording of heldMillis; never more than the user's own setting */
    public static int waitMillis(long heldMillis, int userMillis) {
        return heldMillis < LONG_MILLIS ? userMillis : Math.min(userMillis, LONG_WAIT_MILLIS);
    }

    /**
     * Samples before now that a starting recording holds.
     *
     * @param preRoll     the user's setting, in samples
     * @param run         samples since the first read of the near speech that starts it (that read included)
     * @param sinceEnd    samples since the last recording ended (Long.MAX_VALUE: none)
     * @param endedEarly  that one ended at the shorter wait
     */
    public static int startSamples(int preRoll, int run, long sinceEnd, boolean endedEarly, int sampleRate) {
        if (endedEarly && sinceEnd <= (long) CARRY_MILLIS * sampleRate / 1000) return (int) sinceEnd;
        return (int) Math.min((long) preRoll + run, sinceEnd);   //never what the last recording already held
    }

    /** the end of a part looked at: {@link #TAIL_MILLIS} of it, with this much before it for the voice detector */
    static final int TAIL_MILLIS = 300, TAIL_HEARD_MILLIS = 1500;
    static final float TAIL_VOICE = 0.5f;
    static final double TAIL_LEVEL = 0.5;
    /** a part is held open this long at most for a voice only this check hears (a television as loud as the speaker) */
    public static final int TAIL_HOLD_MILLIS = 3000;

    /**
     * Whether somebody still speaks at the end of a part the recorder takes for quiet. Device 12-30 (magi.652): the
     * recorder's detector lost a soft voice, 10 recordings of 10 ended at the voice's own level, and the recogniser made up
     * the rest of the sentence. True when the last 0.3 s holds a voice (PartVoice) and is at least half as loud
     * as the louder part of the speech before it. Desk, 120 public clips with noise 5 to 20 dB under the voice: in the middle of
     * speech true in 92 to 93%, 0.7 s after the end never; another voice after the speaker, 8 dB softer 7%, as loud 41%.
     * The voice detector depends on the level, so it hears a soft end louder (PartVoice.forCheck): 200 public clips at
     * -57 dBFS, in the middle of speech 72% -> 97%, 0.7 s after the end 0% -> 3.5%.
     *
     * @param voices PartVoice.voices of PartVoice.forCheck of the last TAIL_HEARD_MILLIS
     */
    static boolean goesOn(float[] part, float[] voices, int sampleRate) {
        boolean java = stillVoice(part, voices, sampleRate);
        int rust = RustSound.on() ? RustSound.goesOn(part, voices, sampleRate) : -1;
        if (rust >= 0) RustSound.count(rust > 0 == java);
        return rust >= 0 ? rust > 0 : java;
    }

    private static boolean stillVoice(float[] part, float[] voices, int sampleRate) {
        int tail = TAIL_MILLIS * sampleRate / 1000, frame = sampleRate / 50, n = frame == 0 ? 0 : part.length / frame;
        if (part.length < 2 * tail || n == 0) return false;
        boolean voice = false;
        for (int i = Math.max(0, voices.length - 10); i < voices.length; i++) voice |= voices[i] >= TAIL_VOICE;
        if (!voice) return false;
        double[] level = new double[n];
        for (int i = 0; i < n; i++) level[i] = power(part, i * frame, (i + 1) * frame);
        java.util.Arrays.sort(level);
        return power(part, part.length - tail, part.length) >= TAIL_LEVEL * TAIL_LEVEL * level[Math.min(n - 1, n * 4 / 5)];
    }

    private static double power(float[] x, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) s += x[i] * x[i];
        return s / (to - from);
    }

    /** speechSamples: the reads judged near speech, added up */
    public static boolean noVoice(long speechSamples, int voicedReads, int sampleRate) {
        return voicedReads == 0 && speechSamples * 1000 >= (long) NO_VOICE_MIN_MILLIS * sampleRate;
    }
}
