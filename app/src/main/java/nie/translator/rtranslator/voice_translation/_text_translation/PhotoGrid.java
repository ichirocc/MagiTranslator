package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

/**
 * The cells of a ruled table in a photo (no Android class: tested on the desk), so that the words of one cell are never
 * joined to those of the next: in a care record that is another time, or another person. The recogniser's blocks run over
 * the lines, and {@link PhotoOrder} knows only the places of the words.
 * <p>
 * Unlike {@link PhotoRules} (level lines, for a screen capture) the lines may lean a little, be broken, or end before the
 * edge of the picture. Without lines that make a table the photo is read as {@link PhotoOrder} does.
 */
final class PhotoGrid {
    /** the setting, off by default until it has been tried on the phone */
    static final String KEY = "photoGrid";

    /** the picture is measured at about this longer side */
    static final int SIDE = 1536;
    /** the paper beside a thin line */
    private static final int BESIDE = 4;
    /** a line leans at most this much (about 3.5 degrees) */
    private static final double LEAN = 0.06, STEP = 0.0025;
    /** a line runs over this share of the picture's width, or of its height */
    private static final double WIDE = 0.4, HIGH = 0.3;
    /** the pieces a line is measured in */
    private static final int PIECES = 48;
    /** more lines than this are the pattern of a screen */
    private static final int MOST = 80;

    /** A ruled line: {@code at + lean * along}; where it is drawn, in pieces of the picture. */
    static final class Rule {
        final double at, lean;
        final int length;
        final boolean[] drawn;

        Rule(double at, double lean, int length, boolean[] drawn) {
            this.at = at;
            this.lean = lean;
            this.length = length;
            this.drawn = drawn;
        }

        double place(double along) {
            return at + lean * along;
        }

        /** Drawn here, or in a gap of the line: not where two cells are one. */
        boolean drawnAt(double along) {
            int p = Math.max(0, Math.min(PIECES - 1, (int) Math.floor(along * PIECES / length))), before = p, after = p;
            while (before >= 0 && !drawn[before]) before--;
            while (after < PIECES && !drawn[after]) after++;
            return p - before <= 1 && before >= 0 || after - p <= 1 && after < PIECES || before >= 0 && after < PIECES && after - before <= 5;
        }

        double from() {
            for (int i = 0; i < PIECES; i++) if (drawn[i]) return (double) i * length / PIECES;
            return length;
        }

        double to() {
            for (int i = PIECES; i > 0; i--) if (drawn[i - 1]) return (double) i * length / PIECES;
            return 0;
        }
    }

    final List<Rule> across, down;

    PhotoGrid(List<Rule> across, List<Rule> down) {
        this.across = across;
        this.down = down;
    }

    boolean table() {
        return across.size() >= 2 && down.size() >= 2 && across.size() + down.size() >= 5;
    }

    /** @param g the grey of each pixel (0 dark .. 255 light), row by row */
    static PhotoGrid of(int[] g, int w, int h) {
        if (w < PIECES || h < PIECES) return new PhotoGrid(new ArrayList<>(), new ArrayList<>());
        List<Rule> across = rules(g, w, h, true), down = rules(g, w, h, false);
        if (across.size() > MOST || down.size() > MOST) return new PhotoGrid(new ArrayList<>(), new ArrayList<>());
        return new PhotoGrid(across, down);
    }

