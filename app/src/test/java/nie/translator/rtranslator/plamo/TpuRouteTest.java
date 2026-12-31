package nie.translator.rtranslator.plamo;

/** Plain main: which prompts are read on the TPU (setting plamoTpuRead), and when it is no longer trusted. */
public class TpuRouteTest {
    static int failures = 0;
    static final TpuRoute.Pace TABLE = new TpuRoute.Pace(1, 1);
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } }

    public static void main(String[] args) {
        // the measured times, and between them
        check(TpuRoute.cpuMs(14, false) == 131 && TpuRoute.cpuMs(25, false) == 183 && TpuRoute.cpuMs(46, false) == 335 && TpuRoute.cpuMs(91, false) == 607, "table, free");
        check(TpuRoute.cpuMs(14, true) == 249 && TpuRoute.cpuMs(25, true) == 411 && TpuRoute.cpuMs(46, true) == 743 && TpuRoute.cpuMs(91, true) == 1126, "table, busy");
        check(TpuRoute.cpuMs(0, false) == 0 && TpuRoute.cpuMs(-3, true) == 0 && TpuRoute.cpuMs(101, false) == 667 && TpuRoute.cpuMs(101, true) == 1226, "ends");
        for (int n = 1; n < 400; n++) check(TpuRoute.cpuMs(n, false) >= TpuRoute.cpuMs(n - 1, false) && TpuRoute.cpuMs(n, true) > TpuRoute.cpuMs(n, false), "more tokens take longer, " + n);
        check(TpuRoute.tpuMs(128, true) == 280 && TpuRoute.tpuMs(129, true) == 560 && TpuRoute.tpuMs(256, false) == 490 && TpuRoute.tpuMs(257, false) == 735, "whole chunks");

        // a short sentence stays on the CPU, free or busy
        check(!TpuRoute.toTpu(25, 13, false, TABLE) && !TpuRoute.toTpu(25, 13, true, TABLE) && !TpuRoute.toTpu(40, 28, false, TABLE), "short");
        // a long one without the conversation goes
        check(TpuRoute.toTpu(103, 91, false, TABLE) && TpuRoute.toTpu(60, 48, true, TABLE) && !TpuRoute.toTpu(60, 48, false, TABLE), "long, and sooner while hearing");
        // from where on: about 53 new tokens with the CPU free, 25 while hearing
        for (boolean busy : new boolean[]{false, true}) { int n = 2; while (!TpuRoute.toTpu(n + 12, n, busy, TABLE)) n++; check(busy ? n >= 25 && n <= 28 : n >= 50 && n <= 56, "starts at " + n); }
        // a long prompt mostly in the cache: the TPU would read all of it (issue 411: 360 ms became 600)
        check(!TpuRoute.toTpu(200, 25, true, TABLE) && !TpuRoute.toTpu(239, 25, false, TABLE), "long but read already");
        check(TpuRoute.toTpu(212, 200, true, TABLE) && TpuRoute.toTpu(212, 200, false, TABLE), "long and not read");
        // the gain at a chunk's edge
        for (int n = 2; n <= TpuRoute.MOST + 1; n++) for (boolean busy : new boolean[]{false, true})
            if (TpuRoute.toTpu(n, n, busy, TABLE)) check(TpuRoute.cpuMs(n, busy) >= TpuRoute.tpuMs(n, busy) + TpuRoute.TAIL_MS + TpuRoute.GAIN_MS, "gain " + n);
        check(TpuRoute.toTpu(1025, 1025, true, TABLE) && !TpuRoute.toTpu(1026, 1026, true, TABLE), "no more than the model holds");
        check(!TpuRoute.toTpu(0, 0, true, TABLE) && !TpuRoute.toTpu(1, 1, true, TABLE) && !TpuRoute.toTpu(200, -1, true, TABLE) && !TpuRoute.toTpu(100, 200, true, TABLE), "sizes that cannot be");

        String p = nie.translator.rtranslator.jane.PlamoPrompt.build("ja", "ne", "体温は三十七度です。", java.util.List.of(new nie.translator.rtranslator.jane.PlamoPrompt.Turn("薬は飲みました。", "औषधि खाएँ।")), null, false);
        check("体温は三十七度です。".equals(nie.translator.rtranslator.jane.PlamoPrompt.source(p)) && "x".equals(nie.translator.rtranslator.jane.PlamoPrompt.source("x")), "the sentence asked for, not the conversation");

        check(TpuRoute.comparable(72, 60) && TpuRoute.comparable(55, 55) && !TpuRoute.comparable(130, 66), "compared only where the CPU reads anew");

        // likeness: the worst layer decides
        float[][] a = {{1, 2, 3}, {4, 5, 6}}, half = {{1, 2, 3}, {-4, 5, 6}};
        check(TpuRoute.likeness(a, a) > 0.9999f && TpuRoute.likeness(a, half) < 0.7f, "worst layer");
        check(Float.isNaN(TpuRoute.likeness(null, a)) && Float.isNaN(TpuRoute.likeness(a, new float[][]{{1, 2, 3}})) && Float.isNaN(TpuRoute.likeness(a, new float[][]{{1, 2}, {4, 5}}))
                && Float.isNaN(TpuRoute.likeness(a, new float[2][3])), "not comparable");
        check(TpuRoute.finite(a) && !TpuRoute.finite(new float[][]{{1, Float.NaN}}) && !TpuRoute.finite(new float[][]{{Float.POSITIVE_INFINITY}}), "finite");
        check(TpuRoute.body(new int[]{7, 8, 9}).length == 2, "all but the last");

        // the pace: 47 new tokens (table 341 ms) wait for a gain; with the CPU at twice the table and the TPU at half, they go
        TpuRoute.Pace p1 = new TpuRoute.Pace(1, 1);
        check(!TpuRoute.toTpu(60, 47, false, p1), "by the table");
        for (int i = 0; i < 8; i++) p1.cpuTook(47, false, 700);
        check(p1.cpuMs(47, false) > 600 && p1.cpuMs(47, false) <= 700 && TpuRoute.toTpu(60, 47, false, p1), "a slow CPU: " + p1.cpuMs(47, false));
        for (int i = 0; i < 4; i++) p1.tpuTook(100, false, 120);
        check(p1.tpuMs(100, false) >= 120 && p1.tpuMs(100, false) < 135, "a quick TPU: " + p1.tpuMs(100, false));
        int before = p1.cpuMs(47, false);
        p1.cpuTook(1, false, 900); p1.cpuTook(13, true, 5); p1.cpuTook(50, false, 0);
        check(before == p1.cpuMs(47, false), "one token after the TPU's read says nothing");
        for (int i = 0; i < 20; i++) p1.tpuTook(100, false, 60_000);
        check(p1.tpuMs(100, false) <= 368, "a stall does not shut it out");
        for (int i = 0; i < 20; i++) p1.cpuTook(47, false, 341);
        check(Math.abs(p1.cpuMs(47, false) - 341) < 5 && !TpuRoute.toTpu(60, 47, false, p1), "cool again: back to the table");

        // a conversation on the phone (magi.647, 649): {tokens, new, ms the CPU took}. From the first sentence on, those the
        // TPU reads sooner by 0.1 s or more (190 ms, then the CPU's last token) go, and none that it would read later
        int[][] talk = {{45, 45, 451}, {80, 20, 263}, {58, 22, 284}, {99, 27, 413}, {57, 33, 607}, {143, 39, 469}, {88, 40, 433}, {66, 26, 365}};
        TpuRoute.Pace p2 = new TpuRoute.Pace();
        for (int[] c : talk) {
            int tpu = (c[0] + 127) / 128 * 190 + TpuRoute.TAIL_MS;
            boolean go = TpuRoute.toTpu(c[0], c[1], false, p2);
            check(go ? c[2] > tpu : c[2] - tpu < 150, "a talk: " + c[1] + " new of " + c[0] + (go ? " to the TPU" : " to the CPU") + ", " + c[2] + " against " + tpu);
            if (go) p2.tpuTook(c[0], false, 190); else p2.cpuTook(c[1], false, c[2]);
        }

        // the first sentence of a start (magi.676: 23 new tokens, 529 ms on the CPU; 118 ms and the last token by the TPU)
        check(TpuRoute.toTpu(23, 23, false, new TpuRoute.Pace()) && !TpuRoute.toTpu(23, 11, false, new TpuRoute.Pace()), "the first sentence");

        // the ない that asks back denies nothing; every other one stays
        check("雨が降るんかと心配です。".equals(TpuRoute.withoutHarmless("雨が降るんじゃないかと心配です。")) && nie.translator.rtranslator.tools.StaleQueueDrop.kept(TpuRoute.withoutHarmless("そういう話じゃないですか。")) == null, "asked back");
        for (String no : new String[]{"食べないんじゃないですか。", "薬じゃないですか。", "それは水じゃないです。", "水ではないので、だめです。", "行かないですか。", "息が苦しいんじゃないですか。",
                "そういう話じゃないから。", "そういう話ではないですから。", "そういう話じゃないかもしれない。", "そういう話じゃないかぎり。"})
            check(nie.translator.rtranslator.tools.StaleQueueDrop.kept(TpuRoute.withoutHarmless(no)) != null, "kept: " + no);

        for (String yes : new String[]{"具体的な対策をしなければならない。", "早く行かないといけません。", "気持ちを受け止めてください。", "一緒に行きましょう。", "一人一人が熱心に聞きました。"})
            check(nie.translator.rtranslator.tools.StaleQueueDrop.kept(TpuRoute.withoutHarmless(yes)) == null, "not kept: " + yes);
        for (String no : new String[]{"食べてはならない。", "行かなければならないわけではない。", "痛み止めを飲まなければなりません。", "一人で行ってはいけません。", "一緒に二回歩きます。", "行かないといいですね。", "出血を止めなければならない。", "熱中症です。", "一人で来ました。"})
            check(nie.translator.rtranslator.tools.StaleQueueDrop.kept(TpuRoute.withoutHarmless(no)) != null, "kept: " + no);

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
        t.known();
        check(t.compared() && !t.off(), "alike in an earlier run");
        t.worked(false); t.worked(false);
        check(t.off(), "but failures count as ever");

        // the report's line: nothing with the setting off, else where the model is and every reason given
        check(TpuRoute.line() == null && !TpuRoute.wanted(), "setting off");
        TpuRoute.state("closed_by_measurement");
        check("model=closed_by_measurement prompts=none".equals(TpuRoute.line()) && TpuRoute.wanted(), "no prompt yet");
        TpuRoute.note("not_ready"); TpuRoute.note("cpu_by_rule_number"); TpuRoute.note("not_ready");
        check("model=closed_by_measurement prompts={cpu_by_rule_number=1, not_ready=2}".equals(TpuRoute.line()), "counted: " + TpuRoute.line());
        TpuRoute.state(null);
        check(TpuRoute.line() == null, "switched off");

        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("TpuRouteTest ok");
    }
}
