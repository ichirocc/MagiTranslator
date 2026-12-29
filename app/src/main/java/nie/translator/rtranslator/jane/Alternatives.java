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
 * a denial, a ban, a request, a question, and who does it. Before that, the model is asked how well the source follows from
 * the wording ({@link Model#score}): one that lost a part of the sentence (「待っていただけますか」 for 「休みませんか」) scores far
 * below the shown translation. Neither can prove that a wording is right: the back translation is for the user to judge by. A word the user prefers is given to the model with {@link #withWord}: the whole sentence is written
 * again around it. Plain Java; the caller holds the engine and decides on which thread.
 */
public final class Alternatives {
    private Alternatives() {}

    /** at most this many wordings are offered, drawn in at most {@link #DRAWS} tries */
    public static final int OFFERED = 3, DRAWS = 6;
    static final float TEMPERATURE = 0.8f;
    /**
     * A wording may hold this much less of the source than the shown translation does (mean log probability per token).
     * Measured with 60 sentences (12-25): wrong ones -0.49 to -3.8, usable ones mostly above -0.4.
     */
    static final float MAX_LOSS = 0.45f;

    /** The translation model. */
    public interface Model {
        /** Temperature 0 takes the most likely text, else the text drawn with {@code seed}; null or empty: none. */
        String complete(String prompt, int maxTokens, float temperature, long seed) throws Exception;
        /** The mean log probability of {@code text} after the prompt; NaN: not known. */
        float score(String prompt, String text) throws Exception;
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
     * @param found gets each wording as soon as it is found (the whole search takes seconds), or null
     */
    public static List<Choice> find(Model model, String src, String tgt, String read, List<Glossary.Term> terms, String shown,
                                    java.util.function.BooleanSupplier stop, java.util.function.Consumer<Choice> found) throws Exception {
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
        String source = Normalizer.normalize(read, Normalizer.Form.NFC);
        float held = Float.NaN;
        try {
            for (int i = 1; i <= DRAWS && out.size() < OFFERED && !stopped(stop); i++) {
                String t = finish(model.complete(prompt, max, TEMPERATURE, i), tgt, read);
                if (t.isEmpty() || !seen.add(key(t)) || !numbersKept(read, t, src, tgt) || reordered(t, shown) || newlyI(t, shown, read)) continue;
                if (Float.isNaN(held)) held = model.score(reverse(src, tgt, shown), source);
                if (model.score(reverse(src, tgt, t), source) < held - MAX_LOSS) continue;   // false when either is not known
                String ja = toJa ? t : back(model, tgt, t);
                if (ja.isEmpty() || !agrees(ja, right)) continue;
                Choice c = new Choice(t, toJa ? "" : ja);
                out.add(c);
                if (found != null) found.accept(c);
            }
        } catch (java.io.IOException e) {
            if (!stopped(stop)) throw e;   // the engine throws when a call is cut off
        }
        return out;
    }

    /** the tries of {@link #again}, and how freely they are drawn */
    static final int AGAIN = 3;
    static final float AGAIN_TEMPERATURE = 0.4f;

    /**
     * A translation marked to be checked, made once more on request ("訳し直す"): the first one drawn in which the checks find
     * nothing; "" when there is none. Not {@link #find}: there the shown translation is the measure, here it is the mistake.
     */
    public static String again(Model model, String src, String tgt, String text, String read, List<Glossary.Term> terms, String shown,
                               java.util.function.BooleanSupplier stop) throws Exception {
        if (read == null || read.trim().isEmpty()) return "";
        boolean toJa = "ja".equals(tgt);
        String prompt = PlamoPrompt.build(src, tgt, read, null, terms, toJa);
        int max = PlamoTranslator.maxTokens(read, toJa, false);
        for (int i = 1; i <= AGAIN && !stopped(stop); i++) {
            String t = finish(model.complete(prompt, max, AGAIN_TEMPERATURE, i), tgt, read);
            if (t.isEmpty() || shown != null && key(t).equals(key(shown)) || !numbersKept(read, t, src, tgt) || ReviewReason.of(src, tgt, text, t) != null) continue;
            if (toJa || agrees(back(model, tgt, t), Collections.singletonList(read))) return t;
        }
        return "";
    }

    /** longer texts would take minutes, and one wording for all of their sentences is not what is wanted */
    static final int MAX_TEXT = 120;

    /** Whether other wordings can be looked for: Japanese on one side, one short text. (The screens ask this before they offer it.) */
    public static boolean offered(String src, String tgt, String text) {
        if (src == null || tgt == null || text == null || src.equals(tgt)) return false;
        boolean pair = "ja".equals(src) ? "ne".equals(tgt) || "vi".equals(tgt) : "ja".equals(tgt) && ("ne".equals(src) || "vi".equals(src));
        String t = text.trim();
        return pair && !t.isEmpty() && t.length() <= MAX_TEXT && t.indexOf('\n') < 0;
    }

    private static boolean stopped(java.util.function.BooleanSupplier stop) { return stop != null && stop.getAsBoolean(); }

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

    public enum WordProblem { EMPTY, NOT_IN_SENTENCE, WRONG_SCRIPT }

    private static final Pattern KANA_KANJI = Patterns.of("[\\u3040-\\u30FF\\u4E00-\\u9FFF]");

    /** Why {@code word} of the sentence cannot be asked for as {@code chosen}; null when it can. */
    public static WordProblem wordProblem(String source, String tgt, String word, String chosen) {
        if (source == null || tgt == null || word == null || chosen == null) return wordJava(source, tgt, word, chosen);
        String p = MagiText.pickOrNull("alt_word", () -> { WordProblem w = wordJava(source, tgt, word, chosen); return w == null ? null : w.name(); }, source, tgt, word, chosen);
        return p == null ? null : WordProblem.valueOf(p);
    }

    private static WordProblem wordJava(String source, String tgt, String word, String chosen) {
        if (word == null || chosen == null || key(word).isEmpty() || key(chosen).isEmpty()) return WordProblem.EMPTY;
        if (!key(source).contains(key(word))) return WordProblem.NOT_IN_SENTENCE;
        boolean devanagari = UserDictionary.hasDevanagari(chosen), japanese = KANA_KANJI.matcher(chosen).find();
        boolean right = "ne".equals(tgt) ? !japanese : "vi".equals(tgt) ? !devanagari && !japanese : !devanagari;   // CT, BMI stay as they are
        return right ? null : WordProblem.WRONG_SCRIPT;
    }

    /** Japanese, reading, Nepali, Vietnamese: the row of the user's glossary for a word chosen in a sentence. */
    public static String[] glossaryRow(String src, String tgt, String word, String chosen) {
        boolean toJa = "ja".equals(tgt);
        String ja = toJa ? chosen : word, other = toJa ? word : chosen, lang = toJa ? src : tgt;
        return new String[]{ja, "", "ne".equals(lang) ? other : "", "vi".equals(lang) ? other : ""};
    }

    /** Whether the Japanese of a rewritten sentence is as negative, asking and numbered as the source; true where there is no Japanese to compare. */
    public static boolean senseKept(String src, String tgt, String text, Choice c) {
        return !"ja".equals(src) || c.back.isEmpty() || agrees(c.back, java.util.Arrays.asList(text, read(src, tgt, text)));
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
        if ("ne".equals(src)) return NeQuotes.mark(SourceWords.neInput(NeNumberNormalizer.forNeJa(PlamoTranslator.written(JaIdioms.hindiToNe(t)))));
        return t;
    }

    /** the prompt that asks for the source language again, given a translation */
    private static String reverse(String src, String tgt, String t) {
        return PlamoPrompt.build(tgt, src, read(tgt, src, t), null, Collections.<Glossary.Term>emptyList(), "ja".equals(src));
    }

    private static String back(Model model, String lang, String text) throws Exception {
        return back(model, lang, "ja", text);
    }

    private static String back(Model model, String lang, String to, String text) throws Exception {
        boolean toJa = "ja".equals(to);
        String read = read(lang, to, text);
        return finish(model.complete(PlamoPrompt.build(lang, to, read, null, FixedTerms.add(lang, to, read, Collections.<Glossary.Term>emptyList()), toJa),
                PlamoTranslator.maxTokens(read, toJa, false), 0, 0), to, read);
    }

    /** a longer line goes the ordinary way, which cuts it into pieces */
    static final int MAX_BACK_LINE = 200;

    /**
     * 逆翻訳: a translation put back into the language it was made from, line by line, for the user to compare. The model is
     * given only the translation: with the conversation it would copy the source from there. Null: not all of it came out.
     */
    public static String backTranslation(Model model, String lang, String to, String text, java.util.function.BooleanSupplier stop) throws Exception {
        if (text == null || text.trim().isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        for (String line : text.trim().split("\\R", -1)) {
            if (stopped(stop)) return null;
            String t = line.trim();
            if (t.length() > MAX_BACK_LINE) return null;
            if (t.codePoints().anyMatch(Character::isLetter)) {   // a number or a price stays as it is
                t = back(model, lang, to, t);
                if (t.isEmpty()) return null;
            }
            if (out.length() > 0) out.append('\n');
            out.append(t);
        }
        return out.toString();
    }

    private static String finish(String out, String tgt, String source) {
        String t = PlamoPrompt.clean(Normalizer.normalize(out == null ? "" : out, Normalizer.Form.NFC));
        if (t.indexOf('\n') >= 0) return "";
        return "ja".equals(tgt) ? AddedDay.without(source, JaNeTranslator.finishJa(t)) : "ne".equals(tgt) ? NeDigits.shown("ne", JaNeTranslator.finishNe(t, source)) : t;
    }

    /**
     * letters and digits only, in one case, digits in one script, and the Nepali letters that are written either way as one
     * (ँ / ं, ि / ी, ु / ू, श / ष / स): two wordings that differ only in spelling are one
     */
    static String key(String s) {
        String t = arabic(Normalizer.normalize(s, Normalizer.Form.NFKC)).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
        return t.replace('\u0901', '\u0902').replace('\u0940', '\u093F').replace('\u0942', '\u0941').replace('\u0908', '\u0907')
                .replace('\u090A', '\u0909').replace('\u0936', '\u0938').replace('\u0937', '\u0938');
    }

    private static String arabic(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= '\u0966' && c <= '\u096F' ? (char) (c - '\u0966' + '0') : c);
        }
        return b.toString();
    }

    private static final Pattern DIGITS = Patterns.of("[0-9]+(?:[.:][0-9]+)?");

    /** in the order they are said: 「130 の 80」 is not 「80 の 130」 */
    private static List<String> numbers(String s) {
        List<String> n = new ArrayList<>();
        String t = arabic(Normalizer.normalize(s, Normalizer.Form.NFKC));
        Matcher m = DIGITS.matcher(t.replaceAll("(?<=[0-9])[,.](?=[0-9]{3}(?![0-9]))", "").replaceAll("(?<=[0-9])時(?=[0-9])|(?<=[0-9])giờ (?=[0-9])", ":"));
        while (m.find()) n.add(m.group());
        return n;
    }

    /** between Japanese and Nepali by the validator of the ordinary translation; Vietnamese: every number of the source is there */
    static boolean numbersKept(String read, String t, String src, String tgt) {
        return MagiText.test("alt_numbers", () -> numbersJava(read, t, src, tgt), read, t, src, tgt);
    }

    private static boolean numbersJava(String read, String t, String src, String tgt) {
        if ("vi".equals(src) || "vi".equals(tgt)) {
            List<String> there = numbers(t);
            for (String n : numbers(read)) if (!there.remove(n)) return false;
            return true;
        }
        for (TranslationValidator.Issue i : JaNeTranslator.validate(read, t, Collections.<String>emptyList(), tgt)) if (i.hard) return false;
        return true;
    }

    /** the numbers of the shown translation in another order (130 trên 80, 80 trên 130): the Japanese may hide it */
    static boolean reordered(String t, String shown) {
        return MagiText.test("alt_order", () -> reorderedJava(t, shown), t, shown);
    }

    private static boolean reorderedJava(String t, String shown) {
        List<String> a = numbers(t), b = numbers(shown);
        if (a.equals(b)) return false;
        Collections.sort(a);
        Collections.sort(b);
        return a.equals(b);
    }

    private static final Pattern I_THERE = Patterns.of("(?:^|[ ,])(?:म|मैले|मलाई|मेरो|tôi)(?=[ ,.?!।]|$)");

    /** Japanese leaves out who does it: a wording that says "I" where neither the source nor the shown translation does */
    static boolean newlyI(String t, String shown, String read) {
        return MagiText.test("alt_i", () -> newlyIJava(t, shown, read), t, shown, read);
    }

    private static boolean newlyIJava(String t, String shown, String read) {
        return I_THERE.matcher(t.toLowerCase(Locale.ROOT)).find() && !I_THERE.matcher(shown.toLowerCase(Locale.ROOT)).find()
                && !I_THERE.matcher(read.toLowerCase(Locale.ROOT)).find() && !I.matcher(read).find();
    }

    /** says the same as one of {@code right}, and names no other person as the doer than any of them (私が for あなたが) */
    static boolean agrees(String ja, List<String> right) {
        List<String> a = new ArrayList<>(right);
        a.add(0, ja);
        return MagiText.test("alt_agrees", () -> agreesJava(ja, right), a.toArray(new String[0]));
    }

    private static boolean agreesJava(String ja, List<String> right) {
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
