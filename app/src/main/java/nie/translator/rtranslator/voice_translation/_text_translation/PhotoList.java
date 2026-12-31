package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * The translations that have no place on the photo, as a numbered list under it (no Android class: tested on the desk).
 * A translation is never made smaller than can be read and never shown cut: a number stands at its words, and the list
 * holds the whole of it. A sentence that the edge of the photo cuts goes there too, with a note: in Japanese the
 * "not" stands at the end, so what is missing may turn the meaning around.
 */
final class PhotoList {
    private PhotoList() {}

    static final String KEY = "photoList";
    /** the letters of the list, as a share of the width of the photo: about 38 pixels on a phone 1080 wide */
    static final float SIZE = 0.035f;
    /**
     * The list is not higher than this share of the photo. Up to about 0.6 the photo keeps the width of the screen; a page
     * of a care record needs more, and a smaller picture (two fingers enlarge it) is better than words left in Japanese.
     */
    static final float HIGHEST = 1.5f;
    /** words that end closer to the edge of the photo than this share of their height are taken for cut */
    private static final float AT_EDGE = 0.3f;

    /** One translation of the list: its number and its lines. */
    static final class Entry {
        final int number;
        final List<String> lines;

        Entry(int number, List<String> lines) {
            this.number = number;
            this.lines = lines;
        }
    }

    /**
     * The entries in lines no wider than {@code width}, numbered from 1 in the order given. Whole entries only: when the
     * next one would make the list higher than {@code height}, it and those after it are left out (they get no number,
     * only the frame, and are in the text below as before).
     */
    static List<Entry> entries(List<String> texts, float width, float height, float size, PhotoFit.Measure m) {
        List<Entry> out = new ArrayList<>();
        float used = 0;
        for (String t : texts) {
            List<String> lines = PhotoFit.wrap(t.trim().replace("\r\n", "\n").replace('\r', '\n'), width, size, m);
            if (lines == null || lines.isEmpty()) break;
            float tall = tall(lines.size(), size);
            if (used + tall > height + 0.5f) break;
            used += tall;
            out.add(new Entry(out.size() + 1, lines));
        }
        return out;
    }

    /** the height of an entry of {@code n} lines with the space after it */
    static float tall(int n, float size) {
        return PhotoFit.tall(n, size) + 0.7f * size;
    }

    /** The edge of a photo {@code width} x {@code height} cuts these words (corners as {@code PhotoMarks.Row.corners}): they start or end at it. */
    static boolean cutByEdge(float[] corners, float wordHeight, float width, float height) {
        float near = AT_EDGE * wordHeight;
        return outside(corners[0], corners[1], corners[6], corners[7], corners[2] - corners[0], corners[3] - corners[1], near, width, height)
                || outside(corners[2], corners[3], corners[4], corners[5], corners[0] - corners[2], corners[1] - corners[3], near, width, height);
    }

    /** The end of the line between two corners is at the edge that the line runs towards; {@code inX}, {@code inY} point back into the line. */
    private static boolean outside(float x1, float y1, float x2, float y2, float inX, float inY, float near, float width, float height) {
        float x = (x1 + x2) / 2, y = (y1 + y2) / 2;
        if (Math.abs(inX) >= Math.abs(inY)) return inX > 0 ? x < near : x > width - near;
        return inY > 0 ? y < near : y > height - near;
    }
}
