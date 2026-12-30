package nie.translator.rtranslator.plamo;

import java.util.Arrays;

/**
 * Setting plamoTpuRead (trial, off): whether a prompt is read on the TPU, from the times measured on the phone (Pixel 10
 * Pro XL, magi.598 / 602 and 625, issue 411; the mean of the two). The CPU reads only what its cache does not hold; the TPU reads the whole prompt,
 * {@link #CHUNK} tokens at a time, whatever the cache holds. So a short sentence, and a long prompt mostly read
 * already, stay on the CPU. Also the trust in the TPU in this run of the app. Plain Java, no Android.
 */
public final class TpuRoute {
    public static final String KEY = "plamoTpuRead";
    /** tokens the compiled model reads at once, and the most it holds */
    static final int CHUNK = 128, MOST = 1024;
    /** the TPU must be this much faster by the table: read there, about one translation in three comes out in other words
     *  (6 of 16), which is not worth a gain nobody notices */
    static final int GAIN_MS = 150;
    /** the time for one chunk with the hand-over: the CPU free, and beside a recognition */
    static final int CHUNK_MS = 245, CHUNK_BUSY_MS = 280;
    /** new tokens -> ms on the CPU; past the last row {@link #PER_TOKEN} each. More than 128 tokens: not measured yet */
    private static final int[] TOKENS = {0, 14, 25, 46, 91}, FREE = {0, 131, 183, 335, 607}, BUSY = {0, 249, 411, 743, 1126};
    private static final int PER_TOKEN = 6, PER_TOKEN_BUSY = 10;
    /**
     * The first prompt that would go to the TPU is read by both and only compared: the least likeness (cosine of the
     * worst layer) to go on. Measured 0.9942 with the same weights; the line is provisional.
     */
    static final float LEAST = 0.98f;
    private static final int FAILURES = 2;

    private TpuRoute() {}

    static int cpuMs(int fresh, boolean busy) {
        int[] ms = busy ? BUSY : FREE;
        int last = TOKENS.length - 1;
        if (fresh >= TOKENS[last]) return ms[last] + (fresh - TOKENS[last]) * (busy ? PER_TOKEN_BUSY : PER_TOKEN);
        int i = 1;
        while (TOKENS[i] < fresh) i++;
        return ms[i - 1] + (ms[i] - ms[i - 1]) * Math.max(0, fresh - TOKENS[i - 1]) / (TOKENS[i] - TOKENS[i - 1]);
    }

    static int tpuMs(int total, boolean busy) {
        return (total + CHUNK - 1) / CHUNK * (busy ? CHUNK_BUSY_MS : CHUNK_MS);
    }

    /** {@code total}: every token of the prompt; {@code fresh}: those the CPU's cache does not hold */
    static boolean toTpu(int total, int fresh, boolean busy) {
        return total > 1 && total - 1 <= MOST && fresh >= 0 && fresh <= total && cpuMs(fresh, busy) - tpuMs(total, busy) >= GAIN_MS;
    }

    /** the cosine of the least alike layer, NaN when the two cannot be compared */
    static float likeness(float[][] a, float[][] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) return Float.NaN;
        double worst = 1;
        for (int l = 0; l < a.length; l++) {
            if (a[l].length != b[l].length) return Float.NaN;
            double ab = 0, aa = 0, bb = 0;
            for (int i = 0; i < a[l].length; i++) { ab += (double) a[l][i] * b[l][i]; aa += (double) a[l][i] * a[l][i]; bb += (double) b[l][i] * b[l][i]; }
            double c = ab / Math.sqrt(aa * bb);
            if (Double.isNaN(c)) return Float.NaN;
            worst = Math.min(worst, c);
        }
        return (float) worst;
    }

    /** no number that is none, or without end */
    static boolean finite(float[][] kv) {
        for (float[] x : kv) for (float f : x) if (Float.isNaN(f) || Float.isInfinite(f)) return false;
        return true;
    }

    /** the tokens of a prompt but the last, which the CPU reads itself */
    static int[] body(int[] ids) { return Arrays.copyOf(ids, ids.length - 1); }

    private static String state;
    private static final java.util.Map<String, Integer> REASONS = new java.util.TreeMap<>();

    /** where the TPU's model is (open, no_files, closed_by_measurement ...); null: the setting is off. The device log keeps only its last lines, {@link #line} goes into the report */
    public static synchronized void state(String now) { state = now; }
    static synchronized boolean wanted() { return state != null; }
    static synchronized void note(String why) { REASONS.merge(why, 1, Integer::sum); }

    /** for the report: the model's state, and how often each reason was given since the app started; null: the setting is off */
    public static synchronized String line() { return state == null ? null : "model=" + state + " prompts=" + (REASONS.isEmpty() ? "none" : REASONS.toString()); }

    /** What this run of the app has seen of the TPU. Two failures in a row, or an answer unlike the CPU's: not used again. */
    static final class Trust {
        private boolean refused, compared;
        private int failed;

        boolean off() { return refused; }
        boolean compared() { return compared; }

        void compared(float likeness) {
            if (likeness >= LEAST) { compared = true; failed = 0; }
            else if (Float.isNaN(likeness)) worked(false);
            else refused = true;
        }

        void worked(boolean ok) {
            failed = ok ? 0 : failed + 1;
            if (failed >= FAILURES) refused = true;
        }

        /** the weights changed (another adapter): compared again before use; a refusal stays */
        void again() { compared = false; }
    }
}
