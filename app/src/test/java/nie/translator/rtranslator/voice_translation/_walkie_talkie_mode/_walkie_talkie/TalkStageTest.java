package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import java.util.Arrays;

/** The plain parts of the new conversation screen (setting talkStage). The sentences are made up. */
public class TalkStageTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    /** holds the phone at this tilt; @return how often the answer changed */
    private static int hold(FlatPhone p, double degrees, long from, long ms) {
        int changes = 0;
        for (long t = from; t <= from + ms; t += 100)
            if (p.feel(0, (float) (9.81 * Math.sin(Math.toRadians(degrees))), (float) (9.81 * Math.cos(Math.toRadians(degrees))), t)) changes++;
        return changes;
    }

    public static void main(String[] args) {
        FlatPhone p = new FlatPhone();
        check(hold(p, 40, 0, 5000) == 0 && !p.isFlat(), "read in the hand: not flat");
        check(hold(p, 3, 6000, 1000) == 0 && !p.isFlat(), "flat for a second only: not yet");
        check(hold(p, 40, 7100, 500) == 0 && hold(p, 3, 7700, 1400) == 0, "the time begins again after it was raised");
        check(hold(p, 3, 9200, 300) == 1 && p.isFlat(), "lying on the table: flat");
        check(hold(p, 20, 10000, 3000) == 0 && p.isFlat(), "a table that leans, a push: still flat");
        check(hold(p, 45, 14000, 400) == 0 && p.isFlat(), "a knock: still flat");
        check(hold(p, 3, 14500, 200) == 0 && hold(p, 45, 15000, 700) == 1 && !p.isFlat(), "picked up: not flat");
        check(hold(p, 180, 20000, 5000) == 0 && !p.isFlat(), "on its screen: not flat");
        check(!p.feel(0, 0, 0, 30000), "no reading: nothing");

        check(Arrays.equals(TalkWords.pick(new boolean[]{}), new int[]{-1, -1, -1}), "no rows");
        check(Arrays.equals(TalkWords.pick(new boolean[]{true}), new int[]{-1, -1, 0}), "the first voice");
        check(Arrays.equals(TalkWords.pick(new boolean[]{false, false, true}), new int[]{1, 0, 2}), "now, before, and what is heard");
        check(Arrays.equals(TalkWords.pick(new boolean[]{false, true, false}), new int[]{2, 0, -1}), "a heard row left behind is not what is heard now");

        boolean[] group = {false, false, true, false, false, false, true};   //now 5, before 4
        check(Arrays.equals(TalkWords.older(group, 4, 2), new int[]{1, 3}), "group: two more, oldest first, without the heard row left behind");
        check(TalkWords.older(group, 4, 0).length == 0 && TalkWords.older(group, 0, 2).length == 0 && TalkWords.older(group, -1, 2).length == 0, "none for two people, at the start, with one row");
        check(TalkWords.olderRoom(600, 1) == 2 && TalkWords.olderRoom(600, 1.75f) == 2, "a phone held upright has room for two, at the largest text as well");
        check(TalkWords.olderRoom(300, 1) == 1 && TalkWords.olderRoom(250, 1.75f) == 0 && TalkWords.olderRoom(0, 1) == 0, "a low screen: fewer or none");

        check(TalkWords.numbers("37.5度、150ml").size() == 2 && TalkWords.numbers("१५० ml").get(0)[1] == 3 && TalkWords.numbers(null).isEmpty(), "the numbers of a text");
        check(TalkWords.important("お茶を150ml飲みました", "") && TalkWords.important("三時に来ます", "") && TalkWords.important("頭が痛いです", ""), "a number, a number in kanji, a word about health");
        check(TalkWords.important("こんにちは", "Tôi bị sốt") && !TalkWords.important("おはようございます", "शुभ प्रभात") && !TalkWords.important(null, null), "on either side; a greeting is neither");
        for (String l : new String[]{"ja", "ne", "vi", "en", null}) check(!TalkWords.side(l).speak.isEmpty() && !TalkWords.side(l).check.isEmpty(), "words for " + l);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("TalkStageTest: all passed");
    }
}
