package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.445: what the writer took back (no Android class: tested on the desk). A word crossed out with two lines or
 * blacked out must not be translated, nor one a proofreader crossed out with a single red line. A marker, an underline
 * or a ruled line takes nothing back. The input is one line of writing cut out of the photo and laid level, HEIGHT
 * pixels high, the reading direction to the right (also for vertical writing).
 */
final class PhotoInk {
    static final int HEIGHT = 64;
    /** a stroke this long, in heights of the line, is no part of a character: writing has gaps between characters */
    private static final double LONG = 1.0;
    /** one dark line through the writing is found only when it is this long, and only asked about: a character has long strokes too */
    private static final double LONG_SINGLE = 1.6;

    /** of two lines through the writing the longer one counts this far beyond the shorter, in heights of the line */
    private static final double BEYOND = 0.15;
    /** crossed out writing has paper between its strokes: with more ink than this it may be white writing on a dark box */
    private static final double FILLED = 0.55;

    private PhotoInk() {}

    /** From {@code from} to {@code to} (pixels along the line) the writing was taken back. */
    static final class Span {
        final int from, to;
        /** blacked out, not crossed out */
        final boolean black;
        /** perhaps crossed out: one dark line only (or a long stroke of the writing), or mostly ink (or white writing on a dark box) */
        boolean unsure = false;

        Span(int from, int to, boolean black) {
            this.from = from;
            this.to = to;
            this.black = black;
        }

        boolean covers(double x) {
            return x >= from && x <= to;
        }
    }

    /** One straight stroke along the line. */
    private static final class Stroke {
        final int from, to;
        final double y, slope;   //the height at x = 0

        Stroke(int from, int to, double y, double slope) {
            this.from = from;
            this.to = to;
            this.y = y;
            this.slope = slope;
        }

        double at(double x) {
            return y + slope * x;
        }
    }

    /** @param rgb the strip, 0xRRGGBB (what is above is ignored), row by row */
    static List<Span> takenBack(int[] rgb, int width) {
        List<Span> out = new ArrayList<>();
        if (width < HEIGHT / 2 || rgb.length < width * HEIGHT) return out;
        int[] gray = new int[width * HEIGHT];
        boolean[] red = new boolean[gray.length];
        if (chalk(rgb, gray.length)) {
            rgb = rgb.clone();
            for (int i = 0; i < gray.length; i++) rgb[i] = ~rgb[i];
        }
        double pr = bright(rgb, gray.length, 16), pg = bright(rgb, gray.length, 8), pb = bright(rgb, gray.length, 0);
        for (int i = 0; i < gray.length; i++) {
            //against the colour of the paper: under a lamp it is yellow
            double r = Math.min(1, (rgb[i] >> 16 & 255) / pr), g = Math.min(1, (rgb[i] >> 8 & 255) / pg), b = Math.min(1, (rgb[i] & 255) / pb);
            double light = r * 0.299 + g * 0.587 + b * 0.114;
            //coloured but light: a marker laid over the writing, not ink
            boolean marker = light > 0.6 && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 0.12;
            gray[i] = marker ? 255 : (int) Math.round(light * 255);
            red[i] = !marker && r - g > 0.2 && r - b > 0.15;
        }
        if (percentile(gray, 0.8) - percentile(gray, 0.02) < 70) return out;   //hardly to be seen: what looks like a line may be the paper
        boolean[] ink = ink(gray, width);
        for (int i = 0; i < red.length; i++) red[i] &= ink[i];
        List<Span> black = blackedOut(ink, width);
        out.addAll(black);
        for (Span s : crossedOut(ink, red, gray, width)) {
            boolean known = false;
            for (Span b : black) known |= b.from <= s.from && b.to >= s.to;
            if (!known) out.add(s);
        }
        return out;
    }

    /** Light writing on a dark ground: a blackboard. The strip is mostly ground, the writing is far from it. */
    private static boolean chalk(int[] rgb, int n) {
        int[] light = new int[n];
        for (int i = 0; i < n; i++) light[i] = ((rgb[i] >> 16 & 255) * 299 + (rgb[i] >> 8 & 255) * 587 + (rgb[i] & 255) * 114) / 1000;
        int middle = percentile(light, 0.5);
        return middle < 128 && percentile(light, 0.98) - middle > 1.5 * (middle - percentile(light, 0.02));
    }

    private static int percentile(int[] values, double part) {
        int[] count = new int[256];
        for (int v : values) count[Math.max(0, Math.min(255, v))]++;
        int v = 0, sum = count[0];
        while (v < 255 && sum < values.length * part) sum += count[++v];
        return v;
    }

    /** The paper in one colour channel: brighter than four fifths of the strip. */
    private static double bright(int[] rgb, int n, int shift) {
        int[] count = new int[256];
        for (int i = 0; i < n; i++) count[rgb[i] >> shift & 255]++;
        int v = 255, sum = 0;
        while (v > 1 && (sum += count[v]) < n / 5) v--;
        return v;
    }

