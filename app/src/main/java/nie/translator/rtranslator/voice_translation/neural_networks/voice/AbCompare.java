package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

import nie.translator.rtranslator.tools.PrivacyLog;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.SpeedVsNano;

/**
 * magi.320, settings abCompareAsr / abCompareTranslation (A/B evaluation, off by default): the same part goes to Gemini as well, for
 * the log only. Japanese speech: after Parakeet, Gemini's on-device recognizer reads the same audio; Japanese to
 * Nepali: after PLaMo, Nano translates the same sentence. What is shown and spoken does not change; the comparison
 * runs on AICore after the app's own result, so it adds no wait to it (it takes AICore, and the device works more).
 * One line each: "ab_compare kind=asr|translation ... ms" and the two texts (as logConversationText allows).
 */
public final class AbCompare {
    public static final String KEY_ASR = "abCompareAsr", KEY_TRANSLATION = "abCompareTranslation";
    private static final java.util.concurrent.ExecutorService WAITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ab-compare"); t.setDaemon(true); return t;
    });

    private AbCompare() {}

    public static boolean enabled(Context c, String key) {
        return c != null && androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(key, false);
    }

    /** a Japanese part Parakeet recognised as {@code parakeetText} in {@code parakeetMs} */
    public static void asr(Context c, final float[] audio, final String parakeetText, final long parakeetMs) {
        if (!enabled(c, KEY_ASR) || audio == null || audio.length == 0) return;
        final long t0 = android.os.SystemClock.elapsedRealtime();
        final java.util.concurrent.Future<String> job = GeminiJaAsr.start(audio, "ja", true);
        if (job == null) { Log.i("ab_compare", "kind=asr gemini not started (not ready or paused)"); return; }
        final long audioMs = audio.length / 16L;
        WAITER.execute(() -> {
            String g;
            try { g = job.get(GeminiJaAsr.waitMs(audio) + 3000, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (Exception e) { job.cancel(true); Log.i("ab_compare", "kind=asr gemini no answer (" + e.getClass().getSimpleName() + ")"); return; }
            long ms = android.os.SystemClock.elapsedRealtime() - t0;
            String p = parakeetText == null ? "" : parakeetText, q = g == null ? "" : g;
            Log.i("ab_compare", "kind=asr audio_ms=" + audioMs + " parakeet_ms=" + parakeetMs + " gemini_ms=" + ms
                    + " same=" + p.equals(q.replace(" ", "")) + " diff=" + ParakeetJa.difference(p, q.replace(" ", "")));
            Log.i("ab_compare", "parakeet: " + PrivacyLog.text(p));
            Log.i("ab_compare", "gemini:   " + PrivacyLog.text(q));
        });
    }

    /** a Japanese sentence PLaMo translated into Nepali as {@code plamoText} in {@code plamoMs} */
    public static void translation(Context c, final String ja, final String plamoText, final long plamoMs) {
        translation(c, ja, plamoText, plamoMs, java.util.Collections.emptyList(), java.util.Collections.emptyList(), java.util.Collections.emptyList());
    }

    /** magi.321: with the glossary terms, required words and names the live Nano path gives (PLaMo has them too) */
    public static void translation(Context c, final String ja, final String plamoText, final long plamoMs,
                                   java.util.List<String> terms, java.util.List<String> required, java.util.List<String[]> names) {
        if (!enabled(c, KEY_TRANSLATION) || ja == null || ja.trim().isEmpty()) return;
        final long t0 = android.os.SystemClock.elapsedRealtime();
        final java.util.concurrent.Future<String> job = NanoJaNe.start(ja, terms, required, names);
        if (job == null) { Log.i("ab_compare", "kind=translation nano not started (not ready or paused)"); return; }
        WAITER.execute(() -> {
            String n;
            try { n = job.get(NanoJaNe.timeoutMs() + 3000, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (Exception e) { job.cancel(true); Log.i("ab_compare", "kind=translation nano no answer (" + e.getClass().getSimpleName() + ")"); return; }
            if (n == null) { Log.i("ab_compare", "kind=translation nano gave nothing (rejected: see the nano_jane line)"); return; }
            long ms = android.os.SystemClock.elapsedRealtime() - t0;
            Log.i("ab_compare", "kind=translation pair=ja->ne in_chars=" + ja.length() + " plamo_ms=" + plamoMs + " nano_ms=" + ms
                    + " same=" + n.trim().equals(plamoText == null ? "" : plamoText.trim()));
            Log.i("ab_compare", "plamo: " + PrivacyLog.text(plamoText));
            Log.i("ab_compare", "nano:  " + PrivacyLog.text(n));
            Log.i("metrics", SpeedVsNano.add("ja->ne", "nano", ms, ja.length()));
        });
    }
}
