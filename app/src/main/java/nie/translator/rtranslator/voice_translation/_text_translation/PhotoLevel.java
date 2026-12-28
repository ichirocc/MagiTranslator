package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * magi.445: how the lines of a photo lie (no Android class: tested on the desk). Print is slanted as a whole, or its
 * lines run together because the paper was seen from the side: one correction of the page makes them level and
 * parallel. In handwriting a line goes its own way, also
 * between the print of a form: it is laid level alone.
 */
final class PhotoLevel {
    /** less slant than this is no trouble for the recogniser (a first value) */
    static final double SLANT = 2.0;
    /** lines this far (degrees) from the common direction go their own way */
    static final double OWN_WAY = 1.5;
    /**
     * On a page this much askew the lines may differ by this share of its slant and still be levelled together: a screen
     * photographed from the side has no two parallel lines, and 12 degrees with 3 left over reads better than 12.
     */
    static final double ASKEW = 5, SHARE = 0.3;
    private static final int FEW = 3;

    private PhotoLevel() {}

    /** The base direction of one line: its middle, its slant in degrees and its length. */
    static final class Slant {
        final double x, y, degrees, length;

        Slant(double x, double y, double degrees, double length) {
            this.x = x;
            this.y = y;
            this.degrees = degrees;
            this.length = length;
        }

        /** from the four corners {x0, y0, .. x3, y3}, clockwise from the start of the line */
        static Slant of(float[] c) {
            double dx = (c[2] - c[0] + c[4] - c[6]) / 2, dy = (c[3] - c[1] + c[5] - c[7]) / 2;
            return new Slant((c[0] + c[2] + c[4] + c[6]) / 4, (c[1] + c[3] + c[5] + c[7]) / 4, Math.toDegrees(Math.atan2(dy, dx)), Math.hypot(dx, dy));
        }
    }

    /** Four corners in the photo (clockwise from the top left) that become the upright page of {@code width} x {@code height}. */
    static final class Page {
        final float[] from;
        final int width, height;
        /** the slant that is taken away, at the end of the page where it is larger */
        final double degrees;

        Page(float[] from, int width, int height, double degrees) {
            this.degrees = degrees;
            this.from = from;
            this.width = width;
            this.height = height;
        }
    }

    /** The correction of the whole page (horizontal writing), or null: it is level, or its lines have no common way. */
    static Page page(List<Slant> lines, int width, int height) {
        double[] fit = fit(lines, width);
        if (fit == null) return null;
        double top = fit[0], bottom = fit[0] + fit[1] * height;
        if (Math.max(Math.abs(top), Math.abs(bottom)) < SLANT || Math.max(Math.abs(top), Math.abs(bottom)) > 40) return null;
        if (!common(lines, fit)) return null;
        double middle = Math.toRadians((top + bottom) / 2), half = width / 2.0;
        //turned by the middle slant; what is left is taken from the length of the two sides
        double more = Math.tan(Math.toRadians((bottom - top) / 2)) * half;
        double w = width * Math.cos(middle) + height * Math.abs(Math.sin(middle)), h = height * Math.cos(middle) + width * Math.abs(Math.sin(middle));
        double k = w / width;
        double m = more * k;
        if (Math.abs(m) > h / 4) return null;
        double s = h / 2 / (h / 2 - Math.abs(m));   //taller, so that no corner of the photo is cut off on the narrow side
        double[][] corner = {{-w / 2, (-h / 2 + m) * s}, {w / 2, (-h / 2 - m) * s}, {w / 2, (h / 2 + m) * s}, {-w / 2, (h / 2 - m) * s}};
        float[] from = new float[8];
        for (int i = 0; i < 4; i++) {
            from[2 * i] = (float) (width / 2.0 + corner[i][0] * Math.cos(middle) - corner[i][1] * Math.sin(middle));
            from[2 * i + 1] = (float) (height / 2.0 + corner[i][0] * Math.sin(middle) + corner[i][1] * Math.cos(middle));
        }
        return new Page(from, (int) Math.round(w), (int) Math.round(h * s), Math.max(Math.abs(top), Math.abs(bottom)));
    }

