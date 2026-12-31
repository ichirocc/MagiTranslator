package nie.translator.rtranslator.tools;

import java.util.Locale;

/**
 * Setting thermalProfile (trial, off): how much the app may do at once, in three levels by the heat of the phone. Down at
 * once, up one level at a time and only after {@link #HOLD_MS} of the cooler level's conditions without a break. Fed by
 * ThermalControl, its threads given out by CpuSplit. Pure Java; one thread at a time.
 *
 * The headroom is Android's (PowerManager.getThermalHeadroom): LARGER IS HOTTER, 1.0 is where strong throttling (SEVERE)
 * starts. The two lines are Android's guide values for light and moderate throttling, not measured on the phone yet.
 */
public final class ThermalProfile {
    public enum Level {
        PERFORMANCE(6, 6), BALANCED(4, 3), COOL(3, 3);   //2 threads translate 2.3 times slower than 3 (speed test, magi.625): the cores would only be warm for longer

        /** threads of recognition and translation together, and of the translation alone */
        public final int threads, translation;

        Level(int threads, int translation) { this.threads = threads; this.translation = translation; }
    }

    /** the most for a decoder's step, and for a translation while the screen is off: nobody waits for it */
    private static final int FEW = 4;

    static final float BALANCED_FROM = 0.85f, COOL_FROM = 0.95f;
    static final long HOLD_MS = 60_000;
    /** nothing was read for longer than this (the phone slept): the cooler time before it does not count */
    static final long GAP_MS = 30_000;

    private Level level = Level.PERFORMANCE;
    /** since when a cooler level would do (-1: it would not), and the last reading */
    private long coolerSince = -1, lastRead = -1;
    private String why = "";

    public Level level() { return level; }

    /** the reason of the last change with its numbers, for the log */
    public String why() { return why; }

    /** the level for one reading; {@code status}: 0 none, 1 light, 2 moderate ...; negative: unknown, as is a headroom
     *  that is not a number or is negative. null when neither is known */
    static Level wanted(int status, float headroom) {
        boolean known = known(headroom);
        if (status < 0 && !known) return null;
        if (status >= 2 || known && headroom >= COOL_FROM) return Level.COOL;
        if (status == 1 || known && headroom >= BALANCED_FROM) return Level.BALANCED;
        return Level.PERFORMANCE;
    }

    private static boolean known(float headroom) { return headroom >= 0;   /* false for NaN */ }

    /** one reading at {@code now} (a clock that goes on while the phone sleeps); true when the level changed */
    public boolean read(long now, int status, float headroom) {
        boolean gap = lastRead < 0 || now - lastRead > GAP_MS || now < lastRead;
        lastRead = now;
        Level w = wanted(status, headroom);
        if (w == null) { coolerSince = -1; return false; }   //nothing known: as it is
        if (w.ordinal() > level.ordinal()) {
            boolean byStatus = wanted(status, Float.NaN) == w;
            return change(w, byStatus ? "status" : "headroom", status, headroom);
        }
        if (w == level) { coolerSince = -1; return false; }
        if (gap || coolerSince < 0) { coolerSince = now; return false; }
        if (now - coolerSince < HOLD_MS) return false;
        return change(Level.values()[level.ordinal() - 1], "cooler for " + (now - coolerSince) / 1000 + " s", status, headroom);
    }

    private boolean change(Level to, String reason, int status, float headroom) {
        why = "from=" + name(level) + " to=" + name(to) + " why=" + reason.replace(' ', '_') + " status=" + status + " headroom=" + text(headroom)
                + " threads=" + to.threads + " translation=" + to.translation;
        level = to;
        coolerSince = -1;   //the next level up needs its own time
        return true;
    }

    public static String name(Level l) { return l.name().toLowerCase(Locale.ROOT); }

    public static String text(float headroom) { return known(headroom) ? String.format(Locale.ROOT, "%.2f", headroom) : "?"; }

    /**
     * The threads now: {recognition (0: as the settings have it), the translation's cap, the cap of a decoder's step}.
     * {@code set}: the recognition's count of the settings (0 automatic, which is {@code auto}); {@code setSteps}: the
     * decoder step's of the settings (0 none). While both run they stay within the level's threads together, the
     * recognition with the larger half; {@code standsStill}: the translation waits while speech is encoded (screen off).
     */
    public static int[] share(Level l, boolean hearing, boolean translating, boolean standsStill, int set, int auto, int setSteps) {
        int translation = hearing ? Math.min(l.translation, Math.max(1, l.threads / 2)) : standsStill ? Math.min(l.translation, FEW) : l.translation;
        int room = hearing && translating && !standsStill ? l.threads - translation : l.threads;
        int hear = set > 0 ? Math.min(set, room) : auto <= room ? 0 : room;
        int steps = Math.min(l.translation, FEW);
        return new int[]{hear, translation, setSteps > 0 ? Math.min(setSteps, steps) : steps};
    }
}
