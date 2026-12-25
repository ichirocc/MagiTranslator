package nie.translator.rtranslator.tools.gui;

/**
 * Where a picture lies in its view while two fingers enlarge it and one moves it: whole and in the middle at first, never
 * smaller than that, and never with an empty edge while it is wider or higher than the view. No Android class: tested on
 * the desk (ZoomPlaceTest).
 */
public final class ZoomPlace {
    /** how many times larger than the whole picture in the view it can become */
    public static final float LARGEST = 8;

    private float viewW, viewH, pictureW, pictureH;
    private float zoom = 1, left, top;

    /** The sizes in pixels. The same sizes again keep the enlargement: the other picture of the same photo is shown. */
    public void sizes(float viewW, float viewH, float pictureW, float pictureH) {
        if (viewW == this.viewW && viewH == this.viewH && pictureW == this.pictureW && pictureH == this.pictureH) return;
        this.viewW = viewW;
        this.viewH = viewH;
        this.pictureW = pictureW;
        this.pictureH = pictureH;
        zoom = 1;
        left = top = 0;
        keepInside();
    }

    /** @param x,y the point between the fingers: what is under it stays under it */
    public void zoom(float times, float x, float y) {
        if (!(times > 0) || Float.isInfinite(times)) return;
        float next = Math.max(1, Math.min(LARGEST, zoom * times)), by = next / zoom;
        left = x - (x - left) * by;
        top = y - (y - top) * by;
        zoom = next;
        keepInside();
    }

    public void move(float dx, float dy) {
        left += dx;
        top += dy;
        keepInside();
    }

    /** view pixels for one pixel of the picture */
    public float scale() {
        return pictureW <= 0 || pictureH <= 0 ? 1 : zoom * Math.min(viewW / pictureW, viewH / pictureH);
    }

    public float left() { return left; }

    public float top() { return top; }

    private void keepInside() {
        left = inside(left, pictureW * scale(), viewW);
        top = inside(top, pictureH * scale(), viewH);
    }

    private static float inside(float at, float size, float room) {
        return size <= room ? (room - size) / 2 : Math.max(room - size, Math.min(0, at));
    }
}
