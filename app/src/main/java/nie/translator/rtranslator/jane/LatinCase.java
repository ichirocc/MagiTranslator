package nie.translator.rtranslator.jane;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Japanese speech model writes Latin letters in small letters only (its list of characters has no capitals): an
 * abbreviation the user said (BPSD) came out as bpsd. A word in Latin letters that the user wrote with a capital in a
 * table of their own (the glossary, a dictionary of terms, the words for the recognizer) is written back their way,
 * where the text has it in small letters as a word of its own. Plain Java (LatinCaseTest).
 */
public final class LatinCase {
    private LatinCase() {}

    /** a word in Latin letters and digits, with - . & inside */
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9]+(?:[-.&][A-Za-z0-9]+)*");
    private static final Pattern IN_TEXT = Pattern.compile("(?<![A-Za-z0-9])[a-z0-9]+(?:[-.&][a-z0-9]+)*(?![A-Za-z0-9])");

    /** the words of each source, by their small letters */
    private static final Map<String, Map<String, String>> bySource = new HashMap<>();
    private static volatile Map<String, String> all = Collections.emptyMap();

    /** the words of one table ({@code source} names it), replacing those it gave before */
    public static synchronized void set(String source, Collection<String> words) {
        Map<String, String> mine = new HashMap<>();
        if (words != null) for (String w : words) {
            if (w == null) continue;
            String t = w.trim();
            if (t.length() < 2 || !WORD.matcher(t).matches() || t.equals(t.toLowerCase(Locale.ROOT))) continue;
            mine.putIfAbsent(t.toLowerCase(Locale.ROOT), t);
        }
        bySource.put(source, mine);
        Map<String, String> merged = new HashMap<>();
        for (Map<String, String> m : bySource.values()) for (Map.Entry<String, String> e : m.entrySet()) merged.putIfAbsent(e.getKey(), e.getValue());
        all = merged;
    }

    /** the text with the user's words in their letters */
    public static String restore(String text) {
        Map<String, String> words = all;
        if (text == null || words.isEmpty()) return text;
        Matcher m = IN_TEXT.matcher(text);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            String w = words.get(m.group());
            if (w == null) continue;
            if (out == null) out = new StringBuilder();
            out.append(text, last, m.start()).append(w);
            last = m.end();
        }
        return out == null ? text : out.append(text, last, text.length()).toString();
    }
}
