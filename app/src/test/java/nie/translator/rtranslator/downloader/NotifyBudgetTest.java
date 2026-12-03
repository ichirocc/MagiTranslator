package nie.translator.rtranslator.downloader;

public class NotifyBudgetTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        // three downloads and the summary asking every 250 ms for 20 s (the device's case, worse)
        NotifyBudget b = new NotifyBudget();
        int posted = 0;
        int worstSecond = 0;
        int[] perSecond = new int[21];
        for (long t = 0; t < 20000; t += 250) {
            for (int k = 0; k < 4; k++) if (b.take(t, false)) { posted++; perSecond[(int) (t / 1000)]++; }
        }
        for (int c : perSecond) worstSecond = Math.max(worstSecond, c);
        yes(worstSecond <= 5, "never more than 5 updates in a second: " + worstSecond);
        yes(posted >= 55, "still about 3 a second: " + posted + " in 20 s");
        // a forced update (100 %, paused) always goes, even with the budget spent
        NotifyBudget f = new NotifyBudget();
        for (int i = 0; i < 10; i++) f.take(1000, false);
        yes(f.take(1000, true), "forced update goes with no tokens left");
        yes(!f.take(1000, false), "and progress waits after it");
        yes(f.take(2000, false), "tokens come back with time");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
