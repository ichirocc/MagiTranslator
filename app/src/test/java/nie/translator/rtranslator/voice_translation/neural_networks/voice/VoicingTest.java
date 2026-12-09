package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.215: a voiced sound is periodic, rustling (noise) is not */
public class VoicingTest {
    public static void main(String[] a) {
        int sr = 16000, n = 1920;
        short[] tone = new short[n], noise = new short[n], pulses = new short[n], silence = new short[n];
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < n; i++) {
            tone[i] = (short) (8000 * Math.sin(2 * Math.PI * 150 * i / sr));
            noise[i] = (short) (r.nextGaussian() * 3000);
            double p = (i % 107) / 107.0;   // a 150 Hz train of decaying pulses with some noise: a vowel, roughly
            pulses[i] = (short) (6000 * Math.exp(-p * 6) * Math.sin(2 * Math.PI * 800 * i / sr) + r.nextGaussian() * 800);
        }
        int failed = 0;
        double t = Voicing.periodicity(tone, 0, n, sr), z = Voicing.periodicity(noise, 0, n, sr);
        double v = Voicing.periodicity(pulses, 0, n, sr), s = Voicing.periodicity(silence, 0, n, sr);
        if (t < 0.95) { System.out.println("FAIL tone " + t); failed++; }
        if (z >= Voicing.VOICED) { System.out.println("FAIL noise " + z); failed++; }
        if (v < Voicing.VOICED) { System.out.println("FAIL pulses " + v); failed++; }
        if (s != 0) { System.out.println("FAIL silence " + s); failed++; }
        System.out.println("tone " + t + " noise " + z + " pulses " + v + " silence " + s);
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
