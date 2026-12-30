package nie.translator.rtranslator.tools;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** What the app holds in memory as each model comes and goes (log "model_memory", sizes and times only), and the setting modelSwap. */
public final class ModelMemory {
    private static final String TAG = "model_memory";
    /** off by default: see {@link MemoryPlan} */
    public static final String KEY = "modelSwap";
    private static Boolean safe;

    private final long t0 = android.os.SystemClock.elapsedRealtime();
    private final int[] before = now();

    private ModelMemory() {}

    public static boolean swaps(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, false);
    }

    /** before a model is loaded or released; {@link #done} after it writes the line */
    public static ModelMemory start() { return new ModelMemory(); }

    public void done(String what) {
        write(what);
        synchronized (HELD) {
            if (!MemoryPlan.moved(HELD, what)) return;
        }
        LATER.removeCallbacks(SETTLED);
        LATER.postDelayed(SETTLED, SETTLED_MS);
        LATER.postDelayed(SETTLED, LONG_MS);
    }

    private void write(String what) {
        Log.i(TAG, MemoryPlan.line(what, android.os.SystemClock.elapsedRealtime() - t0, before, now()));
    }

    /** the models in memory, by the lines written; guarded by itself */
    private static final java.util.Set<String> HELD = new java.util.TreeSet<>();
    /** whether PLaMo is loaded (any thread) */
    public static boolean translates() { synchronized (HELD) { return MemoryPlan.translates(HELD); } }
    private static final long SETTLED_MS = 60_000L, LONG_MS = 600_000L;
    private static final android.os.Handler LATER = new android.os.Handler(android.os.Looper.getMainLooper());
    /** one and ten minutes after the last model came or went: what the app holds in use, and whether it grows */
    private static final Runnable SETTLED = () -> {
        String held;
        synchronized (HELD) { held = HELD.toString(); }
        Log.i(TAG, MemoryPlan.settled(held, now()));
    };

    /**
     * After the speech models left (setting modelSwap): the line once more three seconds later, as Android gives freed
     * memory back with a delay; then the allocator is asked for what it still keeps, and one more line shows what that
     * gave. Not asked when a model is back already: the conversation has opened and its loading goes first.
     */
    public void doneLater(String what) {
        new Thread(() -> {
            try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            write(what);
            synchronized (HELD) {
                if (MemoryPlan.speech(HELD)) return;
            }
            ModelMemory asked = start();
            try {
                boolean known = nativePurge();
                asked.write("freed memory asked back" + (known ? "" : " (not known to this system)"));
            } catch (UnsatisfiedLinkError e) {
                Log.w(TAG, "freed memory not asked back: no native library");
            }
        }, TAG).start();
    }

    private static native boolean nativePurge();

    private static int[] now() {
        try {
            return MemoryPlan.resident(new String(Files.readAllBytes(Paths.get("/proc/self/status")), StandardCharsets.UTF_8));
        } catch (java.io.IOException | RuntimeException e) {
            return new int[]{-1, -1, -1};
        }
    }

    /** with the setting on: the app ended for lack of memory just before this start, so no model is loaded ahead of its use */
    public static synchronized boolean safeStart(Context c) {
        if (!swaps(c)) return false;
        if (safe != null) return safe;
        safe = false;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            //measured from this process's start, not from now: the answer is the same whenever it is asked first
            long started = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime());
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(null, 0, 5)) {
                if (MemoryPlan.endedForMemory(e.getReason(), e.getProcessName(), c.getPackageName(), started - e.getTimestamp())) safe = true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "exit reasons not read: " + e.getClass().getSimpleName());
        }
        if (safe) Log.i(TAG, "ended for lack of memory just before: models are loaded one at a time, when needed");
        return safe;
    }
}
