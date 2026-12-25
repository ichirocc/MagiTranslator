package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Other wordings of a translation, on request (代案, the user 2026-12-25): the model draws a few translations of the same
 * sentence instead of its most likely one, those that say something else than the shown one are dropped, and each of the
 * rest is given with its translation back into Japanese, because the user reads neither Nepali nor Vietnamese.
 * "Something else" is read from the Japanese of both (the alternative and the shown translation, or the source): numbers,
 * a denial, a ban, a request, a question, and who does it. It cannot prove that a wording is right: the back translation is
 * for the user to judge by. A word the user prefers is given to the model with {@link #withWord}: the whole sentence is written
 * again around it. Plain Java; the caller holds the engine and decides on which thread.
 */
public final class Alternatives {
    private Alternatives() {}

    /** at most this many wordings are offered, drawn in at most {@link #DRAWS} tries */
    public static final int OFFERED = 3, DRAWS = 6;
    static final float TEMPERATURE = 0.8f;

    /** The translation model: temperature 0 takes the most likely text, else the text drawn with {@code seed}; null or empty: none. */
    public interface Model {
        String complete(String prompt, int maxTokens, float temperature, long seed) throws Exception;
    }

    public static final class Choice {
        public final String text;
        /** its Japanese ("" when the text is Japanese itself) */
        public final String back;
        Choice(String text, String back) { this.text = text; this.back = back; }
    }

    /**
     * @param read what the model reads for the source ({@link #read})
     * @param shown the translation on the screen: never offered again
     * @param stop asked between the calls (the screen was closed, somebody speaks): what was found so far is returned
     */
    public static List<Choice> find(Model model, String src, String tgt, String read, List<Glossary.Term> terms, String shown,
                                    java.util.function.BooleanSupplier stop) throws Exception {
        List<Choice> out = new ArrayList<>();
        if (read == null || read.trim().isEmpty() || shown == null || shown.trim().isEmpty()) return out;
        boolean toJa = "ja".equals(tgt);
        String prompt = PlamoPrompt.build(src, tgt, read, null, terms, toJa);
        int max = PlamoTranslator.maxTokens(read, toJa, false);
        Set<String> seen = new HashSet<>();
        seen.add(key(shown));
        List<String> right = new ArrayList<>();   // what a wording has to say, in Japanese
        right.add(toJa ? shown : back(model, tgt, shown));
        if ("ja".equals(src)) right.add(read);
        for (int i = 1; i <= DRAWS && out.size() < OFFERED; i++) {
            if (stop != null && stop.getAsBoolean()) break;
            String t = finish(model.complete(prompt, max, TEMPERATURE, i), tgt, read);
            if (t.isEmpty() || !seen.add(key(t)) || !numbersKept(read, t, src, tgt)) continue;
            String ja = toJa ? t : back(model, tgt, t);
            if (ja.isEmpty() || !agrees(ja, right)) continue;
            out.add(new Choice(t, toJa ? "" : ja));
        }
        return out;
    }

    /** The sentence written again with {@code chosen} for {@code word} of the source; null when it does not come out. */
    public static Choice withWord(Model model, String src, String tgt, String read, List<Glossary.Term> terms, String word, String chosen) throws Exception {
        if (word == null || chosen == null || word.trim().isEmpty() || chosen.trim().isEmpty()) return null;
        List<Glossary.Term> all = new ArrayList<>();
        all.add(Glossary.Term.hint(word.trim(), chosen.trim()));
        if (terms != null) for (Glossary.Term t : terms) if (!t.source.contains(word.trim()) && !word.contains(t.source)) all.add(t);
        boolean toJa = "ja".equals(tgt);
        String t = finish(model.complete(PlamoPrompt.build(src, tgt, read, null, all, toJa), PlamoTranslator.maxTokens(read, toJa, false), 0, 0), tgt, read);
        if (t.isEmpty() || !key(t).contains(key(chosen)) || !numbersKept(read, t, src, tgt)) return null;
        return new Choice(t, toJa ? "" : back(model, tgt, t));
    }

    /** The source as the model is given it: the rewrites of the ordinary translation that need no conversation. */
    public static String read(String src, String tgt, String text) {
        String t = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC).trim();
        if ("ja".equals(src)) {
            t = ShinshuDialect.toStandard(t);
            return "vi".equals(tgt) ? JaNumberPhrases.forVietnamese(t)
                    : JaNumberPhrases.forNepali(JaBelowZero.apply(JaIdioms.rewrite(JaNormalizer.modernize(JaNormalizer.normalize(t)))));
        }
        if ("vi".equals(src)) return ViNormalizer.forViJa(t);
        if ("ne".equals(src)) return NeQuotes.mark(SourceWords.ne(NeRequests.rewrite(NeNumberNormalizer.forNeJa(PlamoTranslator.written(JaIdioms.hindiToNe(t))))));
        return t;
    }

    private static String back(Model model, String lang, String text) throws Exception {
        String read = read(lang, "ja", text);
        return finish(model.complete(PlamoPrompt.build(lang, "ja", read, null, FixedTerms.add(lang, "ja", read, Collections.<Glossary.Term>emptyList()), true),
                PlamoTranslator.maxTokens(read, true, false), 0, 0), "ja", read);
    }

    private static String finish(String out, String tgt, String source) {
        String t = PlamoPrompt.clean(Normalizer.normalize(out == null ? "" : out, Normalizer.Form.NFC));
        if (t.indexOf('\n') >= 0) return "";
        return "ja".equals(tgt) ? JaNeTranslator.finishJa(t) : "ne".equals(tgt) ? JaNeTranslator.finishNe(t, source) : t;
    }

    /** letters and digits only, in one case: two wordings that differ in a comma or a capital are one */
    static String key(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }

    private static final Pattern DIGITS = Patterns.of("[0-9]+(?:[.:][0-9]+)?");

    private static List<String> numbers(String s) {
        List<String> n = new ArrayList<>();
        String t = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder b = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            b.append(c >= '\u0966' && c <= '\u096F' ? (char) (c - '\u0966' + '0') : c);
        }
        Matcher m = DIGITS.matcher(b.toString().replaceAll("(?<=[0-9])[,.](?=[0-9]{3}(?![0-9]))", "").replaceAll("(?<=[0-9])時(?=[0-9])|(?<=[0-9])giờ (?=[0-9])", ":"));
        while (m.find()) n.add(m.group());
        Collections.sort(n);
        return n;
    }

    /** between Japanese and Nepali by the validator of the ordinary translation; Vietnamese: every number of the source is there */
    private static boolean numbersKept(String read, String t, String src, String tgt) {
        if ("vi".equals(src) || "vi".equals(tgt)) {
            List<String> there = numbers(t);
            for (String n : numbers(read)) if (!there.remove(n)) return false;
            return true;
        }
        for (TranslationValidator.Issue i : JaNeTranslator.validate(read, t, Collections.<String>emptyList(), tgt)) if (i.hard) return false;
        return true;
    }

    /** says the same as one of {@code right}, and names no other person as the doer than any of them (私が for あなたが) */
    private static boolean agrees(String ja, List<String> right) {
        boolean same = false;
        String who = who(ja);
        for (String r : right) {
            if (sense(ja).equals(sense(r))) same = true;
            String other = who(r);
            if (!who.isEmpty() && !other.isEmpty() && !who.equals(other)) return false;
        }
        return same;
    }

    private static String who(String ja) {
        boolean i = I.matcher(ja).find(), you = YOU.matcher(ja).find();
        return i == you ? "" : i ? "I" : "you";
    }

    private static final Pattern BAN = Patterns.of("(?:ないで|ては(?:いけ|だめ|ダメ|なら)|ちゃ(?:いけ|だめ|ダメ)|じゃ(?:いけ|だめ|ダメ)|てはなり|禁止|ないように|べきでは|ないこと)"),
            MUST = Patterns.of("な(?:ければ|くては|きゃ|くちゃ|いと)(?:いけ|なら|なり|だめ|ダメ)"),
            NEED_NOT = Patterns.of("(?:なくても?(?:いい|良い|大丈夫|よい|構)|必要は?(?:ありません|ない)|不要)"),
            NOT_REALLY = Patterns.of("(?:ません(?:でした)?か|ないですか|ないか|じゃない(?:です)?か|かもしれ(?:ません|ない)|すみません|に過ぎ|しか)"),
            DENIAL = Patterns.of("(?:ない|なかった|ません|なく|ず(?:に|、)|無い|無し|なし)"),
            ASKED = Patterns.of("(?:[?？]|か[。?？]?$|の[?？])"),
            REQUEST = Patterns.of("(?:ください|下さい|てくれ|てもらえ|ていただけ|なさい|お願いします|てほしい)"),
            LETS = Patterns.of("(?:ましょう|ませんか|よう(?:よ|ね|か)?[。?？]?$)"),
            I = Patterns.of("(?:私|僕|俺)"), YOU = Patterns.of("(?:あなた|君)");

    /** What must not change between two Japanese wordings, as one string. */
    static String sense(String ja) {
        String t = Normalizer.normalize(ja, Normalizer.Form.NFKC).trim();
        String kind;
        if (NEED_NOT.matcher(t).find()) kind = "need-not";
        else if (MUST.matcher(t).find()) kind = "must";
        else if (BAN.matcher(t).find()) kind = "ban";
        else kind = DENIAL.matcher(NOT_REALLY.matcher(t).replaceAll("")).find() ? "not" : "yes";
        boolean lets = LETS.matcher(t).find(), request = REQUEST.matcher(t).find(), asked = ASKED.matcher(t).find();
        // 休みませんか / 休みましょう / 休みましょうか are one invitation, 〜てもらえますか and 〜てください one request
        String form = kind.equals("ban") ? "" : lets ? "let's" : request ? "please" : asked ? "?" : ".";
        return kind + "|" + form + "|" + numbers(t);
    }
}
