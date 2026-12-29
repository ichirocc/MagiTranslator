package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/**
 * A typed or pasted text of several lines, or with a list mark in front (1. / **5** / ・ / #): what the model
 * reads of each line, and what is put back around it as it was. The model saw the whole text before: the line breaks
 * became spaces, a line of ``` was "translated" (232 ms), and 「**5**　では、」 came out as "at 5" (device 12-30 00:05).
 */
final class TextLines {
    /** one line (or a sentence broken over several): mark + text, then the line break; text empty = nothing to translate */
    static final class Line {
        final String mark, text, end;
        Line(String mark, String text, String end) { this.mark = mark; this.text = text; this.end = end; }
    }

    // digits alone are no mark: 「5、6人」, 「3.5度」, 「7時」 and 「**38**度」 are part of the sentence
    private static final java.util.regex.Pattern MARK = Patterns.of(
            "^[ \\t\\u3000]*(?:(?:#{1,6}|>|[-*+])[ \\t\\u3000]+)?"
            + "(?:(?:\\*\\*[(（]?[0-9०-९]{1,3}[.)．）:：]?\\*\\*[.)．）:：]?(?:[ \\t\\u3000]+|$))"
            + "|(?:[(（][0-9०-९]{1,3}[)）]|[0-9०-९]{1,3}(?:[)）]|[.．](?=[ \\t\\u3000]|[^0-9０-９०-९]))|[\\u2460-\\u2473])[ \\t\\u3000]*"
            + "|[・•●○◆◇■□▪][ \\t\\u3000]*)?");

    private static final java.util.regex.Pattern BREAK = Patterns.of("\\r\\n|\\r|\\n");

    private TextLines() {}

    /** the lines, or null when the text is one plain line (translated as it is) */
    static List<Line> split(String text, String src) {
        if (text == null) return null;
        boolean ja = "ja".equals(src);
        List<Line> out = new ArrayList<>();
        java.util.regex.Matcher m = BREAK.matcher(text);
        int at = 0;
        while (at < text.length()) {
            boolean more = m.find();
            int stop = more ? m.start() : text.length();
            add(out, text.substring(at, stop), more ? m.group() : "", ja);
            at = more ? m.end() : text.length();
        }
        if (out.isEmpty() || out.size() == 1 && (out.get(0).mark.trim().isEmpty() || out.get(0).text.isEmpty())) return null;
        for (Line l : out) if (!l.text.isEmpty()) return out;
        return null;
    }

    private static void add(List<Line> out, String line, String end, boolean ja) {
        if (!hasWords(line, ja)) { out.add(new Line(line, "", end)); return; }
        java.util.regex.Matcher m = MARK.matcher(line);
        String mark = m.find() ? m.group() : "", text = line.substring(mark.length());
        if (!hasWords(text, ja)) { mark = ""; text = line; }
        Line last = out.isEmpty() ? null : out.get(out.size() - 1);
        if (last != null && !last.text.isEmpty() && mark.trim().isEmpty() && goesOn(last.text, ja)) {
            out.set(out.size() - 1, new Line(last.mark, last.text + (ja ? "" : " ") + text.trim(), end));
            return;
        }
        out.add(new Line(mark, text.trim(), end));
    }

    /** something to translate: not empty, only marks and digits, a code fence, or already in the other language */
    private static boolean hasWords(String line, boolean ja) {
        String t = line.trim();
        if (t.startsWith("```")) return false;
        boolean letter = false, japanese = false, nepali = false;
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            letter = true;
            if (c >= 0x0900 && c <= 0x097F) nepali = true;
            else if (c >= 0x3040 && c <= 0x30FF || c >= 0x3400 && c <= 0x9FFF || c >= 0xFF66 && c <= 0xFF9F || c >= 0x20000) japanese = true;
        }
        return letter && !(ja ? nepali && !japanese : japanese && !nepali);
    }

    /** the line breaks off inside a sentence (a copied page): the next line belongs to it */
    private static boolean goesOn(String t, boolean ja) {
        char c = t.charAt(t.length() - 1);
        return (ja ? "、，,をにがはのへと" : ",").indexOf(c) >= 0;
    }
}
