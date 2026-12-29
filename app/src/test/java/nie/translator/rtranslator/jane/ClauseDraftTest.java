package nie.translator.rtranslator.jane;

import nie.translator.rtranslator.tools.InstantRow;
import nie.translator.rtranslator.tools.UtteranceTimeline;

/** Plain main: which first clause is translated ahead (setting clauseDraft), and that its draft never stands for another sentence. */
public class ClauseDraftTest {
    static int failures = 0;

    static void yes(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAILED: " + what); } }

    static String first(String heard) { return ClauseDraft.first(heard, nie.translator.rtranslator.tools.StaleQueueDrop::keep); }

    static Alternatives.Model says(String out) {
        return new Alternatives.Model() {
            @Override public String complete(String prompt, int max, float temperature, long seed) { return out; }
            @Override public float score(String prompt, String text) { return 0; }
        };
    }

    /** the service's part: a row, the utterance being said, the draft */
    static final class Screen {
        final UtteranceTimeline said = new UtteranceTimeline(line -> { });
        long next = -2, now = 0;
        final InstantRow row = new InstantRow(() -> next--);
        final ClauseDraft clause = new ClauseDraft();
        String line = "";

        int speak() { now += 1000; int u = said.voiceStart(now); row.voiceStarted(now); line = "listening"; return u; }
        /** as WalkieTalkieService.showClause */
        boolean draft(int utterance, String first, String text) {
            if (said.openId() != utterance || row.id() == 0 || !row.provisionalText(now)) return false;
            clause.shown(row.id(), first, text);
            line = clause.lineFor(row.id(), first, "…");
            return true;
        }
        int end() { now += 1000; int u = said.handedToRecogniser(now); row.handed(now); row.voiceEnded(now); return u; }
        /** as earlyBubble */
        void recognised(int u, String text) {
            now += 500;
            row.answered(now);
            said.recognised(now, u, "p", text);
            long taken = row.takeOver(now);
            line = clause.lineFor(taken, text, "…");
            if (taken != 0) clause.clear();
        }
    }

    public static void main(String[] args) throws Exception {
        yes("足元がぬれているので、".equals(first("足元がぬれているので、ひとりで歩かせ")), "a clause that stands alone: " + first("足元がぬれているので、ひとりで歩かせ"));
        for (String t : new String[]{null, "", "この薬は食前に飲ませない", "足元がぬれているので、", "ご飯を食べてから散歩に行きます",
                "薬は飲みましたので、お茶をお願いします", "三時に先生が来ますから、それまで待って", "足が痛いと言っていますので、先生を呼んで", "お風呂には入れませんので、体をふいて"})
            yes(first(t) == null, "waits for the whole sentence: " + t);
        yes(first("今日はとても天気がいいので、".repeat(8) + "散歩に行きましょう") == null, "a long talk");

        String read = "足元がぬれているので、";
        yes("Vì sàn ướt nên,".equals(ClauseDraft.translate(says("Vì sàn ướt nên,"), "vi", read, null, () -> false)), "vi");
        yes(ClauseDraft.translate(says("भुइँ भिजेको छ, त्यसैले"), "ne", read, null, null) != null, "ne");
        yes(ClauseDraft.translate(says("Vì sàn ướt"), "vi", read, null, () -> true) == null, "stopped");
        for (String bad : new String[]{"", null, "足元が", "भुइँ भिजेको", "Vì sàn ướt\nVì sàn"}) yes(ClauseDraft.translate(says(bad), "vi", read, null, null) == null, "not vi: " + bad);
        yes(ClauseDraft.translate(says("Tôi đang bám vào tay vịn, nhưng"), "vi", "手すりにつかまっていますが、", null, null) == null
                && ClauseDraft.translate(says("म रेलिङमा समातिरहेको छु, तर,"), "ne", "手すりにつかまっていますが、", null, null) == null, "I, where nobody said so");
        yes(ClauseDraft.translate(says("Tôi sẽ đi cùng nên"), "vi", "私が一緒に行きますので、", null, null) != null, "I, said");
        yes(ClauseDraft.translate(says("Because the floor is wet"), "ne", read, null, null) == null, "not ne");

        String first = "足元がぬれているので、", whole = "足元がぬれているので、ひとりで歩かせないでください。";
        Screen s = new Screen();   // the ordinary way
        int u = s.speak();
        yes(s.draft(u, first, "Vì sàn ướt nên") && s.line.equals("Vì sàn ướt nên …"), "shown while speaking: " + s.line);
        s.recognised(s.end(), whole);
        yes(s.line.equals("Vì sàn ướt nên …"), "kept until the sentence's own translation");

        s = new Screen();   // the recognised text changed
        s.draft(s.speak(), first, "X");
        s.recognised(s.end(), "足元がふるえているので、ひとりで歩かせないでください。");
        yes(s.line.equals("…"), "another beginning: the draft goes");

        s = new Screen();   // the draft comes after the sentence was handed on, or while the next one is said
        u = s.speak();
        int ended = s.end();
        yes(!s.draft(u, first, "X"), "late: not shown");
        int v = s.speak();
        yes(!s.draft(u, first, "X"), "never in the next utterance's row");
        yes(!s.draft(v, first, "X"), "nor while the row stands for the one before too");
        s.recognised(ended, whole);
        yes(s.line.equals("…"), "nothing of it left");

        s = new Screen();   // cancelled
        u = s.speak();
        s.draft(u, first, "X");
        s.said.reset(s.now, "cancelled"); s.row.reset();
        yes(!s.draft(u, first, "Y"), "cancelled: not shown");
        s.speak();
        s.recognised(s.end(), whole);
        yes(s.line.equals("…"), "the same words said again in a new row start anew");

        yes(new ClauseDraft().lineFor(0, whole, "…").equals("…"), "no draft");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ClauseDraftTest: all passed");
    }
}
