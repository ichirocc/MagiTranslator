package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * A large photo in tiles of about 1024 pixels (no Android class: tested on the desk). A photo is made smaller before it
 * is read, or it fills the memory; on a photo of a whole notice board the small print is then too small for ML Kit,
 * which wants about 16 pixels for a character and gains nothing above 24. Where the lines came out that small, they are
 * read once more from the photo as it was taken, tile by tile. The tiles overlap by a few characters; each character is
 * taken from the tile it stands further inside of, and a line cut by an edge is put together again.
 */
final class PhotoTiles {
    /** lines lower than this (pixels) are read once more, and are made this high */
    static final int SMALL = 20, WANTED = 28;
    static final int SIDE = 1024;
    static final int MAX_TILES = 48;
    /** a page read at once: this many pixels, and not longer than a screen can show */
    private static final double PAGE_PIXELS = 3072.0 * 2304;
    private static final int LONGEST = 8192;
    /** a line only the second reading found is added when it was read this surely */
    static final float SURE_NEW = 0.7f;

    private PhotoTiles() {}

    /**
     * How much smaller the photo is read at first: at the longer side {@code side}, as always, but a long narrow
     * picture (a screen saved by scrolling) keeps its width as far as the same memory allows.
     */
    static double pageScale(int width, int height, int side) {
        double longer = Math.max(width, height), asBefore = side / longer;
        double narrow = Math.min(Math.sqrt(PAGE_PIXELS / ((double) width * height)), LONGEST / longer);
        return Math.min(1, Math.max(asBefore, narrow));
    }

    /** One tile, in pixels of the page; the characters whose middle lies inside {@code own} are taken from it. */
    static final class Tile {
        /** left, top, right, bottom */
        final double[] read, own;

        Tile(double[] read, double[] own) {
            this.read = read;
            this.own = own;
        }

        /** {@code slack}: a place is found a little differently on two tiles; what both give is dropped later ({@link #once}) */
        boolean owns(double x, double y, double slack) {
            return x >= own[0] - slack && x < own[2] + slack && y >= own[1] - slack && y < own[3] + slack;
        }
    }

    static final class Plan {
        /** how much larger than on the page the tiles are read */
        final double scale;
        /** row by row: those of one row have the same top and bottom */
        final List<List<Tile>> rows;

        Plan(double scale, List<List<Tile>> rows) {
            this.scale = scale;
            this.rows = rows;
        }

        int count() {
            int n = 0;
            for (List<Tile> r : rows) n += r.size();
            return n;
        }
    }

    static boolean small(PhotoMarks.Row r) {
        return !r.vertical() && !r.chars.isEmpty() && r.size() > 0 && r.size() < SMALL && PhotoLines.hasContent(r.line.text);
    }

    /**
     * The tiles with small print in them, or null when nothing on the page is small. All of them where nothing at all
     * was read and the photo has more to show than the page.
     *
     * @param finer how many pixels the photo as taken has for one of the page
     */
    static Plan plan(List<PhotoMarks.Row> rows, int width, int height, double finer) {
        List<PhotoMarks.Row> lines = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        int chars = 0, all = 0;
        for (PhotoMarks.Row r : rows) {
            all += r.chars.size();
            if (!small(r)) continue;
            lines.add(r);
            sizes.add(r.size());
            chars += r.chars.size();
        }
        boolean nothing = all == 0 && finer >= 1.3;
        if (chars < 4 && !nothing) return null;
        java.util.Collections.sort(sizes);
        int size = nothing ? 12 : sizes.get(sizes.size() / 2);
        //made larger without more detail it gains little
        double scale = Math.min((double) WANTED / size, nothing ? Math.min(finer, 3) : finer >= 1.2 ? 3 : 2);
        for (; scale >= 1.2; scale *= 0.9) {
            List<List<Tile>> tiles = tiles(nothing ? null : lines, width, height, scale, 3 * size);
            Plan plan = new Plan(scale, tiles);
            if (plan.count() <= MAX_TILES) return plan;
        }
        return null;
    }

