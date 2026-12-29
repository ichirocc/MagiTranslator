package nie.translator.rtranslator.settings;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * When a trial that only compares has shown what it was for (owner's card, 2026-12-29: then it is told and switched off).
 * Plain Java, tested without Android; tools/TrialEnds keeps the counts and switches.
 */
public final class TrialEnd {
    private TrialEnd() {}

    /** rustTextCompare: sentences in a row without a difference (#338) */
    public static final long SENTENCES = 1000;
    /** rustFlowShadow: conversation without a fault (docs/flow_design.md, F2: one hour) */
    public static final long TALK_MS = 3_600_000;
    /** a pause longer than this between two translations counts as this much conversation */
    public static final long PAUSE_MS = 60_000;

    /** what was reached without a fault: kept over restarts, 0 again after a fault */
    public static final class Tally {
        private long good, amountBefore = 0, faultsBefore = 0;

        public Tally(long good) { this.good = good; }

        /** @param amount, faults counted since the app started  @return the amount since the last fault */
        public long now(long amount, long faults) {
            good = faults > faultsBefore ? 0 : good + Math.max(0, amount - amountBefore);
            amountBefore = amount;
            faultsBefore = faults;
            return good;
        }
    }

    private static final Pattern FAULT = Pattern.compile("\\b(?:twice|unanswered|other_utterance|unknown|ended_twice|no_end)=(\\d+)");

    /** the faults in FlowShadow.line() (Counts::faults of flow/shadow.rs); -1: not such a line */
    public static long flowFaults(String line) {
        if (line == null) return -1;
        long sum = 0;
        int found = 0;
        for (Matcher m = FAULT.matcher(line); m.find(); found++) sum += Long.parseLong(m.group(1));
        return found == 6 ? sum : -1;
    }

    /** conversation between two translations {@code before} and {@code now} (ms; before 0: the first one) */
    public static long talk(long before, long now) { return before <= 0 ? 0 : Math.max(0, Math.min(PAUSE_MS, now - before)); }
}
