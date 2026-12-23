package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.445: which pieces of a line are worth reading again, and whether the second reading is taken (no Android class:
 * tested on the desk). One line can hold print and handwriting (a form filled in), and characters turned each its own
 * way: only the doubtful piece is read again, what was read surely stays as it is.
 */
final class PhotoParts {
    /** below this a character is doubtful (first values, to be judged from device logs) */
    static final float DOUBTFUL = 0.75f;
    /** the second reading must be surer by this much; more for numbers, where a wrong one does harm */
    static final float SURER = 0.05f, SURER_NUMBER = 0.15f;

    private PhotoParts() {}

    /** {from, to} (inclusive) of the characters to read again; the whole line when it lies its own way or is mostly doubtful. */
    static List<int[]> of(List<PhotoFix.Char> chars, boolean ownWay) {
        List<int[]> parts = new ArrayList<>();
        int doubtful = 0;
        for (int i = 0; i < chars.size(); i++) {
            if (chars.get(i).sure >= DOUBTFUL) continue;
            doubtful++;
            int[] last = parts.isEmpty() ? null : parts.get(parts.size() - 1);
            if (last != null && i - last[1] <= 3) last[1] = i; else parts.add(new int[]{i, i});
        }
        if (doubtful == 0) return parts;   //level or not, it was read surely
        if (ownWay || doubtful > chars.size() * 0.6) {
            parts.clear();
            parts.add(new int[]{0, chars.size() - 1});
        }
        return parts;
    }

    /** The same for a line; no piece reaches over a wide gap: it would be closed. */
    static List<int[]> of(PhotoMarks.Row row, boolean ownWay) {
        boolean[] wide = PhotoMarks.wideGaps(row);
        List<int[]> out = new ArrayList<>();
        for (int[] p : of(row.chars, ownWay)) {
            int from = p[0];
            for (int k = p[0] + 1; k <= p[1]; k++) if (wide[k]) { out.add(new int[]{from, k - 1}); from = k; }
            out.add(new int[]{from, p[1]});
        }
        return out;
    }

    static float sure(List<PhotoFix.Char> chars) {
        float sum = 0;
        for (PhotoFix.Char c : chars) sum += c.sure;
        return chars.isEmpty() ? 0 : sum / chars.size();
    }

    static boolean better(List<PhotoFix.Char> old, List<PhotoFix.Char> now) {
        if (now.isEmpty() || now.size() < old.size() * 0.6 || now.size() > old.size() * 1.6 + 1) return false;
        boolean number = false, japanese = false, still = false;
        for (PhotoFix.Char c : old) {
            number |= Character.isDigit(c.text.codePointAt(0));
            japanese |= PhotoLines.hasJapanese(c.text);
        }
        for (PhotoFix.Char c : now) {
            number |= Character.isDigit(c.text.codePointAt(0));
            still |= PhotoLines.hasJapanese(c.text);
        }
        if (japanese && !still && old.size() > 2) return false;   //a turned character reads as a Latin letter
        return sure(now) >= sure(old) + (number ? SURER_NUMBER : SURER);
    }

    /** The row with this piece read anew. */
    static PhotoMarks.Row replaced(PhotoMarks.Row row, int from, int to, List<PhotoFix.Char> now) {
        StringBuilder text = new StringBuilder();
        List<PhotoFix.Char> chars = new ArrayList<>();
        int at = 0;
        for (int k = 0; k < row.chars.size(); k++) {
            PhotoFix.Char c = row.chars.get(k);
            int found = row.line.text.indexOf(c.text, at);
            if (found > at) text.append(row.line.text, at, found);   //the spaces between words
            if (k < from || k > to) {
                text.append(c.text);
                chars.add(c);
            } else {   //the new characters shared out over the old places, so that a space stays where it was
                int n = now.size(), old = to - from + 1;
                for (int j = Math.round((float) (k - from) * n / old); j < Math.round((float) (k - from + 1) * n / old); j++) {
                    text.append(now.get(j).text);
                    chars.add(now.get(j));
                }
            }
            if (found >= 0) at = found + c.text.length();
        }
        PhotoLines.Line l = row.line;
        return new PhotoMarks.Row(row.block, new PhotoLines.Line(text.toString(), l.left, l.top, l.right, l.bottom), chars, row.corners);
    }

    /** The corners of this piece of the line; the characters say how far along it they stand. */
    static float[] corners(float[] c, List<PhotoFix.Char> part) {
        double ux = (c[2] - c[0] + c[4] - c[6]) / 2, uy = (c[3] - c[1] + c[5] - c[7]) / 2, length = ux * ux + uy * uy;
        if (length < 1) return c;
        double from = 1, to = 0;
        for (PhotoFix.Char p : part) {
            double x = (p.left + p.right) / 2.0, y = (p.top + p.bottom) / 2.0;
            double t = ((x - (c[0] + c[6]) / 2) * ux + (y - (c[1] + c[7]) / 2) * uy) / length;
            double half = Math.abs((p.right - p.left) * ux) > Math.abs((p.bottom - p.top) * uy) ? (p.right - p.left) / 2.0 : (p.bottom - p.top) / 2.0;
            half /= Math.sqrt(length);
            from = Math.min(from, t - half);
            to = Math.max(to, t + half);
        }
        from = Math.max(0, from);
        to = Math.min(1, to);
        if (to <= from) return c;
        return new float[]{mix(c[0], c[2], from), mix(c[1], c[3], from), mix(c[0], c[2], to), mix(c[1], c[3], to),
                mix(c[6], c[4], to), mix(c[7], c[5], to), mix(c[6], c[4], from), mix(c[7], c[5], from)};
    }

    private static float mix(float a, float b, double t) {
        return (float) (a + (b - a) * t);
    }

    /** The corners turned about their middle (degrees clockwise): the piece is cut out along this direction. */
    static float[] turned(float[] c, double degrees) {
        double x = (c[0] + c[2] + c[4] + c[6]) / 4, y = (c[1] + c[3] + c[5] + c[7]) / 4, cos = Math.cos(Math.toRadians(degrees)), sin = Math.sin(Math.toRadians(degrees));
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            out[2 * i] = (float) (x + (c[2 * i] - x) * cos - (c[2 * i + 1] - y) * sin);
            out[2 * i + 1] = (float) (y + (c[2 * i] - x) * sin + (c[2 * i + 1] - y) * cos);
        }
        return out;
    }

    /** The same corners, the reading direction turned by quarters: 1 = the text runs down, 2 = upside down, 3 = up. */
    static float[] quarter(float[] c, int quarters) {
        float[] out = new float[8];
        for (int i = 0; i < 8; i++) out[i] = c[(i + 2 * quarters) % 8];
        return out;
    }
}
