package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.365 (setting parakeetCtcCheck, off by default): Parakeet's two heads compared on each part. The transducer
 * (TDT) writes the text; the CTC head of the same encoder decides each frame on its own and so does not share the
 * transducer's habit of stopping after a pause (models trained on broadcast speech leave the second sentence out;
 * device 12-16 14:35:20, 「伊那市の郵便局…」 lost).
 * <ul>
 *   <li>Tail: what the CTC head wrote after the transducer's last piece is added to the text when it holds words
 *   (kana / kanji / letters / digits, two or more), so a dropped second sentence comes back. No pause length or
 *   voicing threshold is involved: the model's own heads decide.</li>
 *   <li>Numbers: the numbers of both texts (kanji numerals read as digits) are compared and a disagreement logged
 *   (「15本」 against 「十本」: the transducer assembles the digits wrongly). The text is not changed for it: the log
 *   collects the cases before either head is trusted for numbers.</li>
 * </ul>
 * Plain Java (CtcCheckTest).
 */
public final class CtcCheck {
    private CtcCheck() {}

    private static final Pattern WORD = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}\\p{L}\\p{N}]");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");

    /** the CTC tail to add to the transducer's text, or null when it holds fewer than two word characters */
    public static String tailToAdd(String tdt, String ctcTail) {
        if (ctcTail == null) return null;
        String tail = ctcTail.trim();
        int words = 0;
        Matcher m = WORD.matcher(tail);
        while (m.find()) words++;
        if (words < 2) return null;
        if (tdt != null && strip(tdt).endsWith(strip(tail))) return null;   // already there
        return tail;
    }

    /** the transducer's text with the tail added (a full stop between them when the text ends a sentence without one) */
    public static String withTail(String tdt, String tail) {
        if (tail == null) return tdt;
        String t = tdt == null ? "" : tdt.trim();
        if (t.isEmpty()) return tail;
        boolean ended = t.endsWith("。") || t.endsWith("？") || t.endsWith("！") || t.endsWith("?") || t.endsWith("!") || t.endsWith("、");
        return t + (ended ? "" : "。") + tail;
    }

    /** the numbers of a Japanese text, kanji numerals read as digits, in order */
    public static List<String> numbers(String ja) {
        List<String> out = new ArrayList<>();
        if (ja == null || ja.isEmpty()) return out;
        String d = nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(toHalfWidth(ja));
        Matcher m = NUMBER.matcher(d);
        while (m.find()) out.add(m.group().replaceFirst("^0+(?=.)", ""));
        return out;
    }

    /** true when both heads wrote numbers and they differ (not when one wrote none: a number in a dropped tail) */
    public static boolean numbersDiffer(String tdt, String ctc) {
        List<String> a = numbers(tdt), b = numbers(ctc);
        return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
    }

    private static String strip(String s) { return s.replaceAll("[\\s。、，．,.？！?!]", ""); }

    private static String toHalfWidth(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) b.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c);
        return b.toString();
    }
}
