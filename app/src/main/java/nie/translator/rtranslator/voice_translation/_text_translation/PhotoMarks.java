package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.445: the text as the writer left it (no Android class: tested on the desk). Characters crossed out are left out,
 * a correction written small beside them takes their place, and furigana are not a sentence of their own.
 */
final class PhotoMarks {
    private PhotoMarks() {}

    /** One line as read, with its characters; {@code struck}: crossed out or blacked out, one for each character. */
    static final class Row {
        final int block;
        final PhotoLines.Line line;
        final List<PhotoFix.Char> chars;
        final boolean[] struck;
        /** perhaps crossed out (one dark line): the user is asked */
        final boolean[] maybe;
        /** clockwise from the start of the line, {x0, y0, .. x3, y3} */
        final float[] corners;

        Row(int block, PhotoLines.Line line, List<PhotoFix.Char> chars) {
            this(block, line, chars, PhotoLevel.alongLine(new float[]{line.left, line.top, line.right, line.top, line.right, line.bottom, line.left, line.bottom}, line.vertical()));
        }

        Row(int block, PhotoLines.Line line, List<PhotoFix.Char> chars, float[] corners) {
            this.block = block;
            this.line = line;
            this.chars = chars;
            this.struck = new boolean[chars.size()];
            this.maybe = new boolean[chars.size()];
            this.corners = corners;
        }

        Row in(int block) {
            Row r = new Row(block, line, chars, corners);
            System.arraycopy(struck, 0, r.struck, 0, struck.length);
            System.arraycopy(maybe, 0, r.maybe, 0, maybe.length);
            return r;
        }

        boolean vertical() {
            return line.vertical();
        }

        /** the size of its characters: across the line */
        int size() {
            return (int) Math.round(Math.hypot((corners[6] - corners[0] + corners[4] - corners[2]) / 2, (corners[7] - corners[1] + corners[5] - corners[3]) / 2));
        }

        /** how far the middle of the other line lies beside this one: below, or for vertical writing on the right */
        double beside(Row other) {
            double ux = corners[2] - corners[0] + corners[4] - corners[6], uy = corners[3] - corners[1] + corners[5] - corners[7], u = Math.max(1, Math.hypot(ux, uy));
            double dx = (other.line.left + other.line.right - line.left - line.right) / 2.0, dy = (other.line.top + other.line.bottom - line.top - line.bottom) / 2.0;
            return vertical() ? (dx * uy - dy * ux) / u : (dy * ux - dx * uy) / u;
        }
    }

    static final class Result {
        final List<Row> rows = new ArrayList<>();
        /** what was left out, in the order of the page; "→" and the correction after it where there is one */
        final List<String> removed = new ArrayList<>();
    }

    /** The same rows with the doubtful ones taken as crossed out too, or null when there are none. */
    static List<Row> withMaybe(List<Row> rows) {
        List<Row> out = new ArrayList<>();
        boolean any = false;
        for (Row r : rows) {
            Row copy = r.in(r.block);
            for (int k = 0; k < copy.struck.length; k++) if (copy.maybe[k] && !copy.struck[k]) any = copy.struck[k] = true;
            out.add(copy);
        }
        return any ? out : null;
    }

    /** The words perhaps crossed out. */
    static List<String> maybe(List<Row> rows) {
        List<String> out = new ArrayList<>();
        for (Row r : rows) {
            StringBuilder word = new StringBuilder();
            for (int k = 0; k <= r.maybe.length; k++) {
                if (k < r.maybe.length && r.maybe[k] && !r.struck[k]) word.append(r.chars.get(k).text);
                else if (word.length() > 0) {
                    out.add(word.toString());
                    word.setLength(0);
                }
            }
        }
        return out;
    }

