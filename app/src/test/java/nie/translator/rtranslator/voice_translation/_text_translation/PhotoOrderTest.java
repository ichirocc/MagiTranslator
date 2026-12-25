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

    /** a line in the box a recogniser gave, its characters side by side */
    private static PhotoMarks.Row box(int block, String text, int left, int top, int right, int bottom) {
        List<PhotoFix.Char> chars = new ArrayList<>();
        int n = text.length();
        for (int i = 0; i < n; i++) chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left + i * (right - left) / n, top, left + (i + 1) * (right - left) / n, bottom, 0.9f));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text, left, top, right, bottom), chars);
    }

    /** a vertical line, characters 30 pixels high from {@code top} down; "_" is an empty place */
    private static PhotoMarks.Row column(int block, String text, int left, int top) {
        int size = 30;
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '_') chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left, top + i * size, left + size, top + (i + 1) * size, 0.9f));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text.replaceAll("_+", ""), left, top, left + size, top + text.length() * size), chars);
    }

    /** the page turned: {@code slope} pixels down for each pixel to the right */
    private static List<PhotoMarks.Row> tilted(List<PhotoMarks.Row> rows, double slope) {
        double a = Math.atan(slope), cos = Math.cos(a), sin = Math.sin(a);
        List<PhotoMarks.Row> out = new ArrayList<>();
        for (PhotoMarks.Row r : rows) {
            float[] corners = new float[8];
            int[] line = turned(r.line.left, r.line.top, r.line.right, r.line.bottom, cos, sin, corners);
            List<PhotoFix.Char> chars = new ArrayList<>();
            for (PhotoFix.Char c : r.chars) {
                int[] b = turned(c.left, c.top, c.right, c.bottom, cos, sin, new float[8]);
                chars.add(new PhotoFix.Char(c.text, 1, b[0], b[1], b[2], b[3], c.sure));
            }
            out.add(new PhotoMarks.Row(r.block, new PhotoLines.Line(r.line.text, line[0], line[1], line[2], line[3]), chars, PhotoLevel.alongLine(corners, r.vertical())));
        }
        return out;
    }

    /** the box around the turned box; {@code corners}: where its corners come to stand */
    private static int[] turned(int left, int top, int right, int bottom, double cos, double sin, float[] corners) {
        int[] x = {left, right, right, left}, y = {top, top, bottom, bottom};
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (int i = 0; i < 4; i++) {
            double px = x[i] * cos - y[i] * sin + 200, py = x[i] * sin + y[i] * cos + 200;
            corners[2 * i] = (float) px;
            corners[2 * i + 1] = (float) py;
            l = Math.min(l, px);
            r = Math.max(r, px);
            t = Math.min(t, py);
            b = Math.max(b, py);
        }
        return new int[]{(int) Math.round(l), (int) Math.round(t), (int) Math.round(r), (int) Math.round(b)};
    }

    /** as a recogniser may give them: the blocks by the height of their first line in the photo */
    private static List<PhotoMarks.Row> byHeight(List<PhotoMarks.Row> rows) {
        List<List<PhotoMarks.Row>> blocks = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            if (i == 0 || rows.get(i).block != rows.get(i - 1).block) blocks.add(new ArrayList<>());
            blocks.get(blocks.size() - 1).add(rows.get(i));
        }
        blocks.sort((a, b) -> Integer.compare(a.get(0).line.top, b.get(0).line.top));
        List<PhotoMarks.Row> out = new ArrayList<>();
        for (List<PhotoMarks.Row> b : blocks) out.addAll(b);
        return out;
    }

    /** the cells of a table row by row, a block each; null: empty, "/": the next line of the cell */
    private static List<PhotoMarks.Row> cells(int[] lefts, String[][] rows) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        int top = 0, block = 0;
        for (String[] r : rows) {
            int most = 1;
            for (int c = 0; c < r.length; c++) {
                if (r[c] == null) continue;
                String[] lines = r[c].split("/");
                for (int i = 0; i < lines.length; i++) out.add(row(block, lines[i], lefts[c], top + i * 40));
                block++;
                most = Math.max(most, lines.length);
            }
            top += most * 40 + 20;
        }
        return out;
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
        //magi.507: the rooms of a table are no times
        List<PhotoMarks.Row> rooms = Arrays.asList(
                row(0, "時刻", 0, 0), row(0, "0730", 0, 50), row(0, "12:00", 0, 100), row(0, "18:00", 0, 150),
                row(1, "部屋", 200, 0), row(1, "1012", 200, 50), row(1, "1105", 200, 100), row(1, "1120", 200, 150),
                row(2, "名前", 450, 0), row(2, "山田", 450, 50), row(2, "佐藤", 450, 100), row(2, "鈴木", 450, 150));
        String read = PhotoLines.join(PhotoMarks.blocks(PhotoOrder.order(rooms)));
        StringBuilder looked = new StringBuilder();
        for (PhotoFix.Candidate c : PhotoShapes.find(read, new ArrayList<>(), PhotoOrder.cells(PhotoOrder.order(rooms)))) looked.append(c.before).append('/');
        eq(looked.toString(), "0730/", "from the lines read: the time without its colon, not the rooms; text " + read.replace("\n", "|"));
        eq(PhotoShapes.find(read, new ArrayList<>()).size(), 4, "without the table all four were marked");
        //the cells of a table for a copy that keeps them (tabs between the cells)
        eq(PhotoOrder.tabbed(PhotoOrder.cells(table)), "時刻\t血圧\t薬\n7:30\t138/82\t朝の薬\n12:00\t120/70\t昼の薬\n18:00\t125/80\t夕の薬", "a table as cells");
        eq(PhotoOrder.tabbed(PhotoOrder.cells(twoLines)), "日付\t生活\t様子\n12/20 08:30\t口腔ケア\tうがいをする。\n12/20 08:40\tベッドに入る\t席へ移動する。\n12/20\t排泄\t誘導する。", "a cell of two lines is one cell");
        //a space inside a cell, cut by the recogniser, is no column
        List<PhotoMarks.Row> spaced = Arrays.asList(
                row(0, "時刻", 0, 0), row(1, "内容", 200, 0), row(2, "担当", 600, 0),
                row(0, "7:30", 0, 50), row(1, "朝食後", 200, 50), row(3, "薬1錠", 295, 50), row(2, "山田", 600, 50),
                row(0, "12:00", 0, 100), row(1, "昼食後", 200, 100), row(3, "薬2錠", 295, 100), row(2, "佐藤", 600, 100),
                row(0, "18:00", 0, 150), row(1, "夕食後", 200, 150), row(3, "薬1錠", 295, 150), row(2, "鈴木", 600, 150));
        eq(PhotoOrder.tabbed(PhotoOrder.cells(spaced)), "時刻\t内容\t担当\n7:30\t朝食後薬1錠\t山田\n12:00\t昼食後薬2錠\t佐藤\n18:00\t夕食後薬1錠\t鈴木", "two words of a cell stay one cell");
        //with ruled lines: the cells are those of the grid, an empty one stays
        int w = 700, h = 210;
        int[] g = new int[w * h];
        Arrays.fill(g, 245);
        for (int y : new int[]{40, 90, 140, 200}) for (int x = 0; x < w; x++) g[y * w + x] = 40;
        for (int x : new int[]{1, 150, 400, 690}) for (int y = 0; y < h; y++) g[y * w + x] = 40;
        PhotoRules rules = PhotoRules.of(g, w, h);
        eq(rules.across.size() + "/" + rules.down.size(), "4/4", "ruled lines found");
        List<PhotoMarks.Row> ruled = Arrays.asList(
                row(0, "表題", 250, 5),
                row(1, "7:30", 20, 50), row(1, "朝食後", 160, 50), row(1, "山田", 420, 50),
                row(1, "12:00", 20, 100), row(1, "佐藤", 420, 100),
                row(1, "18:00", 20, 150), row(1, "夕食", 160, 150), row(1, "後", 160, 170), row(1, "鈴木", 420, 150));
        eq(PhotoOrder.tabbed(PhotoOrder.cells(ruled, rules)), "表題\n7:30\t朝食後\t山田\n12:00\t\t佐藤\n18:00\t夕食後\t鈴木", "cells by the ruled lines");

        //two columns of running text side by side: not a table
        List<PhotoMarks.Row> columns = Arrays.asList(
                row(0, "入浴は中止です。", 0, 0), row(0, "体調の悪い方は", 0, 50), row(0, "職員へ伝えて", 0, 100), row(0, "ください。", 0, 150),
                row(1, "明日の朝食は", 400, 0), row(1, "7時30分から", 400, 50), row(1, "です。食後に", 400, 100), row(1, "体温を測ります。", 400, 150));
        eq(PhotoOrder.order(columns) == columns, true, "two columns of text are left alone");
        eq(PhotoOrder.cells(columns, null) == null, true, "running text is no table");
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
        //a record table of an old program (boxes as a recogniser gave them): name and time beside a long cell; the rule
        //between two rows is thinner than the gap between lines, so one block runs on into the next row and only its lines
        //begin beside the next name. Read as given, not as a list beside the record.
        List<PhotoMarks.Row> program = Arrays.asList(
                box(0, "日中の様子", 344, 6, 433, 26), box(1, "利用者名", 40, 29, 114, 49), box(1, "見本花子", 4, 49, 97, 71),
                box(2, "時間", 178, 29, 217, 50), box(2, "11:00", 156, 51, 207, 68), box(3, "内容", 485, 30, 523, 50),
                box(4, "入院中の様子。", 246, 50, 721, 69), box(4, "熱は下がった。", 246, 70, 732, 88), box(4, "退院の見込み。", 245, 88, 418, 108),
                box(4, "娘さまが来る。", 245, 108, 717, 129), box(4, "十分で帰る。", 245, 126, 732, 150), box(4, "袋を渡される。", 244, 145, 734, 169),
                box(4, "職員の分もある。", 245, 165, 734, 187), box(4, "冷蔵庫に入れた。", 245, 183, 734, 206), box(4, "伝えた", 245, 203, 282, 224),
                box(5, "例田", 4, 108, 44, 129), box(6, "一郎", 52, 109, 96, 129), box(7, "10:00", 155, 110, 207, 127),
                box(8, "17:00", 156, 244, 207, 262), box(9, "夕食後に呼ばれる。", 245, 244, 731, 264), box(9, "袋を見せられる。", 245, 262, 731, 282),
                box(9, "自分で渡す。", 244, 282, 669, 302));
        eq(text(PhotoOrder.order(program)), text(program), "a record table whose long cell runs on into the next row keeps its rows");
        //a list of two columns (name and room) beside running text: its lines are beside some line of the text only by chance
        List<PhotoMarks.Row> beside = new ArrayList<>();
        String[] names = {"青木", "森田", "加納", "井出", "早川", "例田", "見本", "架空"};
        String[][] parts = {{"起床時から顔が赤く検温する", "。ナースへ報告して様子を見", "る。水分は飲まれた。"}, {"冷却を中止する。吸引は行わず", "に様子を見ることになった。"},
                {"むせはなかったが時間がかかる", "ため半分ほどで終わりにした", "。口の中を確かめて休まれ", "る。"}};
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            beside.add(row(2 * i, names[i], 0, i * 60));
            beside.add(row(2 * i + 1, "10" + (i + 1), 150, i * 60));
        }
        for (int p = 0, top = 0; p < 3; top += parts[p].length * 36 + 39, p++)
            for (int i = 0; i < parts[p].length; i++) {
                beside.add(row(20 + p, parts[p][i], 480, top + i * 36));
                words.append(parts[p][i]);
            }
        beside.sort((a, b) -> a.line.top != b.line.top ? Integer.compare(a.line.top, b.line.top) : Integer.compare(a.line.left, b.line.left));
        eq(text(PhotoOrder.order(beside)).replace("/", "").contains(words), true, "a list of two columns is not read into the text beside it");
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
        //PR 169's desk check: the last line of a sentence and a title are short, no line of their own shape
        List<PhotoMarks.Row> title = Arrays.asList(column(0, "題名", 200, 0), column(1, "本文の一行目です", 100, 0), column(1, "本文の二行目です", 50, 0));
        eq(PhotoOrder.order(title) == title, true, "a title of two characters stays before the vertical text");
        List<PhotoMarks.Row> last = Arrays.asList(column(0, "昨日は散歩に行きまし", 100, 0), column(0, "た。", 50, 0), column(1, "今日は休みです", 0, 0));
        eq(PhotoOrder.order(last) == last, true, "the last two characters of a vertical sentence stay after it");
        List<PhotoMarks.Row> one = Arrays.asList(column(0, "今日は休みです", 0, 0), column(1, "。", 50, 0), column(1, "昨日は散歩に行きました", 100, 0));
        eq(lines(PhotoOrder.order(one)), "昨日は散歩に行きました 。 今日は休みです", "from the left: a line of one character is put in its place too");
        for (double slope : new double[]{-0.035, 0.035}) {
            List<PhotoMarks.Row> askew = tilted(title, slope);
            eq(PhotoOrder.order(askew) == askew, true, "vertical text askew by " + slope + " is left alone");
        }
        List<PhotoMarks.Row> heading = Arrays.asList(column(0, "昨日は散歩に行き", 50, 100), column(0, "今日は休みです", 100, 100), column(0, "明日は晴れます", 0, 100), row(1, "お知らせです", 0, 0));
        eq(lines(PhotoOrder.order(heading)), "お知らせです/今日は休みです 昨日は散歩に行き 明日は晴れます", "a level heading above vertical text comes first");
        //PR 169's desk check: a table a little askew (PhotoLevel leaves less than 2 degrees = 3.5%)
        List<PhotoMarks.Row> record = cells(new int[]{0, 200, 400, 650, 1500}, new String[][]{
                {"日付", "時刻", "種類", "様子", "記録者"},
                {"三月四日", "九時", "健康状態", "起床時から顔が赤く検温するとふだんより高めでした/水分は百五十飲まれた", "見本花子"},
                {"三月四日", "十三時", "健康状態", "解熱しているため冷却を中止する入浴は中止とし清拭/に変更する痰がらみはなし/吸引は行わず", "試験太郎"},
                {"三月五日", "八時", "申し送り", "左足のガーゼは指示があるまではがさない", "見本花子/確認ずみ"},
                {"三月六日", "十八時", "食事/夕", "声かけで目を開けられるがすぐに眠ってしまわれる/むせはなかった", "架空一郎"}});
        List<PhotoMarks.Row> empty = cells(new int[]{0, 300, 700, 1200}, new String[][]{
                {"氏名", "午前", "午後", "連絡"},
                {"青木", "体操に参加/お茶を飲む", null, "面会あり"},
                {"森田", null, "入浴/爪切り", null},
                {"加納", "散歩", "昼寝", null},
                {"井出", null, null, "夕食は半分/水分をすすめる"},
                {"早川", "通院", "歌の会", "薬が変わる"}});
        List<PhotoMarks.Row> medicine = cells(new int[]{0, 400, 750, 1100}, new String[][]{
                {"氏名", "朝", "昼", "夕"}, {"青木", "飲んだ", "飲まない", "飲んだ"}, {"森田", "飲まない", "飲んだ", "飲む"}, {"加納", "飲んだ", "飲む", "飲まない"}});
        for (double slope : new double[]{-0.035, -0.025, -0.01, 0, 0.01, 0.025, 0.035}) {
            eq(text(PhotoOrder.order(byHeight(tilted(record, slope)))), text(record), "a record of five columns, askew by " + slope);
            eq(text(PhotoOrder.order(byHeight(tilted(empty, slope)))), text(empty), "a table with empty cells, askew by " + slope);
            eq(text(PhotoOrder.order(byHeight(tilted(medicine, slope)))), text(medicine), "who does not take the medicine, askew by " + slope);
            eq(text(PhotoOrder.order(tilted(table, slope))), text(PhotoOrder.order(table)), "a table read column by column, askew by " + slope);
            eq(text(PhotoOrder.order(tilted(screen, slope))), text(PhotoOrder.order(screen)), "a list beside the record, askew by " + slope);
        }
        List<PhotoMarks.Row> steep = tilted(table, 0.15);
        eq(PhotoOrder.order(steep) == steep, true, "a page far from level is left alone");
        if (failed > 0) {
            System.out.println(failed + " FAILED");
            System.exit(1);
        }
        System.out.println("all ok");
    }
}
