package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.MagiText;
import nie.translator.rtranslator.settings.TrialEnd;

/**
 * rustTextCompare and rustFlowShadow switched off once they have shown what they were for (TrialEnd), with a message and
 * a line under their row. One time each: switched on again by the user, it stays on. Numbers only are kept, no text.
 */
public final class TrialEnds {
    private TrialEnds() {}

    public static final String TEXT = "rustTextCompare";
    private static final String DONE = ".done", GOOD = ".good";
    private static TrialEnd.Tally text, flow;
    private static long talked = 0, lastAt = 0;

    private static SharedPreferences store(Context c) { return c.getSharedPreferences("trialEnd", Context.MODE_PRIVATE); }

    /** whether the trial was switched off here, for the line under its row */
    public static boolean ended(Context c, String key) { return store(c).getBoolean(key + DONE, false); }

    private static final String LAST = "rust.last", BEFORE = "rust.before";
    private static boolean kept = false;

    /** the counts of the Rust parts, kept after each translation: the system may end the app before the log is saved */
    private static void keepCounts(Context c) {
        String flow = nie.translator.rtranslator.voice_translation.neural_networks.voice.CutRule.line(), plamo = nie.translator.rtranslator.jane.PlamoTranslator.rustLine();
        String phrases = nie.translator.rtranslator.jane.PhraseCount.line();
        if (flow == null) return;   //nothing was recorded in this run
        SharedPreferences s = store(c);
        SharedPreferences.Editor e = s.edit();
        if (!kept) e.putString(BEFORE, s.getString(LAST, null));
        kept = true;
        e.putString(LAST, new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date()) + "  " + CrashLog.version(c)
                + "  rust_flow: " + flow + RustTwin.line() + (plamo == null ? "" : "  rust_plamo: " + plamo) + (phrases == null ? "" : "  定型文: " + phrases)).apply();
    }

    /** the counts of the last run of the app with a conversation, before this one; null: none kept */
    static synchronized String before(Context c) { return store(c).getString(kept ? BEFORE : LAST, null); }

    /** after each translation */
    public static synchronized void translationDone(Context c) {
        try {
            keepCounts(c);
            long now = android.os.SystemClock.elapsedRealtime();
            talked += TrialEnd.talk(lastAt, now);
            lastAt = now;
            SharedPreferences set = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
            if (set.getBoolean(TEXT, false) && !ended(c, TEXT)) {
                if (text == null) text = new TrialEnd.Tally(store(c).getLong(TEXT + GOOD, 0));
                keep(c, set, TEXT, text.now(MagiText.sentences(), MagiText.differences()), TrialEnd.SENTENCES, R.string.preference_title_rust_text_compare);
            }
            long faults = FlowShadow.on() && !ended(c, FlowShadow.KEY) ? TrialEnd.flowFaults(FlowShadow.line()) : -1;
            if (faults >= 0) {
                if (flow == null) { flow = new TrialEnd.Tally(store(c).getLong(FlowShadow.KEY + GOOD, 0)); flow.now(talked, 0); }
                keep(c, set, FlowShadow.KEY, flow.now(talked, faults), TrialEnd.TALK_MS, R.string.preference_title_rust_flow_shadow);
            }
        } catch (RuntimeException e) {
            Log.w("trial_end", e.getClass().getSimpleName());   //never in the way of a translation
        }
    }

    private static void keep(Context c, SharedPreferences set, String key, long good, long wanted, int title) {
        SharedPreferences.Editor e = store(c).edit().putLong(key + GOOD, good);
        if (good < wanted) { e.apply(); return; }
        e.putBoolean(key + DONE, true).apply();
        set.edit().putBoolean(key, false).apply();
        if (key.equals(FlowShadow.KEY)) FlowShadow.set(false);   //the comparison of the rules is read before every translation
        Log.i("trial_end", key + " switched off: " + good + " without a fault");
        String message = c.getString(R.string.trial_ended, c.getString(title));
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(c, message, android.widget.Toast.LENGTH_LONG).show());
    }
}
