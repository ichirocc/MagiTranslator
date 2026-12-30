package nie.translator.rtranslator.bigtr.keeper;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.bigtr.Catalog;
import nie.translator.rtranslator.bigtr.KaggleBatch;
import nie.translator.rtranslator.bigtr.KaggleJob;
import nie.translator.rtranslator.bigtr.Later;
import nie.translator.rtranslator.bigtr.Route;
import nie.translator.rtranslator.bigtr.Ruled;
import nie.translator.rtranslator.tools.TalkHistory;
import nie.translator.rtranslator.tools.TalkHistoryStore;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * The one run that translates kept sentences again by a large model: the one the user already started for the
 * conversation, or one on their own Kaggle account, never both at once ({@link Route}). The latter goes on over there when the app is closed: its number is kept for a day, so {@link #resume} fetches its translations later. The record gets
 * counts and reasons, never a sentence. Sentences leave and come back through the app's own rules ({@link Ruled}).
 */
public final class Retranslate {
    private Retranslate() {}

    public enum Stage { IDLE, SENDING, WAITING, RUNNING, DONE, FAILED }

    private static final String PREFS = "bigtr_kaggle_run", ROUTE = "bigTrRoute", ALLOWED = "retranslateAllowed", OVER = "over", JOB = "job", MIN = "min", AT = "at";
    private static final long KEPT_MS = 24 * 3600_000L;

    private static volatile Stage stage = Stage.IDLE;
    private static volatile boolean gaveUp;
    private static volatile String why = "";
    private static volatile Map<String, String> texts = new HashMap<>();

    public static Stage stage() { return stage; }
    public static boolean busy() { return stage == Stage.SENDING || stage == Stage.WAITING || stage == Stage.RUNNING; }
    static String why() { return why; }
    /** a sentence's number to its translation */
    static Map<String, String> texts() { return texts; }

    /** the place to use now, null: none */
    static Route next(Context c) {
        return route(c).next(BigTrMode.there(), BigTrMode.usable(), KaggleKey.stored(c) && KaggleKey.key(c) != null);
    }

    /** a run is, or may still be, going on over there: nothing else is started beside it */
    static boolean mayRun(Context c) {
        SharedPreferences p = prefs(c);
        return busy() || p.contains(JOB) && !p.getBoolean(OVER, false) && sinceMs(c) < KaggleBatch.QUEUE_MS + (p.getInt(MIN, 0) + 10) * 60_000L;
    }

    /** the user said once that kept sentences may leave the phone */
    static boolean allowed(Context c) { return c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getBoolean(ALLOWED, false); }

    static void allow(Context c) { c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putBoolean(ALLOWED, true).apply(); }

    /** the user's option */
    static Route route(Context c) { return Route.of(c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(ROUTE, null)); }

    static void route(Context c, Route r) { c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putString(ROUTE, r.name()).apply(); }

    static long sinceMs(Context c) { return System.currentTimeMillis() - prefs(c).getLong(AT, System.currentTimeMillis()); }

    /** a run was put within the last day and its translations are not taken yet */
    public static boolean kept(Context c) {
        return prefs(c).contains(JOB) && System.currentTimeMillis() - prefs(c).getLong(AT, 0) < KEPT_MS;
    }

    static String id(TalkHistoryStore.Entry e) { return "t" + e.row.time + (e.row.mine ? "m" : "p") + "-" + e.row.to; }

    /** the kept rows a large model can translate again */
    static List<TalkHistoryStore.Entry> fit(List<TalkHistoryStore.Entry> all) {
        List<String> langs = Arrays.asList("ja", "ne", "vi");
        List<TalkHistoryStore.Entry> out = new ArrayList<>();
        for (TalkHistoryStore.Entry e : all)
            if (!e.photo && e.row.source != null && !e.row.source.trim().isEmpty() && e.row.source.length() <= 500
                    && langs.contains(e.row.from) && langs.contains(e.row.to) && !e.row.from.equals(e.row.to)) out.add(e);
        return out;
    }

    /** the kept sentences for the way out and back; {@code only}: these, null: all */
    static List<Ruled.Row> ruled(List<TalkHistoryStore.Entry> from, Set<String> only) {
        List<Ruled.Row> out = new ArrayList<>();
        for (TalkHistoryStore.Entry e : from)
            if (e.row.text != null && (only == null || only.contains(id(e)))) out.add(new Ruled.Row(id(e), e.row.from, e.row.to, e.row.source.trim(), e.row.text));
        return out;
    }

    /** main thread: the model is ready; what was said while it was prepared is translated again by it, in the gaps of the
     *  conversation. The new translations are shown beside the old ones and taken by the user only. */
    static void later(Context app, long tapped, long ready) {
        if (!TalkHistory.on(app)) return;
        TalkHistory.read(app, 200, read -> {
            List<TalkHistoryStore.Entry> meant = new ArrayList<>();
            for (TalkHistoryStore.Entry e : fit(read.entries)) if (Later.meant(e.row.time, tapped, ready)) meant.add(e);
            List<Ruled.Row> rows = ruled(meant.subList(Math.max(0, meant.size() - Later.MAX), meant.size()), null);
            if (rows.isEmpty() || route(app) == Route.KAGGLE) return;
            //a run that is going on, or translations not looked at yet, are not thrown away for this
            if (stage == Stage.DONE || kept(app) || mayRun(app)) { note(app, "準備中の " + rows.size() + " 文: 前の回が残っているので始めない"); return; }
            if (!allowed(app)) {
                tell(app, "準備中の " + rows.size() + " 文を訳し直せます", "押すと、文を選んで始められます");
                return;
            }
            note(app, "準備中の " + rows.size() + " 文を、会話の合間に訳し直す");
            start(app, rows, true);
        });
    }

    private static void tell(Context app, String title, String text) {
        KeepService.tellState(app, title, text, PendingIntent.getActivity(app, 71, new Intent(app, RetranslateActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
    }

    static void start(Context context, List<Ruled.Row> rows) { start(context, rows, false); }

    /** {@code gaps}: begun by the app, not by a tap: only on the model that is there, behind the conversation, and silent when nothing better came */
    private static void start(Context context, List<Ruled.Row> rows, boolean gaps) {
        if (busy()) return;
        final Context app = context.getApplicationContext();
        begin(Stage.SENDING);
        forget(app);
        new Thread(() -> {
            Map<String, String> got = new HashMap<>();
            String reason = "いまは使える先がありません";
            boolean later = false;
            Map<String, String> ready = new HashMap<>();
            Ruled.Rules rules = rules(app);
            List<KaggleBatch.Item> items = new ArrayList<>();
            try {
                if (rules == null) { end(app, Stage.FAILED, NOT_READY); return; }
                items = Ruled.ask(rows, rules, ready);
                //one place after the other, never both: the second one only after the first is over
                for (Route r, before = null; (r = next(app)) != null && r != before && !gaveUp; before = r) {
                    if (gaps && r != Route.COLAB) break;
                    List<KaggleBatch.Item> left = new ArrayList<>();
                    for (KaggleBatch.Item i : items) if (!got.containsKey(i.id)) left.add(i);
                    if (left.isEmpty()) break;
                    if (r == Route.COLAB) reason = started(app, left, got, gaps);
                    else {
                        KaggleBatch.Result k = batch(app, left);
                        got.putAll(k.texts);
                        reason = k.failure == null ? "" : k.failure;
                        later = k.later;
                    }
                    note(app, r + ": " + got.size() + " / " + items.size() + " 文" + (reason.isEmpty() ? "" : "、" + reason));
                }
            } catch (Exception e) {
                reason = "続けられませんでした（" + e.getClass().getSimpleName() + "）";
            }
            if (reason.isEmpty() && got.size() < items.size()) reason = (items.size() - got.size()) + " 文は訳が来なかったので、いまの訳のままにします";
            if (items.isEmpty()) reason = ready.isEmpty() ? NOT_READY : "";
            taken(app, rows, rules, got, ready, got.size() == items.size() && !items.isEmpty() ? "" : reason, later);
            if (!gaps) return;
            int n = 0;
            for (Ruled.Row r : rows) if (texts.containsKey(r.id) && !texts.get(r.id).equals(r.shown.trim())) n++;
            note(app, "準備中の文: 違う訳 " + n + " 文");
            if (n == 0) begin(Stage.IDLE);
            else tell(app, "準備中の " + n + " 文の新しい訳が届きました", "押すと、いまの訳と比べて替えられます");
        }, "retranslate").start();
    }

    private static final String NOT_READY = "スマホの中のモデルが開いていません。会話の画面を一度開いてから、もう一度押してください";

    /** the app's own rules, before and after the model; null: the models are not open yet */
    private static Ruled.Rules rules(Context app) {
        final Translator t = app instanceof Global ? ((Global) app).getTranslator() : null;
        return t == null ? null : (row, model) -> t.throughRules(row.source, row.src, row.tgt, (src, tgt, text, conversation) -> model.apply(text));
    }

    /** the answers through the rules, then shown; a sentence whose answer the checks threw away keeps its translation */
    private static void taken(Context app, List<Ruled.Row> rows, Ruled.Rules rules, Map<String, String> answers, Map<String, String> ready, String reason, boolean later) {
        Map<String, String> done = new HashMap<>(ready);
        if (rules != null) done.putAll(Ruled.take(rows, rules, answers));
        int answered = 0;
        for (Ruled.Row r : rows) if (ready.containsKey(r.id) || answers.containsKey(r.id + "-0")) answered++;
        note(app, "規則を通した訳 " + done.size() + " / " + answered + " 文");
        if (answered > done.size()) reason = (reason.isEmpty() ? "" : reason + "。") + (answered - done.size()) + " 文は、アプリの確かめを通らなかったので、いまの訳のままにします";
        if (!later && answers.isEmpty()) forget(app);
        texts = done;
        end(app, done.isEmpty() ? Stage.FAILED : Stage.DONE, reason);
    }

    /** one by one to the model that is already there; @return why it stopped before the end, "" when it did not */
    private static String started(Context app, List<KaggleBatch.Item> items, Map<String, String> got, boolean gaps) {
        stage = Stage.RUNNING;
        int missed = 0;
        for (KaggleBatch.Item i : items) {
            while (gaps && !gaveUp && BigTrMode.usable() && !BigTrMode.gap()) android.os.SystemClock.sleep(300);
            if (gaveUp) return "途中でやめました";
            String t = BigTrMode.complete(app, i.src, i.tgt, i.text);
            if (t != null && !t.trim().isEmpty()) got.put(i.id, t.trim());
            else if (!BigTrMode.usable()) return "返事が来なくなりました";
            else missed++;
        }
        return missed == 0 ? "" : missed + " 文は訳が来ませんでした";
    }

    private static final String MODEL = "later_model";

    /** the model that translates the history again on Kaggle: the user's choice */
    static Catalog.One model(Context context) { return Catalog.of(Catalog.LATER, context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(MODEL, null)); }

    static void model(Context context, String id) { context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putString(MODEL, id).apply(); }

    private static KaggleBatch.Result batch(Context app, List<KaggleBatch.Item> items) throws Exception {
        stage = Stage.SENDING;
        KaggleBatch.Result r = new KaggleBatch.Result();
        String key = KaggleKey.key(app), user = KaggleKey.user(app), template;
        if (key == null) { r.failure = "鍵を読めません。入れ直してください"; return r; }
        try (InputStream in = app.getAssets().open("bigtr_kaggle_batch.py")) { template = new String(KaggleHttp.all(in), StandardCharsets.UTF_8); }
        int min = KaggleBatch.minutes(items.size());
        String model = model(app).id;
        String job = "a" + Long.toString(new java.security.SecureRandom().nextLong() >>> 1, 36);
        String body = KaggleBatch.body(template, user, KaggleBatch.lines(items, model, i -> BigTrMode.hints(app, i.src, i.tgt, i.text)), model, model(app).ref, min, job);
        note(app, "送る " + items.size() + " 文、モデル " + model + "、上限 " + min + " 分、番号 " + job);
        //kept before the put: an answer lost on the way back does not lose a run that is there
        prefs(app).edit().putString(JOB, job).putInt(MIN, min).putLong(AT, System.currentTimeMillis()).commit();
        r.failure = KaggleBatch.put(KaggleHttp::call, user, key, body);
        if (r.failure != null) {
            forget(app);
            if (r.failure.contains("（401")) {   //the key is refused: it is asked for again
                KaggleKey.forget(app);
                r.failure = "鍵が正しくありません。もう一度設定してください";
            }
            return r;
        }
        stage = Stage.WAITING;
        return fetch(app, user, key);
    }

    /** goes on with the run put before the app was closed */
    static void resume(Context context, List<Ruled.Row> rows) {
        final Context app = context.getApplicationContext();
        if (busy() || stage == Stage.DONE || !kept(app)) return;
        begin(Stage.WAITING);
        new Thread(() -> {
            try {
                String key = KaggleKey.key(app);
                if (key == null) { end(app, Stage.FAILED, "鍵を読めません。入れ直してください"); return; }
                Ruled.Rules rules = rules(app);
                if (rules == null) { end(app, Stage.FAILED, NOT_READY); return; }
                KaggleBatch.Result r = fetch(app, KaggleKey.user(app), key);
                taken(app, rows, rules, r.texts, new HashMap<>(), r.failure == null ? "" : r.failure, r.later);
            } catch (RuntimeException e) {
                end(app, Stage.FAILED, "続けられませんでした（" + e.getClass().getSimpleName() + "）");
            }
        }, "retranslate").start();
    }

    static void stopWaiting() { gaveUp = true; }

    /** the translations were taken, or are not wanted */
    static void finish(Context c) {
        if (busy()) return;
        forget(c);
        begin(Stage.IDLE);
    }

    private static KaggleBatch.Result fetch(Context app, String user, String key) {
        int min = prefs(app).getInt(MIN, KaggleBatch.MAX_MIN);
        KaggleBatch.Result r = KaggleBatch.fetch(KaggleHttp::call, new KaggleJob.Clock() {
            @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }
            @Override public boolean sleep(long ms) {
                for (long left = ms; left > 0 && !gaveUp; left -= 500) android.os.SystemClock.sleep(500);
                return !gaveUp;
            }
        }, user, key, prefs(app).getString(JOB, ""), (min + 30) * 60_000L, st -> {
            stage = st.contains("RUNNING") ? Stage.RUNNING : stage == Stage.RUNNING ? stage : Stage.WAITING;
            note(app, "状態 " + st);
        });
        note(app, "段 " + r.stage + "、訳 " + r.texts.size() + " 文、" + r.ms / 1000 + " 秒");
        if (r.refused) KaggleKey.forget(app);
        if (!r.later) prefs(app).edit().putBoolean(OVER, true).commit();
        return r;
    }

    private static void begin(Stage s) {
        gaveUp = false;
        texts = new HashMap<>();
        why = "";
        stage = s;
    }

    private static void end(Context app, Stage s, String reason) {
        if (!reason.isEmpty()) note(app, reason);
        why = reason;
        stage = s;
    }

    private static void forget(Context c) { prefs(c).edit().clear().commit(); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static void note(Context app, String s) { KeepLog.get(app).add("まとめ訳: " + s); }
}
