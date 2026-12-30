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
    static final int GAIN_MS = 50;
    /** what the CPU still does after the TPU's read: its last token, 57-100 ms (device magi.649) */
    static final int TAIL_MS = 80;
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
    static boolean toTpu(int total, int fresh, boolean busy, Pace pace) {
        return total > 1 && total - 1 <= MOST && fresh >= 0 && fresh <= total && pace.cpuMs(fresh, busy) - pace.tpuMs(total, busy) - TAIL_MS >= GAIN_MS;
    }

    /**
     * How the phone runs now against the tables: a warm phone in a conversation took more than twice the table's time on
     * the CPU, and the TPU half of it (device magi.642), so prompts stayed on the CPU that the TPU would have read
     * 0.5 s sooner. Each side is a running mean of measured / table, from what a conversation showed (magi.647: 1.4-2.5
     * for the CPU): begun at the table itself, the first sentences of every start were estimated too low.
     */
    static final class Pace {
        private static final int LEAST_FRESH = 14;   // under it the time is mostly the call itself
        private float cpu, tpu;

        Pace() { this(1.6f, 0.7f); }
        Pace(float cpu, float tpu) { this.cpu = cpu; this.tpu = tpu; }

        int cpuMs(int fresh, boolean busy) { return Math.round(cpu * TpuRoute.cpuMs(fresh, busy)); }
        int tpuMs(int total, boolean busy) { return Math.round(tpu * TpuRoute.tpuMs(total, busy)); }

        void cpuTook(int fresh, boolean busy, long ms) {
            if (fresh >= LEAST_FRESH && ms > 0) cpu += 0.35f * (ratio(ms, TpuRoute.cpuMs(fresh, busy)) - cpu);
        }

        /** measured only when it is used, so each time counts more; never so slow that it would not be tried again */
        void tpuTook(int total, boolean busy, long ms) {
            if (total > 1 && ms > 0) tpu += 0.5f * (Math.min(1.5f, ratio(ms, TpuRoute.tpuMs(total, busy))) - tpu);
        }

        private static float ratio(long ms, int table) { return Math.max(0.3f, Math.min(4f, ms / (float) table)); }
    }

    private static final java.util.regex.Pattern ASKED_BACK = java.util.regex.Pattern.compile("(?:じゃ|では)(?:ない|ありません)(?=(?:です|でしょう)?か(?![らもぎ]))");

    /** words that hold a "not", a number or an emergency by their letters alone: "must" (〜なければならない), 受け止める, 一緒に */
    private static final java.util.regex.Pattern BY_LETTERS = java.util.regex.Pattern.compile("(?:なければ|なくては|ないと|なきゃ|なくちゃ)(?:いけ|なら|なり)(?:なかった|ない|ません)"
            + "|受け止め|受けとめ|混血|熱心|熱意|情熱|一人一人|一緒|一応|一般|一生懸命");

    /** the sentence without the ない of 〜じゃないですか and 〜んじゃないかと, which denies nothing, and without {@link #BY_LETTERS}: for the check that keeps a "not" on the CPU */
    public static String withoutHarmless(String source) { return source == null ? null : BY_LETTERS.matcher(ASKED_BACK.matcher(source).replaceAll("")).replaceAll(""); }

    /** the start every prompt has (the system's words), which is never moved in the cache */
    private static final int HEAD = 16;

    /** whether the CPU reads this prompt anew: turns of the conversation moved within its cache are not what reading them again gives, and would look like other weights */
    static boolean comparable(int total, int fresh) { return total - fresh <= HEAD; }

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
    /** the model is being opened: another one for the TPU waits, each asks for memory alone */
    public static synchronized boolean opening() { return "opening".equals(state); }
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

        /** compared in an earlier run of the app, with the same files, adapter and system */
        void known() { compared = true; }
    }
}
