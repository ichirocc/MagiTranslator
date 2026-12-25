package nie.translator.rtranslator.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CpuSplit;
import nie.translator.rtranslator.tools.CrashLog;
import nie.translator.rtranslator.tools.SpeedBench;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer;

/**
 * magi.488, Settings, "speed measurement" (docs/CONSULT.md 15): the dialogs, and the runs one after another on a thread of
 * their own. Nothing runs until the user taps "measure"; leaving the screen stops it (an app in the background gets other
 * cores). The result is shown, written to the log (tag speed_bench) and kept for the log screen (CrashLog).
 */
final class SpeedBenchDialog implements DefaultLifecycleObserver {
    private static final int AUDIO_MS = 5000;
    /** one at a time, also when the screen was left and opened again while the last run is still ending */
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private AlertDialog progress;

    private SpeedBenchDialog(Fragment fragment) {
        this.fragment = fragment;
        this.global = (Global) fragment.requireActivity().getApplication();
    }

    static void show(Fragment fragment) {
        String last = SpeedBench.newest(CrashLog.speedResults(fragment.requireContext()));
        AlertDialog.Builder b = new AlertDialog.Builder(fragment.requireContext())
                .setTitle(R.string.preference_title_speed_bench)
                .setMessage(R.string.speed_bench_about)
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new SpeedBenchDialog(fragment).start())
                .setNegativeButton(android.R.string.cancel, null);
        if (!last.isEmpty()) b.setNeutralButton(R.string.speed_bench_last, (d, w) -> showResult(fragment, last));
        b.show();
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
                .setTitle(R.string.preference_title_speed_bench)
                .setView(sv)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.log_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MagiTranslator speed", text));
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
                .setTitle(R.string.preference_title_speed_bench)
                .setMessage(fragment.getString(R.string.speed_bench_preparing))
                .setNegativeButton(R.string.speed_bench_stop, (d, w) -> stopped = true)
                .setCancelable(false)
                .create();
        progress.show();
        if (progress.getWindow() != null) progress.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        fragment.getLifecycle().addObserver(this);
        new Thread(() -> {
            String result = null;
            try {
                result = measure();
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w(SpeedBench.TAG, "failed: " + e);
            } finally {
                RUNNING.set(false);
            }
            final String text = result;
            main.post(() -> finish(text));
        }, "speedBench").start();
    }

    /** the screen is left: stops at the next token or run */
    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        stopped = true;
        close();
    }

    private void close() {
        fragment.getLifecycle().removeObserver(this);
        if (progress != null) { progress.dismiss(); progress = null; }
    }

    private void finish(String text) {
        close();
        if (stopped || !fragment.isAdded()) return;
        showResult(fragment, text == null ? fragment.getString(R.string.speed_bench_busy) : text);
    }

    private void say(String text) {
        main.post(() -> { if (progress != null) progress.setMessage(text); });
    }

    /** the measurement; null when something was in the way or it was stopped (nothing is kept then) */
    private String measure() {
        Translator translator = global.getTranslator();
        Recognizer recognizer = global.getSpeechRecognizer();
        String cpu = CpuSplit.describe();
        int cores = SpeedBench.cores(cpu);
        if (cores == 0) cores = Runtime.getRuntime().availableProcessors();
        String heat = heat();
        Log.i(SpeedBench.TAG, "start: " + cpu + " " + heat);
        StringBuilder tables = new StringBuilder();

        int now = translator == null ? 0 : translator.speedThreads();
        if (now < 0) return null;
        boolean any = false;
        if (now == 0 && translator != null) tables.append(SpeedBench.table("翻訳", new ArrayList<>(), 0, true, 0)).append('\n');
        if (now > 0) {
            any = true;
            int[] counts = SpeedBench.counts(cores, now);
            int items = SpeedBench.SENTENCES.length, total = counts.length * items * SpeedBench.PASSES;
            for (int i = 0; i < items; i++) if (translator.measureSpeed(now, i, () -> stopped) == null) return null;   //pages the model in; not counted
            List<SpeedBench.Run> runs = new ArrayList<>();
            for (int pass = 0; pass < SpeedBench.PASSES; pass++) for (int n : SpeedBench.order(counts, pass)) for (int i = 0; i < items; i++) {
                say(global.getString(R.string.speed_bench_translation, runs.size() + 1, total));
                SpeedBench.Run r = stopped ? null : translator.measureSpeed(n, i, () -> stopped);
                if (r == null) return null;
                runs.add(r);
                log("translation ja-ne", pass, r);
            }
            tables.append(SpeedBench.table("翻訳（日本語→ネパール語、例文 " + items + " つ）", SpeedBench.rows(runs), now, true, 0)).append('\n');
        }

        if (recognizer != null) {
            List<String> loaded = recognizer.speedLoaded();
            float[] voice = SpeedBench.voice(AUDIO_MS);
            int nowAsr = SpeedBench.threads(cpu);
            int[] counts = SpeedBench.counts(cores, nowAsr);
            try {
                for (String lang : recognizer.speedLanguages()) {
                    say(global.getString(R.string.speed_bench_preparing));
                    if (stopped) return null;
                    String name = Locale.forLanguageTag(lang).getDisplayLanguage(Locale.JAPANESE);
                    if (recognizer.measureSpeed(lang, voice, 0) == null) {   //loads the model; not counted
                        tables.append(SpeedBench.table("聞き取り（" + name + "）", new ArrayList<>(), 0, false, AUDIO_MS)).append('\n');
                        continue;
                    }
                    any = true;
                    List<SpeedBench.Run> runs = new ArrayList<>();
                    for (int pass = 0; pass < SpeedBench.PASSES; pass++) for (int n : SpeedBench.order(counts, pass)) {
                        say(global.getString(R.string.speed_bench_recognition, Locale.forLanguageTag(lang).getDisplayLanguage(), runs.size() + 1, counts.length * SpeedBench.PASSES));
                        SpeedBench.Run r = stopped ? null : recognizer.measureSpeed(lang, voice, n);
                        if (r == null) return null;
                        runs.add(r);
                        log("recognition " + lang, pass, r);
                    }
                    tables.append(SpeedBench.table("聞き取り（" + name + "、音 " + AUDIO_MS / 1000 + " 秒）", SpeedBench.rows(runs), nowAsr, false, AUDIO_MS)).append('\n');
                }
            } finally {
                recognizer.speedDone(loaded);
            }
        }
        if (!any) return global.getString(R.string.speed_bench_nothing);

        String result = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date()) + "  " + CrashLog.version(global)
                + "\n" + android.os.Build.MODEL + "  使うコア " + cores + "  熱 " + heat + " → " + heat() + "\n\n" + tables
                + "目安は、いちばん速い数との差が 3% までの、いちばん少ないスレッドの数です。\n"
                + "聞き取りの数は「計算スレッド数」で変えられます。翻訳の数は自動で、変える設定はまだありません。";
        for (String line : result.split("\n")) if (!line.isEmpty()) Log.i(SpeedBench.TAG, line);
        CrashLog.keepSpeedResult(global, result);
        return result;
    }

    private static void log(String what, int pass, SpeedBench.Run r) {
        Log.i(SpeedBench.TAG, what + " pass=" + (pass + 1) + " item=" + r.item + " threads=" + r.threads
                + String.format(Locale.ROOT, " firstMs=%.0f restMs=%.0f", r.firstMs, r.restMs) + (r.units > 0 ? " tokens=" + r.units : ""));
    }

    /** Android's thermal status, 0 (none) to 6 (shutdown), and the battery saver, which slows the cores */
    private String heat() {
        PowerManager pm = (PowerManager) global.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return "?";
        return pm.getCurrentThermalStatus() + (pm.isPowerSaveMode() ? "（省電力中）" : "");
    }
}
