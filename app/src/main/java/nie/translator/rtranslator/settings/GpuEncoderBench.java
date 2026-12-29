package nie.translator.rtranslator.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Debug;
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

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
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
import nie.translator.rtranslator.tools.CrashLog;
import nie.translator.rtranslator.tools.SpeedBench;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer;

/**
 * Settings, trial screen, "GPU encoder measurement" (12-28, the Japanese speech thread's request): how fast the phone's GPU
 * (LiteRT) runs an encoder of the Japanese speech model's shape, against the CPU encoder the app uses now. The file has
 * random weights (no text comes out): it measures speed, memory and heat only. Downloaded (1.2 GB) when the user taps
 * "measure", kept for the next measurement until "delete" is tapped. Nothing else in the app uses it.
 * Measured: open time (first: compiles the GPU programs; second: from their cache), memory, enc10 x 10,
 * whether every operation ran on the GPU, thermal headroom, and the CPU encoder on the same 10 s.
 */
final class GpuEncoderBench implements DefaultLifecycleObserver {
    static final String TAG = "gpu_bench";
    static final String URL_ = "https://github.com/ichirocc/ColabMagi/releases/download/gpu-encoder-speedtest-enc10-1/encoder_speedtest_enc10_random.tflite";
    static final long SIZE = 1_190_474_912L;
    static final String SHA256 = "f1fc16c1a1c982c270142ff59908092766990ae4857c63d60ee14a379b9a99e9";
    /** frames of 10 ms per signature (features [1, frames, 80], mask [1, frames]). magi.597: the file holds the 10 s
     *  signature alone: with three lengths in one file the GPU kept a copy of the weights for each (device magi.591:
     *  3.6 GB of graphics memory, 148 s to open the first time) */
    static final String[] SIGS = {"enc10"};
    static final int[] FRAMES = {1000};
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private AlertDialog progress;

    private GpuEncoderBench(Fragment fragment) {
        this.fragment = fragment;
        this.global = (Global) fragment.requireActivity().getApplication();
    }

    static File dir(Context c) { return new File(c.getNoBackupFilesDir(), "gpu_bench"); }
    static File model(Context c) {
        File old = new File(dir(c), "encoder_speedtest_random.tflite");   //the three-length file of magi.568-596 (1.3 GB)
        if (old.exists() && !old.delete()) Log.w(TAG, "not deleted: " + old);
        return new File(dir(c), "encoder_speedtest_enc10_random.tflite");
    }

