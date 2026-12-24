package nie.translator.rtranslator.voice_translation._text_translation;

/**
 * A line of words on a photo as an upright strip, also when the photo is a little tilted (no Android class: tested on the
 * desk). The strip runs along the line from its start, a margin around it; {@link PhotoPaint} covers the words in the
 * upright strip and the strip is put back on the photo; the lines above and below, and ruled lines, keep their own
 * pixels. The translation is drawn turned by {@link #degrees()}.
 */
final class PhotoStrip {
    /** the top left corner of the strip on the photo, and the direction of the line (a unit vector) */
    final float ox, oy, ux, uy;
    /** the size of the strip in pixels: along the line, and across it */
    final int w, h;

    PhotoStrip(float ox, float oy, float ux, float uy, int w, int h) {
        this.ox = ox;
        this.oy = oy;
        this.ux = ux;
        this.uy = uy;
        this.w = Math.max(0, w);
        this.h = Math.max(0, h);
    }

    /**
     * The strip of a line whose corners are {@code c} (x0, y0 ... x3, y3, clockwise from the start of the line: start top,
     * end top, end bottom, start bottom), {@code margin} pixels around it and {@code extra} pixels longer at its end.
     */
    static PhotoStrip of(float[] c, float margin, float extra) {
        float dx = c[2] - c[0], dy = c[3] - c[1];
        float len = (float) Math.hypot(dx, dy);
        float ux = len < 1e-3f ? 1 : dx / len, uy = len < 1e-3f ? 0 : dy / len;
        //across the line: the start side and the end side, the taller of the two
        float tall = Math.max(Math.abs(-(c[6] - c[0]) * uy + (c[7] - c[1]) * ux), Math.abs(-(c[4] - c[2]) * uy + (c[5] - c[3]) * ux));
        float ox = c[0] - ux * margin + uy * margin, oy = c[1] - uy * margin - ux * margin;
        return new PhotoStrip(ox, oy, ux, uy, Math.round(len + 2 * margin + extra), Math.round(tall + 2 * margin));
    }

    /** the corners of an upright box, clockwise from the top left */
    static float[] corners(float left, float top, float right, float bottom) {
        return new float[]{left, top, right, top, right, bottom, left, bottom};
    }

    /** the same strip, {@code w} long */
    PhotoStrip length(int w) {
        return new PhotoStrip(ox, oy, ux, uy, w, h);
    }

    /** the turn of the line in degrees, clockwise (as Canvas.rotate) */
    float degrees() {
        return (float) Math.toDegrees(Math.atan2(uy, ux));
    }

    /** where the point {@code i} along and {@code j} across the strip is on the photo */
    float x(float i, float j) {
        return ox + i * ux - j * uy;
    }

    float y(float i, float j) {
        return oy + i * uy + j * ux;
    }

    /** the part of the photo ({@code iw} x {@code ih}) the strip lies on: left, top, right, bottom (right and bottom not in it) */
    int[] bounds(int iw, int ih) {
        float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
        for (int k = 0; k < 4; k++) {
            float i = (k == 1 || k == 2) ? w : 0, j = k >= 2 ? h : 0;
            l = Math.min(l, x(i, j));
            r = Math.max(r, x(i, j));
            t = Math.min(t, y(i, j));
            b = Math.max(b, y(i, j));
        }
        return new int[]{clamp((int) Math.floor(l), iw), clamp((int) Math.floor(t), ih), clamp((int) Math.ceil(r) + 1, iw), clamp((int) Math.ceil(b) + 1, ih)};
    }

    /** the strip's pixels, taken from {@code part}, the pixels of the photo within {@code bounds} */
    int[] sample(int[] part, int[] bounds) {
        int pw = bounds[2] - bounds[0], ph = bounds[3] - bounds[1];
        int[] out = new int[w * h];
        if (pw <= 0 || ph <= 0) return out;
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int x = clamp((int) Math.floor(x(i + 0.5f, j + 0.5f)) - bounds[0], pw - 1);
            int y = clamp((int) Math.floor(y(i + 0.5f, j + 0.5f)) - bounds[1], ph - 1);
            out[j * w + i] = part[y * pw + x];
        }
        return out;
    }

    /** the strip pixel a photo pixel lies in, or -1 outside the strip */
    int at(int x, int y) {
        float dx = x + 0.5f - ox, dy = y + 0.5f - oy;
        int i = (int) Math.floor(dx * ux + dy * uy), j = (int) Math.floor(-dx * uy + dy * ux);
        return i < 0 || j < 0 || i >= w || j >= h ? -1 : j * w + i;
    }

    /**
     * Puts the covered strip {@code after} back on {@code part} (the photo within {@code bounds}); the pixels of ruled
     * lines ({@code keep}, as {@link PhotoPaint#rules}) and everything outside the strip keep their own value.
     */
    void putBack(int[] part, int[] bounds, int[] after, boolean[] keep) {
        int pw = bounds[2] - bounds[0];
        for (int y = bounds[1]; y < bounds[3]; y++) for (int x = bounds[0]; x < bounds[2]; x++) {
            int k = at(x, y);
            if (k >= 0 && !keep[k]) part[(y - bounds[1]) * pw + x - bounds[0]] = after[k];
        }
    }

    /** copies onto {@code part} the pixels of {@code from} (both the photo within {@code bounds}) that lie in the strip */
    void copyInside(int[] from, int[] part, int[] bounds) {
        int pw = bounds[2] - bounds[0];
        for (int y = bounds[1]; y < bounds[3]; y++) for (int x = bounds[0]; x < bounds[2]; x++) {
            if (at(x, y) < 0) continue;
            int k = (y - bounds[1]) * pw + x - bounds[0];
            part[k] = from[k];
        }
    }

    /**
     * How far beyond {@code from} (along the line, from the strip's start) the strip may grow before it leaves a photo
     * {@code iw} x {@code ih}.
     */
    float roomInPhoto(float from, int iw, int ih) {
        float best = Float.MAX_VALUE;
        for (float j : new float[]{0, h}) {
            float sx = x(from, j), sy = y(from, j);
            if (ux > 1e-6f) best = Math.min(best, (iw - sx) / ux);
            if (ux < -1e-6f) best = Math.min(best, -sx / ux);
            if (uy > 1e-6f) best = Math.min(best, (ih - sy) / uy);
            if (uy < -1e-6f) best = Math.min(best, -sy / uy);
        }
        return Math.max(0, best == Float.MAX_VALUE ? 0 : best);
    }

    /** how far along the line, from the strip's start, the point (x, y) is; and how far across */
    float along(float x, float y) {
        return (x - ox) * ux + (y - oy) * uy;
    }

    float across(float x, float y) {
        return -(x - ox) * uy + (y - oy) * ux;
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }
}
