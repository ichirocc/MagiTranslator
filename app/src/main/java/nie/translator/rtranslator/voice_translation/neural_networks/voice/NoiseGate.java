package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/**
 * Tells near speech from the sound of the room. In the face-to-face mode the phone lies between the two
 * speakers, a few tens of centimetres from each mouth, while other people's conversation, a television in the
 * next room, a public address or a fan are farther away: near speech is clearly louder than that background.
 * <p>
 * The background is the {@link #PERCENTILE}th percentile of the block levels of the last {@link #WINDOW_BLOCKS}
 * blocks (about 6 s), every block counted. Speech has gaps between syllables and phrases, so while someone
 * talks this stays at the level of the room; a sound that does not stop (a fan, a machine) becomes the
 * background within a few seconds, and a single bang does not move it. A block counts as near speech only
 * when its level is at least {@link #NEAR_SPEECH_RATIO} times the background (about 8 dB).
 * <p>
 * Among many people (a hall, a dining room, an event) the room's sound is itself speech, rising and falling,
 * and the VAD hears speech nearly all the time. Two things keep it out: the background is also the median of
 * the blocks that were not near speech (the crowd's usual level, never raised by the speaker's own syllables),
 * and a recording starts only after {@link #START_BLOCKS} near blocks in a row (about 100 ms): a passing peak
 * of a voice in the crowd does not start one. The audio before the start is kept by the recorder, so the
 * beginning of the sentence is not lost.
 * <p>
 * The gate learns the room in about a second after the mode starts; before that a crowd can start one
 * recording (someone talking the moment the mode opens must not be cut off). It is kept while the mode runs:
 * the mic closing and opening around each translation does not reset it.
 * <p>
 * Only the decision to start or continue a recording uses it: the audio given to the speech recogniser is not
 * changed. Plain Java (no Android), one instance per recording thread; not thread-safe.
 */
public final class NoiseGate {
    /** 1 to 1: near speech must be this many times louder (RMS) than the background: 2.5 = 8 dB */
    public static final double NEAR_SPEECH_RATIO = 2.5;
    /**
     * n to n (several people around the phone, or one person speaking to a group): the speaker is 1 to 3 m away,
     * so the voice is only this many times louder than the room: 1.6 = 4 dB
     */
    public static final double GROUP_SPEECH_RATIO = 1.6;
    /** blocks of about 32 ms (512 samples at 16 kHz) kept: about 6 s */
    static final int WINDOW_BLOCKS = 190;
    /** the background is this percentile of the window */
    static final int PERCENTILE = 10;
    /** background of a quiet room, 16-bit RMS; never taken lower (silence must not make any faint sound speech) */
    static final double MIN_BACKGROUND = 60;
    /** a background louder than this is not trusted (the gate then asks no more than this times the ratio) */
    static final double MAX_BACKGROUND = 3000;
    /** blocks needed before their percentile is trusted (about 1 s) */
    static final int MIN_BLOCKS_FOR_PERCENTILE = 30;
    /** magi.214: quiet blocks needed before their median counts (about 0.3 s) */
    static final int MIN_NOT_NEAR_BLOCKS = 10;
    /** near blocks in a row needed to start a recording (about 100 ms) */
    public static final int START_BLOCKS = 3;
    /**
     * A steady loud sound (running water, a fan, a range hood) varies little from block to block, so near speech
     * only has to rise above the sound's own upper level (its 90th percentile) by this much, not the full ratio
     * over its median: with water as loud as the voice (5 dB under it) the old ratio heard 29% of the speech
     * blocks, this 79%, while water alone was near in 0.4% of blocks (single blocks; a start needs
     * START_BLOCKS in a row and the VAD). Desk test: tools-free simulation, real Japanese speech + synthetic water.
     */
    static final double STEADY_MARGIN = 1.2;
    /** ...never less than this many times the background */
    static final double STEADY_MIN_RATIO = 1.3;
    /** only for a loud background (16-bit RMS): a quiet room keeps the full ratio */
    static final double STEADY_MIN_BACKGROUND = 300;

    private final Window all = new Window(), notNear = new Window();
    private double background = MIN_BACKGROUND * 2;
    private int nearRun = 0;
    private double ratio = NEAR_SPEECH_RATIO;
    private double threshold = background * NEAR_SPEECH_RATIO;

    public NoiseGate() {}

    /** @param ratio how many times louder than the background near speech is ({@link #NEAR_SPEECH_RATIO}, {@link #GROUP_SPEECH_RATIO}) */
    public NoiseGate(double ratio) { this.ratio = ratio; this.threshold = background * ratio; }

    /** magi.322: the threshold is never over this (16-bit RMS); infinite = no cap (the live gate) */
    private double maxThreshold = Double.POSITIVE_INFINITY;

    /** magi.378: the cap in use (infinite: none), for the mic A/B line */
    public double maxThreshold() { return maxThreshold; }

