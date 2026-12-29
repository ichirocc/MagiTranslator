package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.Arrays;

/**
 * Setting photoGuide (trial, off): what the app's own camera screen (PhotoGuideActivity) says before the photo is taken.
 * A small grey picture of what the camera sees is looked at for the slant of the text lines, for text cut by an edge and
 * for the stripes of a photographed screen (moire). Pure Java: brightness in, advice out. It only advises: the shutter
 * button works whatever is said here. Stripes finer than the small picture shows are not seen.
 */
final class PhotoGuide {
    static final String KEY = "photoGuide", KEY_AUTO = "photoAutoShutter";

    private PhotoGuide() {}

    /** the slant that is still fine, in degrees */
    static final double TILT_MAX = 5;
    /** text within this part of the picture's side counts as cut */
    private static final double EDGE = 0.02;
    /** the sides of {@link Look#cut}, of the picture as it will be read */
    static final int TOP = 0, RIGHT = 1, BOTTOM = 2, LEFT = 3;

    enum Advice { NO_TEXT, TILTED, CUT, STRIPES, MOVING, GOOD }

    static final class Look {
        /** lines of text or a ruled table were found; without them nothing else is known */
        boolean lines;
        /** the slant of the lines: above 0 they fall to the right */
        double tilt;
        final boolean[] cut = new boolean[4];
        /** how much of the plain areas shows stripes, 0..1 */
        double stripes;
        boolean striped, moving;
        /** the picture in few fields, for the next look */
        private double[] coarse;

        boolean anyCut() { return cut[0] || cut[1] || cut[2] || cut[3]; }

        Advice advice() {
            if (!lines) return Advice.NO_TEXT;
            if (Math.abs(tilt) > TILT_MAX) return Advice.TILTED;
            if (anyCut()) return Advice.CUT;
            if (striped) return Advice.STRIPES;
            return moving ? Advice.MOVING : Advice.GOOD;
        }

        /** numbers only, for the log */
        @Override public String toString() {
            return "advice=" + advice() + " tilt=" + Math.round(tilt * 10) / 10.0 + " cut=" + (cut[TOP] ? "t" : "") + (cut[RIGHT] ? "r" : "")
                    + (cut[BOTTOM] ? "b" : "") + (cut[LEFT] ? "l" : "") + " stripes=" + Math.round(stripes * 100) + "%";
        }
    }

    /**
     * @param y brightness of the camera's picture, a row every {@code stride} bytes
     * @param turn by how much it is turned clockwise to stand upright: 0, 90, 180 or 270
     * @param before the look before this one, or null
     */
    static Look look(byte[] y, int width, int height, int stride, int turn, Look before) {
        boolean side = turn == 90 || turn == 270;
        int w = side ? height : width, h = side ? width : height;
        int[] p = new int[w * h];
        for (int v = 0, i = 0; v < h; v++)
            for (int u = 0; u < w; u++, i++) {
                int sx = turn == 0 ? u : turn == 90 ? v : turn == 180 ? width - 1 - u : width - 1 - v;
                int sy = turn == 0 ? v : turn == 90 ? height - 1 - u : turn == 180 ? height - 1 - v : u;
                p[i] = y[sy * stride + sx] & 0xff;
            }
        Look look = new Look();
        look.coarse = coarse(p, w, h);
        look.moving = before == null || difference(before.coarse, look.coarse) > MOVED;
        int[] gx = new int[w * h], gy = new int[w * h], count = new int[256];
        for (int v = 1; v < h - 1; v++)
            for (int u = 1; u < w - 1; u++) {
                int i = v * w + u;
                gx[i] = (p[i + 1 - w] + 2 * p[i + 1] + p[i + 1 + w] - p[i - 1 - w] - 2 * p[i - 1] - p[i - 1 + w]) / 4;
                gy[i] = (p[i + w - 1] + 2 * p[i + w] + p[i + w + 1] - p[i - w - 1] - 2 * p[i - w] - p[i - w + 1]) / 4;
                count[Math.min(255, Math.max(Math.abs(gx[i]), Math.abs(gy[i])))]++;
            }
        //an edge: a third of the strongest ones there are, so faint print counts and the noise beside dark print does not
        int strongest = 255;
        for (int left = w * h / 50; strongest > 0 && (left -= count[strongest]) > 0; ) strongest--;
        int edge = Math.max(EDGE_LEAST, strongest * 35 / 100);
        look.lines = tilt(gy, w, h, edge, look);
        if (!look.lines) return look;
        cut(gx, w, h, edge, look);
        stripes(p, w, h, look);
        return look;
    }

