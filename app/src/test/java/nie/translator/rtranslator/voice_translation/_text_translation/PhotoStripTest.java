package nie.translator.rtranslator.voice_translation._text_translation;

/** A tilted line on a photo as an upright strip: covered without touching the lines above and below it. */
public class PhotoStripTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static final int PAPER = 0xFFF0F0F0, INK = 0xFF1E1E1E;

    /** a page with three lines of writing (blocks of strokes) tilted by {@code slope}, 24 px apart, 14 px high */
    private static int[] page(int w, int h, float slope) {
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, PAPER);
        for (int line = 0; line < 3; line++) for (int x = 20; x < 180; x++) {
            if ((x / 3) % 2 == 1) continue;
            int top = Math.round(20 + 24 * line + slope * x);
            for (int y = top; y < top + 14; y++) if (y >= 0 && y < h) px[y * w + x] = INK;
        }
        return px;
    }

    private static float[] corners(int line, float slope) {
        float t = 20 + 24 * line;
        return new float[]{20, t + slope * 20, 180, t + slope * 180, 180, t + 14 + slope * 180, 20, t + 14 + slope * 20};
    }

    /** strokes of {@code line} left on the page */
    private static int inkOf(int[] px, int w, int line, float slope) {
        int n = 0;
        for (int x = 20; x < 180; x++) {
            int top = Math.round(20 + 24 * line + slope * x);
            for (int y = top + 2; y < top + 12; y++) if (px[y * w + x] == INK) n++;
        }
        return n;
    }

    public static void main(String[] args) {
        int w = 220, h = 120;
        for (float slope : new float[]{0f, 0.0175f, 0.035f, 0.07f}) {   //0, 1, 2 and 4 degrees
            int[] px = page(w, h, slope);
            int before1 = inkOf(px, w, 1, slope), before0 = inkOf(px, w, 0, slope), before2 = inkOf(px, w, 2, slope);
            PhotoStrip s = PhotoStrip.of(corners(1, slope), 0.15f * 14, 0);
            int[] b = s.bounds(w, h);
            int bw = b[2] - b[0], bh = b[3] - b[1];
            int[] part = new int[bw * bh];
            for (int y = 0; y < bh; y++) System.arraycopy(px, (y + b[1]) * w + b[0], part, y * bw, bw);
            int[] strip = s.sample(part, b);
            s.putBack(part, b, PhotoPaint.cover(strip, s.w, s.h), PhotoPaint.rules(strip, s.w, s.h));
            for (int y = 0; y < bh; y++) System.arraycopy(part, y * bw, px, (y + b[1]) * w + b[0], bw);
            String deg = String.format("%.0f", Math.toDegrees(Math.atan(slope)));
            eq(inkOf(px, w, 1, slope), 0, deg + " degrees: the line is covered (" + before1 + " stroke pixels before)");
            eq(inkOf(px, w, 0, slope) + " " + inkOf(px, w, 2, slope), before0 + " " + before2, deg + " degrees: the lines above and below keep all their strokes");
        }
        PhotoStrip s = PhotoStrip.of(new float[]{0, 0, 100, 0, 100, 20, 0, 20}, 0, 0);
        eq(s.w + "x" + s.h + " " + s.degrees(), "100x20 0.0", "an upright line: the strip is its box");
        s = PhotoStrip.of(new float[]{0, 0, 100, 100, 90, 110, -10, 10}, 0, 0);
        eq(Math.round(s.degrees()) + " " + s.w + " " + s.h, "45 141 14", "a line at 45 degrees");
        eq(s.at(50, 55) >= 0, true, "a point on the line is in the strip");
        eq(s.at(50, 30), -1, "a point beside it is not");
        System.out.println(failed == 0 ? "PhotoStripTest: all ok" : "PhotoStripTest: " + failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
