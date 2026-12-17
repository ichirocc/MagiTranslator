package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.362: the scene guess on synthetic backgrounds under the same spoken vowel */
public class SceneFeaturesTest {
    static int failed = 0;

    static void check(String want, SceneFeatures s, String name) {
        if (s == null || !want.equals(s.scene)) { System.out.println("FAIL " + name + ": " + (s == null ? "null" : s.line(0))); failed++; }
        else System.out.println("ok " + name + ": " + s.line(0));
    }

    public static void main(String[] a) {
        int sr = 16000, len = sr * 3;
        java.util.Random r = new java.util.Random(7);
        float[] quiet = new float[len], car = new float[len], tv = new float[len], street = new float[len];
        double brown = 0;
        for (int i = 0; i < len; i++) {
            // the speaker: a 140 Hz vowel in the middle second
            double v = i >= sr && i < 2 * sr ? 0.3 * Math.sin(2 * Math.PI * 140 * i / sr) + 0.1 * Math.sin(2 * Math.PI * 280 * i / sr) : 0;
            double w = r.nextGaussian();
            brown = 0.995 * brown + 0.02 * w;   // rumble: most of its energy far below 300 Hz
            quiet[i] = (float) (v + 0.0003 * w);
            car[i] = (float) (v + 0.3 * brown);
            tv[i] = (float) (v + 0.05 * Math.sin(2 * Math.PI * 210 * i / sr) + 0.003 * w);   // another voice, steady
            street[i] = (float) (v + 0.03 * w);   // broadband noise
        }
        check("quiet", SceneFeatures.of(quiet, sr), "quiet room");
        check("vehicle", SceneFeatures.of(car, sr), "car rumble");
        check("voices", SceneFeatures.of(tv, sr), "voice behind");
        check("noisy", SceneFeatures.of(street, sr), "broadband");
        SceneFeatures s = SceneFeatures.of(street, sr);
        if (s == null || s.snrDb < 10) { System.out.println("FAIL snr " + (s == null ? "null" : s.snrDb)); failed++; }
        if (SceneFeatures.of(new float[sr / 10], sr) != null) { System.out.println("FAIL short part"); failed++; }
        if (SceneFeatures.of(new float[sr], sr) == null || !"quiet".equals(SceneFeatures.of(new float[sr], sr).scene)) { System.out.println("FAIL silence"); failed++; }
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
    }
}
