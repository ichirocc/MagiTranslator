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

    /** the CPU settings below, applied at once when changed (rtranslator-native: no restart) */
    public static final String KEY_THREADS = "cpuThreads";
    public static final String KEY_CORES = "cpuCores";
    public static final String KEY_SMALL_M = "cpuDecoderThreads";
    public static final String KEY_ADAPTIVE = "cpuAdaptiveShare";

    private static volatile boolean on = false;

    private CpuSplit() {}

    /** whether the two lanes are on (for the log lines that compare it on and off) */
    public static boolean isOn() { return on; }

    public static synchronized void init(Context context) {
        SharedPreferences p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        apply(p.getBoolean(KEY, false));
        configure(p);
        if (listener == null) {
            listener = (prefs, key) -> {
                if (KEY.equals(key)) apply(prefs.getBoolean(KEY, false));
                else if (KEY_THREADS.equals(key) || KEY_CORES.equals(key) || KEY_SMALL_M.equals(key) || KEY_ADAPTIVE.equals(key)) configure(prefs);
            };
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

    private static int intPref(SharedPreferences p, String key) {
        try { return Integer.parseInt(p.getString(key, "0")); } catch (RuntimeException e) { return 0; }
    }

    /** thread count, cores, decoder-step thread cap and adaptive share: applied now, the result logged */
    private static void configure(SharedPreferences p) {
        if (!NativeLibs.isRust()) return;
        try {
            nativeConfigure(intPref(p, KEY_THREADS), intPref(p, KEY_CORES), intPref(p, KEY_SMALL_M), p.getBoolean(KEY_ADAPTIVE, false));
            Log.i("cpu_split", "cpu config: " + nativeDescribe() + " split=" + (on ? "on" : "off"));
        } catch (UnsatisfiedLinkError e) {
            Log.w("cpu_split", "cpu config not in this native library");
        }
    }

    /** the configuration in effect (threads, cores, caps), for the log lines that compare settings */
    public static String describe() {
        if (!NativeLibs.isRust()) return "n/a";
        try { return nativeDescribe() + " split=" + (on ? "on" : "off"); } catch (UnsatisfiedLinkError e) { return "n/a"; }
    }

    private static native void nativeSet(boolean on);
    private static native void nativeConfigure(int threads, int cores, int smallMThreads, boolean adaptiveShare);
    private static native String nativeDescribe();
}
