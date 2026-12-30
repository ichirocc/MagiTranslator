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
import java.io.Closeable;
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
import nie.translator.rtranslator.voice_translation.neural_networks.voice.ParakeetTpu;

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
    /** the Japanese speech encoder (the installed model's weights, 8-bit), one 10-second signature; measured on the TPU only (0.6 GB) */
    static final String ENCODER = "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-hearing-4/";
    /** encoders with random weights, measured before the real ones (Japanese up to magi.613, 1.1 GB; Nepali up to 12-29, 230 MB): deleted when met */
    private static final String[] ENCODERS_BEFORE = {"encoder_speedtest_enc10_random_Google_Tensor_G5.tflite", "encoder_ne_enc10_random_Google_Tensor_G5.tflite"};
    /** six made-up pages read by PP-OCRv5 on the TPU and on the CPU, and by ML Kit (what the app reads photos with) */
    static final String OCR = "https://github.com/ichirocc/ColabMagi/releases/download/tpu-g5-ocr-2/";
    static final int CPU_RUNS = 5, TPU_RUNS = 10;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile ParallelDownload download;
    private AlertDialog progress;

    private final String base;
    /** the model being measured has stored inputs with the output a CPU gave for them (manifest "expect"), or null */
    @Nullable
    private JSONArray expect;
    /** of the model being measured, for TpuVerdict */
    private int same, clips;
    private long runMs, openMs, reopenMs;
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
                        + "ファイルは「消す」まで残ります（聞き取りに使うファイルは消しません）。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuSmallBench(fragment, BASE, R.string.preference_title_tpu_small_bench).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteSmall(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    /** the one row of the TPU measurements: which of them */
    static void choose(Fragment fragment) {
        Context c = fragment.requireContext();
        String[] names = {c.getString(R.string.preference_title_tpu_encoder_bench), c.getString(R.string.preference_title_tpu_plamo_bench),
                c.getString(R.string.preference_title_tpu_small_bench), c.getString(R.string.preference_title_tpu_ocr_bench)};
        new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_bench)
                .setItems(names, (d, w) -> {
                    if (w == 0) showEncoder(fragment);
                    else if (w == 1) TpuPlamoBench.show(fragment);
                    else if (w == 2) show(fragment);
                    else showOcr(fragment);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    static void showEncoder(Fragment fragment) {
        Context c = fragment.requireContext();
        if (ParakeetTpu.isOpen()) {   // the same model twice: the memory lines would count both, and 2 GB more is held
            new AlertDialog.Builder(c)
                    .setTitle(R.string.preference_title_tpu_encoder_bench)
                    .setMessage(R.string.tpu_encoder_bench_in_use)
                    .setPositiveButton(android.R.string.ok, (d, w) -> new Thread(() -> {   // a run in progress is waited for
                        ParakeetTpu.closeAll();
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { if (fragment.isResumed()) showEncoder(fragment); });
                    }, "parakeetTpuClose").start())
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_encoder_bench)
                .setMessage("日本語の聞き取りの encoder（アプリと同じ重み、10 秒ぶんの音）を TPU で動かし、開く時間・1 回の時間・メモリを測ります。"
                        + "公開の声 8 本で、TPU の出力から書いた文字が CPU のときと同じかも確かめます（1〜2 分）。"
                        + "続けて、ネパール語（アプリと同じ重み、公開の声 8 本で出力の近さを確かめます）と、ベトナム語（形だけ、重みは乱数）の速さとメモリも測ります。"
                        + "測るためのファイル（日本語 約 610 MB、ネパール語 約 240 MB、ベトナム語 約 140 MB）のうち、まだ無いものをダウンロードします。Wi-Fi で、画面を開いたままにしてください。ファイルは「消す」まで残ります。消すと、聞き取りは CPU に戻ります（もう一度測ると戻せます）。"
                        + "前の日本語のファイル（1.2 GB）は、新しいファイルが合格したら消します。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuSmallBench(fragment, ENCODER, R.string.preference_title_tpu_encoder_bench).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteAll(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    static void showOcr(Fragment fragment) {
        Context c = fragment.requireContext();
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_ocr_bench)
                .setMessage("作り物のお知らせ 6 枚を、写真を読むモデル（PP-OCRv5）の TPU 版と CPU 版、今の読み取り（ML Kit）の 3 通りで読み、"
                        + "読めた文字と時間を並べます（1〜2 分）。初回は測るためのファイル（合わせて約 40 MB）をダウンロードします。画面を開いたままにしてください。"
                        + "ファイルは「消す」まで残ります（聞き取りに使うファイルは消しません）。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuSmallBench(fragment, OCR, R.string.preference_title_tpu_ocr_bench).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteSmall(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    /** the files of the two smaller measurements; what hearing uses stays */
    private static void deleteSmall(File dir) {
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) if (!ParakeetTpu.usedByHearing(k.getName())) deleteAll(k);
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
        for (String name : ENCODERS_BEFORE) {
            File before = new File(d, name);
            if (before.exists() && !before.delete()) Log.w(TAG, "not deleted: " + before);
        }
        JSONArray models;
        JSONObject manifest;
        try {
            manifest = new JSONObject(new String(get(base + "manifest.json"), StandardCharsets.UTF_8));
            models = manifest.optJSONArray("models");
        } catch (Exception e) {
            return "一覧を取れませんでした: " + e.getMessage();
        }
        StringBuilder out = new StringBuilder();
        File kept = new File(d, title == R.string.preference_title_tpu_encoder_bench ? "unfinished_hearing.txt" : title == R.string.preference_title_tpu_ocr_bench ? "unfinished_ocr.txt" : "unfinished_small.txt");
        if (kept.isFile()) out.append("【前回は途中で終わりました。そこまでの結果】\n").append(new String(java.nio.file.Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8)).append("【ここから今回】\n");
        int now = out.length();
        out.append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append("  ").append(CrashLog.version(global))
                .append('\n').append(android.os.Build.MODEL).append("  ").append(android.os.Build.SOC_MODEL).append('\n')
                .append("ファイル ").append(base.replaceAll(".*/download/|/$", "")).append('\n');
        out.append("熱（始め） ").append(heat()).append('\n');
        Map<Environment.Option, String> opt = new HashMap<>();
        opt.put(Environment.Option.DispatchLibraryDir, global.getApplicationInfo().nativeLibraryDir);
        Environment env = Environment.create(opt);
        try {
            line(out, "使える計算機 " + env.getAvailableAccelerators());
            if (models == null) {
                String e = pages(out, env, manifest, d);
                if (e != null) line(out, e);
            }
            for (int i = 0; models != null && i < models.length() && !stopped; i++) {
                JSONObject m = models.getJSONObject(i);
                String name = m.getString("name");
                line(out, "");
                line(out, name);
                JSONObject tf = m.getJSONObject("tpu"), cf = m.optJSONObject("cpu");   // no "cpu": measured on the TPU only
                File tpu = new File(d, tf.getString("name")), cpu = cf == null ? null : new File(d, cf.getString("name"));
                String e = fetch(m.optString("tpu_url", base + tf.getString("name")), tpu, tf);   // a big file can stay in the release it was first put in
                if (e == null && cf != null) e = fetch(m.optString("cpu_url", base + cf.getString("name")), cpu, cf);
                if (stopped) return null;
                if (e != null) { line(out, "  " + e); continue; }
                try {
                    expect = m.optJSONArray("expect");
                    same = clips = 0;
                    runMs = openMs = reopenMs = -1;
                    one(out, env, m.getJSONArray("signatures"), tpu, cpu, name, checkInputs(out, d, m.optJSONObject("check")),
                            m.optJSONObject("check") == null ? 0.3f : (float) m.getJSONObject("check").optDouble("threshold", 0.3));
                } catch (Throwable t) {   // one model failing must not hide the others
                    Log.w(TAG, name, t);
                    line(out, "  失敗: " + t);
                }
                line(out, "  熱 " + heat());
                keep(kept, out.substring(now));   // the next model may end the app, or the screen may be left
            }
        } finally {
            env.close();
        }
        if (stopped) return null;
        String result = out.toString();
        CrashLog.keepSpeedResult(global, result);
        if (kept.exists() && !kept.delete()) Log.w(TAG, "not deleted: " + kept);
        return result;
    }

    private static void keep(File f, String text) {
        try {
            java.nio.file.Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "unfinished result not kept", e);
        }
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
        List<float[]> outs = new ArrayList<>();
        List<JSONObject> read = new ArrayList<>();
        say(name + " を TPU で測っています");
        long[] before = GpuEncoderBench.memoryMb(), after;
        line(out, "  メモリ（TPU で開く前） " + GpuEncoderBench.memory(before));
        t0 = SystemClock.elapsedRealtime();
        CompiledModel tpu = CompiledModel.create(tpuFile.getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
        try {
            long open = SystemClock.elapsedRealtime() - t0;
            openMs = open;
            line(out, "  メモリ（TPU で開いた後） " + GpuEncoderBench.memory());
            boolean full = tpu.isNonCpuFullyAccelerated();
            for (int s = 0; s < sigs.length() && !stopped; s++) {
                JSONObject sig = sigs.getJSONObject(s);
                List<Long> ms = new ArrayList<>();
                float[][] got = runSig(tpu, sig, TPU_RUNS, ms);
                float[][] ref = want.get(sig.getString("sig"));
                StringBuilder near = new StringBuilder();
                for (int o = 0; ref != null && o < got.length; o++) near.append(o == 0 ? "" : "、").append(near(ref[o], got[o]));
                if (stopped) break;   // stopped inside the runs: too few of them to report
                runMs = median(ms.subList(1, ms.size()));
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
            expected(out, tpu, sigs.getJSONObject(0), outs, read);
            after = GpuEncoderBench.memoryMb();
            line(out, "  メモリ（TPU で動かした後） " + GpuEncoderBench.memory(after));
        } finally {
            tpu.close();
        }
        if (stopped) return;
        t0 = SystemClock.elapsedRealtime();
        CompiledModel.create(tpuFile.getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env).close();
        reopenMs = SystemClock.elapsedRealtime() - t0;
        line(out, "  TPU で開き直す " + reopenMs + " ms");
        texts(out, outs, read);   // after the TPU model is closed: the decoder loads the Japanese model a second time
        if (!stopped && tpuFile.getName().equals(ParakeetTpu.FILE)) {
            String verdict = TpuVerdict.hearing(same, clips, runMs, openMs, reopenMs, TpuVerdict.held(before, after), TpuVerdict.peak(before, after));
            line(out, "  " + verdict);
            if (TpuVerdict.passed(verdict)) ParakeetTpu.passed(tpuFile.getParentFile());
        }
    }

    /** a one-input, one-output model with its buffers kept between runs */
    private static final class Net implements TpuOcrRead.Net, Closeable {
        private final CompiledModel m;
        private final String sig, inName, outName;
        private final TensorBuffer in, out;

        Net(File f, Accelerator on, Environment env, JSONObject spec) throws Exception {
            sig = spec.getString("sig");
            inName = spec.getString("input");
            outName = spec.getString("output");
            m = CompiledModel.create(f.getAbsolutePath(), new CompiledModel.Options(on), env);
            TensorBuffer i = null;
            try {
                i = m.createInputBuffer(inName, sig);
                out = m.createOutputBuffer(outName, sig);
            } catch (Throwable t) {   // a wrong name in the manifest: the model would stay open
                if (i != null) i.close();
                m.close();
                throw t;
            }
            in = i;
        }

        @Override
        public float[] run(float[] x) throws Exception {
            in.writeFloat(x);
            Map<String, TensorBuffer> i = new HashMap<>(), o = new HashMap<>();
            i.put(inName, in);
            o.put(outName, out);
            m.run(i, o, sig);
            return out.readFloat();
        }

        @Override
        public void close() {
            in.close();
            out.close();
            m.close();
        }
    }

    /** every page of the release read three ways; null, or what stopped it */
    @Nullable
    private String pages(StringBuilder out, Environment env, JSONObject man, File d) throws Exception {
        JSONObject det = man.getJSONObject("det"), rec = man.getJSONObject("rec");
        File[] files = new File[4];
        int n = 0;
        for (JSONObject model : new JSONObject[]{det, rec}) for (String side : new String[]{"cpu", "tpu"}) {
            JSONObject f = model.getJSONObject(side);
            files[n] = new File(d, f.getString("name"));
            String e = fetch(f.getString("url"), files[n++], f);
            if (stopped) return null;
            if (e != null) return e;
        }
        File signsFile = new File(d, man.getJSONObject("signs").getString("name"));
        String e = fetch(base + signsFile.getName(), signsFile, man.getJSONObject("signs"));
        if (e != null) return e;
        JSONArray sj = new JSONArray(new String(java.nio.file.Files.readAllBytes(signsFile.toPath()), StandardCharsets.UTF_8));
        String[] signs = new String[sj.length()];
        for (int i = 0; i < signs.length; i++) signs[i] = sj.isNull(i) ? null : sj.getString(i);
        List<Closeable> open = new ArrayList<>();
        com.google.mlkit.vision.text.TextRecognizer kit = com.google.mlkit.vision.text.TextRecognition.getClient(
                new com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions.Builder().build());
        try {
            Net cpuDet = new Net(files[0], Accelerator.CPU, env, det), tpuDet, cpuRec, tpuRec;
            open.add(cpuDet);
            open.add(tpuDet = new Net(files[1], Accelerator.NPU, env, det));
            open.add(cpuRec = new Net(files[2], Accelerator.CPU, env, rec));
            open.add(tpuRec = new Net(files[3], Accelerator.NPU, env, rec));
            JSONArray pages = man.getJSONArray("pages");
            double[] sum = new double[5];
            int read = 0;
            for (int i = 0; i < pages.length() && !stopped; i++) {
                JSONObject pf = pages.getJSONObject(i);
                File png = new File(d, pf.getString("name"));
                e = fetch(base + png.getName(), png, pf);
                if (e != null) { line(out, e); continue; }
                say(png.getName() + " を読んでいます");
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(png.getAbsolutePath());
                if (bmp == null || bmp.getWidth() > TpuOcrRead.SIDE || bmp.getHeight() > TpuOcrRead.SIDE) { line(out, png.getName() + ": 読めない画像"); continue; }
                int w = bmp.getWidth(), h = bmp.getHeight();
                int[] argb = new int[w * h];
                bmp.getPixels(argb, 0, w, 0, 0, w, h);
                long[] ct = new long[3], tt = new long[3];
                List<String> c = TpuOcrRead.read(argb, w, h, cpuDet, cpuRec, signs, ct), t = TpuOcrRead.read(argb, w, h, tpuDet, tpuRec, signs, tt);
                long a = SystemClock.elapsedRealtime();
                List<com.google.mlkit.vision.text.Text.Line> kl = new ArrayList<>();
                for (com.google.mlkit.vision.text.Text.TextBlock b : com.google.android.gms.tasks.Tasks.await(
                        kit.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bmp, 0))).getTextBlocks()) kl.addAll(b.getLines());
                long kitMs = SystemClock.elapsedRealtime() - a;
                kl.sort((x, y) -> Integer.compare(x.getBoundingBox() == null ? 0 : x.getBoundingBox().top, y.getBoundingBox() == null ? 0 : y.getBoundingBox().top));
                List<String> k = new ArrayList<>();
                for (com.google.mlkit.vision.text.Text.Line l : kl) k.add(l.getText());
                bmp.recycle();
                String cs = plain(c), ts = plain(t), ks = plain(k), want = pf.has("text") ? plain(java.util.Collections.singletonList(pf.getString("text"))) : null;
                line(out, "");
                line(out, png.getName().replaceAll("\\..*", "") + ": 行 CPU " + c.size() + "、TPU " + t.size() + "、ML Kit " + k.size());
                line(out, "  時間 CPU " + (ct[0] + ct[1]) + " ms（場所 " + ct[0] + " ＋ 読む " + ct[1] + "、" + ct[2] + " 回）、TPU " + (tt[0] + tt[1]) + " ms（場所 " + tt[0]
                        + " ＋ 読む " + tt[1] + "、" + tt[2] + " 回）、ML Kit " + kitMs + " ms");
                line(out, String.format(Locale.ROOT, "  読めた文字の一致: TPU と CPU %.1f%%、TPU と ML Kit %.1f%%", 100 * TpuOcrRead.alike(ts, cs), 100 * TpuOcrRead.alike(ts, ks)));
                if (want != null) line(out, String.format(Locale.ROOT, "  正解との一致: TPU %.1f%%、CPU %.1f%%、ML Kit %.1f%%",
                        100 * TpuOcrRead.alike(ts, want), 100 * TpuOcrRead.alike(cs, want), 100 * TpuOcrRead.alike(ks, want)));
                for (int j = 0, shown = 0; j < t.size() && j < k.size() && shown < 3 && t.size() == k.size(); j++) {
                    if (t.get(j).replaceAll("\\s", "").equals(k.get(j).replaceAll("\\s", ""))) continue;
                    line(out, "   TPU    " + t.get(j));
                    line(out, "   ML Kit " + k.get(j));
                    shown++;
                }
                sum[0] += ct[0] + ct[1]; sum[1] += tt[0] + tt[1]; sum[2] += kitMs; sum[3] += TpuOcrRead.alike(ts, cs); sum[4] += TpuOcrRead.alike(ts, ks);
                read++;
            }
            if (read > 0) {
                line(out, "");
                line(out, String.format(Locale.ROOT, "まとめ（%d 枚の平均）: CPU %.0f ms、TPU %.0f ms、ML Kit %.0f ms、文字の一致 TPU と CPU %.1f%%、TPU と ML Kit %.1f%%",
                        read, sum[0] / read, sum[1] / read, sum[2] / read, 100 * sum[3] / read, 100 * sum[4] / read));
            }
            line(out, "熱（終わり） " + heat());
        } finally {
            for (Closeable x : open) x.close();
            kit.close();
        }
        return null;
    }

    private static String plain(List<String> lines) {
        // full-width and half-width digits and signs count as the same letter
        return java.text.Normalizer.normalize(String.join("", lines), java.text.Normalizer.Form.NFKC).replaceAll("\\s", "");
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

    /**
     * Stored real inputs through the TPU model against the output the same weights gave on a CPU (the part that holds
     * speech). The outputs of the clips that come with their text are kept in {@code outs} / {@code read} for texts().
     */
    private void expected(StringBuilder out, CompiledModel tpu, JSONObject sig, List<float[]> outs, List<JSONObject> read) throws Exception {
        JSONArray clips = expect;
        if (clips == null) return;
        File d = dir(global);
        String s = sig.getString("sig"), outName = sig.getJSONArray("outputs").getString(0);
        double worst = 1;
        int done = 0;
        for (int i = 0; i < clips.length() && !stopped; i++) {
            JSONObject clip = clips.getJSONObject(i), ins = clip.getJSONObject("inputs"), of = clip.getJSONObject("output");
            File want = new File(d, of.getString("name"));
            String e = fetch(base + want.getName(), want, of);
            Map<String, TensorBuffer> in = new HashMap<>(), o = new HashMap<>();
            try {
                for (java.util.Iterator<String> k = ins.keys(); e == null && k.hasNext(); ) {
                    String name = k.next();
                    JSONObject f = ins.getJSONObject(name);
                    File file = new File(d, f.getString("name"));
                    e = fetch(base + file.getName(), file, f);
                    if (e != null) break;
                    TensorBuffer b = tpu.createInputBuffer(name, s);
                    in.put(name, b);
                    b.writeFloat(floats(file));
                }
                if (e != null) { line(out, "  " + e); continue; }
                o.put(outName, tpu.createOutputBuffer(outName, s));
                tpu.run(in, o, s);
                float[] got = o.get(outName).readFloat(), ref = floats(want);
                int n = Math.min(clip.getInt("out_n"), Math.min(got.length, ref.length));
                double ab = 0, aa = 0, bb = 0;
                for (int j = 0; j < n; j++) { ab += got[j] * (double) ref[j]; aa += got[j] * (double) got[j]; bb += ref[j] * (double) ref[j]; }
                double cos = ab / (Math.sqrt(aa * bb) + 1e-12);
                worst = Math.min(worst, cos);
                done++;
                if (clip.has("text") && clip.has("d")) { outs.add(got); read.add(clip); }
                line(out, String.format(Locale.ROOT, "  本物の声 %s: CPU の出力との cos %.4f", clip.getString("name"), cos));
            } finally {
                for (TensorBuffer b : in.values()) b.close();
                for (TensorBuffer b : o.values()) b.close();
            }
        }
        if (done > 0) line(out, String.format(Locale.ROOT, "  本物の声 %d 本: いちばん低い cos %.4f", done, worst));
    }

    /** the installed Japanese model's decoder writes the text from the TPU's outputs: the same words as from the CPU's? */
    private void texts(StringBuilder out, List<float[]> outs, List<JSONObject> read) throws Exception {
        if (outs.isEmpty() || stopped) return;
        say("TPU の出力から文字を書いています");
        int[] frames = new int[outs.size()];
        for (int i = 0; i < frames.length; i++) frames[i] = read.get(i).getInt("out_frames");
        String[] texts = nie.translator.rtranslator.voice_translation.neural_networks.voice.ParakeetTrial.textsFromEncoded(
                global, outs.toArray(new float[0][]), read.get(0).getInt("d"), frames);
        if (texts == null) { line(out, "  文字: 日本語の聞き取りモデルが入っていないので、文字までは出していません"); return; }
        if (!nie.translator.rtranslator.voice_translation.neural_networks.voice.ParakeetTrial.fitsTpu(global)) {
            line(out, "  文字: 入っている日本語の聞き取りモデルが v5 ではないので、比べられません。モデルの管理で入れ直してから測ってください");
            return;
        }
        clips = texts.length;
        for (int i = 0; i < texts.length; i++) {
            String want = read.get(i).getString("text");
            boolean eq = want.equals(texts[i]);
            same += eq ? 1 : 0;
            if (!eq) {
                line(out, "  " + read.get(i).getString("name") + " CPU: " + want);
                line(out, "  " + read.get(i).getString("name") + " TPU: " + texts[i]);
            }
        }
        line(out, "  TPU の出力から書いた文字が CPU のときと同じ: " + same + " / " + texts.length);
    }

    /** a gzip of little-endian float32 */
    private static float[] floats(File gz) throws IOException {
        try (InputStream in = new java.util.zip.GZIPInputStream(new java.io.FileInputStream(gz), 1 << 16)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            float[] v = new float[b.size() / 4];
            java.nio.ByteBuffer.wrap(b.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(v);
            return v;
        }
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
        if (!ParakeetTpu.isHearing(to.getName())) return fetchNow(url, to, f);
        say(to.getName() + " を確かめています");
        java.util.concurrent.locks.ReentrantLock lock = nie.translator.rtranslator.voice_translation.neural_networks.voice.TpuFiles.LOCK;
        for (int n = 0; !lock.tryLock(300, java.util.concurrent.TimeUnit.MILLISECONDS); n++) {   // hearing may be fetching 600 MB: "stop" works meanwhile
            if (stopped) return "止めました";
            if (n == 0) say("聞き取りに使うファイルをアプリが受け取っています。終わるのを待っています");
        }
        try {
            return fetchNow(url, to, f);
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    private String fetchNow(String url, File to, JSONObject f) throws Exception {
        long size = f.getLong("size");
        // hearing (setting parakeetTpu) opens the encoder only while this check stands
        boolean hearing = ParakeetTpu.isHearing(to.getName());
        // a later release can keep a file's name and size with other contents (CAM++ 148 -> 150 frames): the hash decides
        if (to.length() == size && ModelSources.sha256(to).equals(f.getString("sha256"))) {
            if (hearing) ParakeetTpu.checked(to, f.getString("sha256"));
            return null;
        }
        if (hearing) ParakeetTpu.unchecked(to);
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
        if (hearing) ParakeetTpu.checked(to, hex);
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
