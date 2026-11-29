package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/**
 * Synthetic voices (plain Java): a voiced sound is a sum of harmonics of a moving fundamental; consonants are
 * short bursts of noise. Speech glides its pitch within each syllable; singing holds notes of a melody.
 */
public class SingingDetectorTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static final int SR = 16000;

    static final class Voice {
        final Random rnd;
        final java.util.ArrayList<Float> out = new java.util.ArrayList<>();
        double phase = 0;
        Voice(long seed) { rnd = new Random(seed); }

        /** voiced sound for ms milliseconds, pitch from hz0 to hz1 (log glide), vibrato of +-vib semitones at 5.5 Hz */
        void voiced(double ms, double hz0, double hz1, double vib, double amp) {
            int n = (int) (ms * SR / 1000);
            for (int i = 0; i < n; i++) {
                double t = (double) i / n;
                double st = 12 * Math.log(hz1 / hz0) / Math.log(2) * t + vib * Math.sin(2 * Math.PI * 5.5 * i / SR);
                double hz = hz0 * Math.pow(2, st / 12) * (1 + 0.004 * rnd.nextGaussian());   // a little jitter
                phase += 2 * Math.PI * hz / SR;
                double v = 0;
                for (int h = 1; h <= 8; h++) v += Math.sin(h * phase) / h;
                double env = Math.min(1, Math.min(i, n - i) / (0.02 * SR));
                out.add((float) (amp * 0.3 * v * env + 0.003 * rnd.nextGaussian()));
            }
        }

        void noise(double ms, double amp) {
            int n = (int) (ms * SR / 1000);
            for (int i = 0; i < n; i++) out.add((float) (amp * rnd.nextGaussian()));
        }

        float[] audio() {
            float[] a = new float[out.size()];
            for (int i = 0; i < a.length; i++) a[i] = out.get(i);
            return a;
        }
    }

    /** speech: syllables of 100-220 ms gliding 1-5 semitones, consonants between, a falling phrase line */
    static float[] speech(long seed, double seconds, double baseHz, boolean drawnOutWord) {
        Voice v = new Voice(seed);
        double hz = baseHz;
        int syllable = 0;
        while (v.out.size() < seconds * SR) {
            if (drawnOutWord && syllable == 3) {   // 「はーい」: one long held vowel
                v.voiced(700, hz, hz * 1.01, 0, 0.8);
            } else {
                double ms = 100 + v.rnd.nextDouble() * 120;
                double glide = (v.rnd.nextBoolean() ? 1 : -1) * (1 + v.rnd.nextDouble() * 4);
                double next = hz * Math.pow(2, glide / 12);
                v.voiced(ms, hz, next, 0, 0.6 + 0.4 * v.rnd.nextDouble());
                hz = Math.max(baseHz * 0.7, Math.min(baseHz * 1.6, next * Math.pow(2, -0.5 / 12)));
            }
            syllable++;
            if (v.rnd.nextDouble() < 0.6) v.noise(30 + v.rnd.nextDouble() * 50, 0.05);   // a consonant
            if (syllable % 7 == 0) { v.noise(250, 0.002); hz = baseHz * (1.1 + 0.3 * v.rnd.nextDouble()); }   // a pause, a new phrase
        }
        return v.audio();
    }

    /** singing: notes of a melody, 300-800 ms each, mostly legato, vibrato on the longer ones */
    static float[] song(long seed, double seconds, double baseHz, double vibrato) {
        Voice v = new Voice(seed);
        int[] scale = {0, 2, 4, 5, 7, 9, 11, 12};
        int degree = 2;
        while (v.out.size() < seconds * SR) {
            degree = Math.max(0, Math.min(scale.length - 1, degree + v.rnd.nextInt(5) - 2));
            double hz = baseHz * Math.pow(2, scale[degree] / 12.0);
            double ms = 300 + v.rnd.nextDouble() * 500;
            v.voiced(60, hz * 0.97, hz, 0, 0.8);   // onto the note
            v.voiced(ms - 60, hz, hz, ms > 450 ? vibrato : 0, 0.8);
            if (v.rnd.nextDouble() < 0.3) v.noise(40, 0.04);   // a consonant between some notes
        }
        return v.audio();
    }

    public static void main(String[] args) {
        int speechJudgedSung = 0, songsHeard = 0, runs = 20;
        for (int s = 0; s < runs; s++) {
            if (SingingDetector.isSinging(speech(s, 6, 120 + 10 * s, false), SR)) speechJudgedSung++;
            if (SingingDetector.isSinging(song(100 + s, 6, 160 + 12 * s, 0.4), SR)) songsHeard++;
        }
        yes(speechJudgedSung == 0, "speech (low to high voices) is not singing: " + speechJudgedSung + "/" + runs);
        yes(songsHeard >= runs - 2, "singing (low to high voices, vibrato) is detected: " + songsHeard + "/" + runs);

        int drawn = 0;
        for (int s = 0; s < runs; s++) if (SingingDetector.isSinging(speech(200 + s, 5, 180, true), SR)) drawn++;
        yes(drawn == 0, "speech with one drawn-out word (はーい) is not singing: " + drawn + "/" + runs);

        int plain = 0;
        for (int s = 0; s < runs; s++) if (SingingDetector.isSinging(song(300 + s, 5, 220, 0), SR)) plain++;
        yes(plain >= runs - 2, "singing without vibrato (a children's song) is detected: " + plain + "/" + runs);

        // the hard case: slow, level speech (an elderly person, reading aloud): syllables of 200-300 ms that glide
        // only 0.5-1.5 semitones, often without a consonant between them
        int flat = 0;
        for (int s = 0; s < runs; s++) {
            Voice v = new Voice(500 + s);
            double hz = 140;
            int k = 0;
            while (v.out.size() < 6 * SR) {
                double g = (v.rnd.nextBoolean() ? 1 : -1) * (0.5 + v.rnd.nextDouble());
                double next = hz * Math.pow(2, g / 12);
                v.voiced(200 + v.rnd.nextDouble() * 100, hz, next, 0, 0.8);
                hz = Math.max(110, Math.min(180, next));
                if (v.rnd.nextDouble() < 0.5) v.noise(50, 0.05);
                if (++k % 6 == 0) v.noise(300, 0.002);
            }
            if (SingingDetector.isSinging(v.audio(), SR)) flat++;
        }
        yes(flat == 0, "slow, level speech is not singing: " + flat + "/" + runs);

        yes(!SingingDetector.isSinging(song(400, 1.5, 200, 0.4), SR), "a short recording (1.5 s) is never judged singing");
        Voice hum = new Voice(5);
        hum.voiced(5000, 150, 150, 0, 0.8);
        yes(!SingingDetector.isSinging(hum.audio(), SR), "one steady tone (a hum, a machine) is not a melody");
        Voice n = new Voice(6);
        n.noise(5000, 0.1);
        yes(!SingingDetector.isSinging(n.audio(), SR), "noise is not singing");
        yes(!SingingDetector.isSinging(new float[SR * 4], SR), "silence is not singing");

        long t = System.nanoTime();
        float[] tenSeconds = song(7, 10, 200, 0.4);
        SingingDetector.isSinging(tenSeconds, SR);
        System.out.println("     (10 s of audio judged in " + (System.nanoTime() - t) / 1000000 + " ms on this machine)");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures != 0) System.exit(1);
    }
}
