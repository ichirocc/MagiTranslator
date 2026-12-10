package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.240 (plain Java, run by the release workflow): Parakeet's FFT and feature shapes. The values against NeMo's
 *  preprocessor were checked on a recording (max abs diff 1e-4 to tools/parakeet_ja Features, itself 0.002 to NeMo). */
public class ParakeetFeaturesTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        java.util.Random rnd = new java.util.Random(1);
        int n = 512;
        double[] re = new double[n], im = new double[n], r0 = new double[n];
        for (int i = 0; i < n; i++) { re[i] = rnd.nextGaussian(); r0[i] = re[i]; }
        ParakeetFeatures.fft(re, im);
        double worst = 0;
        for (int k = 0; k < n; k += 37) {
            double sr = 0, si = 0;
            for (int t = 0; t < n; t++) { sr += r0[t] * Math.cos(-2 * Math.PI * k * t / n); si += r0[t] * Math.sin(-2 * Math.PI * k * t / n); }
            worst = Math.max(worst, Math.max(Math.abs(sr - re[k]), Math.abs(si - im[k])));
        }
        yes(worst < 1e-9, "FFT equals the DFT (" + worst + ")");
        float[] fb = new float[80 * 257];
        for (int m = 0; m < 80; m++) fb[m * 257 + 3 * m + 1] = 1f;
        float[] w = new float[512];
        for (int i = 56; i < 456; i++) w[i] = 1f;
        float[] pcm = new float[16000];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (float) Math.sin(i * 0.3) * 0.1f;
        float[][] m = new ParakeetFeatures(512, 160, 80, 0.97f, (float) Math.pow(2, -24), fb, w).compute(pcm);
        yes(m.length == 80 && m[0].length == 101, "80 x (samples/160 + 1) frames: " + m.length + " x " + m[0].length);
        double mean = 0;
        for (float v : m[10]) mean += v;
        yes(Math.abs(mean / m[10].length) < 1e-4, "each feature normalised to mean 0");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