    private static final int EDGE_LEAST = 14;

    // ----- moving -----

    private static final int COLS = 16, ROWS = 16;
    /** the mean change of a field, in steps of brightness, from which the phone counts as moving */
    private static final double MOVED = 2.5;

    private static double[] coarse(int[] p, int w, int h) {
        double[] out = new double[COLS * ROWS];
        int[] n = new int[out.length];
        for (int v = 0; v < h; v += 2)
            for (int u = 0; u < w; u += 2) {
                int f = v * ROWS / h * COLS + u * COLS / w;
                out[f] += p[v * w + u];
                n[f]++;
            }
        for (int i = 0; i < out.length; i++) out[i] /= Math.max(1, n[i]);
        return out;
    }

    private static double difference(double[] a, double[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += Math.abs(a[i] - b[i]);
        return sum / a.length;
    }

    // ----- the slant of the lines -----

    private static final int MOST_POINTS = 6000, LEAST_POINTS = 250;
    /** the sharpest slant against the usual one, from which there are lines at all */
    private static final double CLEAR = 4;

    /**
     * Upper and lower edges are summed up along lines of every slant from -45 to 45 degrees. Along the true one the edges
     * of a text line or a ruled line fall together, along the others light and dark ones cancel out.
     */
    private static boolean tilt(int[] gy, int w, int h, int edge, Look look) {
        int n = 0;
        for (int g : gy) if (Math.abs(g) >= edge) n++;
        if (n < LEAST_POINTS) return false;
        int step = Math.max(1, (n + MOST_POINTS - 1) / MOST_POINTS), kept = 0, seen = 0;
        int[] px = new int[n / step + 1], py = new int[n / step + 1], pg = new int[n / step + 1];
        for (int i = 0; i < gy.length; i++) {
            if (Math.abs(gy[i]) < edge || seen++ % step != 0) continue;
            px[kept] = i % w - w / 2;
            py[kept] = i / w - h / 2;
            pg[kept++] = gy[i];
        }
        double[] sums = new double[w + h + 4];
        double best = 0, all = 0;
        int at = 0;
        for (int a = -45; a <= 45; a++) {
            double s = sharpness(px, py, pg, kept, a, sums);
            all += s;
            if (s > best) { best = s; at = a; }
        }
        double fine = at;
        for (double a = at - 0.75; a <= at + 0.75; a += 0.25) {
            double s = sharpness(px, py, pg, kept, a, sums);
            if (s > best) { best = s; fine = a; }
        }
        look.tilt = fine;
        return best >= CLEAR * all / 91;
    }

    private static double sharpness(int[] px, int[] py, int[] pg, int n, double degrees, double[] sums) {
        Arrays.fill(sums, 0);
        double sin = Math.sin(Math.toRadians(degrees)), cos = Math.cos(Math.toRadians(degrees)), middle = sums.length / 2.0;
        for (int i = 0; i < n; i++) sums[(int) (py[i] * cos - px[i] * sin + middle)] += pg[i];
        double out = 0;
        for (double s : sums) out += s * s;
        return out;
    }

    // ----- text cut by an edge -----

    /** Text, not the rim of a screen or a ruled line: dark and light change several times along a row, up to the edge. */
    private static void cut(int[] gx, int w, int h, int edge, Look look) {
        int outX = Math.max(3, (int) Math.round(w * EDGE)) + 1, outY = Math.max(3, (int) Math.round(h * EDGE)) + 1;   //+1: no gradient in the outermost pixel
        int deep = Math.max(24, w * 6 / 100), tile = Math.max(8, h / 40);
        int left = 0, right = 0, top = 0, bottom = 0;
        for (int v = 1; v + tile < h; v += tile) {
            if (text(gx, w, 1, deep, v, v + tile, edge, 1, outX)) left++;
            if (text(gx, w, w - 1 - deep, w - 1, v, v + tile, edge, w - 1 - outX, w - 1)) right++;
        }
        for (int u = 1; u + deep < w; u += deep) {
            if (text(gx, w, u, u + deep, 1, outY, edge, u, u + deep)) top++;
            if (text(gx, w, u, u + deep, h - outY, h - 1, edge, u, u + deep)) bottom++;
        }
        look.cut[LEFT] = left >= 2;
        look.cut[RIGHT] = right >= 2;
        look.cut[TOP] = top >= 2;
        look.cut[BOTTOM] = bottom >= 2;
    }

    /** whether two rows of the field change between dark and light like print, also between fromX and toX (the rim of a screen changes once) */
    private static boolean text(int[] gx, int w, int x0, int x1, int y0, int y1, int edge, int fromX, int toX) {
        int rows = 0;
        for (int v = y0; v < y1; v++) {
            int changes = 0, there = 0, last = 0;
            for (int u = x0; u < x1; u++) {
                int g = gx[v * w + u];
                if (Math.abs(g) < edge) continue;
                if (Integer.signum(g) == last) continue;
                last = Integer.signum(g);
                changes++;
                if (u >= fromX && u < toX) there++;
            }
            if (there >= 2 && changes >= 4) rows++;
        }
        return rows >= 2;
    }

    // ----- the stripes of a photographed screen -----

    private static final int T = 32, MOST_TILES = 60;
    private static final double[] COS = new double[T], WINDOW = new double[T];
    static {
        for (int i = 0; i < T; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / T);
            WINDOW[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / T);
        }
    }
    /** stripes: brightness goes up and down by at least this (rms), and this much of the change is one wave */
    private static final double WAVE_LEAST = 2, WAVE_SHARE = 0.55;
    private static final double STRIPED = 0.2;

