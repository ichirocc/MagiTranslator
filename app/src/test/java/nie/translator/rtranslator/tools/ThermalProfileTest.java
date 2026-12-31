package nie.translator.rtranslator.tools;

import nie.translator.rtranslator.tools.ThermalProfile.Level;

/** Plain Java: the three levels of the setting thermalProfile. */
public class ThermalProfileTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { fail++; System.out.println("FAIL " + what); }
    }

    static final float NAN = Float.NaN;

    /** reads the same every 10 s from {@code from} to {@code to} (s, both included); how often the level changed */
    static int hold(ThermalProfile p, int from, int to, int status, float headroom) {
        int n = 0;
        for (int s = from; s <= to; s += 10) if (p.read(s * 1000L, status, headroom)) n++;
        return n;
    }

    public static void main(String[] a) {
        // the lines: larger is hotter
        check(ThermalProfile.wanted(0, 0.10f) == Level.PERFORMANCE && ThermalProfile.wanted(0, 0.84f) == Level.PERFORMANCE, "a low headroom is a cool phone");
        check(ThermalProfile.wanted(0, 0.85f) == Level.BALANCED && ThermalProfile.wanted(1, 0.3f) == Level.BALANCED, "0.85 or status 1: balanced");
        check(ThermalProfile.wanted(0, 0.95f) == Level.COOL && ThermalProfile.wanted(2, 0.3f) == Level.COOL && ThermalProfile.wanted(1, 1.4f) == Level.COOL, "0.95 or status 2: cool");

        // down at once, also over two levels
        ThermalProfile p = new ThermalProfile();
        check(!p.read(0, 0, 0.5f) && p.level() == Level.PERFORMANCE, "starts at performance");
        check(p.read(10_000, 1, 0.6f) && p.level() == Level.BALANCED && p.why().contains("why=status"), "status 1: balanced at once: " + p.why());
        p = new ThermalProfile();
        check(p.read(0, 0, 0.99f) && p.level() == Level.COOL && p.why().contains("why=headroom"), "hot at the first reading: cool at once: " + p.why());

        // up one level at a time, each after 60 s without a break
        check(hold(p, 10, 60, 0, 0.5f) == 0 && p.level() == Level.COOL, "50 s cooler: still cool");
        check(p.read(70_000, 0, 0.5f) && p.level() == Level.BALANCED, "60 s cooler: one level up: " + p.why());
        check(hold(p, 80, 130, 0, 0.5f) == 0 && p.level() == Level.BALANCED, "the next level needs its own 60 s");
        check(hold(p, 140, 140, 0, 0.5f) == 1 && p.level() == Level.PERFORMANCE, "then performance again");
        p = new ThermalProfile();
        p.read(0, 2, 0.5f);
        check(hold(p, 10, 50, 1, 0.5f) == 0, "status 1 after 2: not yet");
        check(hold(p, 60, 200, 1, 0.5f) == 1 && p.level() == Level.BALANCED, "and stays balanced while the status is 1");

        // to and fro over a line: one change, not many
        p = new ThermalProfile();
        int n = 0;
        for (int s = 0; s <= 3600; s += 10) if (p.read(s * 1000L, 0, s / 10 % 2 == 0 ? 0.86f : 0.84f)) n++;
        check(n == 1 && p.level() == Level.BALANCED, "an hour to and fro over 0.85: " + n + " change");
        p = new ThermalProfile();
        n = 0;
        for (int s = 0; s <= 3600; s += 10) if (p.read(s * 1000L, s % 50 == 0 ? 2 : 0, 0.5f)) n++;
        check(n == 1 && p.level() == Level.COOL, "status 2 every 50 s: " + n + " change");

        // values missing
        check(ThermalProfile.wanted(-1, NAN) == null && ThermalProfile.wanted(0, NAN) == Level.PERFORMANCE && ThermalProfile.wanted(1, NAN) == Level.BALANCED
                && ThermalProfile.wanted(-1, 0.96f) == Level.COOL && ThermalProfile.wanted(0, -1f) == Level.PERFORMANCE, "one missing: the other decides");
        p = new ThermalProfile();
        p.read(0, 1, NAN);
        check(p.level() == Level.BALANCED && p.why().contains("headroom=?"), "no headroom: by the status");
        hold(p, 10, 40, 0, NAN);
        check(!p.read(50_000, -1, NAN) && hold(p, 60, 110, 0, NAN) == 0 && p.level() == Level.BALANCED, "nothing known: kept, and the time starts again");
        check(hold(p, 120, 120, 0, NAN) == 1, "60 s after it: up");
        p = new ThermalProfile();
        p.read(0, 1, 0.5f);
        p.read(10_000, 0, 0.5f);
        check(!p.read(600_000, 0, 0.5f) && p.level() == Level.BALANCED, "10 min without a reading (asleep) do not count as cool");
        check(hold(p, 610, 660, 0, 0.5f) == 1 && p.level() == Level.PERFORMANCE, "60 s read after it do");

        // the threads: never over the level's together, recognition with at least half, at least one each
        boolean together = true, half = true, one = true, settings = true;
        for (Level l : Level.values()) for (int set = 0; set <= 8; set++) for (int auto = 1; auto <= 7; auto++) for (int steps = 0; steps <= 4; steps++)
            for (int k = 0; k < 8; k++) {
                boolean hearing = (k & 1) != 0, translating = (k & 2) != 0, still = (k & 4) != 0;
                int[] t = ThermalProfile.share(l, hearing, translating, still, set, auto, steps);
                int hear = t[0] == 0 ? auto : t[0];
                if (hear > l.threads || t[1] > l.translation || hearing && translating && !still && hear + t[1] > l.threads) together = false;
                if (hearing && translating && set == 0 && auto >= l.threads && hear < t[1]) half = false;
                if (hear < 1 || t[1] < 1 || t[2] < 1) one = false;
                if (set > 0 && hear > set || steps > 0 && t[2] > steps || t[2] > l.translation) settings = false;
            }
        check(together, "never more threads than the level has");
        check(half, "recognition has no less than the translation");
        check(one, "nobody is left without a thread");
        check(settings, "a smaller number in the settings is kept");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.PERFORMANCE, true, false, false, 0, 5, 0), new int[]{0, 3, 4}), "performance, recognition alone: its own count");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.PERFORMANCE, false, true, false, 0, 5, 0), new int[]{0, 6, 4}), "performance, translation alone: 6");
        check(ThermalProfile.share(Level.PERFORMANCE, false, true, true, 0, 5, 0)[1] == 4, "performance, screen off: 4");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.BALANCED, true, true, false, 0, 5, 0), new int[]{2, 2, 3}), "balanced, both: 2 and 2");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.COOL, true, true, false, 0, 5, 0), new int[]{2, 1, 3}), "cool, both: 2 and 1");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.COOL, true, true, true, 0, 5, 0), new int[]{3, 1, 3}), "cool, screen off: recognition has all 3 while the translation waits");
        check(java.util.Arrays.equals(ThermalProfile.share(Level.BALANCED, false, true, false, 0, 5, 0), new int[]{4, 3, 3}), "balanced, translation alone: 3");

        for (Level l : Level.values()) check(ThermalProfile.share(l, false, true, false, 0, 5, 0)[1] >= 3, l + ": a translation alone has 3 threads or more");

        if (fail > 0) { System.out.println(fail + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
