package nie.translator.rtranslator.plamo;

/** Plain main: which prompts are read on the TPU (setting plamoTpuRead), and when it is no longer trusted. */
public class TpuRouteTest {
    static int failures = 0;
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } }

    public static void main(String[] args) {
        // the measured times, and between them
        check(TpuRoute.cpuMs(14, false) == 131 && TpuRoute.cpuMs(25, false) == 183 && TpuRoute.cpuMs(46, false) == 335 && TpuRoute.cpuMs(91, false) == 607, "table, free");
        check(TpuRoute.cpuMs(14, true) == 249 && TpuRoute.cpuMs(25, true) == 411 && TpuRoute.cpuMs(46, true) == 743 && TpuRoute.cpuMs(91, true) == 1126, "table, busy");
        check(TpuRoute.cpuMs(0, false) == 0 && TpuRoute.cpuMs(-3, true) == 0 && TpuRoute.cpuMs(101, false) == 667 && TpuRoute.cpuMs(101, true) == 1226, "ends");
        for (int n = 1; n < 400; n++) check(TpuRoute.cpuMs(n, false) >= TpuRoute.cpuMs(n - 1, false) && TpuRoute.cpuMs(n, true) > TpuRoute.cpuMs(n, false), "more tokens take longer, " + n);
        check(TpuRoute.tpuMs(128, true) == 280 && TpuRoute.tpuMs(129, true) == 560 && TpuRoute.tpuMs(256, false) == 490 && TpuRoute.tpuMs(257, false) == 735, "whole chunks");

        // a short sentence stays on the CPU, free or busy
        check(!TpuRoute.toTpu(25, 13, false) && !TpuRoute.toTpu(25, 13, true) && !TpuRoute.toTpu(40, 28, false), "short");
        // a long one without the conversation goes
        check(TpuRoute.toTpu(103, 91, false) && TpuRoute.toTpu(60, 48, true) && !TpuRoute.toTpu(60, 48, false), "long, and sooner while hearing");
        // from where on: about 57 new tokens with the CPU free, 27 while hearing
        for (boolean busy : new boolean[]{false, true}) { int n = 2; while (!TpuRoute.toTpu(n + 12, n, busy)) n++; check(busy ? n >= 25 && n <= 28 : n >= 54 && n <= 59, "starts at " + n); }
        // a long prompt mostly in the cache: the TPU would read all of it (issue 411: 360 ms became 600)
        check(!TpuRoute.toTpu(200, 25, true) && !TpuRoute.toTpu(239, 25, false), "long but read already");
        check(TpuRoute.toTpu(212, 200, true) && TpuRoute.toTpu(212, 200, false), "long and not read");
        // the gain at a chunk's edge
        for (int n = 2; n <= TpuRoute.MOST + 1; n++) for (boolean busy : new boolean[]{false, true})
            if (TpuRoute.toTpu(n, n, busy)) check(TpuRoute.cpuMs(n, busy) >= TpuRoute.tpuMs(n, busy) + TpuRoute.GAIN_MS, "gain " + n);
        check(TpuRoute.toTpu(1025, 1025, true) && !TpuRoute.toTpu(1026, 1026, true), "no more than the model holds");
        check(!TpuRoute.toTpu(0, 0, true) && !TpuRoute.toTpu(1, 1, true) && !TpuRoute.toTpu(200, -1, true) && !TpuRoute.toTpu(100, 200, true), "sizes that cannot be");

        String p = nie.translator.rtranslator.jane.PlamoPrompt.build("ja", "ne", "体温は三十七度です。", java.util.List.of(new nie.translator.rtranslator.jane.PlamoPrompt.Turn("薬は飲みました。", "औषधि खाएँ।")), null, false);
        check("体温は三十七度です。".equals(nie.translator.rtranslator.jane.PlamoPrompt.source(p)) && "x".equals(nie.translator.rtranslator.jane.PlamoPrompt.source("x")), "the sentence asked for, not the conversation");

        // likeness: the worst layer decides
        float[][] a = {{1, 2, 3}, {4, 5, 6}}, half = {{1, 2, 3}, {-4, 5, 6}};
        check(TpuRoute.likeness(a, a) > 0.9999f && TpuRoute.likeness(a, half) < 0.7f, "worst layer");
        check(Float.isNaN(TpuRoute.likeness(null, a)) && Float.isNaN(TpuRoute.likeness(a, new float[][]{{1, 2, 3}})) && Float.isNaN(TpuRoute.likeness(a, new float[][]{{1, 2}, {4, 5}}))
                && Float.isNaN(TpuRoute.likeness(a, new float[2][3])), "not comparable");
        check(TpuRoute.finite(a) && !TpuRoute.finite(new float[][]{{1, Float.NaN}}) && !TpuRoute.finite(new float[][]{{Float.POSITIVE_INFINITY}}), "finite");
        check(TpuRoute.body(new int[]{7, 8, 9}).length == 2, "all but the last");

        // trust: compared first; unlike the CPU's or two failures in a row, off for this run
        TpuRoute.Trust t = new TpuRoute.Trust();
        check(!t.off() && !t.compared(), "new");
        t.compared(0.994f);
        check(t.compared() && !t.off(), "alike");
        t.worked(false); t.worked(true); t.worked(false);
        check(!t.off(), "one failure now and then");
        t.worked(false);
        check(t.off(), "two in a row");
        t = new TpuRoute.Trust();
        t.compared(0.9f);
        check(t.off(), "unlike: other weights");
        t.again();
        check(t.off(), "a refusal stays");
        t = new TpuRoute.Trust();
        t.compared(Float.NaN);
        check(!t.off() && !t.compared(), "not worked out: once more");
        t.compared(0.99f);
        t.again();
        check(!t.compared() && !t.off(), "another adapter: compared again");

        // the report's line: nothing with the setting off, else where the model is and every reason given
        check(TpuRoute.line() == null && !TpuRoute.wanted(), "setting off");
        TpuRoute.state("closed_by_measurement");
        check("model=closed_by_measurement prompts=none".equals(TpuRoute.line()) && TpuRoute.wanted(), "no prompt yet");
        TpuRoute.note("not_ready"); TpuRoute.note("kept"); TpuRoute.note("not_ready");
        check("model=closed_by_measurement prompts={kept=1, not_ready=2}".equals(TpuRoute.line()), "counted: " + TpuRoute.line());
        TpuRoute.state(null);
        check(TpuRoute.line() == null, "switched off");

        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("TpuRouteTest ok");
    }
}
