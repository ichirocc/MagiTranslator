package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.375 (setting gateDenoised, off by default, pending measurement): the level the noise gate reads, with the
 * steady noise of the room taken out, for speech detection only. Papers found speech enhancement makes Whisper and
 * other recognizers worse (its artifacts, arXiv 2512.17562, 2603.04710), and the device's noise suppressor is off for
 * that reason (magi.229); but with it on, quiet speech under a fan or a TV was heard (magi.221). So the recognizers
 * keep the audio as it is, and only the gate's decision uses this level.
 * <p>
 * Each 512-sample frame (32 ms) is windowed (Hann) and transformed; in the speech band (300-3400 Hz) the power of each
 * bin over OVER times its noise floor is summed. The floor follows a bin's lowest power: down at once, up by RISE per
 * frame (doubles in about 2 s), so a sound that does not stop (fan, fridge, engine, air conditioning) becomes floor
 * while speech, which comes and goes in every bin, does not. The result is on the 16-bit RMS scale of NoiseGate.rms
 * (a speech-band tone of RMS r reads about r over a silent floor). Plain Java, one instance per recording; not
 * thread-safe. Unit-tested (SpectralLevelTest).
 */
public final class SpectralLevel {
    public static final String KEY = "gateDenoised";
    static final int N = 512;
    static final double LOW_HZ = 300, HIGH_HZ = 3400;
    static final double OVER = 5.0, RISE = 1.01, SMOOTH = 0.7;

    private final int lo, hi;
    private final double[] floor, smooth;
    private final double[] window = new double[N];
    private final double windowPower;
    private final double[] re = new double[N], im = new double[N];
    private boolean primed = false;

    public SpectralLevel(int sampleRate) {
        lo = Math.max(1, (int) Math.round(LOW_HZ * N / sampleRate));
        hi = Math.min(N / 2 - 1, (int) Math.round(HIGH_HZ * N / sampleRate));
        floor = new double[N / 2];
        smooth = new double[N / 2];
        double wp = 0;
        for (int i = 0; i < N; i++) { window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N); wp += window[i] * window[i]; }
        windowPower = wp;
    }

    /** the denoised speech-band level of buffer[begin..end) read circularly (as NoiseGate.rms) */
    public double level(short[] buffer, int begin, int end) {
        int len = buffer.length;
        if (len == 0) return 0;
        int n = end >= begin ? end - begin : len - begin + end;
        int frames = n / N;
        if (frames == 0) return 0;
        double sum = 0;
        for (int f = 0; f < frames; f++) {
            for (int k = 0; k < N; k++) {
                re[k] = buffer[(begin + f * N + k) % len] * window[k];
                im[k] = 0;
            }
            fft(re, im);
            double s = 0;
            for (int b = lo; b <= hi; b++) {
                double p = re[b] * re[b] + im[b] * im[b];
                // a noise bin's power scatters widely from frame to frame (exponential for white noise): the floor is
                // the low point of the smoothed power, and only power over OVER times it counts
                smooth[b] = primed ? SMOOTH * smooth[b] + (1 - SMOOTH) * p : p;
                floor[b] = primed ? Math.min(smooth[b], floor[b] * RISE) : smooth[b];
                double over = p - OVER * floor[b];
                if (over > 0) s += over;
            }
            primed = true;
            // one-sided power to time-domain mean square: 2 * sum / (N * sum w^2)
            sum += 2 * s / (N * windowPower);
        }
        return Math.sqrt(sum / frames);
    }

    public void reset() { primed = false; }

    /** in-place radix-2 complex FFT */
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
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }
}