    /** The lines along the rows of the picture, or along its columns. */
    private static List<Rule> rules(int[] g, int w, int h, boolean level) {
        int length = level ? w : h, wide = level ? h : w, one = level ? w : 1, next = level ? 1 : w;
        double share = level ? WIDE : HIGH;
        boolean[] dark = new boolean[w * h];   //[across the lines * length + along them]
        List<int[]> points = new ArrayList<>();
        for (int y = 1; y < wide - 1; y++)
            for (int x = 0; x < length; x++) {
                int i = y * one + x * next, p = g[i];
                if (p > g[i - one] || p >= g[i + one]) continue;   //the darkest row of the stroke
                int n0 = g[Math.max(0, y - BESIDE) * one + x * next], n1 = g[Math.min(wide - 1, y + BESIDE) * one + x * next];
                if (p >= 0.94 * Math.min(n0, n1)) continue;
                dark[y * length + x] = true;
                points.add(new int[]{x, y});
            }
        int margin = (int) Math.ceil(LEAN * length) + 1, steps = (int) Math.round(LEAN / STEP);
        double best = -1, lean = 0;
        int[] counts = null;
        for (int k = 0; k <= 2 * steps; k++) {   //level first: of two as good the more level one
            int s = (k + 1) / 2 * (k % 2 == 0 ? 1 : -1);
            int[] c = new int[wide + 2 * margin];
            for (int[] p : points) c[(int) Math.round(p[1] - s * STEP * p[0]) + margin]++;
            double sum = 0;
            for (int n : c) if (n > 0.2 * length) sum += (double) n * n;
            if (sum > best) {
                best = sum;
                lean = s * STEP;
                counts = c;
            }
        }
        List<Rule> out = new ArrayList<>();
        int thick = Math.max(6, Math.max(w, h) / 200);
        for (int i = 2; i < counts.length - 2; ) {
            Rule r = rule(dark, counts, i, margin, lean, length, wide, share);
            if (r == null) { i++; continue; }
            int from = i, middle = i;
            while (i < counts.length - 2 && rule(dark, counts, i, margin, lean, length, wide, share) != null) {
                if (near(counts, i) > near(counts, middle)) middle = i;
                i++;
            }
            if (i - from <= 2 * thick) out.add(rule(dark, counts, middle, margin, lean, length, wide, share));   //wider: the pattern of a screen
        }
        return clear(out, g, wide, one, next);
    }

    /** Without the stripes of a screen, which are much paler than the lines of its table. */
    private static List<Rule> clear(List<Rule> rules, int[] g, int wide, int one, int next) {
        double[] depth = new double[rules.size()];
        for (int k = 0; k < depth.length; k++) {
            Rule r = rules.get(k);
            int[] of = new int[r.length / 3 + 1];
            int n = 0;
            for (int x = 0; x < r.length; x += 3) {
                if (!r.drawn[x * PIECES / r.length]) continue;
                int y = (int) Math.round(r.place(x)), dark = 255;
                if (y < BESIDE + 2 || y + BESIDE + 2 >= wide) continue;
                for (int d = -2; d <= 2; d++) dark = Math.min(dark, g[(y + d) * one + x * next]);
                of[n++] = Math.min(g[(y - BESIDE - 2) * one + x * next], g[(y + BESIDE + 2) * one + x * next]) - dark;
            }
            Arrays.sort(of, 0, n);
            depth[k] = of[n / 4];   //not the mean: writing on a stripe is dark in places
        }
        double[] sorted = depth.clone();
        Arrays.sort(sorted);
        List<Rule> out = new ArrayList<>();
        //the fourth clearest: one very dark line (the edge of a window) does not make the others pale
        for (int k = 0; k < depth.length; k++) if (depth[k] >= 0.4 * sorted[Math.max(0, sorted.length - 4)]) out.add(rules.get(k));
        return out;
    }

    private static int near(int[] counts, int i) {
        return counts[i - 2] + 2 * counts[i - 1] + 3 * counts[i] + 2 * counts[i + 1] + counts[i + 2];
    }

    /** The line at this place, or null: dark over most of enough pieces in a row. Writing is not: there are gaps between its strokes. */
    private static Rule rule(boolean[] dark, int[] counts, int i, int margin, double lean, int length, int wide, double share) {
        if (counts[i - 2] + counts[i - 1] + counts[i] + counts[i + 1] + counts[i + 2] < share * length / 2) return null;
        int at = i - margin;
        int[] in = new int[PIECES], of = new int[PIECES];
        for (int x = 0; x < length; x++) {
            int p = x * PIECES / length, y = (int) Math.round(at + lean * x);
            of[p]++;
            for (int d = -2; d <= 2; d++)
                if (y + d >= 0 && y + d < wide && dark[(y + d) * length + x]) { in[p]++; break; }
        }
        boolean[] drawn = new boolean[PIECES];
        int run = 0, longest = 0, gap = 0, all = 0;
        for (int p = 0; p < PIECES; p++) {
            drawn[p] = in[p] >= 0.7 * of[p];
            if (drawn[p]) {
                run += gap + 1;
                gap = 0;
                all++;
            } else if (run > 0 && ++gap > 3) run = gap = 0;   //a short break does not end it
            longest = Math.max(longest, run);
        }
        return longest >= share * PIECES && all >= 0.75 * longest ? new Rule(at, lean, length, drawn) : null;
    }

