package nie.translator.rtranslator.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.downloader.ModelSources;
import nie.translator.rtranslator.downloader.ParallelDownload;
import nie.translator.rtranslator.tools.CrashLog;

/**
 * Settings, trial screen, "speech and picture models on the TPU" (12-28): the small models compiled for the Tensor
 * G5's TPU (speaker-change detector and speaker embedding with batch 1 and 4, picture reading's detection and
 * recognition; the speech encoder compiles too but comes out at 3.4 GB, too large to hand out) run on the TPU and, as the same original file, on the CPU with
 * the same made-up input. Per model: time to open, time per run on each side, and how close the TPU's outputs are to
 * the CPU's (cosine, largest difference). The list of models, their inputs and checksums come from the release's
 * manifest.json. Files are kept until "delete".
 */
final class TpuSmallBench implements DefaultLifecycleObserver {
    static final String TAG = "tpu_small";
    static final String BASE = "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-small-2/";
    /** the speech encoder's shape with random weights, one 10-second signature; measured on the TPU only (its own button: 1.1 GB) */
    static final String ENCODER = "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-enc10-1/";
    static final int CPU_RUNS = 5, TPU_RUNS = 10;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile ParallelDownload download;
    private AlertDialog progress;

    private final String base;
    private final int title;

    private TpuSmallBench(Fragment fragment, String base, int title) {
        this.base = base;
        this.title = title;
        this.fragment = fragment;
        this.global = (Global) fragment.requireActivity().getApplication();
    }

    static File dir(Context c) { return new File(c.getNoBackupFilesDir(), "tpu_small"); }

    static void show(Fragment fragment) {
        Context c = fragment.requireContext();
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_small_bench)
                .setMessage("話者を見分けるモデルと写真を読むモデルを、TPU と CPU の両方で同じ入力で動かし、"
                        + "速さと出力の近さを比べます（1〜2 分）。初回は測るためのファイル（合わせて約 115 MB）をダウンロードします。画面を開いたままにしてください。"
                        + "ファイルは「消す」まで残ります。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuSmallBench(fragment, BASE, R.string.preference_title_tpu_small_bench).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteAll(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    static void showEncoder(Fragment fragment) {
        Context c = fragment.requireContext();
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_encoder_bench)
                .setMessage("聞き取りの encoder と同じ形のモデル（重みは乱数、10 秒ぶんの音）を TPU で動かし、開く時間と 1 回の時間を測ります（1〜2 分）。"
                        + "初回は測るためのファイル（約 1.1 GB）をダウンロードします。Wi-Fi で、画面を開いたままにしてください。ファイルは「消す」まで残ります。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuSmallBench(fragment, ENCODER, R.string.preference_title_tpu_encoder_bench).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteAll(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    private static void deleteAll(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        if (f.exists() && !f.delete()) Log.w(TAG, "not deleted: " + f);
    }

    private void start() {
        if (!fragment.isAdded()) return;
        if (!RUNNING.compareAndSet(false, true)) {
            android.widget.Toast.makeText(global, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        progress = new AlertDialog.Builder(fragment.requireContext())
                .setTitle(title)
                .setMessage(fragment.getString(R.string.speed_bench_preparing))
                .setNegativeButton(R.string.speed_bench_stop, (d, w) -> stop())
                .setCancelable(false)
                .create();
        progress.show();
        if (progress.getWindow() != null) progress.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        fragment.getLifecycle().addObserver(this);
        new Thread(() -> {
            String result;
            try {
                result = measure();
            } catch (Throwable e) {   // the NPU library may fail in ways of its own: reported, not crashed
                Log.w(TAG, "failed", e);
                result = "失敗しました: " + e;
            } finally {
                RUNNING.set(false);
            }
            final String text = result;
            main.post(() -> finish(text));
        }, "tpuSmall").start();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        stop();
        close();
    }

    private void stop() {
        stopped = true;
        ParallelDownload d = download;
        if (d != null) d.stop(false);
    }

    private void close() {
        fragment.getLifecycle().removeObserver(this);
        if (progress != null) { progress.dismiss(); progress = null; }
    }

    private void finish(@Nullable String text) {
        close();
        if (stopped || !fragment.isAdded() || text == null) return;
        Context c = fragment.requireContext();
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        int pad = (int) (20 * c.getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad / 2, pad, pad / 2);
        ScrollView sv = new ScrollView(c);
        sv.addView(tv);
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.log_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MagiTranslator TPU", text));
                })
                .show();
    }

    private void say(String text) {
        main.post(() -> { if (progress != null) progress.setMessage(text); });
    }

