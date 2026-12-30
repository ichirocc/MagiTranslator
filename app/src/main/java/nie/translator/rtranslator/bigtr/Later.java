package nie.translator.rtranslator.bigtr;

/** Sentences said while the large model was being prepared are translated again by it once it is ready, in the gaps of
 *  the conversation. Plain Java, tested. */
public final class Later {
    private Later() {}

    public static final int MAX = 60;
    /** no live sentence for this long: a gap */
    static final long GAP_MS = 1_500;

    /** said after the user's tap on the switch, and before the model was ready */
    public static boolean meant(long time, long tapped, long ready) { return tapped > 0 && time >= tapped && time < ready; }

    /** one kept sentence may go now: no live one is on its way, and none was a moment ago */
    public static boolean gap(long now, int live, long lastLive) { return live == 0 && (lastLive == 0 || now - lastLive >= GAP_MS); }
}
