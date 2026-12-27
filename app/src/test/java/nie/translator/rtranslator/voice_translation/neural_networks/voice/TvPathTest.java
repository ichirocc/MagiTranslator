package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/** a TV and a person, each reaching the two microphones through its own echoing path */
public class TvPathTest {
    static int failures = 0;
    static void yes(boolean c, String what) { if (c) System.out.println("ok   " + what); else { failures++; System.out.println("FAIL " + what); } }

    static final int SR = 16000;

    /** a decaying random echo, 0.15 s */
    static float[] path(Random r, int delay) {
        float[] h = new float[2400];
        h[delay] = 1;
        for (int i = delay + 1; i < h.length; i++) h[i] = (float) (0.3 * r.nextGaussian() * Math.exp(-(i - delay) / 500.0));
        return h;
    }

    static float[] conv(float[] x, float[] h) {
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) { double s = 0; for (int k = 0; k < h.length && k <= i; k++) s += h[k] * x[i - k]; y[i] = (float) s; }
        return y;
    }

    /** a speech-like source: noise in bursts of 0.2-0.6 s */
    static float[] source(Random r, int n, boolean bursts) {
        float[] x = new float[n];
        boolean on = true; int left = 0;
        for (int i = 0; i < n; i++) {
            if (left-- <= 0) { on = !bursts || !on; left = (int) ((on ? 0.2 + 0.4 * r.nextDouble() : 0.1 + 0.2 * r.nextDouble()) * SR); }
            x[i] = on ? (float) r.nextGaussian() * 0.1f : 0;
        }
        return x;
    }

    static boolean run(TvPath t, float[] l, float[] rr, int from, int to) {
        t.resetPart();
        float[] chunk = new float[2 * 1600];
        for (int s = from; s < to; s += 1600) {
            for (int i = 0; i < 1600; i++) { chunk[2 * i] = l[s + i]; chunk[2 * i + 1] = rr[s + i]; }
            t.feed(chunk, 1600);
        }
        return t.dropPart();
    }

    public static void main(String[] a) {
        Random r = new Random(7);
        int n = 30 * SR;
        float[] tv = source(r, n, false), person = source(r, n, true);
        for (int i = 0; i < 18 * SR; i++) person[i] = 0;                       // nobody speaks in the first 18 s
        float[] tvL = conv(tv, path(r, 40)), tvR = conv(tv, path(r, 44));
        float[] pL = conv(person, path(r, 10)), pR = conv(person, path(r, 3));
        float[] l = new float[n], rr = new float[n];
        for (int i = 0; i < n; i++) { l[i] = tvL[i] + pL[i]; rr[i] = tvR[i] + pR[i]; }

        TvPath.forget();
        TvPath t = new TvPath();
        t.start();
        yes(t.learning(), "learns after the switch is turned on");
        run(t, l, rr, 0, 12 * SR);
        yes(TvPath.learnt() && !t.learning(), "learnt after 10 s");
        boolean tvAlone = run(t, l, rr, 12 * SR, 18 * SR);
        System.out.printf("TV alone: %.0f%% of %d frames%n", t.partShare() * 100, t.partFrames());
        yes(tvAlone, "a part of the TV alone is dropped");
        boolean both = run(t, l, rr, 18 * SR, 30 * SR);
        System.out.printf("TV and a person: %.0f%% of %d frames%n", t.partShare() * 100, t.partFrames());
        yes(!both, "a part where a person speaks over the TV is kept");

        float[] pl = new float[n], pr = new float[n];
        System.arraycopy(pL, 0, pl, 0, n); System.arraycopy(pR, 0, pr, 0, n);
        boolean alone = run(t, pl, pr, 18 * SR, 30 * SR);
        yes(!alone, "a person alone is kept");

        TvPath t2 = new TvPath();
        t2.start();
        yes(!t2.learning(), "a new recording keeps the learnt path");
        TvPath.forget();
        t2.start();
        yes(t2.learning() && !TvPath.learnt(), "turning the switch off and on learns again");
        boolean early = run(t2, l, rr, 12 * SR, 18 * SR);
        yes(!early, "nothing is dropped while learning");

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
