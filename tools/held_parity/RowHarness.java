package nie.translator.rtranslator.tools;

import java.util.Random;

/** HandedParts, InstantRow and TurnRule with Rust (flow::row, flow::turn) and objects with Java alone, made-up calls: java RowHarness LIBRARY CALLS [CALL AT WHICH RUST FAILS] (tools/held_parity/run.sh) */
public class RowHarness {
    static long id, javaId;

    /** everything the caller can see of one call */
    static String call(HandedParts parts, InstantRow row, int what, long now, int id, boolean yes, boolean too, int next, int answer) {
        String s = "";
        switch (what) {
            case 0: case 1: parts.handed(next, id, yes, too); break;
            case 2: case 3:
                HandedParts.Part p = parts.answered(answer);
                s = p == null ? "none" : p.utterance + " " + p.recording + " " + p.capCut + " " + p.leadSpoken + " " + p.lost;
                break;
            case 4: case 5: s = say(row.voiceStarted(now)); break;
            case 6: s = say(row.voiceEnded(now)); break;
            case 7: case 8: row.handed(now); break;
            case 9: row.answered(now); break;
            case 10: s = say(row.dropped(now)); break;
            case 11: s = "" + row.takeOver(now); break;
            case 12: s = say(row.afterTakeOver(now)); break;
            case 13: s = "" + row.provisionalText(now); break;
            case 15: s = say(row.tick(now, yes)); break;
            case 16: s = "" + parts.waits(id); break;
            case 17: s = "" + row.expected(now); break;
            case 18: s = say(row.reset()); break;
            case 19: s = say(row.removeOnly()); break;
            default:
        }
        return s + "|" + row.id() + " " + row.showsText() + " " + parts.isEmpty() + " " + parts.counts();
    }

    static String say(InstantRow.Change c) { return c.remove + " " + c.show + " " + c.again + " " + c.none(); }

    /** Rust is gone in the middle of a conversation */
    static void fail(Object of) throws Exception {
        java.lang.reflect.Field f = of.getClass().getDeclaredField("twin"), rust = RustTwin.class.getDeclaredField("rust");
        f.setAccessible(true);
        rust.setAccessible(true);
        Object twin = f.get(of);
        if (twin != null) RustTwin.nativeFree(rust.getLong(twin));
    }

    public static void main(String[] a) throws Exception {
        System.load(a[0]);
        long failAt = a.length > 2 ? Long.parseLong(a[2]) : -1;
        Random r = new Random(5);
        long now = 0;
        int utterance = 0;
        HandedParts parts = null;
        InstantRow row = null;
        HandedParts parts2 = null;
        InstantRow row2 = null;
        for (long i = 0; i < Long.parseLong(a[1]); i++) {
            if (i % 2000 == 0) {
                if (row != null) { parts.withRust(false); row.withRust(false); }
                (parts = new HandedParts()).withRust(true);
                (row = new InstantRow(() -> --id)).withRust(true);
                parts2 = new HandedParts();
                id = javaId = 0;
                row2 = new InstantRow(() -> --javaId);
                utterance = 0;
            }
            if (i == failAt) { fail(parts); fail(row); }
            now += r.nextInt(50) == 0 ? r.nextInt(130_000) : r.nextInt(5) == 0 ? r.nextInt(2500) : r.nextInt(200);
            int what = r.nextInt(18), id = r.nextInt(6) - 3;
            boolean yes = r.nextBoolean(), too = r.nextBoolean();
            int next = r.nextInt(20) == 0 ? 0 : utterance + 1;
            int answer = r.nextInt(10) == 0 ? 0 : Math.max(1, utterance - r.nextInt(r.nextInt(20) == 0 ? 90 : 4) + (r.nextInt(30) == 0 ? 2 : 0));
            if (what < 2 && next != 0) utterance++;
            if (what == 14) { int k = r.nextInt(64); what = k < 8 ? 18 : k < 15 ? 19 : 20; }
            String one = call(parts, row, what, now, id, yes, too, next, answer), two = call(parts2, row2, what, now, id, yes, too, next, answer);
            if (!one.equals(two)) { System.out.println("call " + what + ": rust " + one + ", java " + two); System.exit(1); }
        }
        TurnRule rule = new TurnRule();
        long[] waits = {0, 1499, 1500, 9999, 10_000, 20_000, 20_001, 45_000, 45_001};
        for (long i = 0; i < Long.parseLong(a[1]) / 4; i++) {
            if (failAt >= 0 && i == 100) fail(rule);
            StringBuilder b = new StringBuilder(r.nextBoolean() ? " " : "");
            for (int n = r.nextInt(3) == 0 ? 38 + r.nextInt(4) : r.nextInt(60); n > 0; n--) b.append('あ');
            long waited = r.nextBoolean() ? waits[r.nextInt(waits.length)] : r.nextInt(60_000);
            int behind = r.nextInt(7), flags = r.nextInt(64);
            boolean keep = r.nextBoolean();
            if (rule.turn(waited, behind, b.toString(), flags, () -> keep, true) != rule.turn(waited, behind, b.toString(), flags, () -> keep, false)) throw new AssertionError("turn");
        }
        String line = RustTwin.line();
        System.out.println(line);
        if (line.contains("(") || line.contains("off") == (failAt < 0)) System.exit(1);
    }
}