    /** A line of writing (or its piece in one cell), with the cell it is in. */
    private static final class Placed {
        final PhotoMarks.Row row;
        final double x, y, height;
        /** where it would stand if the lines did not lean */
        final double levelX, levelY;
        int band, column;

        Placed(PhotoMarks.Row row, double scale, Rule across, Rule down) {
            this.row = row;
            x = (row.line.left + row.line.right) / 2.0 * scale;
            y = (row.line.top + row.line.bottom) / 2.0 * scale;
            height = row.size() * scale;
            levelX = x - down.lean * (y - down.length / 2.0);
            levelY = y - across.lean * (x - across.length / 2.0);
        }
    }

    /**
     * The rows cell by cell: the cells of a band from the left, the bands from the top; what stands above or left of the
     * table before it, the rest after it. A row that runs over a line is cut there. Rows of two cells are never in one
     * block. Null when the lines make no table of these words.
     * @param scale from a place in the photo to one in the picture that was measured
     */
    List<PhotoMarks.Row> order(List<PhotoMarks.Row> rows, double scale) {
        return order(rows, scale, null);
    }

    /** @param cells when given: for each block of the result that is in the table, {the entry it is in, its column} (PhotoCards) */
    List<PhotoMarks.Row> order(List<PhotoMarks.Row> rows, double scale, java.util.Map<Integer, int[]> cells) {
        if (!table()) return null;
        int vertical = 0;
        for (PhotoMarks.Row r : rows) if (r.vertical()) vertical++;
        if (vertical * 2 > rows.size()) return null;
        double left = 1e9, right = 0, top = 1e9, bottom = 0;
        for (Rule r : across) {
            left = Math.min(left, r.from());
            right = Math.max(right, r.to());
            top = Math.min(top, r.place(r.length / 2.0));
            bottom = Math.max(bottom, r.place(r.length / 2.0));
        }
        for (Rule r : down) {
            top = Math.min(top, r.from());
            bottom = Math.max(bottom, r.to());
        }
        List<List<PhotoMarks.Row>> around = new ArrayList<>();
        for (int i = 0; i < 4; i++) around.add(new ArrayList<>());
        TreeMap<Integer, List<Placed>> bands = new TreeMap<>();
        int in = 0;
        for (PhotoMarks.Row whole : rows)
            for (PhotoMarks.Row row : cut(whole, scale)) {
                Placed p = new Placed(row, scale, across.get(0), down.get(0));
                int side = p.levelX < left ? 1 : p.levelX > right ? 2 : p.levelY < top ? 0 : p.levelY > bottom ? 3 : -1;
                if (side >= 0) {
                    around.get(side).add(row);
                    continue;
                }
                in++;
                p.band = p.column = -1;   //before the first line: the edge of the photo is the edge of the table
                for (int i = 0; i < across.size(); i++) if (across.get(i).place(p.x) <= p.y && across.get(i).drawnAt(p.x)) p.band = i;
                for (int i = 0; i < down.size(); i++) if (down.get(i).place(p.y) <= p.x && down.get(i).drawnAt(p.y)) p.column = i;
                bands.computeIfAbsent(p.band, k -> new ArrayList<>()).add(p);
            }
        int filled = 0;
        for (List<Placed> band : bands.values()) if (columns(band).size() >= 2) filled++;
        if (filled < 2 || in * 2 < rows.size()) return null;
        List<PhotoMarks.Row> out = new ArrayList<>();
        int[] block = {0};
        add(out, around.get(0), block);
        add(out, around.get(1), block);
        int number = 0;
        for (List<Placed> band : bands.values())
            for (List<Placed> entry : entries(band)) {
                for (java.util.Map.Entry<Integer, List<PhotoMarks.Row>> cell : columns(entry).entrySet()) {
                    int before = block[0];
                    add(out, cell.getValue(), block);
                    if (cells != null) for (int b = before + 1; b <= block[0]; b++) cells.put(b, new int[]{number, cell.getKey()});
                }
                number++;
            }
        add(out, around.get(2), block);
        add(out, around.get(3), block);
        return out;
    }

    private static TreeMap<Integer, List<PhotoMarks.Row>> columns(List<Placed> band) {
        TreeMap<Integer, List<PhotoMarks.Row>> out = new TreeMap<>();
        for (Placed p : band) out.computeIfAbsent(p.column, k -> new ArrayList<>()).add(p.row);
        return out;
    }

