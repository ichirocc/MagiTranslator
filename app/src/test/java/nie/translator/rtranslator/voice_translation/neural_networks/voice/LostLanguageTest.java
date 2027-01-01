package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/** Plain Java: which windows are which language, and where the lost stretch is cut. The sentences are made up. */
public class LostLanguageTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    static final int N = LostLanguage.NONE, J = LostLanguage.JA, V = LostLanguage.VI;

    /** seven seconds with a pause of 0.3 s from {@code pause} */
    static float[] sound(double pause) {
        float[] x = new float[7 * 16000];
        for (int i = 0; i < x.length; i++) x[i] = i >= pause * 16000 && i < (pause + .3) * 16000 ? 0 : (float) (.1 * Math.sin(i * .3));
        return x;
    }

    static boolean near(int[] got, double from, double to) {
        return got != null && Math.abs(got[0] / 16000.0 - from) < .11 && Math.abs(got[1] / 16000.0 - to) < .11;
    }

    public static void main(String[] a) {
        check(LostLanguage.windows(32000).length == 0, "two seconds or less: nothing to look at");
        check(Arrays.equals(LostLanguage.windows(64000), new int[]{0, 16000, 32000}), "a window each second, the last one within the part");
        check(LostLanguage.windows(64001).length == 4, "a rest of its own window");

        check(LostLanguage.japanese("タオルを取って", -.1, -9), "sure Japanese");
        check(!LostLanguage.japanese("タオルを取って", -.1, -1) && !LostLanguage.japanese("タオルを取って", -.3, -9)
                && !LostLanguage.japanese("タオルを取って", Double.NaN, -9) && !LostLanguage.japanese("はい", 0, -9), "nearly Vietnamese by its sound, not sure, not known, too short: no");
        check(!LostLanguage.japanese("タオルを取って", -.1, Double.NaN), "a sound that was not judged: no");
        check(LostLanguage.vietnamese("lấy cho tôi", -.2) && !LostLanguage.vietnamese("lấy cho", -.1) && !LostLanguage.vietnamese("lấy cho tôi", -.4), "three words, sure of them");
        check(LostLanguage.worthLooking("lấy cho tôi", -.5) && !LostLanguage.worthLooking("lấy cho tôi", -.7) && !LostLanguage.worthLooking("", 0), "the whole part: a lower line");

        float[] x = sound(3.4);
        check(near(LostLanguage.stretch(new int[]{V, V, N, J, J, J}, J, x), 3.55, 7), "Vietnamese, then Japanese: from the pause to the end");
        check(near(LostLanguage.stretch(new int[]{V, V, N, J, J, J}, V, x), 0, 3.55), "the other way round: from the start to the pause");
        check(LostLanguage.stretch(new int[]{V, V, V, N, N, N}, J, x) == null, "one language only: nothing");
        check(LostLanguage.stretch(new int[]{N, J, N, J, N, N}, J, x) == null, "no window of the other language: the part is not mixed");
        int[] mid = LostLanguage.stretch(new int[]{V, N, J, J, N, V}, J, x);
        check(mid != null && mid[0] > 0 && mid[1] < x.length && mid[0] < mid[1], "between two of the other language: cut on both sides");
        check(LostLanguage.stretch(new int[0], J, x) == null, "no windows");
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("all ok");
    }
}