    /** Fields without print: noise there is spread over all waves, moire is one wave. */
    private static void stripes(int[] p, int w, int h, Look look) {
        int fields = 0, hit = 0, all = (w / T) * (h / T), step = 1;
        while (all / step > 4 * MOST_TILES) step++;
        double[] d = new double[T * T];
        for (int f = 0; f < all && fields < 4 * MOST_TILES; f += step) {
            int x0 = f % (w / T) * T, y0 = f / (w / T) * T;
            if (!plain(p, w, x0, y0, d)) continue;
            fields++;
            if (wave(d)) hit++;
        }
        look.stripes = fields == 0 ? 0 : hit / (double) fields;
        look.striped = hit >= 4 && look.stripes >= STRIPED;
    }

    /** takes a field into d, its mean and slope removed; false: there is print or a line in it (dark parts on light or the other way round) */
    private static boolean plain(int[] p, int w, int x0, int y0, double[] d) {
        double mean = 0, sx = 0, sy = 0, mid = (T - 1) / 2.0, norm = T * (T * T - 1) / 12.0 * T;
        int least = 255, most = 0;
        for (int v = 0, i = 0; v < T; v++)
            for (int u = 0; u < T; u++, i++) {
                int b = p[(y0 + v) * w + x0 + u];
                least = Math.min(least, b);
                most = Math.max(most, b);
                d[i] = b;
                mean += b;
                sx += b * (u - mid);
                sy += b * (v - mid);
            }
        if (most - least > 90) return false;
        mean /= T * T;
        double two = 0, three = 0;
        for (int v = 0, i = 0; v < T; v++)
            for (int u = 0; u < T; u++, i++) {
                d[i] -= mean + sx / norm * (u - mid) + sy / norm * (v - mid);
                two += d[i] * d[i];
                three += d[i] * d[i] * d[i];
            }
        double sd = Math.sqrt(two / (T * T));
        return sd < 0.5 || Math.abs(three / (T * T) / (sd * sd * sd)) < 0.8;
    }

