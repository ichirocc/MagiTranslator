package nie.translator.rtranslator.tools;

import static nie.translator.rtranslator.tools.BusyClock.IDLE;
import static nie.translator.rtranslator.tools.BusyClock.RECOGNIZING;
import static nie.translator.rtranslator.tools.BusyClock.TRANSLATING;

/** magi.379: the busy label's seconds and stuck warning (BusyClock), as the service's states and progress arrive */
public class BusyClockTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        // a part: recognised in 2 s, translated in 3 s; the translating seconds start at the translating state
        BusyClock c = new BusyClock();
        c.update(RECOGNIZING, IDLE, 1_000);
        check(c.waitedMs(3_000) == 2_000, "recognising counted from entering the state");
        c.update(TRANSLATING, RECOGNIZING, 3_000);
        check(c.waitedMs(3_000) == 0, "translating starts at 0, not at leaving idle (magi.371 showed the recognition time)");
        c.update(IDLE, TRANSLATING, 6_000);
        check(c.state() == IDLE && c.waitedMs(6_000) == 0 && !c.stuck(60_000), "idle: no seconds, never stuck");

        // a long talk whose parts keep coming out: never idle for 60 s, but each translation ends within seconds
        BusyClock flow = new BusyClock();
        long t = 0;
        flow.update(RECOGNIZING, IDLE, t);
        boolean warned = false;
        for (int part = 0; part < 12; part++) {
            flow.update(TRANSLATING, RECOGNIZING, t + 1_000);   // this part recognised
            warned |= flow.stuck(t + 4_000);
            flow.update(RECOGNIZING, IDLE, t + 4_000);          // the next part handed over before this one is out
            flow.update(RECOGNIZING, TRANSLATING, t + 4_500);   // this part's translation shown
            warned |= flow.stuck(t + 5_000);
            t += 5_000;
        }
        check(!warned, "60 s of talk never idle, every translation out in 3.5 s: no stuck warning (magi.371 warned after 30 s)");

        // a translation stuck under continuous talk: parts keep being recognised, none is translated
        BusyClock stuckT = new BusyClock();
        stuckT.update(RECOGNIZING, IDLE, 0);
        stuckT.update(TRANSLATING, RECOGNIZING, 1_000);
        for (long s = 5_000; s <= 40_000; s += 5_000) {
            stuckT.update(RECOGNIZING, IDLE, s);               // a new part
            stuckT.update(TRANSLATING, RECOGNIZING, s + 1_000); // recognised, waits behind the stuck one
        }
        check(stuckT.waitedMs(41_000) == 40_000, "stuck translation counted from the first translating state: " + stuckT.waitedMs(41_000));
        check(stuckT.stuck(41_000), "stuck translation warned while parts are still recognised (magi.370 started again at 0)");
        BusyClock edge = new BusyClock();
        edge.update(TRANSLATING, IDLE, 0);
        check(!edge.stuck(29_999) && edge.stuck(30_000), "the translation warning at 30 s, not before");

        // recognition: a queue of parts whose recognitions keep ending is not stuck; one that never ends is
        BusyClock rq = new BusyClock();
        rq.update(RECOGNIZING, IDLE, 0);
        for (long s = 5_000; s <= 30_000; s += 5_000) rq.update(RECOGNIZING, RECOGNIZING, s);   // one ended, more wait
        check(!rq.stuck(31_000) && rq.waitedMs(31_000) == 1_000, "recognitions ending under a queue: counted from the last one");
        BusyClock rs = new BusyClock();
        rs.update(RECOGNIZING, IDLE, 0);
        rs.update(RECOGNIZING, TRANSLATING, 10_000);   // a translation ended meanwhile: not the recogniser's progress
        check(rs.stuck(20_000) && !rs.stuck(19_999), "a recognition that never ends: stuck at 20 s");

        // after idle the translating count starts again
        BusyClock again = new BusyClock();
        again.update(RECOGNIZING, IDLE, 0);
        again.update(TRANSLATING, RECOGNIZING, 1_000);
        again.update(IDLE, TRANSLATING, 2_000);
        again.update(RECOGNIZING, IDLE, 50_000);
        again.update(TRANSLATING, RECOGNIZING, 51_000);
        check(again.waitedMs(52_000) == 1_000, "after idle: the first translating state starts the count again");

        // the screen came back during a translation: the service sends the state again (no progress)
        BusyClock back = new BusyClock();
        back.update(TRANSLATING, IDLE, 100_000);
        check(back.state() == TRANSLATING && back.waitedMs(103_000) == 3_000, "state sent again to a screen that came back: counted from its return");

        // the service's states are BusyClock's numbers (the screen passes them on as they come); read from the source,
        // run from the repository root like ModelSourcesTest
        try {
            String src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                    "app/src/main/java/nie/translator/rtranslator/voice_translation/VoiceTranslationService.java")), java.nio.charset.StandardCharsets.UTF_8);
            check(src.contains("BUSY_IDLE = " + IDLE + ", BUSY_RECOGNIZING = " + RECOGNIZING + ", BUSY_TRANSLATING = " + TRANSLATING + ";"),
                    "VoiceTranslationService.BUSY_* are BusyClock's 0 / 1 / 2");
        } catch (java.io.IOException e) {
            check(false, "VoiceTranslationService.java read from the repository root: " + e);
        }

        if (failures > 0) {
            System.out.println(failures + " FAILED");
            System.exit(1);
        }
        System.out.println("ALL PASSED");
    }
}
