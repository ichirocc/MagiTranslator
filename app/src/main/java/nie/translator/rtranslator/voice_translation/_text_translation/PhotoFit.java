package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * How a translation is put into the place of the words it translates on a photo (no Android class: tested on the desk).
 * The translation keeps the height of the words it replaces when it fits on one line; otherwise it is made smaller, down to
 * {@link #SMALLEST} of that height; then it is wrapped onto more lines in the box; what still does not fit is cut with
 * "…" and marked, so that the reader knows to look at the text below the photo. The cells of one table column get one size.
 */
final class PhotoFit {
    private PhotoFit() {}

    /** the smallest size, as a share of the height of the words replaced: below it a translation is hard to read on a phone */
    static final float SMALLEST = 0.55f;
    /** lines of a wrapped translation are this many sizes apart */
    static final float LEADING = 1.15f;
    static final String CUT = "…";

    /** How wide a text is at a size (on the phone the Paint of the font; on the desk a simple rule). */
    interface Measure {
        float width(String text, float size);
    }

    /** The translation as it is drawn: its size, its lines from the top, and whether some of it was cut. */
    static final class Fit {
        final float size;
        final List<String> lines;
        final boolean cut;

        Fit(float size, List<String> lines, boolean cut) {
            this.size = size;
            this.lines = lines;
            this.cut = cut;
        }

        @Override
        public String toString() {
            return Math.round(size) + ":" + String.join("/", lines) + (cut ? " CUT" : "");
        }
    }

    /**
     * The translation {@code text} in a box {@code width} x {@code height}, where the original words were {@code wordHeight}
     * high. The largest size up to {@code wordHeight} that fits on one line; else the largest size down to
     * {@link #SMALLEST} that fits wrapped; else the smallest size, wrapped and cut.
     */
    static Fit fit(String text, float width, float height, float wordHeight, Measure m) {
        text = text.trim();
        float top = Math.min(wordHeight, height);
        float least = SMALLEST * wordHeight;
        if (text.isEmpty() || width <= 0 || height <= 0) return new Fit(top, Collections.<String>emptyList(), false);
        // one line: the width decides the size
        float one = Math.min(top, top * width / Math.max(1e-3f, m.width(text, top)));
        if (one >= least && m.width(text, one) <= width + 0.5f) return new Fit(one, Collections.singletonList(text), false);
        // more lines: the largest size at which the wrapped text is not taller than the box, in steps of 5%
        for (float size = top; size >= least - 1e-3f; size -= 0.05f * wordHeight) {
            List<String> lines = wrap(text, width, size, m);
            if (lines != null && tall(lines.size(), size) <= height + 0.5f) return new Fit(size, lines, false);
        }
        // cut: as many lines as the box holds at the smallest size, the last one ending in "…"
        int room = Math.max(1, (int) Math.floor((height / least - 1) / LEADING) + 1);
        List<String> lines = wrap(text, width, least, m);
        if (lines == null) lines = byChar(text, width, least, m);
        if (lines.size() <= room) return new Fit(least, lines, false);
        List<String> kept = new ArrayList<>(lines.subList(0, room));
        String last = kept.get(room - 1);
        while (!last.isEmpty() && m.width(last + CUT, least) > width) last = last.substring(0, last.length() - 1);
        kept.set(room - 1, last.trim() + CUT);
        return new Fit(least, kept, true);
    }

    /** the height of {@code n} lines at {@code size} */
    static float tall(int n, float size) {
        return n <= 0 ? 0 : size + (n - 1) * size * LEADING;
    }

    /**
     * The cells of one table column at one size: the smallest any of them needed (none is made larger), each fitted again
     * at that size. {@code fits} and {@code texts}, {@code widths}, {@code heights} go cell by cell.
     */
    static List<Fit> sameSize(List<String> texts, float[] widths, float[] heights, float wordHeight, Measure m) {
        List<Fit> fits = new ArrayList<>();
        float size = Float.MAX_VALUE;
        for (int i = 0; i < texts.size(); i++) {
            Fit f = fit(texts.get(i), widths[i], heights[i], wordHeight, m);
            fits.add(f);
            if (!f.lines.isEmpty()) size = Math.min(size, f.size);
        }
        if (size == Float.MAX_VALUE) return fits;
        List<Fit> out = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            Fit f = fits.get(i);
            if (f.lines.isEmpty() || f.size <= size + 1e-3f) {
                out.add(f);
                continue;
            }
            List<String> lines = m.width(texts.get(i).trim(), size) <= widths[i] + 0.5f ? Collections.singletonList(texts.get(i).trim()) : wrap(texts.get(i).trim(), widths[i], size, m);
            out.add(lines != null && tall(lines.size(), size) <= heights[i] + 0.5f ? new Fit(size, lines, false) : f);
        }
        return out;
    }

    /**
     * The text in lines no wider than {@code width}: broken at spaces when the text has them (Nepali, Vietnamese,
     * English), else between characters (Japanese). Null when a word alone is wider than the box.
     */
    static List<String> wrap(String text, float width, float size, Measure m) {
        if (text.indexOf(' ') < 0) return byChar(text, width, size, m);
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" +")) {
            if (word.isEmpty()) continue;
            if (m.width(word, size) > width + 0.5f) return null;
            String tried = cur.length() == 0 ? word : cur + " " + word;
            if (m.width(tried, size) <= width + 0.5f) {
                cur.setLength(0);
                cur.append(tried);
            } else {
                lines.add(cur.toString());
                cur.setLength(0);
                cur.append(word);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private static List<String> byChar(String text, float width, float size, Measure m) {
        List<String> lines = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int to = from + 1;
            while (to < text.length() && m.width(text.substring(from, to + 1), size) <= width + 0.5f) to++;
            //a closing mark is not put at the start of a line
            if (to < text.length() && "、。）」』，．,.)".indexOf(text.charAt(to)) >= 0 && to - from > 1) to--;
            lines.add(text.substring(from, to).trim());
            from = to;
        }
        return lines;
    }
}