    private static List<List<Tile>> tiles(List<PhotoMarks.Row> lines, int width, int height, double scale, int overlap) {
        double[][] across = parts(width, SIDE / scale, overlap), down = parts(height, SIDE / scale, overlap);
        List<List<Tile>> out = new ArrayList<>();
        for (double[] y : down) {
            List<Tile> row = new ArrayList<>();
            for (double[] x : across) {
                Tile t = new Tile(new double[]{x[0], y[0], x[1], y[1]}, new double[]{x[2], y[2], x[3], y[3]});
                boolean wanted = lines == null;
                if (!wanted) for (PhotoMarks.Row r : lines) wanted |= r.line.left < t.own[2] && r.line.right > t.own[0] && r.line.top < t.own[3] && r.line.bottom > t.own[1];
                if (wanted) row.add(t);
            }
            if (!row.isEmpty()) out.add(row);
        }
        return out;
    }

    /** {from, to, own from, own to} of parts of one size, none longer than {@code side}. */
    static double[][] parts(int length, double side, double overlap) {
        overlap = Math.min(overlap, side / 3);
        int n = (int) Math.max(1, Math.ceil((length - overlap) / (side - overlap)));
        double size = (length + (n - 1) * overlap) / n;
        double[][] out = new double[n][];
        for (int i = 0; i < n; i++) {
            double from = i * (size - overlap), to = from + size;
            out[i] = new double[]{from, to, i == 0 ? -1e9 : from + overlap / 2, i == n - 1 ? 1e9 : to - overlap / 2};
        }
        return out;
    }

    /** What the tile owns of a line read on it, at its place on the page; null when that is nothing. */
    static PhotoMarks.Row placed(PhotoMarks.Row r, Tile t, double scale) {
        double left = t.read[0], top = t.read[1], slack = r.size() / scale / 2;
        if (r.vertical()) return null;
        List<PhotoFix.Char> chars = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        int at = 0, from = Integer.MAX_VALUE, to = Integer.MIN_VALUE;
        for (PhotoFix.Char c : r.chars) {
            int found = r.line.text.indexOf(c.text, at);
            boolean space = found > at;
            if (found >= 0) at = found + c.text.length();
            double middle = (r.line.top + r.line.bottom) / 2.0 / scale + top;   //the whole line from one row of tiles
            if (!t.owns((c.left + c.right) / 2.0 / scale + left, middle, slack)) continue;
            PhotoFix.Char p = new PhotoFix.Char(c.text, 0, at(c.left, scale, left), at(c.top, scale, top), at(c.right, scale, left), at(c.bottom, scale, top), c.sure);
            if (space && !chars.isEmpty()) text.append(' ');
            text.append(c.text);
            chars.add(p);
            from = Math.min(from, p.left);
            to = Math.max(to, p.right);
        }
        if (chars.isEmpty()) return null;
        PhotoLines.Line l = r.line;
        float[] corners = r.corners.clone();
        if (chars.size() < r.chars.size()) {
            List<PhotoFix.Char> own = new ArrayList<>();
            for (PhotoFix.Char c : r.chars) if (t.owns((c.left + c.right) / 2.0 / scale + left, (l.top + l.bottom) / 2.0 / scale + top, slack)) own.add(c);
            corners = PhotoParts.corners(corners, own);
        }
        for (int i = 0; i < 8; i++) corners[i] = (float) (corners[i] / scale + (i % 2 == 0 ? left : top));
        return new PhotoMarks.Row(r.block, new PhotoLines.Line(text.toString(), from, at(l.top, scale, top), to, at(l.bottom, scale, top)), chars, corners);
    }

    private static int at(int v, double scale, double from) {
        return (int) Math.round(v / scale + from);
    }