    static Result apply(List<Row> rows) {
        Result result = new Result();
        boolean[] gone = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) gone[i] = furigana(rows, i);
        List<List<int[]>> runs = new ArrayList<>();   //of each row {from, to, the row of the correction or -1}
        for (int i = 0; i < rows.size(); i++) {
            List<int[]> of = new ArrayList<>();
            runs.add(of);
            if (gone[i]) continue;
            Row row = rows.get(i);
            for (int from = 0; from < row.struck.length; from++) {
                if (!row.struck[from]) continue;
                int to = from;
                while (to + 1 < row.struck.length && row.struck[to + 1]) to++;
                int by = correction(rows, gone, i, from, to);
                if (by >= 0) gone[by] = true;
                of.add(new int[]{from, to, by});
                from = to;
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (gone[i]) continue;
            if (runs.get(i).isEmpty()) {
                result.rows.add(row);
                continue;
            }
            StringBuilder text = new StringBuilder();
            List<PhotoFix.Char> chars = new ArrayList<>();
            int at = 0, next = 0;   //the text has spaces between words that are no characters
            for (int k = 0; k < row.chars.size(); k++) {
                PhotoFix.Char c = row.chars.get(k);
                int found = row.line.text.indexOf(c.text, at);
                String space = found > at ? row.line.text.substring(at, found) : "";
                if (found >= 0) at = found + c.text.length();
                int[] run = next < runs.get(i).size() ? runs.get(i).get(next) : null;
                if (run == null || k < run[0]) {
                    text.append(space).append(c.text);
                    chars.add(c);
                    continue;
                }
                if (k < run[1]) continue;
                StringBuilder old = new StringBuilder();
                for (int j = run[0]; j <= run[1]; j++) old.append(row.chars.get(j).text);
                if (run[2] >= 0) {
                    Row by = rows.get(run[2]);
                    text.append(by.line.text);
                    chars.addAll(by.chars);
                    old.append("→").append(by.line.text);
                }
                result.removed.add(old.toString());
                next++;
            }
            if (chars.isEmpty()) continue;
            PhotoLines.Line l = row.line;
            result.rows.add(new Row(row.block, new PhotoLines.Line(text.toString(), l.left, l.top, l.right, l.bottom), chars, row.corners));
        }
        return result;
    }

