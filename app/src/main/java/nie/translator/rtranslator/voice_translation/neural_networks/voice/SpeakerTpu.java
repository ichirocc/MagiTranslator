package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import java.io.File;
import java.util.Collections;

import nie.translator.rtranslator.downloader.ModelSources;
import nie.translator.rtranslator.downloader.ParallelDownload;

/**
 * Setting speakerTpu (off by default): SpeakerSplit's voice model CAM++ on the TPU of the Tensor G5 (Pixel 10), so that
 * looking for another speaker leaves the processor to the recognition and the translation. The file holds the same
 * weights, compiled ahead for this chip only and for four windows of 1.5 s at once (src/speaker.rs, cuts_fixed).
 *
 * Anything that does not work here (another chip, no file, not opened, not all on the TPU, answers unlike the CPU's)
 * leaves SpeakerSplit on the CPU, as without the setting. Used by SpeakerSplit under its lock.
 */
public final class SpeakerTpu {
    private static final String TAG = "speaker_tpu";
    public static final String KEY = "speakerTpu";
    /** set while the model is being opened: found set at the next start, the opening ended the app, and the switch goes off */
    static final String KEY_OPENING = "speakerTpuOpening";
    /** the name in ModelSources and in SpeakerSplit's folder */
    public static final String FILE = "Speaker_campplus_tpu_g5.tflite";
    public static final int MB = 18;
    private static final String SIGNATURE = "serving_default", IN = "args_0", OUT = "output_0";

    /** what the native code calls: the features of four windows in, their four voices out */
    interface Run { float[] run(float[] features); }

    private static final SpeakerTpuTrust trust = new SpeakerTpuTrust();
    private static Environment env;
    private static CompiledModel model;
    private static TensorBuffer in, out;

    private SpeakerTpu() {}

    /** the file is compiled for this chip and runs on no other */
    public static boolean chip() { return SpeakerTpuTrust.chip(Build.SOC_MANUFACTURER, Build.SOC_MODEL); }

    static File file(Context c) { return new File(new File(c.getFilesDir(), SpeakerSplit.DIR), FILE); }

    public static boolean downloaded(Context c) { return file(c).isFile(); }

    /** blocks; null when the file is there and is the right one, otherwise what went wrong */
    public static String download(Context c) {
        File to = file(c), dir = to.getParentFile();
        if (to.isFile()) return null;
        if (dir == null || !dir.isDirectory() && !dir.mkdirs()) return "no folder";
        File got = new File(dir, FILE + ".new");   //under its own name only when checked
        try {
            ParallelDownload d = new ParallelDownload(ModelSources.downloadUrl(FILE), got, (bytes, total) -> { });
            if (d.run() != ParallelDownload.Result.DONE) return String.valueOf(d.failure() == null ? "download" : d.failure().getMessage());
            if (!ModelSources.verify(got, FILE)) return "SHA-256";
            return got.renameTo(to) ? null : "rename";
        } catch (Exception e) {
            return e.toString();
        } finally {
            if (got.exists() && !got.delete()) Log.w(TAG, "not deleted: " + got);
        }
    }

    /** whether the TPU is to be tried for a recording */
    static boolean wanted(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, false) && chip() && !trust.off() && downloaded(c);
    }

    /** opens the model the first time; false: the CPU is used */
    static boolean ready(Context c) {
        if (model != null) return true;
        SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
        if (sp.getBoolean(KEY_OPENING, false)) {
            Log.w(TAG, "the app ended while the TPU model was being opened: the switch is set back to off");
            sp.edit().putBoolean(KEY, false).putBoolean(KEY_OPENING, false).commit();
            trust.refuse();
            return false;
        }
        sp.edit().putBoolean(KEY_OPENING, true).commit();
        long t0 = SystemClock.elapsedRealtime();
        try {
            env = Environment.create(Collections.singletonMap(Environment.Option.DispatchLibraryDir, c.getApplicationInfo().nativeLibraryDir));
            model = CompiledModel.create(file(c).getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
            if (!model.isNonCpuFullyAccelerated()) throw new IllegalStateException("not all of it on the TPU");
            in = model.createInputBuffer(IN, SIGNATURE);
            out = model.createOutputBuffer(OUT, SIGNATURE);
            long t1 = SystemClock.elapsedRealtime();
            run(new float[SpeakerTpuTrust.INPUT]);   //the first run is several times slower
            Log.i(TAG, "opened in " + (t1 - t0) + " ms, first run " + (SystemClock.elapsedRealtime() - t1) + " ms");
            return true;
        } catch (Throwable e) {   //the vendor's library may fail in ways of its own
            Log.w(TAG, "not opened, the CPU is used: " + e);
            trust.refuse();
            close();
            return false;
        } finally {
            sp.edit().putBoolean(KEY_OPENING, false).commit();
        }
    }

    static float[] run(float[] features) throws Exception {
        in.writeFloat(features);
        model.run(Collections.singletonMap(IN, in), Collections.singletonMap(OUT, out), SIGNATURE);
        return out.readFloat();
    }

    /** the runner for the native code; an error there is a null here */
    static Run runner() {
        return features -> {
            try {
                return run(features);
            } catch (Throwable e) {
                Log.w(TAG, "run: " + e);
                return null;
            }
        };
    }

    /** whether its voices were compared with the CPU's since the app started */
    static boolean compared() { return trust.compared(); }

    /** the least likeness to the CPU's voices of the same sound (Speaker::nearness); false: the CPU is used from now on */
    static boolean compared(float nearness) {
        boolean ok = trust.compared(nearness);
        Log.i(TAG, "likeness to the CPU's voices " + nearness + (ok ? "" : ", the CPU is used"));
        if (!ok && trust.off()) close();
        return ok;
    }

    static void worked(boolean ok) {
        trust.worked(ok);
        if (trust.off()) { Log.w(TAG, "failed twice in a row, the CPU is used"); close(); }
    }

    static void close() {
        try {
            if (in != null) in.close();
            if (out != null) out.close();
            if (model != null) model.close();
            if (env != null) env.close();
        } catch (Throwable e) {
            Log.w(TAG, "close: " + e);
        }
        in = out = null;
        model = null;
        env = null;
    }
}
