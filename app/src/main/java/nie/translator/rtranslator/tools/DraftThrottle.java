package nie.translator.rtranslator.tools;

/**
 * magi.414: which drafts of a translation being written go to the screen: not an empty one, none after a cancel, and
 * at most one per {@link #minGapMs} (the rule of the ja<->ne drafts, Translator, as a class so it can be tested).
 * It also remembers whether any draft was shown (a rejected answer's draft must then be taken back) and when the first
 * one was. Called on the translation thread; plain Java.
 */
public final class DraftThrottle {
    private final long minGapMs;
    private long last;
    private boolean shown;
    private long firstAt = -1;

    public DraftThrottle(long minGapMs) { this.minGapMs = minGapMs; }

    /** @return whether this draft is shown (now: any clock in milliseconds that does not go back) */
    public synchronized boolean accept(String draft, boolean cancelled, long now) {
        if (draft == null || draft.trim().isEmpty() || cancelled) return false;
        if (shown && now - last < minGapMs) return false;
        last = now;
        if (!shown) { shown = true; firstAt = now; }
        return true;
    }

    public synchronized boolean shown() { return shown; }

    /** the time given with the first shown draft, -1: none */
    public synchronized long firstAt() { return firstAt; }
}
