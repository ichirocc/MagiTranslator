package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** HighPass at 16 kHz: low sound is taken out, speech frequencies pass (plain Java, run by CI) */
public class HighPassTest {
    static int fail = 0;

    static void is(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    /** gain (output RMS / input RMS) for a sine of f Hz, after the first 0.5 s (the filter settled) */
    static double gain(double f) {
        HighPass hp = new HighPass(16000);
        double in = 0, out = 0;
        for (int i = 0; i < 32000; i++) {
            float x = (float) (0.5 * Math.sin(2 * Math.PI * f * i / 16000));
            float y = hp.process(x);
            if (i >= 8000) { in += x * x; out += y * y; }
        }
        return Math.sqrt(out / in);
    }

    public static void main(String[] a) {
        double g20 = gain(20), g50 = gain(50), g80 = gain(80), g200 = gain(200), g1k = gain(1000), g4k = gain(4000);
        System.out.printf("gain 20 Hz %.3f, 50 Hz %.3f, 80 Hz %.3f, 200 Hz %.3f, 1 kHz %.3f, 4 kHz %.3f%n", g20, g50, g80, g200, g1k, g4k);
        is("20 Hz (rumble) under -20 dB", g20 < 0.1);
        is("50 Hz (mains hum) under -6 dB", g50 < 0.5);
        is("80 Hz about -3 dB", g80 > 0.65 && g80 < 0.75);
        is("200 Hz (voice) within 1 dB", g200 > 0.89);
        is("1 kHz unchanged", Math.abs(g1k - 1) < 0.01);
        is("4 kHz unchanged", Math.abs(g4k - 1) < 0.01);
        // DC offset (a microphone bias) goes to zero
        HighPass hp = new HighPass(16000);
        float y = 0;
        for (int i = 0; i < 16000; i++) y = hp.process(0.3f);
        is("DC removed", Math.abs(y) < 1e-3);
        // reset forgets the previous recording
        hp.reset();
        is("reset: silence stays silence", hp.process(0f) == 0f);
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
