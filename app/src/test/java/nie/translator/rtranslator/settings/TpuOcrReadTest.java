package nie.translator.rtranslator.settings;

import java.util.List;

/**
 * Plain Java, no Android. The steps around the picture models (TpuOcrRead) on made-up inputs: where the lines are found
 * in a detection map, the order they are read in, how a long line is joined from overlapping windows, and the agreement
 * figure. The models themselves are not run here (the whole reading was checked against the PC reader on six pages).
 */
public class TpuOcrReadTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { fail++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) throws Exception {
        int w = 200, h = 120;
        float[] p = new float[w * h];
        for (int y = 70; y < 80; y++) for (int x = 20; x < 180; x++) p[y * w + x] = 0.9f;     // lower line
        for (int y = 20; y < 30; y++) for (int x = 110; x < 190; x++) p[y * w + x] = 0.9f;    // upper line, right part
        for (int y = 21; y < 29; y++) for (int x = 10; x < 90; x++) p[y * w + x] = 0.9f;      // upper line, left part
        for (int y = 100; y < 110; y++) for (int x = 20; x < 60; x++) p[y * w + x] = 0.4f;    // faint: mean under 0.6
        p[5 * w + 5] = 0.9f;                                                                  // a speck
        List<double[]> b = TpuOcrRead.boxes(p, w, h);
        check(b.size() == 3, "three lines found, the faint spot and the speck dropped: " + b.size());
        check(b.size() == 3 && b.get(0)[0] < b.get(1)[0] && b.get(1)[1] < b.get(2)[1], "one row left to right, then the row below");
        check(b.size() == 3 && Math.abs(b.get(2)[0] - 100) < 0.01 && Math.abs(b.get(2)[1] - 75) < 0.01 && Math.abs(b.get(2)[4]) < 0.01,
                "centre and angle of a level line");
        check(b.size() == 3 && b.get(2)[2] > 160 && b.get(2)[3] > 10 && b.get(2)[3] < 30, "the box is widened around the spot");

        // a tilted bar: the box follows its angle
        float[] q = new float[w * h];
        for (int x = 20; x < 180; x++) for (int d = 0; d < 8; d++) q[(40 + (x - 20) / 8 + d) * w + x] = 0.9f;
        List<double[]> t = TpuOcrRead.boxes(q, w, h);
        check(t.size() == 1 && t.get(0)[4] > 5 && t.get(0)[4] < 9, "a line falling 1 in 8 is found at about 7 degrees: " + (t.isEmpty() ? "none" : t.get(0)[4]));

        // crop: a black square on white comes back upright and 48 high
        int[] page = new int[w * h];
        java.util.Arrays.fill(page, 0xFFFFFFFF);
        for (int y = 60; y < 90; y++) for (int x = 40; x < 100; x++) page[y * w + x] = 0xFF000000;
        byte[] strip = TpuOcrRead.crop(page, w, h, new double[]{70, 75, 60, 30, 0});
        check(strip.length == 48 * 96 * 3, "a 60 x 30 box becomes 96 x 48");
        check(strip[(24 * 96 + 48) * 3] == 0 && strip[(24 * 96 + 2) * 3] == 0, "the cut-out is the square");

        // a long line read through windows: fake model that reads the letter under each step from the strip's red value
        String[] signs = {"", "あ", "い", "う", null};
        int len = 700;
        byte[] lineStrip = new byte[48 * len * 3];
        java.util.Arrays.fill(lineStrip, (byte) 255);
        int[] centres = {50, 250, 330, 500, 650}, which = {1, 2, 3, 1, 2};
        for (int i = 0; i < centres.length; i++) for (int y = 0; y < 48; y++) for (int x = centres[i] - 6; x < centres[i] + 6; x++)
            lineStrip[(y * len + x) * 3] = (byte) (which[i] * 40);
        TpuOcrRead.Net rec = in -> {
            float[] y = new float[40 * signs.length];
            for (int s = 0; s < 40; s++) {
                int v = Math.round((in[(24 * 320 + s * 8 + 4) * 3] * 0.5f + 0.5f) * 255);
                int sign = v > 200 ? 0 : Math.round(v / 40f);
                y[s * signs.length + sign] = 0.9f;
                y[s * signs.length + 4] = 1f;   // a sign that is not allowed never wins
            }
            return y;
        };
        check("あいうあい".equals(TpuOcrRead.line(lineStrip, rec, signs)), "letters in overlapping windows are read once: " + TpuOcrRead.line(lineStrip, rec, signs));
        byte[] blank = new byte[48 * 100 * 3];
        java.util.Arrays.fill(blank, (byte) 255);
        check(TpuOcrRead.line(blank, rec, signs) == null, "a blank strip gives no line");

        check(TpuOcrRead.alike("abcd", "abcd") == 1 && Math.abs(TpuOcrRead.alike("abcd", "abxd") - 0.75) < 1e-9 && TpuOcrRead.alike("", "") == 1, "agreement figure");
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("all ok");
    }
}
