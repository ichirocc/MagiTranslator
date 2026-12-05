package nie.translator.rtranslator.tools.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A display-only line under a translation: the numbers of the original (with their Japanese counter) next to the
 * numbers of the translation, in ASCII digits, so the speaker can see at once that 9時 came out as ९ (9).
 * Times, doses and room numbers are short and easily misheard (correction_dict_candidates, 2026-12-05).
 * The message text itself (TTS, copy, history) is not changed.
 */
public final class NumberEcho {
    private NumberEcho() {}

    private static final String DIGIT = "[0-9０-９०-९]";
    private static final Pattern SOURCE = Pattern.compile(DIGIT + "+(?:[:：.]" + DIGIT + "+)?"
            + "(?:時半|時|分|錠|個|号室|番|度|円|日|月|回|人|歳|階|週間|年|ml|mg|kg|cc)?");
    private static final Pattern NUMBER = Pattern.compile(DIGIT + "+(?:[:：.]" + DIGIT + "+)?");

    /** "🔢 9時 1錠 → 9 1", or null when the original has no number */
    public static String line(String original, String translation) {
        if (original == null || translation == null) return null;
        List<String> src = all(SOURCE, original), dst = all(NUMBER, translation);
        if (src.isEmpty()) return null;
        return "🔢 " + String.join(" ", src) + " → " + (dst.isEmpty() ? "?" : String.join(" ", dst));
    }

    private static List<String> all(Pattern p, String s) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) out.add(ascii(m.group()));
        return out;
    }

    static String ascii(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            else if (c >= '०' && c <= '९') c = (char) ('0' + (c - '०'));
            else if (c == '：') c = ':';
            b.append(c);
        }
        return b.toString();
    }
}