    /** magi.372 (SceneControl): the cap changed while listening (infinite: none) */
    public void setMaxThreshold(double cap) {
        maxThreshold = cap;
        threshold = Math.min(background * ratio, maxThreshold);
    }

    /** magi.322 (mic A/B, variant B): as {@link #NoiseGate(double)}, the threshold capped at {@code maxThreshold} */
    public NoiseGate(double ratio, double maxThreshold) { this(ratio); this.maxThreshold = maxThreshold; this.threshold = Math.min(threshold, maxThreshold); }

    /**
     * RMS of buffer[begin..end) read circularly (end before begin wraps around; end may equal the length),
     * 16-bit scale; 0 for an empty range.
     */
    public static double rms(short[] buffer, int begin, int end) {
        int len = buffer.length;
        if (len == 0) return 0;
        int n = end >= begin ? end - begin : len - begin + end;   // counted, so end == len cannot loop forever
        double sum = 0;
        for (int k = 0, i = begin; k < n; k++, i = (i + 1) % len) {
            double v = buffer[i];
            sum += v * v;
        }
        return n == 0 ? 0 : Math.sqrt(sum / n);
    }

    /** Whether a block of this level is loud enough, over the current background, to be near speech. */
    public boolean isNear(double blockRms) {
        return blockRms >= threshold;
    }

    /**
     * Adds a block and updates the background. Call it for every block, except while the app itself is speaking
     * (its own voice is not the room's sound).
     */
    public void observe(double blockRms) { observe(blockRms, false); }

    /**
     * magi.292: as {@link #observe(double)}; {@code voiceHeard} = the VAD heard speech in this block. Such a block is
     * not taken as the room's quiet level even when under the threshold: a speaker just under it (a TV raised the
     * background) otherwise fed the quiet median with their own voice, the threshold rose further and they were
     * never heard again (device magi.287: three periods without a response next to a TV).
     */
    public void observe(double blockRms, boolean voiceHeard) {
        boolean near = isNear(blockRms);
        all.add(blockRms);
        if (!near && !voiceHeard) notNear.add(blockRms);
        // the percentile of every block only once there is about a second of them: from the first few blocks
        // alone (someone talking as the mic opens) it would be the speech's own level
        double p = all.count >= MIN_BLOCKS_FOR_PERCENTILE ? all.percentile(PERCENTILE) : 0;
        //magi.214: the median of a third of a second of quiet blocks at least (one block set it at once: a soft first
        //syllable under the threshold became the room's level and raised the threshold over the speaker)
        if (notNear.count >= MIN_NOT_NEAR_BLOCKS) p = Math.max(p, notNear.percentile(50));
        if (p > 0) background = Math.max(MIN_BACKGROUND, Math.min(MAX_BACKGROUND, p));
        threshold = background * ratio;
        if (notNear.count >= MIN_BLOCKS_FOR_PERCENTILE && background >= STEADY_MIN_BACKGROUND) {
            double steady = Math.max(background * STEADY_MIN_RATIO, notNear.percentile(90) * STEADY_MARGIN);
            threshold = Math.min(threshold, steady);
        }
        threshold = Math.min(threshold, maxThreshold);
    }

    /**
     * Whether a recording may start now: {@code nearSpeech} is this block's verdict (the VAD hears speech and the
     * block is near); true once there were {@link #START_BLOCKS} such blocks in a row. Call it once per block.
     */
    public boolean startConfirmed(boolean nearSpeech) {
        nearRun = nearSpeech ? nearRun + 1 : 0;
        return nearRun >= START_BLOCKS;
    }

    /** the last {@link #WINDOW_BLOCKS} levels added */
    private static final class Window {
        private final double[] values = new double[WINDOW_BLOCKS];
        private final double[] sorted = new double[WINDOW_BLOCKS];
        private int count = 0, next = 0;

        void add(double v) {
            values[next] = v;
            next = (next + 1) % WINDOW_BLOCKS;
            if (count < WINDOW_BLOCKS) count++;
        }

        void clear() { count = 0; next = 0; }

        double percentile(int pct) {
            System.arraycopy(values, 0, sorted, 0, count);
            Arrays.sort(sorted, 0, count);
            return sorted[Math.min(count - 1, (count * pct) / 100)];
        }
    }

    /** magi.292: forgets the room (a listening that starts again after the screen was left may be in another room) */
    public void reset() {
        all.clear(); notNear.clear();
        background = MIN_BACKGROUND * 2;
        threshold = Math.min(background * ratio, maxThreshold);
        nearRun = 0;
    }

    /** how many times louder than the background near speech has to be */
    public double ratio() {
        return ratio;
    }

    /** the level a block needs to be near speech now */
    public double threshold() {
        return threshold;
    }

    public double background() {
        return background;
    }
}
