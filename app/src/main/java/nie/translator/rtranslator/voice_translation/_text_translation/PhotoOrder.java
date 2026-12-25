package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The order in which the pieces of a photo are read (no Android class: tested on the desk). The recogniser
 * gives its blocks in an order of its own: the columns of a table one after the other, the list beside a screen's table
 * mixed into the table's rows, the two tiers of a column of vertical writing as one line. Only when the page shows such
 * a shape is the order changed; any other page keeps the order it came in.
 * <ul>
 * <li>A screen or a form with a list or a panel beside the main part, or two columns of text: the parts are read one
 * after the other, from the left.</li>
 * <li>A table: row by row, the cells of a row from the left. A cell's wrapped lines stay together.</li>
 * <li>Vertical writing in tiers (a newspaper): a line that runs over the gap between two tiers is cut there; the tiers
 * from the top, the lines of a tier from the right. A last line of one or two characters is a line like the others.</li>
 * </ul>
 * A photo a little askew (PhotoLevel corrects from 2 degrees) is measured as if it were level ({@link #level}); one whose
 * lines have no common slant keeps its order.
 */
final class PhotoOrder {
    private PhotoOrder() {}

    /** the setting, on by default (the owner's choice); off: the order is the recogniser's */
    static final String KEY = "photoOrder";
    /** the setting of the button that copies a photo's table with its rows and columns ({@link #tabbed}), off by default */
    static final String TABLE_KEY = "photoTableCopy";

    /** a table: at least this many rows with two cells or more */
    static final int TABLE_ROWS = 3;
    /** a side part: it is at least this share of the page's height */
    static final double PART_HEIGHT = 0.5;
    /** Lines of one cell are closer than this part of a line; cells of a table read column by column, further. */
    static final double CELL_GAP = 0.15;
    /** A page more askew than this (about 5 degrees) is not put in order: the boxes of its lines overlap. */
    static final double MOST_SLOPE = 0.09;
    /** A line this far (1.5 degrees, as PhotoLevel.OWN_WAY) from the slant of the page goes its own way. */
    private static final double OWN_WAY = 0.026;

    /** A line and its box as it would be on a level page. */
    private static final class Placed {
        final PhotoMarks.Row row;
        final int block, left, top, right, bottom;

        Placed(PhotoMarks.Row row, int left, int top, int right, int bottom) {
            this.row = row;
            this.block = row.block;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int height() {
            return Math.max(1, bottom - top);
        }
    }

    /** A piece of the page read as one: a cell, a paragraph, the lines of one block close together. */
    private static final class Unit {
        final List<Placed> rows = new ArrayList<>();
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        final int first;   //where it came in

        Unit(int first) {
            this.first = first;
        }

        void add(Placed r) {
            rows.add(r);
            left = Math.min(left, r.left);
            top = Math.min(top, r.top);
            right = Math.max(right, r.right);
            bottom = Math.max(bottom, r.bottom);
        }

        int lineHeight() {
            return rows.get(0).height();
        }
    }

    /** The rows in the order to read; the same list when the page has none of the shapes above. */
    static List<PhotoMarks.Row> order(List<PhotoMarks.Row> rows) {
        if (rows.size() < 3) return rows;
        int vertical = 0;
        for (PhotoMarks.Row r : rows) if (down(r)) vertical++;
        if (vertical * 2 > rows.size()) {
            List<PhotoMarks.Row> tiers = tiers(rows);
            return tiers == null ? rows : tiers;
        }
        List<Placed> placed = level(rows);
        if (placed == null) return rows;
        List<Unit> units = units(placed, true);
        List<List<Unit>> parts = parts(units);
        boolean changed = parts.size() > 1;
        List<List<Unit>> ordered = new ArrayList<>();
        for (List<Unit> part : parts) {
            List<List<Unit>> table = table(part);
            if (table != null) {
                changed = true;
                ordered.addAll(table);
            } else {
                part.sort((a, b) -> Integer.compare(a.first, b.first));
                for (Unit u : part) ordered.add(Collections.singletonList(u));
            }
        }
        if (!changed) return rows;
        List<PhotoMarks.Row> out = new ArrayList<>();
        int block = 0;
        for (List<Unit> line : ordered)
            for (Unit u : line) {
                block++;
                for (Placed r : u.rows) out.add(r.row.in(block));
            }
        return out;
    }

    /**
     * The tables of the page as rows of cells, for a copy that keeps them (tabs between the cells, as a spreadsheet takes
     * them); the rest of the page as rows of one cell each, in the order of {@link #order}. A cell's lines are joined. A
     * column is a place where the cells of at least {@link #TABLE_ROWS} rows begin: a row without a cell there has an
     * empty one. Null when the page has no table.
     */
    static List<List<String>> cells(List<PhotoMarks.Row> rows) {
        if (rows.size() < 3) return null;
        for (PhotoMarks.Row r : rows) if (down(r)) return null;
        List<Placed> placed = level(rows);
        if (placed == null) return null;
        List<List<String>> out = new ArrayList<>();
        boolean any = false;
        for (List<Unit> part : parts(units(placed, true))) {
            //also a table whose cells already come row by row, which {@link #order} leaves as it is
            List<Placed> given = new ArrayList<>();
            for (Unit u : inOrder(part)) given.addAll(u.rows);
            List<List<Unit>> table = grid(units(given, false));
            if (table == null) table = grid(part);
            if (table != null && prose(table)) table = null;
            if (table == null) {
                part.sort((a, b) -> Integer.compare(a.first, b.first));
                for (Unit u : part) out.add(Collections.singletonList(text(Collections.singletonList(u))));
                continue;
            }
            any = true;
            List<Integer> starts = starts(table);
            for (List<Unit> row : table) {
                List<List<Unit>> byColumn = new ArrayList<>();
                int before = -1;
                for (Unit u : row) {
                    int col = 0;
                    for (int k = 0; k < starts.size(); k++) if (starts.get(k) <= u.left + u.lineHeight()) col = k;
                    //a unit that begins under its left neighbour's column goes on with its cell
                    if (col < before) col = before;
                    while (byColumn.size() <= col) byColumn.add(new ArrayList<>());
                    byColumn.get(col).add(u);
                    before = col;
                }
                List<String> cells = new ArrayList<>();
                for (List<Unit> c : byColumn) cells.add(text(c));
                out.add(cells);
            }
        }
        return any ? out : null;
    }

    /**
     * Columns of running text side by side, not a table: in a column, most lines go on with the sentence of the line
     * above ({@link PhotoLines#join} joins them).
     */
    private static boolean prose(List<List<Unit>> table) {
        java.util.Map<Integer, List<PhotoLines.Line>> byStart = new java.util.TreeMap<>();
        for (List<Unit> row : table)
            for (Unit u : row) {
                Integer at = null;
                for (int s : byStart.keySet()) if (Math.abs(s - u.left) <= u.lineHeight()) at = s;
                for (Placed r : u.rows) byStart.computeIfAbsent(at == null ? u.left : at, k -> new ArrayList<>()).add(r.row.line);
            }
        for (List<PhotoLines.Line> column : byStart.values()) {
            if (column.size() < TABLE_ROWS) continue;
            int joined = PhotoLines.pieces(Collections.singletonList(column)).size();
            if (joined < 0.7 * column.size()) return true;
        }
        return false;
    }

    /**
     * The same with the ruled lines of the picture: where they make a grid, each line read goes into the cell its middle
     * is in, and the cells are those of the grid (an empty cell stays empty). Lines above and below the grid are rows of
     * one cell. Without a grid, as {@link #cells(List)}.
     */
    static List<List<String>> cells(List<PhotoMarks.Row> rows, PhotoRules rules) {
        if (rules == null || !rules.grid()) return cells(rows);
        int across = rules.across.size() - 1, down = rules.down.size() - 1;
        List<List<List<PhotoMarks.Row>>> grid = new ArrayList<>();
        for (int r = 0; r < across; r++) {
            List<List<PhotoMarks.Row>> cells = new ArrayList<>();
            for (int c = 0; c < down; c++) cells.add(new ArrayList<>());
            grid.add(cells);
        }
        List<PhotoMarks.Row> above = new ArrayList<>(), below = new ArrayList<>();
        int inGrid = 0;
        for (PhotoMarks.Row row : rows) {
            PhotoLines.Line l = row.line;
            float x = (l.left + l.right) / 2f, y = (l.top + l.bottom) / 2f;
            int r = PhotoRules.between(rules.across, y), c = PhotoRules.between(rules.down, x);
            if (r >= 0 && c >= 0) {
                grid.get(r).get(c).add(row);
                inGrid++;
            } else if (y < rules.across.get(0) || r >= 0) above.add(row);   //beside the grid: before it
            else below.add(row);
        }
        if (inGrid * 2 < rows.size()) return cells(rows);   //lines that are no table of these words
        List<List<String>> out = new ArrayList<>();
        for (PhotoMarks.Row row : byTop(above)) out.add(Collections.singletonList(row.line.text));
        for (List<List<PhotoMarks.Row>> cells : grid) {
            List<String> texts = new ArrayList<>();
            boolean any = false;
            for (List<PhotoMarks.Row> cell : cells) {
                List<PhotoLines.Line> lines = new ArrayList<>();
                for (PhotoMarks.Row row : byTop(cell)) lines.add(row.line);
                texts.add(PhotoLines.text(lines));
                any |= !cell.isEmpty();
            }
            if (any) out.add(texts);
        }
        for (PhotoMarks.Row row : byTop(below)) out.add(Collections.singletonList(row.line.text));
        return out;
    }

    /** From the top; lines at one height from the left. */
    private static List<PhotoMarks.Row> byTop(List<PhotoMarks.Row> rows) {
        List<PhotoMarks.Row> out = new ArrayList<>(rows);
        out.sort((a, b) -> {
            PhotoLines.Line p = a.line, q = b.line;
            int h = Math.max(1, Math.min(p.bottom - p.top, q.bottom - q.top));
            if (Math.abs(p.top - q.top) < h / 2) return Integer.compare(p.left, q.left);
            return Integer.compare(p.top, q.top);
        });
        return out;
    }

    /** The cells as text: a tab between the cells of a row, a line for each row. */
    static String tabbed(List<List<String>> cells) {
        StringBuilder b = new StringBuilder();
        for (List<String> row : cells) {
            if (b.length() > 0) b.append('\n');
            b.append(String.join("\t", row));
        }
        return b.toString();
    }

    /**
     * Where the columns of a table begin, from the left: places where a cell begins in at least {@link #TABLE_ROWS} rows,
     * with a gap before it. A recogniser cuts "朝食後 アムロジピン" at its space; the second word, close after the
     * first, begins no column even where it stands at the same place in every row.
     */
    private static List<Integer> starts(List<List<Unit>> table) {
        List<int[]> starts = new ArrayList<>();   //{place, rows with a gap before it, rows close after a word}
        for (List<Unit> row : table) {
            Unit previous = null;
            for (Unit u : row) {
                int[] found = null;
                for (int[] s : starts) if (Math.abs(s[0] - u.left) <= u.lineHeight()) found = s;
                if (found == null) starts.add(found = new int[]{u.left, 0, 0});
                boolean close = previous != null && Math.abs(u.top - previous.top) < 0.6 * previous.lineHeight()
                        && u.left > previous.left && u.left - previous.right < SPACE * previous.lineHeight();
                found[close ? 2 : 1]++;
                previous = u;
            }
        }
        List<Integer> out = new ArrayList<>();
        for (int[] s : starts) if (s[1] >= TABLE_ROWS && s[1] > s[2]) out.add(s[0]);
        Collections.sort(out);
        if (out.isEmpty()) out.add(Integer.MIN_VALUE);
        out.set(0, Integer.MIN_VALUE);   //what begins left of the first column is in it
        return out;
    }

    /** a gap narrower than this (in line heights) is a space between two words of one cell */
    static final double SPACE = 0.3;

    /** The text of units read one after the other, each from the top. */
    private static String text(List<Unit> units) {
        List<PhotoLines.Line> lines = new ArrayList<>();
        for (Unit u : units) for (Placed r : u.rows) lines.add(r.row.line);
        return PhotoLines.text(lines);
    }

    /**
     * The lines with their boxes as on a level page: moved by the slant of the page where they stand, and as high as the
     * line itself (the box around a long slanted line is much higher). Null when the page has no common slant, or more
     * than {@link #MOST_SLOPE}.
     */
    private static List<Placed> level(List<PhotoMarks.Row> rows) {
        List<double[]> lines = new ArrayList<>();   //{height on the page, slope, length}
        double middle = 0;
        for (PhotoMarks.Row r : rows) {
            middle += (r.line.left + r.line.right) / 2.0 / rows.size();
            if (r.vertical() || r.chars.size() < 2) continue;
            double dx = r.corners[2] - r.corners[0] + r.corners[4] - r.corners[6], dy = r.corners[3] - r.corners[1] + r.corners[5] - r.corners[7];
            if (dx > 0) lines.add(new double[]{(r.line.top + r.line.bottom) / 2.0, dy / dx, dx / 2});
        }
        double all = slope(lines);
        double length = 0, own = 0;
        for (double[] l : lines) {
            length += l[2];
            if (Math.abs(l[1] - all) > OWN_WAY + 6 / l[2]) own += l[2];   //the corners of a short line are not that exact
        }
        if (Math.abs(all) > MOST_SLOPE || own > 0.4 * length) return null;
        //seen from the side, the slant changes down the page: that of its upper and of its lower half
        double y0 = 0, y1 = 1, s0 = all, s1 = all;
        lines.sort((a, b) -> Double.compare(a[0], b[0]));
        int half = lines.size() / 2;
        if (half >= 4) {
            List<double[]> upper = lines.subList(0, half), lower = lines.subList(lines.size() - half, lines.size());
            y0 = upper.get(half / 2)[0];
            y1 = Math.max(y0 + 1, lower.get(half / 2)[0]);
            s0 = slope(upper);
            s1 = slope(lower);
        }
        //turned with the lines, or not (a page seen from the side): the way that puts more lines at the same left edge
        int turned = 0, upright = 0;
        for (int i = 0; i < rows.size(); i++)
            for (int j = 0; j < i; j++) {
                PhotoLines.Line a = rows.get(i).line, b = rows.get(j).line;
                double near = 0.25 * Math.max(1, Math.min(a.bottom - a.top, b.bottom - b.top)), dx = a.left - b.left;
                if (Math.abs(dx) <= near) upright++;
                if (Math.abs(dx + all * (a.top - b.top)) <= near) turned++;
            }
        double lean = turned > upright ? all : 0;
        List<Placed> out = new ArrayList<>();
        for (PhotoMarks.Row r : rows) {
            PhotoLines.Line l = r.line;
            double x = (l.left + l.right) / 2.0, y = (l.top + l.bottom) / 2.0;
            double slope = s0 + (s1 - s0) * Math.max(0, Math.min(1, (y - y0) / (y1 - y0)));
            double dx = r.corners[2] - r.corners[0] + r.corners[4] - r.corners[6], dy = r.corners[3] - r.corners[1] + r.corners[5] - r.corners[7];
            double height = l.bottom - l.top, line = r.vertical() || dx <= 0 ? height : Math.max(height / 5, height - Math.abs(dy / dx) * (l.right - l.left));
            double at = y - slope * (x - middle);
            int move = (int) Math.round(lean * y), top = (int) Math.round(at - line / 2);
            out.add(new Placed(r, l.left + move, top, l.right + move, top + (int) Math.round(line)));
        }
        return out;
    }

    /** The slope of most of the lines, the long ones counting more (weighted median); 0 when there are none. */
    private static double slope(List<double[]> lines) {
        List<double[]> sorted = new ArrayList<>(lines);
        sorted.sort((a, b) -> Double.compare(a[1], b[1]));
        double length = 0, sum = 0;
        for (double[] l : sorted) length += l[2];
        for (double[] l : sorted) if ((sum += l[2]) >= length / 2) return l[1];
        return 0;
    }

    /**
     * Each block, cut where its lines are far apart, or, when most of its lines begin at the height of a line of
     * two other blocks, before each such line: a recogniser's block can be a whole column of a table. A line that begins
     * at no other line's height, or right under the one before ({@link #CELL_GAP}), stays with it (a cell's wrapped
     * line).
     * @param cells false: only where the lines are far apart
     */
    private static List<Unit> units(List<Placed> rows, boolean cells) {
        //a line is level when lines of two other blocks begin at its height: a table of three columns or more. Two
        //columns of running text also have their lines side by side, so two blocks are not enough.
        boolean[] level = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            Set<Integer> others = new HashSet<>();
            for (Placed o : rows)
                if (o.block != rows.get(i).block && sameHeight(rows.get(i), o)) others.add(o.block);
            level[i] = others.size() >= 2;
        }
        List<Unit> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); ) {
            int end = i, levelled = 0;
            while (end < rows.size() && rows.get(end).block == rows.get(i).block) if (level[end++]) levelled++;
            boolean column = cells && end - i >= 2 && levelled * 2 >= end - i;
            Unit cur = null;
            Placed previous = null;
            for (int k = i; k < end; k++) {
                Placed r = rows.get(k);
                int gap = previous == null ? 0 : r.top - previous.bottom;
                int h = previous == null ? 1 : previous.height();
                boolean apart = previous == null || (column && level[k] && gap > CELL_GAP * h) || gap > 0.6 * h
                        || r.top < previous.top;
                if (apart) {
                    cur = new Unit(k);
                    out.add(cur);
                }
                cur.add(r);
                previous = r;
            }
            i = end;
        }
        return out;
    }

    private static boolean sameHeight(Placed a, Placed b) {
        int h = Math.max(a.height(), b.height());
        return Math.abs(a.top - b.top) < 0.6 * h;
    }

    /**
     * The page cut at an empty stripe from top to bottom, when there is writing on both sides over at least
     * {@link #PART_HEIGHT} of the page's height: a list or a panel beside the main part, or two columns of text. The
     * parts are read from the left.
     */
    private static List<List<Unit>> parts(List<Unit> units) {
        List<Unit> byLeft = new ArrayList<>(units);
        byLeft.sort((a, b) -> Integer.compare(a.left, b.left));
        int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
        for (Unit u : units) {
            top = Math.min(top, u.top);
            bottom = Math.max(bottom, u.bottom);
        }
        double tall = PART_HEIGHT * Math.max(1, bottom - top);
        List<List<Unit>> parts = new ArrayList<>();
        List<Unit> cur = new ArrayList<>();
        int edge = Integer.MIN_VALUE;
        for (Unit u : byLeft) {
            if (!cur.isEmpty() && u.left > edge + u.lineHeight() && height(cur) >= tall && height(rest(byLeft, u)) >= tall
                    && !aligned(cur, rest(byLeft, u), 0.6) && !aligned(rest(byLeft, u), cur, 0.3)) {
                parts.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(u);
            edge = Math.max(edge, u.right);
        }
        parts.add(cur);
        return parts;
    }

    /**
     * Most units of {@code side} begin at the height ({@code near}: part of a line) of a unit of {@code other}: the two
     * are columns of one table. A column with empty cells is found from its own side. A side of two columns or more
     * (name and time beside a long cell) is also matched with the lines inside the units of {@code other}; one column of
     * running text is not, or two columns of text would never be told apart.
     */
    private static boolean aligned(List<Unit> side, List<Unit> other, double near) {
        int n = 0;
        boolean lines = columns(side) >= 2;
        for (Unit a : side)
            if (beside(a, other, near, lines)) n++;
        return n * 2 > side.size();
    }

    /** Running text has a line within 0.6 of a line of any height: beside its lines only this near counts, or a list of two columns is read into it. */
    private static final double LINE_NEAR = 0.3;

    /**
     * A unit of {@code other} begins at the height of {@code a}; with {@code lines} any line of it does, as in a long cell
     * that runs on into the next row of a table when the rule between the rows is thinner than the gap between lines.
     */
    private static boolean beside(Unit a, List<Unit> other, double near, boolean lines) {
        for (Unit b : other) {
            if (!lines) {
                if (Math.abs(a.top - b.top) < near * Math.max(a.lineHeight(), b.lineHeight())) return true;
                continue;
            }
            for (Placed r : b.rows)
                if (Math.abs(a.top - r.top) < Math.min(near, LINE_NEAR) * Math.max(a.lineHeight(), r.height())) return true;
        }
        return false;
    }

    /** How many places the units begin at, one line height apart or more. */
    private static int columns(List<Unit> units) {
        List<Integer> starts = new ArrayList<>();
        for (Unit u : units) {
            boolean found = false;
            for (int s : starts) if (Math.abs(s - u.left) <= u.lineHeight()) found = true;
            if (!found) starts.add(u.left);
        }
        return starts.size();
    }

    private static List<Unit> rest(List<Unit> byLeft, Unit from) {
        return byLeft.subList(byLeft.indexOf(from), byLeft.size());
    }

    private static int height(List<Unit> us) {
        int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
        for (Unit u : us) {
            top = Math.min(top, u.top);
            bottom = Math.max(bottom, u.bottom);
        }
        return bottom - top;
    }

    /**
     * The units as the rows of a table, each row from the left; null when they are no table, or when its cells come row
     * by row already.
     */
    private static List<List<Unit>> table(List<Unit> units) {
        //with the blocks whole first: a cell of several lines, cut into its lines, goes back up to the next cell also in
        //a table read row by row
        List<Placed> given = new ArrayList<>();
        for (Unit u : inOrder(units)) given.addAll(u.rows);
        List<Unit> whole = units(given, false);
        List<List<Unit>> rows = grid(whole);
        if (rows != null && climbs(whole) < 2) return backwards(whole, rows) >= TABLE_ROWS ? rows : null;
        return climbs(units) < 2 ? null : grid(units);
    }

    /** How many rows were given with a cell after one on its right (a page askew, read by the height of its lines). */
    private static int backwards(List<Unit> units, List<List<Unit>> rows) {
        List<Unit> given = inOrder(units);
        int n = 0;
        for (List<Unit> row : rows)
            for (int i = 1; i < given.size(); i++) {
                Unit a = given.get(i - 1), b = given.get(i);
                if (b.left < a.left - a.lineHeight() && row.contains(a) && row.contains(b)) {
                    n++;
                    break;
                }
            }
        return n;
    }

    private static List<Unit> inOrder(List<Unit> units) {
        List<Unit> given = new ArrayList<>(units);
        given.sort((a, b) -> Integer.compare(a.first, b.first));
        return given;
    }

    /** How often the units, read as given, go back up: at least twice in a table read column by column. */
    private static int climbs(List<Unit> units) {
        List<Unit> given = inOrder(units);
        int climbs = 0;
        for (int i = 1; i < given.size(); i++)
            if (given.get(i).top < given.get(i - 1).top - given.get(i - 1).lineHeight()) climbs++;
        return climbs;
    }

    /**
     * The rows of a table, or null. A row begins with the highest unit left; the units whose top is within most of its
     * first line belong to it. A table has {@link #TABLE_ROWS} rows of two cells or more, and their cells begin at the
     * same places from row to row.
     */
    private static List<List<Unit>> grid(List<Unit> units) {
        if (units.size() < 2 * TABLE_ROWS) return null;
        List<Unit> byTop = new ArrayList<>(units);
        byTop.sort((a, b) -> Integer.compare(a.top, b.top));
        List<List<Unit>> rows = new ArrayList<>();
        for (Unit u : byTop) {
            List<Unit> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null && u.top < last.get(0).top + 0.6 * last.get(0).lineHeight()) last.add(u);
            else {
                List<Unit> row = new ArrayList<>();
                row.add(u);
                rows.add(row);
            }
        }
        for (List<Unit> row : rows) inRow(row);
        //the places where cells begin, and how many rows use each
        List<int[]> starts = new ArrayList<>();
        int wide = 0;
        for (List<Unit> row : rows) {
            if (row.size() < 2) continue;
            wide++;
            for (Unit u : row) {
                int[] found = null;
                for (int[] s : starts) if (Math.abs(s[0] - u.left) <= u.lineHeight()) found = s;
                if (found == null) starts.add(new int[]{u.left, 1});
                else found[1]++;
            }
        }
        if (wide < TABLE_ROWS) return null;
        //most units stand in rows of two cells or more: two columns of running text meet only now and then
        int inWide = 0;
        for (List<Unit> row : rows) if (row.size() >= 2) inWide += row.size();
        if (inWide < 0.7 * units.size()) return null;
        int columns = 0;
        for (int[] s : starts) if (s[1] >= TABLE_ROWS) columns++;
        return columns >= 2 ? rows : null;
    }

    /** A row of a table from the left; the units that begin at the same place (lines of one cell) from the top. */
    private static void inRow(List<Unit> row) {
        row.sort((a, b) -> Integer.compare(a.left, b.left));
        for (int i = 0; i < row.size(); ) {
            int end = i + 1;
            while (end < row.size() && row.get(end).left - row.get(end - 1).left <= row.get(end - 1).lineHeight()) end++;
            row.subList(i, end).sort((a, b) -> Integer.compare(a.top, b.top));
            i = end;
        }
    }

    /**
     * The line runs down. Two characters one below the other are not twice as high as wide, so PhotoLines does not call
     * them vertical.
     */
    private static boolean down(PhotoMarks.Row r) {
        if (r.vertical() || r.chars.size() != 2) return r.vertical();
        PhotoFix.Char a = r.chars.get(0), b = r.chars.get(1);
        return b.top + b.bottom - a.top - a.bottom > 2 * Math.abs(b.left + b.right - a.left - a.right) && b.top > (a.top + a.bottom) / 2;
    }

    /** On a page of vertical writing: a line that runs down, or of one character (the last of a sentence). */
    private static boolean column(PhotoMarks.Row r) {
        return !r.chars.isEmpty() && (r.chars.size() == 1 || down(r));
    }

    /** where a column stands: the middle of its first character (the box of a slanted line is wider than the line) */
    private static int across(PhotoMarks.Row r) {
        return r.chars.get(0).left + r.chars.get(0).right;
    }

    /**
     * Vertical writing: each line cut where it runs over a gap between tiers. A gap counts as one between tiers when it
     * is wider than half a character and at least half of the lines have it at the same height, or when no line covers
     * half a character of it. Tiers from the top, the lines of a tier from the right;
     * lines that do not run down come before them when they stand above them all, else after. Null when that is the order
     * they came in.
     */
    private static List<PhotoMarks.Row> tiers(List<PhotoMarks.Row> rows) {
        List<int[]> gaps = new ArrayList<>();   //{from, to} of each wide gap of each line
        int lines = 0;
        for (PhotoMarks.Row r : rows) {
            if (!r.vertical() || r.chars.size() < 2) continue;
            lines++;
            int size = Math.max(1, r.line.right - r.line.left);
            for (int k = 1; k < r.chars.size(); k++) {
                int from = r.chars.get(k - 1).bottom, to = r.chars.get(k).top;
                if (to - from > size / 2) gaps.add(new int[]{from, to});
            }
        }
        if (lines < 2) return null;
        //the heights that half of the lines leave empty
        List<Integer> cuts = new ArrayList<>();
        //and the heights that no line covers over half a character (a recogniser that already cut the lines at the tiers)
        List<PhotoMarks.Row> byTop = new ArrayList<>();
        int widths = 0;
        for (PhotoMarks.Row r : rows)
            if (column(r)) {
                byTop.add(r);
                widths += Math.max(1, r.line.right - r.line.left);
            }
        int size = widths / byTop.size();
        byTop.sort((a, b) -> Integer.compare(a.line.top, b.line.top));
        int reach = byTop.get(0).line.bottom;
        for (PhotoMarks.Row r : byTop) {
            if (r.line.top - reach > size / 2) cuts.add((reach + r.line.top) / 2);
            reach = Math.max(reach, r.line.bottom);
        }
        for (int[] g : gaps) {
            int mid = (g[0] + g[1]) / 2, n = 0;
            for (int[] h : gaps) if (h[0] <= mid && mid <= h[1]) n++;
            boolean known = false;
            for (int c : cuts) if (Math.abs(c - mid) < (g[1] - g[0])) known = true;
            if (n * 2 >= lines && !known) cuts.add(mid);
        }
        Collections.sort(cuts);
        List<List<PhotoMarks.Row>> tiers = new ArrayList<>();
        for (int t = 0; t <= cuts.size(); t++) tiers.add(new ArrayList<>());
        List<PhotoMarks.Row> above = new ArrayList<>(), other = new ArrayList<>();
        for (PhotoMarks.Row r : rows) {
            if (!column(r)) {
                (r.line.bottom <= byTop.get(0).line.top ? above : other).add(r);
                continue;
            }
            int from = 0;
            for (int k = 1; k <= r.chars.size(); k++) {
                if (k < r.chars.size() && tier(cuts, r.chars.get(k).top) == tier(cuts, r.chars.get(k - 1).bottom)) continue;
                tiers.get(tier(cuts, r.chars.get(from).top)).add(piece(r, from, k));
                from = k;
            }
        }
        List<PhotoMarks.Row> out = new ArrayList<>();
        int block = 0;
        for (PhotoMarks.Row r : above) out.add(r.in(++block));
        for (List<PhotoMarks.Row> tier : tiers) {
            if (tier.isEmpty()) continue;
            block++;
            tier.sort((a, b) -> Integer.compare(across(b), across(a)));
            for (PhotoMarks.Row r : tier) out.add(r.in(block));
        }
        for (PhotoMarks.Row r : other) out.add(r.in(++block));
        if (cuts.isEmpty()) {
            //one tier: only the order of the lines can be wrong
            boolean same = true;
            for (int i = 0; i < rows.size(); i++) same &= rows.get(i).line == out.get(i).line;
            if (same) return null;
        }
        return out;
    }

    private static int tier(List<Integer> cuts, int y) {
        int t = 0;
        while (t < cuts.size() && y > cuts.get(t)) t++;
        return t;
    }

    /** Characters {@code from} (inclusive) to {@code to} (exclusive) of a vertical line, as a line of their own. */
    private static PhotoMarks.Row piece(PhotoMarks.Row r, int from, int to) {
        if (from == 0 && to == r.chars.size()) return r;
        StringBuilder text = new StringBuilder();
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        for (PhotoFix.Char c : r.chars.subList(from, to)) {
            text.append(c.text);
            left = Math.min(left, c.left);
            top = Math.min(top, c.top);
            right = Math.max(right, c.right);
            bottom = Math.max(bottom, c.bottom);
        }
        PhotoMarks.Row p = new PhotoMarks.Row(r.block, new PhotoLines.Line(text.toString(), left, top, right, bottom), new ArrayList<>(r.chars.subList(from, to)));
        System.arraycopy(r.struck, from, p.struck, 0, to - from);
        System.arraycopy(r.maybe, from, p.maybe, 0, to - from);
        return p;
    }
}
