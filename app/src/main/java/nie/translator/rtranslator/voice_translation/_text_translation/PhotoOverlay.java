package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * Where each translated line of a photo goes back on the photo (no Android class: tested on the desk). A line of the
 * text is one sentence run, list item or heading (PhotoLines.join); its printed lines together make one place, an
 * upright strip along their slant, and the translation is fitted into it (PhotoDraw).
 */
final class PhotoOverlay {
    private PhotoOverlay() {}

    static final String KEY = "photoOverlay";
    /**
     * words lower than this (pixels of the photo as read) are left as they are: a translation in it could not be read.
     * A first value, to be set from what the owner sees on a device.
     */
    static final float SMALLEST_WORDS = 12;

    /** One line of the text and the printed lines it was read from. */
    static final class Piece {
        final String text;
        final List<PhotoMarks.Row> rows;
        /** an upright strip around all its printed lines, as {@code PhotoMarks.Row.corners} */
        final float[] corners;
        final float wordHeight;
        final boolean vertical;

        Piece(String text, List<PhotoMarks.Row> rows) {
            this.text = text;
            this.rows = rows;
            this.corners = around(rows);
            float tall = 0;
            boolean down = false;
            for (PhotoMarks.Row r : rows) {
                tall += across(r.corners);
                down |= r.line.vertical();
            }
            this.wordHeight = rows.isEmpty() ? 0 : tall / rows.size();
            this.vertical = down;
        }

        /** left, top, right, bottom of its strip */
        float[] box() {
            float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (int i = 0; i < 8; i += 2) {
                l = Math.min(l, corners[i]);
                r = Math.max(r, corners[i]);
                t = Math.min(t, corners[i + 1]);
                b = Math.max(b, corners[i + 1]);
            }
            return new float[]{l, t, r, b};
        }
    }

    /** A translation and the piece it goes on. */
    static final class Placed {
        final Piece piece;
        final String translation;

        Placed(Piece piece, String translation) {
            this.piece = piece;
            this.translation = translation;
        }
    }

    /** The lines of the text read from these rows, each with its printed lines; as many as the lines of PhotoLines.join. */
    static List<Piece> pieces(List<PhotoMarks.Row> rows) {
        List<List<PhotoLines.Line>> blocks = PhotoMarks.blocks(rows);
        List<Piece> out = new ArrayList<>();
        for (List<PhotoLines.Line> piece : PhotoLines.pieces(blocks)) {
            List<PhotoMarks.Row> of = new ArrayList<>();
            for (PhotoLines.Line l : piece)
                for (PhotoMarks.Row r : rows)
                    if (r.line == l) {
                        of.add(r);
                        break;
                    }
            out.add(new Piece(PhotoLines.text(piece), of));
        }
        return out;
    }

    /**
     * The translations that go on the photo. The parts are the lines of the text as translated (TextParts.lines); a line
     * the user corrected keeps its place. Nothing when the lines are no longer those read (a line added or taken out).
     * Left as they are: a line that starts with a misread time (two parts: the photo shows the right time), a sentence whose strip holds other words, lines without Japanese, lines that were not translated, vertical writing and words too small.
     */
    static List<Placed> place(List<Piece> pieces, List<TextParts.Part> parts, String[] results) {
        return place(pieces, parts, results, null);
    }

    /** @param stay when given: gets the printed lines with Japanese that keep their words though they should have a translation; they are framed, so that nobody takes the photo for wholly translated */
    static List<Placed> place(List<Piece> pieces, List<TextParts.Part> parts, String[] results, List<PhotoMarks.Row> stay) {
        List<Placed> out = new ArrayList<>();
        List<Piece> shown = new ArrayList<>();
        for (Piece p : pieces) if (!p.text.trim().isEmpty()) shown.add(p);
        int lines = 0;
        for (TextParts.Part part : parts) if (!sameLine(part)) lines++;
        if (shown.size() != lines || results == null || results.length != parts.size()) return out;
        int line = -1;
        for (int i = 0; i < parts.size(); i++) {
            if (sameLine(parts.get(i))) continue;
            Piece p = shown.get(++line);
            if (i + 1 < parts.size() && sameLine(parts.get(i + 1))) {
                stays(p, stay);
                continue;
            }
            String r = results[i];
            if (parts.get(i).copy) continue;
            if (r == null || r.trim().isEmpty() || r.trim().equals(parts.get(i).text.trim())
                    || p.vertical || p.rows.isEmpty() || p.wordHeight < SMALLEST_WORDS || covers(p, pieces)) {
                stays(p, stay);
                continue;
            }
            out.add(new Placed(p, r.trim()));
        }
        return out;
    }