    /** From left to right; of two characters at one place, which two tiles gave, the surer one. */
    static List<PhotoFix.Char> once(List<PhotoFix.Char> chars) {
        List<PhotoFix.Char> all = new ArrayList<>(chars), out = new ArrayList<>();
        all.sort((a, b) -> Integer.compare(a.left + a.right, b.left + b.right));
        for (PhotoFix.Char c : all) {
            PhotoFix.Char last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && c.left + c.right - last.left - last.right < Math.min(c.right - c.left, last.right - last.left)) {
                if (c.sure > last.sure) out.set(out.size() - 1, c);
            } else out.add(c);
        }
        return out;
    }

    /** The halves of lines that an edge between two tiles cut, put together. */
    static List<PhotoMarks.Row> joined(List<PhotoMarks.Row> pieces) {
        List<PhotoMarks.Row> left = new ArrayList<>(pieces), out = new ArrayList<>();
        left.sort((a, b) -> Integer.compare(a.line.left, b.line.left));
        while (!left.isEmpty()) {
            PhotoMarks.Row r = left.remove(0);
            for (int i = 0; i < left.size(); i++) {
                PhotoMarks.Row n = left.get(i);
                int size = Math.max(r.size(), n.size()), gap = n.line.left - r.line.right;
                boolean same = Math.abs(r.beside(n)) <= 0.5 * size && Math.min(r.size(), n.size()) * 3 >= size * 2;
                if (!same || gap > 1.2 * size) continue;
                r = together(r, n, size);
                left.remove(i);
                i = -1;
            }
            out.add(r);
        }
        return out;
    }

    private static PhotoMarks.Row together(PhotoMarks.Row a, PhotoMarks.Row b, int size) {
        List<PhotoFix.Char> chars = new ArrayList<>(a.chars);
        chars.addAll(b.chars);
        chars = once(chars);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < chars.size(); i++) {
            if (i > 0 && chars.get(i).left - chars.get(i - 1).right > 0.35 * size) text.append(' ');
            text.append(chars.get(i).text);
        }
        PhotoLines.Line l = new PhotoLines.Line(text.toString(), a.line.left, Math.min(a.line.top, b.line.top), Math.max(a.line.right, b.line.right), Math.max(a.line.bottom, b.line.bottom));
        float[] c = a.corners, d = b.line.right > a.line.right ? b.corners : c;
        return new PhotoMarks.Row(a.block, l, chars, new float[]{c[0], c[1], d[2], d[3], d[4], d[5], c[6], c[7]});
    }

    /**
     * The small lines as the second reading has them, where it is surer (the rule of {@link PhotoParts#better}: more
     * is asked for numbers); the other lines stay. A line the first reading had missed is added at the end.
     */
    static List<PhotoMarks.Row> merge(List<PhotoMarks.Row> rows, List<PhotoMarks.Row> again) {
        return merge(rows, again, false);
    }

    /** @param all large lines too */
    static List<PhotoMarks.Row> merge(List<PhotoMarks.Row> rows, List<PhotoMarks.Row> again, boolean all) {
        List<PhotoMarks.Row> out = new ArrayList<>();
        int block = 0;
        for (PhotoMarks.Row r : rows) {
            block = Math.max(block, r.block);
            List<PhotoFix.Char> now = new ArrayList<>();
            if (all || small(r)) for (PhotoMarks.Row a : again) if (sameLine(r, a)) {
                for (PhotoFix.Char c : a.chars) {
                    int x = (c.left + c.right) / 2;
                    if (x >= r.line.left - r.size() / 2 && x <= r.line.right + r.size() / 2) now.add(c);
                }
            }
            now = once(now);
            out.add(!now.isEmpty() && PhotoParts.better(r.chars, now) ? PhotoParts.replaced(r, 0, r.chars.size() - 1, now) : r);
        }
        for (PhotoMarks.Row a : joined(again)) {
            if (a.chars.size() < 2 || !PhotoLines.hasContent(a.line.text) || PhotoParts.sure(a.chars) < SURE_NEW) continue;
            boolean known = false;
            for (PhotoMarks.Row r : rows) known |= overlap(r, a);
            if (!known) out.add(a.in(++block));
        }
        return out;
    }

    private static boolean sameLine(PhotoMarks.Row r, PhotoMarks.Row a) {
        return Math.abs(r.beside(a)) <= 0.5 * r.size() && a.line.left < r.line.right && a.line.right > r.line.left;
    }

    private static boolean overlap(PhotoMarks.Row r, PhotoMarks.Row a) {
        return r.line.left < a.line.right && a.line.left < r.line.right && r.line.top < a.line.bottom && a.line.top < r.line.bottom;
    }
}
