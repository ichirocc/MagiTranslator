package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.441: the text read from a photo, as lines to translate one by one (no Android class: tested on the desk).
 * The recogniser gives blocks of lines as they are printed. A sentence wrapped over several printed lines must reach
 * the translator whole, while the items of a list, a sign or a form must stay apart: joined, they are translated as one
 * sentence.
 */
public final class PhotoLines {
    /** A shorter line is taken as wrapped only after a particle: signs and lists have short lines of the same width. */
    static final int MIN_WRAPPED_CHARS = 8;
    /** A full line this long is running text, whatever it ends with (a word may be cut between two kanji). */
    static final int RUNNING_TEXT_CHARS = 16;
    private static final String PARTICLES = "をはがにでてのと、";
    /** Endings after which a new line is a new item, although nothing marks the end. */
    private static final String[] FINISHED = {"です", "ます", "ました", "ません", "ください", "下さい", "お知らせ", "お願い", "ご案内", "円"};
    private static final String SENTENCE_END = "。．！？!?";
    private static final String BULLETS = "・●○◎■□◆◇▶►※★☆•‣→⇒➡⇔∴∵✓✔☑-－*＊①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳";

    private PhotoLines() {}

    /** One printed line and its box in the photo. */
    public static final class Line {
        final String text;
        final int left, top, right, bottom;

        public Line(String text, int left, int top, int right, int bottom) {
            this.text = text == null ? "" : text.trim();
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        boolean vertical() {
            return text.length() > 1 && bottom - top > 2 * (right - left);
        }
    }

    /** The blocks of a photo as text: one line for each sentence run, list item or heading. */
    public static String join(List<List<Line>> blocks) {
        List<String> out = new ArrayList<>();
        for (List<Line> piece : pieces(blocks)) out.add(text(piece));
        return String.join("\n", out);
    }

    /** The printed lines of each line of {@link #join}, in its order: the place of each line of the text on the photo. */
    static List<List<Line>> pieces(List<List<Line>> blocks) {
        List<List<Line>> out = new ArrayList<>();
        for (List<Line> block : blocks) {
            int right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
            for (Line l : block) {
                right = Math.max(right, l.right);
                bottom = Math.max(bottom, l.bottom);
            }
            List<Line> cur = new ArrayList<>();
            Line previous = null;
            for (Line l : block) {
                if (!hasContent(l.text)) continue;
                if (previous != null && !continues(previous, l, right, bottom)) {
                    out.add(cur);
                    cur = new ArrayList<>();
                }
                cur.add(l);
                previous = l;
            }
            if (!cur.isEmpty()) out.add(cur);
        }
        return out;
    }

    /** printed lines of one sentence run as one line */
    static String text(List<Line> piece) {
        StringBuilder cur = new StringBuilder();
        for (Line l : piece) {
            if (cur.length() > 0 && latinWordChar(cur.charAt(cur.length() - 1)) && latinWordChar(l.text.charAt(0))) cur.append(' ');
            cur.append(l.text);
        }
        return cur.toString();
    }

    /**
     * {@code next} goes on with the sentence of {@code line}: the line was full (it reached the edge of its block) and
     * its text is unfinished. The width alone says nothing: the widest line of a menu reaches the edge too.
     */
    private static boolean continues(Line line, Line next, int blockRight, int blockBottom) {
        //a last column of one or two characters is not taller than wide: its shape says nothing
        if (line.vertical() != next.vertical() && !(line.vertical() && next.text.length() <= 2)) return false;
        if (!line.vertical() && !next.vertical() && next.top + next.bottom < 2 * line.top) return false;   //above it: the heading of the column
        char last = line.text.charAt(line.text.length() - 1), first = next.text.charAt(0);
        if (SENTENCE_END.indexOf(last) >= 0 || Character.isDigit(last) || startsItem(next.text)) return false;
        for (String end : FINISHED) if (line.text.endsWith(end)) return false;
        if (line.text.length() < MIN_WRAPPED_CHARS) {
            if (PARTICLES.indexOf(last) < 0) return false;
        } else if (line.text.length() < RUNNING_TEXT_CHARS && last != '、' && !hiragana(last) && !hiragana(first)
                && !(latinWordChar(last) && latinWordChar(first))) {
            return false;
        }
        int charSize = line.vertical() ? line.right - line.left : line.bottom - line.top;
        int nextSize = next.vertical() ? next.right - next.left : next.bottom - next.top;
        if (Math.max(charSize, nextSize) > 1.8 * Math.min(charSize, nextSize) && !(line.vertical() || next.vertical())) return false;   //a note written beside print
        int gap = line.vertical() ? blockBottom - line.bottom : blockRight - line.right;
        return gap <= charSize * 2;   //the last character may be moved to the next line (。 or a bracket)
    }

    /** ・item, ①item, 1. item, (2) item, 3）item */
    private static boolean startsItem(String s) {
        if (s.matches("([QqAaＱＡ][.．:：]|例[)）:：]).*")) return true;   //notes: Q. A. 例)
        if (BULLETS.indexOf(s.charAt(0)) >= 0) return true;
        int i = "(（".indexOf(s.charAt(0)) >= 0 ? 1 : 0, digits = i;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == digits || i - digits > 2 || i >= s.length()) return false;
        if (".．".indexOf(s.charAt(i)) >= 0) return i + 1 >= s.length() || !Character.isDigit(s.charAt(i + 1));   //not 1.5
        return ")）".indexOf(s.charAt(i)) >= 0;
    }

    private static boolean hiragana(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HIRAGANA;
    }

    private static boolean latinWordChar(char c) {
        return c < 0x250 && Character.isLetterOrDigit(c);
    }

    static boolean hasContent(String s) {
        return s.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    /** The lines of a text, without the empty ones. */
    public static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\R")) if (!line.trim().isEmpty()) out.add(line.trim());
        return out;
    }

    /** Kana or kanji in it: there is something to translate (a price, a telephone number or a brand stays as it is). */
    public static boolean hasJapanese(String s) {
        return s != null && s.codePoints().anyMatch(c -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(c);
            return script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HAN;
        });
    }
}
