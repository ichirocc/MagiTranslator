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
        Log.i(TAG, MemoryPlan.line(what, android.os.SystemClock.elapsedRealtime() - t0, before, now()));
    }

    /** the line once more a little later: Android gives freed memory back to the system with a delay */
    public void doneLater(String what) {
        new Thread(() -> {
            try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            done(what);
        }, TAG).start();
    }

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
