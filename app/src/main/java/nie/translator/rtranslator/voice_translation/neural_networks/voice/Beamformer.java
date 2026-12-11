package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.268: a two-microphone delay-and-sum beamformer steered at the loudest voice. The phone's two microphones
 * (the stereo channels of the recording) hear a voice with a small delay between them (at most about 0.5 ms for
 * 15 cm, 8 samples at 16 kHz); the room's diffuse sound and each microphone's own noise do not line up. Each read,
 * the delay with the highest normalised cross-correlation (GCC-PHAT would whiten; plain correlation keeps the
 * voice's low formants in charge) is taken when the read is a clear, correlated sound, and the two channels are
 * added at that delay: the voice adds in phase (+6 dB), uncorrelated noise by power (+3 dB), about 3 dB better
 * signal-to-noise. Plain Java, one instance per recording; not thread-safe.
 */
public final class Beamformer {
    /** the largest delay looked for, in samples (15 cm at 16 kHz is 7) */
    public static final int MAX_LAG = 8;
    /** a read steers only when the channels are this correlated at the best delay (a voice, not noise) */
    static final double MIN_CORRELATION = 0.5;
    /** steering is smoothed over reads: a single bang does not swing it */
    static final int HOLD_READS = 2;

    private final float[] histL = new float[2 * MAX_LAG], histR = new float[2 * MAX_LAG];
    private int lag = 0, candidate = 0, candidateReads = 0;
    /** the delays searched: +-searchLag (the microphones' own spacing when the phone tells it) */
    private int searchLag = MAX_LAG;
    private double lastCorrelation = 0;

    public void reset() { java.util.Arrays.fill(histL, 0); java.util.Arrays.fill(histR, 0); lag = 0; candidate = 0; candidateReads = 0; }

    /** magi.268: microphones `metres` apart: delays beyond spacing / speed of sound are not looked for */
    public void setSpacing(double metres, int sampleRate) {
        searchLag = Math.max(1, Math.min(MAX_LAG, (int) Math.ceil(metres / 343.0 * sampleRate) + 1));
        lag = Math.max(-searchLag, Math.min(searchLag, lag));
    }

    public int searchLag() { return searchLag; }

    /** the delay in use (samples; positive: the right channel hears the voice first) */
    public int lag() { return lag; }

    public double lastCorrelation() { return lastCorrelation; }

    /**
     * stereo[0..2*frames) interleaved L,R (16-bit scale or [-1,1], as long as both are the same) to mono
     * out[outOff..outOff+frames), delayed by MAX_LAG samples
     */
    public void process(float[] stereo, int frames, float[] out, int outOff) {
        int h = 2 * MAX_LAG;
        float[] l = new float[h + frames], r = new float[h + frames];
        System.arraycopy(histL, 0, l, 0, h);
        System.arraycopy(histR, 0, r, 0, h);
        for (int i = 0; i < frames; i++) { l[h + i] = stereo[2 * i]; r[h + i] = stereo[2 * i + 1]; }
        steer(l, r, h, frames);
        // out[n] = (L[n - MAX_LAG] + R[n - MAX_LAG - lag]) / 2, lag in [-MAX_LAG, MAX_LAG]
        for (int i = 0; i < frames; i++) {
            int n = h + i;
            out[outOff + i] = 0.5f * (l[n - MAX_LAG] + r[n - MAX_LAG - lag]);
        }
        System.arraycopy(l, frames, histL, 0, h);
        System.arraycopy(r, frames, histR, 0, h);
    }

    private void steer(float[] l, float[] r, int h, int frames) {
        if (frames < 64) return;
        int end = h + frames - MAX_LAG;   // r[i - d] stays inside for d >= -MAX_LAG
        double el = 0;
        for (int i = h; i < end; i++) el += (double) l[i] * l[i];
        double best = -2; int bestLag = 0;
        for (int d = -searchLag; d <= searchLag; d++) {
            double xy = 0, er = 0;
            for (int i = h; i < end; i++) { double b = r[i - d]; xy += l[i] * b; er += b * b; }
            double c = (el > 0 && er > 0) ? xy / Math.sqrt(el * er) : 0;
            if (c > best) { best = c; bestLag = d; }
        }
        lastCorrelation = best;
        if (best < MIN_CORRELATION) { candidateReads = 0; return; }
        if (bestLag == candidate) candidateReads++; else { candidate = bestLag; candidateReads = 1; }
        if (candidateReads >= HOLD_READS) lag = candidate;
    }
}
