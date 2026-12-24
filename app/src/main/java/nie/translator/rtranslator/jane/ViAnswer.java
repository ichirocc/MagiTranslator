package nie.translator.rtranslator.jane;

import java.util.function.UnaryOperator;

/**
 * A short Japanese answer (いいです, 平気です ...) after a question the Vietnamese speaker just asked: what
 * {@link JaAnswer} decides it means (a decline after an offer, a consent after a permission question) is what the
 * model translates, and the Vietnamese must keep that direction ({@link TranslationValidator#answerDirection}).
 * ja -> ne has this in PlamoTranslator; ja -> vi goes through several engines (Nano, PLaMo, HY-MT) that keep no
 * conversation, so the question is kept here, whichever engine translated it.
 * Only the answers whose direction can be checked are written out: any other text goes to the models as before.
 * -Djane.viAnswer=false turns it off. Plain Java.
 */
public final class ViAnswer {
    private String question;
    private long askedAt;
    /** the result ID that used the question up: a corrected sentence translated again under the same ID reads it again */
    private long usedBy = NOBODY;
    private static final long NOBODY = Long.MIN_VALUE;
    private long conversation = 0;

    /** One ja -> vi utterance: what the model reads, and the direction its translation must keep. */
    public static final class Reading {
        public final String text;
        public final JaAnswer.Kind kind;
        Reading(String text, JaAnswer.Kind kind) { this.text = text; this.kind = kind; }
    }

    static boolean enabled() { return Boolean.parseBoolean(System.getProperty("jane.viAnswer", "true")); }

    /** a new conversation (language change, screen closed): called on any thread */
    public synchronized void clear() { question = null; usedBy = NOBODY; conversation++; }

    /** changed by {@link #clear}; read when a translation starts and given back to {@link #asked} */
    public synchronized long conversation() { return conversation; }

    /** The Japanese of what the Vietnamese speaker said (vi -> ja, final): kept when it is a question, else forgotten. */
    public synchronized void asked(String ja, long now, long startedIn) {
        if (startedIn != conversation) return;   // cleared while it was translated
        question = PlamoTranslator.isQuestionJa(ja) ? ja : null;
        askedAt = now;
        usedBy = NOBODY;
    }

    /**
     * What a Japanese utterance means after that question. The question is used up by the first utterance, whatever
     * translates it (a later いいです is not an answer to it).
     */
    public synchronized Reading read(String ja, long resultId, long now) {
        String q = question;
        if (q != null && (now - askedAt > PlamoTranslator.HISTORY_IDLE_MS || (usedBy != NOBODY && usedBy != resultId))) q = question = null;
        if (q != null) usedBy = resultId;
        if (q == null || ja == null || !enabled()) return new Reading(ja, JaAnswer.Kind.NONE);
        String said = JaNormalizer.normalize(ja);
        JaAnswer.Kind kind = JaAnswer.kind(q, said);
        return new Reading(kind == JaAnswer.Kind.NONE ? ja : JaAnswer.clarify(q, said), kind);
    }

    /**
     * The translation to show: {@code vi} itself, or, when it came out the other way (a decline as a yes, a consent as
     * a refusal), the fixed sentence of the phrase table. Not another model: HY-MT takes tens of seconds and may turn
     * it round as well.
     * @param phrases the built-in ja -> vi phrase table, null when it is not loaded
     */
    public static String checked(JaAnswer.Kind kind, String vi, UnaryOperator<String> phrases) {
        if (TranslationValidator.answerDirection(kind, vi, "vi") == null) return vi;
        boolean decline = kind == JaAnswer.Kind.DECLINE;
        String fixed = phrases == null ? null : phrases.apply(decline ? "必要ありません" : "問題ありません");
        // the row deleted or edited by the user into something else: the table's own wording
        if (fixed == null || fixed.trim().isEmpty() || TranslationValidator.answerDirection(kind, fixed, "vi") != null)
            fixed = decline ? "Không cần thiết" : "Không có vấn đề gì";
        return fixed;
    }
}
