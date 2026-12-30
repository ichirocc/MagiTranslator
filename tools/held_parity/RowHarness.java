package nie.translator.rtranslator.tools;

import java.util.Random;

/** HandedParts, InstantRow and TurnRule with Rust (flow::row, flow::turn) beside them, made-up calls: java RowHarness LIBRARY CALLS (tools/held_parity/run.sh) */
public class RowHarness {
    static long id = -1;

    public static void main(String[] a) {
        System.load(a[0]);
        Random r = new Random(5);
        long now = 0;
        int utterance = 0;
        HandedParts parts = null;
        InstantRow row = null;
        for (long i = 0; i < Long.parseLong(a[1]); i++) {
            if (i % 2000 == 0) {
                if (row != null) { parts.withRust(false); row.withRust(false); }
                (parts = new HandedParts()).withRust(true);
                (row = new InstantRow(() -> id--)).withRust(true);
                utterance = 0;
            }
            now += r.nextInt(50) == 0 ? r.nextInt(130_000) : r.nextInt(5) == 0 ? r.nextInt(2500) : r.nextInt(200);
            switch (r.nextInt(18)) {
                case 0: case 1: parts.handed(r.nextInt(20) == 0 ? 0 : ++utterance, r.nextInt(6) - 3, r.nextBoolean(), r.nextBoolean()); break;
                case 2: case 3: parts.answered(r.nextInt(10) == 0 ? 0 : Math.max(1, utterance - r.nextInt(r.nextInt(20) == 0 ? 90 : 4) + (r.nextInt(30) == 0 ? 2 : 0))); break;
                case 4: case 5: row.voiceStarted(now); break;
                case 6: row.voiceEnded(now); break;
                case 7: case 8: row.handed(now); break;
                case 9: row.answered(now); break;
                case 10: row.dropped(now); break;
                case 11: row.takeOver(now); break;
                case 12: row.afterTakeOver(now); break;
                case 13: row.provisionalText(now); break;
                case 14: if (r.nextInt(8) == 0) row.reset(); else if (r.nextInt(8) == 0) row.removeOnly(); break;
                case 15: row.tick(now, r.nextBoolean()); break;
                case 16: parts.waits(r.nextInt(6) - 3); break;
                default: row.expected(now);
            }
        }
        TurnRule rule = new TurnRule();
        long[] waits = {0, 1499, 1500, 9999, 10_000, 20_000, 20_001, 45_000, 45_001};
        for (long i = 0; i < Long.parseLong(a[1]) / 4; i++) {
            StringBuilder b = new StringBuilder(r.nextBoolean() ? " " : "");
            for (int n = r.nextInt(3) == 0 ? 38 + r.nextInt(4) : r.nextInt(60); n > 0; n--) b.append('あ');
            rule.turn(r.nextBoolean() ? waits[r.nextInt(waits.length)] : r.nextInt(60_000), r.nextInt(7), b.toString(), r.nextInt(128), true);
        }
        String line = RustTwin.line();
        System.out.println(line);
        if (line.contains("(") || line.contains("off")) System.exit(1);
    }
}
