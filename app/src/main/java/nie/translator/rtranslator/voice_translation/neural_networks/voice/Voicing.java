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

    /** how far the autocorrelation must fall before the pitch peak (from MPtranslation's core, voice.rs) */
    static final double DIP = 0.5;

    /**
     * The highest pitch-period peak of the normalised autocorrelation r[1..maxLag+1]: a local maximum between minLag
     * and maxLag that rises at least {@link #DIP} above the lowest value at a shorter lag. Low-pass noise (a fan, wind,
     * traffic rumble) has a high autocorrelation at every short lag that only falls slowly, with no dip and no peak:
     * the plain maximum read it as voiced (brown noise about 0.9). A vowel falls and comes back at its pitch period.
     */
    static double pitchPeak(double[] r, int minLag, int maxLag) {
        double lowest = Double.MAX_VALUE, best = 0;
        for (int lag = 1; lag <= maxLag; lag++) {
            if (lag >= minLag && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1] && r[lag] - lowest >= DIP && r[lag] > best)
                best = r[lag];
            lowest = Math.min(lowest, r[lag]);
        }
        return best;
    }

    /** magi.216: the same for float samples (a part as the recognizer gets it) */
    public static double periodicity(float[] audio, int sampleRate) {
        if (audio == null || sampleRate <= 0) return 0;
        if (!RustSound.on()) return best(audio, sampleRate);
        double rust = RustSound.periodicity(audio, sampleRate);
        if (rust >= 0 && audio.length > RustSound.BOTH_MAX_SAMPLES) return rust;
        double java = best(audio, sampleRate);
        if (rust >= 0) RustSound.count(rust == java);
        return rust >= 0 ? rust : java;
    }

    private static double best(float[] audio, int sampleRate) {
        int frame = Math.max(64, sampleRate * 32 / 1000);
        int minLag = sampleRate / 400, maxLag = sampleRate / 70;
        double best = 0;
        for (int start = 0; start + frame + maxLag + 1 <= audio.length; start += frame) {
            double energy0 = 0;
            for (int i = 0; i < frame; i++) { double a = audio[start + i]; energy0 += a * a; }
            if (energy0 < 1e-8) continue;   //silent frame (the kept silence before a short word)
            double[] r = new double[maxLag + 2];
            for (int lag = 1; lag <= maxLag + 1; lag++) {
                double dot = 0, energyL = 0;
                for (int i = 0; i < frame; i++) {
                    double a = audio[start + i], b = audio[start + i + lag];
                    dot += a * b;
                    energyL += b * b;
                }
                r[lag] = energyL <= 0 ? 0 : dot / Math.sqrt(energy0 * energyL);
            }
            best = Math.max(best, pitchPeak(r, minLag, maxLag));
        }
        return Math.max(0, Math.min(1, best));
    }

    /** the most periodic 32 ms frame of buffer[begin, end) at sampleRate, 0..1 */
    public static double periodicity(short[] buffer, int begin, int end, int sampleRate) {
        if (buffer == null || sampleRate <= 0) return 0;
        //magi.385 (desk check): Recorder passes its ring's indices, and a read that wraps has end < begin: no frame was
        //read and it counted as unvoiced (a short はい on the wrap, once per ring turn, could be dropped as noise)
        if (end < begin) {
            short[] lin = new short[buffer.length - begin + end];
            System.arraycopy(buffer, begin, lin, 0, buffer.length - begin);
            System.arraycopy(buffer, 0, lin, buffer.length - begin, end);
            return periodicity(lin, 0, lin.length, sampleRate);
        }
        double java = best(buffer, begin, end, sampleRate);
        double rust = RustSound.on() ? RustSound.periodicity(buffer, begin, end, sampleRate) : -1;
        if (rust >= 0) RustSound.count(rust == java);
        return rust >= 0 ? rust : java;
    }

    private static double best(short[] buffer, int begin, int end, int sampleRate) {
        int frame = Math.max(64, sampleRate * 32 / 1000);
        int minLag = sampleRate / 400, maxLag = sampleRate / 70;
        double best = 0;
        for (int start = begin; start + frame + maxLag + 1 <= end; start += frame) {
            double energy0 = 0;
            for (int i = 0; i < frame; i++) { double a = buffer[start + i]; energy0 += a * a; }
            if (energy0 <= 0) continue;
            double[] r = new double[maxLag + 2];
            for (int lag = 1; lag <= maxLag + 1; lag++) {
                double dot = 0, energyL = 0;
                for (int i = 0; i < frame; i++) {
                    double a = buffer[start + i], b = buffer[start + i + lag];
                    dot += a * b;
                    energyL += b * b;
                }
                r[lag] = energyL <= 0 ? 0 : dot / Math.sqrt(energy0 * energyL);
            }
            best = Math.max(best, pitchPeak(r, minLag, maxLag));
        }
        return Math.max(0, Math.min(1, best));
    }
}
