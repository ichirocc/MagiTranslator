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

    /** speechSamples: the reads judged near speech, added up */
    public static boolean noVoice(long speechSamples, int voicedReads, int sampleRate) {
        return voicedReads == 0 && speechSamples * 1000 >= (long) NO_VOICE_MIN_MILLIS * sampleRate;
    }
}
