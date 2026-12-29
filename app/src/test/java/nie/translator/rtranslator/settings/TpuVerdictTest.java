package nie.translator.rtranslator.settings;

/** The lines of the TPU hearing measurement (plain Java main, run by the build). */
public class TpuVerdictTest {
    private static int fail;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    public static void main(String[] a) {
        String good = TpuVerdict.hearing(8, 8, 91, 295, 200, 1200, 2400);
        check(good.contains("合格"), good);
        check(TpuVerdict.passed(good) && !TpuVerdict.passed(TpuVerdict.hearing(7, 8, 91, 295, 200, 1200, 2400)), "passed() reads the verdict");
        check(TpuVerdict.hearing(8, 8, 300, 60_000, 5_000, 1536, 3072).contains("合格"), "exactly on every line passes");
        String text = TpuVerdict.hearing(7, 8, 91, 295, 200, 1200, 2400);
        check(text.contains("使えません") && text.contains("1 本"), text);
        String memory = TpuVerdict.hearing(8, 8, 91, 295, 200, 1537, 3073);
        check(memory.contains("使い続けるメモリ 1537") && memory.contains("いちばん多いときのメモリ 3073"), memory);
        check(TpuVerdict.hearing(8, 8, 301, 295, 200, 1, 1).contains("使えません"), "too slow");
        String none = TpuVerdict.hearing(0, 0, 91, 295, 200, 1200, 2400);
        check(none.contains("決められません") && !none.contains("合格"), none);
        check(!TpuVerdict.hearing(8, 8, 91, 295, 200, -1, -1).contains("合格"), "memory unread is no pass");
        check(TpuVerdict.hearing(7, 8, 91, 295, 200, -1, -1).contains("使えません"), "a failure is said before what is unknown");
        long[] before = {900, 1500, 100, 6000};
        check(TpuVerdict.held(before, new long[]{1100, 1500, 150, 5900}) == 250, "held: the app's own share");
        check(TpuVerdict.held(before, new long[]{950, 1500, 100, 4800}) == 1200, "held: seen only in the phone's free memory");
        check(TpuVerdict.held(before, new long[]{800, 1500, 100, 6100}) == 0, "held: never below 0");
        check(TpuVerdict.held(before, new long[]{1100, 1500, -1, -1}) == 200 - 100, "held: graphics and free memory unread");
        check(TpuVerdict.peak(before, new long[]{1100, 3000, 100, 5900}) == 2100, "peak: above the start");
        check(TpuVerdict.peak(before, new long[]{1100, 1500, 100, 5900}) == 200, "peak: an earlier one of the app does not count");
        check(TpuVerdict.peak(before, new long[]{-1, -1, -1, -1}) == -1, "peak: unread");
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("TpuVerdictTest: all passed");
    }
}
