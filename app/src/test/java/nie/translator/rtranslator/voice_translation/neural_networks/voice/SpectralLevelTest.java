package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.375: plain-Java checks of SpectralLevel (run by CI) */
public class SpectralLevelTest {
    private static int failed = 0;

    private static void check(boolean ok, String what) {
        if (!ok) failed++;
        System.out.println((ok ? "ok " : "FAIL ") + what);
    }

    static short[] tone(double hz, double rms, int n, int offset) {
        short[] s = new short[n];
        for (int i = 0; i < n; i++) s[i] = (short) Math.round(rms * Math.sqrt(2) * Math.sin(2 * Math.PI * hz * (i + offset) / 16000));
        return s;
    }

    static short[] noise(double rms, int n, long seed) {
        java.util.Random r = new java.util.Random(seed);
        short[] s = new short[n];
        for (int i = 0; i < n; i++) s[i] = (short) Math.max(-32768, Math.min(32767, Math.round(r.nextGaussian() * rms)));
        return s;
    }

    static short[] add(short[] a, short[] b) {
        short[] s = new short[a.length];
        for (int i = 0; i < a.length; i++) s[i] = (short) Math.max(-32768, Math.min(32767, a[i] + b[i]));
        return s;
    }

    public static void main(String[] a) {
        // a tone over silence reads about its RMS (the first frame primes the floor: a second, new tone is measured)
        SpectralLevel q = new SpectralLevel(16000);
        q.level(new short[1024], 0, 1024);
        double t = q.level(tone(1000, 1000, 1024, 0), 0, 1024);
        check(t > 700 && t < 1300, "speech-band tone over silence reads its RMS (" + Math.round(t) + ")");

        // steady noise becomes floor: after 3 s its level falls far under its raw RMS
        SpectralLevel s = new SpectralLevel(16000);
        double last = 0;
        for (int k = 0; k < 90; k++) last = s.level(noise(800, 512, k), 0, 512);
        double raw = NoiseGate.rms(noise(800, 512, 99), 0, 512);
        check(last < raw * 0.25, "steady noise taken out (" + Math.round(last) + " vs raw " + Math.round(raw) + ")");

        // speech-like tone over the learnt noise still reads clearly over the noise alone
        double onNoise = s.level(add(noise(800, 1024, 200), tone(1000, 600, 1024, 0)), 0, 1024);
        double noiseAlone = s.level(noise(800, 1024, 201), 0, 1024);
        check(onNoise > 3 * Math.max(1, noiseAlone), "quiet voice over a fan stands out (" + Math.round(onNoise) + " vs " + Math.round(noiseAlone) + ")");
        check(NoiseGate.rms(add(noise(800, 1024, 200), tone(1000, 600, 1024, 0)), 0, 1024) < 1.3 * raw,
                "while the raw level hardly moves (the case the gate missed)");

        // low rumble (100 Hz) is outside the band
        SpectralLevel r = new SpectralLevel(16000);
        r.level(new short[512], 0, 512);
        check(r.level(tone(100, 2000, 1024, 0), 0, 1024) < 200, "rumble under 300 Hz not counted");

        // circular read and short blocks
        short[] ring = add(new short[2048], new short[2048]);
        check(new SpectralLevel(16000).level(ring, 1800, 200) == 0, "silence through the ring end reads 0");
        check(new SpectralLevel(16000).level(ring, 0, 100) == 0, "a block shorter than a frame reads 0");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
    }
}
