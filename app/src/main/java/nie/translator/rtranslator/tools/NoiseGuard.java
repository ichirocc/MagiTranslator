package nie.translator.rtranslator.tools;

/**
 * Setting noiseGuard (trial, off): what is done when the noise reduction (voice.NoiseReducer) falls behind the speaker.
 * Without it one slow moment is enough: the pace is a running average (0.7 old, 0.3 new), so a single second of sound that
 * took 2.2 s lifts it from 0.2 over 0.8, and the reducer is then off for five minutes. With it the work that can wait rests
 * first (hearing ahead, reading ahead, the look for another speaker between pauses, the Rust comparison), and the reducer
 * stops only when that did not help. Pure Java; the times are given by the caller.
 */
public final class NoiseGuard {
    public static final String KEY = "noiseGuard";

    public enum Step { GO_ON, REST_OTHERS, STOP }

    /** time for the time of the sound: slower than this for SLOW_MS and the others rest */
    static final float SLOW = 0.65f;
    /** as denoise.rs TOO_SLOW: the reducer cannot keep up; the others rest at once */
    static final float TOO_SLOW = 0.8f;
    /** the end of a recording would wait for seconds: no time is given */
    static final float HOPELESS = 2f;
    /** fast enough again: the others go on */
    static final float FINE = 0.5f;
    static final long SLOW_MS = 3000;
    /** nothing worked out for this long (nobody speaks, a quiet place): what was measured before says nothing any more */
    static final long STALE_MS = 10_000;
    /** off for this long after a stop, and after another one within AGAIN_MS */
    static final long OFF_MS = 60_000, OFF_AGAIN_MS = 5 * 60_000L, AGAIN_MS = 10 * 60_000L;

    private static final NoiseGuard LIVE = new NoiseGuard();
    public static NoiseGuard live() { return LIVE; }

    private boolean measured, resting, stoppedBefore;
    private float lastPace;
    /** when it was last measured, when it became slow, and too slow with the others resting; -1: it is not */
    private long lastAt, slowSince = -1, tooSlowSince = -1, stoppedAt;

    /** after a piece was worked on; {@code pace}: time for the time of the sound, of late (unchanged: nothing was worked out) */
    public synchronized Step after(long now, float pace) {
        if (measured && now - lastAt >= STALE_MS) forget();
        if (measured && pace == lastPace) return Step.GO_ON;
        measured = true;
        lastPace = pace;
        lastAt = now;
        if (pace >= HOPELESS) return stop(now);
        slowSince = pace <= SLOW ? -1 : slowSince < 0 ? now : slowSince;
        if (!resting) {
            if (pace < TOO_SLOW && (slowSince < 0 || now - slowSince < SLOW_MS)) return Step.GO_ON;
            resting = true;
            tooSlowSince = pace >= TOO_SLOW ? now : -1;
            return Step.REST_OTHERS;
        }
        if (pace < FINE) resting = false;
        tooSlowSince = pace < TOO_SLOW ? -1 : tooSlowSince < 0 ? now : tooSlowSince;
        return tooSlowSince >= 0 && now - tooSlowSince >= SLOW_MS ? stop(now) : Step.GO_ON;
    }

    private Step stop(long now) {
        forget();
        offMs = stoppedBefore && now - stoppedAt < AGAIN_MS ? OFF_AGAIN_MS : OFF_MS;
        stoppedBefore = true;
        stoppedAt = now;
        return Step.STOP;
    }

    private long offMs = OFF_MS;
    /** how long the reducer stays off after the last STOP */
    public synchronized long offMs() { return offMs; }

    /** the reducer was closed or the setting turned off: nothing rests for it */
    public synchronized void forget() {
        measured = resting = false;
        slowSince = tooSlowSince = -1;
    }

    /** whether work that can wait rests now */
    public synchronized boolean resting(long now) { return resting && now - lastAt < STALE_MS; }

    /** as {@link #resting(long)}, for the app: by the clock NoiseReducer measures with */
    public static boolean othersRest() { return LIVE.resting(System.nanoTime() / 1_000_000); }

    /** the reason of HearBrake.why, or that the noise reduction needs the processor; null: hear ahead */
    public static String why(String brake) { return brake != null ? brake : othersRest() ? "noise reduction is slow" : null; }
}
