package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * From the rows of a photo as recognised, with what is crossed out marked, to the lines to translate (no Android class:
 * tested on the desk): columns and rules taken apart, the order, what the writer left. {@link #of} is the Java's way;
 * {@link #read} takes the same from the Rust (magi-text src/photo), which gets {@link #fields} and answers as {@link #write}.
 */
final class PhotoPage {
    /** the setting: this way in Rust (a trial, off) */
    static final String KEY = "rustPhoto";

    /** What there is to show: the rows, their text, and what was left out. */
    static final class Shown {
        final List<PhotoMarks.Row> rows;
        final String text;
        final List<String> removed;

        Shown(List<PhotoMarks.Row> rows, String text, List<String> removed) {
            this.rows = rows;
            this.text = text;
            this.removed = removed;
        }
    }

    /** all rows in the order to read, and their text */
    List<PhotoMarks.Row> all;
    String full;
    boolean reordered;
    /** for each block in a ruled table {the entry it is in, its column} */
    final Map<Integer, int[]> cells = new HashMap<>();
    /** without what the writer crossed out */
    Shown kept;
    /** also without what is perhaps crossed out; null when nothing is doubtful */
    Shown less;
    /** the words perhaps crossed out */
    List<String> maybe;

    /** @param grid the ruled lines of the picture, measured at {@code scale}; null: not looked for */
    static PhotoPage of(List<PhotoMarks.Row> rows, boolean order, PhotoGrid grid, double scale) {
        PhotoPage p = new PhotoPage();
        rows = PhotoMarks.withoutRules(PhotoMarks.split(rows));   //before anything is taken out: its place is no gap
        List<PhotoMarks.Row> ordered = grid == null ? null : grid.order(rows, scale, p.cells);
        if (ordered == null) ordered = order ? PhotoOrder.order(rows) : rows;   //a table row by row, a side panel apart, vertical tiers
        p.reordered = ordered != rows;
        p.all = ordered;
        p.full = text(ordered);
        p.kept = shown(ordered);
        p.maybe = PhotoMarks.maybe(ordered);
        List<PhotoMarks.Row> doubted = PhotoMarks.withMaybe(ordered);
        p.less = doubted == null ? null : shown(doubted);
        return p;
    }

    private static Shown shown(List<PhotoMarks.Row> rows) {
        PhotoMarks.Result r = PhotoMarks.apply(rows);
        return new Shown(r.rows, text(r.rows), r.removed);
    }

    private static String text(List<PhotoMarks.Row> rows) {
        return PhotoLines.join(PhotoMarks.blocks(rows));
    }

    // ===== as text, for the Rust =====

    /** between the fields of a row, the rows of a list, the parts of an answer */
    private static final String FIELD = "\u001f", ROW = "\u001e", PART = "\u001d";

    /** what {@link #of} takes, as fields */
    static String[] fields(List<PhotoMarks.Row> rows, boolean order, PhotoGrid grid, double scale) {
        return new String[]{rows(rows), order ? "1" : "", grid == null ? "" : grid(grid), Long.toString(Double.doubleToLongBits(scale))};
    }

    static String rows(List<PhotoMarks.Row> rows) {
        StringBuilder b = new StringBuilder();
        for (PhotoMarks.Row r : rows) {
            if (b.length() > 0) b.append(ROW);
            PhotoLines.Line l = r.line;
            b.append(r.block).append(FIELD).append(l.text);
            for (int n : new int[]{l.left, l.top, l.right, l.bottom}) b.append(FIELD).append(n);
            for (float c : r.corners) b.append(FIELD).append(Float.floatToIntBits(c));
            for (int k = 0; k < r.chars.size(); k++) {
                PhotoFix.Char c = r.chars.get(k);
                b.append(FIELD).append(c.text);
                for (int n : new int[]{c.left, c.top, c.right, c.bottom, Float.floatToIntBits(c.sure), (r.struck[k] ? 1 : 0) + (r.maybe[k] ? 2 : 0)}) b.append(FIELD).append(n);
            }
        }
        return b.toString();
    }

    private static List<PhotoMarks.Row> readRows(String rows) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        for (String row : rows.split(ROW, -1)) {
            String[] f = row.split(FIELD, -1);
            PhotoLines.Line l = new PhotoLines.Line(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5]));
            float[] corners = new float[8];
            for (int i = 0; i < 8; i++) corners[i] = Float.intBitsToFloat(Integer.parseInt(f[6 + i]));
            List<PhotoFix.Char> chars = new ArrayList<>();
            for (int i = 14; i < f.length; i += 7)
                chars.add(new PhotoFix.Char(f[i], 0, Integer.parseInt(f[i + 1]), Integer.parseInt(f[i + 2]), Integer.parseInt(f[i + 3]), Integer.parseInt(f[i + 4]), Float.intBitsToFloat(Integer.parseInt(f[i + 5]))));
            PhotoMarks.Row r = new PhotoMarks.Row(Integer.parseInt(f[0]), l, chars, corners);
            for (int k = 0; k < chars.size(); k++) {
                int marks = Integer.parseInt(f[14 + 7 * k + 6]);
                r.struck[k] = (marks & 1) != 0;
                r.maybe[k] = (marks & 2) != 0;
            }
            out.add(r);
        }
        return out;
    }

    static String grid(PhotoGrid g) {
        return rules(g.across) + PART + rules(g.down);
    }

    private static String rules(List<PhotoGrid.Rule> rules) {
        StringBuilder b = new StringBuilder();
        for (PhotoGrid.Rule r : rules) {
            if (b.length() > 0) b.append(ROW);
            b.append(Double.doubleToLongBits(r.at)).append(FIELD).append(Double.doubleToLongBits(r.lean)).append(FIELD).append(r.length).append(FIELD);
            for (boolean d : r.drawn) b.append(d ? '1' : '0');
        }
        return b.toString();
    }

    static PhotoGrid readGrid(String grid) {
        String[] p = grid.split(PART, -1);
        return new PhotoGrid(readRules(p[0]), readRules(p[1]));
    }

    private static List<PhotoGrid.Rule> readRules(String rules) {
        List<PhotoGrid.Rule> out = new ArrayList<>();
        if (rules.isEmpty()) return out;
        for (String rule : rules.split(ROW, -1)) {
            String[] f = rule.split(FIELD, -1);
            boolean[] drawn = new boolean[f[3].length()];
            for (int i = 0; i < drawn.length; i++) drawn[i] = f[3].charAt(i) == '1';
            out.add(new PhotoGrid.Rule(Double.longBitsToDouble(Long.parseLong(f[0])), Double.longBitsToDouble(Long.parseLong(f[1])), Integer.parseInt(f[2]), drawn));
        }
        return out;
    }

    /** as the Rust answers */
    String write() {
        StringBuilder c = new StringBuilder();
        for (Map.Entry<Integer, int[]> e : new TreeMap<>(cells).entrySet()) c.append(e.getKey()).append(',').append(e.getValue()[0]).append(',').append(e.getValue()[1]).append(';');
        return String.join(PART, reordered ? "1" : "", rows(all), c, write(kept), full, String.join(FIELD, maybe), less == null ? "-" : write(less));
    }

    private static String write(Shown s) {
        return String.join(PART, rows(s.rows), s.text, String.join(FIELD, s.removed));
    }

    static PhotoPage read(String answer) {
        String[] p = answer.split(PART, -1);
        PhotoPage page = new PhotoPage();
        page.reordered = p[0].equals("1");
        page.all = readRows(p[1]);
        for (String c : p[2].split(";")) {
            if (c.isEmpty()) continue;
            String[] n = c.split(",");
            page.cells.put(Integer.parseInt(n[0]), new int[]{Integer.parseInt(n[1]), Integer.parseInt(n[2])});
        }
        page.kept = new Shown(readRows(p[3]), p[4], words(p[5]));
        page.full = p[6];
        page.maybe = words(p[7]);
        page.less = p.length < 11 ? null : new Shown(readRows(p[8]), p[9], words(p[10]));
        return page;
    }

    private static List<String> words(String s) {
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(FIELD, -1)));
    }

    /** {@link PhotoOrder#cells(List)} as the Rust answers: "-" none */
    static String writeCells(List<List<String>> cells) {
        if (cells == null) return "-";
        List<String> rows = new ArrayList<>();
        for (List<String> r : cells) rows.add(String.join(FIELD, r));
        return String.join(ROW, rows);
    }

    static List<List<String>> readCells(String cells) {
        if (cells.equals("-")) return null;
        List<List<String>> out = new ArrayList<>();
        for (String r : cells.split(ROW, -1)) out.add(Arrays.asList(r.split(FIELD, -1)));
        return out;
    }
}
