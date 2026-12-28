package nie.translator.rtranslator.tools;

import android.content.Context;
import android.os.BatteryManager;
import android.os.PowerManager;

/** magi.577: one log line per recognition with the state Android ran it in (screen, charging, the cores the process may
 *  use), so speed with the screen off and on battery can be read from the app itself. No recognised text */
public final class AsrDeviceLog {
    private AsrDeviceLog() {}

    public static void log(Context context, String engine, long encMs, long ms, long audioMs) {
        try {
            android.util.Log.i("asr_device", line(context, engine, encMs, ms, audioMs));
        } catch (RuntimeException ignored) { }
    }

    static String line(Context context, String engine, long encMs, long ms, long audioMs) {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        return "engine=" + engine + " enc_ms=" + encMs + " ms=" + ms + " audio_ms=" + audioMs
                + " screen=" + (pm == null ? "?" : pm.isInteractive() ? "on" : "off")
                + " charging=" + (bm == null ? "?" : bm.isCharging() ? 1 : 0)
                + " cpus_allowed=" + cpusAllowed() + " native=" + CpuSplit.describe();
    }

    /** Cpus_allowed_list of this process (the cpuset Android put it in) */
    static String cpusAllowed() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("Cpus_allowed_list:")) return l.substring(18).trim();
            }
        } catch (java.io.IOException ignored) { }
        return "?";
    }
}
