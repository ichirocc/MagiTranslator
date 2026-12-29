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

    private static List<double[]> ways(double... degrees) {
        List<double[]> l = new ArrayList<>();
        for (double d : degrees) l.add(new double[]{d, 300});
        return l;
    }

    public static void main(String[] args) {
        List<PhotoFix.Char> good = read("面会時間は午後2時から", 0.9f);
        eq(PhotoTurn.others(Arrays.asList(0f, 1.5f, -2f), good, false).toString(), "[]", "a photo that reads well is read once");
        eq(PhotoTurn.others(Arrays.asList(179f, -178f, 180f), good, false).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "lines upside down");
        eq(PhotoTurn.others(Arrays.asList(90f, 89f, 0f), good, false).toString(), "[90, 270, 180, 30, 330, 60, 300, 120, 240, 150, 210]", "lines on their side");
        eq(PhotoTurn.others(Arrays.asList(0f), read("ミ公ロイ乙ム", 0.4f), false).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "unsure characters");
        eq(PhotoTurn.others(new ArrayList<>(), new ArrayList<>(), false).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "nothing read");
        eq(PhotoTurn.others(Arrays.asList(0f), read("80Z", 0.9f), false).toString(), "[180, 90, 270, 30, 330, 60, 300, 120, 240, 150, 210]", "no Japanese");
        List<PhotoFix.Char> mixed = read("面会時間は午後", 0.95f);
        mixed.addAll(read("ミ公ロ", 0.2f));
        eq(PhotoTurn.others(Arrays.asList(0f), mixed, false).isEmpty(), false, "a third doubtful: tried in the other directions");
        List<PhotoFix.Char> fine = read("面会時間は午後2時からです受付", 0.95f);
        fine.addAll(read("ミ公", 0.2f));
        eq(PhotoTurn.others(Arrays.asList(0f), fine, false).isEmpty(), true, "a few doubtful ones are normal");
        java.util.TreeSet<Integer> circle = new java.util.TreeSet<>(PhotoTurn.others(new ArrayList<>(), new ArrayList<>(), false));
        circle.add(0);
        eq(circle.toString(), "[0, 30, 60, 90, 120, 150, 180, 210, 240, 270, 300, 330]", "the whole circle in steps of 30 degrees");
        eq(PhotoTurn.settled(Arrays.asList(12f, 14f), good), true, "a slightly slanted reading is enough: the others are not tried");
        eq(PhotoTurn.settled(Arrays.asList(180f), good), false, "upside down lines are not settled, however sure");
        eq(PhotoTurn.score(good) > PhotoTurn.score(read("ミ公ロイ乙ムミ公ロイ乙", 0.4f)), true, "the surer reading wins");
        eq(PhotoTurn.score(read("ABCDEFGH", 0.99f)), 0.0, "only Japanese counts");
        eq(PhotoTurn.others(Arrays.asList(0f), read("ミ公ロイ乙ム", 0.4f), true).toString(), "[180, 90, 270]", "laid by its lines: only the quarter turns are left");
        eq(Double.isNaN(PhotoTurn.common(ways(0, 90, 45, -60, 130))) + " " + PhotoTurn.common(ways(0, 0, 0)), "true 0.0", "no common way is not level");
        //a screen photographed on its side: the steps stopped with its lines running down
        double side = PhotoTurn.way(ways(107, 105, 109, 104, 111, 12));
        eq(side > 100 && side < 112, true, "the way of most lines");
        eq(PhotoTurn.straight(107, 330), 223, "the rest of the turn is made up");
        eq(PhotoTurn.straight(-107, 330), 77, "also the other way");
        eq(PhotoTurn.straight(12, 330), -1, "a small slant is for PhotoLevel");
        eq(Math.abs(PhotoTurn.way(ways(179, -179, 178, -178))) > 177, true, "upside down, on both sides of 180");
        eq(PhotoTurn.way(ways(0, 90, 45, -60, 130)), 0.0, "lines going all ways");
        eq(PhotoTurn.way(ways(107, 107)), 0.0, "two lines say too little");
        eq(PhotoTurn.straighter(100, 92, 107), true, "level is taken when it reads nearly as well");
        eq(PhotoTurn.straighter(100, 80, 107), false, "not when it reads worse");
        eq(PhotoTurn.straighter(100, 100, 90), false, "vertical writing stays unless it reads better turned");
        eq(PhotoTurn.straighter(100, 110, -90), true, "print on its side is turned");
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
