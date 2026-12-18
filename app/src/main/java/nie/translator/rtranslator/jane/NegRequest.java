package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.ir.NeAnalyzer;

/**
 * A Japanese request not to do something (〜ないでください, 〜てはいけません) and whether the Nepali still asks not to
 * (नखानुहोस्, गर्नु हुँदैन). From MPtranslation (core-rs/src/neg_request.rs, 2026-12-19); keep the two in step.
 *
 * The validator only asks whether the Nepali has some negation: a translation could turn 飲ませないでください into
 * "give it" while another word kept a न, and pass. Used for two things: a ja -> ne translation made with phrase-book
 * examples that lost the request is made once more without them, and a request ending in the particle न (माफी
 * माग्नुहोला न "apologize, won't you") is made the negative request again ({@link #repair}).
 */
public final class NegRequest {
    private NegRequest() {}

    /** 〜ないでください / 〜ないでね / 〜ないで。, 〜てはいけません / 〜ちゃだめ; not the obligation 〜なくちゃいけない. */
    private static final Pattern JA_NOT_TO = Pattern.compile(
            "ないで(?:ください|下さい|くれ|ほしい|欲しい|もらえ|いただけ|頂け|おいて|ね|よ|[。！!]|$)"
                    + "|(?<!なく)(?:ては|では|ちゃ|じゃ)(?:いけ|だめ|ダメ|駄目)");

    /** A negative request in one word: न + a letter, ending as a request (नखानुहोस्, नछुनू, नलेऊ, नआओस्). */
    private static final Pattern NE_NOT_TO_WORD = Pattern.compile(
            "^न[\\u0915-\\u0939\\u0905-\\u0914].*(?:नुहोस्|नुहोला|नुस्|नू|नु|ऊ|ओ|ोस्|नुपर्छ|नुपर्दछ|ने)$");

    /** A prohibition in more words (गर्नु हुँदैन, छुन पाइँदैन, नबोक है). */
    private static final Pattern NE_NOT_TO_PHRASE = Pattern.compile(
            "न[\\u0915-\\u0939][\\u0900-\\u0963]* है|हुँदैन|हुन्न|पाइँदैन|पाइन्न|मिल्दैन|मनाही|निषेध");

    /** गर्नु as a request (गर्नुहोस्, गर्नुहोला, गर्नुस्, गर्नू, गर). */
    private static final Pattern NE_DO_REQUEST = Pattern.compile("^गर(?:्नुहोस्|्नुहोला|्नुस्|्नू|्नु)?$");

    /** Words: Devanagari letters and signs, not the danda (U+0964, U+0965). */
    private static final Pattern NE_SPLIT = Pattern.compile("[^\\u0900-\\u0963\\u0966-\\u097F]+");

    /** A final request with the particle न: the verb, its request or infinitive ending, the particle, punctuation. */
    private static final Pattern NE_PARTICLE_REQUEST = Pattern.compile(
            "(?:^|(?<=\\s))([\\u0900-\\u0963]+?)(?:नुहोला|नुहोस्|नुस्|न)\\s+न(\\s*[।?!.]*\\s*)$");

    /** The Japanese asks the listener not to do something. */
    public static boolean jaAsksNotTo(String ja) {
        return ja != null && JA_NOT_TO.matcher(ja).find();
    }

    /** The Nepali asks not to do something. */
    public static boolean neAsksNotTo(String ne) {
        if (ne == null) return false;
        if (NE_NOT_TO_PHRASE.matcher(ne).find()) return true;
        String[] words = NE_SPLIT.split(ne);
        String prev = null;
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (NE_NOT_TO_WORD.matcher(w).matches()) return true;
            // a negated noun before a request of गर्नु (नचर्चा गर्नुहोला): the न word is a negation as the validator
            // reads it (not नयाँ, नर्स ...)
            if (prev != null && prev.startsWith("न") && NeAnalyzer.hasNegation(prev) && NE_DO_REQUEST.matcher(w).matches())
                return true;
            prev = w;
        }
        return false;
    }

    /** The Japanese asks not to do something and the Nepali does not. */
    public static boolean lost(String ja, String ne) {
        return jaAsksNotTo(ja) && !neAsksNotTo(ne);
    }

    /**
     * The model put the negation न at the end, as the particle "won't you", instead of before the verb
     * (謝らないでください -> माफी माग्नुहोला न; with and without examples alike): when the Japanese asks not to and the
     * Nepali does not, a final request with that particle is made the negative request (माफी नमाग्नुहोस्, नछुनुहोस्).
     * Null when there is nothing to change.
     */
    public static String repair(String ja, String ne) {
        if (!lost(ja, ne)) return null;
        Matcher m = NE_PARTICLE_REQUEST.matcher(ne);
        if (!m.find()) return null;
        String out = ne.substring(0, m.start()) + "न" + m.group(1) + "नुहोस्" + m.group(2);
        return lost(ja, out) ? null : out;
    }
}