    /** Darker than the paper around it: the paper's own light changes along the line (a shadow, a wrinkle). */
    private static boolean[] ink(int[] gray, int width) {
        boolean[] ink = new boolean[width * HEIGHT];
        int block = HEIGHT, blocks = (width + block - 1) / block;
        double[] paper = new double[blocks];
        int darkest = 255;
        for (int b = 0; b < blocks; b++) {
            int[] count = new int[256];
            int n = 0;
            //a neighbour on each side: a blacked out block has no paper of its own
            for (int x = Math.max(0, (b - 1) * block); x < Math.min(width, (b + 2) * block); x++) for (int y = 0; y < HEIGHT; y++) {
                count[Math.max(0, Math.min(255, gray[y * width + x]))]++;
                n++;
            }
            int sum = 0, v = 255;
            while (v > 0 && (sum += count[v]) < n / 5) v--;
            paper[b] = v;
            sum = 0;
            v = 0;
            while (v < 255 && (sum += count[v]) < Math.max(1, n / 100)) v++;
            darkest = Math.min(darkest, v);
        }
        for (int x = 0; x < width; x++) {
            double limit = paper[x / block] - Math.max(25, (paper[x / block] - darkest) * 0.4);
            for (int y = 0; y < HEIGHT; y++) ink[y * width + x] = gray[y * width + x] < limit;
        }
        return ink;
    }

    /** Columns that are ink nearly from top to bottom, for longer than any stroke is thick. */
    private static List<Span> blackedOut(boolean[] ink, int width) {
        List<Span> out = new ArrayList<>();
        int top = HEIGHT / 5, bottom = HEIGHT * 4 / 5, start = -1, misses = 0;
        for (int x = 0; x <= width; x++) {
            int dark = 0;
            if (x < width) for (int y = top; y < bottom; y++) if (ink[y * width + x]) dark++;
            boolean full = dark >= (bottom - top) * 0.9;
            if (full) {
                if (start < 0) start = x;
                misses = 0;
            } else if (start >= 0 && (++misses > 3 || x >= width)) {
                int end = x - misses;
                if (end - start >= HEIGHT * 0.65) out.add(new Span(start, end, true));
                start = -1;
                misses = 0;
            }
        }
        return out;
    }

    /** Long straight strokes in the band where the characters are. */
    private static List<Stroke> strokes(boolean[] ink, int width) {
        List<Stroke> strokes = new ArrayList<>();
        int shortest = (int) Math.ceil(HEIGHT * LONG);
        boolean[] near = new boolean[(HEIGHT + 2) * width];   //a row is hit by the ink of its neighbours too
        for (int i = 0; i < ink.length; i++) if (ink[i]) near[i] = near[i + width] = near[i + 2 * width] = true;
        for (int s = -5; s <= 5; s++) {
            double slope = s * 0.02;
            for (int y0 = -(int) (HEIGHT * 0.2); y0 < HEIGHT * 1.2; y0++) {
                //rows are followed in pieces of the line, so that a slanted stroke is found anywhere along it
                for (int origin = 0; origin < width; origin += HEIGHT * 2) {
                    int from = -1, last = -1;
                    int end = Math.min(width, origin + HEIGHT * 8);
                    for (int x = origin; x <= end; x++) {
                        if (from < 0) {   //no long stroke starts before a gap that lies within its length
                            if (x + shortest >= end) break;
                            int gap = 0, j = x + shortest;
                            for (; j >= x && gap < 3; j--) gap = near(near, width, y0 + slope * (j - origin), j) ? 0 : gap + 1;
                            if (gap == 3) { x = j + 3; continue; }
                        }
                        boolean hit = x < end && near(near, width, y0 + slope * (x - origin), x);
                        if (hit) {
                            if (from < 0) from = x;
                            last = x;
                        } else if (from >= 0 && (x - last > 2 || x == end)) {
                            if (last - from >= HEIGHT * LONG) {
                                Stroke k = new Stroke(from, last, y0 - slope * origin, slope);
                                double middle = k.at((from + last) / 2.0);
                                if (middle > HEIGHT * 0.2 && middle < HEIGHT * 0.85) strokes.add(k);
                            }
                            from = -1;
                        }
                    }
                }
            }
        }
        strokes.sort((a, b) -> (b.to - b.from) - (a.to - a.from));
        return strokes.size() > 400 ? strokes.subList(0, 400) : strokes;
    }

    private static boolean near(boolean[] near, int width, double at, int x) {
        int y = (int) Math.round(at) + 1;
        return y >= 0 && y < HEIGHT + 2 && near[y * width + x];
    }

    /** How dark the stroke is, 0 to 255: the lines printed on the paper of a notebook are lighter than the pen. */
    private static double dark(int[] gray, int width, Stroke k) {
        double sum = 0;
        for (int x = k.from; x <= k.to; x++) {
            int y = (int) Math.round(k.at(x)), least = 255;
            for (int d = -1; d <= 1; d++) if (y + d >= 0 && y + d < HEIGHT) least = Math.min(least, gray[(y + d) * width + x]);
            sum += 255 - least;
        }
        return sum / (k.to - k.from + 1);
    }