    private static void stays(Piece p, List<PhotoMarks.Row> stay) {
        if (stay != null && PhotoLines.hasJapanese(p.text)) for (PhotoMarks.Row r : p.rows) if (PhotoLines.hasJapanese(r.line.text)) stay.add(r);
    }

    /** the height of a printed line */
    static float height(PhotoMarks.Row r) {
        return across(r.corners);
    }

    /** the part goes on with the line of the part before it */
    private static boolean sameLine(TextParts.Part part) {
        return part.lead.equals(" ");
    }

    /**
     * The strip of a sentence wrapped over printed lines holds words of another piece: a time before its first line
     * ("20:30" above the second) would be painted over and gone.
     */
    private static boolean covers(Piece p, List<Piece> pieces) {
        if (p.rows.size() < 2) return false;
        float[] c = p.corners;
        double wide = Math.hypot(c[2] - c[0], c[3] - c[1]), tall = Math.hypot(c[6] - c[0], c[7] - c[1]);
        if (wide < 1 || tall < 1) return false;
        double ux = (c[2] - c[0]) / wide, uy = (c[3] - c[1]) / wide;
        for (Piece o : pieces) {
            if (o == p) continue;
            for (PhotoMarks.Row r : o.rows) {
                double minA = Double.MAX_VALUE, maxA = -Double.MAX_VALUE, minC = Double.MAX_VALUE, maxC = -Double.MAX_VALUE;
                for (int i = 0; i < 8; i += 2) {
                    double dx = r.corners[i] - c[0], dy = r.corners[i + 1] - c[1], a = dx * ux + dy * uy, n = -dx * uy + dy * ux;
                    minA = Math.min(minA, a);
                    maxA = Math.max(maxA, a);
                    minC = Math.min(minC, n);
                    maxC = Math.max(maxC, n);
                }
                //boxes of close lines touch a little: a quarter of the height is no word inside
                double high = Math.min(maxC, tall) - Math.max(minC, 0), along = Math.min(maxA, wide) - Math.max(minA, 0);
                if (high > 0.25 * (maxC - minC) && along > 0.25 * (maxC - minC)) return true;
            }
        }
        return false;
    }

    /** The upright strip around the corners of these rows, along the slant of the first. */
    static float[] around(List<PhotoMarks.Row> rows) {
        if (rows.isEmpty()) return new float[8];
        float[] f = rows.get(0).corners;
        double ux = f[2] - f[0], uy = f[3] - f[1], len = Math.hypot(ux, uy);
        if (len < 1e-6) {
            ux = 1;
            uy = 0;
        } else {
            ux /= len;
            uy /= len;
        }
        double nx = -uy, ny = ux;   //across the line, downwards
        double minA = Double.MAX_VALUE, maxA = -Double.MAX_VALUE, minC = Double.MAX_VALUE, maxC = -Double.MAX_VALUE;
        for (PhotoMarks.Row r : rows)
            for (int i = 0; i < 8; i += 2) {
                double dx = r.corners[i] - f[0], dy = r.corners[i + 1] - f[1];
                double a = dx * ux + dy * uy, c = dx * nx + dy * ny;
                minA = Math.min(minA, a);
                maxA = Math.max(maxA, a);
                minC = Math.min(minC, c);
                maxC = Math.max(maxC, c);
            }
        double[][] at = {{minA, minC}, {maxA, minC}, {maxA, maxC}, {minA, maxC}};
        float[] out = new float[8];
        for (int k = 0; k < 4; k++) {
            out[2 * k] = (float) (f[0] + at[k][0] * ux + at[k][1] * nx);
            out[2 * k + 1] = (float) (f[1] + at[k][0] * uy + at[k][1] * ny);
        }
        return out;
    }

    /** the height of a line: from its start top to its start bottom corner */
    private static float across(float[] c) {
        return (float) Math.hypot(c[6] - c[0], c[7] - c[1]);
    }
}
