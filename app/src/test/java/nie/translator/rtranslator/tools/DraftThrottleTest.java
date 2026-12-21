package nie.translator.rtranslator.tools;

/** magi.414: which translation drafts go to the screen (plain Java, run by the release workflow) */
public class DraftThrottleTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        DraftThrottle d = new DraftThrottle(100);
        yes(!d.accept(null, false, 0) && !d.accept("", false, 0) && !d.accept("  \n", false, 0), "nothing to show: not shown");
        yes(!d.shown() && d.firstAt() == -1, "and not counted as shown");
        yes(!d.accept("Xin", true, 5), "cancelled: not shown");
        yes(d.accept("Xin", false, 1000) && d.shown() && d.firstAt() == 1000, "the first draft is shown at once");
        yes(!d.accept("Xin ch", false, 1050) && !d.accept("Xin chà", false, 1099), "less than 100 ms later: skipped");
        yes(d.accept("Xin chào", false, 1100), "100 ms later: shown");
        yes(!d.accept("Xin chào.", true, 1300), "cancelled meanwhile: not shown");
        yes(d.firstAt() == 1000, "the first time is kept");
        // a first draft at time 0 (a clock starting at 0) is still shown
        DraftThrottle z = new DraftThrottle(100);
        yes(z.accept("a", false, 0) && !z.accept("ab", false, 50) && z.accept("abc", false, 100), "from time 0");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("DraftThrottleTest: all passed");
    }
}