    /** Writing sticks out both above and below: the strokes go through it. Under a line (underlined, ruled) there is nothing. */
    private static boolean through(boolean[] ink, boolean[] without, int width, Stroke a, Stroke b, int from, int to) {
        int above = 0, below = 0;
        for (int x = from; x <= to; x++) {
            int high = (int) (Math.min(a.at(x), b.at(x)) - HEIGHT * 0.07), low = (int) (Math.max(a.at(x), b.at(x)) + HEIGHT * 0.07);
            boolean up = false, down = false;
            for (int y = 0; y < HEIGHT; y++) {
                if (!ink[y * width + x] || without != null && without[y * width + x]) continue;
                up |= y < high;
                down |= y > low;
            }
            if (up) above++;
            if (down) below++;
        }
        int length = to - from + 1;
        return above >= length * 0.15 && below >= length * 0.1;
    }

    /** Two strokes one above the other, both going through the characters; one is enough when it is red and they are not. */
    private static List<Span> crossedOut(boolean[] ink, boolean[] red, int[] gray, int width) {
        List<Stroke> strokes = new ArrayList<>();
        int[] count = new int[256];
        int inked = 0;
        for (int i = 0; i < ink.length; i++) if (ink[i]) { count[Math.max(0, Math.min(255, gray[i]))]++; inked++; }
        int pen = 0, sum = 0;   //the middle of the ink
        while (pen < 255 && (sum += count[pen]) < inked / 2) pen++;
        for (Stroke k : strokes(ink, width)) if (dark(gray, width, k) >= (255 - pen) * 0.95) strokes.add(k);
        boolean[] taken = new boolean[width];
        for (Stroke k : strokes(red, width)) {
            if (k.at((k.from + k.to) / 2.0) > HEIGHT * 0.72) continue;   //a red underline
            if (through(ink, red, width, k, k, k.from, k.to)) for (int x = k.from; x <= k.to; x++) taken[x] = true;
        }
        for (int i = 0; i < strokes.size(); i++) for (int j = i + 1; j < strokes.size(); j++) {
            Stroke a = strokes.get(i), b = strokes.get(j);
            int from = Math.max(a.from, b.from), to = Math.min(a.to, b.to);
            if (to - from < HEIGHT * LONG * 0.8) continue;
            double apart = Math.abs(a.at((from + to) / 2.0) - b.at((from + to) / 2.0));
            if (apart < HEIGHT * 0.09 || apart > HEIGHT * 0.45) continue;
            if (Math.abs(a.at(from) - b.at(from)) < HEIGHT * 0.06 || Math.abs(a.at(to) - b.at(to)) < HEIGHT * 0.06) continue;
            int between = 0;   //paper between the two: not one thick stroke
            for (int x = from; x <= to; x++) {
                int m = (int) Math.round((a.at(x) + b.at(x)) / 2);
                if (m >= 0 && m < HEIGHT && ink[m * width + x]) between++;
            }
            if (between > (to - from + 1) * 0.55 || !through(ink, null, width, a, b, from, to)) continue;
            //one of the two may go on into a stroke of the character beside it: hardly further than both reach
            int more = (int) (HEIGHT * BEYOND);
            for (int x = Math.max(Math.min(a.from, b.from), from - more); x <= Math.min(Math.max(a.to, b.to), to + more); x++) taken[x] = true;
        }
        List<Span> out = spans(taken, width);
        for (Span s : out) s.unsure = filled(ink, width, s);
        boolean[] single = new boolean[width];
        for (Stroke k : strokes) {
            double middle = k.at((k.from + k.to) / 2.0) / HEIGHT;
            if (k.to - k.from < HEIGHT * LONG_SINGLE || middle < 0.28 || middle > 0.72 || !through(ink, null, width, k, k, k.from, k.to)) continue;
            for (int x = k.from; x <= k.to; x++) single[x] = true;
        }
        for (Span s : spans(single, width)) {
            boolean known = false;
            for (int x = s.from; x <= s.to; x++) known |= taken[x];
            s.unsure = true;
            if (!known) out.add(s);
        }
        return out;
    }

    /** Mostly ink: perhaps a heading in white on a dark box, whose edges look like two lines. It is not left out unasked. */
    private static boolean filled(boolean[] ink, int width, Span s) {
        int n = 0;
        for (int y = HEIGHT / 5; y < HEIGHT * 4 / 5; y++) for (int x = s.from; x <= s.to; x++) if (ink[y * width + x]) n++;
        return n > (s.to - s.from + 1) * (HEIGHT * 4 / 5 - HEIGHT / 5) * FILLED;
    }

    private static List<Span> spans(boolean[] taken, int width) {
        List<Span> out = new ArrayList<>();
        int start = -1;
        for (int x = 0; x <= width; x++) {
            if (x < width && taken[x]) {
                if (start < 0) start = x;
            } else if (start >= 0) {
                out.add(new Span(start, x - 1, false));
                start = -1;
            }
        }
        return out;
    }
}
