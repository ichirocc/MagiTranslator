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

import nie.translator.rtranslator.bigtr.BigTr;
import nie.translator.rtranslator.bigtr.Mode;
import nie.translator.rtranslator.jane.PlamoTranslator;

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
    private static String phaseLogged = "";

    /** at the app's start: the switch is not kept (starting the app alone connects nothing) */
    public static void atStart(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(KEY, false).apply();
        PlamoTranslator.remote = null;
    }

    /** the user's tap on the switch */
    public static void switched(Context context, boolean on) {
        final Context app = context.getApplicationContext();
        if (on) {
            mode.switchedOn();
            prepareOnTap = true;   //the tap is the user's word for the model they chose before
            PlamoTranslator.remote = (src, tgt, text, conversation) -> complete(app, src, tgt, text);
            watch(app);
        } else {
            PlamoTranslator.remote = null;
            final boolean tell = mode.switchedOff();
            final BigTr c = client();
            if (tell && c != null) {
                needsRun = true;
                new Thread(() -> {
                    c.command("stop", null, true);
                    //the machine is given back a few seconds after the stop: the log says when it stopped answering
                    long t0 = SystemClock.elapsedRealtime();
                    for (int i = 0; i < 12 && needsRun && mode.state() == Mode.State.OFF; i++) {
                        SystemClock.sleep(5_000);
                        boolean answers = false;
                        try { answers = c.refresh(Mode.PROBE_WAIT_MS) != null; } catch (RuntimeException e) { /*no answer*/ }
                        long s = (SystemClock.elapsedRealtime() - t0) / 1000;
                        if (!answers) { Log.i(TAG, "after stop: no answer from " + s + " s"); return; }
                        if (i == 11) Log.w(TAG, "after stop: still answers at " + s + " s");
                    }
                }, "bigtr-stop").start();
            }
        }
        Log.i(TAG, "switch " + (on ? "on" : "off"));
        changed();
    }

    /** the model the user chose last (its id), null: none yet */
    public static String chosen(Context context) {
        return context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).getString(MODEL_KEY, null);
    }

    /** the user tapped a model in the list: kept for the next time, and not prepared a second time by the watcher */
    static void chose(Context context, String id) {
        context.getSharedPreferences("bigtr_keeper", Context.MODE_PRIVATE).edit().putString(MODEL_KEY, id).apply();
        prepareOnTap = false;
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
                    Log.i(TAG, "state " + before + " -> " + now);
                    before = now;
                    if (now != Mode.State.PREPARING) tell(app, label);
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
        mode.health(h);
        if (h == null) return;
        String phase = h.phase + (h.errorKind != null ? " " + h.errorKind : "");
        if (!phase.equals(phaseLogged)) { phaseLogged = phase; Log.i(TAG, "phase " + phase + (h.progress >= 0 ? " " + h.progress + "%" : "")); }
        if ("idle".equals(h.phase) && prepareOnTap) {
            prepareOnTap = false;
            String model = chosen(app);
            if (model == null) return;   //never chosen: nothing is prepared until the user picks one in the list
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("model", model);
            Map<String, Object> r = c.command("prepare", args, true);
            Log.i(TAG, "prepare (the model chosen before): " + (r == null ? "no answer" : r.get("error") != null ? r.get("error") : r.get("state")));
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

    private static String complete(Context app, String src, String tgt, String text) {
        long t0 = SystemClock.elapsedRealtime();
        lastHeard = t0;
        if (!mode.maySend()) return null;
        BigTr c = client();
        if (c == null) {
            mode.sent(false, "no_bridge", t0);
            return null;
        }
        if (c.health() == null) c.refresh();
        BigTr.Outcome o = c.translate(BigTr.newId("u"), src, tgt, text, null, null, null);
        long t1 = SystemClock.elapsedRealtime();
        mode.sent(o.remote(), o.reason, t1);
        if (o.remote()) lastPing = t1;   //a translation counts as use on the other side
        Log.i(TAG, src + "->" + tgt + " " + BigTr.chars(text) + " chars: " + (o.remote() ? "remote model=" + o.model : "own (" + o.reason + ")")
                + " in " + (t1 - t0) + " ms; " + c.counts());
        return o.text;
    }
}
