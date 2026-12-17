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
        //magi.216: a whole part as floats: 「いいえ」 (0.4 s voiced) after 5 s of kept silence, and 6 s of noise
        float[] late = new float[sr * 6], hiss = new float[sr * 6];
        for (int i = 0; i < sr * 6; i++) hiss[i] = (float) (r.nextGaussian() * 0.1);
        for (int i = sr * 5; i < sr * 5 + sr * 2 / 5; i++) late[i] = (float) (0.3 * Math.sin(2 * Math.PI * 180 * i / sr));
        double fl = Voicing.periodicity(late, sr), fh = Voicing.periodicity(hiss, sr);
        if (fl < Voicing.VOICED) { System.out.println("FAIL late word " + fl); failed++; }
        if (fh >= Voicing.VOICED) { System.out.println("FAIL hiss " + fh); failed++; }
        if (Voicing.periodicity(new float[sr], sr) != 0) { System.out.println("FAIL float silence"); failed++; }
        //from MPtranslation: low-pass noise (a fan, wind) is not a voice; a vowel at a low pitch still is
        float[] fan = new float[sr * 3];
        short[] fanS = new short[n];
        double y = 0;
        for (int i = 0; i < fan.length; i++) { y = 0.98 * y + 0.02 * r.nextGaussian(); fan[i] = (float) y; }
        for (int i = 0; i < n; i++) fanS[i] = (short) (fan[i] * 60000);
        double ff = Voicing.periodicity(fan, sr), fs = Voicing.periodicity(fanS, 0, n, sr);
        if (ff >= Voicing.VOICED) { System.out.println("FAIL fan " + ff); failed++; }
        if (fs >= Voicing.VOICED) { System.out.println("FAIL fan (short) " + fs); failed++; }
        float[] low = new float[sr];
        for (int i = 0; i < sr; i++) { double ph = (i % 160) / 160.0; low[i] = (float) (0.3 * Math.exp(-ph * 5) * Math.sin(2 * Math.PI * 600 * i / sr)); }
        double lv = Voicing.periodicity(low, sr);
        if (lv < Voicing.VOICED) { System.out.println("FAIL 100 Hz vowel " + lv); failed++; }
        System.out.println("fan " + ff + " fan(short) " + fs + " 100 Hz vowel " + lv);
        System.out.println("tone " + t + " noise " + z + " pulses " + v + " silence " + s + " late word " + fl + " hiss " + fh);
        //magi.385: a voiced read across the ring's wrap (end < begin) is the same read as when it does not wrap
        short[] ring = new short[sr];
        int wb = sr - sr / 10, we = sr / 10;   // 0.2 s across the end of the ring
        for (int k = 0; k < sr / 5; k++) ring[(wb + k) % sr] = (short) (8000 * Math.sin(2 * Math.PI * 180 * k / sr));
        double wrapped = Voicing.periodicity(ring, wb, we, sr);
        if (wrapped < Voicing.VOICED) { System.out.println("FAIL wrapped read " + wrapped); failed++; }
        System.out.println("wrapped read " + wrapped);
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
