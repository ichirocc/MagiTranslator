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

    static native String nativeProbe(String outPath, int startStep);

    /** main process, at start: reports an earlier result; starts the probe once for this app version, and again
     *  after the step that crashed it (magi.194, at most MAX_RESUMES times) */
    public static void schedule(Context context, android.os.Handler handler) {
        final Context app = context.getApplicationContext();
        report(app);
        final long version = versionCode(app);
        final File marker = new File(app.getFilesDir(), "npu_probe_started_" + version);
        final File resume = new File(app.getFilesDir(), RESUME + version);
        final int startStep;
        final int tries;
        if (!marker.exists()) {
            startStep = 0;
            tries = 0;
        } else if (resume.exists()) {
            int[] r = readResume(resume);
            if (r == null || r[1] >= MAX_RESUMES) return;
            startStep = r[0];
            tries = r[1] + 1;
        } else {
            return;
        }
        handler.postDelayed(() -> {
            try {
                app.startService(new Intent(app, NpuProbeService.class).putExtra(NpuProbeService.EXTRA_START_STEP, startStep));
            } catch (RuntimeException e) {   //not allowed in the background: tried again at the next start
                Log.i(TAG, "npu probe not started now: " + e.getClass().getSimpleName());
                return;
            }
            try { marker.createNewFile(); } catch (java.io.IOException ignored) {}
            if (tries > 0) {   //a crash of this run writes a new resume file (report)
                try { Files.write(resume.toPath(), ("-1 " + tries).getBytes(StandardCharsets.UTF_8)); } catch (java.io.IOException ignored) {}
            }
            Log.i(TAG, "npu probe started (process :npuprobe, from step " + startStep + (tries > 0 ? ", after a crash" : "") + ")");
            handler.postDelayed(() -> report(app), REPORT_DELAY_MS);
        }, START_DELAY_MS);
    }

    static final String RESUME = "npu_probe_resume_";
    private static final int MAX_RESUMES = 3;

    /** {next step, tries so far}; next step -1: the run in progress (no crash seen yet) */
    private static int[] readResume(File f) {
        try {
            String[] p = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split("\\s+");
            int next = Integer.parseInt(p[0]);
            return next < 0 ? null : new int[]{next, Integer.parseInt(p[1])};
        } catch (Exception e) {
            return null;
        }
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
            if (!ended && stale) {
                //magi.194: the step it was running when it stopped ("npu step k: ..." written before step k runs);
                //the next start goes on after it. A stop before the first step (device list, op table) is not resumed
                int crashed = -1;
                for (String l : lines) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("^npu step (\\d+):").matcher(l);
                    if (m.find()) crashed = Integer.parseInt(m.group(1));
                }
                File resume = new File(app.getFilesDir(), RESUME + versionCode(app));
                int[] prev = resume.exists() ? readResumeAny(resume) : new int[]{-1, 0};
                if (crashed >= 0) {
                    Log.i(TAG, "npu probe crashed in step " + crashed + ": the next start goes on from step " + (crashed + 1));
                    Files.write(resume.toPath(), ((crashed + 1) + " " + prev[1]).getBytes(StandardCharsets.UTF_8));
                } else {
                    Log.i(TAG, "npu probe stopped before its measurements: not started again");
                    resume.delete();
                }
            }
            if (ended) new File(app.getFilesDir(), RESUME + versionCode(app)).delete();
            if (ended || stale) {
                File done = new File(app.getFilesDir(), REPORTED);
                done.delete();
                if (!result.renameTo(done)) result.delete();
            }
        } catch (java.io.IOException e) {
            Log.i(TAG, "npu probe result unreadable: " + e.getMessage());
        }
    }

    /** {next step, tries} whatever the step (also -1) */
    private static int[] readResumeAny(File f) {
        try {
            String[] p = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split("\\s+");
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1])};
        } catch (Exception e) {
            return new int[]{-1, 0};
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
