package nie.translator.rtranslator.bigtr;

/**
 * The high-accuracy mode as the user sees it: off, being prepared, usable, not usable for now, ended. Plain Java, the
 * clock is passed in. It decides when a sentence may be sent, when to stop sending (two failures in a row), when to
 * ask again (three times, ten seconds apart) and when the mode is over (no answer, stopped, another machine); it sends
 * nothing itself. The words shown name no server, notebook or machine.
 */
public final class Mode {
    public enum State { OFF, PREPARING, READY, UNAVAILABLE, ENDED }

    public static final int FAILS_TO_STOP = 2;
    public static final int PROBES = 3;
    /** from this many minutes before the end the user is offered more time */
    public static final int SOON_MIN = 5;
    public static final long PROBE_EVERY_MS = 10_000, PROBE_WAIT_MS = 3_000;

    private State state = State.OFF;
    private String boot;
    private int fails, probesLeft, progress = -1, etaS = -1;
    private boolean noRoom, again;
    private double room = -1;
    private int anew;
    static final int ANEW_MAX = 2;

    /** true once after the other side began anew during a preparation: the user's model has to be asked for again */
    public synchronized boolean takeAgain() {
        boolean a = again;
        again = false;
        return a;
    }
    private long nextProbeAt, stopAt, idleStopAt;
    private String errorKind, phase = "", ended;

    /** idle, install, download, load, selftest, ready, error as told last; "": nothing told since the switch */
    public synchronized String phase() { return phase; }

    public synchronized int progress() { return progress; }

    /** seconds until the model is ready, as a guess; -1: not told */
    public synchronized int etaS() { return etaS; }

    /** the other side has told that no memory for a large model was given */
    public synchronized boolean noRoom() { return noRoom; }

    /** the memory for a large model, in GB; -1: not told */
    public synchronized double room() { return room; }

    /** why the mode is over: idle, max (the limit), user, stopped (not told why), other (another machine), silent */
    public synchronized String ended() { return ended; }

    public synchronized State state() { return state; }

    /** the user's tap on the switch: on */
    public synchronized void switchedOn() {
        state = State.PREPARING;
        boot = null;
        fails = anew = 0;
        again = false;
        room = -1;
        progress = -1;
        errorKind = null;
        phase = "";
        etaS = -1;
        noRoom = false;
        ended = null;
        stopAt = idleStopAt = 0;
    }

    /** the user's tap on the switch: off; true when the other side was reached before and is told to stop */
    public synchronized boolean switchedOff() {
        boolean tell = boot != null && state != State.OFF && state != State.ENDED;
        state = State.OFF;
        boot = null;
        return tell;
    }

    /** an answer to /health while the mode is on and not broken (null: none, nothing changes) */
    public synchronized void health(BigTr.Health h) {
        if (h == null || state == State.OFF || state == State.ENDED || state == State.UNAVAILABLE) return;
        if (boot != null && h.boot != null && !boot.equals(h.boot)) {   //begun anew over there: what was known is gone
            if (state != State.PREPARING || anew >= ANEW_MAX || "stopped".equals(h.phase)) {
                end("other");
                return;
            }
            anew++;   //only the preparation is lost: it goes on with the new one
            again = true;
        }
        if (h.boot != null) boot = h.boot;
        take(h);
        if ("stopped".equals(h.phase)) end(h.why == null ? "stopped" : h.why);
        else state = h.ready ? State.READY : State.PREPARING;
    }

    private void take(BigTr.Health h) {
        progress = h.progress;
        errorKind = h.errorKind;
        phase = h.step != null && ("download".equals(h.phase) || "load".equals(h.phase)) ? h.step : h.phase;
        etaS = h.etaS;
        noRoom = h.gpuGb == 0;
        if (h.gpuGb >= 0) room = h.gpuGb;
        stopAt = h.stopAt;
        idleStopAt = h.idleStopAt;
    }

    private void end(String why) {
        ended = why;
        state = State.ENDED;
        boot = null;
    }

    /** whether a sentence goes to the other side now */
    public synchronized boolean maySend() { return state == State.READY; }

    /** after a sentence: translated there, or why not (BigTr.Outcome.reason) */
    public synchronized void sent(boolean translatedThere, String reason, long now) {
        if (state != State.READY) return;
        if (translatedThere) { fails = 0; return; }
        //a sentence the other side refuses for itself (too long, a language it has not) says nothing about the line
        if (!"timeout".equals(reason) && !"internal".equals(reason) && !"bad_answer".equals(reason) && !"no_bridge".equals(reason)
                && !"not_ready".equals(reason)) return;
        if (++fails < FAILS_TO_STOP) return;
        state = State.UNAVAILABLE;
        probesLeft = PROBES;
        nextProbeAt = now;
    }

    /** whether /health is to be asked now because sending was stopped */
    public synchronized boolean probeDue(long now) { return state == State.UNAVAILABLE && now >= nextProbeAt; }

    /** the answer to that /health (null: none) */
    public synchronized void probed(BigTr.Health h, long now) {
        if (state != State.UNAVAILABLE) return;
        if (h != null && boot != null && boot.equals(h.boot) && h.ready) {
            take(h);
            state = State.READY;
            fails = 0;
            return;
        }
        if (h != null && "stopped".equals(h.phase)) { end(h.why == null ? "stopped" : h.why); return; }
        if (h != null && boot != null && h.boot != null && !boot.equals(h.boot)) { end("other"); return; }
        if (--probesLeft <= 0) { end("silent"); return; }
        nextProbeAt = now + PROBE_EVERY_MS;
    }

    /** minutes left until the other side stops by itself, -1: not known */
    public synchronized int minutesLeft(long epochSeconds) {
        long at = stopAt > 0 && idleStopAt > 0 ? Math.min(stopAt, idleStopAt) : Math.max(stopAt, idleStopAt);
        return at <= 0 ? -1 : (int) Math.max(0, (at - epochSeconds) / 60);
    }

    /** why the preparation failed, null: it did not; download: try again with the switch, the others: choose another model */
    public synchronized String errorKind() { return state == State.PREPARING ? errorKind : null; }

    /** what the user reads beside the switch; empty when off */
    public synchronized String label(long epochSeconds) {
        switch (state) {
            case PREPARING:
                if (errorKind != null) return "いまは使えません（" + ("download".equals(errorKind) ? "モデルを受け取れませんでした"
                        : "oom".equals(errorKind) ? "このモデルは大きすぎて動きません" : "このモデルは動きませんでした") + "）";
                return "高精度の訳を準備中" + (progress >= 0 ? " " + progress + "%" : "");
            case READY: {
                int left = minutesLeft(epochSeconds);
                return left < 0 ? "使えます" : left <= SOON_MIN ? "あと " + left + " 分で終わります" : "使えます。あと " + left + " 分";
            }
            case UNAVAILABLE: return "いまは使えません（端末内で訳しています）";
            case ENDED: return "高精度の訳を終わりました";
            default: return "";
        }
    }
}
