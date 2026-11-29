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
 * Only the decision to start or continue a recording uses it: the audio given to the speech recogniser is not
 * changed. Plain Java (no Android), one instance per recording thread; not thread-safe.
 */
public final class NoiseGate {
    /** near speech must be this many times louder (RMS) than the background: 2.5 = 8 dB */
    public static final double NEAR_SPEECH_RATIO = 2.5;
    /** blocks of about 32 ms (512 samples at 16 kHz) kept: about 6 s */
    static final int WINDOW_BLOCKS = 190;
    /** the background is this percentile of the window */
    static final int PERCENTILE = 10;
    /** background of a quiet room, 16-bit RMS; never taken lower (silence must not make any faint sound speech) */
    static final double MIN_BACKGROUND = 60;
    /** a background louder than this is not trusted (the gate then asks no more than this times the ratio) */
    static final double MAX_BACKGROUND = 3000;

    private final double[] window = new double[WINDOW_BLOCKS];
    private final double[] sorted = new double[WINDOW_BLOCKS];
    private int count = 0, next = 0;
    private double background = MIN_BACKGROUND * 2;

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
        return blockRms >= background * NEAR_SPEECH_RATIO;
    }

    /**
     * Adds a block to the window and updates the background. Call it for every block, except while the app
     * itself is speaking (its own voice is not the room's sound).
     */
    public void observe(double blockRms) {
        window[next] = blockRms;
        next = (next + 1) % WINDOW_BLOCKS;
        if (count < WINDOW_BLOCKS) count++;
        System.arraycopy(window, 0, sorted, 0, count);
        Arrays.sort(sorted, 0, count);
        double p = sorted[Math.min(count - 1, (count * PERCENTILE) / 100)];
        background = Math.max(MIN_BACKGROUND, Math.min(MAX_BACKGROUND, p));
    }

    public double background() {
        return background;
    }
}
