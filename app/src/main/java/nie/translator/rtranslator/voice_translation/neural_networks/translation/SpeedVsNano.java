package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import java.util.HashMap;
import java.util.Map;

/**
 * magi.320: speed of the on-device engines against Gemini Nano on this device, in the log. Translation: per language
 * pair, the mean milliseconds per input character of PLaMo and of Nano (setting nanoJaNe / nanoJaVi). Speech
 * recognition: per language, the mean real-time factor (processing ms / audio ms) of each engine and of Gemini's
 * on-device recognizer (engine "gemini", setting geminiJaAsr). Means since the app started; without a Gemini Nano
 * measurement the line says so. Pure Java.
 */
public final class SpeedVsNano {
    private static final Map<String, long[]> SUMS = new HashMap<>();   //kind|key|engine -> {ms, units, count}

    private SpeedVsNano() {}

    /** one translation: e.g. "speed_vs_nano kind=translation key=ja->ne this=plamo 120ms/char plamo=... nano=... ratio=1.26 slower_than_nano" */
    public static String add(String pair, String engine, long ms, int chars) {
        return line("translation", pair, engine, "nano", ms, chars, 1, "ms/char");
    }

    /** one recognition (audio in ms): real-time factor against the Gemini recognizer, e.g. "... kind=asr key=ja this=parakeet rtf 0.25 ..." */
    public static String asr(String lang, String engine, long ms, long audioMs) {
        return line("asr", lang, engine, "gemini", ms, audioMs, 100, "rtf%");
    }

    private static synchronized String line(String kind, String key, String engine, String ref, long ms, long units, int scale, String unit) {
        long[] a = SUMS.computeIfAbsent(kind + "|" + key + "|" + engine, k -> new long[3]);
        a[0] += Math.max(0, ms); a[1] += Math.max(1, units); a[2]++;
        StringBuilder b = new StringBuilder("speed_vs_nano kind=").append(kind).append(" key=").append(key)
                .append(" this=").append(engine).append(' ').append(per(ms, units, scale)).append(unit);
        long[] r = SUMS.get(kind + "|" + key + "|" + ref);
        for (Map.Entry<String, long[]> e : new java.util.TreeMap<>(SUMS).entrySet()) {
            if (!e.getKey().startsWith(kind + "|" + key + "|")) continue;
            long[] v = e.getValue();
            b.append(' ').append(e.getKey().substring(kind.length() + key.length() + 2)).append('=')
                    .append(per(v[0], v[1], scale)).append(unit).append("(n=").append(v[2]).append(')');
        }
        if (!engine.equals(ref) && r != null && r[0] > 0) {
            double ratio = ((double) a[0] / a[1]) / ((double) r[0] / r[1]);
            b.append(String.format(java.util.Locale.ROOT, " ratio=%.2f", ratio)).append(ratio <= 1.1 ? " nano_level" : " slower_than_nano");
        } else if (!engine.equals(ref)) {
            b.append(" ratio=- (no ").append(ref).append(" measurement yet)");
        }
        return b.toString();
    }

    static long per(long ms, long units, int scale) { return Math.round((double) ms * scale / Math.max(1, units)); }

    static synchronized void reset() { SUMS.clear(); }
}