    /** The line written small right beside the characters crossed out (above, below; for vertical writing right or left), or -1. */
    private static int correction(List<Row> rows, boolean[] gone, int index, int from, int to) {
        Row row = rows.get(index);
        int size = Math.max(1, row.size()), best = -1;
        double nearest = size * 0.6;
        int start = along(row, row.chars.get(from), true), end = along(row, row.chars.get(to), false);
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i == index || gone[i] || r.chars.isEmpty() || anyStruck(r)) continue;
            if (r.line.text.length() > 1 && r.vertical() != row.vertical()) continue;
            int across = r.size();
            if (across > size * 0.8 || r.chars.size() > (to - from + 1) * 2 + 2) continue;
            int a = row.vertical() ? r.line.top : r.line.left, b = row.vertical() ? r.line.bottom : r.line.right;
            if (Math.min(b, end) - Math.max(a, start) < (b - a) * 0.5) continue;   //most of it is beside them
            double gap = Math.abs(row.beside(r)) - (row.size() + r.size()) / 2.0;
            if (gap < -size * 0.5 || Math.max(0, gap) >= nearest) continue;
            nearest = Math.max(0, gap) + 0.5;
            best = i;
        }
        return best;
    }

    private static int along(Row row, PhotoFix.Char c, boolean start) {
        return row.vertical() ? (start ? c.top : c.bottom) : (start ? c.left : c.right);
    }

    private static boolean anyStruck(Row r) {
        for (boolean b : r.struck) if (b) return true;
        return false;
    }

    /** Small kana right above kanji (for vertical writing on their right): how they are read, not a sentence. */
    private static boolean furigana(List<Row> rows, int index) {
        Row small = rows.get(index);
        if (small.chars.isEmpty() || anyStruck(small)) return false;
        for (PhotoFix.Char c : small.chars) if (!kana(c.text)) return false;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i == index || anyStruck(r)) continue;
            boolean v = r.vertical();
            int size = r.size(), across = small.size();
            if (across > size * 0.6) continue;
            double gap = (v ? r.beside(small) : -r.beside(small)) - (size + across) / 2.0;
            if (gap < -size * 0.4 || gap > size * 0.3) continue;
            int a = v ? small.line.top : small.line.left, b = v ? small.line.bottom : small.line.right, kanji = 0, others = 0;
            for (PhotoFix.Char c : r.chars) {
                int middle = v ? (c.top + c.bottom) / 2 : (c.left + c.right) / 2;
                if (middle < a || middle > b) continue;
                if (Character.UnicodeScript.of(c.text.codePointAt(0)) == Character.UnicodeScript.HAN) kanji++; else others++;
            }
            if (kanji > others) return true;
        }
        return false;
    }

    private static boolean kana(String s) {
        return s.codePoints().allMatch(c -> {
            Character.UnicodeScript u = Character.UnicodeScript.of(c);
            return u == Character.UnicodeScript.HIRAGANA || u == Character.UnicodeScript.KATAKANA || c == 'ー' || c == '・';
        });
    }

    /**
     * Lines with a wide gap are taken apart there: two columns read as one line, or the cells of a table. The gap is
     * judged by the other gaps of the same line: a heading spread out evenly stays whole. Columns of running text are
     * read one after the other, short cells row by row.
     */
    static List<Row> split(List<Row> rows) {
        List<Row> out = new ArrayList<>();
        int next = 0;
        for (int i = 0; i < rows.size(); ) {
            int end = i;
            while (end < rows.size() && rows.get(end).block == rows.get(i).block) end++;
            List<List<Row>> parts = new ArrayList<>();
            int apart = 0, longer = 0, low = Integer.MIN_VALUE, high = Integer.MAX_VALUE;
            for (Row r : rows.subList(i, end)) {
                List<Row> p = cells(r);
                parts.add(p);
                if (p.size() != 2) continue;
                apart++;
                if (p.get(0).chars.size() >= PhotoLines.MIN_WRAPPED_CHARS && p.get(1).chars.size() >= PhotoLines.MIN_WRAPPED_CHARS) longer++;
                low = Math.max(low, r.vertical() ? p.get(0).line.bottom : p.get(0).line.right);
                high = Math.min(high, r.vertical() ? p.get(1).line.top : p.get(1).line.left);
            }
            boolean columns = apart >= 3 && longer * 2 > apart && low < high;   //one gap goes down through all of them
            if (columns) {
                for (int side = 0; side < 2; side++) {
                    next++;
                    for (List<Row> p : parts) {
                        if (p.size() == 2) out.add(p.get(side).in(next));
                        else for (Row r : p) if (((r.vertical() ? r.line.top : r.line.left) >= low ? 1 : 0) == side) out.add(r.in(next));
                    }
                }
            } else {
                next++;
                for (List<Row> p : parts) {
                    if (p.size() == 1) out.add(p.get(0).in(next));
                    else {
                        for (Row r : p) out.add(r.in(++next));
                        next++;
                    }
                }
            }
            i = end;
        }
        return out;
    }

    /**
     * The rule beside a cell, read as a "|" at the edge of its text, is left out. Beside a figure it may be a 1
     * ("|3:15"): there only with a clear gap; PhotoShapes offers the others.
     */
    static List<Row> withoutRules(List<Row> rows) {
        List<Row> out = new ArrayList<>();
        for (Row r : rows) {
            int from = 0, to = r.chars.size();
            while (from < to - 1 && rule(r, from, from + 1)) from++;
            while (to - 1 > from && rule(r, to - 1, to - 2)) to--;
            if (from == 0 && to == r.chars.size() || r.vertical()) { out.add(r); continue; }
            String text = r.line.text;
            int a = 0, b = text.length();
            for (int k = 0; k < from; k++) a = text.indexOf(r.chars.get(k).text, a) + r.chars.get(k).text.length();
            for (int k = r.chars.size() - 1; k >= to; k--) b = text.lastIndexOf(r.chars.get(k).text, b - 1);
            if (a <= 0 && from > 0 || b < a) { out.add(r); continue; }
            Row cut = new Row(r.block, new PhotoLines.Line(text.substring(a, b), from > 0 ? r.chars.get(from).left : r.line.left, r.line.top,
                    to < r.chars.size() ? r.chars.get(to - 1).right : r.line.right, r.line.bottom), new ArrayList<>(r.chars.subList(from, to)), r.corners);
            System.arraycopy(r.struck, from, cut.struck, 0, to - from);
            System.arraycopy(r.maybe, from, cut.maybe, 0, to - from);
            out.add(cut);
        }
        return out;
    }

    private static boolean rule(Row r, int at, int beside) {
        PhotoFix.Char c = r.chars.get(at), n = r.chars.get(beside);
        if (!"|".equals(c.text) && !"｜".equals(c.text) && !"│".equals(c.text)) return false;
        if (!Character.isDigit(n.text.codePointAt(0))) return true;
        int gap = at < beside ? along(r, n, true) - along(r, c, false) : along(r, c, true) - along(r, n, false);
        return gap > 0.4 * Math.max(1, r.size());
    }

    /** Before which characters the line is taken apart. */
    static boolean[] wideGaps(Row row) {
        int n = row.chars.size();
        boolean[] wide = new boolean[n];
        List<Integer> gaps = new ArrayList<>();
        for (int k = 1; k < n; k++) gaps.add(along(row, row.chars.get(k), true) - along(row, row.chars.get(k - 1), false));
        if (gaps.size() < 2) return wide;
        List<Integer> sorted = new ArrayList<>(gaps);
        java.util.Collections.sort(sorted);
        double usual = Math.max(0, sorted.get((sorted.size() - 1) / 2)), size = Math.max(1, row.size());
        for (int k = 1; k < n; k++) wide[k] = gaps.get(k - 1) > size * 1.8 && gaps.get(k - 1) > usual * 3;
        return wide;
    }

    private static List<Row> cells(Row row) {
        List<Row> out = new ArrayList<>();
        int n = row.chars.size();
        boolean[] wide = wideGaps(row);
        int from = 0, at = 0;
        for (int k = 1; k <= n; k++) {
            if (k < n && !wide[k]) continue;
            if (from == 0 && k == n) { out.add(row); return out; }
            int start = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = 0, bottom = 0, stop = at;
            for (PhotoFix.Char c : row.chars.subList(from, k)) {
                start = Math.min(start, c.left); top = Math.min(top, c.top); right = Math.max(right, c.right); bottom = Math.max(bottom, c.bottom);
                int found = row.line.text.indexOf(c.text, stop);
                if (found >= 0) stop = found + c.text.length();
            }
            Row cell = new Row(row.block, new PhotoLines.Line(row.line.text.substring(at, k == n ? row.line.text.length() : stop), start, top, right, bottom),
                    new ArrayList<>(row.chars.subList(from, k)), row.corners);
            System.arraycopy(row.struck, from, cell.struck, 0, k - from);
            System.arraycopy(row.maybe, from, cell.maybe, 0, k - from);
            out.add(cell);
            at = stop;
            from = k;
        }
        return out;
    }

    /** The lines as PhotoLines.join takes them. */
    static List<List<PhotoLines.Line>> blocks(List<Row> rows) {
        List<List<PhotoLines.Line>> blocks = new ArrayList<>();
        int block = -1;
        for (Row r : rows) {
            if (blocks.isEmpty() || r.block != block) blocks.add(new ArrayList<>());
            block = r.block;
            blocks.get(blocks.size() - 1).add(r.line);
        }
        return blocks;
    }

    static List<PhotoFix.Char> chars(List<Row> rows) {
        List<PhotoFix.Char> out = new ArrayList<>();
        int n = 0;
        for (Row r : rows) {
            n++;
            if (!PhotoLines.hasContent(r.line.text)) continue;
            for (PhotoFix.Char c : r.chars) out.add(new PhotoFix.Char(c.text, n, c.left, c.top, c.right, c.bottom, c.sure));
        }
        return out;
    }
}
