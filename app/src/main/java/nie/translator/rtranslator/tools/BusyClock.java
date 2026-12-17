package nie.translator.rtranslator.tools;

/**
 * magi.379 (desk check of magi.370-371): the seconds shown under the centre mic (認識中… 5s / 翻訳中… 5s) and when they
 * become the stuck warning. States and progress as VoiceTranslationService.BUSY_* (0 idle, 1 recognising,
 * 2 translating); progress is what ended meanwhile (a recognition, a part's translation), sent by the service even
 * when the state stays the same.
 * <p>
 * Recognising counts from entering the state or from the last recognition that ended while more parts waited for the
 * recogniser. Translating counts from the first translating state after idle or from the last part whose translation
 * ended (shown, failed or skipped): the wait since the translator last gave something. Before: counted from entering
 * the state (magi.370), a stuck translation started again at 0 at every part recognised meanwhile; counted from leaving
 * idle (magi.371), a long talk whose parts kept coming out never went idle and showed 「翻訳詰まり」 after 30 s.
 * Plain Java: tested off the device (BusyClockTest).
 */
public final class BusyClock {
    public static final int IDLE = 0, RECOGNIZING = 1, TRANSLATING = 2;
    /** magi.370 (owner 12-16: recognition over 20 s, translation over 30 s) */
    public static final long STUCK_RECOGNIZING_MS = 20_000, STUCK_TRANSLATING_MS = 30_000;

    private int state = IDLE;
    private long recognizingSince, translatingSince;
    /** whether the translating state was seen since the app was last idle */
    private boolean translatingSeen;

    /** a state from the service, with what ended meanwhile (IDLE when nothing did) */
    public void update(int newState, int progress, long now) {
        if (newState != RECOGNIZING && newState != TRANSLATING) {
            state = IDLE;
            translatingSeen = false;
            return;
        }
        if (newState == RECOGNIZING && (state != RECOGNIZING || progress == RECOGNIZING)) recognizingSince = now;
        if (progress == TRANSLATING || (newState == TRANSLATING && !translatingSeen)) translatingSince = now;
        if (newState == TRANSLATING) translatingSeen = true;
        state = newState;
    }

    public int state() { return state; }

    /** the milliseconds the current state has waited (0 when idle) */
    public long waitedMs(long now) {
        if (state == RECOGNIZING) return Math.max(0, now - recognizingSince);
        if (state == TRANSLATING) return Math.max(0, now - translatingSince);
        return 0;
    }

    public boolean stuck(long now) {
        if (state == RECOGNIZING) return waitedMs(now) >= STUCK_RECOGNIZING_MS;
        return state == TRANSLATING && waitedMs(now) >= STUCK_TRANSLATING_MS;
    }
}