    /** 13:30, 12/29 13:30 */
    static final String TIME = "(\\d{1,2}[/／月]\\d{1,2}日?)?\\d{1,2}[:：]\\d{2}";

    /**
     * A band cut where a new time begins: the line between two entries was not found. Only when one column holds
     * nothing but times and the first stands level with the first line of its entry (not in the middle of a high cell).
     */
    private static List<List<Placed>> entries(List<Placed> band) {
        List<List<Placed>> whole = new ArrayList<>();
        whole.add(band);
        TreeMap<Integer, List<Placed>> columns = new TreeMap<>();
        double top = 1e9;
        for (Placed p : band) {
            columns.computeIfAbsent(p.column, k -> new ArrayList<>()).add(p);
            top = Math.min(top, p.levelY);
        }
        if (columns.size() < 2) return whole;
        for (List<Placed> column : columns.values()) {
            boolean times = column.size() >= 2;
            for (Placed p : column) times &= p.row.line.text.replace(" ", "").matches(TIME);
            if (!times) continue;
            List<Placed> byTop = new ArrayList<>(column);
            byTop.sort((a, b) -> Double.compare(a.levelY, b.levelY));
            double size = byTop.get(1).levelY - byTop.get(0).levelY, half = Math.min(size / 2, byTop.get(0).height * 0.6);
            if (byTop.get(0).levelY - top > half) return whole;
            List<List<Placed>> out = new ArrayList<>();
            for (int i = 0; i < byTop.size(); i++) out.add(new ArrayList<>());
            for (Placed p : band) {
                int at = 0;
                for (int i = 1; i < byTop.size(); i++) if (p.levelY >= byTop.get(i).levelY - half) at = i;
                out.get(at).add(p);
            }
            return out;
        }
        return whole;
    }

    /** What is in one cell, or beside the table, in the order {@link PhotoOrder} gives it. */
    private static void add(List<PhotoMarks.Row> out, List<PhotoMarks.Row> rows, int[] block) {
        int before = 0;
        boolean first = true;
        for (PhotoMarks.Row r : PhotoOrder.order(rows)) {
            if (first || r.block != before) block[0]++;
            first = false;
            before = r.block;
            out.add(r.in(block[0]));
        }
    }

    /** The row cut where a line down runs between two of its characters. A line through a character is not one. */
    private List<PhotoMarks.Row> cut(PhotoMarks.Row row, double scale) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        int n = row.chars.size();
        double y = (row.line.top + row.line.bottom) / 2.0 * scale;
        boolean[] at = new boolean[n + 1];
        if (!row.vertical())
            for (Rule r : down) {
                if (!r.drawnAt(y)) continue;
                double x = r.place(y) / scale;
                for (int k = 1; k < n; k++) {
                    PhotoFix.Char a = row.chars.get(k - 1), b = row.chars.get(k);
                    double slack = 0.3 * Math.max(1, Math.min(a.right - a.left, b.right - b.left));
                    if (x >= a.right - slack && x <= b.left + slack && x > (a.left + a.right) / 2.0 && x < (b.left + b.right) / 2.0) at[k] = true;
                }
            }
        int from = 0, text = 0;
        for (int k = 1; k <= n; k++) {
            if (k < n && !at[k]) continue;
            if (from == 0 && k == n) break;
            int stop = text, top = Integer.MAX_VALUE, bottom = 0;
            for (PhotoFix.Char c : row.chars.subList(from, k)) {
                top = Math.min(top, c.top);
                bottom = Math.max(bottom, c.bottom);
                int found = row.line.text.indexOf(c.text, stop);
                if (found >= 0) stop = found + c.text.length();
            }
            PhotoMarks.Row piece = new PhotoMarks.Row(row.block, new PhotoLines.Line(row.line.text.substring(text, k == n ? row.line.text.length() : stop),
                    row.chars.get(from).left, top, row.chars.get(k - 1).right, bottom), new ArrayList<>(row.chars.subList(from, k)), row.corners);
            System.arraycopy(row.struck, from, piece.struck, 0, k - from);
            System.arraycopy(row.maybe, from, piece.maybe, 0, k - from);
            out.add(piece);
            text = stop;
            from = k;
        }
        return out.isEmpty() ? new ArrayList<>(Arrays.asList(row)) : out;
    }
}
