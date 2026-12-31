package nie.translator.rtranslator.tools;

import java.util.ArrayDeque;

/**
 * Rows whose translation says the opposite of what was said, known once the next part of the speech was heard (HeldPart.Out.wrong).
 * A row that holds only that sentence shows a mark in the place of its translation, a longer one the mark under it, in the
 * language of the reader; the sentence comes again, right, in the next row. Plain Java.
 */
public final class TakenBack {
    private static final int WAITING = 4;
    /** the sentence before is this recent: the same words said much earlier or later were not wrong */
    public static final long RECENT_MILLIS = 120_000;

    private static final class Wrong {
        final String sentence;
        final long at;

        Wrong(String sentence, long at) { this.sentence = sentence; this.at = at; }
    }

    private final ArrayDeque<Wrong> waiting = new ArrayDeque<>();

    private static String bare(String t) { return t == null ? "" : t.trim().replaceAll("[。．.、，,！!？?\\s]+$", ""); }

    /** whether this row's text ends with the sentence */
    public static boolean ends(String row, String sentence) {
        String s = bare(sentence);
        return !s.isEmpty() && bare(row).endsWith(s);
    }

    /** the sentence's translation is not here yet: it is marked when it comes */
    public synchronized void later(String sentence, long now) {
        waiting.addLast(new Wrong(sentence, now));
        while (waiting.size() > WAITING) waiting.pollFirst();
    }

    /** a translation that comes: with the mark, or null when it stays as it is (nothing in it was taken back, or it was not translated) */
    public synchronized String delivered(String row, String translation, String language, long now) {
        waiting.removeIf(w -> now - w.at > RECENT_MILLIS);
        Wrong found = null;
        for (Wrong s : waiting) if (ends(row, s.sentence)) { found = s; break; }
        if (found == null) return null;
        waiting.remove(found);
        return StaleQueueDrop.isMark(translation) ? null : marked(row, found.sentence, translation, language);
    }

    public static String marked(String row, String sentence, String translation, String language) {
        String words = "ne".equals(language) ? "यो अनुवाद गलत थियो। तलको अनुवाद हेर्नुहोस्।"
                : "vi".equals(language) ? "Bản dịch này bị sai. Vui lòng xem bản dịch bên dưới."
                : "This translation was wrong. Please see the translation below.";
        if (!bare(row).equals(bare(sentence))) words = translation + "\n" + words;   //under it: "below" is the next row
        return StaleQueueDrop.mark(words);
    }
}
