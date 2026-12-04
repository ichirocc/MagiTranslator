package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Settings trial: PLaMo and Whisper running at once each get their own lane of native workers and share the
 * performance cores, instead of the second one starting threads on every core for each operator
 * (rtranslator-native onnx::pool). Off by default; compare "Encoder done in" and plamo_call genMs in the log
 * with it on and off.
 */
public final class CpuSplit {
    /** preference key (off by default) */
    public static final String KEY = "cpuSplitLanes";
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;   // kept: prefs hold it weakly

    private static volatile boolean on = false;

    private CpuSplit() {}

    /** whether the two lanes are on (for the log lines that compare it on and off) */
    public static boolean isOn() { return on; }

    public static synchronized void init(Context context) {
        SharedPreferences p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        apply(p.getBoolean(KEY, false));
        if (listener == null) {
            listener = (prefs, key) -> { if (KEY.equals(key)) apply(prefs.getBoolean(KEY, false)); };
            p.registerOnSharedPreferenceChangeListener(listener);
        }
    }

    private static void apply(boolean on) {
        if (!NativeLibs.isRust()) return;   // the C++ build has no such pool
        try {
            nativeSet(on);
            CpuSplit.on = on;
            Log.i("cpu_split", on ? "two lanes, cores shared: on" : "off");
        } catch (UnsatisfiedLinkError e) {
            Log.w("cpu_split", "not in this native library");
        }
    }

    private static native void nativeSet(boolean on);
}
