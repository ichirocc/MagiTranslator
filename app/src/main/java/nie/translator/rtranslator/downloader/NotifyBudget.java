package nie.translator.rtranslator.downloader;

/**
 * One budget for every download notification update of the app. Android drops updates above about 5 a second per
 * app ("Shedding notify (update) ... rate limit (5.0) exceeded", device log magi.47: several downloads updating every
 * 0.5 s each plus the summary every 0.5 s made 7-10 a second), and a dropped update can be the last one (100 %, paused).
 * Progress updates take a token (at most {@link #RATE} a second, bursts of {@link #BURST}); a forced update (finished,
 * paused, a new state) always goes and also takes a token. Pure Java: unit-tested on the JVM.
 */
public final class NotifyBudget {
    /** updates a second, kept under Android's 5 */
    public static final double RATE = 3.0;
    public static final double BURST = 2.0;

    private double tokens = BURST;
    private long last = Long.MIN_VALUE;

    /** Whether an update at {@code nowMs} may be posted; {@code force} always may (and still uses a token). */
    public synchronized boolean take(long nowMs, boolean force) {
        if (last != Long.MIN_VALUE) tokens = Math.min(BURST, tokens + (nowMs - last) * RATE / 1000.0);
        last = nowMs;
        if (force) { tokens = Math.max(-BURST, tokens - 1); return true; }
        if (tokens < 1) return false;
        tokens -= 1;
        return true;
    }
}
