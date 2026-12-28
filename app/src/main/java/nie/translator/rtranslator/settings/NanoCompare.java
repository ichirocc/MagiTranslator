package nie.translator.rtranslator.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.plamo.PlamoEngine;
import nie.translator.rtranslator.tools.CrashLog;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * Settings, trial screen, "Nano and PLaMo compared" (12-28, the user: "AI Core をプログラムから制御して活用する"): every
 * sentence of assets/nano_compare.tsv ("pair TAB sentence", pair ja-vi, vi-ja, ja-ne or ne-ja; the Japanese translation
 * thread's own sentences) translated twice through the app's own translation path, rules and hints included: once without
 * Gemini Nano (PLaMo), once with Nano asked whatever the settings say (when Nano's answer fails the app's check, the app
 * falls back as always: logged as nano->other engine). The result is a table (TSV) to copy or share, for the translation
 * thread to count the meaning errors. Nothing is remembered in the conversation.
 * magi.572: the PLaMo run's tokens and times summed over its calls (prompt read = prefill, generated = decode), the
 * device baseline for PLaMo on the TPU.
 */
final class NanoCompare implements DefaultLifecycleObserver {
    static final String TAG = "nano_compare";
    private static final long TIMEOUT_S = 90;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final Fragment fragment;
    private final Global global;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private AlertDialog progress;

    private NanoCompare(Fragment fragment) {
        this.fragment = fragment;
        this.global = (Global) fragment.requireActivity().getApplication();
    }

    static void show(Fragment fragment) {
        Context c = fragment.requireContext();
        int n = sentences(c).size();
        new AlertDialog.Builder(c)
                .setTitle(R.string.preference_title_nano_compare)
                .setMessage("用意した " + n + " 文を、Gemini Nano を使わない訳（PLaMo）と Nano を使う訳の 2 回ずつ訳して、表にします（1 文数秒、全部で数分）。"
                        + "会話は止めておいてください。終わったら、表をコピーするか共有して、このプロジェクトに貼ってください。")
                .setPositiveButton(R.string.speed_bench_start, (d, w) -> new NanoCompare(fragment).start())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** the pairs and sentences of the asset, lines that are not "pair TAB sentence" left out */
    static List<String[]> sentences(Context c) {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("nano_compare.tsv"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t", 2);
                if (f.length == 2 && f[0].matches("(ja|vi|ne)-(ja|vi|ne)") && !f[1].trim().isEmpty()) out.add(new String[]{f[0], f[1].trim()});
            }
        } catch (IOException e) {
            Log.w(TAG, "no sentences", e);
        }
        return out;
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
                .setTitle(R.string.preference_title_nano_compare)
                .setView(sv)
                .setPositiveButton(R.string.nano_compare_share, (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                            .putExtra(Intent.EXTRA_SUBJECT, "nano_compare.tsv");
                    c.startActivity(Intent.createChooser(send, null));
                })
                .setNeutralButton(R.string.log_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("nano_compare.tsv", text));
                })
                .setNegativeButton(android.R.string.ok, null)
                .show();
    }

    private void start() {
        if (!fragment.isAdded()) return;
        if (!RUNNING.compareAndSet(false, true)) {
            android.widget.Toast.makeText(global, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        progress = new AlertDialog.Builder(fragment.requireContext())
                .setTitle(R.string.preference_title_nano_compare)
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
                result = run();
            } catch (RuntimeException e) {
                Log.w(TAG, "failed", e);
                result = "失敗しました: " + e;
            } finally {
                Translator.benchNano = null;
                RUNNING.set(false);
            }
            final String text = result;
            main.post(() -> finish(text));
        }, "nanoCompare").start();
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

    @Nullable
    private String run() {
        Translator translator = global.getTranslator();
        if (translator == null) return "翻訳の準備ができていません。会話の画面を一度開いてから、もう一度押してください。";
        List<String[]> list = sentences(global);
        if (list.isEmpty()) return "文の一覧がありません";
        StringBuilder out = new StringBuilder();
        out.append("# ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append("  ")
                .append(CrashLog.version(global)).append("  ").append(android.os.Build.MODEL).append('\n')
                .append("pair\tsource\tplamo\tplamo_ms\tnano\tnano_ms\tnano_engine\tplamo_calls\tprompt_tok\treused_tok\tgen_tok\tprompt_ms\tgen_ms\n");
        int nanoUsed = 0, done = 0;
        for (int i = 0; i < list.size(); i++) {
            if (stopped) return null;
            String pair = list.get(i)[0], text = list.get(i)[1];
            say("訳しています " + (i + 1) + " / " + list.size());
            PlamoEngine.takeSum();
            String[] a = once(translator, pair, text, Boolean.FALSE);
            long[] sum = PlamoEngine.takeSum();   //only the PLaMo run: the Nano run's fallbacks are not counted
            if (stopped) return null;
            String[] b = once(translator, pair, text, Boolean.TRUE);
            if ("nano".equals(b[2])) nanoUsed++;
            done++;
            out.append(pair).append('\t').append(clean(text)).append('\t').append(clean(a[0])).append('\t').append(a[1]).append('\t')
                    .append(clean(b[0])).append('\t').append(b[1]).append('\t').append("nano".equals(b[2]) ? "nano" : "nano->" + b[2])
                    .append('\t').append(sum[0]).append('\t').append(sum[1]).append('\t').append(sum[2]).append('\t').append(sum[3])
                    .append('\t').append(sum[4] / 1000).append('\t').append(sum[5] / 1000).append('\n');
            Log.i(TAG, "pair=" + pair + " plamo_ms=" + a[1] + " nano_ms=" + b[1] + " nano_engine=" + b[2]);
        }
        out.append("# Nano の訳が使われた文 ").append(nanoUsed).append(" / ").append(done).append('\n');
        String result = out.toString();
        CrashLog.keepSpeedResult(global, result);
        return result;
    }

    private static String clean(@Nullable String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').trim(); }

    /** {text, ms, engine} through the app's translation path with Nano forced on or off; text "" on a failure or timeout */
    private String[] once(Translator translator, String pair, String text, Boolean nano) {
        String[] langs = pair.split("-");
        CustomLocale in = CustomLocale.getInstance(langs[0]), out = CustomLocale.getInstance(langs[1]);
        CountDownLatch done = new CountDownLatch(1);
        String[] got = {"", "-1", "none"};
        long t0 = System.currentTimeMillis();
        Translator.benchNano = nano;
        Translator.lastEngine = null;
        main.post(() -> translator.translate(text, in, out, 1, false, Global.RTranslatorMode.TEXT_TRANSLATION_MODE, new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, @Nullable String[] synonyms, long resultID, boolean isFinal,
                                         ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                if (!isFinal) return;
                got[0] = translatedText == null ? "" : translatedText;
                got[1] = String.valueOf(System.currentTimeMillis() - t0);
                done.countDown();
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                got[1] = String.valueOf(System.currentTimeMillis() - t0);
                got[2] = "failed";
                done.countDown();
            }
        }));
        try {
            if (!done.await(TIMEOUT_S, TimeUnit.SECONDS)) got[2] = "timeout";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String eng = Translator.lastEngine;
        if (!"failed".equals(got[2]) && !"timeout".equals(got[2])) got[2] = eng == null ? "other" : eng;
        return got;
    }
}
