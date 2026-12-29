package nie.translator.rtranslator.voice_translation._text_translation;

/**
 * magi.446: the light on the paper, taken out of the photo (no Android class: tested on the desk). The shadow of a hand
 * or of the phone, a lamp from the side: the brightness of the paper is measured in small cells, smoothed, and every
 * pixel is divided by it. Rows go in one after the other, so that the whole photo is never held twice.
 */
final class PhotoLight {
    static final int CELL = 32;
    private static final float PAPER = 245f, LEAST = 24f;
    private final int width, across, down;
    private float[][] paper;   //for each channel, across * down

    PhotoLight(int width, int height) {
        this.width = width;
        across = (width + CELL - 1) / CELL;
        down = (height + CELL - 1) / CELL;
        paper = new float[3][across * down];
    }

    /** One row of cells: {@code rows} (up to CELL) rows of pixels. */
    void measure(int[] pixels, int rows, int cellRow) {
        int[] count = new int[256];
        for (int cx = 0; cx < across; cx++) for (int c = 0; c < 3; c++) {
            java.util.Arrays.fill(count, 0);
            int n = 0;
            for (int y = 0; y < rows; y += 2) for (int x = cx * CELL; x < Math.min(width, (cx + 1) * CELL); x += 2) {
                count[pixels[y * width + x] >> (16 - 8 * c) & 255]++;
                n++;
            }
            int v = 255, sum = 0;
            while (v > 0 && (sum += count[v]) < n * 0.15f) v--;
            paper[c][cellRow * across + cx] = v;
        }
    }

    /** Writing darkens a cell: the brightest neighbour counts; then smooth, or the cells would be seen. */
    void smooth() {
        float[][] out = new float[3][];
        for (int c = 0; c < 3; c++) out[c] = around(around(paper[c], true), false);
        paper = out;
    }

    private float[] around(float[] in, boolean most) {
        float[] out = new float[in.length];
        for (int y = 0; y < down; y++) for (int x = 0; x < across; x++) {
            float max = 0, sum = 0;
            int n = 0;
            for (int j = Math.max(0, y - 1); j <= Math.min(down - 1, y + 1); j++) for (int i = Math.max(0, x - 1); i <= Math.min(across - 1, x + 1); i++) {
                max = Math.max(max, in[j * across + i]);
                sum += in[j * across + i];
                n++;
            }
            out[y * across + x] = most ? max : sum / n;
        }
        return out;
    }

    /** So many of these pixels are written in red, or lie on red. */
    static int red(int[] pixels, int n) {
        int red = 0;
        for (int i = 0; i < n; i++) {
            int p = pixels[i];
            if ((p >> 16 & 255) - Math.max(p >> 8 & 255, p & 255) > 60) red++;
        }
        return red;
    }

    /** Red writing becomes as dark as black: only what green and blue show is kept, as grey. */
    static void darkenRed(int[] pixels, int n) {
        for (int i = 0; i < n; i++) {
            int v = ((pixels[i] >> 8 & 255) + (pixels[i] & 255)) / 2;
            pixels[i] = 0xFF000000 | v << 16 | v << 8 | v;
        }
    }

    /** Lights {@code rows} rows of pixels evenly, the first of them being row {@code top} of the photo. */
    void even(int[] pixels, int rows, int top) {
        for (int y = 0; y < rows; y++) {
            float gy = Math.max(0, Math.min(down - 1, (top + y + 0.5f) / CELL - 0.5f));
            int y0 = (int) gy, y1 = Math.min(down - 1, y0 + 1);
            float fy = gy - y0;
            for (int x = 0; x < width; x++) {
                float gx = Math.max(0, Math.min(across - 1, (x + 0.5f) / CELL - 0.5f));
                int x0 = (int) gx, x1 = Math.min(across - 1, x0 + 1), at = y * width + x, p = pixels[at], out = 0xFF;
                float fx = gx - x0;
                for (int c = 0; c < 3; c++) {
                    float[] g = paper[c];
                    float light = (g[y0 * across + x0] * (1 - fx) + g[y0 * across + x1] * fx) * (1 - fy) + (g[y1 * across + x0] * (1 - fx) + g[y1 * across + x1] * fx) * fy;
                    out = out << 8 | Math.min(255, Math.round((p >> (16 - 8 * c) & 255) / Math.max(LEAST, light) * PAPER));
                }
                pixels[at] = out;
            }
        }
    }
}
