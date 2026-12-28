package nie.translator.rtranslator.tools;

/** when nothing is heard ahead, and speakers are looked for at pauses only */
public class HearBrakeTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check(HearBrake.why(0, 3_000, true) == null, "a short sentence, nothing waits: heard ahead as before");
        check(HearBrake.why(1, 9_999, true) == null, "one translation waits, just under 10 s: heard ahead");
        check("translations wait".equals(HearBrake.why(2, 3_000, true)), "two translations wait: not heard ahead");
        check("long talk".equals(HearBrake.why(0, 10_000, true)), "10 s without an end: not heard ahead");
        check("screen off".equals(HearBrake.why(0, 3_000, false)), "screen off: not heard ahead");
        check(!HearBrake.pausesOnly(1, 0, true), "nearly idle: the whole look for another speaker");
        check(HearBrake.pausesOnly(2, 0, true), "two translations wait: pauses only");
        check(HearBrake.pausesOnly(0, 1, true), "another recording waits: pauses only");
        check(HearBrake.pausesOnly(0, 0, false), "screen off: pauses only");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
