package nie.translator.rtranslator.tools;

/** magi.422: which queued voice sentences are dropped (setting voiceQueueDropStale) */
public class StaleQueueDropTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check(StaleQueueDrop.drop(true, false, 60_001, 3, true), "voice, 60 s waited, 3 behind: dropped");
        check(!StaleQueueDrop.drop(true, false, 60_001, 3, false), "setting off: never");
        check(!StaleQueueDrop.drop(false, false, 600_000, 10, true), "the text screen: never");
        check(!StaleQueueDrop.drop(true, true, 600_000, 10, true), "a jaFix draft / correction: never");
        check(!StaleQueueDrop.drop(true, false, 60_000, 3, true), "exactly 60 s: kept");
        check(!StaleQueueDrop.drop(true, false, 90_000, 2, true), "2 behind: kept");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