    static void show(Fragment fragment) {
        Context c = fragment.requireContext();
        boolean have = model(c).length() == SIZE;
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_gpu_encoder_bench)
                .setMessage(have ? "GPU で聞き取りの encoder（乱数の重み、文字は出ません）の速さ・メモリ・熱を測り、今の CPU の encoder と比べます（数分）。測っている間は画面を開いたままにしてください。"
                        : "測るためのファイル（1.2 GB、乱数の重み）をダウンロードしてから、GPU で聞き取りの encoder の速さ・メモリ・熱を測り、今の CPU の encoder と比べます。Wi-Fi で、画面を開いたままにしてください。ファイルは「消す」まで残ります。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new GpuEncoderBench(fragment).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (have || dir(c).exists()) b.setNeutralButton(R.string.gpu_bench_delete, (d, w) -> {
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

    private static void showResult(Fragment fragment, String text) {
        Context c = fragment.requireContext();
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        int pad = (int) (20 * c.getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad / 2, pad, pad / 2);
        ScrollView sv = new ScrollView(c);
        sv.addView(tv);
        new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_gpu_encoder_bench)
                .setView(sv)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.log_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MagiTranslator GPU", text));
                })
                .show();
    }

    private void start() {
        if (!fragment.isAdded()) return;
        if (!RUNNING.compareAndSet(false, true)) {
            android.widget.Toast.makeText(global, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        progress = new AlertDialog.Builder(fragment.requireContext())
                .setTitle(R.string.preference_title_gpu_encoder_bench)
                .setMessage(fragment.getString(R.string.speed_bench_preparing))
                .setNegativeButton(R.string.speed_bench_stop, (d, w) -> stopped = true)
                .setCancelable(false)
                .create();
        progress.show();
        if (progress.getWindow() != null) progress.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        fragment.getLifecycle().addObserver(this);
        new Thread(() -> {
            String result;
            try {
                result = measure();
            } catch (Throwable e) {   // the GPU library may fail in ways of its own (native, out of memory): reported, not crashed
                Log.w(TAG, "failed", e);
                result = "失敗しました: " + e;
            } finally {
                RUNNING.set(false);
            }
            final String text = result;
            main.post(() -> finish(text));
        }, "gpuBench").start();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        stopped = true;
        close();
    }

    private void close() {
        fragment.getLifecycle().removeObserver(this);
        if (progress != null) { progress.dismiss(); progress = null; }
    }

    private void finish(@Nullable String text) {
        close();
        if (stopped || !fragment.isAdded() || text == null) return;
        showResult(fragment, text);
    }

    private void say(String text) {
        main.post(() -> { if (progress != null) progress.setMessage(text); });
    }

    /** null when stopped */
    @Nullable
    private String measure() throws Exception {
        File f = model(global);
        if (f.length() != SIZE) {
            String err = download(f);
            if (err != null) return stopped ? null : err;
        }
        if (stopped) return null;
        StringBuilder out = new StringBuilder();
        out.append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append("  ").append(CrashLog.version(global))
                .append('\n').append(android.os.Build.MODEL).append("  ").append(android.os.Build.SOC_MODEL).append('\n')
                .append("ファイル gpu-encoder-speedtest-enc10-1（乱数の重み、10 秒の形だけ）\n");
        String heat0 = heat();
        long hwm0 = vm("VmHWM"), rss0 = vm("VmRSS");
        out.append("熱（始め） ").append(heat0).append('\n');
        line(out, "メモリ（始め） RSS " + mb(rss0) + " MB、最大 " + mb(hwm0) + " MB、グラフィック " + graphicsMb() + " MB");

        // cache of the compiled GPU programs: emptied first, so that the first open compiles and the second reads it
        File cache = new File(dir(global), "cache");
        deleteAll(cache);
        if (!cache.mkdirs()) Log.w(TAG, "no cache dir");
        Environment env = Environment.create(global);
        line(out, "使える計算機 " + env.getAvailableAccelerators());
        CompiledModel m = null;
        try {
            for (int open = 1; open <= 2 && !stopped; open++) {
                say("GPU 用に開いています（" + open + " 回目、1 分ほどかかることがあります）");
                if (m != null) { m.close(); m = null; }
                long t0 = SystemClock.elapsedRealtime();
                m = CompiledModel.create(f.getAbsolutePath(), options(cache), env);
                long ms = SystemClock.elapsedRealtime() - t0;
                line(out, "開く " + open + " 回目 " + ms + " ms" + (open == 1 ? "（GPU のプログラムを作る）" : "（作ったものを読む）")
                        + "、全部 GPU: " + m.isFullyAccelerated() + "、CPU 以外で全部: " + m.isNonCpuFullyAccelerated());
            }
            if (stopped || m == null) return null;
            line(out, "メモリ（開いた後） RSS " + mb(vm("VmRSS")) + " MB、最大 " + mb(vm("VmHWM")) + " MB、グラフィック " + graphicsMb() + " MB");
            for (int s = 0; s < SIGS.length && !stopped; s++) {
                runSig(out, m, SIGS[s], FRAMES[s], 10);
            }
            line(out, "メモリ（動かした後） RSS " + mb(vm("VmRSS")) + " MB、最大 " + mb(vm("VmHWM")) + " MB、グラフィック " + graphicsMb() + " MB");
        } finally {
            if (m != null) m.close();
            env.close();
        }
        if (stopped) return null;
        out.append("熱（GPU の後） ").append(heat()).append('\n');

        say("今の CPU の encoder を測っています");
        out.append('\n').append(cpuEncoder());
        out.append("熱（終わり） ").append(heat()).append('\n');
        String result = out.toString();
        for (String l : result.split("\n")) if (!l.isEmpty()) Log.i(TAG, l);
        CrashLog.keepSpeedResult(global, result);
        return result;
    }

    private static CompiledModel.Options options(File cache) {
        CompiledModel.Options o = new CompiledModel.Options(Accelerator.GPU);
        o.setGpuOptions(new CompiledModel.GpuOptions(null, null, null, CompiledModel.GpuOptions.Precision.FP16, null, null,
                cache.getAbsolutePath(), "speedtest2", true, null, null, null, null, null, null));
        return o;
    }

    private void runSig(StringBuilder out, CompiledModel m, String sig, int frames, int reps) throws Exception {
        TensorBuffer feat = m.createInputBuffer("features", sig), mask = m.createInputBuffer("mask", sig);
        TensorBuffer o = m.createOutputBuffer("output_0", sig);
        try {
            float[] x = new float[frames * 80];
            long seed = 1;
            for (int i = 0; i < x.length; i++) { seed = seed * 6364136223846793005L + 1442695040888963407L; x[i] = ((seed >>> 40) / (float) (1 << 24) - 0.5f) * 2f; }
            float[] mk = new float[frames];
            Arrays.fill(mk, 1f);
            feat.writeFloat(x);
            mask.writeFloat(mk);
            Map<String, TensorBuffer> in = new HashMap<>(), outs = new HashMap<>();
            in.put("features", feat);
            in.put("mask", mask);
            outs.put("output_0", o);
            List<Long> ms = new ArrayList<>();
            boolean finite = true;
            for (int r = 0; r < reps && !stopped; r++) {
                say(sig + " を測っています（" + (r + 1) + " / " + reps + "）");
                long t0 = System.nanoTime();
                m.run(in, outs, sig);
                float[] y = o.readFloat();   // the time includes reading the output back, as the app would
                ms.add((System.nanoTime() - t0) / 1_000_000);
                if (r == 0) for (float v : y) if (!Float.isFinite(v)) { finite = false; break; }
            }
            line(out, sig + "（" + frames / 100 + " 秒）" + reps + " 回 ms: " + ms + (finite ? "" : "、値が壊れた（NaN/Inf）")
                    + "、計算だけ（最後） " + m.getLastNativeInferenceDurationNanoseconds() / 1_000_000 + " ms");
        } finally {
            feat.close();
            mask.close();
            o.close();
        }
    }

    /** the CPU encoder the app uses (Parakeet ja) on 10 s of synthetic voice, 3 runs after a first that loads it */
    private String cpuEncoder() {
        Recognizer rec = global.getSpeechRecognizer();
        if (rec == null || !rec.speedLanguages().contains("ja")) return "CPU：日本語の聞き取りモデルが無いので測れません\n";
        List<String> loaded = rec.speedLoaded();
        try {
            float[] voice = SpeedBench.voice(10_000);
            if (rec.measureSpeed("ja", voice, 0) == null) return "CPU：会話中などで測れませんでした\n";
            List<Long> enc = new ArrayList<>();
            for (int i = 0; i < 3 && !stopped; i++) {
                SpeedBench.Run r = rec.measureSpeed("ja", voice, 0);
                if (r == null) return "CPU：会話中などで測れませんでした\n";
                enc.add(Math.round(r.firstMs));
            }
            return "CPU（今の Parakeet、10 秒、設定のスレッド数）encoder ms: " + enc + "\n";
        } finally {
            rec.speedDone(loaded);
        }
    }

    /** null when the file is there and its SHA-256 matches; else what went wrong */
    @Nullable
    private String download(File f) {
        File d = f.getParentFile();
        if (d != null && !d.exists() && !d.mkdirs()) return "保存先を作れませんでした";
        long free = d == null ? 0 : d.getUsableSpace();
        if (free < SIZE + 600L * 1024 * 1024) return "空き容量が足りません（" + mb(free / 1024) + " MB、約 1.9 GB 必要）";
        File part = new File(d, f.getName() + ".part");
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            HttpURLConnection c = (HttpURLConnection) new URL(URL_).openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(60_000);
            c.setInstanceFollowRedirects(true);
            if (c.getResponseCode() != 200) return "ダウンロードできませんでした（HTTP " + c.getResponseCode() + "）";
            long got = 0, shown = -1;
            try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (stopped) return "止めました";
                    os.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    got += n;
                    long pct = got * 100 / SIZE;
                    if (pct != shown) { shown = pct; say("ファイルをダウンロードしています " + pct + "%（1.3 GB）"); }
                }
            } finally {
                c.disconnect();
            }
            String hex = hex(sha.digest());
            if (got != SIZE || !SHA256.equals(hex)) {
                if (!part.delete()) Log.w(TAG, "part not deleted");
                return "ファイルが違います（" + got + " バイト、SHA-256 " + hex + "）";
            }
            if (!part.renameTo(f)) return "ファイルを置けませんでした";
            Log.i(TAG, "downloaded " + got + " bytes, sha256 ok");
            return null;
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            Log.w(TAG, "download", e);
            return "ダウンロードが途中で切れました: " + e.getMessage();
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x));
        return s.toString();
    }

    private static void line(StringBuilder out, String s) {
        out.append(s).append('\n');
        Log.i(TAG, s);
    }

    /** kB from /proc/self/status (VmHWM = the most this process ever held in memory) */
    private static long vm(String key) {
        try (InputStream in = new FileInputStream("/proc/self/status")) {
            for (String l : new String(readAll(in)).split("\n")) if (l.startsWith(key + ":")) return Long.parseLong(l.replaceAll("[^0-9]", ""));
        } catch (IOException | NumberFormatException e) {
            Log.w(TAG, "vm " + key, e);
        }
        return -1;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    private static long mb(long kb) { return kb < 0 ? -1 : kb / 1024; }

    /** this process's memory now, as one line for a result (shared with TpuSmallBench) */
    static String memory() {
        return memory(memoryMb());
    }

    static String memory(long[] m) {
        return "RSS " + m[0] + " MB、最大 " + m[1] + " MB、グラフィック " + m[2] + " MB、スマホの空き " + m[3] + " MB";
    }

    /** resident, highest resident and graphics memory of this process, and what the phone has left; MB, below 0: not read */
    static long[] memoryMb() {
        long free = -1;
        try (InputStream in = new java.io.FileInputStream("/proc/meminfo")) {
            for (String l : new String(readAll(in)).split("\n")) if (l.startsWith("MemAvailable:")) free = Long.parseLong(l.replaceAll("[^0-9]", ""));
        } catch (IOException | NumberFormatException e) {
            Log.w(TAG, "meminfo", e);
        }
        return new long[]{mb(vm("VmRSS")), mb(vm("VmHWM")), graphicsMb(), mb(free)};
    }

    /** GPU memory as Android counts it for this process (graphics), MB */
    private static long graphicsMb() {
        Debug.MemoryInfo mi = new Debug.MemoryInfo();
        Debug.getMemoryInfo(mi);
        String g = mi.getMemoryStat("summary.graphics");
        try { return g == null ? -1 : Long.parseLong(g) / 1024; } catch (NumberFormatException e) { return -1; }
    }

    /** thermal status 0-6 and the headroom forecast for 10 s (1.0 = throttling starts) */
    private String heat() {
        PowerManager pm = (PowerManager) global.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return "?";
        float h = pm.getThermalHeadroom(10);
        return "状態 " + pm.getCurrentThermalStatus() + "、余裕 " + (Float.isNaN(h) ? "?" : String.format(Locale.ROOT, "%.2f", h)) + (pm.isPowerSaveMode() ? "（省電力中）" : "");
    }
}
