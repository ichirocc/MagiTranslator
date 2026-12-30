package nie.translator.rtranslator.bigtr.keeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.preference.PreferenceManager;

import java.util.LinkedHashMap;
import java.util.Map;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.bigtr.Ahead;
import nie.translator.rtranslator.bigtr.BigTr;
import nie.translator.rtranslator.bigtr.Guide;
import nie.translator.rtranslator.bigtr.Later;
import nie.translator.rtranslator.bigtr.Mode;
import nie.translator.rtranslator.bigtr.Said;
import nie.translator.rtranslator.bigtr.Where;
import nie.translator.rtranslator.jane.PlamoTranslator;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * High-accuracy mode (setting bigTr, off by default and off again at every start of the app): sentences go to the
 * large model the user started in the kept page, and to the phone's own model whenever that gives nothing in time.
 * The states and what is shown are bigtr.Mode's; this class carries them out: one watcher thread asks for the state
 * while the mode is on, the translation path asks {@link Mode#maySend}. Nothing is fetched or started without the
 * user's tap (the switch, or a model in the list). The log gets counts and reasons only, never a sentence.
 */
public final class BigTrMode {
    private BigTrMode() {}

    public static final String KEY = "bigTr";
    /** the model the user chose last (its id); none: nothing is prepared until they choose */
    static final String MODEL_KEY = "bigTrModel";
    private static final String TAG = "bigtr";
    private static final long WATCH_EVERY_MS = 2_000, READY_EVERY_MS = 20_000;

    private static final Mode mode = new Mode();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BigTr client;
    private static Bridge clientBridge;
    private static Thread watcher;
    private static volatile boolean prepareOnTap;
    private static volatile Runnable onChange;
    private static volatile long lastHeard, lastPing, lastHealth;
    /** the other side was stopped (by the switch, or it ended): its page still answers "stopped" until the user runs the
     *  cell again, so nothing counts as connected before an answer that is not "stopped" */
    private static volatile boolean needsRun;
    /** no answer since, while the page is there; 0: it answers */
    private static long silentSince;
    private static final long SILENT_MS = 60_000;
    private static String phaseLogged = "";
    private static volatile long phaseAt;
    /** why the model chosen last was not taken, null: it was; askedAt: sent, and not told back by the state yet */
    private static volatile String refused;
    private static volatile long askedAt;
    /** after the end by the user: what became of the machine; null: nothing to say */
    private static volatile String afterStop;
    private static final String LOOK = "下の「ページで、終わったか確かめる」を開き、つながったままなら、メニューの「ランタイム」から「接続を解除してランタイムを削除」を選んでください";
    /** told to stop, and its machine may still be there */
    private static volatile boolean leaving;
    /** how many sentences the large model and the phone translated since the start, and the waits for the former */
    private static int there, here;
    private static String lastReason;
    /** times a sentence stayed on the phone because the large model was not usable when it came, and the reason noted last */
    private static int waited;
    private static String waitedWhy;
    private static final int STAYED_EVERY = 20;
    private static final java.util.ArrayDeque<Long> times = new java.util.ArrayDeque<>();

    /** at the app's start: the switch is not kept (starting the app alone connects nothing) */
    public static void atStart(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(KEY, false).apply();
        PlamoTranslator.remote = null;
    }

    /** the user's tap on the switch */
    public static void switched(Context context, boolean on) {
        final Context app = context.getApplicationContext();
        if (on) {
            Keeper.begin(app);
            mode.switchedOn();
            refused = afterStop = null;
            askedAt = phaseAt = silentSince = 0;
            phaseLogged = "";
            synchronized (times) {
                there = here = waited = 0;
                lastReason = waitedWhy = null;
                times.clear();
            }
            tapped = System.currentTimeMillis();
            prepareOnTap = true;   //the tap is the user's word for the model they chose before
            appContext = app;
            where = where(app);
            ahead.clear();
            said.clear();
            PlamoTranslator.remote = (src, tgt, text, conversation) -> live(app, src, tgt, text);
            watch(app);
        } else {
            PlamoTranslator.remote = null;
            final boolean tell = mode.switchedOff();
            final BigTr c = client();
            if (tell && c != null) {
                needsRun = leaving = true;
                afterStop = "使っていた割り当てを返しています";
                new Thread(() -> {
                    try {
                    c.command("stop", null, true);
                    //the machine is given back a few seconds after the stop: the log says when it stopped answering
                    long t0 = SystemClock.elapsedRealtime();
                    String release = null;
                    int silent = 0;
                    for (int i = 0; i < 12 && needsRun && mode.state() == Mode.State.OFF; i++) {
                        SystemClock.sleep(5_000);
                        BigTr.Health h = null;
                        try { h = c.refresh(Mode.PROBE_WAIT_MS); } catch (RuntimeException e) { /*no answer*/ }
                        long s = (SystemClock.elapsedRealtime() - t0) / 1000;
                        if (h != null && h.release != null && !h.release.equals(release)) {
                            release = h.release;
                            note(app, "終わる: " + s + " 秒、割り当てを返す頼みの返事 " + (release.length() <= 40 ? release : release.substring(0, 40)));
                        }
                        silent = h == null ? silent + 1 : 0;
                        if (silent == 3) {   //one answer that does not come may be a call that hangs
                            note(app, "終わる: " + s + " 秒、返事が続けて " + silent + " 回ありません");
                            after(("200".equals(release) ? "割り当てを返す頼みは受け付けられ、返事も無くなりました。念のため、" : "訳すのは止まりました。割り当てが返ったかどうかは、アプリからは分かりません。") + LOOK);
                            return;
                        }
                        if (i == 11) {
                            note(app, "終わる: " + s + " 秒たっても" + (h == null ? "はっきりしません" : "返事があります"));
                            after((h == null ? "割り当てが返ったかどうかは、アプリからは分かりません。" : "まだ返っていません。") + LOOK);
                        }
                    }
                    } finally { leaving = false; }
                }, "bigtr-stop").start();
            }
        }
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(KEY, on).apply();
        note(app, on ? "はじめる" : "終わる");
        changed();
    }

    /** counts, states and reasons only, never a sentence: the record the user can open and share */
    private static void note(Context app, String line) {
        KeepLog.get(app).add("訳: " + line);
    }

    private static void after(String text) {
        if (mode.state() == Mode.State.OFF) afterStop = text;
        changed();
    }

    /** one line on what became of the machine after the user ended the mode; null: nothing to say */
    static String afterStop() {
        return mode.state() == Mode.State.OFF ? afterStop : null;
    }

    /** what the screen shows now */
    public static Guide guide(Context context) {
        return Guide.of(now(context));
    }

    /** one line for the head of the app's record: where the mode stands and where the sentences went, never a sentence */
    public static String record(Context context) {
        return Guide.record(now(context));
    }

    private static Guide.Now now(Context context) {
        Guide.Now n = new Guide.Now();
        n.where = where(context);
        n.state = mode.state();
        n.waitsForUser = waitsForUser();
        n.runAgain = needsRun;
        Keeper keeper = Keeper.peek();
        n.smaller = keeper != null && keeper.page() == Keeper.Page.BIGTR;
        n.model = chosenName(context);
        n.phase = mode.phase();
        n.progress = mode.progress();
        n.etaS = mode.etaS();
        n.noRoom = mode.noRoom();
        n.room = mode.room();
        n.errorKind = mode.errorKind();
        n.refused = refused;
        long now = SystemClock.elapsedRealtime();
        n.asked = askedAt > 0 && now - askedAt < 15_000 || prepareOnTap && chosen(context) != null;
        n.ended = mode.ended();
        n.minutesInStep = phaseAt == 0 ? 0 : (int) ((now - phaseAt) / 60_000);
        n.minutesLeft = mode.minutesLeft(System.currentTimeMillis() / 1000);
        synchronized (times) {
            n.there = there;
            n.here = here;
            n.waited = waited;
            n.lastReason = lastReason;
            java.util.List<Long> t = new java.util.ArrayList<>(times);
            java.util.Collections.sort(t);
            n.middleMs = t.isEmpty() ? 0 : t.get(t.size() / 2);
        }
        return n;
    }

    /** the name of the model chosen last as the list gave it; its id when no name was kept */
    static String chosenName(Context context) {
        String id = chosen(context);
        return id == null ? null : context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(MODEL_KEY + "Name", id);
    }

    /** the user's tap: this model is fetched and read now */
    static void prepare(Context context, String id) {
        final Context app = context.getApplicationContext();
        refused = null;
        askedAt = SystemClock.elapsedRealtime();
        note(app, "モデル " + id + " の準備を頼む");
        if (preparing()) {   //another one is on its way: given up first (what it is doing now is finished there, then this one starts)
            note(app, "進んでいる準備をやめる");
            command("cancel", null, true, r -> ask(app, id));
        } else ask(app, id);
        changed();
    }

    private static void ask(final Context app, String id) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("model", id);
        command("prepare", args, true, r -> {
            refused = r == null ? "no_answer" : r.get("error") != null ? String.valueOf(r.get("error")) : null;
            if (refused != null) {
                askedAt = 0;
                note(app, "準備を始められない: " + refused);
            }
            changed();
        });
        changed();
    }

    /** the model the user chose last (its id), null: none yet */
    public static String chosen(Context context) {
        return context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(MODEL_KEY, null);
    }

    /** the user tapped a model in the list: kept for the next time, and not prepared a second time by the watcher */
    static void chose(Context context, String id, String name) {
        choseBefore(context, id, name);
        prepareOnTap = false;
    }

    /** chosen before the page answers: prepared once it does, when "はじめる" was tapped */
    static void choseBefore(Context context, String id, String name) {
        context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putString(MODEL_KEY, id).putString(MODEL_KEY + "Name", name).apply();
    }

    /** the page answers (the user signed in and ran the cell) */
    public static boolean connected() {
        return client() != null && !needsRun;
    }

    /** the page was stopped before: the cell has to be run once more */
    public static boolean runAgain() {
        return needsRun;
    }

    public static boolean on() {
        Mode.State s = mode.state();
        return s != Mode.State.OFF && s != Mode.State.ENDED;
    }

    /** on, or just told to stop: its machine is, or may be, there */
    static boolean there() { return on() || leaving; }

    /** the end is near: more time is offered */
    public static boolean endsSoon() {
        int left = mode.minutesLeft(System.currentTimeMillis() / 1000);
        return mode.state() == Mode.State.READY && left >= 0 && left <= Mode.SOON_MIN;
    }

    /** one command, off the main thread; the answer comes back on it (null: no answer, or not connected) */
    static void command(final String cmd, final Map<String, Object> args, final boolean byUser, final java.util.function.Consumer<Map<String, Object>> then) {
        new Thread(() -> {
            Map<String, Object> got = null;
            try {
                BigTr c = client();
                if (c != null) got = c.command(cmd, args, byUser);
                Object models = got == null ? null : got.get("models");
                Log.i(TAG, cmd + ": " + (c == null ? "not connected" : got == null ? "no answer" : got.get("error") != null ? "error " + got.get("error")
                        : models instanceof java.util.List ? ((java.util.List<?>) models).size() + " models" : "ok"));
            } catch (RuntimeException e) {
                Log.w(TAG, cmd + ": " + e);
            }
            final Map<String, Object> answer = got;
            lastHealth = 0;   //the state is asked again at once
            if (then != null) main.post(() -> then.accept(answer));
        }, "bigtr-cmd").start();
    }

    /** what the user reads beside the switch; empty when off */
    public static String label() {
        if (waitsForUser()) return WAITS;
        return mode.label(System.currentTimeMillis() / 1000);
    }

    static final String WAITS = "ログインと ▶ を待っています";

    /** switched on, and the page does not answer yet: only the user can go on (sign in, run the cell) in the page */
    public static boolean waitsForUser() {
        return mode.state() == Mode.State.PREPARING && !connected();
    }

    /** the settings screen shows the state while it is open (null: closed) */
    public static void onChange(Runnable r) {
        onChange = r;
    }

    private static void changed() {
        Runnable r = onChange;
        if (r != null) main.post(r);
    }

    private static synchronized BigTr client() {
        Keeper keeper = Keeper.peek();
        Bridge bridge = keeper == null ? null : keeper.bridge();
        if (bridge == null || !bridge.connected()) return null;
        if (client == null || clientBridge != bridge) {
            client = new BigTr(bridge);
            clientBridge = bridge;
        }
        return client;
    }

    private static synchronized void watch(final Context app) {
        if (watcher != null && watcher.isAlive()) return;
        watcher = new Thread(() -> {
            Mode.State before = mode.state();
            String shown = "";
            while (goesOn()) {
                try {
                    step(app);
                } catch (RuntimeException e) {
                    Log.w(TAG, "watch: " + e);
                }
                Mode.State now = mode.state();
                String label = label();
                if (now != before) {
                    note(app, "状態 " + before + " → " + now + (now == Mode.State.ENDED ? "（" + mode.ended() + "）" : ""));
                    before = now;
                    if (now != Mode.State.PREPARING) tell(app, label);
                    if (now == Mode.State.READY || now == Mode.State.ENDED) KeepService.tellState(app, guide(app).title, now == Mode.State.READY ? "会話を始めると、大きなモデルが訳します" : "いまはスマホの中のモデルで訳しています");
                }
                if (now == Mode.State.READY && tapped > 0) {
                    long from = tapped;
                    tapped = 0;
                    if (where != Where.PHONE) main.post(() -> Retranslate.later(app, from, System.currentTimeMillis()));
                }
                if (!label.equals(shown)) { shown = label; changed(); }
                SystemClock.sleep(WATCH_EVERY_MS);
            }
            if (mode.state() == Mode.State.ENDED) {   //over: the switch goes back to off, nothing more is sent
                needsRun = true;
                PlamoTranslator.remote = null;
                PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(KEY, false).apply();
                changed();
            }
        }, "bigtr-watch");
        watcher.start();
    }

    /** false: this watcher ends, and a tap on the switch from now on starts a new one (not relying on a thread about to end) */
    private static synchronized boolean goesOn() {
        if (mode.state() != Mode.State.OFF && mode.state() != Mode.State.ENDED) return true;
        watcher = null;
        return false;
    }

    private static void step(Context app) {
        long now = SystemClock.elapsedRealtime();
        BigTr c = client();
        Mode.State s = mode.state();
        if (s == Mode.State.UNAVAILABLE) {
            if (mode.probeDue(now)) mode.probed(c == null ? null : c.refresh(Mode.PROBE_WAIT_MS), SystemClock.elapsedRealtime());
            return;
        }
        if (c == null) return;   //the page is not there yet (the user signs in and runs the cell)
        if (s == Mode.State.READY && now - lastHealth < READY_EVERY_MS) { ping(app, c, now); return; }
        lastHealth = now;
        BigTr.Health h = c.refresh();
        if (needsRun) {
            if (h == null || "stopped".equals(h.phase)) return;   //the old run's answer: the user runs the cell again first
            needsRun = false;
        }
        if (h != null) silentSince = 0;
        else if (s == Mode.State.PREPARING) {
            if (silentSince == 0) silentSince = now;
            else if (now - silentSince >= SILENT_MS) {   //the page is there and nothing answers behind it: only running the cell again helps
                needsRun = true;
                silentSince = 0;
                note(app, "準備中に返事が " + SILENT_MS / 1000 + " 秒ありません。▶ の押し直しを待ちます");
                tell(app, "準備が止まりました。ページで ▶ をもう 1 度押してください");
            }
        }
        mode.health(h);
        if (h == null) return;
        if (mode.takeAgain()) {
            note(app, "つないだ先が始めからになりました。同じモデルをもう一度頼みます");
            askedAt = 0;
            prepareOnTap = true;
        }
        String phase = mode.phase() + (h.errorKind != null ? " " + h.errorKind : "");
        if (!phase.equals(phaseLogged)) { 
            long at = SystemClock.elapsedRealtime();
            note(app, "段 " + (phaseLogged.isEmpty() || phaseAt == 0 ? "" : phaseLogged + "（" + (at - phaseAt) / 1000 + " 秒）→ ") + phase);
            phaseLogged = phase;
            if (h.errorKind != null) KeepService.tellState(app, "準備できませんでした", "開くと、次にすることが出ます");
            phaseAt = at;
        }
        if ("idle".equals(h.phase) && prepareOnTap) {
            prepareOnTap = false;
            String model = chosen(app);
            if (model == null) return;   //never chosen: nothing is prepared until the user picks one in the list
            prepare(app, model);   //their tap on "はじめる" stands for it
        }
    }

    private static void ping(Context app, BigTr c, long now) {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (!BigTr.pingDue(now, lastHeard, lastPing, pm != null && pm.isInteractive())) return;
        lastPing = now;
        c.command("ping", null, false);
    }

    private static void tell(final Context app, final String text) {
        if (text.isEmpty()) return;
        main.post(() -> Toast.makeText(app, text, Toast.LENGTH_LONG).show());
    }

    /** one sentence more; {@code reason}: why it stayed on the phone, null: it did not */
    private static void count(String reason, long ms) {
        synchronized (times) {
            lastReason = reason;
            if (reason != null) { here++; return; }
            there++;
            times.addLast(ms);
            if (times.size() > 50) times.removeFirst();
        }
    }

    /** a sentence came while the large model was not usable: the record says why, once for each reason and at every 20th time */
    private static void stayed(Context app) {
        try {
            String why = Guide.stays(now(app));
            int n;
            synchronized (times) {
                n = ++waited;
                if (why.equals(waitedWhy) && n % STAYED_EVERY != 0) return;
                waitedWhy = why;
            }
            note(app, "スマホの中で訳す（" + why + "）" + n + " 回目");
        } catch (RuntimeException e) {   //the record never stops a translation
            Log.w(TAG, "stayed: " + e);
        }
    }

    /** the chosen model is being fetched, read or tried now */
    static boolean preparing() {
        String p = mode.phase();
        return mode.state() == Mode.State.PREPARING && ("install".equals(p) || "download".equals(p) || "load".equals(p) || "selftest".equals(p));
    }

    /** the model the user started is ready: kept sentences can go there too, one by one */
    static boolean usable() { return mode.maySend() && client() != null; }

    /** the option: where a conversation's sentences go */
    private static final String WHERE = "where";
    private static volatile Where where = Where.SERVER;
    private static volatile Context appContext;
    private static final Ahead ahead = new Ahead();
    /** what it translated of this conversation just before */
    private static final Said said = new Said();
    /** the user's tap on the switch (wall clock), 0: what was said since is taken care of */
    private static volatile long tapped;
    /** sentences of the conversation being asked for now, and when the last one was */
    private static final java.util.concurrent.atomic.AtomicInteger liveNow = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile long lastLive;

    /** the conversation leaves room for a kept sentence */
    static boolean gap() { return Later.gap(SystemClock.elapsedRealtime(), liveNow.get(), lastLive); }

    /** a sentence of the conversation: kept ones wait for it */
    private static String asked(Context app, String src, String tgt, String text) {
        liveNow.incrementAndGet();
        try {
            String out = complete(app, src, tgt, text, said.rows(src, tgt, SystemClock.elapsedRealtime()));
            if (out != null) said.add(src, tgt, text, out.trim(), SystemClock.elapsedRealtime());
            return out;
        }
        finally { lastLive = SystemClock.elapsedRealtime(); liveNow.decrementAndGet(); }
    }
    /** the sentence being translated goes there (set when its turn comes) */
    private static volatile boolean turn;

    static Where where(Context c) { return Where.of(c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(WHERE, null)); }

    /** takes effect from the next sentence, also in the middle of a conversation */
    static void where(Context c, Where w) {
        c.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putString(WHERE, w.name()).apply();
        where = w;
        note(c.getApplicationContext(), "会話中の訳: " + w.name());
    }

    /** a sentence's turn has come; true: the large model is asked for it, the phone's own only when it gives nothing */
    public static boolean turn(long waitedMs, int behind) {
        if (PlamoTranslator.remote == null) return turn = false;
        turn = where.now(waitedMs, behind);
        return turn && usable();
    }

    /** a sentence was just said while {@code before} others are not finished: is it asked there at once? */
    public static boolean early(int before) {
        return PlamoTranslator.remote != null && where.early(before) && usable();
    }

    /** the large model's answer for a sentence still waiting, kept for its turn; null: none */
    public static String askEarly(String src, String tgt, String text) {
        final Context app = appContext;
        if (app == null || !usable()) return null;
        return ahead.get(src, tgt, text, SystemClock.elapsedRealtime(), WAIT_MS, () -> asked(app, src, tgt, text));
    }

    private static final long WAIT_MS = BigTr.MOST_WAIT_MS + 3_000, WAIT_CLOGGED_MS = 4_000;

    /** one sentence of the conversation; null: the phone's own model translates it */
    private static String live(Context app, String src, String tgt, String text) {
        long now = SystemClock.elapsedRealtime();
        Where w = where;
        if (w == Where.PHONE) return null;
        lastHeard = now;   //the model is kept while people talk, also when only the clogged sentences go there
        if (!turn && !ahead.has(src, tgt, text, now)) return null;
        if (!mode.maySend()) { stayed(app); return null; }
        return ahead.get(src, tgt, text, now, w == Where.BOTH ? WAIT_CLOGGED_MS : WAIT_MS, () -> asked(app, src, tgt, text));
    }

    /** the words of the app's own lists that go with a sentence; null while the phone's models are not open */
    static java.util.List<String[]> hints(Context c, String src, String tgt, String text) {
        final Context app = c.getApplicationContext();
        Translator t = app instanceof Global ? ((Global) app).getTranslator() : null;
        return t == null ? null : t.sharedHints(src, tgt, text);
    }

    /** a kept sentence, by itself; null: nothing came back */
    static String complete(Context app, String src, String tgt, String text) { return complete(app, src, tgt, text, null); }

    private static String complete(Context app, String src, String tgt, String text, java.util.List<Map<String, Object>> before) {
        long t0 = SystemClock.elapsedRealtime();
        lastHeard = t0;
        if (!mode.maySend()) {
            stayed(app);
            return null;
        }
        BigTr c = client();
        if (c == null) {
            mode.sent(false, "no_bridge", t0);
            count("no_bridge", 0);
            return null;
        }
        if (c.health() == null) c.refresh();
        java.util.List<String[]> words = c.health() != null && c.health().caps.contains("glossary") ? hints(app, src, tgt, text) : null;
        BigTr.Outcome o = c.translate(BigTr.newId("u"), src, tgt, text, words, before, null);
        long t1 = SystemClock.elapsedRealtime();
        mode.sent(o.remote(), o.reason, t1);
        count(o.remote() ? null : o.reason, t1 - t0);
        note(app, src + "→" + tgt + " " + BigTr.chars(text) + " 字 " + (o.remote() ? "" : "スマホの中で（" + o.reason + "）") + (t1 - t0) + " ms" + (o.used.contains("history") ? "、前の文つき" : "") + (o.used.contains("glossary") ? "、手がかり " + words.size() + " 語" : ""));
        if (o.remote()) lastPing = t1;   //a translation counts as use on the other side
        Log.i(TAG, src + "->" + tgt + " " + BigTr.chars(text) + " chars: " + (o.remote() ? "remote model=" + o.model : "own (" + o.reason + ")")
                + " in " + (t1 - t0) + " ms; " + c.counts());
        return o.text;
    }
}
