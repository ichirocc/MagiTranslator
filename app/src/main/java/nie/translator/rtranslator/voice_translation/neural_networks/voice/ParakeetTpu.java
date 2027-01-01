package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import nie.translator.rtranslator.tools.DeviceTurn;

import java.io.Closeable;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Japanese and the Nepali model's encoder on the Tensor G5's TPU (setting parakeetTpu, always on since 12-30),
 * each in a file and a model of its own. A file holds the installed model's own weights (Japanese: 8-bit, widened to 16
 * inside the model) compiled for the G5 with one signature of 10 s; TpuFiles or the
 * trial screen's measurement downloads and checks it, and only a checked file is opened. The first parts are recognised
 * on both sides and the CPU's text is used, until {@link TpuTrust} has seen the same words; the Nepali one is judged
 * when it is opened, by sentences the app brings along ({@link TpuSample}). A part goes
 * features (native) -> this encoder, in overlapping windows when it is over 10 s (TpuWindows) -> decoding (native) in
 * ParakeetJa; any failure here, or a part over 30 s (Nepali: over 10 s), is recognised as before on the CPU.
 */
public final class ParakeetTpu implements Closeable {
    private static final String TAG = "parakeet_tpu";
    public static final String KEY = "parakeetTpu";
    /** the name of the file being opened: found at the next start, the app ended meanwhile; after the second time that file is not opened again */
    static final String KEY_OPENING = "parakeetTpuOpeningFile";
    /** the Japanese one */
    public static final String FILE = "encoder_ja_v5_enc10_w8dq_Google_Tensor_G5.tflite";
    /** the same weights in 16 bits (1.1 GB, up to magi.624): used until the 8-bit file is there, deleted once that passed */
    private static final String FILE_16 = "encoder_ja_v5_enc10_Google_Tensor_G5.tflite";
    /** the Nepali one: parakeet-ne v2 */
    static final String FILE_NE = "encoder_ne_v2_enc10_Google_Tensor_G5.tflite";
    static final String SIG = "enc10", FEATURES = "features", MASK = "mask", OUT = "output_0";
    /** frames of 10 ms the signature takes, mel bands */
    static final int T = TpuWindows.T, MELS = 80;
    /** the width of an output frame, and the input frames to one */
    final int d, step;
    /** the longest part it takes, in frames; the Nepali one no windows: joined, they made more word errors (25.9% against 24.9%) */
    final int longest;
    private final File file;
    private volatile int agreed;

    private final Environment env;
    private final CompiledModel model;
    private final TensorBuffer features, mask, out;
    private final Map<String, TensorBuffer> ins = new HashMap<>(), outs = new HashMap<>();
    private boolean closed, broken;
    /** the models open in this process (one, but for the moment a reload overlaps the model before) */
    private static final Set<ParakeetTpu> OPEN = ConcurrentHashMap.newKeySet();

    private ParakeetTpu(boolean nepali, File file, Environment env, CompiledModel model, TensorBuffer features, TensorBuffer mask, TensorBuffer out) {
        d = nepali ? 512 : 1024;
        step = nepali ? 4 : 8;
        longest = nepali ? T : TpuWindows.LONGEST;
        this.file = file;
        agreed = agreed(file);
        this.env = env;
        this.model = model;
        this.features = features;
        this.mask = mask;
        this.out = out;
        ins.put(FEATURES, features);
        ins.put(MASK, mask);
        outs.put(OUT, out);
    }

    /** where the measurement keeps the file (TpuSmallBench.dir) */
    public static File file(Context c) {
        File dir = new File(c.getNoBackupFilesDir(), "tpu_small"), f = new File(dir, FILE), before = new File(dir, FILE_16);
        return !ready(f) && ready(before) ? before : f;
    }

    /** whether the measurement is to mark this file when it matches the release's list */
    public static boolean isHearing(String name) { return name.equals(FILE) || name.equals(FILE_NE); }

    /** whether hearing uses this file of the folder it shares with the measurements (its marks and a download under way too) */
    public static boolean usedByHearing(String name) { return name.startsWith(FILE) || name.startsWith(FILE_NE) || name.startsWith(FILE_16); }

    /** the measurement, after the 8-bit file passed in {@code dir} */
    public static void passed(File dir) {
        TpuTrust.update(trust(new File(dir, FILE)), was -> TpuTrust.NEEDED);
        deleteBefore(dir);
    }

    private static void deleteBefore(File dir) {
        File before = new File(dir, FILE_16);
        unchecked(before);
        if (before.exists() && !before.delete()) Log.w(TAG, "the 16-bit file not deleted");
    }

