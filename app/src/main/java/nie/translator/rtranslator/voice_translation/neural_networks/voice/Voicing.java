package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.215: how periodic a stretch of sound is, from 0 (noise) to 1 (a steady voiced tone): the best normalised
 * autocorrelation at a pitch period between 70 and 400 Hz, over 32 ms frames. A voiced syllable (the vowels of 「はい」)
 * repeats with the vocal folds' period; rustling, breath and taps are broadband noise and do not. Measured on the
 * manual parts first (logged with the phrase cut, device 12-09: rustling recognised as parts) before any part is
 * dropped for it. Display/measurement only: nothing here changes what is recorded.
 */
public final class Voicing {
    private Voicing() {}

    /** a read counts as voiced from this periodicity on */
    public static final double VOICED = 0.5;

    /** magi.216: the same for float samples (a part as the recognizer gets it) */
    public static double periodicity(float[] audio, int sampleRate) {
        if (audio == null || sampleRate <= 0) return 0;
        int frame = Math.max(64, sampleRate * 32 / 1000);
        int minLag = sampleRate / 400, maxLag = sampleRate / 70;
        double best = 0;
        for (int start = 0; start + frame + maxLag <= audio.length; start += frame) {
            double energy0 = 0;
            for (int i = 0; i < frame; i++) { double a = audio[start + i]; energy0 += a * a; }
            if (energy0 < 1e-8) continue;   //silent frame (the kept silence before a short word)
            for (int lag = minLag; lag <= maxLag; lag++) {
                double dot = 0, energyL = 0;
                for (int i = 0; i < frame; i++) {
                    double a = audio[start + i], b = audio[start + i + lag];
                    dot += a * b;
                    energyL += b * b;
                }
                if (energyL <= 0) continue;
                double r = dot / Math.sqrt(energy0 * energyL);
                if (r > best) best = r;
            }
        }
        return Math.max(0, Math.min(1, best));
    }

    /** the most periodic 32 ms frame of buffer[begin, end) at sampleRate, 0..1 */
    public static double periodicity(short[] buffer, int begin, int end, int sampleRate) {
        if (buffer == null || sampleRate <= 0) return 0;
        int frame = Math.max(64, sampleRate * 32 / 1000);
        int minLag = sampleRate / 400, maxLag = sampleRate / 70;
        double best = 0;
        for (int start = begin; start + frame + maxLag <= end; start += frame) {
            double energy0 = 0;
            for (int i = 0; i < frame; i++) { double a = buffer[start + i]; energy0 += a * a; }
            if (energy0 <= 0) continue;
            for (int lag = minLag; lag <= maxLag; lag++) {
                double dot = 0, energyL = 0;
                for (int i = 0; i < frame; i++) {
                    double a = buffer[start + i], b = buffer[start + i + lag];
                    dot += a * b;
                    energyL += b * b;
                }
                if (energyL <= 0) continue;
                double r = dot / Math.sqrt(energy0 * energyL);
                if (r > best) best = r;
            }
        }
        return Math.max(0, Math.min(1, best));
    }
}
