package nie.translator.rtranslator.settings;

/** when a comparing trial is over (plain Java, run by the release workflow) */
public class TrialEndTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        TrialEnd.Tally t = new TrialEnd.Tally(990);
        yes(t.now(4, 0) == 994 && t.now(10, 0) == 1000, "goes on from the count kept before the restart");
        yes(t.now(12, 1) == 0, "a difference: from the start again");
        yes(t.now(15, 1) == 3, "the same difference is not counted twice");
        yes(new TrialEnd.Tally(500).now(3, 2) == 0, "a difference in the first sentence after a restart");
        String line = "parts=9 answered=8 twice=1 unanswered=2 given_up=7 other_utterance=3 unknown=4 ended_twice=5 no_end=6 ends: ok=8 discarded:empty=1";
        yes(TrialEnd.flowFaults(line) == 21, "the six faults, not the parts given up or the ways to end");
        yes(TrialEnd.flowFaults("off after Error") == -1 && TrialEnd.flowFaults(null) == -1, "not a count");
        yes(TrialEnd.talk(0, 5000) == 0 && TrialEnd.talk(1000, 6000) == 5000 && TrialEnd.talk(1000, 9_000_000) == 60_000, "a long pause is not an hour of talk");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
