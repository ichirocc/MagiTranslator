package nie.translator.rtranslator.voice_translation._text_translation;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A made-up record table, drawn and read cell by cell: no words of two cells in one block, whatever the photo is like. */
public class PhotoGridTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static final int W = 1500, H = 1100, SIZE = 26;
    private static final int[] DOWN = {60, 220, 400, 1180, 1440};
    private static final int[] ACROSS = {80, 130, 260, 330, 520, 640, 760};
    /** {block as a recogniser might give it, text, left, top}: blocks run over the lines of the table */
    private static final Object[][] WORDS = {
            {1, "時刻", 80, 92}, {2, "項目", 240, 92}, {3, "内容", 420, 92}, {4, "担当", 1200, 92},
            {1, "05:40", 80, 145}, {2, "排泄", 240, 145}, {3, "5回目のトイレに向かわれるので付き添う。その後に", 420, 145}, {3, "居室へ戻られる", 420, 185}, {4, "山田", 1200, 145},
            {1, "10:30", 80, 280}, {2, "測定", 240, 280}, {3, "脈拍は64回/分で変わりなく過ごされているので", 420, 280}, {4, "佐藤", 1200, 280},
            {1, "13:30", 80, 345}, {2, "処置", 240, 345}, {3, "座薬を入れる。腹部の張りがあるので様子を", 420, 345}, {3, "見ている。夕方に", 420, 385}, {3, "もう一度確かめる", 420, 425}, {4, "鈴木", 1200, 345},
            {1, "16:00", 80, 535}, {3, "おやつを半分召し上がり、お茶を飲まれたので", 420, 535}, {4, "山田", 1200, 535},
            {1, "18:00", 80, 655}, {2, "食事", 240, 655}, {3, "夕食を全部召し上がる", 420, 655}, {4, "佐藤", 1200, 655}};
    private static final String CELLS = "時刻|項目|内容|担当|05:40|排泄|5回目のトイレに向かわれるので付き添う。その後に居室へ戻られる|山田|10:30|測定|脈拍は64回/分で変わりなく過ごされているので|佐藤"
            + "|13:30|処置|座薬を入れる。腹部の張りがあるので様子を見ている。夕方にもう一度確かめる|鈴木|16:00|おやつを半分召し上がり、お茶を飲まれたので|山田|18:00|食事|夕食を全部召し上がる|佐藤";

    /** How the photo was taken. */
    private static final class Shot {
        double degrees = 0, breaks = 0, moire = 0;
        int grey = 120, without = -1;
        float thick = 2;
        boolean open = false;   //no lines at the outer edges
    }

    private static AffineTransform turn(Shot s) {
        return AffineTransform.getRotateInstance(Math.toRadians(s.degrees), W / 2.0, H / 2.0);
    }

    private static int[] photo(Shot s) {
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(240, 240, 240));
        g.fillRect(0, 0, W, H);
        g.transform(turn(s));
        g.setStroke(new BasicStroke(s.thick));
        Random r = new Random(7);
        g.setColor(new Color(s.grey, s.grey, s.grey));
        for (int i = 0; i < ACROSS.length; i++)
            if (i != s.without && !(s.open && (i == 0 || i == ACROSS.length - 1))) line(g, DOWN[0], ACROSS[i], DOWN[DOWN.length - 1], ACROSS[i], s, r);
        for (int i = 0; i < DOWN.length; i++)
            if (!(s.open && (i == 0 || i == DOWN.length - 1))) line(g, DOWN[i], ACROSS[0], DOWN[i], ACROSS[ACROSS.length - 1], s, r);
        //the strokes of the writing: about as dense as kanji are, no font is needed
        g.setStroke(new BasicStroke(2));
        g.setColor(new Color(40, 40, 40));
        for (Object[] w : WORDS)
            for (int k = 0; k < ((String) w[1]).length(); k++) {
                int x = (int) w[2] + k * SIZE, y = (int) w[3];
                for (int n = 0; n < 4; n++) {
                    int a = y + 3 + n * 6;
                    if (r.nextInt(4) > 0) g.draw(new Line2D.Double(x + 3 + r.nextInt(5), a, x + SIZE - 3 - r.nextInt(5), a));
                    int b = x + 3 + r.nextInt(SIZE - 6);
                    if (n < 2) g.draw(new Line2D.Double(b, y + 2 + r.nextInt(5), b, y + SIZE - 3 - r.nextInt(5)));
                }
            }
        g.dispose();
        int[] p = im.getRGB(0, 0, W, H, null, 0, W);
        for (int i = 0; i < p.length; i++) {
            double v = p[i] & 0xff;
            v += s.moire * Math.sin((i / W) * 0.9 + (i % W) * 0.13) + r.nextGaussian() * 3;
            p[i] = (int) Math.max(0, Math.min(255, v));
        }
        return p;
    }

    private static void line(Graphics2D g, double x0, double y0, double x1, double y1, Shot s, Random r) {
        for (int i = 0; i < 100; i++)
            if (r.nextDouble() >= s.breaks)
                g.draw(new Line2D.Double(x0 + (x1 - x0) * i / 100, y0 + (y1 - y0) * i / 100, x0 + (x1 - x0) * (i + 1) / 100, y0 + (y1 - y0) * (i + 1) / 100));
    }

    /** the words where they stand in the photo, which is {@code finer} than the picture that is measured */
    private static List<PhotoMarks.Row> rows(Object[][] words, Shot s, double finer) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        AffineTransform t = turn(s);
        for (int block = 1; block <= 9; block++)
            for (Object[] w : words) {
                if ((int) w[0] != block) continue;
                String text = (String) w[1];
                List<PhotoFix.Char> chars = new ArrayList<>();
                int left = (int) w[2], top = (int) w[3];
                for (int k = 0; k < text.length(); k++) {
                    Point2D m = t.transform(new Point2D.Double(left + (k + 0.5) * SIZE, top + SIZE / 2.0), null);
                    double half = SIZE / 2.0 - 1;
                    chars.add(new PhotoFix.Char(text.substring(k, k + 1), 1, (int) ((m.getX() - half) * finer), (int) ((m.getY() - half) * finer), (int) ((m.getX() + half) * finer), (int) ((m.getY() + half) * finer), 0.9f));
                }
                int l = Integer.MAX_VALUE, u = l, r = 0, b = 0;
                for (PhotoFix.Char c : chars) { l = Math.min(l, c.left); u = Math.min(u, c.top); r = Math.max(r, c.right); b = Math.max(b, c.bottom); }
                float[] c = new float[8];
                double[] at = {left, top, left + text.length() * SIZE, top, left + text.length() * SIZE, top + SIZE, left, top + SIZE};
                for (int i = 0; i < 4; i++) {
                    Point2D p = t.transform(new Point2D.Double(at[2 * i], at[2 * i + 1]), null);
                    c[2 * i] = (float) (p.getX() * finer);
                    c[2 * i + 1] = (float) (p.getY() * finer);
                }
                out.add(new PhotoMarks.Row(block, new PhotoLines.Line(text, l, u, r, b), chars, c));
            }
        return out;
    }

    /** the blocks, each joined: what the translator gets */
    private static String blocks(List<PhotoMarks.Row> rows) {
        if (rows == null) return "none";
        List<String> out = new ArrayList<>();
        for (List<PhotoLines.Line> b : PhotoMarks.blocks(rows)) out.add(PhotoLines.text(b));
        return String.join("|", out);
    }

    private static String read(Shot s) {
        return blocks(PhotoGrid.of(photo(s), W, H).order(rows(WORDS, s, 2), 0.5));
    }

    public static void main(String[] args) {
        for (double d : new double[]{0, 0.5, -1, 1.7, -2.3, 3}) {
            Shot s = new Shot();
            s.degrees = d;
            eq(read(s), CELLS, "each cell by itself, askew by " + d);
            s.breaks = 0.12;
            eq(read(s), CELLS, "lines with gaps, askew by " + d);
        }
        Shot s = new Shot();
        s.grey = 200;
        s.thick = 1;
        eq(read(s), CELLS, "thin pale lines");
        s = new Shot();
        s.thick = 5;
        eq(read(s), CELLS, "thick lines");
        s = new Shot();
        s.open = true;
        s.degrees = 1;
        eq(read(s), CELLS, "no lines at the outer edges");
        s = new Shot();
        s.degrees = 0.8;
        for (double m : new double[]{6, 12, 25}) {
            s.moire = m;
            String striped = read(s);
            eq(striped.equals("none") ? CELLS : striped, CELLS, "the pattern of a screen (" + m + "): right, or left to PhotoOrder");
            System.out.println("     " + (striped.equals("none") ? "left" : "read"));
        }
        s = new Shot();
        s.without = 3;   //between 10:30 and 13:30
        eq(read(s), CELLS, "a line between two entries not found: cut at the new time");
        s.degrees = 2;
        eq(read(s), CELLS, "the same, askew");

        //one line of writing over two cells
        Object[][] over = WORDS.clone();
        over[4] = new Object[]{1, "05:40", 80, 145};
        over[5] = new Object[]{2, "排泄", 240, 145};
        List<PhotoMarks.Row> rows = rows(over, new Shot(), 2);
        PhotoMarks.Row a = null, b = null;
        for (PhotoMarks.Row r : rows) { if (r.line.text.equals("05:40")) a = r; if (r.line.text.equals("排泄")) b = r; }
        List<PhotoFix.Char> chars = new ArrayList<>(a.chars);
        chars.addAll(b.chars);
        PhotoMarks.Row joined = new PhotoMarks.Row(1, new PhotoLines.Line("05:40 排泄", a.line.left, a.line.top, b.line.right, b.line.bottom), chars);
        joined.struck[6] = true;
        rows.set(rows.indexOf(a), joined);
        rows.remove(b);
        List<PhotoMarks.Row> cut = PhotoGrid.of(photo(new Shot()), W, H).order(rows, 0.5);
        eq(blocks(cut), CELLS, "a line read over two cells is cut at the rule");
        boolean kept = false;
        for (PhotoMarks.Row r : cut) if (r.line.text.equals("排泄")) kept = r.struck[1] && !r.struck[0];
        eq(kept, true, "what was crossed out stays marked");

        //no table: nothing is changed
        eq(PhotoGrid.of(new int[W * H], W, H).order(rows(WORDS, new Shot(), 2), 0.5) == null, true, "no lines: left to PhotoOrder");
        PhotoGrid grid = PhotoGrid.of(photo(new Shot()), W, H);
        eq(grid.across.size() + "/" + grid.down.size(), "7/5", "the lines of the table and no others");
        Object[][] title = new Object[WORDS.length + 2][];
        System.arraycopy(WORDS, 0, title, 1, WORDS.length);
        title[0] = new Object[]{9, "日々の記録", 80, 30};
        title[title.length - 1] = new Object[]{8, "印刷", 80, 900};
        eq(blocks(grid.order(rows(title, new Shot(), 2), 0.5)), "日々の記録|" + CELLS + "|印刷", "a title before the table, a button after it");
        List<PhotoMarks.Row> few = rows(new Object[][]{{1, "お知らせ", 80, 900}, {1, "明日は休みです", 80, 940}, {2, "時刻", 80, 92}}, new Shot(), 2);
        eq(grid.order(few, 0.5) == null, true, "lines that are no table of these words");
        System.out.println(failed == 0 ? "PhotoGridTest: all passed" : "PhotoGridTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
