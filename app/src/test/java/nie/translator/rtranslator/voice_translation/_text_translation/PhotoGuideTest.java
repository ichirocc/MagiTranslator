package nie.translator.rtranslator.voice_translation._text_translation;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.Random;

import nie.translator.rtranslator.voice_translation._text_translation.PhotoGuide.Advice;
import nie.translator.rtranslator.voice_translation._text_translation.PhotoGuide.Look;

/** what is said before a photo is taken; the pictures are drawn here (strokes like print, no real record) */
public class PhotoGuideTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static final int W = 640, H = 480;

    /** a table of printed lines from x0,y0 to x1,y1, turned by degrees round the middle of the picture; seed: other print */
    static BufferedImage table(int x0, int y0, int x1, int y1, double degrees, boolean ruled, int size, long seed) {
        BufferedImage b = new BufferedImage(W * 2, H * 2, BufferedImage.TYPE_BYTE_GRAY);   //twice the size, made small afterwards: soft edges
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(110, 110, 110));   //behind the screen
        g.fillRect(0, 0, W * 2, H * 2);
        g.scale(2, 2);
        g.rotate(Math.toRadians(degrees), W / 2.0, H / 2.0);
        g.setColor(new Color(225, 225, 225));
        g.fillRect(x0 - 14, y0 - 14, x1 - x0 + 28, y1 - y0 + 28);
        g.setColor(new Color(45, 45, 45));
        Random r = new Random(seed);
        int pitch = size * 2;
        for (int y = y0; y + size <= y1; y += pitch) {
            int end = x1 - (y == y0 ? 0 : r.nextInt(Math.max(1, (x1 - x0) / 3)));
            for (int x = x0; x + size <= end; x += size + 1)
                for (int k = 0; k < 4; k++) {   //four strokes a character
                    double at = 1 + r.nextInt(Math.max(1, size - 3));
                    if (k % 2 == 0) g.fill(new java.awt.geom.Rectangle2D.Double(x + 1, y + at, size - 2, 1.2));
                    else g.fill(new java.awt.geom.Rectangle2D.Double(x + at, y + 1, 1.2, size - 2));
                }
            if (ruled) g.fill(new java.awt.geom.Rectangle2D.Double(x0 - 6, y - size / 2.0, x1 - x0 + 12, 0.8));
        }
        g.dispose();
        BufferedImage small = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D s = small.createGraphics();
        s.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        s.drawImage(b, AffineTransform.getScaleInstance(0.5, 0.5), null);
        s.dispose();
        return small;
    }

    /** as the camera's brightness: noise, and stripes of the height wave, one every period pixels, along degrees */
    static byte[] camera(BufferedImage b, double noise, double wave, double period, double degrees) {
        Random r = new Random(5);
        byte[] out = new byte[W * H];
        double c = Math.cos(Math.toRadians(degrees)), s = Math.sin(Math.toRadians(degrees));
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                double v = b.getRaster().getSample(x, y, 0) + noise * r.nextGaussian() + (wave == 0 ? 0 : wave * Math.sin(2 * Math.PI * (x * c + y * s) / period));
                out[y * W + x] = (byte) Math.max(0, Math.min(255, Math.round(v)));
            }
        return out;
    }

    static Look look(byte[] y) { return PhotoGuide.look(y, W, H, W, 0, PhotoGuide.look(y, W, H, W, 0, null)); }

    static Look plain(double degrees, boolean ruled, int size, long seed) {
        return look(camera(table(90, 80, 550, 400, degrees, ruled, size, seed), 2, 0, 1, 0));
    }

    public static void main(String[] args) {
        double worst = 0;
        String wrong = "";
        int n = 0;
        for (double a : new double[]{-30, -20, -12, -8, -6, -4, -2, 0, 1, 3, 4, 6, 7, 10, 15, 25, 35})
            for (int size : new int[]{7, 10, 16})
                for (boolean ruled : new boolean[]{false, true}) {
                    n++;
                    Look l = plain(a, ruled, size, n);
                    if (!l.lines) wrong += " " + a + "/" + size + "/" + ruled + ":none";
                    else worst = Math.max(worst, Math.abs(l.tilt - a));
                }
        check(wrong.isEmpty() && worst <= 0.75, n + " slants of -30 to 35 degrees, small to large print: found within " + worst + " degrees" + wrong);

        wrong = "";
        for (int size : new int[]{7, 10, 16})
            for (int seed = 0; seed < 6; seed++) {
                Look l = plain(seed - 2, seed % 2 == 0, size, seed);
                if (l.advice() != Advice.GOOD) wrong += " " + size + "/" + seed + "(" + l + ")";
            }
        check(wrong.isEmpty(), "a whole table, held almost straight: good" + wrong);
        check(plain(5.75, true, 10, 1).advice() == Advice.TILTED && plain(-9, true, 10, 1).advice() == Advice.TILTED, "more than 5 degrees either way: tilted");

        //print over one side at a time; the rim of a screen and what is behind it are no print
        wrong = "";
        for (int size : new int[]{7, 10, 16})
            for (int side = 0; side < 4; side++) {   //above and below: a line cut in the middle
                int[] o = new int[][]{{90, -size / 2, 550, 400}, {90, 80, 700, 400}, {90, H - Math.max(5, size / 2) - 8 * 2 * size, 550, 520}, {-40, 80, 550, 400}}[side];
                Look l = look(camera(table(o[0], o[1], o[2], o[3], 0, true, size, 40 + side), 2, 0, 1, 0));
                for (int k = 0; k < 4; k++) if (l.cut[k] != (k == side)) wrong += " size " + size + " side " + side + ": " + l;
            }
        check(wrong.isEmpty(), "print over the edge: that side, and only that one" + wrong);
        check(!look(camera(table(26, 26, W - 26, H - 26, 0, true, 10, 3), 2, 0, 1, 0)).anyCut(), "print close to the edges, all of it in the picture: not cut");

        //stripes
        wrong = "";
        n = 0;
        for (double period : new double[]{3, 5, 8, 11})
            for (double way : new double[]{0, 20, 45, 90, 130})
                for (double wave : new double[]{5, 12, 25}) {
                    n++;
                    Look l = look(camera(table(90, 80, 550, 400, 1, true, 10, n), 2, wave, period, way));
                    if (l.lines && !l.striped) wrong += " " + period + "/" + way + "/" + wave + "(" + l + ")";
                }
        check(wrong.isEmpty(), n + " stripes, 3 to 11 pixels wide, faint to strong: seen" + wrong);
        wrong = "";
        for (double noise : new double[]{0, 2, 5, 9})
            for (int size : new int[]{5, 7, 10, 16})
                for (int seed = 0; seed < 5; seed++) {
                    Look l = look(camera(table(90, 80, 550, 400, seed - 2, seed % 2 == 0, size, 70 + seed), noise, 0, 1, 0));
                    if (l.striped) wrong += " " + noise + "/" + size + "/" + seed + "(" + l + ")";
                }
        check(wrong.isEmpty(), "no stripes: noise of a dark room and lines of small print are none" + wrong);

        //nothing to read
        Look none = look(camera(new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY), 6, 0, 1, 0));
        check(none.advice() == Advice.NO_TEXT, "a dark picture with noise: nothing to read (" + none + ")");
        BufferedImage dots = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = dots.createGraphics();
        Random r = new Random(9);
        for (int i = 0; i < 900; i++) { int v = r.nextInt(256); g.setColor(new Color(v, v, v)); int d = 6 + r.nextInt(50); g.fillOval(r.nextInt(W), r.nextInt(H), d, d); }
        g.dispose();
        none = look(camera(dots, 2, 0, 1, 0));
        check(none.advice() == Advice.NO_TEXT, "things without lines: nothing to read (" + none + ")");

        //the camera's picture lies on its side, with a padded row
        byte[] up = camera(table(90, 80, 700, 400, 3, true, 10, 8), 2, 0, 1, 0);
        Look straight = look(up);
        wrong = "";
        for (int turn : new int[]{90, 180, 270}) {
            int w = turn == 180 ? W : H, h = turn == 180 ? H : W, stride = w + 16;
            byte[] sensor = new byte[stride * h];
            for (int v = 0; v < H; v++)
                for (int u = 0; u < W; u++) {
                    int sx = turn == 90 ? v : turn == 180 ? W - 1 - u : H - 1 - v, sy = turn == 90 ? W - 1 - u : turn == 180 ? H - 1 - v : u;
                    sensor[sy * stride + sx] = up[v * W + u];
                }
            Look l = PhotoGuide.look(sensor, w, h, stride, turn, PhotoGuide.look(sensor, w, h, stride, turn, null));
            if (!l.toString().equals(straight.toString())) wrong += " " + turn + ": " + l;
        }
        check(wrong.isEmpty() && straight.cut[PhotoGuide.RIGHT], "turned to stand upright: the same is seen (" + straight + ")" + wrong);

        //moving
        byte[] a = camera(table(90, 80, 550, 400, 0, true, 10, 1), 2, 0, 1, 0), b = camera(table(110, 90, 570, 410, 0, true, 10, 1), 2, 0, 1, 0);
        Look first = PhotoGuide.look(a, W, H, W, 0, null);
        check(first.advice() == Advice.MOVING && PhotoGuide.look(a, W, H, W, 0, first).advice() == Advice.GOOD
                && PhotoGuide.look(b, W, H, W, 0, first).advice() == Advice.MOVING, "the first look and a moved phone wait, a still one is good");

        //the shutter
        Look good = PhotoGuide.look(a, W, H, W, 0, first), bad = PhotoGuide.look(b, W, H, W, 0, first);
        PhotoGuide.AutoShot shot = new PhotoGuide.AutoShot();
        check(!shot.after(0, good, true) && !shot.after(150, good, true) && !shot.after(300, good, true) && shot.after(450, good, true) && !shot.after(600, good, true),
                "right for 400 ms: taken, once");
        shot = new PhotoGuide.AutoShot();
        check(!shot.after(0, good, true) && !shot.after(200, good, true) && !shot.after(350, bad, true) && !shot.after(450, good, true) && !shot.after(700, good, true) && shot.after(850, good, true),
                "a break starts the 400 ms anew");
        shot = new PhotoGuide.AutoShot();
        check(!shot.after(0, good, true) && !shot.after(200, good, false) && !shot.after(450, good, true) && !shot.after(2000, good, true) && !shot.after(2200, good, true) && shot.after(2400, good, true),
                "out of focus, or no look for a while: anew as well");

        PhotoGuide.Steady steady = new PhotoGuide.Steady();
        StringBuilder said = new StringBuilder();
        for (Advice x : new Advice[]{Advice.CUT, Advice.GOOD, Advice.CUT, Advice.GOOD, Advice.GOOD, Advice.GOOD}) said.append(steady.after(x).name().charAt(0));
        check(said.toString().equals("CCCCCG"), "the words change after three looks alike (" + said + ")");

        check(PhotoGuide.turn(90, 0) == 90 && PhotoGuide.turn(90, 270) == 0 && PhotoGuide.turn(90, 90) == 180, "the photo is turned by how the phone is held");
        check(PhotoGuide.onScreen(PhotoGuide.TOP, 0) == PhotoGuide.TOP && PhotoGuide.onScreen(PhotoGuide.TOP, 90) == PhotoGuide.LEFT && PhotoGuide.onScreen(PhotoGuide.TOP, 270) == PhotoGuide.RIGHT,
                "held on its side: the marks are on the right side of the screen");
        check(PhotoGuide.held(-1, 90) == 90 && PhotoGuide.held(50, 0) == 0 && PhotoGuide.held(60, 0) == 90 && PhotoGuide.held(350, 0) == 0 && PhotoGuide.held(300, 0) == 270 && PhotoGuide.held(330, 270) == 0,
                "flat or between two: as before");

        long t = System.nanoTime();
        for (int i = 0; i < 20; i++) PhotoGuide.look(a, W, H, W, 0, first);
        System.out.println("one look: " + (System.nanoTime() - t) / 20_000_000 + " ms on this computer");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