    private static File mark(File f) { return new File(f.getPath() + ".ok"); }

    /** beside the file: how far its texts were the CPU's (TpuTrust), kept over restarts */
    private static File trust(File f) { return new File(f.getPath() + (f.getName().equals(FILE_NE) ? ".same2" : ".same")); }   //2: up to magi.653 the Nepali one was judged by the parts heard

    private static int agreed(File f) { return TpuTrust.read(trust(f)); }

    /** whether its text is used; until then the part is recognised on the CPU too */
    boolean trusted() { return TpuTrust.trusted(agreed); }

    /** the same part's text from both sides; false: this model is not used any more */
    synchronized boolean compared(String cpu, String tpu) {
        if (!there(file)) return true;   //deleted meanwhile: a count left behind would be taken for the next file's
        int now = TpuTrust.update(trust(file), was -> TpuTrust.next(was, cpu, tpu));
        if (now != agreed) {
            agreed = now;
            Log.i(TAG, file.getName() + ": " + (TpuTrust.refused(now) ? "its texts are not the CPU's: not used"
                    : TpuTrust.trusted(now) ? "its texts are the CPU's: used from now on" : "compared with the CPU's text (" + now + ")"));
            if (TpuTrust.trusted(now) && file.getName().equals(FILE)) deleteBefore(file.getParentFile());
        }
        return !TpuTrust.refused(now);
    }

    /** after {@link TpuSample}: used from the first part on, or not any more */
    synchronized void judged(boolean alike) {
        if (there(file)) agreed = TpuTrust.update(trust(file), was -> alike ? TpuTrust.NEEDED : TpuTrust.REFUSED);
        Log.i(TAG, file.getName() + ": " + (alike ? "writes the sample sentences: used from now on" : "does not write the sample sentences: not used"));
    }

    /** the measurement, after the file's size and SHA-256 matched the release's list */
    public static void checked(File f, String sha256) {
        try {
            Files.write(mark(f).toPath(), (f.length() + " " + sha256).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "mark not written", e);
        }
    }

    /** the measurement, before the file is deleted or downloaded again */
    public static void unchecked(File f) {
        File m = mark(f);
        if (m.exists() && !m.delete()) Log.w(TAG, "mark not deleted");
        if (trust(f).exists() && !trust(f).delete()) Log.w(TAG, "trust not deleted");
    }

    /** whether hearing holds the model now: a measurement beside it would open the same model twice */
    public static boolean isOpen() { return !OPEN.isEmpty(); }

    /** for the measurement: closed at once, and every part from the next one is recognised on the CPU */
    public static void closeAll() {
        for (ParakeetTpu t : OPEN) t.close();
    }

