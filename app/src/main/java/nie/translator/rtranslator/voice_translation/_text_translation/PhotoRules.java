package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The ruled lines of a photo or a screen capture (no Android class: tested on the desk): thin rows and columns with a dark
 * stroke along more than half of the picture. The same as the Windows version's {@code page::rules} (MPtranslation
 * app-rs/src/page.rs): a table's cells are where its lines say, not where the recogniser's blocks happen to end.
 */
final class PhotoRules {
    /** the paper beside a thin line */
    private static final int BESIDE = 4;

    final List<Float> across, down;

    PhotoRules(List<Float> across, List<Float> down) {
        this.across = across;
        this.down = down;
    }

    /** The same lines in a picture {@code k} times as large (found in a smaller copy of the photo). */
    PhotoRules scaled(float k) {
        List<Float> a = new ArrayList<>(), d = new ArrayList<>();
        for (float v : across) a.add(v * k);
        for (float v : down) d.add(v * k);
        return new PhotoRules(a, d);
    }

    /** A grid: lines enough across and down to make cells. */
    boolean grid() {
        return across.size() >= 2 && down.size() >= 2 && across.size() + down.size() >= 5;
    }

    /** Between which two lines {@code v} lies, or -1. */
    static int between(List<Float> lines, float v) {
        int i = 0;
        for (float l : lines) if (l <= v) i++;
        return i > 0 && i < lines.size() ? i - 1 : -1;
    }

    /** The longest stroke along one row or column; a speck of light does not end it. */
    private static final class Stroke {
        int from, last, longest, color, line;

        void at(int i) {
            if (i > last + 3) from = i;
            last = i;
            longest = Math.max(longest, i + 1 - from);
        }
    }

    /** @param g the grey of each pixel (0 dark .. 255 light), row by row */
    static PhotoRules of(int[] g, int w, int h) {
        List<Float> none = new ArrayList<>();
        if (w <= 2 * BESIDE || h <= 2 * BESIDE) return new PhotoRules(none, new ArrayList<>());
        int thick = Math.max(6, Math.max(h, w) / 200);   //wider than this is a band, not a line
        Stroke[] row = strokes(h), col = strokes(w);
        Stroke[][] edge = {strokes(h), strokes(h)};   //where a coloured band begins or ends
        for (int y = 0; y < h; y++) {
            int n0 = Math.max(0, y - BESIDE), n1 = Math.min(h - 1, y + BESIDE);
            int f0 = Math.max(0, y - thick - 1), f1 = Math.min(h - 1, y + thick + 1);
            int c0 = Math.max(0, y - 2), c1 = Math.min(h - 1, y + 2);
            for (int x = 0; x < w; x++) {
                step(row[y], x, g[y * w + x], g[n0 * w + x], g[n1 * w + x], g[f0 * w + x], g[f1 * w + x], thick);
                int a = g[c0 * w + x], b = g[c1 * w + x];
                if (a - b > 25) edge[0][y].at(x);
                else if (b - a > 25) edge[1][y].at(x);
            }
        }
        for (int x = 0; x < w; x++) {
            int n0 = Math.max(0, x - BESIDE), n1 = Math.min(w - 1, x + BESIDE);
            int f0 = Math.max(0, x - thick - 1), f1 = Math.min(w - 1, x + thick + 1);
            for (int y = 0; y < h; y++)
                step(col[x], y, g[y * w + x], g[y * w + n0], g[y * w + n1], g[y * w + f0], g[y * w + f1], thick);
        }
        List<Float> across = lines(row, w, thick);
        if (across.size() >= 2)   //only in a table that has lines: the edges of a sheet on a desk are none
            for (Stroke[] e : edge)
                for (float l : lines(e, w, thick)) {
                    boolean far = true;
                    for (float a : across) if (Math.abs(a - l) <= 1.5 * thick) far = false;
                    if (far) across.add(l);
                }
        Collections.sort(across);
        return new PhotoRules(across, lines(col, h, thick));
    }

    private static Stroke[] strokes(int n) {
        Stroke[] s = new Stroke[n];
        for (int i = 0; i < n; i++) s[i] = new Stroke();
        return s;
    }

    private static void step(Stroke s, int i, int p, int near0, int near1, int far0, int far1, int thick) {
        boolean lighterNear = p < 0.94 * Math.min(near0, near1), lighterFar = p < 0.7 * Math.min(far0, far1);
        if (lighterNear || p < 128 && lighterFar) {
            s.color = p;
            s.line = i;
            s.at(i);
        } else if (s.last > 0 && i <= s.line + thick + 2 && Math.abs(p - s.color) <= 12) {
            s.at(i);   //where another line crosses there is no paper beside it
        }
    }

    /** The middles of runs of rows (columns) with a stroke over half of {@code whole}, thinner than a band, not at the edge. */
    private static List<Float> lines(Stroke[] s, int whole, int thick) {
        List<Float> out = new ArrayList<>();
        for (int i = 0; i < s.length; ) {
            if (2 * s[i].longest <= whole) { i++; continue; }
            int end = i;
            while (end + 1 < s.length && 2 * s[end + 1].longest > whole) end++;
            if (end - i < thick && i > 0 && end + 1 < s.length) out.add((i + end) / 2f);
            i = end + 1;
        }
        return out;
    }
}
