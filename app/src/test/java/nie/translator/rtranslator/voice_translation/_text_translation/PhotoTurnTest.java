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
        eq(PhotoTurn.others(Arrays.asList(179f, -178f, 180f), good).toString(), "[180]", "lines upside down");
        eq(PhotoTurn.others(Arrays.asList(90f, 89f, 0f), good).toString(), "[90, 270]", "lines on their side");
        eq(PhotoTurn.others(Arrays.asList(0f), read("ミ公ロイ乙ム", 0.4f)).toString(), "[180, 90, 270]", "unsure characters");
        eq(PhotoTurn.others(new ArrayList<>(), new ArrayList<>()).toString(), "[180, 90, 270]", "nothing read");
        eq(PhotoTurn.others(Arrays.asList(0f), read("80Z", 0.9f)).toString(), "[180, 90, 270]", "no Japanese");
        eq(PhotoTurn.score(good) > PhotoTurn.score(read("ミ公ロイ乙ムミ公ロイ乙", 0.4f)), true, "the surer reading wins");
        eq(PhotoTurn.score(read("ABCDEFGH", 0.99f)), 0.0, "only Japanese counts");
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
