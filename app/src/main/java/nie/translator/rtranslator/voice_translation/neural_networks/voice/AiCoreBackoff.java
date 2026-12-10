package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.227: AICore's runtime limit (ERROR_TYPE_AICORE_NOT_ENABLED_RUNTIME_LIMITS) and battery quota
 * (PER_APP_BATTERY_USE_QUOTA_EXCEEDED) are per app: Gemini recognition and the Nano translators share them. Device
 * 12-09 02:35 and 20:50: the limit came right after Nano calls and Gemini was then left for a fixed 60 s (two
 * errors in a row). Now all AICore users pause together, 30 s, then 60 s and 120 s while the limit comes back; an
 * answer, or 5 minutes without a limit, starts again from 30 s. Desk check: in the device logs the limit never cleared
 * within 70 s (12-09 20:50:36 and 20:51:46, 18:16:51 and 18:17:12), so a first pause of 15 s (the patch's) would
 * only call AICore into the limit again. Plain Java, the clock passed in (tests).
 */
public final class AiCoreBackoff {
    public static final long FIRST_MS = 30_000L;
    public static final long MAX_MS = 120_000L;
    /** a limit this long after the last one starts the steps again */
    public static final long FORGET_MS = 300_000L;

    private long until = 0L;
    /** desk check magi.230: the end of a pause AICore asked for (retryDelay, the battery quota's hour): power save
     *  mode ending does not clear it (clear() cleared the battery quota's hour too) */
    private long hardUntil = 0L;
    private long lastLimit = Long.MIN_VALUE / 2;
    private int streak = 0;

    /** a limit was reported at [now]: returns the pause in ms */
    public synchronized long limited(long now) { return limited(now, 0L); }

    /**
     * magi.229: a limit with a pause of at least [minMs] (AICore's retryDelay; for the battery quota one hour when it
     * gives none, as ML Kit's overview says: wait for e.retryDelay, or an hour if it is zero, instead of retrying)
     */
    public synchronized long limited(long now, long minMs) {
        if (now - lastLimit > FORGET_MS) streak = 0;
        lastLimit = now;
        streak++;
        long ms = Math.max(Math.max(0L, minMs), Math.min(MAX_MS, FIRST_MS << Math.min(2, streak - 1)));
        until = Math.max(until, now + ms);
        if (minMs > 0) hardUntil = Math.max(hardUntil, now + minMs);
        return ms;
    }

    /** one hour: the battery quota's pause when AICore gives no retryDelay */
    public static final long BATTERY_QUOTA_MS = 3_600_000L;

    /**
     * the pause an AICore error asks for, or -1 when it is no limit: the runtime limit (power save) the steps above,
     * the battery quota its retryDelay or one hour, BUSY its retryDelay when it gives one (else not shared: a BUSY
     * without a delay is a call in contention, retried by its caller)
     */
    public static long pauseFor(String error, boolean batteryCode, boolean busyCode, long retryDelayMs) {
        long d = Math.max(0L, retryDelayMs);
        if (batteryCode || (error != null && error.contains("PER_APP_BATTERY_USE_QUOTA"))) return d > 0 ? d : BATTERY_QUOTA_MS;
        if (error != null && error.contains("RUNTIME_LIMITS")) return d;
        if (busyCode && d > 0) return d;
        return -1L;
    }

    /** magi.229: the cause has gone (power save mode off): no pause, the next limit pauses 30 s again */
    public synchronized void clear() { until = hardUntil; streak = 0; }

    /** AICore answered: the next limit pauses 30 s again */
    public synchronized void answered() { streak = 0; }

    /** ms left of the pause (0: AICore may be called) */
    public synchronized long remaining(long now) { return Math.max(0L, until - now); }

    /** whether an error text is AICore's runtime limit or battery quota (not BUSY: that is a call in progress) */
    public static boolean isLimit(String error) {
        return error != null && (error.contains("RUNTIME_LIMITS") || error.contains("PER_APP_BATTERY_USE_QUOTA"));
    }
}
