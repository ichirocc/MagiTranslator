package nie.translator.rtranslator.plamo.tpu;

import android.content.Context;
import android.os.Debug;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Reads a prompt on the Pixel's TPU (the prefill of the model set that settings' TpuPlamoBench measures) and returns
 * the cache in {@link nie.translator.rtranslator.plamo.PlamoEngine#importPrefix}'s form. It only reads: whether a prompt goes to the TPU, and the
 * download of the files, are the caller's. Chunks are cut at multiples of {@link #T} from position 0, so a prompt
 * gives the same cache whatever was read before; leading chunks unchanged since the last read are kept.
 */
// in its own package: CI compiles plamo/*.java without Android
public final class PlamoTpuReader implements AutoCloseable {
    static final String TAG = "plamo_tpu";
    static final String MODEL = "model_quantized_Google_Tensor_G5.tflite", EMBEDDER = "embedder_quantized.tflite", AUX = "auxiliary.tflite";
    public static final int T = 128, CACHE = 1024, LAYERS = 16, W = 128;
    private static final String SIG = "prefill_" + T, ROPE = "prefill_rope_" + T, MASK = "prefill_mask_" + T, EMB = "prefill_embedder_" + T;
    private static final String[] ROPE_OUT = {"pos_emb_cos", "pos_emb_sin", "pos_emb_local_cos", "pos_emb_local_sin"}, MASK_OUT = {"mask_global", "mask_local"};

    private final File dir;
    private final String dispatchDir;
    private final ReentrantLock lock = new ReentrantLock();
    private Environment env;
    private CompiledModel main, emb, aux;
    private final List<TensorBuffer> buffers = new ArrayList<>();
    private final Map<String, TensorBuffer> ropeIn = new HashMap<>(), ropeOut = new HashMap<>(), maskIn = new HashMap<>(), maskOut = new HashMap<>(),
            embIn = new HashMap<>(), embOut = new HashMap<>(), mainIn = new HashMap<>(), mainOut = new HashMap<>();
    /** the cache as the model takes it: keys [CACHE][W], values [W][CACHE] */
    private final float[][] k = new float[LAYERS][], v = new float[LAYERS][];
    private int[] held = new int[0];
    private volatile String lastInfo = "";

    public PlamoTpuReader(Context c) {
        dir = dir(c);
        dispatchDir = c.getApplicationInfo().nativeLibraryDir;
    }

    /** where TpuPlamoBench keeps the downloaded set */
    public static File dir(Context c) { return new File(c.getNoBackupFilesDir(), "tpu_plamo"); }

    public static boolean filesPresent(File d) {
        return new File(d, MODEL).isFile() && new File(d, EMBEDDER).isFile() && new File(d, AUX).isFile();
    }

    /** false when a file is missing or the models do not open (nothing is downloaded); true when already open */
    public boolean open() {
        lock.lock();
        try {
            if (main != null) return true;
            if (!filesPresent(dir)) { Log.i(TAG, "open: no model files in " + dir.getName()); return false; }
            long t0 = SystemClock.elapsedRealtime(), pss0 = pssKb();
            try {
                Map<Environment.Option, String> opt = new HashMap<>();
                opt.put(Environment.Option.DispatchLibraryDir, dispatchDir);
                env = Environment.create(opt);
                main = CompiledModel.create(new File(dir, MODEL).getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
                emb = CompiledModel.create(new File(dir, EMBEDDER).getAbsolutePath(), new CompiledModel.Options(Accelerator.CPU), env);
                aux = CompiledModel.create(new File(dir, AUX).getAbsolutePath(), new CompiledModel.Options(Accelerator.CPU), env);
                ropeIn.put("input_pos", buffer(aux.createInputBuffer("input_pos", ROPE)));
                for (String n : ROPE_OUT) ropeOut.put(n, buffer(aux.createOutputBuffer(n, ROPE)));
                for (String n : new String[]{"input_tokens", "time_step", "valid_mask"}) maskIn.put(n, buffer(aux.createInputBuffer(n, MASK)));
                for (String n : MASK_OUT) maskOut.put(n, buffer(aux.createOutputBuffer(n, MASK)));
                embIn.put("token_ids", buffer(emb.createInputBuffer("token_ids", EMB)));
                embOut.put("embeddings", buffer(emb.createOutputBuffer("embeddings", EMB)));
                mainIn.put("embeddings", buffer(main.createInputBuffer("embeddings", SIG)));
                for (String n : ROPE_OUT) mainIn.put(n, buffer(main.createInputBuffer(n, SIG)));
                for (String n : MASK_OUT) mainIn.put(n, buffer(main.createInputBuffer(n, SIG)));
                for (int l = 0; l < LAYERS; l++) {
                    for (String kv : new String[]{"k_", "v_"}) {
                        mainIn.put("kv_cache_" + kv + l, buffer(main.createInputBuffer("kv_cache_" + kv + l, SIG)));
                        mainOut.put("kv_slice_" + kv + l, buffer(main.createOutputBuffer("kv_slice_" + kv + l, SIG)));
                    }
                    k[l] = new float[CACHE * W];
                    v[l] = new float[W * CACHE];
                }
                held = new int[0];
                Log.i(TAG, String.format(Locale.ROOT, "open: %d ms, memory +%d MB (PSS %d -> %d MB), all on the TPU: %b",
                        SystemClock.elapsedRealtime() - t0, (pssKb() - pss0) / 1024, pss0 / 1024, pssKb() / 1024, main.isNonCpuFullyAccelerated()));
                return true;
            } catch (Throwable e) {
                Log.w(TAG, "open failed", e);
                release();
                return false;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * {@code tokens} = the prompt's tokens but the last ({@link nie.translator.rtranslator.plamo.PlamoEngine#importPrefix}'s ids), read on the TPU.
     * {@code reusedCount} = how many leading tokens the caller knows to be those of the last read here; whole leading
     * chunks inside it are not read again (0 = read everything). Returns keys then values of every layer,
     * tokens.length x W each, or null: not open, another read is running, too long for the cache, or the read failed.
     */
    @Nullable
    public float[][] read(int[] tokens, int reusedCount) {
        if (tokens == null || tokens.length == 0 || tokens.length > CACHE) return null;
        if (!lock.tryLock()) return null;
        try {
            if (main == null) return null;
            long t0 = System.nanoTime(), npu = 0;
            int n = tokens.length, from = keptChunks(held, tokens, reusedCount) * T, chunks = 0;
            held = new int[0];   // a read that fails leaves nothing to keep
            for (int l = 0; l < LAYERS; l++) clearFrom(k[l], v[l], from);
            for (int p = from; p < n; p += T, chunks++) npu += chunk(tokens, p, Math.min(n, p + T));
            float[][] kv = new float[2 * LAYERS][n * W];
            for (int l = 0; l < LAYERS; l++) {
                System.arraycopy(k[l], 0, kv[l], 0, n * W);
                for (int t = 0; t < n; t++) for (int i = 0; i < W; i++) kv[LAYERS + l][t * W + i] = v[l][i * CACHE + t];
            }
            held = tokens.clone();
            lastInfo = String.format(Locale.ROOT, "tokens %d, kept %d, chunks %d, tpu %d ms, all %d ms", n, from, chunks, npu / 1_000_000, (System.nanoTime() - t0) / 1_000_000);
            Log.i(TAG, "read: " + lastInfo);
            return kv;
        } catch (Throwable e) {
            Log.w(TAG, "read failed", e);
            lastInfo = "failed: " + e;
            return null;
        } finally {
            lock.unlock();
        }
    }

    /** the last read in words: tokens, kept, chunks, times; or why it failed */
    public String lastInfo() { return lastInfo; }

    /** the leading chunks of T tokens that need no new read: the same in both and inside the caller's reusedCount */
    static int keptChunks(int[] held, int[] tokens, int reusedCount) {
        int same = 0, max = Math.min(Math.min(held.length, tokens.length), Math.max(0, reusedCount));
        while (same < max && held[same] == tokens[same]) same++;
        return same / T;
    }

    /** empties the positions from {@code from} on (keys [CACHE][W], values [W][CACHE]) */
    static void clearFrom(float[] k, float[] v, int from) {
        Arrays.fill(k, from * W, k.length, 0f);
        if (from == 0) { Arrays.fill(v, 0f); return; }
        for (int i = 0; i < W; i++) Arrays.fill(v, i * CACHE + from, (i + 1) * CACHE, 0f);
    }

    /** what the set's cache update does: the first m rows of a chunk's slices (keys [T][W], values [W][T]) go to position p */
    static void store(float[] k, float[] v, float[] kSlice, float[] vSlice, int p, int m) {
        System.arraycopy(kSlice, 0, k, p * W, m * W);
        for (int i = 0; i < W; i++) System.arraycopy(vSlice, i * T, v, i * CACHE + p, m);
    }

    /** tokens [p, end) as one chunk at position p; the time inside the TPU's model in ns */
    private long chunk(int[] tokens, int p, int end) throws Exception {
        int m = end - p;
        int[] tok = new int[T], pos = new int[T];
        boolean[] valid = new boolean[T];
        System.arraycopy(tokens, p, tok, 0, m);
        for (int i = 0; i < T; i++) { pos[i] = p + i; valid[i] = i < m; }
        ropeIn.get("input_pos").writeInt(pos);
        aux.run(ropeIn, ropeOut, ROPE);
        maskIn.get("input_tokens").writeInt(tok);
        maskIn.get("time_step").writeInt(new int[]{p});
        maskIn.get("valid_mask").writeBoolean(valid);
        aux.run(maskIn, maskOut, MASK);
        embIn.get("token_ids").writeInt(tok);
        emb.run(embIn, embOut, EMB);
        mainIn.get("embeddings").writeFloat(embOut.get("embeddings").readFloat());
        for (String n : ROPE_OUT) mainIn.get(n).writeFloat(ropeOut.get(n).readFloat());
        for (String n : MASK_OUT) mainIn.get(n).writeFloat(maskOut.get(n).readFloat());
        for (int l = 0; l < LAYERS; l++) {
            mainIn.get("kv_cache_k_" + l).writeFloat(k[l]);
            mainIn.get("kv_cache_v_" + l).writeFloat(v[l]);
        }
        long a = System.nanoTime();
        main.run(mainIn, mainOut, SIG);
        long ns = System.nanoTime() - a;
        for (int l = 0; l < LAYERS; l++) store(k[l], v[l], mainOut.get("kv_slice_k_" + l).readFloat(), mainOut.get("kv_slice_v_" + l).readFloat(), p, m);
        return ns;
    }

    private TensorBuffer buffer(TensorBuffer b) {
        buffers.add(b);
        return b;
    }

    private static long pssKb() {
        Debug.MemoryInfo mi = new Debug.MemoryInfo();
        Debug.getMemoryInfo(mi);
        return mi.getTotalPss();
    }

    private void release() {
        for (TensorBuffer b : buffers) try { b.close(); } catch (Throwable ignored) { }
        buffers.clear();
        for (Map<String, TensorBuffer> m : List.of(ropeIn, ropeOut, maskIn, maskOut, embIn, embOut, mainIn, mainOut)) m.clear();
        for (CompiledModel m : new CompiledModel[]{main, emb, aux}) if (m != null) try { m.close(); } catch (Throwable ignored) { }
        if (env != null) try { env.close(); } catch (Throwable ignored) { }
        main = emb = aux = null;
        env = null;
        Arrays.fill(k, null);
        Arrays.fill(v, null);
        held = new int[0];
    }

    /** waits for a running read; safe to call again */
    @Override
    public void close() {
        lock.lock();
        try {
            release();
        } finally {
            lock.unlock();
        }
    }
}
