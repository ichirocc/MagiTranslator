package nie.translator.rtranslator.tools;

import java.util.List;

/** magi.220: the sentence timeline (plain Java, run by the release workflow) */
public class TimelineTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        long t0 = 1_000_000_000_000L;
        // one part: spoken at t0, cut at +2.9 s, recognised at +4.0 s
        Timeline.handed(t0, t0 + 2900);
        Timeline.recognised(t0 + 4000, "こんにちは。");
        List<Timeline.Entry> one = Timeline.take("こんにちは。", t0 + 4100);
        yes(one.size() == 1 && one.get(0).speechStart == t0, "one part found by its text");
        String line = Timeline.line(one, t0 + 4100, t0 + 4400);
        yes(line.contains("cut") && line.contains("(+2.9 s)") && line.contains("translation end") && line.contains("(+4.4 s)"), "line: " + line);
        yes(Timeline.take("こんにちは。", t0 + 4200).isEmpty(), "taken once");
        // two parts joined (a held part): earliest first
        Timeline.handed(t0 + 10000, t0 + 13000);
        Timeline.handed(t0 + 14000, t0 + 16000);
        Timeline.recognised(t0 + 14000, "古田さんを");
        Timeline.recognised(t0 + 17000, "お風呂に連れて行ってください。");
        List<Timeline.Entry> two = Timeline.take("古田さんをお風呂に連れて行ってください。", t0 + 17100);
        yes(two.size() == 2 && two.get(0).speechStart == t0 + 10000, "joined sentence: both parts, earliest first");
        // nothing recognised: the part is still answered (order kept)
        Timeline.handed(t0 + 20000, t0 + 21000);
        Timeline.handed(t0 + 22000, t0 + 23000);
        Timeline.recognised(t0 + 21500, "[(und)]");
        Timeline.recognised(t0 + 24000, "はい。", "हो");
        List<Timeline.Entry> yes = Timeline.take("हो", t0 + 24100);
        yes(yes.size() == 1 && yes.get(0).speechStart == t0 + 22000, "a dropped part keeps the order; the other row matches");
        yes(Timeline.line(Timeline.take("unknown", t0), t0, t0 + 500).contains("speech start ?"), "unknown: times known only");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
