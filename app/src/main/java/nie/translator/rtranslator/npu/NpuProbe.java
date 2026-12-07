package nie.translator.rtranslator.npu;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * magi.193: measures once per app version what the phone's NPU can do through NNAPI (Android's own
 * libneuralnetworks.so: no extra library, no registration, nothing downloaded). The measurement runs in a process of
 * its own (NpuProbeService, ":npuprobe"), so a crash inside a vendor driver cannot take the app down; it writes each
 * line to files/npu_probe.txt as soon as it is known. The app's process copies that file into its own log (tag "npu",
 * so Settings > show log has it) about 90 s after starting the probe, and at the next start if it was still running.
 * The result decides how the Whisper encoder goes to the NPU (which device, which types, how fast).
 */
public final class NpuProbe {
    private static final String TAG = "npu";
    static final String RESULT = "npu_probe.txt";
    private static final String REPORTED = "npu_probe_reported.txt";
    private static final long START_DELAY_MS = 30_000;
    private static final long REPORT_DELAY_MS = 90_000;

    private NpuProbe() {}

    static native String nativeProbe(String outPath);

    /** main process, at start: reports an earlier result; starts the probe once for this app version */
    public static void schedule(Context context, android.os.Handler handler) {
        final Context app = context.getApplicationContext();
        report(app);
        final File marker = new File(app.getFilesDir(), "npu_probe_started_" + versionCode(app));
        if (marker.exists()) return;
        handler.postDelayed(() -> {
            try {
                app.startService(new Intent(app, NpuProbeService.class));
            } catch (RuntimeException e) {   //not allowed in the background: tried again at the next start
                Log.i(TAG, "npu probe not started now: " + e.getClass().getSimpleName());
                return;
            }
            try { marker.createNewFile(); } catch (java.io.IOException ignored) {}
            Log.i(TAG, "npu probe started (process :npuprobe)");
            handler.postDelayed(() -> report(app), REPORT_DELAY_MS);
        }, START_DELAY_MS);
    }

    /** copies the probe's lines into this process's log once */
    static void report(Context app) {
        File result = new File(app.getFilesDir(), RESULT);
        if (!result.exists()) return;
        try {
            List<String> lines = Files.readAllLines(result.toPath(), StandardCharsets.UTF_8);
            for (String l : lines) Log.i(TAG, l);
            boolean ended = !lines.isEmpty() && lines.get(lines.size() - 1).startsWith("npu probe end");
            if (!ended) Log.i(TAG, "npu probe stopped before its end (still running, or a crash in the step after the last line)");
            Log.i("metrics", "npu_probe lines=" + lines.size() + " ended=" + ended);
            //desk check magi.193: a probe that crashed left a cut file; reported once it is old (no probe still
            //writing it), then put aside like a finished one, not reported again at every start
            boolean stale = System.currentTimeMillis() - result.lastModified() > 5 * 60_000L;
            if (ended || stale) {
                File done = new File(app.getFilesDir(), REPORTED);
                done.delete();
                if (!result.renameTo(done)) result.delete();
            }
        } catch (java.io.IOException e) {
            Log.i(TAG, "npu probe result unreadable: " + e.getMessage());
        }
    }

    private static long versionCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }
}
