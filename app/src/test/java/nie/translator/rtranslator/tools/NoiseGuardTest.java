package nie.translator.rtranslator.tools;

import nie.translator.rtranslator.tools.NoiseGuard.Step;

/** when others rest for the noise reduction, and when it stops */
public class NoiseGuardTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    /** the running average of denoise.rs over pieces that took {@code took} times their sound, one every 0.5 s from {@code from}; the steps, one letter each */
    private static String run(NoiseGuard g, long from, float start, double... took) {
        StringBuilder out = new StringBuilder();
        double pace = start;
        for (int i = 0; i < took.length; i++) {
            pace = 0.7 * pace + 0.3 * took[i];
            out.append(g.after(from + i * 500L, (float) pace).name().charAt(0));
        }
        return out.toString();
    }

    private static double[] same(double v, int n) { double[] a = new double[n]; java.util.Arrays.fill(a, v); return a; }

    public static void main(String[] args) {
        check(0.7 * 0.2 + 0.3 * 2.3 > 0.8, "one piece that took 2.3 times its sound lifts the average over the line of before");
        NoiseGuard g = new NoiseGuard();
        check(run(g, 0, 0.2f, 0.2, 2.3, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2).equals("GRGGGGGGGG"), "one slow piece: the others rest, the reduction goes on");
        check(!g.resting(5000), "fast again: the others go on");

        g = new NoiseGuard();
        String s = run(g, 0, 0.7f, same(0.72, 20));
        check(s.indexOf('R') == 6 && s.indexOf('S') < 0, "slower than 0.65 for 3 s, but it keeps up: the others rest, no stop (" + s + ")");
        check(g.resting(9_600) && !g.resting(9_500 + NoiseGuard.STALE_MS), "nobody speaks for 10 s: the others go on");

        g = new NoiseGuard();
        s = run(g, 0, 0.7f, 0.72, 0.72, 0.72, 0.3, 0.3, 0.9, 0.9, 0.9, 0.7, 0.7);
        check(s.equals("GGGGGGGGGG"), "slow for less than 3 s at a time: nothing changes (" + s + ")");

        g = new NoiseGuard();
        s = run(g, 0, 0.9f, same(1.0, 7));
        check(s.equals("RGGGGGS"), "too slow, and resting does not help for 3 s: stops (" + s + ")");
        check(!g.resting(3_100), "stopped: the others go on");
        check(g.offMs() == NoiseGuard.OFF_MS, "the first stop: off for a minute");
        run(g, 70_000, 0.9f, same(1.0, 7));
        check(g.offMs() == NoiseGuard.OFF_AGAIN_MS, "again within 10 minutes: off for five");
        run(g, 2_000_000, 0.9f, same(1.0, 7));
        check(g.offMs() == NoiseGuard.OFF_MS, "long after: a minute again");

        check(new NoiseGuard().after(0, 2.5f) == Step.STOP, "hopelessly slow: stops at once");

        g = new NoiseGuard();
        g.after(0, 0.85f);
        check(g.after(4000, 0.85f) == Step.GO_ON, "nothing was worked out in between: the old number does not stop it");
        check(g.after(20_000, 0.86f) == Step.REST_OTHERS, "after a silence it is measured anew: rests first, no stop");
        g.forget();
        check(!g.resting(20_001), "closed: nothing rests");

        check("long talk".equals(NoiseGuard.why("long talk")) && NoiseGuard.why(null) == null, "the reason of HearBrake is kept; none while nothing is slow");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
