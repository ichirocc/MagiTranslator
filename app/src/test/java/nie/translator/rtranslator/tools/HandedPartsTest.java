package nie.translator.rtranslator.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Plain main: an answer of the recognizer goes to the part it was made from, whatever came before it (issue 445, 1-3). */
public class HandedPartsTest {
    static int failures = 0;

    static void yes(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAILED: " + what); } }

    public static void main(String[] args) {
        HandedParts h = new HandedParts();
        h.handed(1, -7, true, false); h.handed(2, -7, false, false); h.handed(3, 7, false, false);
        yes(h.waits(-7) && h.waits(7) && !h.waits(8), "which recordings wait");
        HandedParts.Part p = h.answered(1);
        yes(p.recording == -7 && p.capCut && p.lost == 0, "the first");
        p = h.answered(3);
        yes(p.recording == 7 && !p.capCut && p.lost == 1 && h.isEmpty(), "the second never came: the third keeps its own");
        yes(h.answered(3) == null, "twice");
        yes(h.answered(99) == null && h.answered(0) == null, "for nothing");
        yes("lost 1, answered twice 1, unknown 2".equals(h.counts()), h.counts());

        h = new HandedParts();   // twice, while the next one waits
        h.handed(1, 1, false, false); h.handed(2, 2, false, false);
        h.answered(1);
        yes(h.answered(1) == null && h.answered(2).recording == 2, "a second answer does not take the next part's place");

        h = new HandedParts();   // no numbers: in order, as before
        h.handed(0, 1, false, false); h.handed(0, 2, true, false);
        yes(h.answered(0).recording == 1 && h.answered(0).capCut, "in order");

        Random r = new Random(445);   // answers missing and told twice at random: never another part's recording
        for (int round = 0; round < 2000; round++) {
            h = new HandedParts();
            List<Integer> answers = new ArrayList<>();
            int next = 1;
            for (int step = 0; step < 40; step++) {
                if (r.nextInt(2) == 0) {
                    h.handed(next, 1000 + next, false, false);
                    if (r.nextInt(5) > 0) answers.add(next);
                    if (r.nextInt(8) == 0) answers.add(next);
                    next++;
                } else if (!answers.isEmpty()) {
                    int u = answers.remove(0);
                    HandedParts.Part got = h.answered(u);
                    if (got != null && got.recording != 1000 + u) yes(false, "round " + round + ": " + u + " got " + got.recording);
                }
            }
        }
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("HandedPartsTest: all passed");
    }
}
