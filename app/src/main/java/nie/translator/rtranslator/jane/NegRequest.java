package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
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
 *
 * The other way round, a second negation turned "do not" into "you must" (窓を開けてはいけません -> झ्याल नखोल्नु हुँदैन),
 * and "do not" became "you need not" (ここで食べないでください -> यहाँ खानु नपर्छ): 97 of 813 requests in the phone's form
 * (2026-12-23), 1 more only awkward (उठ्नु नगर्नुहोस्). {@link #repair} makes them the plain negative request too.
 */
public final class NegRequest {
    private NegRequest() {}

    /** 〜ないでください / 〜ないでね / 〜ないで。, 〜てはいけません / 〜ちゃだめ; not the obligation 〜なくちゃいけない. */
    private static final Pattern JA_NOT_TO = Patterns.of(
            "ないで(?:ください|下さい|くれ|ほしい|欲しい|もらえ|いただけ|頂け|おいて|ね|よ|[。！!]|$)"
                    + "|(?<!なく)(?:ては|では|ちゃ|じゃ)(?:いけ|だめ|ダメ|駄目)");

    /** A negative request in one word: न + a letter, ending as a request (नखानुहोस्, नछुनू, नलेऊ, नआओस्). */
    private static final Pattern NE_NOT_TO_WORD = Patterns.of(
            "^न[\\u0915-\\u0939\\u0905-\\u0914].*(?:नुहोस्|नुहोला|नुस्|नू|नु|ऊ|ओ|ोस्|नुपर्छ|नुपर्दछ|ने)$");

    /** A prohibition in more words (गर्नु हुँदैन, छुन पाइँदैन, नबोक है). */
    private static final Pattern NE_NOT_TO_PHRASE = Patterns.of(
            "न[\\u0915-\\u0939][\\u0900-\\u0963]* है|हुँदैन|हुन्न|पाइँदैन|पाइन्न|मिल्दैन|मनाही|निषेध");

    /** गर्नु as a request (गर्नुहोस्, गर्नुहोला, गर्नुस्, गर्नू, गर). */
    private static final Pattern NE_DO_REQUEST = Patterns.of("^गर(?:्नुहोस्|्नुहोला|्नुस्|्नू|्नु)?$");

    /** Words: Devanagari letters and signs, not the danda (U+0964, U+0965). */
    private static final Pattern NE_SPLIT = Patterns.of("[^\\u0900-\\u0963\\u0966-\\u097F]+");

    /** A final request with the particle न: the verb, its request or infinitive ending, the particle, punctuation. */
    private static final Pattern NE_PARTICLE_REQUEST = Patterns.of(
            "(?:^|(?<=\\s))([\\u0900-\\u0963]+?)(?:नुहोला|नुहोस्|नुस्|न)\\s+न(\\s*[।?!.]*\\s*)$");

    /** The request closes the sentence: what the last Nepali verb answers to (not 食べないでと言われました). */
    private static final Pattern JA_NOT_TO_END = Patterns.of(
            "(?:ないで(?:ください|下さい|くれ|ほしい|欲しい|(?:もらえ|いただけ|頂け)\\S{0,5})?"
                    + "|ないように(?:して(?:おいて)?(?:ください|下さい|くれ|ほしい|欲しい)?|お願い(?:します|いたします|致します)?)"
                    + "|(?<!なく)(?<!ない)(?:ては|では|ちゃ|じゃ)(?:いけない|いけません|だめ|ダメ|駄目)(?:なん)?)(?:です|だ|から|よ|ね|な)*$");

    /** The last verb and a second negation, "need not", or नगर्नुहोस् beside another verb (नखोल्नु हुँदैन, खानु नपर्छ, उठ्नु नगर्नुहोस्). */
    private static final Pattern NE_NOT_NOT = Patterns.of("(?:^|(?<=\\s))([\\u0900-\\u0963]+)नु\\s?(?:कृपया\\s)?"
            + "(हुँदैन|हुदैन|हुन्न|नहुन्छ|नहुनेछ|नहुनुहोस्|नहोस्|नहोला|नपर्छ|नपर्नुहोस्|नगर्नुहोस्|नगर्नुहोला|नगर्नु)(?=(?:\\s+(?:है|न|नि|कृपया))?\\s*$)");

    /** नबन्द गर्नु: the noun before गर्नु carries the negation. */
    private static final Pattern NE_LAST_WORD = Patterns.of("([\\u0900-\\u0963]+)(\\s+)$");

    /** नबन्द गर्नुहोस्, नबन्द नगर्नुहोस्: the one negation belongs to गर्नु. */
    private static final Pattern NE_NOT_NOUN = Patterns.of("(?:^|(?<=\\s))न(बन्द|सुरु|शुरु|प्रयोग|काम|कुरा|फोन|चिन्ता|हतार|ढिलो|गल्ती|सफा)(\\s+)न?(गर्नु(?:होस्|होला|स्))(?=(?:\\s+(?:है|न|नि|कृपया))?\\s*$)");

    private static final Pattern SENTENCE = Patterns.of("[^。！!？?।\\n]*[。！!？?।\\n]*\\s*");

    /** 〜ないようにしてください: only for a second negation in the Nepali ({@link #plain}); 転ばないように気をつけて is no such request. */
    private static final Pattern JA_SO_AS_NOT = Patterns.of("ないように(?:して|お願い)");

    private static final String FINE = "(?:いい|良い|よい|かまいません|構いません|かまわない|構わない|大丈夫)(?:です|から|よ|ね|な)*[。！!\\s]*$";
    /** 〜てもいいです: you may; 〜なくてもいいです: you need not. */
    private static final Pattern JA_MAY = Patterns.of("(?<!なく)[てで]も" + FINE), JA_NEED_NOT = Patterns.of("なくても?" + FINE);
    /** The last verb and "must not" (हुँदैन) or "need not" (पर्दैन). */
    private static final Pattern NE_LAST_NOT = Patterns.of("(?:^|(?<=\\s))([\\u0900-\\u0963]+)नु\\s?(हुँदैन|हुदैन|हुन्न|नहुन्छ|पर्दैन|नपर्छ)(?=(?:\\s+(?:है|न|नि))?[।.!\\s]*$)");

    /** Something else is said besides the permission: お酒はだめですが、水は飲んでもいいです. The last "must not" may belong to that, and a ban must never
     *  become a permission. */
    private static final Pattern JA_MORE = Patterns.of("だめ|ダメ|駄目|いけ(?:ない|ません|なく)|な(?:らない|りません)|ないで|禁止|でき(?:ない|ません)|控え|避け|やめて(?:[、,]|くだ|下さ|おい)|以外|しか|ただ|けど|けれど|のに|でも[、,]|(?<=[ぁ-ん])が[、,\\s]"
            + "|ない(?:です)?(?:[。、,]|が|し)|ません"), JA_FREE = Patterns.of("(?:なくても?|[てで]も)" + FINE);
    private static final Pattern NE_MORE = Patterns.of("(?:^|\\s)(?:तर|किनभने|बरु|नत्र)(?=\\s)|[,;।!?]|हुन्छ|सकिन्छ|सक्छ|मिल्छ|पाइन्छ|पर्छ|हुँदैन|हुन्न|पर्दैन|नुहोस्");
    private static final Pattern NE_YES = Patterns.of("^(?:हो|हजुर|अँ|होइन|हुन्छ|ठीक छ|ठिक छ|अहँ)[,।!]\\s*");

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
     * Two negations, and "need not", are made the plain negative request ({@link #plain}).
     * "You may" and "you need not" that came out as the opposite are put right ({@link #free}).
     * Null when there is nothing to change.
     */
    public static String repair(String ja, String ne) {
        return ne == null || ja == null ? null : MagiText.pickOrNull("neg", () -> repairJava(ja, ne), ja, ne);
    }

    private static String repairJava(String ja, String ne) {
        String within = particles(ja, ne);
        if (within != null) {
            String more = repairJava(ja, within);
            return more == null ? within : more;
        }
        if (!jaAsksNotTo(ja) && !JA_SO_AS_NOT.matcher(ja).find()) return free(ja, ne);
        List<String> j = sentences(ja), n = sentences(ne);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.size(); i++) {
            // sentence by sentence; when their numbers differ, only the last beside the last
            int k = j.size() == n.size() ? i : i == n.size() - 1 ? j.size() - 1 : -1;
            b.append(k < 0 ? n.get(i) : plain(j.get(k), n.get(i)));
        }
        if (!b.toString().equals(ne)) return b.toString();
        if (!lost(ja, ne)) return null;
        Matcher m = NE_PARTICLE_REQUEST.matcher(ne);
        if (!m.find()) return null;
        String out = ne.substring(0, m.start()) + "न" + m.group(1) + "नुहोस्" + m.group(2);
        return lost(ja, out) ? null : out;
    }

    /** //magi.534 the same particle before the end: 一人で立たないで、呼んでください -> एक्लै उभिनुहोस् न, बोलाउनुहोस् (please stand up alone, call me),
     *  立たないでください。呼んでください -> उठ्नुहोस् न। बोलाउनुहोस्।: the ban had become a request. */
    private static final Pattern NE_PARTICLE_WITHIN = Patterns.of("(?:^|(?<=\\s))([\\u0900-\\u0963]+?)(?:(?:नुहोला|नुहोस्|नुस्)\\s+न|नुहोस्नो)(?=\\s*[,;])");
    /** the ban comes first (座って、触らないで: the particle may be on the first request); 〜ず、 as {@link JaRequests#notButDo} reads it, so 必ず is none */
    private static final Pattern JA_NOT_BUT_DO = Patterns.of("^[^、。！!？?]*(?:[はがので]、[^、。！!？?]*)?ないで、?[^。！!？?]*(?:(?:くだ|下)さい|お願い|て(?:ね|よ)?[。！!\\s]*$)");

    /** sentence by sentence, when both have as many; null when there is nothing to change */
    private static String particles(String ja, String ne) {
        List<String> j = sentences(ja), n = sentences(ne);
        if (j.size() != n.size()) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.size(); i++) {
            String s = n.get(i);
            if (!neAsksNotTo(s) && !NeAnalyzer.hasNegation(s)) {
                if (jaAsksNotTo(j.get(i))) { if (n.size() > 1) s = NE_PARTICLE_REQUEST.matcher(s).replaceFirst("न$1नुहोस्$2"); }
                else if (JA_NOT_BUT_DO.matcher(JaRequests.notButDo(j.get(i))).find()) s = NE_PARTICLE_WITHIN.matcher(s).replaceFirst("न$1नुहोस्");
            }
            b.append(s);
        }
        return b.toString().equals(ne) ? null : b.toString();
    }

    /** 忘れてもいいですよ: बिर्सिनु हुँदैन (you must not forget) -> बिर्सिन सक्नुहुन्छ; 全部食べなくてもいいです: सबै नखानु पर्दैन (you need not
     *  leave it), सबै खानु हुँदैन -> सबै खानु पर्दैन. Null when there is nothing to change, or when more than that is said ({@link #JA_MORE}). */
    private static String free(String ja, String ne) {
        Matcher m = NE_LAST_NOT.matcher(ne);
        if (!m.find() || JA_MORE.matcher(JA_FREE.matcher(ja).replaceFirst("")).find() ||
                 NE_MORE.matcher(NE_YES.matcher(ne.substring(0, m.start())).replaceFirst("")).find()) return null;
        String verb = m.group(1);
        boolean needNot = m.group(2).endsWith("पर्दैन") || m.group(2).endsWith("पर्छ");
        if (!needNot && JA_MAY.matcher(ja).find()) return ne.substring(0, m.start()) + verb + "न सक्नुहुन्छ" + ne.substring(m.end());
        if (needNot && !negated(verb) || !JA_NEED_NOT.matcher(ja).find()) return null;
        return ne.substring(0, m.start()) + (negated(verb) ? verb.substring(1) : verb) + "नु पर्दैन" + ne.substring(m.end());
    }

    private static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = SENTENCE.matcher(text);
        while (m.find()) if (!m.group().trim().isEmpty()) out.add(m.group());
        return out;
    }

    /** The request and then its ban: 部屋から出て行かないでください -> कोठाबाट निस्कनुहोस्, कृपया नगर्नुहोस् (leave the room, please do not), 階段を降りて行かないでください ->
     *  सिँढीबाट तल ओर्लनुहोस्, नजानुहोस् (go down, do not go), with no mark, as the ban is there (the Windows version's neg_request::do_then_not). */
    private static final Pattern NE_DO_THEN_NOT = Patterns.of("(?:^|(?<=\\s))([\\u0900-\\u0963]+)नुहोस्\\s*[,।]?\\s*(?:कृपया\\s+)?(?:यसो\\s+|त्यसो\\s+)?न(गर्|जा|आउ)नुहोस्(?=(?:\\s+(?:है|न|नि))?\\s*$)");
    /** one doing with 行く or 来る: 降りて行かないで */
    private static final Pattern JA_GO_ON = Patterns.of("[てで](?:行か|いか|来|こ)ないで(?:ください|下さい|ね|よ)*$");
    /** something else is asked for first: 座って、触らないでください */
    private static final Pattern JA_FIRST_DO = Patterns.of("[てで]、|ください.|下さい.");

    /** निस्कनुहोस्, कृपया नगर्नुहोस् -> ननिस्कनुहोस्; null when two things are said */
    private static String doThenNot(String ja, String end) {
        Matcher m = NE_DO_THEN_NOT.matcher(end);
        if (JA_FIRST_DO.matcher(ja).find() || !m.find() || !m.group(2).equals("गर्") && !JA_GO_ON.matcher(ja).find()) return null;
        return end.substring(0, m.start()) + (negated(m.group(1)) ? "" : "न") + m.group(1) + "नुहोस्" + end.substring(m.end());
    }

    private static final Pattern JA_TOUCH = Patterns.of("触(?:ら|れ)ないで"), JA_FEED = Patterns.of("(?:食べさせ|飲ませ)ないで");
    private static final Pattern NE_LET_TOUCH = Patterns.of("(?<=^|\\s)छुन नदिनुहोस्"), NE_LET_FEED = Patterns.of("(?<=^|\\s)खुवाउन नदिनुहोस्");
    private static final Pattern NE_TWICE = Patterns.of("(?<=^|\\s)नन(?=(?:खा|खुवाउ|पिउ|पि|छु|जा|गर्|लगाउ|हटाउ|सुत्|उठ्|चढ्)नुहोस्)");

    /** 傷に触らないでください -> चोटलाई छुन नदिनुहोस् (do not let it be touched) -> नछुनुहोस्, 食べさせないで -> खुवाउन नदिनुहोस् (do not let them feed) ->
     *  नखुवाउनुहोस्; and न written twice, ननखानुहोस्, which is no word (ननिस्कनुहोस् is one). The Windows version's neg_request::let_not. */
    private static String letNot(String ja, String end) {
        String t = NE_TWICE.matcher(end).replaceFirst("न");
        if (JA_TOUCH.matcher(ja).find()) t = NE_LET_TOUCH.matcher(t).replaceFirst("नछुनुहोस्");
        return JA_FEED.matcher(ja).find() ? NE_LET_FEED.matcher(t).replaceFirst("नखुवाउनुहोस्") : t;
    }

    /** झ्याल नखोल्नु हुँदैन -> झ्याल नखोल्नुहोस्, ढोका नबन्द गर्नु नहुन्छ -> ढोका बन्द नगर्नुहोस्, यहाँ खानु नपर्छ -> यहाँ नखानुहोस्; one
     *  negation (खानु हुँदैन, चिन्ता नगर्नुहोस्) stays, only नहुन्छ, नहुनेछ are written हुँदैन. */
    private static String plain(String ja, String ne) {
        String asked = ja.replaceFirst("[。！!\\s]*$", "");
        if (!JA_NOT_TO_END.matcher(asked).find()) return ne;
        String end = ne.replaceFirst("[।?？!！.\\s]*$", ""), stop = ne.substring(end.length());
        String once = doThenNot(asked, end);
        if (once != null) return once + stop;
        String self = letNot(asked, end);
        if (!self.equals(end)) return self + stop;
        Matcher m = NE_NOT_NOT.matcher(end);
        if (!m.find()) return NE_NOT_NOUN.matcher(end).replaceFirst("$1$2न$3") + stop;
        String before = end.substring(0, m.start()), verb = m.group(1), after = end.substring(m.end()) + stop;
        boolean odd = m.group(2).equals("नहुन्छ") || m.group(2).equals("नहुनेछ"), mustNot = m.group(2).startsWith("हु") || odd;
        String one = odd ? end.substring(0, m.start(2)) + "हुँदैन" + after : ne;
        if (verb.equals("गर्")) {
            Matcher noun = NE_LAST_WORD.matcher(before);
            if (noun.find() && negated(noun.group(1))) before = before.substring(0, noun.start()) + noun.group(1).substring(1) + noun.group(2);
            else if (mustNot) return one;
            return before + "नगर्नुहोस्" + after;
        }
        if (negated(verb)) return before + verb + "नुहोस्" + after;
        return mustNot ? one : before + "न" + verb + "नुहोस्" + after;
    }

    /** न and a letter (नखोल्, नबन्द), as the validator reads it; नष्ट (destroyed) is a word of its own, निकाल् has no negation. */
    private static boolean negated(String word) {
        return word.length() > 2 && word.startsWith("न") && !word.startsWith("नष्ट") && NeAnalyzer.hasNegation(word);
    }
}
