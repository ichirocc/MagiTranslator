package nie.translator.rtranslator.tools;

/** magi.414: the listening row never stays (plain Java, run by the release workflow) */
public class InstantRowTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    static long next = -2;
    static InstantRow row() { return new InstantRow(() -> next--); }

    public static void main(String[] args) {
        // voice -> recognised -> taken over by the sentence's bubble: the same ID, nothing left
        InstantRow r = row();
        InstantRow.Change c = r.voiceStarted(0);
        long id = c.show;
        yes(id < -1 && c.remove == 0 && r.id() == id, "a voice makes the row");
        yes(r.voiceStarted(100).none(), "one row only");
        r.handed(1500);
        yes(r.voiceEnded(1500).none(), "kept while the recogniser has the recording");
        r.answered(3000);
        yes(r.tick(3100, false).none(), "kept while the answer is on its way to translation");
        yes(r.takeOver(3200) == id && r.id() == 0, "the bubble takes the row's ID");
        yes(r.afterTakeOver(3200).none() && r.tick(9999, false).none(), "nothing more expected: no new row");

        // noise: voice, nothing handed on
        r = row();
        id = r.voiceStarted(0).show;
        yes(r.voiceEnded(400).remove == id && r.id() == 0, "voice ended with nothing handed on: removed");

        // recognised as nothing
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000); r.voiceEnded(1000); r.answered(2000);
        yes(r.dropped(2001).remove == id, "an empty answer: removed at once");

        // an answer whose end nobody reported: removed after the grace
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000); r.voiceEnded(1000); r.answered(2000);
        yes(r.tick(2000 + InstantRow.GRACE_MS - 1, false).none(), "inside the grace: kept");
        yes(r.tick(2000 + InstantRow.GRACE_MS, false).remove == id, "after the grace: removed");

        // the recorder dropped the voice without a callback (dismiss)
        r = row();
        id = r.voiceStarted(0).show;
        yes(r.tick(500, true).none(), "the recorder still hears the voice: kept");
        yes(r.tick(1000, false).remove == id, "the recorder has no voice any more: removed");

        // a voice that never ends, a recogniser that never answers
        r = row();
        id = r.voiceStarted(0).show;
        yes(r.tick(InstantRow.VOICE_MAX_MS, true).none() && r.tick(InstantRow.VOICE_MAX_MS + 1, true).remove == id, "voice limit");
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000); r.voiceEnded(1000);
        yes(r.tick(1000 + InstantRow.PENDING_MAX_MS, false).none() && r.tick(1001 + InstantRow.PENDING_MAX_MS, false).remove == id, "recogniser limit");

        // two recordings: the first one's sentence takes the row, a new row stands for the second
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000); r.voiceEnded(1000);
        yes(r.voiceStarted(1200).none(), "second voice: the row is there already");
        r.handed(2500); r.voiceEnded(2500);
        r.answered(3000);
        yes(r.takeOver(3100) == id, "first sentence takes the row");
        long second = r.afterTakeOver(3100).show;
        yes(second != 0 && second != id, "a new row for the recording still with the recogniser");
        r.answered(5000);
        yes(r.dropped(5001).remove == second, "second one empty: its row removed");

        // manual, part by part: the speaker goes on while the first part is taken over
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(3000);              //a part cut at a pause; the voice goes on
        r.answered(4500);
        yes(r.takeOver(4600) == id && r.afterTakeOver(4600).show != 0, "speaking on: a new row under the first part's bubble");

        // reset (cancelled, service stopped) and late answers: no row comes back
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000);
        yes(r.reset().remove == id && r.id() == 0, "reset removes the row");
        r.answered(1500);
        yes(r.tick(1600, false).none() && r.dropped(1700).none() && r.id() == 0 && r.takeOver(1800) == 0, "late answers make no row");
        yes(r.afterTakeOver(1800).none(), "and nothing is shown after them");

        // languages changed: the row goes, the counts stay, the next voice makes a row again
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(1000); r.voiceEnded(1000);
        yes(r.removeOnly().remove == id && r.expected(1100), "row removed, the recording still expected");
        yes(r.voiceStarted(1200).show != 0, "the next voice has a row");

        // provisional text: only for the voice going on with nothing else under way
        r = row();
        yes(!r.provisionalText(0), "no row: no text");
        r.voiceStarted(0);
        yes(r.provisionalText(900) && r.showsText(), "text for the voice going on");
        r.handed(1500); r.voiceEnded(1500);
        yes(!r.provisionalText(1600), "not once the recording is handed on");
        r.answered(2000);
        r.takeOver(2100);
        yes(!r.showsText(), "taken over: the text mark is cleared");

        // text heard ahead of an answer that is dropped while the next voice goes on: the row goes back to listening
        r = row();
        id = r.voiceStarted(0).show;
        r.provisionalText(900);
        r.handed(1500); r.voiceEnded(1500);
        r.voiceStarted(1800);
        r.answered(2500);
        c = r.dropped(2501);
        yes(c.remove == 0 && c.show == id && c.again && !r.showsText() && r.id() == id, "dropped with the next voice going on: same row, back to listening");
        yes(r.dropped(2502).none(), "and only once");

        // a recording the recogniser never answers, and speech going on after it: the lost one runs out on its own
        r = row();
        r.handed(0);   //never answered
        long now0 = 0;
        int silencesWithRow = 0, late = 0;
        for (int cycle = 0; cycle < 60; cycle++) {
            now0 += 5_000;
            r.voiceStarted(now0);
            r.handed(now0 + 2_000); r.voiceEnded(now0 + 2_000);
            r.answered(now0 + 3_000);
            r.takeOver(now0 + 3_100); r.afterTakeOver(now0 + 3_100);
            boolean rowAllSilence = true;
            for (long t = now0 + 3_500; t < now0 + 58_000; t += 500) { r.tick(t, false); if (r.id() == 0) rowAllSilence = false; }
            if (rowAllSilence) { silencesWithRow++; if (now0 > InstantRow.PENDING_MAX_MS) late++; }
            now0 += 55_000;
        }
        yes(late == 0 && silencesWithRow <= 2, "a lost answer keeps a row for its own time limit only (silences with a row: " + silencesWithRow + ")");

        // a part cut at the length cap after the speaker stopped (no end of voice is sent): the tick ends the voice
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(15_000); r.answered(16_500);
        yes(r.takeOver(16_600) == id, "the part's sentence takes the row");
        second = r.afterTakeOver(16_600).show;
        yes(second != 0, "the voice counts as going on: a new row");
        yes(r.tick(17_100, false).remove == second, "the recorder heard no speech lately: removed at the next tick");

        // the tick does not end a voice that has only just started (the recorder's state is read on another thread)
        r = row();
        id = r.voiceStarted(1000).show;
        yes(r.tick(1000 + InstantRow.VOICE_SETTLE_MS, false).none() && r.tick(1001 + InstantRow.VOICE_SETTLE_MS, false).remove == id, "a voice just started is kept for a moment");

        // the end of a recording: counted before the tick can run, the row stays
        r = row();
        id = r.voiceStarted(0).show;
        r.handed(2000);                      //recorder thread, at once
        yes(r.tick(2001, false).none() && r.id() == id, "tick between the hand-over and the end of voice: kept");
        yes(r.voiceEnded(2002).none(), "end of voice: kept for the answer");

        // whatever the order of events, a row with nothing expected is gone after one tick
        java.util.Random rnd = new java.util.Random(414);
        boolean stuck = false;
        for (int run = 0; run < 2000 && !stuck; run++) {
            r = row();
            long now = 0;
            for (int i = 0; i < 40; i++) {
                now += rnd.nextInt(700);
                switch (rnd.nextInt(9)) {
                    case 0: r.voiceStarted(now); break;
                    case 1: r.voiceEnded(now); break;
                    case 2: r.handed(now); break;
                    case 3: r.answered(now); break;
                    case 4: r.dropped(now); break;
                    case 5: r.takeOver(now); r.afterTakeOver(now); break;
                    case 6: r.provisionalText(now); break;
                    case 7: r.removeOnly(); break;
                    default: r.tick(now, rnd.nextBoolean()); break;
                }
            }
            //everything stops: no voice, and the limits pass
            now += Math.max(InstantRow.PENDING_MAX_MS, InstantRow.VOICE_MAX_MS) + 1;
            r.tick(now, false);
            if (r.id() != 0) stuck = true;
        }
        yes(!stuck, "2000 random event orders: no row left once everything stopped");

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("InstantRowTest: all passed");
    }
}
