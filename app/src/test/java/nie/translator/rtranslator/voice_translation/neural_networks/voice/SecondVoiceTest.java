package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plain Java: which windows are heard again and which of their texts are another voice's. The sentences are made up. */
public class SecondVoiceTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    static float[] sound(double... levels) {   //half a second each
        float[] x = new float[levels.length * 8000];
        for (int i = 0; i < x.length; i++) x[i] = (float) (levels[i / 8000] * Math.sin(i * 0.3));
        return x;
    }

    public static void main(String[] a) {
        check(SecondVoice.windows(null).length == 0 && SecondVoice.windows(sound(.1, .1, .1, .1)).length == 0, "two seconds or less: nothing to look at");
        int[] w = SecondVoice.windows(sound(.1, .1, .1, .1, .1, .1, .5, .5, .5, .5, .1, .1, .1, .1));
        check(Arrays.equals(w, new int[]{32000, 48000}), "the two loudest windows, in the order of time: " + Arrays.toString(w));
        w = SecondVoice.windows(sound(.3, .3, .1, .1, .2));
        check(w.length == 2 && w[0] == 0 && SecondVoice.cut(new float[40000], w[1]).length == 24000, "the last window may be shorter");
        check(Math.abs(SecondVoice.loudness(sound(.2, 0), 0, 16000) - SecondVoice.loudness(sound(.2, .2), 0, 16000)) < 1e-3, "a pause does not make a window quieter");

        List<String> added = new ArrayList<>();
        String whole = "明日の会議は、午後三時から始まります。";
        check(SecondVoice.adds("お茶を入れました", -0.1, whole, added), "another sentence: added");
        check(!SecondVoice.adds("午後三時から始まり", -0.02, whole, added), "a piece of the whole text: not added");
        check(!SecondVoice.adds("お茶を入れました", -0.2, whole, added) && !SecondVoice.adds("お茶を入れました", Double.NaN, whole, added), "not sure, or not known: not added");
        check(!SecondVoice.adds("はい。", 0, whole, added) && !SecondVoice.adds("", 0, whole, added) && !SecondVoice.adds(null, 0, whole, added), "too short: not added");
        added.add("お茶を入れました");
        check(!SecondVoice.adds("を入れました。", -0.05, whole, added), "the other window said it already: once only");
        check(SecondVoice.adds("窓を閉めてください", -0.05, whole, added), "a second other sentence: added");
        check(SecondVoice.covered("あいうえお", "あい、えお") == 0.8 && SecondVoice.covered("あいう", "う") == 0 && SecondVoice.covered("", "あ") == 0, "runs of two letters or more count, in order");
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("all ok");
    }
}
