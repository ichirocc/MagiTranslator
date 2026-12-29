package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/** Long parts through the TPU encoder's 10 s windows (plain Java main, run by the build). */
public class TpuWindowsTest {
    private static int fail;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    public static void main(String[] a) {
        check(Arrays.equals(TpuWindows.starts(1000), new int[]{0}), "10 s: one window");
        check(Arrays.equals(TpuWindows.starts(1600), new int[]{0, 600}), "16 s: two windows");   // the windows ColabMagi's check used
        check(Arrays.equals(TpuWindows.starts(2197), new int[]{0, 600, 1200}), "22 s: three windows");
        boolean whole = true, inside = true, covered = true;
        for (int step : new int[]{8, 4}) for (int frames = 1; frames <= TpuWindows.LONGEST; frames++) {
            int n = frames, edge = 192 / step;
            int[] s = TpuWindows.starts(n);
            for (int i = 1; i < s.length; i++) covered &= s[i] % TpuWindows.STEP == 0 && s[i - 1] + TpuWindows.T - s[i] >= TpuWindows.OVERLAP - TpuWindows.STEP;
            covered &= s[s.length - 1] + TpuWindows.T >= n;
            float[] x = new float[n];
            for (int i = 0; i < n; i++) x[i] = i;
            // gives back the frame each output stands for, and how far it is from the window's edges
            float[] y = TpuWindows.encode(x, n, 1, 2, step, (w, mask, valid) -> {
                float[] o = new float[TpuWindows.T / step * 2];
                for (int i = 0; i < TpuWindows.T / step; i++) {
                    o[2 * i] = w[i * step];
                    o[2 * i + 1] = Math.min(i, TpuWindows.T / step - 1 - i);
                }
                return o;
            });
            whole &= y != null && y.length == TpuWindows.outFrames(n, step) * 2;
            for (int i = 0; whole && i < y.length / 2; i++) {
                whole = y[2 * i] == i * step;
                if (i >= edge && i < y.length / 2 - edge) inside &= y[2 * i + 1] >= edge - 1;
            }
        }
        check(covered, "every length to 30 s: overlaps of 3.9 s or more, the end reached");
        check(whole, "every length to 30 s: each output frame once, in order");
        check(inside, "away from the part's ends no frame is within 1.8 s of a window's edge");
        int[] runs = {0};
        check(TpuWindows.encode(new float[1600], 1600, 1, 1, 8, (w, m, n) -> ++runs[0] == 2 ? null : new float[125]) == null, "a window that fails: none of it");
        if (fail > 0) System.exit(1);
    }
}