    private static boolean wave(double[] d) {
        double two = 0;
        for (double x : d) two += x * x;
        if (Math.sqrt(two / (T * T)) < WAVE_LEAST) return false;
        double[] re = new double[T * T], im = new double[T * T], power = new double[T * T];
        for (int v = 0; v < T; v++)   //along the rows
            for (int k = 0; k < T; k++) {
                double r = 0, m = 0;
                for (int u = 0; u < T; u++) {
                    double x = d[v * T + u] * WINDOW[u] * WINDOW[v];
                    r += x * COS[k * u % T];
                    m -= x * COS[(k * u + 3 * T / 4) % T];   //sine
                }
                re[v * T + k] = r;
                im[v * T + k] = m;
            }
        double sum = 0, most = 0;
        int at = 0;
        for (int k = 0; k <= T / 2; k++)
            for (int l = 0; l < T; l++) {
                double r = 0, m = 0;
                for (int v = 0; v < T; v++) {
                    double c = COS[l * v % T], s = COS[(l * v + 3 * T / 4) % T];
                    r += re[v * T + k] * c + im[v * T + k] * s;
                    m += im[v * T + k] * c - re[v * T + k] * s;
                }
                double q = r * r + m * m;
                power[l * T + k] = q;
                sum += k == 0 || k == T / 2 ? q : 2 * q;   //the other half of the waves mirrors this one
                int far = Math.min(l, T - l);
                if (q > most && k * k + far * far >= 7) { most = q; at = l * T + k; }   //wider waves are shadows and coloured rows
            }
        double one = 0;
        int k0 = at % T, l0 = at / T;
        for (int k = k0 - 1; k <= k0 + 1; k++)
            for (int l = l0 - 1; l <= l0 + 1; l++) {
                boolean mirrored = k < 0 || k > T / 2;
                one += 2 * power[((mirrored ? -l : l) + T) % T * T + (mirrored ? (T - k) % T : k)];
            }
        return one >= WAVE_SHARE * sum;
    }

    // ----- over time -----

    /** The advice on the screen: a new one shows once it came LOOKS times in a row, so the words do not flicker. */
    static final class Steady {
        private static final int LOOKS = 3;
        private Advice shown, next;
        private int times;

        Advice after(Advice a) {
            if (a == next) times++; else { next = a; times = 1; }
            if (shown == null || times >= LOOKS) shown = a;
            return shown;
        }
    }

    /** Setting photoAutoShutter: the photo is taken once everything was right, and in focus, for HOLD_MS without a break. */
    static final class AutoShot {
        static final long HOLD_MS = 400, GAP_MS = 400;
        private static final int LOOKS = 3;
        private long since, last;
        private int times;
        private boolean done;

        /** @return true once: take it now */
        boolean after(long now, Look look, boolean inFocus) {
            if (done) return false;
            if (look.advice() != Advice.GOOD || !inFocus) { times = 0; return false; }
            if (times == 0 || now - last > GAP_MS) { since = now; times = 0; }
            last = now;
            times++;
            return done = times >= LOOKS && now - since >= HOLD_MS;
        }
    }

    // ----- the picture and the phone -----

    /** by how much the camera's picture is turned clockwise to stand upright, the phone held turned by {@code held} (0, 90, 180, 270) */
    static int turn(int sensor, int held) { return ((sensor + held) % 360 + 360) % 360; }

    /** the side of the screen (held upright) where {@code side} of the upright picture is */
    static int onScreen(int side, int held) { return (side - held / 90 + 4) % 4; }

    /** the quarter the phone is held in; {@code degrees} -1 (flat) or close to the border between two: as before */
    static int held(int degrees, int before) {
        if (degrees < 0) return before;
        int away = Math.abs(degrees - before) % 360;
        return Math.min(away, 360 - away) <= 55 ? before : (degrees + 45) / 90 * 90 % 360;
    }
}
