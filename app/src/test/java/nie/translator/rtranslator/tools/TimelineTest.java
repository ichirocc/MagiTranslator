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
        Timeline.recognised(t0 + 4000, 0, "こんにちは。");
        List<Timeline.Entry> one = Timeline.take("こんにちは。", t0 + 4100);
        yes(one.size() == 1 && one.get(0).speechStart == t0, "one part found by its text");
        String line = Timeline.line(one, t0 + 4100, t0 + 4400);
        yes(line.contains("cut") && line.contains("(+2.9 s)") && line.contains("translation end") && line.contains("(+4.4 s)"), "line: " + line);
        yes(Timeline.take("こんにちは。", t0 + 4200).isEmpty(), "taken once");
        // magi.531: the last voice before the cut; not written when unknown or outside the part
        yes(!line.contains("last voice"), "last voice unknown: not written");
        float[] quiet = new float[4];
        Timeline.audio(quiet, t0 + 5000, t0 + 6200, t0 + 7700);
        Timeline.queued(quiet, t0 + 7700, 0);
        Timeline.recognised(t0 + 8000, 0, "おはよう。");
        String withVoice = Timeline.line(Timeline.take("おはよう。", t0 + 8100), t0 + 8100, t0 + 8500);
        yes(withVoice.contains("last voice") && withVoice.contains("(+1.2 s), cut") && withVoice.contains("(+2.7 s)"), "last voice: " + withVoice);
        yes(new Timeline.Entry(t0 + 5000, t0 + 4000, t0 + 7700).lastVoice == 0 && new Timeline.Entry(t0 + 5000, t0 + 9000, t0 + 7700).lastVoice == 0, "a voice outside the part is not taken");
        // magi.531: the tag of a text: the same within a run, another with another salt, never the plain hash
        byte[] s1 = LogId.newSalt(), s2 = LogId.newSalt();
        yes(LogId.of("はい。").equals(LogId.of(" はい。 ")) && LogId.of("はい。").matches("[0-9a-f]{6}"), "tag: same text, same tag");
        yes(!java.util.Arrays.equals(s1, s2), "tag: a new salt each time");
        int same = 0;
        for (int i = 0; i < 50; i++) if (LogId.of("文" + i, s1).equals(LogId.of("文" + i, s2))) same++;
        yes(same <= 1, "tag: another salt, other tags");
        yes("-".equals(LogId.of(null)), "tag: no text");
        // two parts joined (a held part): earliest first
        Timeline.handed(t0 + 10000, t0 + 13000);
        Timeline.handed(t0 + 14000, t0 + 16000);
        Timeline.recognised(t0 + 14000, 0, "古田さんを");
        Timeline.recognised(t0 + 17000, 0, "お風呂に連れて行ってください。");
        List<Timeline.Entry> two = Timeline.take("古田さんをお風呂に連れて行ってください。", t0 + 17100);
        yes(two.size() == 2 && two.get(0).speechStart == t0 + 10000, "joined sentence: both parts, earliest first");
        // nothing recognised: the part is still answered (order kept)
        Timeline.handed(t0 + 20000, t0 + 21000);
        Timeline.handed(t0 + 22000, t0 + 23000);
        Timeline.recognised(t0 + 21500, 0, "[(und)]");
        Timeline.recognised(t0 + 24000, 0, "はい。", "हो");
        List<Timeline.Entry> yes = Timeline.take("हो", t0 + 24100);
        yes(yes.size() == 1 && yes.get(0).speechStart == t0 + 22000, "a dropped part keeps the order; the other row matches");
        yes(Timeline.line(Timeline.take("unknown", t0), t0, t0 + 500).contains("speech start ?"), "unknown: times known only");
        // magi.221: audio the service did not recognise (a cancelled recording) does not shift the next part's times
        float[] cancelled = new float[10], spoken = new float[10];
        Timeline.audio(cancelled, t0 + 30000, 0, t0 + 31000);
        Timeline.audio(spoken, t0 + 40000, 0, t0 + 41000);
        Timeline.queued(spoken, t0 + 41000, 0);
        Timeline.recognised(t0 + 42000, 0, "ありがとう。");
        List<Timeline.Entry> own = Timeline.take("ありがとう。", t0 + 42100);
        yes(own.size() == 1 && own.get(0).speechStart == t0 + 40000, "the recognised audio's own times, not the cancelled one's");
        Timeline.queued(new float[3], t0 + 50000, 0);   // unknown audio: still one answer
        Timeline.recognised(t0 + 51000, 0, "はい。");
        yes(Timeline.take("はい。", t0 + 51100).get(0).speechStart == 0, "unknown audio: speech start unknown, order kept");
        // magi.421: a sentence cut out of a recognised part: the part found by containing it, and kept for the next sentence
        Timeline.handed(t0 + 60000, t0 + 63000);
        Timeline.recognised(t0 + 64000, 0, "お茶です。熱いですよ。");
        List<Timeline.Entry> cut1 = Timeline.take("お茶です。", t0 + 64100);
        yes(cut1.size() == 1 && cut1.get(0).speechStart == t0 + 60000, "a sentence inside a part: the part's times");
        List<Timeline.Entry> cut2 = Timeline.take("熱いですよ。", t0 + 64200);
        yes(cut2.size() == 1 && cut2.get(0).speechStart == t0 + 60000, "the part's next sentence: same times");
        yes(Timeline.take("お", t0 + 64300).isEmpty(), "one char: not matched inside a part");
        // a recording cut where another person speaks: every part has the recording's times, and one answer each
        float[] talk = new float[10];
        float[][] parts = {new float[4], new float[6]};
        Timeline.audio(talk, t0 + 70000, 0, t0 + 75000);
        Timeline.split(talk, parts);
        for (float[] p : parts) Timeline.queued(p, t0 + 75400, 0);
        Timeline.recognised(t0 + 76000, 0, "薬は飲みましたか。");
        Timeline.recognised(t0 + 77000, 0, "औषधि खाएँ।");
        yes(Timeline.take("औषधि खाएँ।", t0 + 77100).get(0).speechStart == t0 + 70000
                && Timeline.take("薬は飲みましたか。", t0 + 77200).get(0).cut == t0 + 75000, "both parts of a cut recording: its times");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