    private static void line(StringBuilder out, String s) {
        out.append(s).append('\n');
        Log.i(TAG, s);
    }

    /** null when stopped */
    @Nullable
    private String measure() throws Exception {
        File d = dir(global);
        if (!d.exists() && !d.mkdirs()) return "保存先を作れませんでした";
        JSONArray models;
        try {
            models = new JSONObject(new String(get(base + "manifest.json"), StandardCharsets.UTF_8)).getJSONArray("models");
        } catch (Exception e) {
            return "一覧を取れませんでした: " + e.getMessage();
        }
        StringBuilder out = new StringBuilder();
        out.append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append("  ").append(CrashLog.version(global))
                .append('\n').append(android.os.Build.MODEL).append("  ").append(android.os.Build.SOC_MODEL).append('\n')
                .append("ファイル ").append(base.replaceAll(".*/download/|/$", "")).append('\n');
        out.append("熱（始め） ").append(heat()).append('\n');
        Map<Environment.Option, String> opt = new HashMap<>();
        opt.put(Environment.Option.DispatchLibraryDir, global.getApplicationInfo().nativeLibraryDir);
        Environment env = Environment.create(opt);
        try {
            line(out, "使える計算機 " + env.getAvailableAccelerators());
            for (int i = 0; i < models.length() && !stopped; i++) {
                JSONObject m = models.getJSONObject(i);
                String name = m.getString("name");
                line(out, "");
                line(out, name);
                JSONObject tf = m.getJSONObject("tpu"), cf = m.optJSONObject("cpu");   // no "cpu": measured on the TPU only
                File tpu = new File(d, tf.getString("name")), cpu = cf == null ? null : new File(d, cf.getString("name"));
                String e = fetch(base + tf.getString("name"), tpu, tf);
                if (e == null && cf != null) e = fetch(m.optString("cpu_url", base + cf.getString("name")), cpu, cf);
                if (stopped) return null;
                if (e != null) { line(out, "  " + e); continue; }
                try {
                    one(out, env, m.getJSONArray("signatures"), tpu, cpu, name, checkInputs(out, d, m.optJSONObject("check")),
                            m.optJSONObject("check") == null ? 0.3f : (float) m.getJSONObject("check").optDouble("threshold", 0.3));
                } catch (Throwable t) {   // one model failing must not hide the others
                    Log.w(TAG, name, t);
                    line(out, "  失敗: " + t);
                }
                line(out, "  熱 " + heat());
            }
        } finally {
            env.close();
        }
        if (stopped) return null;
        String result = out.toString();
        CrashLog.keepSpeedResult(global, result);
        return result;
    }

