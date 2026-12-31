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

    /** What the model is asked for a part, or a piece of it: {@code send} goes to the model, null when the piece stays as it is. */
    public static final class Ask {
        public final String send;
        private final String source, open, shut;

        Ask(String send, String source, String open, String shut) {
            this.send = send;
            this.source = source;
            this.open = open;
            this.shut = shut;
        }
    }

    /** One part: {@code lead} stands before its translation; one with nothing to translate is copied. */
    public static final class Part {
        public final String lead, text;
        public final boolean copy;
        /** what the model is asked for it, in order; a line of a photo can be asked in pieces (cut at its arrows) */
        public final List<Ask> asks;

        Part(String lead, String text, boolean copy) {
            this(lead, text, copy, copy ? new ArrayList<>() : List.of(new Ask(text, "", "", "")));
        }

        private Part(String lead, String text, boolean copy, List<Ask> asks) {
            this.lead = lead;
            this.text = text;
            this.copy = copy;
            this.asks = asks;
        }

        /** Its translation from the answers to its asks (not read where nothing was sent), with the marks and arrows of the original. */
        public String translation(List<String> answers) {
            if (asks.size() == 1 && asks.get(0).source.isEmpty()) return answers.get(0);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < asks.size(); i++) {
                Ask a = asks.get(i);
                if (i > 0) out.append(' ');
                if (a.send == null) out.append(a.source);
                else out.append(a.open).append(PhotoText.withMarks(a.source, answers.get(i).trim())).append(a.shut);
            }
            return out.toString();
        }
    }

    /** The part for a line of a photo: cut at its arrows, marks around a piece taken off, an amount that was not read said to be unknown. */
    private static Part photo(String lead, String text, java.util.function.Predicate<String> phrase) {
        List<Ask> asks = new ArrayList<>();
        boolean any = false;
        int mark = markEnd(text);
        //without its ・ the model took one instruction for "I do"; ① it gets as the number 1
        if (mark > 0 && !text.substring(0, mark).matches(".*[①-⑳].*") && !phrase.test(text.substring(mark).trim())) mark = 0;
        if (mark > 0) asks.add(new Ask(null, text.substring(0, mark).trim(), "", ""));
        for (String piece : PhotoLines.hasJapanese(text) && PhotoText.staffNumber(text) == null ? PhotoText.atArrows(text.substring(mark)) : new ArrayList<String>()) {
            char[] around = PhotoText.around(piece);
            String inside = around == null ? piece : piece.substring(1, piece.length() - 1).trim(), send = PhotoText.toTranslate(inside);
            if (!PhotoLines.hasJapanese(send.replace(PhotoText.UNKNOWN, ""))) {
                asks.add(new Ask(null, piece, "", ""));
                continue;
            }
            any = true;
            asks.add(new Ask(send, inside, around == null ? "" : String.valueOf(around[0]), around == null ? "" : String.valueOf(around[1])));
        }
        return any ? new Part(lead, text, false, asks) : new Part(lead, text, true);
    }

    /** the mark of an item (・ □ ※ ① 1. (2) 3)); not 1.5, not ①の薬 or 2)と3), where it is a word of the sentence */
    private static final java.util.regex.Pattern MARK = java.util.regex.Pattern.compile("^(?:[ 　]*(?:[・●■□◆◇▶►※★☆•‣✓✔☑☐→⇒➡]|[-－*＊](?=[ 　])"
            + "|(?:[①-⑳]|[(（]?[0-9０-９]{1,2}[)）]|[0-9０-９]{1,2}[.．](?![ 　]*[0-9０-９]))(?![、，,~〜～・①-⑳])(?!(?:[をへ]|の(?![どみ])|は(?![いさしじ])|が(?!ん)|に(?![おぎ])|と(?![ろてなん])|で(?!き)|も(?![うしっち])|から|まで|番))))+[ 　]*");

    /** Where the mark of an item before the words of a line ends; 0 without one. With it no phrase of the books was found, and ① became the number 1. */
    static int markEnd(String line) {
        java.util.regex.Matcher m = MARK.matcher(line);
        return m.find() && PhotoLines.hasJapanese(line.substring(m.end())) ? m.end() : 0;
    }

    private TextParts() {}

    /**
     * The lines of a photo's Japanese; a line without Japanese (a price, a telephone number) or a time misread as a kanji
     * (17:0口) is copied, one whose minutes can only be 00 (10:圓) is written so. A line that starts with a time misread otherwise (17:0口 入浴) is two parts, the second with a space as its lead.
     */
    public static List<Part> lines(String text) {
        return lines(text, s -> true);
    }

    /** @param phrase whether the phrase book has the words after the mark of an item: the mark is then taken off */
    public static List<Part> lines(String text, java.util.function.Predicate<String> phrase) {
        List<Part> out = new ArrayList<>();
        List<String> lines = PhotoLines.split(text);
        lines.replaceAll(l -> PhotoText.sureWords(PhotoText.sureTimes(l)));
        PhotoText.sameNames(lines);
        for (String line : lines) {
            String lead = out.isEmpty() ? "" : "\n";
            int time = PhotoShapes.misreadTimeEnd(line);
            String rest = line.substring(time).trim();
            if (time > 0 && !rest.isEmpty()) {
                out.add(new Part(lead, line.substring(0, time), true));
                out.add(photo(" ", rest, phrase));
            } else out.add(time > 0 ? new Part(lead, line, true) : photo(lead, line, phrase));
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