    /**
     * Whether the level page is taken: it reads as well as before. One far askew also when it reads a little worse: its
     * lines are not put in order (PhotoOrder), and sentences come apart.
     */
    static boolean better(double before, double level, double degrees) {
        return level >= before * (degrees > ASKEW ? 0.9 : 0.98);
    }

    /** This line does not lie level on the page as it is now. */
    static boolean ownWay(Slant line) {
        return Math.abs(line.degrees) > OWN_WAY;
    }

    private static boolean common(List<Slant> lines, double[] fit) {
        List<Double> off = new ArrayList<>();
        for (Slant s : lines) off.add(Math.abs(s.degrees - fit[0] - fit[1] * s.y));
        Collections.sort(off);
        List<Double> way = new ArrayList<>();
        for (Slant s : lines) way.add(Math.abs(fit[0] + fit[1] * s.y));
        double slant = median(way);
        return off.get(off.size() * 3 / 5) <= (slant > ASKEW ? Math.max(OWN_WAY, slant * SHARE) : OWN_WAY);   //most of them: the rest may be handwriting between the print
    }

    /** {slant at the top, change per pixel downwards}; the long lines, and no line alone, decide (medians). */
    private static double[] fit(List<Slant> all, int width) {
        List<Slant> lines = new ArrayList<>();
        for (Slant s : all) if (s.length > width * 0.1) lines.add(s);
        if (lines.size() < FEW) return null;
        List<Double> change = new ArrayList<>();
        double low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
        for (Slant s : lines) { low = Math.min(low, s.y); high = Math.max(high, s.y); }
        for (int i = 0; i < lines.size(); i++) for (int j = i + 1; j < lines.size(); j++) {
            double d = lines.get(j).y - lines.get(i).y;
            if (Math.abs(d) > (high - low) * 0.25 && Math.abs(d) > 1) change.add((lines.get(j).degrees - lines.get(i).degrees) / d);
        }
        double b = lines.size() > FEW && !change.isEmpty() ? median(change) : 0;
        if (Math.abs(b) * (high - low) < 1.5) b = 0;   //parallel enough: the measured slants are not exact
        List<Double> start = new ArrayList<>();
        for (Slant s : lines) start.add(s.degrees - b * s.y);
        return new double[]{median(start), b};
    }

    private static double median(List<Double> values) {
        List<Double> v = new ArrayList<>(values);
        Collections.sort(v);
        return v.get(v.size() / 2);
    }

    /** The line's corners moved outwards by {@code pad} of its height: strokes stick out of the box. */
    static float[] padded(float[] c, double pad) {
        double ux = (c[2] - c[0] + c[4] - c[6]) / 2, uy = (c[3] - c[1] + c[5] - c[7]) / 2, vx = (c[6] - c[0] + c[4] - c[2]) / 2, vy = (c[7] - c[1] + c[5] - c[3]) / 2;
        double u = Math.max(1, Math.hypot(ux, uy)), v = Math.max(1, Math.hypot(vx, vy)), p = v * pad;
        float[] out = new float[8];
        int[][] way = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int i = 0; i < 4; i++) {
            out[2 * i] = (float) (c[2 * i] + (way[i][0] * ux / u + way[i][1] * vx / v) * p);
            out[2 * i + 1] = (float) (c[2 * i + 1] + (way[i][0] * uy / u + way[i][1] * vy / v) * p);
        }
        return out;
    }

    /** The width of the strip these corners make at this height. */
    static int stripWidth(float[] c, int height) {
        double u = Math.hypot((c[2] - c[0] + c[4] - c[6]) / 2, (c[3] - c[1] + c[5] - c[7]) / 2), v = Math.hypot((c[6] - c[0] + c[4] - c[2]) / 2, (c[7] - c[1] + c[5] - c[3]) / 2);
        return (int) Math.max(1, Math.round(u * height / Math.max(1, v)));
    }

    /** For vertical writing the corners start where the line starts: its right side is the top of the strip. */
    static float[] alongLine(float[] c, boolean vertical) {
        return vertical ? new float[]{c[2], c[3], c[4], c[5], c[6], c[7], c[0], c[1]} : c;
    }
}