    /** whether the Japanese one is expected to open and its text is used from the first part on */
    static boolean proved(Context c) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(c);
        File f = file(c);
        return sp.getBoolean(KEY, false) && sp.getString(KEY_OPENING, null) == null && ready(f)
                && TpuTrust.trusted(agreed(f)) && ParakeetJa.fitsTpu(c);
    }

    static boolean ready(File f) { return there(f) && !TpuTrust.refused(agreed(f)); }

    /** whether the checked file is there */
    static boolean there(File f) {
        try {
            File m = mark(f);
            if (!f.isFile() || !m.isFile()) return false;
            String[] s = new String(Files.readAllBytes(m.toPath()), StandardCharsets.UTF_8).trim().split(" ");
            return s.length == 2 && Long.parseLong(s[0]) == f.length();
        } catch (Exception e) {
            return false;
        }
    }

    @Nullable
    static ParakeetTpu open(Context c) { return open(c, false); }

    /** null when the checked file is not there, or the TPU does not take the whole model */
    @Nullable
    static synchronized ParakeetTpu open(Context c, boolean nepali) {   //one at a time: the mark of an opening under way is one for both
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(c);
        if (!sp.getBoolean(KEY, false)) return null;
        File f = nepali ? new File(file(c).getParentFile(), FILE_NE) : file(c);
        String ended = sp.getString(KEY_OPENING, null);
        if (ended != null) {
            Log.w(TAG, "the app ended while " + ended + " was being opened");
            File e = new File(f.getParentFile(), ended);
            TpuTrust.update(trust(e), TpuTrust::strike);
            sp.edit().remove(KEY_OPENING).commit();
            if (!nepali) f = file(c);
        }
        if (!ready(f)) {
            Log.i(TAG, f.getName() + (there(f) ? ": refused before" : ": not there yet") + ", hearing stays on the CPU");
            return null;
        }
        if (nepali ? !ParakeetNe.fitsTpu(c) : !ParakeetJa.fitsTpu(c)) {
            Log.w(TAG, "the installed model is not the one whose encoder the file holds (" + f.getName() + "): hearing stays on the CPU");
            return null;
        }
        if (!nie.translator.rtranslator.tools.MemoryGuard.hasRoomFor(c, f.length())) {   // beside the CPU model, which stays for the long parts
            Log.w(TAG, "not enough free memory for the TPU model: hearing stays on the CPU");
            return null;
        }
        sp.edit().putString(KEY_OPENING, f.getName()).commit();
        long t0 = SystemClock.elapsedRealtime();
        Environment env = null;
        CompiledModel m = null;
        TensorBuffer x = null, k = null, o = null;
        ParakeetTpu t = null;
        try {
            Map<Environment.Option, String> opt = new HashMap<>();
            opt.put(Environment.Option.DispatchLibraryDir, c.getApplicationInfo().nativeLibraryDir);
            env = Environment.create(opt);
            m = CompiledModel.create(f.getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
            if (!m.isNonCpuFullyAccelerated()) throw new IllegalStateException("not all of the model is taken by the TPU");
            x = m.createInputBuffer(FEATURES, SIG);
            k = m.createInputBuffer(MASK, SIG);
            o = m.createOutputBuffer(OUT, SIG);
            t = new ParakeetTpu(nepali, f, env, m, x, k, o);
            long opened = SystemClock.elapsedRealtime();
            float[] ones = new float[T];
            Arrays.fill(ones, 1f);
            float[] first = t.run("parakeet_enc_open", new float[T * MELS], ones, T / 100.0);   // the first run is several times slower: kept out of the first part, and out of the coordinator's speed of the others
            if (first == null || first.length != T / t.step * t.d) throw new IllegalStateException("unexpected output" + (first == null ? "" : " of " + first.length + " values"));
            Log.i(TAG, (nepali ? "Nepali" : "Japanese") + " encoder on the TPU: opened in " + (opened - t0) + " ms, first run " + (SystemClock.elapsedRealtime() - opened) + " ms");
            t.agreed = TpuTrust.update(trust(f), TpuTrust::opened);
            OPEN.add(t);
            if (!sp.getBoolean(KEY, false)) throw new IllegalStateException("switched off while opening");   // closeAll came before the model was in OPEN
            return t;
        } catch (Throwable e) {   // the NPU library fails in ways of its own
            Log.w(TAG, "not opened, hearing stays on the CPU", e);
            if (t != null) {
                t.close();
            } else {
                for (TensorBuffer b : new TensorBuffer[]{x, k, o}) if (b != null) try { b.close(); } catch (Throwable ignored) { }
                if (m != null) try { m.close(); } catch (Throwable ignored) { }
                if (env != null) try { env.close(); } catch (Throwable ignored) { }
            }
            return null;
        } finally {
            sp.edit().remove(KEY_OPENING).commit();
        }
    }

    /**
     * The encoder's output [T / 8][D] frame-major for features [T][MELS] frame-major and the mask [T] (1 where there is
     * sound), {@code seconds} of it. Null after a failure or once closed: the caller lets go of this model and
     * recognises on the CPU.
     */
    @Nullable
    float[] run(float[] x, float[] k, double seconds) { return run("parakeet_enc", x, k, seconds); }

    @Nullable
    private synchronized float[] run(String job, float[] x, float[] k, double seconds) {
        if (closed || broken) return null;
        // one job at a time on the TPU, hearing first (the translation model's reading runs there too)
        try (DeviceTurn turn = DeviceTurn.take(job, DeviceTurn.HEARING, seconds, DeviceTurn.TPU)) {
            features.writeFloat(x);
            mask.writeFloat(k);
            model.run(ins, outs, SIG);
            float[] y = out.readFloat();
            for (float v : y) if (!Float.isFinite(v)) throw new IllegalStateException("broken values");   // the decoder would write nothing, or anything
            if (turn != null) turn.done();
            return y;
        } catch (Throwable e) {
            Log.w(TAG, "run failed, hearing goes back to the CPU", e);
            broken = true;
            return null;
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        OPEN.remove(this);
        for (TensorBuffer b : new TensorBuffer[]{features, mask, out}) try { b.close(); } catch (Throwable ignored) { }
        try { model.close(); } catch (Throwable ignored) { }
        try { env.close(); } catch (Throwable ignored) { }
    }
}
