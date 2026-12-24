package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The order in which a photo is read: tables row by row, a panel beside the main part, tiers of vertical writing. */
public class PhotoOrderTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** a line of characters 30 pixels wide; "_" is an empty place */
    private static PhotoMarks.Row row(int block, String text, int left, int top) {
        int size = 30;
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '_') chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left + i * size, top, left + (i + 1) * size, top + size, 0.9f));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text.replaceAll("_+", " "), left, top, left + text.length() * size, top + size), chars);
    }

    /** a vertical line, characters 30 pixels high from {@code top} down; "_" is an empty place */
    private static PhotoMarks.Row column(int block, String text, int left, int top) {
        int size = 30;
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '_') chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left, top + i * size, left + size, top + (i + 1) * size, 0.9f));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text.replaceAll("_+", ""), left, top, left + size, top + text.length() * size), chars);
    }

    private static String text(List<PhotoMarks.Row> rows) {
        return PhotoLines.join(PhotoMarks.blocks(rows)).replace("\n", "/");
    }

    /** the lines in order, blocks apart by "/" */
    private static String lines(List<PhotoMarks.Row> rows) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) b.append(i == 0 ? "" : rows.get(i).block == rows.get(i - 1).block ? " " : "/").append(rows.get(i).line.text);
        return b.toString();
    }

    public static void main(String[] args) {
        //a table of 3 columns and 4 rows, read by the recogniser column by column
        List<PhotoMarks.Row> table = Arrays.asList(
                row(0, "時刻", 0, 0), row(0, "7:30", 0, 50), row(0, "12:00", 0, 100), row(0, "18:00", 0, 150),
                row(1, "血圧", 200, 0), row(1, "138/82", 200, 50), row(1, "120/70", 200, 100), row(1, "125/80", 200, 150),
                row(2, "薬", 450, 0), row(2, "朝の薬", 450, 50), row(2, "昼の薬", 450, 100), row(2, "夕の薬", 450, 150));
        eq(text(PhotoOrder.order(table)), "時刻/血圧/薬/7:30/138/82/朝の薬/12:00/120/70/昼の薬/18:00/125/80/夕の薬", "a table read column by column comes row by row");
        //the same table, already row by row: left as it is
        List<PhotoMarks.Row> byRow = new ArrayList<>();
        for (int r = 0; r < 4; r++) for (int c = 0; c < 3; c++) byRow.add(table.get(c * 4 + r).in(r * 3 + c));
        eq(PhotoOrder.order(byRow) == byRow, true, "a table already read row by row is left alone");
        //a cell of two lines stays one cell
        List<PhotoMarks.Row> twoLines = Arrays.asList(
                row(0, "日付", 0, 0), row(0, "12/20", 0, 50), row(0, "08:30", 0, 80), row(0, "12/20", 0, 150), row(0, "08:40", 0, 180), row(0, "12/20", 0, 250),
                row(1, "生活", 200, 0), row(1, "口腔ケア", 200, 50), row(1, "ベッドに", 200, 150), row(1, "入る", 200, 180), row(1, "排泄", 200, 250),
                row(2, "様子", 450, 0), row(2, "うがいをする。", 450, 50), row(2, "席へ移動する。", 450, 150), row(2, "誘導する。", 450, 250));
        eq(lines(PhotoOrder.order(twoLines)), "日付/生活/様子/12/20 08:30/口腔ケア/うがいをする。/12/20 08:40/ベッドに 入る/席へ移動する。/12/20/排泄/誘導する。", "the lines of one cell stay together");
        //two columns of running text side by side: not a table
        List<PhotoMarks.Row> columns = Arrays.asList(
                row(0, "入浴は中止です。", 0, 0), row(0, "体調の悪い方は", 0, 50), row(0, "職員へ伝えて", 0, 100), row(0, "ください。", 0, 150),
                row(1, "明日の朝食は", 400, 0), row(1, "7時30分から", 400, 50), row(1, "です。食後に", 400, 100), row(1, "体温を測ります。", 400, 150));
        eq(PhotoOrder.order(columns) == columns, true, "two columns of text are left alone");
        //a plain paragraph, a short list
        List<PhotoMarks.Row> paragraph = Arrays.asList(row(0, "今日は雨なので", 0, 0), row(0, "散歩は中止です。", 0, 40), row(0, "体操をします。", 0, 80));
        eq(PhotoOrder.order(paragraph) == paragraph, true, "a paragraph is left alone");
        List<PhotoMarks.Row> list = Arrays.asList(row(0, "1 歯みがき", 0, 0), row(1, "2 着替え", 0, 60), row(2, "3 朝食", 0, 120), row(3, "4 服薬", 0, 180));
        eq(PhotoOrder.order(list) == list, true, "a list is left alone");
        //a screen: a list of names on the left, the record on the right, read line by line across both
        List<PhotoMarks.Row> screen = Arrays.asList(
                row(0, "利用者", 0, 0), row(1, "日々の記録", 300, 10), row(2, "青木", 0, 60), row(3, "08:30 起床される。", 300, 80),
                row(4, "森田", 0, 120), row(5, "09:00 体操に参加。", 300, 150), row(6, "加納", 0, 180), row(7, "10:00 お茶を飲む。", 300, 220),
                row(8, "井出", 0, 240), row(9, "11:00 歌の会。", 300, 290), row(10, "早川", 0, 300));
        eq(text(PhotoOrder.order(screen)), "利用者/青木/森田/加納/井出/早川/日々の記録/08:30 起床される。/09:00 体操に参加。/10:00 お茶を飲む。/11:00 歌の会。", "a list beside the record is read on its own");
        //vertical writing in two tiers; the recogniser joined each upper column with the one below it
        List<PhotoMarks.Row> tiers = Arrays.asList(
                column(0, "市内の介_染症に備", 300, 0), column(0, "二十四日_が開かれ", 250, 0), column(1, "施設長は_切だと話", 100, 0), column(1, "の体調の_次回は一", 50, 0));
        eq(lines(PhotoOrder.order(tiers)), "市内の介 二十四日 施設長は の体調の/染症に備 が開かれ 切だと話 次回は一", "vertical tiers from the top, columns from the right");
        //the recogniser cut the tiers itself but gave the columns from the left
        List<PhotoMarks.Row> cut = Arrays.asList(column(0, "順を確か", 0, 0), column(0, "開く予定", 0, 200), column(1, "手洗いと", 50, 0), column(1, "次回は一", 50, 200), column(2, "市内の介", 100, 0), column(2, "施設長は", 100, 200));
        eq(lines(PhotoOrder.order(cut)), "市内の介 手洗いと 順を確か/施設長は 次回は一 開く予定", "tiers already cut, columns put from the right");
        //one tier of vertical writing in the right order: left alone
        List<PhotoMarks.Row> right = Arrays.asList(column(0, "市内の介", 100, 0), column(0, "手洗いと", 50, 0), column(0, "順を確か", 0, 0));
        eq(PhotoOrder.order(right) == right, true, "vertical writing in order is left alone");
        if (failed > 0) {
            System.out.println(failed + " FAILED");
            System.exit(1);
        }
        System.out.println("all ok");
    }
}
