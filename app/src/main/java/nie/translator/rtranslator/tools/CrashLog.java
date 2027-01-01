package nie.translator.rtranslator.tools;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Keeps the last crash (stack trace, time, app version) in the app's files and reads it back with the app's
 * own recent log for the "show log" button. Only this app's lines: Android lets an app read its own log
 * without any permission. Release logs carry no conversation text (PrivacyLog).
 */
public final class CrashLog {
    private static final String FILE = "last_crash.txt";
    /** This app's log kept in memory (ring of the newest lines, noisy tags left out), filled by a logcat reader. */
    private static final LogRing RING = new LogRing(8000);
    /** the newest lines shown and copied (the clipboard takes no more); a file gets all of them */
    private static final int SHOWN = 2000;
    private static volatile boolean ringRunning;

    private CrashLog() {}

    /** Follows this app's own logcat into the ring (a daemon thread; no permission is needed for its own lines). */
    private static void startRing() {
        Thread t = new Thread(() -> {
            try {
                Process p = new ProcessBuilder("logcat", "-v", "threadtime", "--pid=" + android.os.Process.myPid())
                        .redirectErrorStream(true).start();
                ringRunning = true;
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = r.readLine()) != null; ) {
                        RING.add(line);
                        ConversationLog.offer(line, PrivacyLog.textOn());
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                ringRunning = false;
            }
        }, "log-ring");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static boolean installed;

