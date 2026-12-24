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
 * from the top, the lines of a tier from the right.</li>
 * </ul>
 */
final class PhotoOrder {
    private PhotoOrder() {}

    /** a table: at least this many rows with two cells or more */
    static final int TABLE_ROWS = 3;
    /** a side part: it is at least this share of the page's height */
    static final double PART_HEIGHT = 0.5;
    /** Lines of one cell are closer than this part of a line; cells of a table read column by column, further. */
    static final double CELL_GAP = 0.15;

    /** A piece of the page read as one: a cell, a paragraph, the lines of one block close together. */
    private static final class Unit {
        final List<PhotoMarks.Row> rows = new ArrayList<>();
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE, chars;
        final int first;   //where it came in

        Unit(int first) {
            this.first = first;
        }

        void add(PhotoMarks.Row r) {
            rows.add(r);
            left = Math.min(left, r.line.left);
            top = Math.min(top, r.line.top);
            right = Math.max(right, r.line.right);
            bottom = Math.max(bottom, r.line.bottom);
            chars += r.chars.size();
        }

        int lineHeight() {
            PhotoMarks.Row r = rows.get(0);
            return Math.max(1, r.line.bottom - r.line.top);
        }
    }

    /** The rows in the order to read; the same list when the page has none of the shapes above. */
    static List<PhotoMarks.Row> order(List<PhotoMarks.Row> rows) {
        if (rows.size() < 3) return rows;
        int vertical = 0;
        for (PhotoMarks.Row r : rows) if (r.vertical()) vertical++;
        if (vertical * 2 > rows.size()) {
            List<PhotoMarks.Row> tiers = tiers(rows);
            return tiers == null ? rows : tiers;
        }
        List<Unit> units = units(rows);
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
                for (PhotoMarks.Row r : u.rows) out.add(r.in(block));
            }
        return out;
    }

    /**
     * Each block, cut where its lines are far apart, or, when most of its lines begin at the height of a line of
     * two other blocks, before each such line: a recogniser's block can be a whole column of a table. A line that begins
     * at no other line's height, or right under the one before ({@link #CELL_GAP}), stays with it (a cell's wrapped
     * line).
     */
    private static List<Unit> units(List<PhotoMarks.Row> rows) {
        //a line is level when lines of two other blocks begin at its height: a table of three columns or more. Two
        //columns of running text also have their lines side by side, so two blocks are not enough.
        boolean[] level = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            Set<Integer> others = new HashSet<>();
            for (PhotoMarks.Row o : rows)
                if (o.block != rows.get(i).block && sameHeight(rows.get(i), o)) others.add(o.block);
            level[i] = others.size() >= 2;
        }
        List<Unit> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); ) {
            int end = i, levelled = 0;
            while (end < rows.size() && rows.get(end).block == rows.get(i).block) if (level[end++]) levelled++;
            boolean column = end - i >= 2 && levelled * 2 >= end - i;
            Unit cur = null;
            PhotoMarks.Row previous = null;
            for (int k = i; k < end; k++) {
                PhotoMarks.Row r = rows.get(k);
                int gap = previous == null ? 0 : r.line.top - previous.line.bottom;
                int h = previous == null ? 1 : Math.max(1, previous.line.bottom - previous.line.top);
                boolean apart = previous == null || (column && level[k] && gap > CELL_GAP * h) || gap > 0.6 * h
                        || r.line.top < previous.line.top;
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

    private static boolean sameHeight(PhotoMarks.Row a, PhotoMarks.Row b) {
        int h = Math.max(a.line.bottom - a.line.top, b.line.bottom - b.line.top);
        return Math.abs(a.line.top - b.line.top) < 0.6 * Math.max(1, h);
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
                    && !aligned(cur, rest(byLeft, u))) {
                parts.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(u);
            edge = Math.max(edge, u.right);
        }
        parts.add(cur);
        return parts;
    }

    /** Most units of {@code side} begin at the height of a unit of {@code other}: the two are columns of one table. */
    private static boolean aligned(List<Unit> side, List<Unit> other) {
        int n = 0;
        for (Unit a : side)
            for (Unit b : other)
                if (Math.abs(a.top - b.top) < 0.6 * Math.max(a.lineHeight(), b.lineHeight())) {
                    n++;
                    break;
                }
        return n * 2 > side.size();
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
     * The units as the rows of a table, each row from the left; null when they are no table. A row begins with the
     * highest unit left; the units whose top is within most of its first line belong to it. A table has
     * {@link #TABLE_ROWS} rows of two cells or more, and their cells begin at the same places from row to row. A page whose
     * cells come row by row already is left alone.
     */
    private static List<List<Unit>> table(List<Unit> units) {
        if (units.size() < 2 * TABLE_ROWS) return null;
        //read as given, the cells go back up at least twice (a table read column by column); a recogniser that
        //already reads row by row is left as it is
        List<Unit> given = new ArrayList<>(units);
        given.sort((a, b) -> Integer.compare(a.first, b.first));
        int climbs = 0;
        for (int i = 1; i < given.size(); i++)
            if (given.get(i).top < given.get(i - 1).top - given.get(i - 1).lineHeight()) climbs++;
        if (climbs < 2) return null;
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
     * Vertical writing: each line cut where it runs over a gap between tiers. A gap counts as one between tiers when it
     * is wider than half a character and at least half of the lines have it at the same height, or when no line covers
     * half a character of it. Tiers from the top, the lines of a tier from the right; null when that is the order they came in.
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
            if (r.vertical()) {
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
        List<PhotoMarks.Row> other = new ArrayList<>();
        for (PhotoMarks.Row r : rows) {
            if (!r.vertical() || r.chars.isEmpty()) {
                other.add(r);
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
        for (List<PhotoMarks.Row> tier : tiers) {
            if (tier.isEmpty()) continue;
            block++;
            tier.sort((a, b) -> Integer.compare(b.line.right, a.line.right));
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
