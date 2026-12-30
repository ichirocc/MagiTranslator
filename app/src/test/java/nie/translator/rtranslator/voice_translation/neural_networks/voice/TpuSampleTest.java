package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/** Runs without Android: the sample sentences the Nepali encoder on the TPU is judged by. */
public class TpuSampleTest {
    private static int failed;

    public static void main(String[] args) throws Exception {
        List<TpuSample> all = TpuSample.nepali();
        check(all.size() == 3, "three sentences");
        for (TpuSample s : all) {
            int sound = 0;
            float most = 0;
            for (float m : s.mask) sound += (int) m;
            for (int i = 0; i < s.features.length; i++) if (i < s.frames * 80) most = Math.max(most, Math.abs(s.features[i])); else if (s.features[i] != 0) sound = -1;
            check(sound == s.frames && s.frames <= TpuWindows.T && most > 1 && most < 6, s.frames + " frames, the rest empty");
            check(s.alike(s.text) && s.alike(s.text.substring(0, s.text.length() - 2)), "the same but for the end");
            check(!s.alike("") && !s.alike(s.text.substring(0, s.text.length() / 2)), "empty or half of it is not the sentence");
        }
        check(!all.get(0).alike(all.get(1).text), "another sentence");
        if (failed > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
