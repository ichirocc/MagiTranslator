package nie.translator.rtranslator.tools;

/**
 * Setting rustFlowShadow (trial, off): the conversation flow followed part by part in Rust (rtranslator-native
 * src/flow/shadow.rs), to count what the numbered flow of docs/flow_design.md is meant to prevent: a part answered never
 * or twice, an answer the utterance log gives to another utterance than the part was handed with, a part heard with
 * text that never ends. Nothing here changes what the app does; every call is skipped when the setting is off, and a
 * failure turns the trial off for the rest of the run. Numbers and outcome codes only, never a text. Plain Java (the
 * utterance log's test runs it without Android).
 */
public final class FlowShadow {
    public static final String KEY = "rustFlowShadow";
    /** an utterance of the log handed on longer ago than this is not paired with a part any more */
    static final long PAIR_MS = 2000;

    private static volatile boolean on = false;

    /** utterances of the log handed on, waiting for the part the recognizer makes of them (oldest first) */
    private static final java.util.ArrayDeque<long[]> handed = new java.util.ArrayDeque<>();
    /** the part whose answer the recognizer's listeners are being told (recognizer thread) */
    private static final ThreadLocal<Long> answering = new ThreadLocal<>();

    private FlowShadow() {}

    /** why the trial turned itself off in this run, null while it did not */
    private static volatile String failed = null;

    /** the setting, read when the recognizer is made (with the Rust library only) */
    public static void set(boolean wanted) { on = wanted && failed == null; }

    public static boolean on() { return on; }

    private static void off(Throwable e) {
        on = false;
        failed = e.getClass().getSimpleName();
    }

    /** the utterance log handed one on (UtteranceTimeline) */
    public static void handed(int utterance) {
        if (!on) return;
        synchronized (handed) {
            handed.addLast(new long[]{utterance, System.nanoTime() / 1_000_000});
            while (handed.size() > 8) handed.pollFirst();
        }
    }

    /** the next part this thread hands to the recognizer is of this utterance: a recording cut by speaker is handed over
     *  seconds after its end, with others handed on meanwhile */
    public static void handing(int utterance) { if (on) handing.set((long) utterance); }
    private static final ThreadLocal<Long> handing = new ThreadLocal<>();

    /** a part handed to the recognizer: its number (0 when off) */
    public static long cut() {
        if (!on) return 0;
        Long said = handing.get();
        if (said != null) {
            handing.remove();
            synchronized (handed) { handed.removeIf(u -> u[0] == said); }
            try { return nativeCut(said); } catch (Throwable e) { off(e); return 0; }
        }
        long now = System.nanoTime() / 1_000_000;
        long utterance = 0;
        synchronized (handed) {
            while (!handed.isEmpty() && now - handed.peekFirst()[1] > PAIR_MS) handed.pollFirst();
            long[] u = handed.pollFirst();
            if (u != null) utterance = u[0];
        }
        try { return nativeCut(utterance); } catch (Throwable e) { off(e); return 0; }
    }

    /** the part was given up unheard */
    public static void givenUp(long part) {
        if (!on || part == 0) return;
        try { nativeGivenUp(part); } catch (Throwable e) { off(e); }
    }

    public static final int TEXT = 0, NOTHING = 1, ERROR = 2;

    /** the recognizer answers `part` (0: it does not know which); until {@link #done} its listeners hear of it */
    public static void answering(long part, int answer) {
        if (!on) return;
        answering.set(part);
        try { nativeAnswered(part, answer); } catch (Throwable e) { off(e); }
    }

    /** the listeners were told */
    public static void done() { answering.remove(); }

    /** the utterance log gave the answer being told to its utterance */
    public static void matched(int utterance) {
        if (!on) return;
        Long part = answering.get();
        if (part == null || part == 0) return;
        try { nativeMatched(part, utterance); } catch (Throwable e) { off(e); }
    }

    /** the utterance log ended an utterance; outcome: its code (ok, joined, discarded:...) */
    public static void ended(int utterance, String outcome) {
        if (!on) return;
        try { nativeEnded(utterance, outcome); } catch (Throwable e) { off(e); }
    }

    /** the counts so far, as one line; null when off */
    public static String line() {
        if (failed != null) return "off after " + failed;
        if (!on) return null;
        try { return nativeLine(); } catch (Throwable e) { off(e); return null; }
    }

    private static native long nativeCut(long utterance);
    private static native void nativeGivenUp(long part);
    private static native void nativeAnswered(long part, int answer);
    private static native void nativeMatched(long part, long utterance);
    private static native void nativeEnded(long utterance, String outcome);
    private static native String nativeLine();
}
