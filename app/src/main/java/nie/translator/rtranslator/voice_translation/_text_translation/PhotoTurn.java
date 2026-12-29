package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * magi.443: whether a photo should be read again turned round (no Android class: tested on the desk). A sheet lying
 * upside down on the table is photographed upside down, and the phone cannot know it.
 */
final class PhotoTurn {
    /** below this average confidence the text may be the wrong way up; reading once more only costs time */
    static final float UNSURE = 0.65f;
    static final int FEW = 4;
    /** a character below this is a doubtful one; with this share of them the reading is a poor one, whatever the average */
    static final float DOUBTFUL = 0.5f;
    static final float DOUBTFUL_SHARE = 0.3f;

    private PhotoTurn() {}

    /** How much Japanese was read, each character counted by ML Kit's confidence. */
    static double score(List<PhotoFix.Char> chars) {
        double sum = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) sum += Math.max(0.01, c.sure);
        return sum;
    }

    /** Enough Japanese, and ML Kit is sure of it. */
    static boolean readsWell(List<PhotoFix.Char> chars) {
        int japanese = 0, doubtful = 0;
        for (PhotoFix.Char c : chars) if (PhotoLines.hasJapanese(c.text)) {
            japanese++;
            if (c.sure < DOUBTFUL) doubtful++;
        }
        return japanese >= FEW && score(chars) / japanese >= UNSURE && doubtful < japanese * DOUBTFUL_SHARE;
    }

    /** The middle slant of the lines, 0 (upright) to 180. */
    private static float slant(List<Float> lineAngles) {
        if (lineAngles.isEmpty()) return 0;
        List<Float> size = new ArrayList<>();
        for (float a : lineAngles) size.add(Math.abs(a));
        Collections.sort(size);
        return size.get(size.size() / 2);
    }

    /** lines running this far (degrees) from level are not left so: PhotoLevel is for less */
    static final double ASLANT = 20;
    /** this near to 90 degrees the lines may be vertical writing that stands as it should */
    private static final double UPRIGHT = 12;
    private static final double TOGETHER = 15;

    /**
     * The way most lines run, in degrees clockwise from level (-180 to 180), or 0 when they have no common one. Lines
     * on their side or upside down are read too, so a good score does not say that the page is upright.
     *
     * @param lines the way and the length of each line
     */
    static double way(List<double[]> lines) {
        double way = common(lines);
        return Double.isNaN(way) ? 0 : way;
    }

    /** The same, or NaN when they have no common one. */
    static double common(List<double[]> lines) {
        double all = 0, best = Double.MAX_VALUE, way = 0;
        for (double[] l : lines) all += l[1];
        if (lines.size() < 3 || all <= 0) return Double.NaN;
        for (double[] a : lines) {   //the line nearest to all others: there is no median on a circle
            double sum = 0;
            for (double[] b : lines) sum += apart(a[0], b[0]) * b[1];
            if (sum < best) { best = sum; way = a[0]; }
        }
        double with = 0;
        for (double[] l : lines) if (apart(way, l[0]) <= TOGETHER) with += l[1];
        return with >= all * 0.6 ? way : Double.NaN;
    }

    private static double apart(double a, double b) {
        double d = Math.abs(a - b) % 360;
        return d > 180 ? 360 - d : d;
    }

    /** The turn (degrees clockwise) that lays level lines running this way in a photo turned by {@code turn}, or -1: they are near enough. */
    static int straight(double way, int turn) {
        return Math.abs(way) < ASLANT ? -1 : Math.floorMod(turn - (int) Math.round(way), 360);
    }

    /** Whether the photo laid level by that turn is taken; it is easier to put in order, so it may read a little worse. */
    static boolean straighter(double before, double after, double way) {
        return after > 0 && after >= before * (Math.abs(Math.abs(way) - 90) <= UPRIGHT ? 1.02 : 0.9);
    }

    /** The photo needs no other turn than this one. */
    static boolean settled(List<Float> lineAngles, List<PhotoFix.Char> chars) {
        return readsWell(chars) && slant(lineAngles) <= 45;
    }

    /**
     * The turns (degrees clockwise) to try after a first reading, the likely ones first, until one is settled(); none
     * for a photo that reads well as it is. Magi.444: the whole circle in steps of 30 degrees.
     *
     * @param known the way the lines run is known, and the photo already laid by it: only the quarter turns are left
     */
    static List<Integer> others(List<Float> lineAngles, List<PhotoFix.Char> chars, boolean known) {
        List<Integer> turns = new ArrayList<>();
        if (settled(lineAngles, chars)) return turns;
        float slant = slant(lineAngles);
        int[] order = slant > 45 && slant <= 135 ? new int[]{90, 270, 180} : new int[]{180, 90, 270};
        for (int t : order) turns.add(t);
        if (!known) for (int t : new int[]{30, 330, 60, 300, 120, 240, 150, 210}) turns.add(t);
        return turns;
    }
}
