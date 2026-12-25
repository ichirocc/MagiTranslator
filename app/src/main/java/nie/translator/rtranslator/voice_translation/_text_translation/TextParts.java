package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The parts of a text that are translated one by one, and what stands between their translations (no Android class:
 * tested on the desk). A photo goes line by line (PhotoLines). A Nepali text of several sentences goes sentence by
 * sentence: as one piece the model mixed up what neighbouring sentences say (a switch turned off was turned on). As
 * pieces() in paste.rs of MPtranslation.
 */
public final class TextParts {
    private static final String END = "।॥|!?。！？";
    /** a full stop after these ends no sentence: डा. राम, रु. ५०० */
    private static final Set<String> SHORT = new HashSet<>(Arrays.asList("डा", "प्रा", "श्री", "सु", "रु", "नं", "मि", "कि",
            "वि", "सं", "ई", "पू", "ने", "लि", "Dr", "Mr", "Mrs", "No"));

    /** One part: {@code lead} stands before its translation; one with nothing to translate is copied. */
    public static final class Part {
        public final String lead, text;
        public final boolean copy;

        Part(String lead, String text, boolean copy) {
            this.lead = lead;
            this.text = text;
            this.copy = copy;
        }
    }

    private TextParts() {}

    /**
     * The lines of a photo's Japanese; a line without Japanese (a price, a telephone number) or a time misread as a kanji
     * (10:圓) is copied. A line that starts with such a time (10:圓 入浴) is two parts, the second with a space as its lead.
     */
    public static List<Part> lines(String text) {
        List<Part> out = new ArrayList<>();
        for (String line : PhotoLines.split(text)) {
            String lead = out.isEmpty() ? "" : "\n";
            int time = PhotoShapes.misreadTimeEnd(line);
            String rest = line.substring(time).trim();
            if (time > 0 && !rest.isEmpty()) {
                out.add(new Part(lead, line.substring(0, time), true));
                out.add(new Part(" ", rest, !PhotoLines.hasJapanese(rest)));
            } else out.add(new Part(lead, line, time > 0 || !PhotoLines.hasJapanese(line)));
        }
        return out;
    }

    /** The sentences of a Nepali text; its lines and (one) empty line between them are kept. */
    public static List<Part> nepali(String text) {
        List<Part> out = new ArrayList<>();
        int breaks = 0;
        for (String line : (text == null ? "" : text).split("\\R", -1)) {
            boolean first = true;
            for (String s : sentences(line)) {
                String lead = out.isEmpty() || !first ? "" : breaks > 1 ? "\n\n" : "\n";
                out.add(new Part(lead, s, !hasNepali(s)));
                first = false;
                breaks = 0;
            }
            breaks++;
        }
        return out;
    }

    /** At least two sentences to translate. */
    public static boolean several(List<Part> parts) {
        int n = 0;
        for (Part p : parts) if (!p.copy) n++;
        return n >= 2;
    }

    private static boolean hasNepali(String s) {
        return s.chars().anyMatch(c -> c >= 0x0904 && c <= 0x0963 || c >= 0x0970 && c <= 0x097F);
    }

    private static int count(String s, char c) {
        return (int) s.chars().filter(x -> x == c).count();
    }

    private static List<String> sentences(String line) {
        List<String> out = new ArrayList<>();
        //quoted speech ("म आउँछु।" भन्नुभयो) is not cut inside; quotes that do not pair are not counted
        boolean plain = count(line, '"') % 2 == 0, quoted = false;
        String open = "", close = "";
        for (String p : new String[]{"“”", "()", "「」"}) if (count(line, p.charAt(0)) == count(line, p.charAt(1))) {
            open += p.charAt(0);
            close += p.charAt(1);
        }
        int from = 0, depth = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"' && plain) quoted = !quoted;
            else if (open.indexOf(c) >= 0) depth++;
            else if (close.indexOf(c) >= 0) depth--;
            if (depth > 0 || quoted || !(END.indexOf(c) >= 0 || c == '.' && endsAt(line, i))) continue;
            while (i + 1 < line.length() && END.indexOf(line.charAt(i + 1)) >= 0) i++;   //?! stay together
            add(out, line.substring(from, i + 1));
            from = i + 1;
        }
        add(out, line.substring(from));
        return out;
    }

    private static void add(List<String> out, String s) {
        if (!s.trim().isEmpty()) out.add(s.trim());
    }

    /** The full stop at {@code i} ends a sentence: a space or the end after it, before it no number (१. औषधि) and no short form. */
    private static boolean endsAt(String line, int i) {
        if (i + 1 < line.length() && !Character.isWhitespace(line.charAt(i + 1))) return false;
        int from = i;
        while (from > 0 && !Character.isWhitespace(line.charAt(from - 1)) && line.charAt(from - 1) != '.') from--;
        String word = line.substring(from, i);
        return !word.isEmpty() && !word.chars().allMatch(Character::isDigit) && !SHORT.contains(word);
    }
}
