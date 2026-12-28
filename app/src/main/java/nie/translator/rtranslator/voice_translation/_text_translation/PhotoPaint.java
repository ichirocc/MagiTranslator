package nie.translator.rtranslator.voice_translation._text_translation;

/**
 * How the words in a box of a photo are covered before their translation is drawn there (no Android class: tested on the
 * desk). The pixels are split into the background and the writing by their lightness; the background is the larger
 * share, so light writing on a dark screen works too. Dark writing is told from the paper right around it, so the shadow
 * of a hand or the phone across the box is no writing. The box is then painted with the background near each pixel (where
 * there is none, from the top and bottom edge at its column), so that shade and light across the paper stay. A ruled
 * line that crosses the box (writing along most of a pixel row or column) is kept.
 */
final class PhotoPaint {
    private PhotoPaint() {}

    /** a pixel row or column with this share of writing is a ruled line, not a letter */
    static final float RULE = 0.85f;
    /** the edge rows the background is taken from, as a share of the box height (at least 2 pixels) */
    private static final float EDGE = 0.2f;
    /** the background is taken from this many columns to each side */
    private static final int SPREAD = 4;
    /** a pixel this much lighter or darker than the background is not taken as background (the soft edge of a stroke) */
    private static final float BAND = 0.15f;
    /** this far from the background is something on the paper (for the room to the right) */
    private static final float MARKED = 0.25f;

    /** The colours of a box: its background, and its writing, as 0xAARRGGBB. */
    static final class Colours {
        final int paper, ink;

        Colours(int paper, int ink) {
            this.paper = paper;
            this.ink = ink;
        }

        /** the colour to draw the translation in: the writing's, unless it is too close to the background */
        int text() {
            return contrast(paper, ink) >= 3 ? ink : (lightness(paper) > 0.5f ? 0xFF000000 : 0xFFFFFFFF);
        }
    }

    /** The background and the writing of the pixels {@code px} (w x h, 0xAARRGGBB). */
    static Colours colours(int[] px, int w, int h) {
        boolean[] ink = ink(px, w, h);
        int paper = share(px, ink, false, 0.5f), middle = share(px, ink, true, 0.5f);
        //the soft edges of thin strokes are half paper: the full colour of the pen is further from it than the middle
        return new Colours(paper, share(px, ink, true, lightness(middle) < lightness(paper) ? 0.25f : 0.75f));
    }

    /** The pixels with the writing covered and ruled lines kept; {@code px} itself is not changed. */
    static int[] cover(int[] px, int w, int h) {
        int[] out = px.clone();
        if (w <= 0 || h <= 0) return out;
        boolean[] ink = ink(px, w, h);
        int paper = share(px, ink, false, 0.5f);
        boolean[] rule = rules(ink, w, h);
        int edge = Math.max(2, Math.round(EDGE * h));
        boolean[] away = new boolean[ink.length];   //the writing and the soft edges of its strokes
        float[] flat = darkWriting(px, w, h) ? flat(px, w, h) : null;
        float pl = lightness(paper);
        for (int i = 0; i < ink.length; i++) away[i] = ink[i] || (flat != null ? flat[i] < 1 - BAND : Math.abs(lightness(px[i]) - pl) > BAND);
        int[] top = edgeColours(px, away, w, h, 0, Math.min(h, edge), paper);
        int[] bottom = edgeColours(px, away, w, h, Math.max(0, h - edge), h, paper);
        int[] near = nearColours(px, away, w, h);
        for (int y = 0; y < h; y++) {
            float t = h == 1 ? 0 : (float) y / (h - 1);
            for (int x = 0; x < w; x++) if (!rule[y * w + x]) out[y * w + x] = near[y * w + x] != 0 ? near[y * w + x] : blend(top[x], bottom[x], t);
        }
        return out;
    }

