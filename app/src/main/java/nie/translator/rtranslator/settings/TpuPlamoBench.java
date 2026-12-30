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
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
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
import nie.translator.rtranslator.jane.PlamoPrompt;
import nie.translator.rtranslator.plamo.PlamoEngine;
import nie.translator.rtranslator.plamo.PlamoModels;
import nie.translator.rtranslator.plamo.tpu.LoraInputs;
import nie.translator.rtranslator.tools.CrashLog;

/**
 * Settings, trial screen, "PLaMo on the TPU" (12-28): the translation model compiled for the Tensor G5's TPU reads
 * the prompt (prefill), the app's CPU engine (Rust, Q4) writes the translation from the keys and values it hands
 * over (import_prefix). Both are the base PLaMo 3 Translate 0.8B without the personal adapter, so the two sides hold
 * the same weights. Measured per sentence: prompt reading time TPU vs CPU, how close the TPU's keys and values are to
 * the CPU's (cosine per layer), whether the handed-over translation is the CPU's own, and the TPU writing a few
 * tokens itself. Files (about 1.5 GB, public release of the converted base model) are kept until "delete".
 * <p>The model takes the personal adapter as inputs (the LoRA matrices of every layer, all zeros = no adapter), so the
 * public file holds the base weights only. With an adapter imported in the app, the sentences are measured a second
 * time: its matrices in the TPU's inputs, the same adapter on the CPU engine.
 */
final class TpuPlamoBench implements DefaultLifecycleObserver {
    static final String TAG = "tpu_plamo";
    static final String RELEASE = nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.RELEASE;
    static final String BASE = "https://github.com/ichirocc/ColabMagi/releases/download/" + RELEASE + "/";
    /** in the folder: the release whose files were checked against its manifest (the file names do not change between releases) */
    private static final String HELD = nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.HELD;
    /** in the folder while the shared-buffer trial runs: still there at the next start = the app died in it */
    private static final String SHARE_TRIAL = "share_trial";
    static final String MODEL = "model_quantized_Google_Tensor_G5.tflite", EMBEDDER = "embedder_quantized.tflite", AUX = "auxiliary.tflite";
    static final int T = 128, CACHE = 1024, LAYERS = 16, W = 128, MAX_NEW = 96, TPU_STEPS = 24;
    /** Japanese care sentences (written for this measurement, no names); the first 8 go to Nepali, the rest to Vietnamese */
    static final String[] SENTENCES = {
            "食後に薬を飲ませてください。",
            "車いすに移るときは、必ずブレーキをかけてください。",
            "昨日の夜はよく眠れましたか。",
            "水分をこまめにとるようにしてください。",
            "熱が三十七度五分あるので、お風呂は中止にします。",
            "血圧を測るので、腕を出してください。",
            "転ばないように、手すりにつかまって歩きましょう。",
            "お昼ごはんは半分くらい食べました。",
            "トイレに行きたいときは、遠慮せずに呼んでください。",
            "今日は娘さんが面会に来る予定です。",
            "入れ歯を外して、うがいをしてください。",
            "背中が痛いときは、すぐに教えてください。",
            "夕方から少し咳が出ています。",
            "インスリンの注射は食事の前にします。",
            "明日の朝は検査があるので、何も食べないでください。",
            "ゆっくりでいいので、一緒に立ってみましょう。",
    };

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile ParallelDownload download;
    private AlertDialog progress;
    /** the model's adapter inputs, from the release's manifest (empty for a model without them) */
    private List<String> loraNames = new ArrayList<>();

    private TpuPlamoBench(Fragment fragment) {
        this.fragment = fragment;
        this.global = (Global) fragment.requireActivity().getApplication();
    }

    static File dir(Context c) { return new File(c.getNoBackupFilesDir(), "tpu_plamo"); }

