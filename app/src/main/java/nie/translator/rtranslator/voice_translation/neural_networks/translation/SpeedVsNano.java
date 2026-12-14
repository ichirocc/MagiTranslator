package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import java.util.HashMap;
import java.util.Map;

/**
 * magi.320: translation speed of PLaMo against Gemini Nano on this device, in the log: per language pair, the mean
 * milliseconds per input character of each engine since the app started. Nano is measured only when it translated
 * (settings nanoJaNe / nanoJaVi); without a Nano measurement the line says so. Pure Java.
 */
public final class SpeedVsNano {
    private static final Map<String, long[]> SUMS = new HashMap<>();   //pair|engine -> {ms, chars, count}

    private SpeedVsNano() {}

    /** records one translation and returns the log line, e.g. "speed_vs_nano pair=ja->ne plamo=120ms/char(n=8) nano=95ms/char(n=3) ratio=1.26 slower" */
    public static synchronized String add(String pair, String engine, long ms, int chars) {
        long[] a = SUMS.computeIfAbsent(pair + "|" + engine, k -> new long[3]);
        a[0] += Math.max(0, ms); a[1] += Math.max(1, chars); a[2]++;
        long[] p = SUMS.get(pair + "|plamo"), n = SUMS.get(pair + "|nano");
        StringBuilder b = new StringBuilder("speed_vs_nano pair=").append(pair)
                .append(" this=").append(engine).append(' ').append(perChar(ms, chars)).append("ms/char")
                .append(" plamo=").append(p == null ? "-" : perChar(p[0], p[1]) + "ms/char(n=" + p[2] + ")")
                .append(" nano=").append(n == null ? "-" : perChar(n[0], n[1]) + "ms/char(n=" + n[2] + ")");
        if (p != null && n != null && n[0] > 0) {
            double r = ((double) p[0] / p[1]) / ((double) n[0] / n[1]);
            b.append(String.format(java.util.Locale.ROOT, " ratio=%.2f", r))
                    .append(r <= 1.1 ? " nano_level" : " slower_than_nano");
        } else {
            b.append(" ratio=- (no nano measurement yet)");
        }
        return b.toString();
    }

    static long perChar(long ms, long chars) { return Math.round((double) ms / Math.max(1, chars)); }

    static synchronized void reset() { SUMS.clear(); }
}
