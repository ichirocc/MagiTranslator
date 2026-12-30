package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/** the sounds of Rust (flow::sound) against the Java rules: java RustSoundTest [path of the native library] */
public class RustSoundTest {
    public static void main(String[] a) {
        RustSound.set(true);
        if (a.length > 0) System.load(a[0]);
        Random r = new Random(3);
        int voiced = 0, on = 0;
        float[] ring = new float[16000];
        short[] copy = new short[16000];
        HighPass filter = new HighPass(16000);
        for (int i = 0; i < 3000; i++) {
            if (i % 200 == 0) filter = new HighPass(16000, 80 + r.nextInt(3) * 40);
            int from = r.nextInt(8000), size = r.nextInt(3000);
            float gain = r.nextInt(3) == 0 ? 15.85f : 1f, volume = r.nextFloat() * 1.5f;
            for (int k = 0; k < size; k++) ring[from + k] = volume * (r.nextFloat() * 2 - 1);
            filter.run(ring, copy, from, size, gain);
            int n = r.nextInt(i % 10 == 0 ? 32000 : 4000);
            float[] x = new float[n];
            double hz = 60 + r.nextInt(400), noise = r.nextDouble() * r.nextDouble(), loud = Math.exp(-r.nextDouble() * 9), tail = Math.exp(-r.nextDouble() * 3);
            for (int k = 0; k < n; k++) {
                double t = k * hz * 2 * Math.PI / 16000;
                x[k] = (float) (loud * (k > n * 3 / 4 ? tail : 1) * ((Math.sin(t) + Math.sin(2 * t)) / 2 * (1 - noise) + noise * (r.nextDouble() - .5)));
                if (r.nextInt(3000) == 0) while (k < n && r.nextInt(1500) != 0) k++;   //a gap
            }
            short[] s = new short[n];
            for (int k = 0; k < n; k++) s[k] = (short) Math.round(x[k] * 32767);
            if (Voicing.periodicity(x, 16000) >= Voicing.VOICED) voiced++;
            int at = n == 0 ? 0 : r.nextInt(n), to = n == 0 ? 0 : r.nextInt(n);
            Voicing.periodicity(s, at, to, 16000);
            float[] voices = new float[r.nextInt(48)];
            for (int k = 0; k < voices.length; k++) voices[k] = r.nextFloat() * r.nextFloat();
            if (AutoCut.goesOn(x, voices, 16000)) on++;
            MissedVoice.louder(s, 512);
        }
        System.out.println("voiced " + voiced + ", going on " + on + RustSound.line());
        if (voiced == 0 || on == 0) throw new AssertionError("nothing tested");
        String want = a.length > 0 ? " different=0" : " off";
        if (!RustSound.line().endsWith(want)) throw new AssertionError("expected" + want);
        System.out.println("ALL PASSED" + (a.length > 0 ? "" : " (without the native library: Java answers)"));
    }
}
