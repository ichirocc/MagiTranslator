package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Setting clauseDraft (trial, off; issue 445, "translation clause by clause"): while somebody goes on speaking Japanese, what
 * was said up to a clause that may stand alone ({@link ClauseEnd}) is translated and shown in grey, and the whole sentence
 * is translated anew once it was said, as without the setting. Never the second half alone: it loses who is meant
 * (先生が三時に来ますから、／それまで何も食べさせないでください: "do not feed the teacher").
 *
 * An instance holds the one draft on the screen, so that the row keeps it until the sentence's own translation begins, and
 * only for a sentence that begins with the words it was made from. Plain Java; the instance is used on one thread.
 */
public final class ClauseDraft {
    public static final String KEY = "clauseDraft";
    /** longer than this it is no first clause but a talk nobody waits for */
    static final int MAX_CHARS = 80;

    /**
     * What of {@code heard} is translated ahead; null: nothing.
     * @param waits whether a text waits for the whole sentence: a number, a medicine, a "not" or an emergency in it (StaleQueueDrop.keep)
     */
    public static String first(String heard, Predicate<String> waits) {
        if (heard == null) return null;
        String t = heard.trim();
        int cut = ClauseEnd.lastCut(t);
        if (cut <= 0) return null;
        String first = t.substring(0, cut).trim();
        return first.length() > MAX_CHARS || waits.test(first) ? null : first;
    }

    private static final Pattern JAPANESE = Patterns.of("[\\u3040-\\u30FF\\u4E00-\\u9FFF]"), DEVANAGARI = Patterns.of("[\\u0900-\\u097F]"),
            LATIN = Patterns.of("[a-zA-Z]");

    /**
     * The translation of the first part into {@code tgt} (ne, vi), without the conversation; null when it did not come out
     * or was stopped, or says "I" where the Japanese does not (手すりにつかまっていますが is mostly said of the resident; the
     * public model wrote "I am holding on"). The model is told nothing of it later: the whole sentence is read as if there had been no draft.
     */
    public static String translate(Alternatives.Model model, String tgt, String read, List<Glossary.Term> terms, BooleanSupplier stop) throws Exception {
        if (stop != null && stop.getAsBoolean()) return null;
        String out = Alternatives.finish(model.complete(PlamoPrompt.build("ja", tgt, read, null,
                terms == null ? Collections.<Glossary.Term>emptyList() : terms, false), PlamoTranslator.maxTokens(read), 0, 0), tgt, read);
        if (stop != null && stop.getAsBoolean()) return null;
        boolean written = "ne".equals(tgt) ? DEVANAGARI.matcher(out).find() : LATIN.matcher(out).find() && !DEVANAGARI.matcher(out).find();
        return out.isEmpty() || !written || JAPANESE.matcher(out).find() || !Alternatives.numbersKept(read, out, "ja", tgt)
                || SafetyCheck.wrong("ja", tgt, read, out) != null || Alternatives.newlyI(out, "", read) ? null : out;
    }

    private long row;
    private String first = "", text = "";

    /** the draft is on the screen in this row */
    public void shown(long row, String first, String text) { this.row = row; this.first = squash(first); this.text = text; }

    /** whether the draft of just these words is in this row already */
    public boolean has(long row, String first) { return row != 0 && row == this.row && this.first.equals(squash(first)); }

    /** What the translation line of {@code row} says while {@code source} in it waits for its translation: the draft of its beginning, or {@code waiting}. */
    public String lineFor(long row, String source, String waiting) {
        return row == 0 || row != this.row || first.isEmpty() || !squash(source).startsWith(first) ? waiting : text + " " + waiting;
    }

    /** the row is another sentence's now, or gone */
    public void clear() { row = 0; first = ""; text = ""; }

    /** the comma at the cut may be written as another mark, or not at all, once the whole sentence is heard */
    private static String squash(String s) { return s == null ? "" : s.replaceAll("[\\s　、,。．.！!？?]", ""); }
}