    public static synchronized void install(Context context) {
        if (installed) return;   //magi.212: once per process (a second call started a second logcat and wrapped the handler twice)
        installed = true;
        ConversationLog.init(context.getFilesDir());
        startRing();
        final File f = new File(context.getFilesDir(), FILE);
        final String version = version(context);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try (FileOutputStream out = new FileOutputStream(f)) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String head = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                        + "  version " + version + "  thread " + thread.getName() + "\n";
                out.write((head + sw).getBytes(StandardCharsets.UTF_8));
                // what led to the crash: the ring's last lines (before the process ends)
                String ring = RING.dump(SHOWN);
                if (!ring.isEmpty()) out.write(("\n--- log before the crash ---\n" + tail(ring, 300)).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // never fail inside the crash handler
            }
            if (previous != null) previous.uncaughtException(thread, e);
        });
    }

    /**
     * magi.609: whether a personal translation model is on the device, in the log's head. The line "personal adapter:
     * applied" is written once, at the first translation after the start, and a log copied later no longer holds it
     * (device magi.591: four translations differed from the desk and the log could not tell which weights were used).
     */
    private static String personalModel(Context context) {
        try {
            File a = nie.translator.rtranslator.plamo.PlamoModels.adapter(context.getFilesDir());
            if (a == null) return "本人用モデル: なし";
            String v = nie.translator.rtranslator.plamo.PersonalModelCrypto.installedVersion(context.getFilesDir());
            return "本人用モデル: あり（" + (v == null ? "版の記録なし" : v) + "、" + (a.length() >> 10) + " KB、"
                    + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date(a.lastModified())) + "）";
        } catch (Exception e) {
            return "本人用モデル: 読めません（" + e.getClass().getSimpleName() + "）";
        }
    }

    /**
     * Where the high-accuracy mode stands and where its sentences went, in the log's head: the mode's own lines leave
     * the latest log lines within minutes of talk (device magi.638: the switch was on, nothing was connected, every
     * sentence was translated on the phone, and the log held no line of the mode).
     */
    private static String bigTr(Context context) {
        try {
            return nie.translator.rtranslator.bigtr.keeper.BigTrMode.record(context);
        } catch (RuntimeException e) {
            return "高精度で訳す: 読めません（" + e.getClass().getSimpleName() + "）";
        }
    }

    /** The last crash (or a note that there was none) and this app's latest log lines. */
    public static String read(Context context) { return read(context, SHOWN); }

    /** as {@link #read(Context)}, with every line kept */
    public static String readAll(Context context) { return read(context, Integer.MAX_VALUE); }

    private static String read(Context context, int lines) {
        StringBuilder sb = new StringBuilder();
        sb.append("MagiTranslator ").append(version(context)).append("  Android ").append(android.os.Build.VERSION.RELEASE)
                .append("  ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append("\n\n");
        sb.append("=== 設定 ===\n").append(settings(context)).append('\n');
        sb.append(personalModel(context)).append('\n');
        sb.append(bigTr(context)).append("\n\n");
        File f = new File(context.getFilesDir(), FILE);
        sb.append("=== 最後のクラッシュ ===\n");
        if (f.isFile()) {
            try {
                sb.append(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (Exception e) {
                sb.append("(読めませんでした: ").append(e).append(")\n");
            }
        } else {
            sb.append("(記録なし)\n");
        }
        sb.append(ExitReasons.recent(context));
        appendTrials(context, sb);
        String speed = speedResults(context);
        if (!speed.isEmpty()) sb.append("\n=== 速さの測定（新しい順） ===\n").append(speed);
        sb.append("\n=== 最近のログ ===\n");
        if (RING.size() > 0) {
            sb.append(RING.dump(lines));
            if (!ringRunning) sb.append("(log reader stopped)\n");
            appendConversation(sb);
            return sb.toString();
        }
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-t", "400", "--pid=" + android.os.Process.myPid())
                    .redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
            }
        } catch (Exception e) {
            sb.append("(ログを読めませんでした: ").append(e).append(")\n");
        }
        appendConversation(sb);
        return sb.toString();
    }

    /** the Rust trials' counts since the app started (rustText / rustTextCompare, rustFlowShadow): numbers only, no text */
    private static void appendTrials(Context c, StringBuilder sb) {
        String rules = nie.translator.rtranslator.jane.MagiText.line(), flow = FlowShadow.line(),
                cuts = nie.translator.rtranslator.voice_translation.neural_networks.voice.CutRule.line();   //setting rustFlow
        String totals = nie.translator.rtranslator.jane.MagiText.totals();   //magi.614: also from before a restart
        String tpu = nie.translator.rtranslator.plamo.TpuRoute.line();   //setting plamoTpuRead
        String plamo = nie.translator.rtranslator.jane.PlamoTranslator.rustLine();   //setting rustPlamo
        String before = TrialEnds.before(c), phrases = nie.translator.rtranslator.jane.PhraseCount.line();
        if (rules == null && plamo == null && flow == null && cuts == null && totals == null && tpu == null && before == null && phrases == null) return;
        sb.append("\n=== Rust の試し（アプリを開いてから） ===\n");
        if (rules != null) sb.append("rust_text: ").append(rules).append('\n');
        if (plamo != null) sb.append("rust_plamo: ").append(plamo).append('\n');
        if (totals != null) sb.append("rust_text（この版の合計）: ").append(totals).append('\n');
        if (flow != null) sb.append("flow_shadow: ").append(flow).append('\n');
        if (cuts != null) sb.append("rust_flow: ").append(cuts).append(RustTwin.line()).append('\n');
        if (tpu != null) sb.append("plamo_tpu: ").append(tpu).append('\n');
        if (phrases != null) sb.append("定型文: ").append(phrases).append('\n');
        if (before != null) sb.append("前にアプリを開いていたとき: ").append(before).append('\n');
    }

    /** last: the saved conversation (also from before a restart); the share keeps the end of the text */
    private static void appendConversation(StringBuilder sb) {
        String c = ConversationLog.tail(400);
        sb.append("\n=== 会話ログ（保存分・新しい順に下） ===\n");
        sb.append(c.isEmpty() ? (PrivacyLog.textOn() ? "(記録なし)\n" : "(「ログに会話の文章を出す」がオフのため保存していません)\n") : c);
    }

    /** The last {@code n} lines of {@code text}. */
    static String tail(String text, int n) {
        String[] l = text.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, l.length - n); i < l.length; i++) sb.append(l[i]).append('\n');
        return sb.toString();
    }

    /**
     * The settings for debugging (every preference, sorted). Never the API key or a URL (it can carry a token);
     * the name hints (people's names) only with "write the conversation text in the log" on.
     */
    static String settings(Context context) {
        StringBuilder sb = new StringBuilder();
        boolean text = false;
        try {
            java.util.Map<String, ?> all = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getAll();
            text = all.get(PrivacyLog.KEY) instanceof Boolean && (Boolean) all.get(PrivacyLog.KEY);
            appendAll(sb, all, text);
        } catch (Exception e) {
            sb.append("(読めませんでした: ").append(e).append(")\n");
        }
        //magi.392: the values the app keeps in its own file ("default"): the speech end time, the pre-roll, the mic
        //sensitivity, the languages and so on were missing from the dump; an unset one shows the value in use
        sb.append("--- アプリ内の設定 ---\n");
        try {
            java.util.Map<String, ?> own = context.getSharedPreferences("default", Context.MODE_PRIVATE).getAll();
            appendAll(sb, own, text);
            if (!own.containsKey("speechTimeout"))
                sb.append("speechTimeout = (未設定・初期値 ").append(nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.DEFAULT_SPEECH_TIMEOUT_MILLIS).append(")\n");
            if (!own.containsKey("prevVoiceDuration"))
                sb.append("prevVoiceDuration = (未設定・初期値 ").append(nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder.DEFAULT_PREV_VOICE_DURATION).append(")\n");
        } catch (Exception e) {
            sb.append("(読めませんでした: ").append(e).append(")\n");
        }
        return sb.toString();
    }

    /** every entry, sorted; secrets hidden, people's names and conversation text only by length unless allowed */
    private static void appendAll(StringBuilder sb, java.util.Map<String, ?> all, boolean text) {
        for (String k : new java.util.TreeSet<>(all.keySet())) {
            String s = String.valueOf(all.get(k));
            String lk = k.toLowerCase(java.util.Locale.ROOT);
            if (lk.contains("key") || lk.contains("token") || lk.contains("secret") || lk.contains("password") || lk.contains("url")) {
                s = s.isEmpty() ? "(空)" : "(設定あり・非表示)";
            } else if (k.equals("textTranslationHistory")) {
                s = "(" + s.length() + "文字・非表示)";   //the text translation history: what was written
            } else if (k.equals("recognitionNameHints") && !text) {
                s = "(" + s.length() + "文字・「ログに会話の文章を出す」がオフのため非表示)";
            } else if (s.length() > 300) {
                s = s.substring(0, 300) + "…(" + s.length() + "文字)";
            }
            sb.append(k).append(" = ").append(s).append('\n');
        }
    }

    /** magi.488: the last speed measurements (SpeedBench), kept past a restart; "" without any */
    private static final String SPEED_FILE = "speed_bench.txt";

    public static synchronized String speedResults(Context context) {
        File f = new File(context.getFilesDir(), SPEED_FILE);
        try {
            return f.isFile() ? new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        } catch (java.io.IOException e) {
            return "";
        }
    }

    public static synchronized void keepSpeedResult(Context context, String result) {
        try {
            java.nio.file.Files.write(new File(context.getFilesDir(), SPEED_FILE).toPath(),
                    SpeedBench.kept(speedResults(context), result, 5).getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            android.util.Log.w(SpeedBench.TAG, "result not kept: " + e.getClass().getSimpleName());
        }
    }

    public static void clear(Context context) {
        //noinspection ResultOfMethodCallIgnored
        new File(context.getFilesDir(), FILE).delete();
    }

    /** Settings, the log screen: the crash record and the recent lines (the saved audio is deleted by AudioDump) */
    public static void clearAll(Context context) {
        clear(context);
        //noinspection ResultOfMethodCallIgnored
        new File(context.getFilesDir(), SPEED_FILE).delete();
        RING.clear();
        ConversationLog.clear();
    }

    public static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