    /** the same made-up input through the original file on the CPU and the compiled file on the TPU, every signature */
    private void one(StringBuilder out, Environment env, JSONArray sigs, File tpuFile, @Nullable File cpuFile, String name, List<File> checks, float threshold) throws Exception {
        Map<String, float[][]> want = new HashMap<>();
        List<float[]> wantReal = new ArrayList<>();
        long t0 = SystemClock.elapsedRealtime();
        if (cpuFile != null) {
        say(name + " を CPU で測っています");
        CompiledModel cpu = CompiledModel.create(cpuFile.getAbsolutePath(), new CompiledModel.Options(Accelerator.CPU), env);
        try {
            long open = SystemClock.elapsedRealtime() - t0;
            for (int s = 0; s < sigs.length() && !stopped; s++) {
                JSONObject sig = sigs.getJSONObject(s);
                List<Long> ms = new ArrayList<>();
                want.put(sig.getString("sig"), runSig(cpu, sig, CPU_RUNS, ms));
                line(out, "  CPU " + sig.getString("sig") + shapes(sig) + ": 開く " + open + " ms、1 回 中央値 " + median(ms) + " ms " + ms);
            }
            for (File f : checks) if (!stopped) wantReal.add(runReal(cpu, sigs.getJSONObject(0), f));
        } finally {
            cpu.close();
        }
        }
        if (stopped) return;
        say(name + " を TPU で測っています");
        line(out, "  メモリ（TPU で開く前） " + GpuEncoderBench.memory());
        t0 = SystemClock.elapsedRealtime();
        CompiledModel tpu = CompiledModel.create(tpuFile.getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
        try {
            long open = SystemClock.elapsedRealtime() - t0;
            line(out, "  メモリ（TPU で開いた後） " + GpuEncoderBench.memory());
            boolean full = tpu.isNonCpuFullyAccelerated();
            for (int s = 0; s < sigs.length() && !stopped; s++) {
                JSONObject sig = sigs.getJSONObject(s);
                List<Long> ms = new ArrayList<>();
                float[][] got = runSig(tpu, sig, TPU_RUNS, ms);
                float[][] ref = want.get(sig.getString("sig"));
                StringBuilder near = new StringBuilder();
                for (int o = 0; ref != null && o < got.length; o++) near.append(o == 0 ? "" : "、").append(near(ref[o], got[o]));
                line(out, "  TPU " + sig.getString("sig") + ": 開く " + open + " ms、TPU で全部 " + full + "、1 回 中央値 " + median(ms.subList(1, ms.size())) + " ms " + ms
                        + "（計算だけ " + tpu.getLastNativeInferenceDurationNanoseconds() / 1_000_000 + " ms）" + (ref == null ? shapes(sig) : "、CPU との近さ " + near));
            }
            for (int i = 0; i < checks.size() && i < wantReal.size() && !stopped; i++) {
                float[] a = wantReal.get(i), b = runReal(tpu, sigs.getJSONObject(0), checks.get(i));
                long both = 0, either = 0, na = 0, nb = 0;
                for (int j = 0; j < a.length && j < b.length; j++) {
                    boolean x = a[j] > threshold, y = b[j] > threshold;
                    if (x) na++;
                    if (y) nb++;
                    if (x && y) both++;
                    if (x || y) either++;
                }
                line(out, String.format(Locale.ROOT, "  本物のページ %s: 文字と見た画素 CPU %d、TPU %d、重なり %.1f%%、%s",
                        checks.get(i).getName().replaceAll("\\..*", ""), na, nb, either == 0 ? 100.0 : 100.0 * both / either, near(a, b)));
            }
            line(out, "  メモリ（TPU で動かした後） " + GpuEncoderBench.memory());
        } finally {
            tpu.close();
        }
        if (stopped) return;
        t0 = SystemClock.elapsedRealtime();
        CompiledModel.create(tpuFile.getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env).close();
        line(out, "  TPU で開き直す " + (SystemClock.elapsedRealtime() - t0) + " ms");
    }

    /** the release's real inputs of a model (gzip of float32, already preprocessed); empty when it has none or one is missing */
    private List<File> checkInputs(StringBuilder out, File d, @Nullable JSONObject check) throws Exception {
        List<File> files = new ArrayList<>();
        if (check == null) return files;
        JSONArray ins = check.getJSONArray("inputs");
        for (int i = 0; i < ins.length() && !stopped; i++) {
            JSONObject f = ins.getJSONObject(i);
            File to = new File(d, f.getString("name"));
            String e = fetch(base + f.getString("name"), to, f);
            if (e != null) { line(out, "  " + e); continue; }
            files.add(to);
        }
        return files;
    }

    /** one run of a one-input model on a stored input; its first output */
    private static float[] runReal(CompiledModel m, JSONObject sig, File gz) throws Exception {
        String s = sig.getString("sig");
        JSONObject x = sig.getJSONArray("inputs").getJSONObject(0);
        float[] v = new float[x.getInt("n")];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.util.zip.GZIPInputStream(new java.io.FileInputStream(gz)), 1 << 16))) {
            byte[] raw = new byte[v.length * 4];
            in.readFully(raw);
            java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(v);
        }
        String outName = sig.getJSONArray("outputs").getString(0);
        TensorBuffer in = m.createInputBuffer(x.getString("name"), s), o = m.createOutputBuffer(outName, s);
        try {
            in.writeFloat(v);
            Map<String, TensorBuffer> ins = new HashMap<>(), outs = new HashMap<>();
            ins.put(x.getString("name"), in);
            outs.put(outName, o);
            m.run(ins, outs, s);
            return o.readFloat();
        } finally {
            in.close();
            o.close();
        }
    }

    private static String shapes(JSONObject sig) throws Exception {
        StringBuilder b = new StringBuilder(" ");
        JSONArray ins = sig.getJSONArray("inputs");
        for (int i = 0; i < ins.length(); i++) b.append(ins.getJSONObject(i).getJSONArray("shape"));
        return b.toString();
    }

    /** runs the signature `runs` times with a fixed made-up input (masks: all ones); the outputs of the last run */
    private float[][] runSig(CompiledModel m, JSONObject sig, int runs, List<Long> ms) throws Exception {
        String s = sig.getString("sig");
        JSONArray ins = sig.getJSONArray("inputs"), outs = sig.getJSONArray("outputs");
        Map<String, TensorBuffer> in = new HashMap<>(), out = new HashMap<>();
        try {
            long seed = 1;
            for (int i = 0; i < ins.length(); i++) {
                JSONObject x = ins.getJSONObject(i);
                String nm = x.getString("name"), dt = x.getString("dtype");
                int n = x.getInt("n");
                TensorBuffer b = m.createInputBuffer(nm, s);
                in.put(nm, b);
                if (dt.startsWith("float")) {
                    float[] v = new float[n];
                    if (nm.contains("mask")) Arrays.fill(v, 1f);
                    else for (int j = 0; j < n; j++) { seed = seed * 6364136223846793005L + 1442695040888963407L; v[j] = ((seed >>> 40) / (float) (1 << 24) - 0.5f) * 2f; }
                    b.writeFloat(v);
                } else if (dt.equals("int64")) {
                    long[] v = new long[n];
                    Arrays.fill(v, 1);
                    b.writeLong(v);
                } else if (dt.equals("bool")) {
                    boolean[] v = new boolean[n];
                    Arrays.fill(v, true);
                    b.writeBoolean(v);
                } else {
                    int[] v = new int[n];
                    Arrays.fill(v, 1);
                    b.writeInt(v);
                }
            }
            for (int i = 0; i < outs.length(); i++) out.put(outs.getString(i), m.createOutputBuffer(outs.getString(i), s));
            float[][] last = new float[outs.length()][];
            for (int r = 0; r < runs && !stopped; r++) {
                long a = System.nanoTime();
                m.run(in, out, s);
                for (int i = 0; i < outs.length(); i++) last[i] = out.get(outs.getString(i)).readFloat();   // reading back counts, as the app would
                ms.add((System.nanoTime() - a) / 1_000_000);
            }
            return last;
        } finally {
            for (TensorBuffer b : in.values()) b.close();
            for (TensorBuffer b : out.values()) b.close();
        }
    }

    /** cosine and the largest difference relative to the largest reference value */
    private static String near(@Nullable float[] a, @Nullable float[] b) {
        if (a == null || b == null || a.length != b.length) return "形が違う";
        double ab = 0, aa = 0, bb = 0, worst = 0, top = 0;
        for (int i = 0; i < a.length; i++) {
            if (!Float.isFinite(b[i])) return "値が壊れた（NaN/Inf）";
            ab += a[i] * (double) b[i]; aa += a[i] * (double) a[i]; bb += b[i] * (double) b[i];
            worst = Math.max(worst, Math.abs(a[i] - b[i]));
            top = Math.max(top, Math.abs(a[i]));
        }
        return String.format(Locale.ROOT, "cos %.5f 最大差 %.1f%%", ab / (Math.sqrt(aa * bb) + 1e-12), 100 * worst / (top + 1e-12));
    }

    /** null when the file is there and matches the manifest */
    @Nullable
    private String fetch(String url, File to, JSONObject f) throws Exception {
        long size = f.getLong("size");
        // a later release can keep a file's name and size with other contents (CAM++ 148 -> 150 frames): the hash decides
        if (to.length() == size && ModelSources.sha256(to).equals(f.getString("sha256"))) return null;
        if (to.exists() && !to.delete()) Log.w(TAG, "not deleted: " + to);
        if (to.getParentFile() != null && to.getParentFile().getUsableSpace() < size + 500L * 1024 * 1024) return "空き容量が足りません（" + (size >> 20) + " MB ＋ 500 MB 要ります）";
        ParallelDownload d = new ParallelDownload(url, to, (got, total) ->
                say(to.getName() + " をダウンロードしています " + got * 100 / Math.max(1, total) + "%（" + (total >> 20) + " MB）"));
        download = d;
        if (stopped) d.stop(false);
        ParallelDownload.Result r = d.run();
        download = null;
        if (stopped) return "止めました";
        if (r != ParallelDownload.Result.DONE) return "ダウンロードできませんでした（" + (d.failure() != null ? d.failure().getMessage() : r) + "）";
        say(to.getName() + " を確かめています");
        String hex = ModelSources.sha256(to);
        if (to.length() != size || !hex.equals(f.getString("sha256"))) {
            long got = to.length();
            if (!to.delete()) Log.w(TAG, "not deleted: " + to);
            return to.getName() + " が違います（" + got + " バイト、SHA-256 " + hex + "）";
        }
        return null;
    }

    private static byte[] get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20_000);
        c.setReadTimeout(60_000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static long median(List<Long> x) {
        if (x.isEmpty()) return -1;
        List<Long> s = new ArrayList<>(x);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    private String heat() {
        PowerManager pm = (PowerManager) global.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return "?";
        float h = pm.getThermalHeadroom(10);
        return "状態 " + pm.getCurrentThermalStatus() + "、余裕 " + (Float.isNaN(h) ? "?" : String.format(Locale.ROOT, "%.2f", h));
    }
}
