package nie.translator.rtranslator.tools;

/**
 * magi.422 (setting voiceQueueDropStale, off by default): a voice sentence that waited more than a minute in the
 * translation queue with 3 or more behind it is not translated (its translation would come long after the talk
 * moved on, and every sentence behind it later still). Never the text screen, never a planned translation (a jaFix
 * draft or correction, whose final result must arrive). Pure Java.
 */
public final class StaleQueueDrop {
    public static final String KEY = "voiceQueueDropStale";
    static final long WAITED_MS = 60_000;
    static final int BEHIND = 3;

    private StaleQueueDrop() {}

    /** true when the request is dropped: {@code voice} not the text screen, {@code planned} a jaFix plan */
    public static boolean drop(boolean voice, boolean planned, long waitedMs, int behind, boolean on) {
        return on && voice && !planned && waitedMs > WAITED_MS && behind >= BEHIND;
    }
}
