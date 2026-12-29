package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;

/**
 * Conversation content (ASR text, source text, translation candidates) does not reach Logcat in release builds,
 * unless the user turns on the setting {@link #KEY} (Settings: write the conversation text in the log, for
 * debugging misrecognitions afterwards). Call {@link #init(Context)} once at startup; then {@link #text(String)}
 * returns the text itself in debuggable builds or with the setting on, and a length-only placeholder otherwise.
 */
public final class PrivacyLog {
    /** preference key: log the recognised / translated text (off by default) */
    public static final String KEY = "logConversationText";
    private static volatile boolean debuggable = false;
    private static volatile SharedPreferences prefs;

    private PrivacyLog() {}

    public static void init(Context context) {
        debuggable = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    public static boolean isDebuggable() { return debuggable; }

    /** the conversation text is written (debuggable build or the setting on) */
    public static boolean textOn() { return enabled(); }

    private static boolean enabled() {
        if (debuggable) return true;
        SharedPreferences p = prefs;
        return p != null && p.getBoolean(KEY, false);
    }

    public static String text(String s) {
        if (enabled()) return s;
        return s == null ? "<null>" : "<redacted " + s.length() + " chars>";
    }

    /** {@link #text} on one line: the saved conversation log keeps the first line of a message only */
    public static String line(String s) {
        String t = text(s);
        return t == null ? null : t.trim().replaceAll("[ \\t]*(\\r\\n|\\r|\\n)[ \\t]*", " / ");
    }

    /** a 6-hex-digit tag of a text: the same in the recognizer's and the translator's "metrics" lines, so an analysis
     *  joins a recognition to its translation without the text being in the log (also with text logging off).
     *  magi.531: salted, so only tags of the same run of the app can be compared ({@link LogId}) */
    public static String id(String text) {
        return LogId.of(text);
    }
}
