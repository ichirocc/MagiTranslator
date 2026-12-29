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
    public static final long PROBE_EVERY_MS = 10_000, PROBE_WAIT_MS = 3_000;

    private State state = State.OFF;
    private String boot;
    private int fails, probesLeft, progress = -1;
    private long nextProbeAt, stopAt, idleStopAt;
    private String errorKind;

    public synchronized State state() { return state; }

    /** the user's tap on the switch: on */
    public synchronized void switchedOn() {
        state = State.PREPARING;
        boot = null;
        fails = 0;
        progress = -1;
        errorKind = null;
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
        if (boot != null && h.boot != null && !boot.equals(h.boot)) {   //another machine: what was known is gone
            end();
            return;
        }
        if (h.boot != null) boot = h.boot;
        take(h);
        if ("stopped".equals(h.phase)) end();
        else state = h.ready ? State.READY : State.PREPARING;
    }

    private void take(BigTr.Health h) {
        progress = h.progress;
        errorKind = h.errorKind;
        stopAt = h.stopAt;
        idleStopAt = h.idleStopAt;
    }

    private void end() {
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
        if (h != null && ("stopped".equals(h.phase) || (boot != null && h.boot != null && !boot.equals(h.boot)))) { end(); return; }
        if (--probesLeft <= 0) { end(); return; }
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
                if (errorKind != null) return "download".equals(errorKind) ? "いまは使えません" : "いまは使えません（訳のモデルを選び直してください）";
                return "高精度の訳を準備中" + (progress >= 0 ? " " + progress + "%" : "");
            case READY: {
                int left = minutesLeft(epochSeconds);
                return "高精度の訳を使えます" + (left >= 0 ? "（あと " + left + " 分使えます）" : "");
            }
            case UNAVAILABLE: return "いまは使えません（端末内で訳しています）";
            case ENDED: return "高精度の訳を終わりました";
            default: return "";
        }
    }
}
