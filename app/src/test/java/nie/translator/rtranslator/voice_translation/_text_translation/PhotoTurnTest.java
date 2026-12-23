package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** magi.443: when a photo is read again turned round. */
public class PhotoTurnTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static List<PhotoFix.Char> read(String text, float sure) {
        List<PhotoFix.Char> l = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) l.add(new PhotoFix.Char(text.substring(i, i + 1), 1, 0, 0, 1, 1, sure));
        return l;
    }

    public static void main(String[] args) {
        List<PhotoFix.Char> good = read("面会時間は午後2時から", 0.9f);
        eq(PhotoTurn.others(Arrays.asList(0f, 1.5f, -2f), good).toString(), "[]", "a photo that reads well is read once");
        eq(PhotoTurn.others(Arrays.asList(179f, -178f, 180f), good).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "lines upside down");
        eq(PhotoTurn.others(Arrays.asList(90f, 89f, 0f), good).toString(), "[90, 270, 180, 30, 330, 60, 300, 120, 240, 150, 210]", "lines on their side");
        eq(PhotoTurn.others(Arrays.asList(0f), read("ミ公ロイ乙ム", 0.4f)).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "unsure characters");
        eq(PhotoTurn.others(new ArrayList<>(), new ArrayList<>()).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "nothing read");
        eq(PhotoTurn.others(Arrays.asList(0f), read("80Z", 0.9f)).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "no Japanese");
        List<PhotoFix.Char> mixed = read("面会時間は午後", 0.95f);
        mixed.addAll(read("ミ公ロ", 0.2f));
        eq(PhotoTurn.others(Arrays.asList(0f), mixed).isEmpty(), false, "a third doubtful: tried in the other directions");
        List<PhotoFix.Char> fine = read("面会時間は午後2時からです受付", 0.95f);
        fine.addAll(read("ミ公", 0.2f));
        eq(PhotoTurn.others(Arrays.asList(0f), fine).isEmpty(), true, "a few doubtful ones are normal");
        java.util.TreeSet<Integer> circle = new java.util.TreeSet<>(PhotoTurn.others(new ArrayList<>(), new ArrayList<>()));
        circle.add(0);
        eq(circle.toString(), "[0, 30, 60, 90, 120, 150, 180, 210, 240, 270, 300, 330]", "the whole circle in steps of 30 degrees");
        eq(PhotoTurn.settled(Arrays.asList(12f, 14f), good), true, "a slightly slanted reading is enough: the others are not tried");
        eq(PhotoTurn.settled(Arrays.asList(180f), good), false, "upside down lines are not settled, however sure");
        eq(PhotoTurn.score(good) > PhotoTurn.score(read("ミ公ロイ乙ムミ公ロイ乙", 0.4f)), true, "the surer reading wins");
        eq(PhotoTurn.score(read("ABCDEFGH", 0.99f)), 0.0, "only Japanese counts");
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
