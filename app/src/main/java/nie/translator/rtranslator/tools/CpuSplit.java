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
    /** magi.401: recognition and translation at once use half of the performance cores each (off by default) */
    public static final String KEY_BUDGET = "cpuThreadBudget";
    private static volatile boolean budget = false;
    /** the settings last applied by configure (restored after a recognition beside the translation) */
    private static volatile int cfgThreads, cfgCores, cfgSmallM;
    private static volatile boolean cfgAdaptive;
    private static volatile boolean limited = false;
    /** cpuThreadBudget on and the native pool takes the split (cores of their own while an encoder runs): no thread caps from here */
    private static volatile boolean ownCores = false;
    /** whether recognition tells here when it starts and ends (cpuThreadBudget, or thermalProfile, which goes before it) */
    public static boolean budget() { return budget || ThermalControl.level() != null; }

    /** setting thermalProfile: a recognition runs now; the native threads are SpeedBench's for a moment */
    private static boolean hearing = false, measuring = false;

    /** trial, off by default: a translation pauses while speech is being recognised (0.8 s at most), and up to four jobs share
     *  the cores (several people talking) instead of two (rtranslator-native onnx::pool, coordinator) */
    public static final String KEY_COORDINATOR = "coordinator";
    private static android.os.PowerManager.OnThermalStatusChangedListener heatListener;
    /** hearing goes first (the coordinator is on, or the screen is off): recognition is not held to half of the cores */
    private static volatile boolean coordinating = false, screenIsOff = false;

    private static volatile boolean on = false;

    private CpuSplit() {}

    /** whether the two lanes are on (for the log lines that compare it on and off) */
    public static boolean isOn() { return on; }

    public static synchronized void init(Context context) {
        SharedPreferences p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        apply(p.getBoolean(KEY, false));
        setBudget(p.getBoolean(KEY_BUDGET, false));
        configure(p);
        coordinate(context.getApplicationContext(), p.getBoolean(KEY_COORDINATOR, false));
        heat(context.getApplicationContext(), p);
        if (listener == null) {
            final Context app = context.getApplicationContext();
            android.content.IntentFilter screen = new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF);
            screen.addAction(android.content.Intent.ACTION_SCREEN_ON);
            app.registerReceiver(new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, android.content.Intent i) {
                    boolean off = android.content.Intent.ACTION_SCREEN_OFF.equals(i.getAction());
                    screenOff(off);
                    if (off) trimMemory();   //onTrimMemory may not come while the microphone service runs
                }
            }, screen);
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            screenOff(pm != null && !pm.isInteractive());
            listener = (prefs, key) -> {
                if (KEY.equals(key)) apply(prefs.getBoolean(KEY, false));
                else if (KEY_BUDGET.equals(key)) setBudget(prefs.getBoolean(KEY_BUDGET, false));
                else if (KEY_COORDINATOR.equals(key)) coordinate(app, prefs.getBoolean(KEY_COORDINATOR, false));
                else if (ThermalControl.KEY.equals(key)) heat(app, prefs);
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

    /** the coordinator on or off; while on it is told how hot the phone is (work that can wait is put off then) */
    private static synchronized void coordinate(Context app, boolean on) {
        if (!NativeLibs.isRust()) return;
        try {
            nativeHearingFirst(on);
            coordinating = on;
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (on && heatListener == null && pm != null) {
                heatListener = status -> {
                    nativeHeat(status);
                    Log.i("cpu_split", "coordinator: thermal status " + status);
                };
                pm.addThermalStatusListener(heatListener);   //called at once with the present status
            } else if (!on && heatListener != null && pm != null) {
                pm.removeThermalStatusListener(heatListener);
                heatListener = null;
                nativeHeat(0);
            }
            Log.i("cpu_split", "coordinator (hearing first): " + (on ? "on" : "off"));
        } catch (UnsatisfiedLinkError e) {
            Log.w("cpu_split", "coordinator not in this native library");
        }
    }

    /** while the screen is off hearing goes before translating: a translation waits for it, none is dropped */
    private static void screenOff(boolean off) {
        if (!NativeLibs.isRust()) return;
        try {
            nativeScreenOff(off);
            screenIsOff = off;
            shareByHeat();
            Log.i("cpu_split", off ? "screen off: hearing before translating" : "screen on");
        } catch (UnsatisfiedLinkError ignored) { }
    }

    /** memory the native library keeps between the steps of a model, given back (keep_alloc: 96 MB at most) */
    public static void trimMemory() {
        if (!NativeLibs.isRust()) return;
        try { nativeTrimMemory(); } catch (UnsatisfiedLinkError ignored) { }
    }

    private static int intPref(SharedPreferences p, String key) {
        try { return Integer.parseInt(p.getString(key, "0")); } catch (RuntimeException e) { return 0; }
    }

    /** thread count, cores, decoder-step thread cap and adaptive share: applied now, the result logged */
    private static void configure(SharedPreferences p) {
        if (!NativeLibs.isRust()) return;
        try {
            cfgThreads = intPref(p, KEY_THREADS); cfgCores = intPref(p, KEY_CORES); cfgSmallM = intPref(p, KEY_SMALL_M);
            cfgAdaptive = p.getBoolean(KEY_ADAPTIVE, false);
            nativeConfigure(limited ? limitedThreads() : cfgThreads, cfgCores, cfgSmallM, cfgAdaptive);
            shareByHeat();
            Log.i("cpu_split", "cpu config: " + nativeDescribe() + " split=" + (on ? "on" : "off"));
        } catch (UnsatisfiedLinkError e) {
            Log.w("cpu_split", "cpu config not in this native library");
        }
    }

    /** magi.488 (SpeedBench): recognition on {@code threads} threads until {@link #measured()}; false without the pool */
    public static synchronized boolean measure(int threads) {
        if (!NativeLibs.isRust()) return false;
        try {
            nativeConfigure(threads, cfgCores, cfgSmallM, cfgAdaptive);
            measuring = true;
            return true;
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** the settings again after {@link #measure} */
    public static synchronized void measured() {
        measuring = false;
        try { nativeConfigure(limited ? limitedThreads() : cfgThreads, cfgCores, cfgSmallM, cfgAdaptive); } catch (UnsatisfiedLinkError ignored) { }
        shareByHeat();
    }

    /** setting thermalProfile on or off: off, the threads are the settings' again */
    private static void heat(Context app, SharedPreferences p) {
        boolean on = p.getBoolean(ThermalControl.KEY, false) && NativeLibs.isRust();
        boolean was = ThermalControl.level() != null;
        ThermalControl.set(app, on);
        if (ThermalControl.level() == null && !was) return;   //never on: nothing of the above is touched
        synchronized (CpuSplit.class) { limited = false; hearing = false; }
        nie.translator.rtranslator.plamo.PlamoEngine.generatingChanged = on ? CpuSplit::shareByHeat : null;
        setBudget(p.getBoolean(KEY_BUDGET, false));
        configure(p);
    }

    /**
     * Setting thermalProfile: the threads of recognition and translation for the phone's heat and for what runs now.
     * Called when either changes; the native library reads both before its next step, so also what runs already follows.
     * A translation of HY-MT or Madlad has the recognition's count (one setting for all but PLaMo): beside a recognition
     * those two together can be over the level's threads.
     */
    static synchronized void shareByHeat() {
        ThermalProfile.Level l = ThermalControl.level();
        if (l == null || measuring) return;
        int auto = Math.max(1, nie.translator.rtranslator.plamo.PlamoEngine.performanceCores() - 1);   //par.rs default_threads
        int[] t = ThermalProfile.share(l, hearing, nie.translator.rtranslator.plamo.PlamoEngine.generating, screenIsOff, cfgThreads, auto, cfgSmallM);
        nie.translator.rtranslator.plamo.PlamoEngine.setThreadCap(t[1]);
        try { nativeConfigure(t[0], cfgCores, t[2], cfgAdaptive); } catch (UnsatisfiedLinkError ignored) { }
    }

    private static synchronized void hearing(boolean now) {
        hearing = now;
        shareByHeat();
    }

    private static void setBudget(boolean on) {
        budget = on;
        //the pool pins recognition to its half of the cores while an encoder runs and the rest of the work to the other
        //half; where the system refuses that (not in front), or the screen is off, it shares the cores as without this
        boolean own = false;
        if (NativeLibs.isRust()) try { nativeSetOwnCores(on ? limitedThreads() : 0); own = on; } catch (UnsatisfiedLinkError ignored) { }
        ownCores = own;
        if (!on || own) { nie.translator.rtranslator.plamo.PlamoEngine.setThreadCap(0); limitRecognition(false); }
        nie.translator.rtranslator.plamo.PlamoEngine.threadBudget = budget();
        shareByHeat();
        Log.i("cpu_split", "thread budget (half the cores each when both run): " + (!on ? "off" : own ? "on, cores of their own " + limitedThreads() : "on, thread caps"));
    }

    /** magi.401: half of the performance cores, at least 2 */
    static int limitedThreads() {
        int perf = nie.translator.rtranslator.plamo.PlamoEngine.performanceCores();
        return Math.max(2, perf / 2);
    }

    /**
     * magi.401 (setting cpuThreadBudget): recognition beside the translation generating uses half of the
     * performance cores (the translation the other half), not its full thread count; false restores the setting.
     * Called by the recognition thread only (one recognition at a time).
     */
    public static synchronized void limitRecognition(boolean limit) {
        if (!NativeLibs.isRust() || limit == limited) return;
        if (limit && !budget) return;
        try {
            limited = limit;
            nativeConfigure(limit ? limitedThreads() : cfgThreads, cfgCores, cfgSmallM, cfgAdaptive);
        } catch (UnsatisfiedLinkError e) {
            limited = false;
        }
    }

    /** magi.401: recognition starts (budget on): the translation capped to the other half; limit: recognition takes half */
    public static void recognitionStarts(boolean limit) { recognitionStarts(limit, true); }

    /** pooled: the recognizer's encoder tells the native pool while it runs (Parakeet, Zipformer; not Whisper), so the pool splits the cores itself */
    public static void recognitionStarts(boolean limit, boolean pooled) {
        if (ThermalControl.level() != null) { hearing(true); return; }
        if (ownCores && pooled) return;
        int perf = nie.translator.rtranslator.plamo.PlamoEngine.performanceCores();
        nie.translator.rtranslator.plamo.PlamoEngine.setThreadCap(Math.max(2, perf - limitedThreads()));
        //hearing first: the native pool already gives recognition the larger share beside a translation (weights 4 to 2).
        //Device log (magi.581, 9 min of talk): held to half, recognition took 99 ms for a second of sound, not 78
        boolean first = coordinating || screenIsOff;
        if (limit && !first) limitRecognition(true);
        Log.i("cpu_split", "recognition starts: translation capped to " + Math.max(2, perf - limitedThreads())
                + (!limit ? "" : first ? ", recognition not limited (hearing first)" : ", recognition " + limitedThreads() + " (translation generating)"));
    }

    /** magi.401: recognition ended: both get every core back */
    public static void recognitionEnds() {
        if (ThermalControl.level() != null) { hearing(false); return; }
        nie.translator.rtranslator.plamo.PlamoEngine.setThreadCap(0);
        limitRecognition(false);
    }

    /** the configuration in effect (threads, cores, caps), for the log lines that compare settings */
    public static String describe() {
        if (!NativeLibs.isRust()) return "n/a";
        try { return nativeDescribe() + " split=" + (on ? "on" : "off"); } catch (UnsatisfiedLinkError e) { return "n/a"; }
    }

    private static native void nativeSet(boolean on);
    private static native void nativeConfigure(int threads, int cores, int smallMThreads, boolean adaptiveShare);
    private static native void nativeSetOwnCores(int hearing);
    private static native void nativeHearingFirst(boolean on);
    private static native void nativeHeat(int thermalStatus);
    private static native void nativeScreenOff(boolean off);
    private static native void nativeTrimMemory();
    private static native String nativeDescribe();
}
