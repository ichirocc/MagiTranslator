package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Run: javac + java nie.translator.rtranslator.voice_translation._text_translation.PhotoSecondTest */
public class PhotoSecondTest {
    private static int failures = 0;

    private static void check(String what, Object expected, Object got) {
        if (expected.equals(got)) return;
        failures++;
        System.out.println("FAIL " + what + "\n  expected " + expected + "\n  got      " + got);
    }

    /** a row of made-up text, each character 20 wide */
    private static PhotoMarks.Row row(int n, String text) {
        List<PhotoFix.Char> chars = new ArrayList<>();
        int x = 10, y = 40 * n;
        for (int i = 0; i < text.length(); i++, x += 20) if (text.charAt(i) != ' ') chars.add(new PhotoFix.Char(text.substring(i, i + 1), 0, x, y, x + 20, y + 20, 0.9f));
        return new PhotoMarks.Row(n, new PhotoLines.Line(text, 10, y, x, y + 20), chars);
    }

    /** "before>after" of every place offered; the text with all of them taken is the second reading there */
    private static String offers(String first, String second) {
        List<PhotoFix.Candidate> none = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Candidate c : found(first, second, none)) b.append(b.length() > 0 ? " " : "").append(c.before).append('>').append(c.after).append(c.number ? "#" : "");
        return b.toString();
    }

    private static List<PhotoFix.Candidate> found(String first, String second, List<PhotoFix.Candidate> offered) {
        String[] a = first.split("\n"), reads = second.split("\n");
        List<PhotoMarks.Row> rows = new ArrayList<>();
        for (int i = 0; i < a.length; i++) rows.add(row(i + 1, a[i]));
        for (int i = 0; i < reads.length; i++) if (reads[i].isEmpty()) reads[i] = null;
        List<PhotoFix.Char> chars = PhotoMarks.chars(rows);
        List<PhotoFix.Candidate> found = PhotoSecond.find(first, chars, PhotoFix.places(first, chars), reads, offered);
        for (PhotoFix.Candidate c : found) check("the place is right in " + first, c.before, first.substring(c.start, c.start + c.before.length()));
        return found;
    }

    public static void main(String[] args) {
        check("the same", "", offers("お茶を138ml飲みました。", "お茶を138ml飲みました。"));
        check("a figure", "三>二#", offers("三階のロビーへ行きます。", "二階のロビーへ行きます。"));
        check("digits", "7>1#", offers("血圧は 170 です。", "血圧は110です。"));
        check("a unit", " [>l#", offers("お茶を138m [飲みましたか。", "お茶を138ml飲みましたか。"));
        check("a unit, one letter", "し>ml#", offers("お茶を138し飲みましたか。", "お茶を138ml飲みましたか。"));
        check("a point", ">.#", offers("薬を05mg飲みます。", "薬を0.5mg飲みます。"));
        check("a colon", ">:#", offers("1030に起きました。", "10:30に起きました。"));
        check("a thousands comma says nothing", "", offers("費用は1000円です。", "費用は1,000円です。"));
        check("wide and narrow say nothing", "", offers("８時３０分：入浴", "8時30分:入浴"));
        check("letters of the same shape", "", offers("デ一タは二階です。", "データはニ階です。"));
        check("a negation read by the second", ">な", offers("今日は食べいでください。", "今日は食べないでください。"));
        check("a negation the second lost", "ない>", offers("今日は歩かないでください。", "今日は歩かでください。"));
        check("a space before a number stays", "3>8#", offers("体温 36.9です。", "体温86.9です。"));
        check("not / only", "不>下", offers("服薬は不可です。", "服薬は下可です。"));
        check("other words are left to the other checks", "", offers("配勝が始まります。", "配膳が始まります。"));
        check("another line is not compared", "", offers("お茶を138ml飲みました。", "2階の廊下を掃除"));
        check("no second reading", "", offers("8時に起きました。\n9時に食べました。", "\n9時に食べました。"));
        check("the second row", "9>8#", offers("8時に起きました。\n9時に食べました。", "8時に起きました。\n8時に食べました。"));
        check("a table's cells are not joined", "", offers("8:00\t30", "8:0030"));

        String text = "体温は36.9です。\n9時に食べました。";
        List<PhotoFix.Candidate> found = found(text, "体温は38.9です。\n8時に食べました。", new ArrayList<>());
        check("taken", "体温は38.9です。\n8時に食べました。", PhotoFix.applyAll(text, found));
        check("one already offered is not offered twice", 1, found(text, "体温は38.9です。\n8時に食べました。", found.subList(0, 1)).size());
        StringBuilder many = new StringBuilder(), other = new StringBuilder();
        for (int i = 0; i < 9; i++) { many.append("朝は3時に起きた。\n"); other.append("朝は8時に起きた。\n"); }
        check("not too many", PhotoSecond.MAX, found(many.toString().trim(), other.toString().trim(), new ArrayList<>()).size());

        PhotoMarks.Row words = row(1, "入浴しました"), number = row(2, "8時"), lost = row(3, "10錠");
        check("rows with digits first", Arrays.asList(1, 2, 0), PhotoSecond.wanted(Arrays.asList(words, number, lost), null));
        check("a row that lost crossed out characters is not read", Arrays.asList(1, 0), PhotoSecond.wanted(Arrays.asList(words, number, lost), Arrays.asList(words, number, row(3, "10錠"))));

        double[] flat = PhotoSecond.box(new float[]{10, 40, 210, 40, 210, 60, 10, 60});
        check("the box", "110 50 216 26 0", String.format("%.0f %.0f %.0f %.0f %.0f", flat[0], flat[1], flat[2], flat[3], flat[4]));
        double[] up = PhotoSecond.box(new float[]{0, 0, 100, 100, 90, 110, -10, 10});
        check("a slanting line", 45L, Math.round(up[4]));

        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("PhotoSecondTest OK");
    }
}
