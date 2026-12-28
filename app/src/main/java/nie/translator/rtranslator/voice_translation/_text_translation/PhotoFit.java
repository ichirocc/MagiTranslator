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
     * {@link #SMALLEST} that fits wrapped; else it does not fit: marked as cut, with the lines the box would hold at the
     * smallest size, the last ending in "…" (never inside a number or a letter made of several characters). A translation
     * that does not fit is not drawn on the photo ({@link PhotoDraw}), so a cut "do not ..." never reads as "do ...".
     */
    static Fit fit(String text, float width, float height, float wordHeight, Measure m) {
        text = text.trim().replace("\r\n", "\n").replace('\r', '\n');
        float top = Math.min(wordHeight, height);
        float least = SMALLEST * wordHeight;
        if (text.isEmpty() || width <= 0 || height <= 0) return new Fit(top, Collections.<String>emptyList(), false);
        // one line: the width decides the size
        if (top >= least - 1e-3f && text.indexOf('\n') < 0) {
            float one = Math.min(top, top * width / Math.max(1e-3f, m.width(text, top)));
            if (one >= least - 1e-3f && m.width(text, one) <= width + 0.5f) return new Fit(one, Collections.singletonList(text), false);
        }
        // more lines: the largest size at which the wrapped text is not taller than the box, in steps of 5%
        for (float size = top; size >= least - 1e-3f; size -= 0.05f * wordHeight) {
            List<String> lines = wrap(text, width, size, m);
            if (lines != null && tall(lines.size(), size) <= height + 0.5f) return new Fit(size, lines, false);
        }
        // does not fit: as many lines as the box holds at the smallest size, the last one ending in "…"
        int room = height + 0.5f < least ? 0 : (int) Math.floor((height + 0.5f - least) / (least * LEADING)) + 1;
        List<String> lines = loose(text, width, least, m);
        List<String> kept = new ArrayList<>(lines.subList(0, Math.min(room, lines.size())));
        if (kept.isEmpty()) return new Fit(least, Collections.singletonList(CUT), true);
        List<String> last = pieces(kept.get(kept.size() - 1));
        while (!last.isEmpty() && m.width(String.join("", last).trim() + CUT, least) > width + 0.5f) last.remove(last.size() - 1);
        kept.set(kept.size() - 1, String.join("", last).trim() + CUT);
        return new Fit(least, kept, true);
    }

    /** the height of {@code n} lines at {@code size} */
    static float tall(int n, float size) {
        return n <= 0 ? 0 : size + (n - 1) * size * LEADING;
    }

    /**
     * The cells of one table column at one size: the smallest any of them needed (none is made larger), each fitted again
     * at that size. A cell that does not fit at all keeps its own fit and does not pull the others down.
     * {@code texts}, {@code widths}, {@code heights} go cell by cell.
     */
    static List<Fit> sameSize(List<String> texts, float[] widths, float[] heights, float wordHeight, Measure m) {
        List<Fit> fits = new ArrayList<>();
        float size = Float.MAX_VALUE;
        for (int i = 0; i < texts.size(); i++) {
            Fit f = fit(texts.get(i), widths[i], heights[i], wordHeight, m);
            fits.add(f);
            if (!f.lines.isEmpty() && !f.cut) size = Math.min(size, f.size);
        }
        if (size == Float.MAX_VALUE) return fits;
        List<Fit> out = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            Fit f = fits.get(i);
            if (f.lines.isEmpty() || f.cut || f.size <= size + 1e-3f) {
                out.add(f);
                continue;
            }
            String t = texts.get(i).trim();
            List<String> lines = t.indexOf('\n') < 0 && m.width(t, size) <= widths[i] + 0.5f ? Collections.singletonList(t) : wrap(t, widths[i], size, m);
            out.add(lines != null && tall(lines.size(), size) <= heights[i] + 0.5f ? new Fit(size, lines, false) : f);
        }
        return out;
    }

    /**
     * The text in lines no wider than {@code width}: broken at spaces when the text has them (Nepali, Vietnamese,
     * English), a word too long for a line alone broken between its letters; text without spaces (Japanese) between
     * letters. A number with its "/", "." and unit, and a letter made of several characters, are never broken. Null when
     * one of those alone is wider than the box.
     */
    static List<String> wrap(String text, float width, float size, Measure m) {
        return lines(text, width, size, m, false);
    }

    /** as {@link #wrap}, but a piece wider than the box gets a line of its own instead of null */
    private static List<String> loose(String text, float width, float size, Measure m) {
        return lines(text, width, size, m, true);
    }

    private static List<String> lines(String text, float width, float size, Measure m, boolean loose) {
        if (text.indexOf('\n') >= 0) {
            //a line break of the translation starts a new line; each part is wrapped on its own
            List<String> all = new ArrayList<>();
            for (String part : text.split("\\s*\n\\s*")) {
                if (part.trim().isEmpty()) continue;
                List<String> lines = lines(part.trim(), width, size, m, loose);
                if (lines == null) return null;
                all.addAll(lines);
            }
            return all;
        }
        List<String> lines = new ArrayList<>();
        if (text.indexOf(' ') < 0) return byPiece(pieces(text), "", lines, width, size, m, loose) ? lines : null;
        String cur = "";
        for (String word : words(text, width, size, m)) {
            if (word.isEmpty()) continue;
            String tried = cur.isEmpty() ? word : cur + " " + word;
            if (m.width(tried, size) <= width + 0.5f) {
                cur = tried;
            } else if (m.width(word, size) <= width + 0.5f) {
                lines.add(cur);
                cur = word;
            } else {
                //a word longer than a line: on from the current line, broken between its letters
                if (!byPiece(pieces(word), cur.isEmpty() ? "" : cur + " ", lines, width, size, m, loose)) return null;
                cur = lines.remove(lines.size() - 1);
            }
        }
        if (!cur.isEmpty()) lines.add(cur);
        return lines;
    }

    /** The words of a text; a number and the word after it (38,5 độ, 10 viên, ५ चक्की) are one where they fit on a line. */
    private static List<String> words(String text, float width, float size, Measure m) {
        List<String> out = new ArrayList<>();
        for (String word : text.split(" +")) {
            if (word.isEmpty()) continue;
            String last = out.isEmpty() ? "" : out.get(out.size() - 1);
            if (!last.isEmpty() && last.indexOf(' ') < 0 && digit(last.codePointBefore(last.length())) && Character.isLetter(word.codePointAt(0))
                    && m.width(last + " " + word, size) <= width + 0.5f) out.set(out.size() - 1, last + " " + word);
            else out.add(word);
        }
        return out;
    }

    /** a closing mark or a small kana is not put at the start of a line */
    private static final String NOT_FIRST = "、。，．,.)）」』】〕〉》！？!?：；:;ー…‥ぁぃぅぇぉっゃゅょゎァィゥェォッャュョヮヵヶ々";
    /** an opening mark is not left at the end of a line */
    private static final String NOT_LAST = "「（『【〔〈《(";

    /**
     * Adds {@code pieces} after {@code start} to {@code lines}, breaking between pieces; the last line added is the one
     * still open. False when a piece alone is wider than the box (unless {@code loose}).
     */
    private static boolean byPiece(List<String> pieces, String start, List<String> lines, float width, float size, Measure m, boolean loose) {
        StringBuilder cur = new StringBuilder(start);
        int i = 0;
        while (i < pieces.size()) {
            String p = pieces.get(i);
            if (m.width(cur + p, size) <= width + 0.5f) {
                cur.append(p);
                i++;
                continue;
            }
            if (cur.toString().trim().isEmpty()) {
                if (!loose) return false;
                cur.append(p);   //alone wider than the box
                i++;
                continue;
            }
            //kinsoku: move the piece before a closing mark down with it, and an opening mark at the end down too
            int back = 0;
            String line = cur.toString();
            if (NOT_FIRST.indexOf(p.charAt(0)) >= 0 && i > 0 && line.length() > pieces.get(i - 1).length() && line.endsWith(pieces.get(i - 1))) back = 1;
            else if (i > 0 && NOT_LAST.indexOf(pieces.get(i - 1).charAt(0)) >= 0 && line.length() > pieces.get(i - 1).length() && line.endsWith(pieces.get(i - 1))) back = 1;
            if (back == 1) {
                line = line.substring(0, line.length() - pieces.get(i - 1).length());
                i--;
            }
            lines.add(line.trim());
            cur.setLength(0);
        }
        lines.add(cur.toString().trim());
        return true;
    }

    /**
     * The text in pieces that are never broken: a number with its "/", ".", ":" and following digits and its unit
     * (138/84mmHg, 0.25mg, 7:30, 10錠); else one letter with its marks (a Devanagari conjunct joined by its virama, a vowel
     * sign, a Vietnamese tone mark written apart, an emoji with its joiner); a space is a piece of its own.
     */
    static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        int i = 0, n = text.length();
        while (i < n) {
            int from = i;
            if (digit(text.codePointAt(i))) {
                while (i < n && digit(text.codePointAt(i))) i += Character.charCount(text.codePointAt(i));
                while (i + 1 < n && "./:,-~〜．／：".indexOf(text.charAt(i)) >= 0 && digit(text.codePointAt(i + 1))) {
                    i++;
                    while (i < n && digit(text.codePointAt(i))) i += Character.charCount(text.codePointAt(i));
                }
                int number = i;
                while (i < n && unit(text.charAt(i))) i++;
                if (i == number) i += counter(text, i);
            } else {
                int cp = text.codePointAt(i);
                i += Character.charCount(cp);
                while (i < n) {
                    int next = text.codePointAt(i);
                    if (!(mark(next) || joiner(cp) || next == 0x200D)) break;
                    cp = next;
                    i += Character.charCount(next);
                }
            }
            out.add(text.substring(from, i));
        }
        return out;
    }

    private static boolean digit(int cp) {
        return Character.isDigit(cp);
    }

    private static boolean unit(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '%' || c == '℃' || c == '°' || c == '％';
    }

    /** units and counters written in Japanese (10錠, 3日後, 5号室), longer ones first */
    private static final String[] COUNTERS = {"カプセル", "リットル", "ミリ", "グラム", "センチ", "パック", "時間", "週間", "日間", "日目", "か月", "ヶ月", "カ月",
            "号室", "種類", "年", "月", "日", "時", "分", "秒", "回", "錠", "包", "滴", "杯", "個", "本", "枚", "人", "名", "階", "号", "番", "歳", "才", "度",
            "割", "倍", "円", "食", "つ"};

    /** the length of the Japanese unit at {@code i}, with a 前, 後 or 半 after it; 0 when there is none */
    private static int counter(String text, int i) {
        for (String c : COUNTERS) {
            if (!text.startsWith(c, i)) continue;
            int end = i + c.length();
            return c.length() + (end < text.length() && "前後半".indexOf(text.charAt(end)) >= 0 ? 1 : 0);
        }
        return 0;
    }

    /** a mark that belongs to the letter before it */
    private static boolean mark(int cp) {
        int t = Character.getType(cp);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.ENCLOSING_MARK
                || (cp >= 0xFE00 && cp <= 0xFE0F) || cp == 0x200C;
    }

    /** after a virama (Indic scripts) or a zero width joiner the next letter belongs to the same piece */
    private static boolean joiner(int cp) {
        return cp == 0x200D || cp == 0x094D || cp == 0x09CD || cp == 0x0A4D || cp == 0x0ACD || cp == 0x0B4D
                || cp == 0x0BCD || cp == 0x0C4D || cp == 0x0CCD || cp == 0x0D4D;
    }
}
