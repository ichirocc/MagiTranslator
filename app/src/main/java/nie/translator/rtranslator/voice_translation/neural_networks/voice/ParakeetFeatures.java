package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.240: Parakeet's log-mel features, as NeMo's AudioToMelSpectrogramPreprocessor computes them for the exported
 * model (tools/parakeet_ja/reference_decode.py Features, which matched NeMo within 0.002): preemphasis, centred
 * STFT with zero padding, power spectrum, the model's mel filterbank, log(x + guard), per-feature normalisation.
 * Plain Java (unit-tested without Android: ParakeetFeaturesTest).
 */
final class ParakeetFeatures {
    private final int nFft, hop, features;
    private final float preemph, logGuard;
    private final float[] melFb;   //[features][nFft/2+1]
    private final float[] window;  //nFft long, the analysis window centred

    ParakeetFeatures(int nFft, int hop, int features, float preemph, float logGuard, float[] melFb, float[] window) {
        this.nFft = nFft; this.hop = hop; this.features = features; this.preemph = preemph; this.logGuard = logGuard;
        this.melFb = melFb; this.window = window;
    }

    /** [features][frames], frames = samples / hop + 1 */
    float[][] compute(float[] pcm) { return compute(pcm, -1); }

    /** magi.267: the first `valid` samples are speech, the rest appended silence; statistics over the speech frames
     *  only and the padded frames left at 0 (NeMo PR #15562). valid < 0: everything is speech */
    float[][] compute(float[] pcm, int valid) {
        int n = pcm.length;
        float[] x = new float[n];
        if (n > 0) x[0] = pcm[0];
        for (int i = 1; i < n; i++) x[i] = pcm[i] - preemph * pcm[i - 1];
        int pad = nFft / 2;
        int frames = n / hop + 1;
        int bins = nFft / 2 + 1;
        float[][] mel = new float[features][frames];
        double[] re = new double[nFft], im = new double[nFft];
        double[] power = new double[bins];
        for (int f = 0; f < frames; f++) {
            int start = f * hop - pad;
            for (int k = 0; k < nFft; k++) {
                int i = start + k;
                re[k] = (i >= 0 && i < n) ? (double) x[i] * window[k] : 0.0;
                im[k] = 0.0;
            }
            fft(re, im);
            for (int b = 0; b < bins; b++) power[b] = re[b] * re[b] + im[b] * im[b];
            for (int m = 0; m < features; m++) {
                double s = 0;
                int row = m * bins;
                for (int b = 0; b < bins; b++) s += melFb[row + b] * power[b];
                mel[m][f] = (float) Math.log(s + logGuard);
            }
        }
        int sf = (valid < 0 || valid >= n) ? frames : Math.min(frames, valid / hop + 1);
        for (int m = 0; m < features; m++) {
            double mean = 0;
            for (int f = 0; f < sf; f++) mean += mel[m][f];
            mean /= sf;
            double var = 0;
            for (int f = 0; f < sf; f++) { double d = mel[m][f] - mean; var += d * d; }
            double std = Math.sqrt(var / Math.max(1, sf - 1)) + 1e-5;
            for (int f = 0; f < sf; f++) mel[m][f] = (float) ((mel[m][f] - mean) / std);
            for (int f = sf; f < frames; f++) mel[m][f] = 0f;
        }
        return mel;
    }

    /** in-place radix-2 complex FFT (length a power of two) */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            for (int i = 0; i < n; i += len) {
                for (int k = 0; k < len / 2; k++) {
                    double cr = Math.cos(ang * k), ci = Math.sin(ang * k);
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                }
            }
        }
    }
}
