package nie.translator.rtranslator.tools;

public class LogRingTest {
    static int failures = 0;
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } else System.out.println("ok   " + what); }

    public static void main(String[] a) {
        String perf = "12-01 15:00:18.413 32679  1591 I performance: SPEECH RECOGNITION DONE IN: 55269ms";
        String vol = "12-01 14:59:57.911 32679  1612 D volume  : volume: 0.8513881";
        check("performance".equals(LogRing.tagOf(perf)), "tag of a threadtime line");
        check("volume".equals(LogRing.tagOf(vol)), "tag with padding");
        LogRing r = new LogRing(3);
        r.add(vol);
        check(r.size() == 0, "noisy tag not kept");
        for (int i = 0; i < 5; i++) r.add(perf.replace("55269", String.valueOf(i)));
        check(r.size() == 3, "ring keeps the newest 3");
        String d = r.dump();
        check(d.contains("older lines dropped: 2") && d.contains("IN: 4ms") && !d.contains("IN: 1ms"), "oldest dropped, newest kept: " + d);
        String one = r.dump(1);
        check(one.contains("older lines dropped: 4") && one.contains("IN: 4ms") && !one.contains("IN: 3ms"), "the newest line only: " + one);
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
