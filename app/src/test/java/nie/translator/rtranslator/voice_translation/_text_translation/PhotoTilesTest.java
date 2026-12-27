package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/** A large photo read once more in tiles: which tiles, and that lines cut by an edge come out whole and once. */
public class PhotoTilesTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** a line of square characters; "_" is a gap */
    private static PhotoMarks.Row row(int block, String text, double left, double top, double size, float sure) {
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '_') {
            chars.add(new PhotoFix.Char(text.substring(i, i + 1), 0, (int) Math.round(left + i * size), (int) Math.round(top), (int) Math.round(left + (i + 1) * size), (int) Math.round(top + size), sure));
        }
        return new PhotoMarks.Row(block, new PhotoLines.Line(text.replaceAll("_+", " "), (int) Math.round(left), (int) Math.round(top), (int) Math.round(left + text.length() * size), (int) Math.round(top + size)), chars);
    }

    /** the lines of a page as a reader would see them on the tiles: a character that an edge cuts is misread */
    private static List<PhotoMarks.Row> read(PhotoTiles.Plan plan, Object[][] page) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        for (List<PhotoTiles.Tile> tiles : plan.rows) for (PhotoTiles.Tile t : tiles) for (Object[] l : page) {
            String text = (String) l[0];
            double left = (Integer) l[1], top = (Integer) l[2], size = (Integer) l[3], first = -1;
            StringBuilder seen = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                double x = left + i * size;
                if (x + size <= t.read[0] || x >= t.read[2] || top + size <= t.read[1] || top >= t.read[3]) continue;
                boolean whole = x >= t.read[0] && x + size <= t.read[2] && top >= t.read[1] && top + size <= t.read[3];
                if (first < 0) first = x;
                seen.append(whole || text.charAt(i) == '_' ? text.charAt(i) : '×');
            }
            if (seen.length() == 0) continue;
            PhotoMarks.Row r = row(1, seen.toString(), (first - t.read[0]) * plan.scale, (top - t.read[1]) * plan.scale, size * plan.scale, 0.95f);
            PhotoMarks.Row p = PhotoTiles.placed(r, t, plan.scale);
            if (p != null) out.add(p);
        }
        return out;
    }

    private static String text(List<PhotoMarks.Row> rows) {
        StringBuilder b = new StringBuilder();
        for (PhotoMarks.Row r : rows) b.append(b.length() > 0 ? "/" : "").append(r.line.text);
        return b.toString();
    }

    private static List<PhotoMarks.Row> first(Object[][] page, float sure, String... misread) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        for (int i = 0; i < misread.length; i++) if (misread[i] != null) out.add(row(i + 1, misread[i], (Integer) page[i][1], (Integer) page[i][2], (Integer) page[i][3], sure));
        return out;
    }

    public static void main(String[] args) {
        eq(Math.round(4032 * PhotoTiles.pageScale(4032, 3024, 3072)), 3072L, "a photo of 12 MP is read at the size as before");
        eq(Math.round(3000 * PhotoTiles.pageScale(3000, 3000, 3072)), 3000L, "a square one too");
        eq(PhotoTiles.pageScale(1080, 2400, 3072), 1.0, "a screen as it is");
        eq(Math.round(1080 * PhotoTiles.pageScale(1080, 12000, 3072)) > 700, true, "a long screen keeps its width (276 before)");

        double[][] p = PhotoTiles.parts(3072, 1024 / 2.0, 42);
        boolean joined = true, short1 = true;
        for (int i = 0; i < p.length; i++) {
            short1 &= p[i][1] - p[i][0] <= 512.001;
            if (i > 0) joined &= Math.abs(p[i][2] - p[i - 1][3]) < 1e-6 && p[i][0] < p[i - 1][1];
        }
        eq(joined && short1 && Math.abs(p[p.length - 1][1] - 3072) < 1e-6, true, "tiles reach over the page without a hole");

        //lines longer than a tile, in every place against its edges
        String line = "本日の入浴は中止です。体温が三十八度をこえた方は看護師に知らせてください。水分をこまめに取ってもらってください。夕食のあとの薬は忘れないように渡してください。";
        String wrong = "本目の入浴は中上です。体温が三十八度をこえた力は看護帥に知らせてください。水分をこまめに取ってもらってください。タ食のあとの薬は忘れなように渡してください。";
        int bad = 0;
        for (int shift = 0; shift < 400; shift++) {
            Object[][] page = {{line, 100 + shift % 170, 40 + shift, 14}, {line, 1500 + shift % 300, 60 + shift, 13}, {"お知らせ", 1200, 1500, 60}};
            List<PhotoMarks.Row> rows = first(page, 0.7f, wrong, wrong, "お知らせ");
            PhotoTiles.Plan plan = PhotoTiles.plan(rows, 3072, 2304, 1.8);
            if (!text(PhotoTiles.merge(rows, read(plan, page))).equals(line + "/" + line + "/お知らせ")) bad++;
        }
        eq(bad, 0, "long small lines come out whole and once, wherever the edges are");

        Object[][] page = {{"夕食のあとの薬", 300, 300, 14}, {"見守りをお願いします。食堂の入口に椅子を置かないでください。", 420, 900, 13}, {"お知らせ", 1200, 1500, 60}};
        List<PhotoMarks.Row> rows = first(page, 0.7f, "タ食のあとの藥", null, "お知らせ");
        PhotoTiles.Plan plan = PhotoTiles.plan(rows, 3072, 2304, 1.8);
        eq(plan.count() < 5, true, "only the tiles with small print");
        List<PhotoMarks.Row> small = first(page, 0.7f, "タ食のあとの藥", null, null);
        small.add(row(3, "小さい字", 420, 1100, 14, 0.7f));
        List<PhotoMarks.Row> merged = PhotoTiles.merge(small, read(new PhotoTiles.Plan(2, tilesOfAll(small)), page));
        eq(text(merged).contains("見守りをお願いします。食堂の入口に椅子を置かないでください。"), true, "a line missed at first is added, in one piece");
        eq(PhotoTiles.plan(first(page, 0.7f, null, null, "お知らせ"), 3072, 2304, 1.8) == null, true, "large print is not read again");
        eq(PhotoTiles.plan(new ArrayList<>(), 3072, 2304, 1.0) == null, true, "a picture without text neither");
        eq(PhotoTiles.plan(new ArrayList<>(), 3072, 2304, 2.6) != null, true, "nothing read of a photo with more detail: every tile");
        eq(PhotoTiles.plan(new ArrayList<>(), 3072, 2304, 2.6).count() <= PhotoTiles.MAX_TILES, true, "not too many of them");

        List<PhotoMarks.Row> sure = first(page, 0.93f, "夕食のあとの薬", null, null);
        List<PhotoMarks.Row> other = new ArrayList<>();
        other.add(row(1, "夕食のめとの楽", 300, 300, 14, 0.95f));
        eq(text(PhotoTiles.merge(sure, other)), "夕食のあとの薬", "a sure line stays");
        List<PhotoMarks.Row> dose = new ArrayList<>(), dose2 = new ArrayList<>();
        dose.add(row(1, "薬5mg", 300, 300, 14, 0.7f));
        dose2.add(row(1, "薬8mg", 300, 300, 14, 0.8f));
        eq(text(PhotoTiles.merge(dose, dose2)), "薬5mg", "a number needs a surer second reading");
        List<PhotoMarks.Row> cells = new ArrayList<>();
        cells.add(row(1, "検温", 300, 300, 14, 0.9f));
        cells.add(row(2, "入浴", 400, 300, 14, 0.9f));
        eq(text(PhotoTiles.joined(cells)), "検温/入浴", "two cells of a table are not joined");
        if (failed > 0) throw new AssertionError(failed + " failed");
        System.out.println("all passed");
    }

    private static List<List<PhotoTiles.Tile>> tilesOfAll(List<PhotoMarks.Row> any) {
        List<List<PhotoTiles.Tile>> out = new ArrayList<>();
        for (double[] y : PhotoTiles.parts(2304, 512, 42)) {
            List<PhotoTiles.Tile> r = new ArrayList<>();
            for (double[] x : PhotoTiles.parts(3072, 512, 42)) r.add(new PhotoTiles.Tile(new double[]{x[0], y[0], x[1], y[1]}, new double[]{x[2], y[2], x[3], y[3]}));
            out.add(r);
        }
        return out;
    }
}