    static void show(Fragment fragment) {
        Context c = fragment.requireContext();
        boolean have = RELEASE.equals(held(dir(c))), old = !have && new File(dir(c), MODEL).isFile();
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_tpu_plamo_bench)
                .setMessage((have ? "" : "測るためのファイル（約 1.5 GB、追加学習なしの PLaMo を TPU 向けにしたもの）をダウンロードしてから、")
                        + "TPU で文を読ませ、続きを今の CPU で書かせて、CPU だけのときと速さ・中身を比べます（数分）。"
                        + "追加学習のファイルが入っていれば、それを TPU に渡したときも同じように比べます。画面を開いたままにしてください。"
                        + (have ? "" : "Wi-Fi で。ファイルは「消す」まで残ります。")
                        + (old ? "前に取ったファイルは新しいものに入れ替わります。" : ""))
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new TpuPlamoBench(fragment).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
            deleteAll(dir(c));
            android.widget.Toast.makeText(c, R.string.gpu_bench_deleted, android.widget.Toast.LENGTH_SHORT).show();
        });
        b.show();
    }

    /** the release named in the folder's mark, or "" */
    private static String held(File d) {
        try {
            return new String(java.nio.file.Files.readAllBytes(new File(d, HELD).toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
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
                .setTitle(R.string.preference_title_tpu_plamo_bench)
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
                nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.openAgain();
            }
            final String text = result;
            main.post(() -> finish(text));
        }, "tpuPlamo").start();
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
                .setTitle(R.string.preference_title_tpu_plamo_bench)
                .setView(sv)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.log_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MagiTranslator TPU", text));
                })
                .setNegativeButton(R.string.tpu_bench_share, (d, w) -> shareOut(c.getApplicationContext(), fragment))
                .show();
    }

    /** The files a PC compares with its own run are only reachable over USB: zip them and hand the zip to the share sheet. */
    private static void shareOut(Context app, Fragment fragment) {
        File outDir = new File(app.getExternalFilesDir(null), "tpu_plamo_out");
        File zip = new File(new File(app.getCacheDir(), "share"), "tpu_plamo_out.zip");
        Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean ok = false;
            try {
                File[] kids = outDir.listFiles();
                File parent = zip.getParentFile();
                if (kids != null && kids.length > 0 && parent != null && (parent.isDirectory() || parent.mkdirs())) {
                    Arrays.sort(kids);
                    byte[] buf = new byte[1 << 16];
                    try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new FileOutputStream(zip))) {
                        z.setLevel(1);
                        for (File k : kids) {
                            if (!k.isFile()) continue;
                            z.putNextEntry(new java.util.zip.ZipEntry(k.getName()));
                            try (InputStream in = new java.io.FileInputStream(k)) {
                                for (int n; (n = in.read(buf)) > 0; ) z.write(buf, 0, n);
                            }
                            z.closeEntry();
                        }
                    }
                    ok = true;
                }
            } catch (IOException e) {
                Log.w(TAG, "share zip", e);
            }
            boolean made = ok;
            h.post(() -> {
                if (!fragment.isAdded()) return;
                Context c = fragment.requireContext();
                if (!made) {
                    android.widget.Toast.makeText(c, R.string.tpu_bench_share_none, android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(c, c.getPackageName() + ".photos", zip);
                android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("application/zip")
                        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("tpu_plamo_out.zip", uri));
                fragment.startActivity(android.content.Intent.createChooser(send, null));
            });
        }, "tpu-share").start();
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
        File base = PlamoModels.file(global.getFilesDir(), PlamoModels.Variant.SMALL);
        if (!PlamoModels.isInstalled(global.getFilesDir(), PlamoModels.Variant.SMALL)) return "PLaMo 0.8B が入っていないので測れません";
        nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.closeAll("closed_by_measurement");   // setting plamoTpuRead: not the same model twice
        String err = fetchAll();
        if (err != null) return stopped ? null : err;
        if (stopped) return null;
        StringBuilder out = new StringBuilder();
        out.append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append("  ").append(CrashLog.version(global))
                .append('\n').append(android.os.Build.MODEL).append("  ").append(android.os.Build.SOC_MODEL).append('\n')
                .append("ファイル ").append(RELEASE).append("（追加学習なしの重み。追加学習は入力で渡す形）\n");
        out.append("熱（始め） ").append(heat()).append('\n');
        out.append("メモリ（TPU で開く前） ").append(GpuEncoderBench.memory()).append('\n');

        Map<Environment.Option, String> opt = new HashMap<>();
        opt.put(Environment.Option.DispatchLibraryDir, global.getApplicationInfo().nativeLibraryDir);
        Environment env = Environment.create(opt);
        line(out, "使える計算機 " + env.getAvailableAccelerators());
        say("TPU 用のモデルを開いています");
        File d = dir(global);
        long t0 = SystemClock.elapsedRealtime();
        try (Tpu tpu = new Tpu(env, d, loraNames); PlamoEngine cpu = PlamoEngine.open(base, 0, CACHE)) {
            line(out, "開く " + (SystemClock.elapsedRealtime() - t0) + " ms、TPU で全部: " + tpu.main.isNonCpuFullyAccelerated());
            line(out, "メモリ（TPU で開いた後） " + GpuEncoderBench.memory());
            if (!loraNames.isEmpty()) {
                line(out, "追加学習の入力 " + loraNames.size() + " 個（読む用と書く用に約 " + tpu.loraMb() + " MB ずつ。まず全部 0 ＝ 追加学習なしで測る）");
                shareTrial(out, tpu, cpu, d);
            }
            File outDir = new File(global.getExternalFilesDir(null), "tpu_plamo_out");
            deleteAll(outDir);
            if (!outDir.mkdirs()) Log.w(TAG, "no out dir");
            float[][][] plain = new float[SENTENCES.length][][];
            String failed = sentences(out, tpu, cpu, outDir, "", plain, null);
            if (stopped) return null;
            if (failed != null) return failed;
            if (!loraNames.isEmpty()) {
                failed = withAdapter(out, tpu, cpu, outDir, plain);
                if (stopped) return null;
                if (failed != null) return failed;
            }
            line(out, "");
            line(out, "長い文（文をつないで読む長さを伸ばす。TPU は 128 語ずつ、CPU は書かずに読むだけ。追加学習なし）");
            longReads(out, tpu, cpu, 0);
            if (stopped) return null;
            line(out, "同じことを、CPU の 5 本がほかの計算で埋まっているとき（聞き取りと重なる場面の代わり）");
            longReads(out, tpu, cpu, 5);
        } finally {
            env.close();
        }
        out.append("熱（終わり） ").append(heat()).append('\n');
        out.append("メモリ（終わり） ").append(GpuEncoderBench.memory()).append('\n');
        out.append("照らし合わせ用のファイル: Android/data/").append(global.getPackageName())
                .append("/files/tpu_plamo_out/（ref.jsonl, first_logits.npy, kv_NN.npz。追加学習を渡した分は名前の頭に lora_）\n");
        String result = out.toString();
        CrashLog.keepSpeedResult(global, result);
        return result;
    }

    /**
     * Once, before the sentences: can prefill and decode read one set of adapter buffers? The NPU library may fail in
     * ways of its own, so a mark stays in the folder while it runs and it is not tried again after the app died in it.
     */
    private void shareTrial(StringBuilder out, Tpu tpu, PlamoEngine cpu, File d) throws Exception {
        String what = "追加学習の入力を、読む用と書く用で 1 組にまとめる: ";
        File mark = new File(d, SHARE_TRIAL);
        if (mark.exists()) {
            line(out, what + "前に試したときにアプリが止まったので、試していません");
            return;
        }
        int[] ids = cpu.tokenize(PlamoPrompt.build("ja", "ne", SENTENCES[0], null, null, false));
        if (ids == null) return;
        if (!mark.createNewFile()) Log.w(TAG, "no mark: " + mark);
        String outcome;
        try {
            outcome = tpu.shareTrial(Arrays.copyOf(ids, ids.length - 1));
        } finally {
            if (!mark.delete()) Log.w(TAG, "not deleted: " + mark);
        }
        line(out, what + outcome);
    }

    /**
     * The sentences once more with the adapter imported in the app: its matrices in the TPU's inputs, the same file on
     * the CPU engine. Both are back to no adapter afterwards. Without an adapter (or one that does not fit) a line says so.
     */
    @Nullable
    private String withAdapter(StringBuilder out, Tpu tpu, PlamoEngine cpu, File outDir, float[][][] plain) throws Exception {
        String skipped = "ので、追加学習を渡す比較はしていません";
        line(out, "");
        File adapter = PlamoModels.adapter(global.getFilesDir());
        if (adapter == null) {
            line(out, "追加学習のファイルがアプリに入っていない" + skipped);
            return null;
        }
        Map<String, float[]> values;
        try {
            values = LoraInputs.read(adapter, name -> tpu.loraSize.getOrDefault(name, 0));
        } catch (IOException e) {
            line(out, "追加学習のファイルを読めない" + skipped + "（" + e.getMessage() + "）");
            return null;
        }
        int count = values.size();
        long a = System.nanoTime();
        String unfit = tpu.setLora(values);
        long wrote = (System.nanoTime() - a) / 1_000_000;
        values = null;   // about 59 MB, now in the buffers
        if (unfit != null) {
            line(out, "追加学習がこの TPU 用のモデルに合わない" + skipped + "（" + unfit + "）");
            return null;
        }
        try {
            if (!cpu.setAdapter(adapter, 1.0f)) {
                line(out, "CPU のエンジンが追加学習を受け付けない" + skipped);
                return null;
            }
            line(out, "追加学習を渡したとき（行列 " + count + " 個、ファイル " + (adapter.length() >> 10) + " KB、"
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(adapter.lastModified()))
                    + "。TPU の入力に書く " + wrote + " ms、CPU にも同じ追加学習を付けて比べる）");
            return sentences(out, tpu, cpu, outDir, "lora_", null, plain);
        } finally {
            cpu.setAdapter(null, 0f);
            tpu.setLora(null);
        }
    }

    /**
     * Every sentence once: the TPU reads, the CPU writes from what it read, against the CPU alone. The files of the
     * round get {@code tag} in front of their names. {@code keep}, when given, receives the TPU's keys and values per
     * sentence; {@code plain}, when given, holds those of the round without the adapter, to show how far the TPU is
     * from the CPU when the adapter is not handed to it. A text ends the measurement with it.
     */
    @Nullable
    private String sentences(StringBuilder out, Tpu tpu, PlamoEngine cpu, File outDir, String tag, @Nullable float[][][] keep, @Nullable float[][][] plain) throws Exception {
        StringBuilder refl = new StringBuilder();
        List<float[]> firsts = new ArrayList<>();
        int same = 0, sameTpu = 0, n0 = 0;
        List<Long> handOver = new ArrayList<>(), tpuRead = new ArrayList<>(), cpuRead = new ArrayList<>(), tpuStep = new ArrayList<>(), tpuNpu = new ArrayList<>(), tpuStepNpu = new ArrayList<>();
        List<Integer> lens = new ArrayList<>();
        double worstK = 1, worstV = 1, plainK = 1, plainV = 1;
        for (int s = 0; s < SENTENCES.length && !stopped; s++) {
            String tgt = s < 8 ? "ne" : "vi";
            int slot = s < 8 ? 0 : 2;   // PlamoTranslator: slot 0 = ja->ne (Nepali outputs only), 2 = any
            say((plain != null ? "追加学習を渡して 文 " : "文 ") + (s + 1) + " / " + SENTENCES.length);
            String prompt = PlamoPrompt.build("ja", tgt, SENTENCES[s], null, null, false);
            int[] ids = cpu.tokenize(prompt);
            if (ids == null) return "この版の CPU エンジンでは測れません（Rust の版が要ります）";
            int n = ids.length - 1;
            int[] body = Arrays.copyOf(ids, n);
            long a = System.nanoTime();
            float[][] kv = tpu.prefill(body);
            tpuRead.add((System.nanoTime() - a) / 1_000_000);
            tpuNpu.add(tpu.npuNs / 1_000_000);
            lens.add(n);
            if (keep != null) keep[s] = kv;

            String want = cpu.complete(slot, prompt, MAX_NEW, PlamoPrompt.STOPS);
            long[] st = cpu.lastStats();
            cpuRead.add(st[3] / 1000);
            float[][] ckv = cpu.exportPrefix(slot, n);
            if (ckv == null || ckv.length != 2 * LAYERS) { line(out, "文 " + (s + 1) + ": CPU のキャッシュを取り出せません"); continue; }
            double k = 1, v = 1, pk = 1, pv = 1;
            float[][] bare = plain == null ? null : plain[s];
            for (int l = 0; l < LAYERS; l++) {
                k = Math.min(k, cos(kv[l], ckv[l]));
                v = Math.min(v, cos(kv[LAYERS + l], ckv[LAYERS + l]));
                if (bare != null) {
                    pk = Math.min(pk, cos(bare[l], ckv[l]));
                    pv = Math.min(pv, cos(bare[LAYERS + l], ckv[LAYERS + l]));
                }
            }
            worstK = Math.min(worstK, k);
            worstV = Math.min(worstV, v);
            plainK = Math.min(plainK, pk);
            plainV = Math.min(plainV, pv);

            long ia = System.nanoTime();
            boolean imported = cpu.importPrefix(slot, body, kv);
            handOver.add((System.nanoTime() - ia) / 1_000_000);
            if (!imported) { line(out, "文 " + (s + 1) + ": 受け渡しを断られました"); continue; }
            String got = cpu.complete(slot, prompt, MAX_NEW, PlamoPrompt.STOPS);
            long[] st2 = cpu.lastStats();
            boolean eq = got.equals(want);
            same += eq ? 1 : 0;
            n0 += st2[1] >= n ? 1 : 0;

            // the TPU writes too (a few tokens), to see its own speed per token and whether it starts like the CPU
            List<Long> steps = new ArrayList<>();
            long npuBefore = tpu.npuNs;
            int[] tg = tpu.greedy(ids[n], n, TPU_STEPS, steps);
            tpuStepNpu.add((tpu.npuNs - npuBefore) / TPU_STEPS / 1_000_000);
            String tpuText = cpu.detokenize(tg);
            int cut = tpuText.indexOf("<|plamo:");
            if (cut >= 0) tpuText = tpuText.substring(0, cut);
            boolean starts = !tpuText.isEmpty() && (want.startsWith(tpuText.trim()) || tpuText.trim().startsWith(want.trim()));
            sameTpu += starts ? 1 : 0;
            firsts.add(tpu.firstLogits);
            writeKv(new File(outDir, String.format(Locale.ROOT, "%skv_%02d.npz", tag, s)), kv, n);
            refl.append(refLine(s, tgt, ids, n, tpu.firstLogits, tg, want, got));
            if (steps.size() > 1) tpuStep.add(median(steps.subList(1, steps.size())));
            line(out, String.format(Locale.ROOT, "%2d %s %d 語: TPU 読み %d ms（計算 %d）、受け渡し %d ms、CPU 読み %d ms（使い回し %d 語）、K %.4f V %.4f、受け渡し %s、TPU が書いた頭 %s",
                    s + 1, tgt, n, tpuRead.get(tpuRead.size() - 1), tpuNpu.get(tpuNpu.size() - 1), handOver.get(handOver.size() - 1), st[3] / 1000, st[1], k, v,
                    eq ? "同じ" : "違う", starts ? "同じ" : "違う")
                    + (bare == null ? "" : String.format(Locale.ROOT, "（渡さない TPU だと K %.4f V %.4f）", pk, pv)));
            if (!eq) {   // the sentences are this file's own, so both translations can be shown
                line(out, "   原文: " + SENTENCES[s]);
                line(out, "   CPU だけ: " + want.trim());
                line(out, "   TPU で読む: " + got.trim());
            }
        }
        if (stopped) return null;
        try (OutputStream os = new FileOutputStream(new File(outDir, tag + "ref.jsonl"))) { os.write(refl.toString().getBytes(StandardCharsets.UTF_8)); }
        try (OutputStream os = new FileOutputStream(new File(outDir, tag + "first_logits.npy"))) { npy(os, firsts, firsts.isEmpty() ? 0 : firsts.get(0).length); }
        int m = tpuRead.size();
        line(out, "");
        line(out, (plain != null ? "追加学習を渡したときのまとめ（" : "まとめ（") + m + " 文、読む長さ中央値 " + medianI(lens) + " 語）");
        line(out, "読む時間 中央値: TPU " + median(tpuRead) + " ms（うち TPU の計算 " + median(tpuNpu) + "）、受け渡し " + median(handOver) + " ms、CPU " + median(cpuRead) + " ms");
        line(out, String.format(Locale.ROOT, "キャッシュの近さ（最悪の層）: K %.4f、V %.4f", worstK, worstV)
                + (plain != null ? String.format(Locale.ROOT, "（追加学習を渡さない TPU だと K %.4f、V %.4f。渡したほうが 1 に近ければ、TPU は追加学習を計算に入れている）", plainK, plainV)
                : "（PC の目安 K 0.997〜0.999、V 0.992〜）"));
        line(out, "TPU で読み CPU で書いた訳が CPU だけの訳と同じ: " + same + " / " + m + "（受け渡しが全部使われた " + n0 + "）");
        line(out, "TPU が自分で書いた頭が CPU と同じ: " + sameTpu + " / " + m + "、1 語ごと " + (tpuStep.isEmpty() ? "?" : median(tpuStep) + " ms") + "（キャッシュの写しを含む。うち TPU の計算 " + (tpuStepNpu.isEmpty() ? "?" : median(tpuStepNpu) + " ms") + "）");
        return null;
    }

    /**
     * Prompts of growing length (1, 3, 6, 12 of the sentences joined into one input): the TPU's reading time against
     * the CPU's, with `busy` threads spinning beside both, as when hearing holds the cores.
     */
    private void longReads(StringBuilder out, Tpu tpu, PlamoEngine cpu, int busy) throws Exception {
        AtomicBoolean spin = new AtomicBoolean(true);
        List<Thread> load = new ArrayList<>();
        for (int i = 0; i < busy; i++) {
            Thread t = new Thread(() -> { double x = 1; while (spin.get()) x = Math.sqrt(x + 1.5); }, "tpuPlamoLoad");
            t.start();
            load.add(t);
        }
        try {
            for (int count : new int[]{1, 3, 6, 12}) {
                if (stopped) return;
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < count; i++) text.append(SENTENCES[(i * 5 + count) % SENTENCES.length]);
                String prompt = PlamoPrompt.build("ja", "vi", text.toString(), null, null, false);
                int[] ids = cpu.tokenize(prompt);
                if (ids == null) return;
                int n = ids.length - 1;
                if (n > CACHE - 8) break;
                int[] body = Arrays.copyOf(ids, n);
                say("長い文 " + n + " 語" + (busy > 0 ? "（CPU が埋まっているとき）" : ""));
                List<Long> t = new ArrayList<>(), c = new ArrayList<>();
                long reused = 0;
                for (int r = 0; r < 3 && !stopped; r++) {
                    long a = System.nanoTime();
                    tpu.prefill(body);
                    t.add((System.nanoTime() - a) / 1_000_000);
                    cpu.complete(2, PlamoPrompt.build("ja", "vi", "はい。", null, null, false), 1, PlamoPrompt.STOPS);   // so the next read reuses only the shared head
                    cpu.complete(2, prompt, 1, PlamoPrompt.STOPS);
                    long[] st = cpu.lastStats();
                    c.add(st[3] / 1000);
                    reused = st[1];
                }
                line(out, String.format(Locale.ROOT, "  %d 語: TPU 読み %d ms %s、CPU 読み %d ms %s（使い回し %d 語）", n, median(t), t, median(c), c, reused));
            }
        } finally {
            spin.set(false);
            for (Thread t : load) t.join(2000);
        }
    }

    /** the three files of the release, checked against its manifest.json (name, size, sha256); null when all are there */
    @Nullable
    private String fetchAll() {
        File d = dir(global);
        if (!d.exists() && !d.mkdirs()) return "保存先を作れませんでした";
        try {
            JSONObject manifest = new JSONObject(new String(get(BASE + "manifest.json"), StandardCharsets.UTF_8));
            JSONArray files = manifest.getJSONArray("files"), lora = manifest.optJSONArray("lora_inputs");
            List<String> names = new ArrayList<>();
            for (int i = 0; lora != null && i < lora.length(); i++) names.add(lora.getJSONObject(i).getString("name"));
            loraNames = names;
            // a file of the same name and size can hold other weights (another release of the same model): the hash decides
            List<JSONObject> missing = new ArrayList<>();
            long need = 0;
            for (int i = 0; i < files.length() && !stopped; i++) {
                JSONObject f = files.getJSONObject(i);
                File to = new File(d, f.getString("name"));
                if (to.length() == f.getLong("size")) {
                    say(to.getName() + " を確かめています");
                    if (ModelSources.sha256(to).equals(f.getString("sha256"))) continue;
                }
                if (to.exists() && !to.delete()) Log.w(TAG, "not deleted: " + to);
                missing.add(f);
                need += f.getLong("size");
            }
            if (need > 0 && d.getUsableSpace() < need + 500L * 1024 * 1024) return "空き容量が足りません（" + (need >> 20) + " MB ＋ 500 MB 要ります）";
            File mark = new File(d, HELD);
            if (!missing.isEmpty()) {   // other files from here on: neither the mark of the release nor the outcome of a trial on the old ones holds
                for (File gone : new File[]{mark, new File(d, SHARE_TRIAL)}) if (gone.exists() && !gone.delete()) Log.w(TAG, "not deleted: " + gone);
            }
            for (JSONObject f : missing) {
                if (stopped) break;
                String e = download(BASE + f.getString("name"), new File(d, f.getString("name")), f.getLong("size"), f.getString("sha256"));
                if (e != null) return e;
            }
            if (stopped) return "止めました";
            try (OutputStream os = new FileOutputStream(mark)) { os.write(RELEASE.getBytes(StandardCharsets.UTF_8)); }
            return null;
        } catch (Exception e) {
            Log.w(TAG, "fetch", e);
            return "ダウンロードできませんでした: " + e.getMessage();
        }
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

    /** Several connections; stopped (also by leaving the screen) it goes on from there the next time. */
    @Nullable
    private String download(String url, File to, long size, String sha256) throws IOException {
        long began = android.os.SystemClock.elapsedRealtime();
        ParallelDownload d = new ParallelDownload(url, to, (got, total) ->
                say(to.getName() + " をダウンロードしています " + got * 100 / Math.max(1, total) + "%（" + (total >> 20) + " MB）"));
        download = d;
        if (stopped) d.stop(false);
        ParallelDownload.Result r = d.run();
        download = null;
        if (stopped) return "止めました";
        if (r != ParallelDownload.Result.DONE) return "ダウンロードできませんでした（" + (d.failure() != null ? d.failure().getMessage() : r) + "）";
        Log.i(TAG, to.getName() + ": downloaded in " + (android.os.SystemClock.elapsedRealtime() - began) + " ms");
        say(to.getName() + " を確かめています");
        String hex = ModelSources.sha256(to);
        if (to.length() != size || !hex.equals(sha256)) {
            long got = to.length();
            if (!to.delete()) Log.w(TAG, "not deleted: " + to);
            return to.getName() + " が違います（" + got + " バイト、SHA-256 " + hex + "）";
        }
        return null;
    }

    /**
     * The exported model set (litert-torch export_hf --target=npu, split cache): the compiled main model on the NPU,
     * the embedder and the auxiliary model (RoPE, masks, cache update) on the CPU, as tools/tpu/lrt_run.py runs them.
     */
    static final class Tpu implements Closeable {
        static final String PREFILL = "prefill_" + T, DECODE = "decode";
        final CompiledModel main, emb, aux;
        final float[][] k = new float[LAYERS][CACHE * W], v = new float[LAYERS][W * CACHE];
        long npuNs;
        /** the logits of greedy()'s first step (the token after the prompt) */
        float[] firstLogits;
        /** the main model's adapter inputs (none for a model without them) and their element counts */
        final List<String> loraNames;
        private final Map<String, Integer> loraSize = new HashMap<>();
        /** signature -> input name -> buffer: about 59 MB a signature, so written once and handed to every run */
        private final Map<String, Map<String, TensorBuffer>> lora = new HashMap<>();
        /** trial: prefill reads the decode signature's adapter buffers */
        private boolean shareLora;

        Tpu(Environment env, File d, List<String> loraNames) throws Exception {
            CompiledModel m = null, e = null, a;
            try {
                m = CompiledModel.create(new File(d, MODEL).getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
                e = CompiledModel.create(new File(d, EMBEDDER).getAbsolutePath(), new CompiledModel.Options(Accelerator.CPU), env);
                a = CompiledModel.create(new File(d, AUX).getAbsolutePath(), new CompiledModel.Options(Accelerator.CPU), env);
            } catch (Throwable t) {   // the ones already open (1.3 GB on the TPU) would stay open
                if (e != null) e.close();
                if (m != null) m.close();
                throw t;
            }
            main = m;
            emb = e;
            aux = a;
            this.loraNames = loraNames;
            try {
                for (String name : loraNames) {
                    int n = 1;
                    for (int dim : main.getInputTensorType(name, DECODE).getLayout().getDimensions()) n *= dim;
                    loraSize.put(name, n);
                }
                for (String sig : new String[]{PREFILL, DECODE}) {
                    Map<String, TensorBuffer> bufs = new HashMap<>();
                    lora.put(sig, bufs);
                    for (String name : loraNames) bufs.put(name, main.createInputBuffer(name, sig));
                }
                setLora(null);
            } catch (Throwable t) {
                close();
                throw t;
            }
        }

        /**
         * The adapter (LoraInputs' map) into the adapter inputs of both signatures, null = all zeros (no adapter).
         * Nothing is written and a text says why when it does not fit this model.
         */
        @Nullable
        String setLora(@Nullable Map<String, float[]> values) throws Exception {
            if (values != null) {
                for (String name : values.keySet()) if (!loraSize.containsKey(name)) return "モデルに " + name + " の入力がありません";
                for (String name : loraNames) {
                    float[] x = values.get(name);
                    if (x == null) return "追加学習のファイルに " + name + " がありません";
                    if (x.length != loraSize.get(name)) return name + " の大きさが違います（ファイル " + x.length + "、モデル " + loraSize.get(name) + "）";
                }
            }
            for (String name : loraNames) {
                float[] x = values == null ? new float[loraSize.get(name)] : values.get(name);
                for (Map<String, TensorBuffer> bufs : lora.values()) bufs.get(name).writeFloat(x);
            }
            return null;
        }

        /** megabytes of the adapter inputs of one signature */
        long loraMb() {
            long n = 0;
            for (int x : loraSize.values()) n += x;
            return n * 4 >> 20;
        }

        /**
         * Whether one set of adapter buffers can serve both signatures (half the memory): prefill reads the decode
         * signature's buffers and must give the keys and values it gives with its own. The text of the outcome.
         */
        String shareTrial(int[] body) throws Exception {
            for (String name : loraNames)
                if (!main.getInputBufferRequirements(name, DECODE).equals(main.getInputBufferRequirements(name, PREFILL)))
                    return "できない（" + name + " のバッファの決まりが読むときと書くときで違う）";
            float[][] own = prefill(body);
            shareLora = true;
            try {
                float[][] other = prefill(body);
                double worst = 0;
                for (int i = 0; i < own.length; i++) for (int j = 0; j < own[i].length; j++) worst = Math.max(worst, Math.abs(own[i][j] - (double) other[i][j]));
                return worst == 0 ? "できる（読んだ結果は同じ）" : String.format(Locale.ROOT, "結果が変わる（最大の差 %.3g）", worst);
            } catch (Exception e) {
                return "できない（" + e + "）";
            } finally {
                shareLora = false;
            }
        }

        /** reads {@code body} from position 0 in chunks of T; returns keys then values of every layer, body.length x W each */
        float[][] prefill(int[] body) throws Exception {
            for (float[] x : k) Arrays.fill(x, 0);
            for (float[] x : v) Arrays.fill(x, 0);
            npuNs = 0;
            for (int p = 0; p < body.length; p += T) step(Arrays.copyOfRange(body, p, Math.min(body.length, p + T)), p, true);
            int n = body.length;
            float[][] kv = new float[2 * LAYERS][n * W];
            for (int l = 0; l < LAYERS; l++) {
                System.arraycopy(k[l], 0, kv[l], 0, n * W);   // k cache [CACHE][W]
                for (int t = 0; t < n; t++) for (int i = 0; i < W; i++) kv[LAYERS + l][t * W + i] = v[l][i * CACHE + t];   // v cache [W][CACHE]
            }
            return kv;
        }

        /** greedy from {@code first} at position {@code p} (after prefill); per-step wall times into {@code ms} */
        int[] greedy(int first, int p, int steps, List<Long> ms) throws Exception {
            int[] outIds = new int[steps];
            int t = first, got = 0;
            for (int i = 0; i < steps; i++) {
                long a = System.nanoTime();
                float[] lg = step(new int[]{t}, p + i, false);
                if (i == 0) firstLogits = lg;
                ms.add((System.nanoTime() - a) / 1_000_000);
                int best = 0;
                for (int j = 1; j < lg.length; j++) if (lg[j] > lg[best]) best = j;
                outIds[got++] = t = best;
            }
            return Arrays.copyOf(outIds, got);
        }

        /** one prefill chunk or one decode token at position p; the logits of a decode step */
        float[] step(int[] ids, int p, boolean prefill) throws Exception {
            int len = prefill ? T : 1, n = ids.length;
            String sx = prefill ? "_" + T : "", kind = prefill ? "prefill" : "decode", sig = prefill ? "prefill" + sx : "decode";
            int[] tok = Arrays.copyOf(ids, len), pos = new int[len];
            boolean[] valid = new boolean[len];
            for (int i = 0; i < len; i++) { pos[i] = p + i; valid[i] = i < n; }
            List<TensorBuffer> all = new ArrayList<>();
            try {
                String ropeSig = kind + "_rope" + sx, maskSig = kind + "_mask" + sx, embSig = kind + "_embedder" + sx, updSig = kind + "_cache_update" + sx;
                Map<String, TensorBuffer> ri = new HashMap<>();
                ri.put("input_pos", in(all, aux, "input_pos", ropeSig, b -> b.writeInt(pos)));
                Map<String, TensorBuffer> rope = run(all, aux, ropeSig, ri, "pos_emb_cos", "pos_emb_sin", "pos_emb_local_cos", "pos_emb_local_sin");
                Map<String, TensorBuffer> ki = new HashMap<>();
                ki.put("input_tokens", in(all, aux, "input_tokens", maskSig, b -> b.writeInt(tok)));
                ki.put("time_step", in(all, aux, "time_step", maskSig, b -> b.writeInt(new int[]{p})));
                ki.put("valid_mask", in(all, aux, "valid_mask", maskSig, b -> b.writeBoolean(valid)));
                Map<String, TensorBuffer> mask = run(all, aux, maskSig, ki, "mask_global", "mask_local");
                Map<String, TensorBuffer> ei = new HashMap<>();
                ei.put("token_ids", in(all, emb, "token_ids", embSig, b -> b.writeInt(tok)));
                Map<String, TensorBuffer> e = run(all, emb, embSig, ei, "embeddings");

                Map<String, TensorBuffer> mi = new HashMap<>();
                for (Map<String, TensorBuffer> src : List.of(e, rope, mask))
                    for (Map.Entry<String, TensorBuffer> x : src.entrySet()) mi.put(x.getKey(), in(all, main, x.getKey(), sig, b -> b.writeFloat(x.getValue().readFloat())));
                for (int l = 0; l < LAYERS; l++) {
                    final int ll = l;
                    mi.put("kv_cache_k_" + l, in(all, main, "kv_cache_k_" + l, sig, b -> b.writeFloat(k[ll])));
                    mi.put("kv_cache_v_" + l, in(all, main, "kv_cache_v_" + l, sig, b -> b.writeFloat(v[ll])));
                }
                if (!loraNames.isEmpty()) mi.putAll(lora.get(shareLora ? DECODE : sig));
                List<String> names = new ArrayList<>();
                for (int l = 0; l < LAYERS; l++) { names.add("kv_slice_k_" + l); names.add("kv_slice_v_" + l); }
                if (!prefill) names.add("logits");
                long a = System.nanoTime();
                Map<String, TensorBuffer> mo = run(all, main, sig, mi, names.toArray(new String[0]));
                npuNs += System.nanoTime() - a;
                float[] logits = prefill ? null : mo.get("logits").readFloat();

                Map<String, TensorBuffer> ui = new HashMap<>();
                ui.put("input_pos", in(all, aux, "input_pos", updSig, b -> b.writeInt(pos)));
                ui.put("valid_mask", in(all, aux, "valid_mask", updSig, b -> b.writeBoolean(valid)));
                List<String> caches = new ArrayList<>();
                for (int l = 0; l < LAYERS; l++) {
                    final int ll = l;
                    ui.put("kv_cache_k_" + l, in(all, aux, "kv_cache_k_" + l, updSig, b -> b.writeFloat(k[ll])));
                    ui.put("kv_cache_v_" + l, in(all, aux, "kv_cache_v_" + l, updSig, b -> b.writeFloat(v[ll])));
                    for (String kv : new String[]{"k", "v"}) {
                        TensorBuffer from = mo.get("kv_slice_" + kv + "_" + l);
                        ui.put("kv_slice_" + kv + "_" + l, in(all, aux, "kv_slice_" + kv + "_" + l, updSig, b -> b.writeFloat(from.readFloat())));
                    }
                    caches.add("kv_cache_k_" + l);
                    caches.add("kv_cache_v_" + l);
                }
                Map<String, TensorBuffer> uo = run(all, aux, updSig, ui, caches.toArray(new String[0]));
                for (int l = 0; l < LAYERS; l++) {
                    k[l] = uo.get("kv_cache_k_" + l).readFloat();
                    v[l] = uo.get("kv_cache_v_" + l).readFloat();
                }
                return logits;
            } finally {
                for (TensorBuffer b : all) b.close();
            }
        }

        interface Fill { void into(TensorBuffer b) throws Exception; }

        private static TensorBuffer in(List<TensorBuffer> all, CompiledModel m, String name, String sig, Fill f) throws Exception {
            TensorBuffer b = m.createInputBuffer(name, sig);
            all.add(b);
            f.into(b);
            return b;
        }

        private static Map<String, TensorBuffer> run(List<TensorBuffer> all, CompiledModel m, String sig, Map<String, TensorBuffer> in, String... outs) throws Exception {
            Map<String, TensorBuffer> out = new HashMap<>();
            for (String name : outs) {
                TensorBuffer b = m.createOutputBuffer(name, sig);
                all.add(b);
                out.put(name, b);
            }
            m.run(in, out, sig);
            return out;
        }

        @Override
        public void close() {
            for (Map<String, TensorBuffer> bufs : lora.values()) for (TensorBuffer b : bufs.values()) b.close();
            lora.clear();
            main.close();
            emb.close();
            aux.close();
        }
    }

    /** one line in npu_ref's ref.jsonl form: n, dir, ids, prefill_p, first-step top5, the TPU's greedy ids; and the two translations compared (CPU alone, and read by the TPU) */
    private static String refLine(int s, String tgt, int[] ids, int n, float[] lg, int[] greedy, String cpu, String handed) {
        Integer[] order = new Integer[lg == null ? 0 : lg.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Float.compare(lg[b], lg[a]));
        StringBuilder b = new StringBuilder("{\"n\": ").append(s).append(", \"dir\": \"ja-").append(tgt).append("\", \"ids\": ").append(Arrays.toString(ids))
                .append(", \"prefill_p\": ").append(n).append(", \"first_top5\": ").append(Arrays.toString(Arrays.copyOf(order, Math.min(5, order.length))))
                .append(", \"greedy_out\": ").append(Arrays.toString(greedy))
                .append(", \"cpu\": ").append(JSONObject.quote(cpu)).append(", \"handed_over\": ").append(JSONObject.quote(handed)).append("}\n");
        return b.toString();
    }

    /** float32 .npy of rows (each `width` long) */
    private static void npy(OutputStream os, List<float[]> rows, int width) throws IOException {
        String head = "{'descr': '<f4', 'fortran_order': False, 'shape': (" + rows.size() + ", " + width + "), }";
        int pad = 16 - (10 + head.length() + 1) % 16;
        StringBuilder h = new StringBuilder(head);
        for (int i = 0; i < pad; i++) h.append(' ');
        h.append('\n');
        java.io.DataOutputStream d = new java.io.DataOutputStream(new java.io.BufferedOutputStream(os));
        d.write(new byte[]{(byte) 0x93, 'N', 'U', 'M', 'P', 'Y', 1, 0});
        d.write(h.length() & 0xFF);
        d.write(h.length() >> 8);
        d.write(h.toString().getBytes(StandardCharsets.US_ASCII));
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(width * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (float[] r : rows) {
            bb.clear();
            for (int i = 0; i < width; i++) bb.putFloat(r == null || i >= r.length ? 0f : r[i]);
            d.write(bb.array());
        }
        d.flush();
    }

    /** npu_ref's kv_NN.npz: k0..k15, v0..v15, each [n, W] float32 (K after RoPE, V position-major) */
    private static void writeKv(File f, float[][] kv, int n) throws IOException {
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < kv.length; i++) {
                z.putNextEntry(new java.util.zip.ZipEntry((i < LAYERS ? "k" + i : "v" + (i - LAYERS)) + ".npy"));
                List<float[]> rows = new ArrayList<>();
                for (int t = 0; t < n; t++) rows.add(Arrays.copyOfRange(kv[i], t * W, (t + 1) * W));
                npy(new java.io.FilterOutputStream(z) { @Override public void close() { } }, rows, W);
                z.closeEntry();
            }
        }
    }

    private static double cos(float[] a, float[] b) {
        if (a.length != b.length) return 0;
        double ab = 0, aa = 0, bb = 0;
        for (int i = 0; i < a.length; i++) { ab += a[i] * (double) b[i]; aa += a[i] * (double) a[i]; bb += b[i] * (double) b[i]; }
        return ab / (Math.sqrt(aa * bb) + 1e-12);
    }

    private static long median(List<Long> x) {
        if (x.isEmpty()) return -1;
        List<Long> s = new ArrayList<>(x);
        java.util.Collections.sort(s);
        return s.get(s.size() / 2);
    }

    private static int medianI(List<Integer> x) {
        if (x.isEmpty()) return -1;
        List<Integer> s = new ArrayList<>(x);
        java.util.Collections.sort(s);
        return s.get(s.size() / 2);
    }

    private String heat() {
        PowerManager pm = (PowerManager) global.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return "?";
        float h = pm.getThermalHeadroom(10);
        return "状態 " + pm.getCurrentThermalStatus() + "、余裕 " + (Float.isNaN(h) ? "?" : String.format(Locale.ROOT, "%.2f", h));
    }
}