    /** for each pixel the mean of the background around it; 0 where there is hardly any */
    private static int[] nearColours(int[] px, boolean[] skip, int w, int h) {
        int reach = reach(h);
        int[][] sum = new int[4][(w + 1) * (h + 1)];   //red, green, blue, how many: from the top left corner
        for (int y = 0; y < h; y++) {
            int[] row = new int[4];
            for (int x = 0; x < w; x++) {
                if (!skip[y * w + x]) {
                    int c = px[y * w + x];
                    row[0] += (c >> 16) & 255;
                    row[1] += (c >> 8) & 255;
                    row[2] += c & 255;
                    row[3]++;
                }
                for (int k = 0; k < 4; k++) sum[k][(y + 1) * (w + 1) + x + 1] = sum[k][y * (w + 1) + x + 1] + row[k];
            }
        }
        int[] out = new int[w * h];
        int[] v = new int[4];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int l = Math.max(0, x - reach), r = Math.min(w, x + reach + 1), t = Math.max(0, y - reach) * (w + 1), b = Math.min(h, y + reach + 1) * (w + 1);
            for (int k = 0; k < 4; k++) v[k] = sum[k][b + r] - sum[k][b + l] - sum[k][t + r] + sum[k][t + l];
            if (v[3] * 10 < (long) (r - l) * (b - t) / (w + 1)) continue;
            out[y * w + x] = 0xFF000000 | v[0] / v[3] << 16 | v[1] / v[3] << 8 | v[2] / v[3];
        }
        return out;
    }

    /**
     * How far the box may grow to the right: {@code px} (w x h) is the band of the photo from the left of the box to as far
     * as it could go, and {@code from} is where the words end. The room ends at the first column after them with anything
     * on it that is not {@code paper} (a ruled line, the next words); the answer is that column, or {@code w}.
     */
    static int room(int[] px, int w, int h, int from, int paper) {
        float pl = lightness(paper);
        for (int x = Math.max(0, from); x < w; x++) {
            int marked = 0;
            for (int y = 0; y < h; y++) if (Math.abs(lightness(px[y * w + x]) - pl) > MARKED) marked++;
            if (marked * 10 >= h) return x;   //a tenth of the column: a speck of dirt or noise is not enough
        }
        return w;
    }

    /** the pixels of ruled lines in the pixels {@code px} (w x h): rows and columns of writing, which {@link #cover} keeps */
    static boolean[] rules(int[] px, int w, int h) {
        return rules(ink(px, w, h), w, h);
    }

    private static boolean[] rules(boolean[] ink, int w, int h) {
        boolean[] rule = new boolean[ink.length];
        for (int y = 0; y < h; y++) {
            int n = 0;
            for (int x = 0; x < w; x++) if (ink[y * w + x]) n++;
            if (n >= RULE * w && w >= 8) for (int x = 0; x < w; x++) rule[y * w + x] = true;
        }
        for (int x = 0; x < w; x++) {
            int n = 0;
            for (int y = 0; y < h; y++) if (ink[y * w + x]) n++;
            if (n >= RULE * h && h >= 8) for (int y = 0; y < h; y++) rule[y * w + x] = true;
        }
        return rule;
    }

    /** half the width of the square the paper around a pixel is looked for in: wider than a stroke, narrow against a shadow */
    private static int reach(int h) {
        return Math.max(2, Math.min(30, Math.round(0.15f * h)));
    }

    /** as the eye sees it, 0 black to 1 white; a shadow takes the same share of it from the paper and from the ink */
    private static float grey(int c) {
        return (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255)) / 255;
    }

    /** Dark writing on light paper: in most pieces of the box the darkest is further from the middle than the lightest. */
    private static boolean darkWriting(int[] px, int w, int h) {
        double dark = 0, light = 0;
        int piece = Math.max(8, 2 * h);
        for (int from = 0; from < w; from += piece) {
            int to = Math.min(w, from + piece), n = 0;
            int[] count = new int[256];
            for (int y = 0; y < h; y++) for (int x = from; x < to; x++, n++) count[Math.round(grey(px[y * w + x]) * 255)]++;
            int middle = at(count, n, 0.5);
            dark += (middle - at(count, n, 0.02)) * (double) (to - from);
            light += (at(count, n, 0.98) - middle) * (double) (to - from);
        }
        return dark >= light;
    }

    private static int at(int[] count, int n, double share) {
        int v = 0;
        for (int seen = count[0]; v < 255 && seen < n * share; ) seen += count[++v];
        return v;
    }

    /** Each pixel against the paper right around it (1: paper): the dark strokes closed over by what is lighter beside them. */
    private static float[] flat(int[] px, int w, int h) {
        float[] g = new float[w * h];
        for (int i = 0; i < g.length; i++) g[i] = grey(px[i]);
        int r = reach(h);
        float[] paper = widest(widest(widest(widest(g, w, h, r, true, true), w, h, r, false, true), w, h, r, true, false), w, h, r, false, false);
        for (int i = 0; i < g.length; i++) g[i] = g[i] / Math.max(0.02f, paper[i]);
        return g;
    }

    /** the largest (or smallest) value up to {@code r} pixels away along the rows (or columns) */
    private static float[] widest(float[] v, int w, int h, int r, boolean along, boolean largest) {
        float[] out = new float[v.length];
        int lines = along ? h : w, n = along ? w : h, step = along ? 1 : w;
        int[] queue = new int[n];
        for (int k = 0; k < lines; k++) {
            int start = along ? k * w : k, head = 0, tail = 0;
            for (int i = 0; i < n + r; i++) {
                if (i < n) {
                    float a = v[start + i * step];
                    while (tail > head && (largest ? v[start + queue[tail - 1] * step] <= a : v[start + queue[tail - 1] * step] >= a)) tail--;
                    queue[tail++] = i;
                }
                if (i < r) continue;
                if (queue[head] < i - 2 * r) head++;
                out[start + (i - r) * step] = v[start + queue[head] * step];
            }
        }
        return out;
    }

    /** the writing: dark pixels against the paper around them, else those on the side of the lightness split that has fewer pixels */
    static boolean[] ink(int[] px, int w, int h) {
        int n = Math.min(px.length, w * h);
        boolean[] ink = new boolean[n];
        if (n == 0) return ink;
        float lo = 1, hi = 0;
        boolean onPaper = px.length >= w * h && darkWriting(px, w, h);
        float[] l = onPaper ? flat(px, w, h) : new float[n];
        for (int i = 0; i < n; i++) {
            if (!onPaper) l[i] = lightness(px[i]);
            lo = Math.min(lo, l[i]);
            hi = Math.max(hi, l[i]);
        }
        if (hi - lo < 0.12f) return ink;   //one colour: nothing written
        float split = (lo + hi) / 2;
        for (int round = 0; round < 8; round++) {   //two means of the lightness
            double a = 0, b = 0;
            int na = 0, nb = 0;
            for (float v : l) if (v < split) { a += v; na++; } else { b += v; nb++; }
            if (na == 0 || nb == 0) break;
            split = (float) ((a / na + b / nb) / 2);
        }
        int dark = 0;
        for (float v : l) if (v < split) dark++;
        boolean darkInk = onPaper || dark * 2 <= n;
        for (int i = 0; i < n; i++) ink[i] = darkInk ? l[i] < split : l[i] >= split;
        return ink;
    }

    /** for each column, the background of rows [from, to) near it; {@code fallback} where there is none */
    private static int[] edgeColours(int[] px, boolean[] skip, int w, int h, int from, int to, int fallback) {
        int[] out = new int[w];
        for (int x = 0; x < w; x++) {
            long r = 0, g = 0, b = 0;
            int n = 0;
            for (int y = from; y < to; y++) for (int dx = -SPREAD; dx <= SPREAD; dx++) {
                int xx = x + dx;
                if (xx < 0 || xx >= w || skip[y * w + xx]) continue;
                int c = px[y * w + xx];
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
                n++;
            }
            out[x] = n == 0 ? fallback : 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        }
        return out;
    }

    /** the value of each channel that this share of the pixels that are (or are not) writing do not exceed; 0.5: the median */
    private static int share(int[] px, boolean[] ink, boolean ofInk, float share) {
        int n = 0;
        for (int i = 0; i < ink.length; i++) if (ink[i] == ofInk) n++;
        if (n == 0) return ofInk ? 0xFF000000 : (ink.length == 0 ? 0xFFFFFFFF : px[0] | 0xFF000000);
        int[][] ch = new int[3][256];
        for (int i = 0; i < ink.length; i++) if (ink[i] == ofInk) {
            ch[0][(px[i] >> 16) & 255]++;
            ch[1][(px[i] >> 8) & 255]++;
            ch[2][px[i] & 255]++;
        }
        int out = 0xFF000000;
        for (int c = 0; c < 3; c++) {
            int seen = 0, v = 0;
            while (v < 255 && (seen += ch[c][v]) < n * share) v++;
            out |= v << (16 - 8 * c);
        }
        return out;
    }

    private static int blend(int a, int b, float t) {
        int out = 0xFF000000;
        for (int s = 0; s <= 16; s += 8) {
            float v = ((a >> s) & 255) * (1 - t) + ((b >> s) & 255) * t;
            out |= Math.round(v) << s;
        }
        return out;
    }

    /** relative lightness (WCAG), 0 black to 1 white */
    static float lightness(int c) {
        return 0.2126f * lin((c >> 16) & 255) + 0.7152f * lin((c >> 8) & 255) + 0.0722f * lin(c & 255);
    }

    private static float lin(int v) {
        float s = v / 255f;
        return s <= 0.04045f ? s / 12.92f : (float) Math.pow((s + 0.055f) / 1.055f, 2.4);
    }

    /** the contrast ratio of two colours (WCAG), 1 to 21 */
    static float contrast(int a, int b) {
        float x = lightness(a), y = lightness(b);
        return (Math.max(x, y) + 0.05f) / (Math.min(x, y) + 0.05f);
    }
}
