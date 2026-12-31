package nie.translator.rtranslator.jane;

/**
 * What a phrase book will answer for a sentence that still waits for the ones before it, to be shown meanwhile. The
 * sentence's own turn gives the final text (and keeps the conversation in order). Null when that turn could say something
 * else: a short answer means what the question before it decides, and a number after counting is the next number.
 */
public final class ReadyPhrase {
    private ReadyPhrase() {}

    public static String ne(PhraseBook book, String ja) {
        String norm = own(ja), v = book == null || norm == null ? null : book.lookupJaNe(norm);
        String out = v == null ? null : NeDigits.shown("ne", JaNeTranslator.finishNe(v, norm));
        return out == null || out.trim().isEmpty() ? null : out;
    }

    public static String vi(ViPhrases book, String ja) {
        String v = book == null || own(ja) == null ? null : book.lookupJaVi(ja);
        return v == null || v.trim().isEmpty() ? null : NeDigits.shown("vi", ViUnsaidSubject.drop(ja, v));
    }

    /** a short order says itself what it means (止めて, 離さないで, 看護師を呼んでください): not 見て or 食べて, which may tell of something done */
    private static final java.util.regex.Pattern ORDER = Patterns.of(".*(?:ないで|[てで](?:ください|下さい))[。！!]*|(?:今すぐ)?止めて[。！!]*|待って[。！!]*|離れて[。！!]*|逃げて[。！!]*|(?:救急車|看護師)を呼んで[。！!]*");

    /** normalised, or null when what was said before may decide its meaning */
    private static String own(String ja) {
        String norm = ja == null ? "" : JaNormalizer.normalize(ja);
        return norm.indexOf('\n') >= 0 || NearPhrase.key(norm).isEmpty() && !ORDER.matcher(norm).matches() || JaAnswer.dependsOnQuestion(norm) ? null : norm;
    }
}
