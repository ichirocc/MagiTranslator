package nie.translator.rtranslator.tools;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Setting thermalProfile (trial, off): reads the phone's heat every {@link #EVERY_S} s and when Android's status changes,
 * and keeps the level of {@link ThermalProfile}. CpuSplit gives out the threads by it; work that can be left out asks
 * {@link #easing()}. Off: nothing is read and easing() is false.
 */
public final class ThermalControl {
    public static final String KEY = "thermalProfile";
    /** getThermalHeadroom answers NaN when asked more than about once a second */
    private static final int EVERY_S = 10;
    /** the headroom this many seconds ahead, as the benches read it */
    private static final int AHEAD_S = 10;
    /** a headroom this far from the one last logged is logged too: the lines of the levels are to be set from it */
    private static final float LOG_STEP = 0.05f;

    /** null: the setting is off */
    private static volatile ThermalProfile.Level level = null;
    private static ThermalProfile profile;
    private static ScheduledExecutorService reader;
    private static PowerManager.OnThermalStatusChangedListener listener;
    private static float logged = Float.NaN;

    private ThermalControl() {}

    /** the level now, null when the setting is off */
    public static ThermalProfile.Level level() { return level; }

    /** the phone is warm: work that only makes an answer sooner, or only compares, is left out */
    public static boolean easing() {
        ThermalProfile.Level l = level;
        return l != null && l != ThermalProfile.Level.PERFORMANCE;
    }

    /** the setting on or off; CpuSplit applies the threads after it */
    static synchronized void set(Context app, boolean on) {
        if (on == (reader != null)) return;
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        if (on) {
            profile = new ThermalProfile();
            level = profile.level();
            logged = Float.NaN;
            ScheduledExecutorService r = Executors.newSingleThreadScheduledExecutor(run -> {
                Thread t = new Thread(run, "thermal-profile");
                t.setDaemon(true);
                return t;
            });
            reader = r;
            r.scheduleWithFixedDelay(() -> read(pm, r), 0, EVERY_S, TimeUnit.SECONDS);
            //the status comes at once here, not at the next reading; called on Android's thread, which must not wait
            listener = status -> { try { r.execute(() -> read(pm, r)); } catch (java.util.concurrent.RejectedExecutionException ignored) { } };
            pm.addThermalStatusListener(listener);
        } else {
            pm.removeThermalStatusListener(listener);
            listener = null;
            reader.shutdownNow();
            reader = null;
            profile = null;
            level = null;
        }
        Log.i("metrics", "thermal_profile " + (on ? "on" : "off"));
    }

    private static void read(PowerManager pm, ScheduledExecutorService of) {
        try {
            int status = pm.getCurrentThermalStatus();
            float headroom = pm.getThermalHeadroom(AHEAD_S);
            synchronized (ThermalControl.class) {
                if (reader != of) return;   //switched off meanwhile
                boolean changed = profile.read(SystemClock.elapsedRealtime(), status, headroom);
                if (changed) {
                    level = profile.level();
                    Log.i("metrics", "thermal_profile " + profile.why());
                } else if (headroom >= 0 && !(Math.abs(headroom - logged) < LOG_STEP)) {
                    Log.i("metrics", "thermal_profile level=" + ThermalProfile.name(level) + " status=" + status + " headroom=" + ThermalProfile.text(headroom));
                } else return;
                if (headroom >= 0) logged = headroom;
                if (!changed) return;
            }
            CpuSplit.shareByHeat();   //outside the lock: CpuSplit.init holds its own while it calls set
        } catch (RuntimeException e) {   //one failed reading must not end the readings
            Log.w("cpu_split", "heat not read (" + e.getClass().getSimpleName() + ")");
        }
    }
}
