package nie.translator.rtranslator.settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Reads the lines of one page with PP-OCRv5's detection and recognition models, in plain arithmetic (no image library),
 * so the same steps run around a model on the CPU and around the one compiled for the TPU. The steps are those of the
 * PC app's reader: pixels over 0.3 form a spot, a spot is a line when its mean is 0.6, the box is widened, the line is
 * scaled to 48 high and read through 320-wide windows that overlap by 96.
 */
public final class TpuOcrRead {
    public interface Net { float[] run(float[] in) throws Exception; }

    static final int SIDE = 1024, HIGH = 48, WIDE = 320, OVER = 96;
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f}, STD = {0.229f, 0.224f, 0.225f};

    private TpuOcrRead() {}

    /** the page (at most 1024 x 1024, white where it is smaller) as the detection model's input [1,1024,1024,3] */
    static float[] detInput(int[] argb, int w, int h) {
        float[] x = new float[SIDE * SIDE * 3];
        for (int y = 0; y < SIDE; y++) for (int xx = 0; xx < SIDE; xx++) {
            int p = y < h && xx < w ? argb[y * w + xx] : 0xFFFFFF, o = (y * SIDE + xx) * 3;
            x[o] = (((p >> 16) & 255) / 255f - MEAN[0]) / STD[0];
            x[o + 1] = (((p >> 8) & 255) / 255f - MEAN[1]) / STD[1];
            x[o + 2] = ((p & 255) / 255f - MEAN[2]) / STD[2];
        }
        return x;
    }

    /** the lines' boxes {centre x, centre y, width, height, degrees}, top to bottom and left to right within a row */
    static List<double[]> boxes(float[] p, int w, int h) {
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h], xs = new int[w * h], ys = new int[w * h];
        List<double[]> out = new ArrayList<>();
        for (int start = 0; start < w * h; start++) {
            if (seen[start] || !(p[start] > 0.3f)) continue;
            int top = 0, n = 0;
            stack[top++] = start;
            seen[start] = true;
            double sum = 0;
            while (top > 0) {
                int at = stack[--top], x = at % w, y = at / w;
                xs[n] = x; ys[n] = y; n++;
                sum += p[at];
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int u = x + dx, v = y + dy;
                    if (u < 0 || v < 0 || u >= w || v >= h) continue;
                    int to = v * w + u;
                    if (!seen[to] && p[to] > 0.3f) { seen[to] = true; stack[top++] = to; }
                }
            }
            if (n < 4 || sum / n < 0.6) continue;
            double mx = 0, my = 0;
            for (int i = 0; i < n; i++) { mx += xs[i] + 0.5; my += ys[i] + 0.5; }
            mx /= n; my /= n;
            double sxx = 0, syy = 0, sxy = 0;
            for (int i = 0; i < n; i++) {
                double dx = xs[i] + 0.5 - mx, dy = ys[i] + 0.5 - my;
                sxx += dx * dx; syy += dy * dy; sxy += dx * dy;
            }
            sxx = sxx / n + 1 / 12.0; syy = syy / n + 1 / 12.0; sxy /= n;
            // the spot's long axis; its extent along and across that axis is the box
            double th = 0.5 * Math.atan2(2 * sxy, sxx - syy), c = Math.cos(th), s = Math.sin(th), e = 0.5 * (Math.abs(c) + Math.abs(s));
            double u0 = Double.MAX_VALUE, u1 = -Double.MAX_VALUE, v0 = Double.MAX_VALUE, v1 = -Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                double dx = xs[i] + 0.5 - mx, dy = ys[i] + 0.5 - my, u = dx * c + dy * s, v = -dx * s + dy * c;
                u0 = Math.min(u0, u - e); u1 = Math.max(u1, u + e); v0 = Math.min(v0, v - e); v1 = Math.max(v1, v + e);
            }
            double bw = u1 - u0, bh = v1 - v0;
            if (Math.min(bw, bh) < 3) continue;
            double cu = (u0 + u1) / 2, cv = (v0 + v1) / 2, cx = mx + cu * c - cv * s, cy = my + cu * s + cv * c;
            double more = bw * bh * 1.5 / (bw + bh), a = Math.toDegrees(th);
            bw += more; bh += more;
            if (bh > bw) { double t = bw; bw = bh; bh = t; a += 90; }
            if (a > 45) a -= 180;
            if (a < -45) a += 180;
            out.add(new double[]{cx, cy, bw, bh, a});
        }
        out.sort((x, y) -> Double.compare(x[1], y[1]));
        List<List<double[]>> rows = new ArrayList<>();
        for (double[] b : out) {
            List<double[]> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null && Math.abs(b[1] - last.get(0)[1]) < 0.5 * Math.max(b[3], last.get(0)[3])) last.add(b);
            else rows.add(new ArrayList<>(Arrays.asList(b)));
        }
        List<double[]> ordered = new ArrayList<>();
        for (List<double[]> r : rows) {
            r.sort((x, y) -> Double.compare(x[0], y[0]));
            ordered.addAll(r);
        }
        return ordered;
    }

    /** the box cut out of the page, turned upright and scaled to 48 high: rgb bytes, row by row; the width is length / 48 / 3 */
    public static byte[] crop(int[] argb, int w, int h, double[] b) {
        double cx = b[0], cy = b[1], bw = b[2], bh = b[3], c = Math.cos(Math.toRadians(b[4])), s = Math.sin(Math.toRadians(b[4]));
        int wide = Math.min(3200, Math.max(1, (int) Math.ceil(HIGH * bw / Math.max(bh, 1))));
        byte[] out = new byte[HIGH * wide * 3];
        for (int oy = 0; oy < HIGH; oy++) for (int ox = 0; ox < wide; ox++) {
            double u = (ox + 0.5) / wide * bw - bw / 2, v = (oy + 0.5) / HIGH * bh - bh / 2;
            double x = cx + u * c - v * s - 0.5, y = cy + u * s + v * c - 0.5;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            double fx = x - x0, fy = y - y0;
            int a = at(argb, w, h, x0, y0), bb = at(argb, w, h, x0 + 1, y0), cc = at(argb, w, h, x0, y0 + 1), d = at(argb, w, h, x0 + 1, y0 + 1);
            for (int ch = 0; ch < 3; ch++) {
                int sh = 16 - 8 * ch;
                double val = ((a >> sh) & 255) * (1 - fx) * (1 - fy) + ((bb >> sh) & 255) * fx * (1 - fy)
                        + ((cc >> sh) & 255) * (1 - fx) * fy + ((d >> sh) & 255) * fx * fy;
                out[(oy * wide + ox) * 3 + ch] = (byte) Math.max(0, Math.min(255, Math.rint(val)));
            }
        }
        return out;
    }

    private static int at(int[] argb, int w, int h, int x, int y) {
        return x < 0 || y < 0 || x >= w || y >= h ? 0xFFFFFF : argb[y * w + x];
    }

    /** columns [from, from + 320) of a 48-high strip as the recognition model's input [1,48,320,3]; white past its end */
    static float[] recInput(byte[] strip, int from) {
        int wide = strip.length / HIGH / 3;
        float[] x = new float[HIGH * WIDE * 3];
        for (int y = 0; y < HIGH; y++) for (int xx = 0; xx < WIDE; xx++) for (int ch = 0; ch < 3; ch++) {
            int v = from + xx < wide ? strip[(y * wide + from + xx) * 3 + ch] & 255 : 255;
            x[(y * WIDE + xx) * 3 + ch] = (v / 255f - 0.5f) / 0.5f;
        }
        return x;
    }

    /** one letter: where it sits in the line (column), which sign, how sure, which window read it */
    private static final class Letter {
        final double x; final int sign; final float sure; final int window;
        Letter(double x, int sign, float sure, int window) { this.x = x; this.sign = sign; this.sure = sure; this.window = window; }
    }

    /** the letters of one window's output [steps, signs]: the best allowed sign of each step, repeats and blanks dropped */
    private static void letters(float[] y, String[] signs, int x0, int window, double lo, double hi, List<Letter> into) {
        int n = signs.length, steps = y.length / n, prev = 0;
        double k = (double) WIDE / steps;
        for (int t = 0; t < steps; t++) {
            int best = 0;
            float top = y[t * n];
            for (int i = 1; i < n; i++) if (signs[i] != null && y[t * n + i] > top) { top = y[t * n + i]; best = i; }
            if (best != prev && best != 0) {
                double ax = x0 + (t + 0.5) * k;
                if (ax >= lo && ax < hi) into.add(new Letter(ax, best, top, window));
            }
            prev = best;
        }
    }

    /** the text of one strip, or null when the model is not sure of it (mean under 0.5) or it is blank */
    public static String line(byte[] strip, Net rec, String[] signs) throws Exception {
        int len = strip.length / HIGH / 3;
        List<Letter> got = new ArrayList<>();
        if (len <= WIDE) {
            letters(rec.run(recInput(strip, 0)), signs, 0, 0, 0, Double.MAX_VALUE, got);
        } else {
            List<Integer> starts = new ArrayList<>();
            for (int x = 0; x < len - WIDE; x += WIDE - OVER) starts.add(x);
            starts.add(len - WIDE);
            for (int i = 0; i < starts.size(); i++) {
                int x0 = starts.get(i);
                // a letter is taken from the window where it is away from the window's edges
                letters(rec.run(recInput(strip, x0)), signs, x0, i, i == 0 ? 0 : x0 + OVER / 2.0, i == starts.size() - 1 ? len : x0 + WIDE - OVER / 2.0, got);
            }
            got.sort((a, b) -> a.x != b.x ? Double.compare(a.x, b.x) : Integer.compare(a.sign, b.sign));
        }
        List<Letter> keep = new ArrayList<>();
        for (Letter g : got) {
            boolean twice = false;   // the same letter read by two neighbouring windows
            for (int i = Math.max(0, keep.size() - 3); i < keep.size(); i++) {
                Letter k = keep.get(i);
                if (k.sign == g.sign && k.window != g.window && Math.abs(k.x - g.x) < 30) twice = true;
            }
            if (!twice) keep.add(g);
        }
        if (keep.isEmpty()) return null;
        double sure = 0;
        StringBuilder t = new StringBuilder();
        for (Letter g : keep) { sure += g.sure; t.append(signs[g.sign]); }
        return sure / keep.size() < 0.5 || t.toString().trim().isEmpty() ? null : t.toString();
    }

    /** the page's lines; {@code times} gets the ms spent in det and in rec, and the number of rec runs */
    static List<String> read(int[] argb, int w, int h, Net det, Net rec, String[] signs, long[] times) throws Exception {
        long a = System.nanoTime();
        float[] p = det.run(detInput(argb, w, h));
        times[0] += (System.nanoTime() - a) / 1_000_000;
        List<String> lines = new ArrayList<>();
        for (double[] b : boxes(p, SIDE, SIDE)) {
            byte[] strip = crop(argb, w, h, b);
            long r = System.nanoTime();
            String t = line(strip, n -> { times[2]++; return rec.run(n); }, signs);
            times[1] += (System.nanoTime() - r) / 1_000_000;
            if (t != null) lines.add(t);
        }
        return lines;
    }

    /** how alike two readings are: 1 - (edits / the longer length) */
    static double alike(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int p = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int q = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1), p + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                p = q;
            }
        }
        int longer = Math.max(a.length(), b.length());
        return longer == 0 ? 1 : 1 - d[b.length()] / (double) longer;
    }
}
