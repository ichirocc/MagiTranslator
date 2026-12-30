package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.ir.Person;
import nie.translator.rtranslator.jane.ir.Traps;
import nie.translator.rtranslator.jane.ir.Currency;
import nie.translator.rtranslator.jane.ir.IrText;
import nie.translator.rtranslator.jane.ir.JaAnalyzer;
import nie.translator.rtranslator.jane.ir.LanguageIR;
import nie.translator.rtranslator.jane.ir.Modality;
import nie.translator.rtranslator.jane.ir.NeAnalyzer;
import nie.translator.rtranslator.jane.ir.Places;
import nie.translator.rtranslator.jane.ir.Tense;
import nie.translator.rtranslator.jane.ir.WhConcept;

/**
 * Detects meaning errors that string similarity cannot see. Each issue is "hard" (the candidate is
 * very likely wrong) or "soft". JaNeTranslator ranks candidates lexicographically: fewer hard issues
 * first, then the quality score (same acceptance idea as the MAGI optimizer: HARD -> score).
 *
 * Meaning checks compare the Stage 1 Language IR of the source with that of the candidate
 * (jane.ir: JaAnalyzer / NeAnalyzer). Only string-level checks (empty, leftover script, terms) work
 * on the raw text here.
 */
public final class TranslationValidator {

    /** ne -> ja: the Japanese says "no" without ない (だめ, 防ぐ, 〜な！, だけでなく, いいえ, まだです ...). */
    static final java.util.regex.Pattern JA_NEG_MEANING = Patterns.of("ませんか|だめ|思わぬ|なけれ|苦手|よかったら|ないように|ううん|ダメ|駄目|いいえ|^いえ|[、。\\s]いえ[、。]|けっこう|結構|まだ(?:です|[。]|$)|嫌い|きらい|防[ぐぎ]|避け|づらい|にくい|違[いうっ]|おかしい|悪い|わるい|不在|無意識|残念|大丈夫|ゆっくりで|[るぐむぶつすくう]な[！!]|[るぐむぶつすく]なって|せず(?![っつ])|(?:(?<=[^あ絶敢]え)|(?<=[けげてねべめれ])|(?<=でき)|(?<=起き)|(?<=足り))ず(?=[一-龯])|でなく|いやです|やめた方|久しぶり|不足|不勉強|拒否|席を外|予防|平気|禁食|滑り止め|洗い残し|抜けて|しか[^。！？]{0,12}?(?:ない|ません)|まだなん|遠慮しておきます|遠慮します|(?<!よう)に気をつけ");

    /** magi.180: a "cannot" form in Japanese (potential + ない) and "difficult" in the Nepali say the same */
    static final java.util.regex.Pattern JA_POTENTIAL_NEG = Patterns.of("(?:られ|[えけげせねべめれ])(?:ない(?!で(?![すし]))|ません)|そうに(?:ない|ありません|もない)");
    static final java.util.regex.Pattern NE_DIFFICULT = Patterns.of("गाह्रो|मुस्किल|कठिन");

    static final java.util.regex.Pattern NE_DIRECTION = Patterns.of("उत्तर|दक्षिण|पूर्व|पश्चिम");

    private static final java.util.regex.Pattern NE_ANSWER_NO = Patterns.of("^\\s*(?:होइन|हैन|अहँ|अँह|अहं)\\s*[,،।]?\\s*");
    private static final java.util.regex.Pattern JA_ANSWER_NO = Patterns.of("^\\s*(?:いいえ|いえ|(?:いや)+)\\s*[、,。]?\\s*");

    /** A leading いいえ only covers the Nepali "no" word: if the rest of the Nepali is negated too, the rest of the Japanese must be. */
    static String jaForNegCover(String ne, String ja) {
        String rest = NE_ANSWER_NO.matcher(ne).replaceFirst("");
        if (!rest.equals(ne) && nie.translator.rtranslator.jane.ir.NeAnalyzer.hasNegation(rest)) return JA_ANSWER_NO.matcher(ja).replaceFirst("");
        return ja;
    }

    /** magi.412: the same blanks on the JVM (ASCII \\s) and on Android (ICU, Unicode \\s): the class is spelled out, with NBSP and the full-width space */
    static final String WS = "[ \\t\\n\\u000B\\f\\r\\u00A0\\u3000]";
    private static final java.util.regex.Pattern JA_ANSWER_IYA = Patterns.of("^" + WS + "*(?:いや)+" + WS + "*[、,。]");
    /** the "no" as an answer word of its own: a separator must follow (not होइन भने / होइनन् / होइन यो ...) */
    private static final java.util.regex.Pattern NE_ANSWER_NO_ALONE = Patterns.of("^" + WS + "*(?:होइन|हैन|अहँ|अँह|अहं)" + WS + "*[,،।]" + WS + "*");

    /** #28: a leading いや、/ いやいや、 is the "no" of a leading होइन, only when the rest of the Nepali is not negated. */
    static boolean answerNoKept(String ne, String ja) {
        String rest = NE_ANSWER_NO_ALONE.matcher(ne).replaceFirst("");
        return !rest.equals(ne) && !nie.translator.rtranslator.jane.ir.NeAnalyzer.hasNegation(rest) && JA_ANSWER_IYA.matcher(ja).find();
    }

    private static final java.util.regex.Pattern JA_SWALLOW_WHOLE = Patterns.of("丸[飲呑]み");
    private static final java.util.regex.Pattern NE_UNCHEWED = Patterns.of("नचपाई(?:कन)?");

    /** #28: नचपाई निल्नु (swallow without chewing) = 丸飲み: the only negation of the Nepali is that adverb. */
    static boolean swallowWholeKept(String ne, String ja) {
        if (!JA_SWALLOW_WHOLE.matcher(ja).find()) return false;
        String rest = NE_UNCHEWED.matcher(ne).replaceAll("");
        return !rest.equals(ne) && !nie.translator.rtranslator.jane.ir.NeAnalyzer.hasNegation(rest);
    }

    // every candidate of one request is checked against the same source: its IR (immutable) is analysed once per
    // thread instead of once per candidate. One entry per direction, keyed by the exact source text.
    private static final ThreadLocal<Object[]> LAST_JA = new ThreadLocal<>(), LAST_NE = new ThreadLocal<>();

    private static nie.translator.rtranslator.jane.ir.LanguageIR sourceJa(String text) {
        Object[] c = LAST_JA.get();
        if (c != null && c[0].equals(text)) return (nie.translator.rtranslator.jane.ir.LanguageIR) c[1];
        nie.translator.rtranslator.jane.ir.LanguageIR ir = JaAnalyzer.analyze(text);
        LAST_JA.set(new Object[]{text, ir});
        return ir;
    }

    private static nie.translator.rtranslator.jane.ir.LanguageIR sourceNe(String text) {
        Object[] c = LAST_NE.get();
        if (c != null && c[0].equals(text)) return (nie.translator.rtranslator.jane.ir.LanguageIR) c[1];
        nie.translator.rtranslator.jane.ir.LanguageIR ir = NeAnalyzer.analyze(text);
        LAST_NE.set(new Object[]{text, ir});
        return ir;
    }

    public enum Kind { NUMBER_LOST, NUMBER_ADDED, NUMBER_ORDER_CHANGED, COUNTER_MISMATCH, NEGATION_LOST, NEGATION_ADDED, TERM_MISSING, UNTRANSLATED_SOURCE_SCRIPT, EMPTY, QUESTION_LOST, REPETITION,
        // ne->ja meaning checks (checkNeToJaMeaning)
        QUESTION_WORD_LOST, CURRENCY_MISMATCH, PLACE_MISSING, PLACE_ADDED,
        /** ja->ne agreement (IR-lite, SPEC v2 part 2): the candidate dropped what the Japanese predicate states */
        WH_LOST, OBLIGATION_LOST, REQUEST_LOST, PAST_LOST, CONJECTURE_LOST, PERMISSION_LOST, NAME_EXTRA_VOWEL,
        /** ja states the speaker's own action, the candidate tells the listener to do it (zero-pronoun reversal) */
        PERSON_REVERSED,
        /** everyday traps: もう少し as finished, 貸す/借りる swapped (hard); medicine with पिउनु (soft) */
        ADVERB_REVERSED, DIRECTION_REVERSED, MEDICINE_VERB,
        /** OJT traps: guidance turned into its opposite (hard); 見守る reduced to a plain look (soft) */
        GUIDANCE_REVERSED, WATCH_OVER_LOST,
        /** care words swapped: かゆい as pain, 飲ませて as eat-yourself, 休憩 as day off */
        CARE_WORD_SWAPPED,
        /** polysemous care word in the wrong sense (soft): 熱を下げる as take away, 布団をかける as phone */
        WORD_SENSE,
        /** opposite words swapped (hard): 昨日 as भोलि, 右 as बायाँ, 朝 as बेलुका, 熱い as चिसो */
        ANTONYM_SWAPPED,
        /** ne->ja: "can I or not" turned into a flat refusal */
        ALTERNATIVE_LOST,
        /** seasonal: 熱中症 as fever, heater off as on, getting cold as make cold */
        SEASONAL_REVERSED,
        /** a short answer whose meaning the question decided (JaAnswer.clarify) came out the other way: a decline as a yes, a consent as a refusal */
        ANSWER_FLIPPED }

    public static final class Issue {
        public final Kind kind;
        public final boolean hard;
        public final String detail;
        Issue(Kind kind, boolean hard, String detail) { this.kind = kind; this.hard = hard; this.detail = detail; }
        @Override public String toString() { return (hard ? "HARD " : "soft ") + kind + (detail == null ? "" : "(" + detail + ")"); }
    }

    private static final Pattern JA_SCRIPT = Patterns.of("[\\u3040-\\u30FF\\u4E00-\\u9FFF]");
    private static final Pattern NE_SCRIPT = Patterns.of("[\\u0900-\\u097F]");

    private TranslationValidator() {}

    public static boolean jaHasNegation(String ja) { return JaAnalyzer.hasNegation(ja); }

    public static boolean neHasNegation(String ne) { return NeAnalyzer.hasNegation(ne); }

    /** -Djane.answerDirectionCheck=false turns the answer-direction check off */
    static boolean answerDirectionCheck() { return Boolean.parseBoolean(System.getProperty("jane.answerDirectionCheck", "true")); }

    // Flag only a clear flip: a correct, politely worded answer must not cost a retry / rescue.
    // a "not needed" / "no" in the translation of a decline
    private static final Pattern NE_DECLINE = Patterns.of("पर्दैन|चाहिँदैन|चाहिंदैन|चाहिदैन|चाहिन्न|छैन|होइन|नचाहिने|नपर्ने|पर्नेछैन|हुँदैन|अहँ|नाइँ");
    private static final Pattern VI_DECLINE = Patterns.of("(?iu)không|khỏi|thôi|chưa cần|(?<!\\p{L})ổn(?!\\p{L})|(được|đủ) rồi|tự làm");
    // "..., được không?" asks: its không is no refusal
    private static final Pattern VI_ASKS = Patterns.of("(?iu)(được|có|phải) không(?=[^\\p{L}]*[?？])");
    // a clear acceptance in the translation of a decline ("धन्यवाद" / "Cảm ơn" alone are ambiguous and are not one)
    private static final Pattern NE_ACCEPT = Patterns.of("^[\\s\"'“]*हुन्छ|लिन्छु|दिनुहोस्|(?<!न)गर्नुहोस्|(?<!न)गरिदिनुहोस्|कृपया");
    private static final Pattern VI_ACCEPT = Patterns.of("(?iu)^[\\s\"'“]*(dạ,?\\s*)?(vâng|được)(?!\\p{L})|(?<!\\p{L})xin(?!\\p{L})(?! (cảm ơn|lỗi))|(?<!\\p{L})nhờ(?!\\p{L})");
    // a refusal at the start, or a prohibition, in the translation of a consent ("no problem" / "doesn't matter" are not one)
    private static final Pattern NE_REFUSE = Patterns.of("^[\\s\"'“]*(होइन|मिल्दैन|अहँ|नाइँ)|नगर्नुहोस्|नहुने");
    private static final Pattern VI_REFUSE = Patterns.of("(?iu)^[\\s\"'“]*(dạ,?\\s*|xin lỗi,?\\s*)?(không được|không thể|đừng|không\\s*([.!]|,(?!\\s*không (sao|có vấn đề|vấn đề))))");

    /**
     * The answer kept the direction the question gave it: a decline (JaAnswer.Kind.DECLINE) is not turned into a clear
     * acceptance, a consent does not start with a refusal / prohibit. Hard ANSWER_FLIPPED (severity as a lost negation)
     * when flipped; null when fine, for NONE, an empty output (EMPTY covers it), or when switched off. lang: "ne" or "vi".
     * ja->vi reaches it through ViAnswer.
     */
    public static Issue answerDirection(JaAnswer.Kind kind, String out, String lang) {
        if (kind == null || kind == JaAnswer.Kind.NONE || out == null || !answerDirectionCheck()) return null;
        boolean flipped = MagiText.test("flipped", () -> flippedJava(kind, out, lang), kind.name(), out, "vi".equals(lang) ? "vi" : "ne");
        return flipped ? new Issue(Kind.ANSWER_FLIPPED, true, kind == JaAnswer.Kind.DECLINE ? "decline" : "consent") : null;
    }

    private static boolean flippedJava(JaAnswer.Kind kind, String out, String lang) {
        String t = IrText.nfc(out.trim());
        if (t.isEmpty()) return false;
        boolean vi = "vi".equals(lang);
        if (kind == JaAnswer.Kind.DECLINE) {
            boolean neg = vi ? VI_DECLINE.matcher(VI_ASKS.matcher(t).replaceAll("")).find() : (NE_DECLINE.matcher(t).find() || NeAnalyzer.hasNegation(t));
            boolean accept = (vi ? VI_ACCEPT : NE_ACCEPT).matcher(t).find();
            return accept && !neg;
        }
        return (vi ? VI_REFUSE : NE_REFUSE).matcher(t).find();
    }

    /** ja -> ne */
    public static List<Issue> validateJaToNe(String sourceJa, String ne, List<String> requiredTargets) {
        List<String> fields = new ArrayList<>(java.util.Arrays.asList(sourceJa, ne));
        if (requiredTargets != null) fields.addAll(requiredTargets);
        return check("check_ne", () -> jaToNe(sourceJa, ne, requiredTargets), fields);
    }

    private interface Check { List<Issue> run(); }

    /** `jv`'s issues, or the Rust's (MagiText) */
    private static List<Issue> check(String kind, Check jv, List<String> fields) {
        if (MagiText.mode() == MagiText.OFF || fields.contains(null)) return jv.run();
        String found = MagiText.pick(kind, () -> {
            StringBuilder b = new StringBuilder();
            for (Issue i : jv.run()) b.append(i.kind).append('\t').append(i.hard ? "1" : "").append('\t').append(i.detail == null ? "" : "+" + i.detail).append('\n');
            return b.toString();
        }, fields.toArray(new String[0]));
        List<Issue> issues = new ArrayList<>();
        for (String l : found.split("\n")) {
            String[] f = l.split("\t", 3);
            if (f.length == 3) issues.add(new Issue(Kind.valueOf(f[0]), f[1].equals("1"), f[2].isEmpty() ? null : f[2].substring(1)));
        }
        return issues;
    }

    private static List<Issue> jaToNe(String sourceJa, String ne, List<String> requiredTargets) {
        List<Issue> issues = new ArrayList<>();
        if (ne == null || ne.trim().isEmpty()) { issues.add(new Issue(Kind.EMPTY, true, null)); return issues; }
        return compareJaToNe(sourceJa(sourceJa), NeAnalyzer.analyze(ne), requiredTargets, issues);
    }

    /** ja -> ne, on IRs already built (the source IR can be reused across candidates). */
    public static List<Issue> compareJaToNe(LanguageIR src, LanguageIR tgt, List<String> requiredTargets, List<Issue> issues) {
        String ne = tgt.originalText;
        checkNumbers(src.numbersNormalized, withMonths(src.originalText, ne, tgt.numbersNormalized), issues);   // 三人 = 3, and एक्लै (alone) = 1 for 一人で
        //magi.180: 都合がつけられない / 飲み込めない / 間に合いそうにない -> गाह्रो (difficult): the usual Nepali for "cannot"
        if (src.negated && !tgt.negated && jaHasNegation(SameMeaning.restJa(src.originalText, ne)) && !(JA_POTENTIAL_NEG.matcher(src.originalText).find() && NE_DIFFICULT.matcher(ne).find())) issues.add(new Issue(Kind.NEGATION_LOST, true, null));
        Issue flip = answerDirection(JaAnswer.kindOf(src.originalText), ne, "ne");
        if (flip != null) { issues.removeIf(i -> i.kind == Kind.NEGATION_LOST); issues.add(flip); }   // the more precise of the two
        if (!src.negated && tgt.negated) issues.add(new Issue(Kind.NEGATION_ADDED, false, null));   // soft: idioms like "大丈夫です" may surface as negated forms
        if (requiredTargets != null) for (String t : requiredTargets) if (!containsTermLoose(ne, t)) issues.add(new Issue(Kind.TERM_MISSING, true, t));
        if (JA_SCRIPT.matcher(ne).find()) issues.add(new Issue(Kind.UNTRANSLATED_SOURCE_SCRIPT, true, null));
        if (src.question && !tgt.question) issues.add(new Issue(Kind.QUESTION_LOST, false, null));
        checkAgreementJaToNe(src, tgt, issues);
        checkCurrencyJaToNe(src, tgt, issues);
        String unit = SafetyCheck.enabled() ? UnitCheck.wrong(src.originalText, ne) : null;   // 64回/分 as 64 minutes, 2錠 as 2 days
        if (unit != null) issues.add(new Issue(Kind.COUNTER_MISMATCH, true, unit));
        return issues;
    }

    /** Nepali month names (English months), index = month - 1; spelling variants seen in PLaMo output */
    private static final Pattern[] NE_MONTHS = new Pattern[12];
    static {
        String[] m = {"जनवरी", "फेब्रुअरी|फेब्रुवरी|फेब्रुअरि", "मार्च", "अप्रिल|अप्रैल", "मे", "जुन|जून",
                "जुलाई|जुलाइ", "अगस्ट|अगस्त|अगष्ट", "सेप्टेम्बर|सेप्टेम्बर|सेप्टेम्वर", "अक्टोबर|अक्टुबर|अक्टोम्बर",
                "नोभेम्बर|नोवेम्बर", "डिसेम्बर|दिसम्बर"};
        //a case ending may follow (डिसेम्बरमा = in December, from 12月に), and so may the danda
        for (int i = 0; i < 12; i++) NE_MONTHS[i] = Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:" + m[i] + ")(?:मा|को|देखि|सम्म|बाट)?(?![\\u0900-\\u0963\\u0966-\\u097F])");
    }
    private static final Pattern JA_MONTH = Patterns.of("(?<![0-9])(1[0-2]|[1-9])月");

    /**
     * 12月 is डिसेम्बर in Nepali, with no numeral: the month numbers of the source whose month name the candidate
     * writes count as kept (device magi.91: 12月5日 -> डिसेम्बर ५ was flagged NUMBER_LOST).
     */
    static List<String> withMonths(String ja, String ne, List<String> neNumbers) {
        if (ja == null || ne == null) return neNumbers;
        java.util.regex.Matcher m = JA_MONTH.matcher(nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(ja));
        List<String> out = null;
        while (m.find()) {
            int month = Integer.parseInt(m.group(1));
            //the numeral already there (५ मार्च ३): nothing to add
            if (neNumbers.contains(m.group(1)) || !NE_MONTHS[month - 1].matcher(ne).find()) continue;
            if (out == null) out = new ArrayList<>(neNumbers);
            out.add(m.group(1));
        }
        return out == null ? neNumbers : out;
    }

    private static final Pattern NE_YUAN = Patterns.of("युआन|युवान|चिनियाँ\\s*युआन");

    /** ja -> ne currency: 円 must stay येन, and no other currency may appear (jn12 「500円」 -> 「५०० युआन」). */
    static void checkCurrencyJaToNe(LanguageIR src, LanguageIR tgt, List<Issue> issues) {
        if (src.currencies.contains(Currency.YEN) && !tgt.currencies.contains(Currency.YEN)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "येन"));
        if (src.currencies.contains(Currency.RUPEE) && !tgt.currencies.contains(Currency.RUPEE)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "रुपैयाँ"));
        if (!src.currencies.contains(Currency.RUPEE) && tgt.currencies.contains(Currency.RUPEE)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "रुपैयाँ"));
        if (!src.currencies.contains(Currency.DOLLAR) && tgt.currencies.contains(Currency.DOLLAR)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "डलर"));
        if (src.currencies.contains(Currency.DOLLAR) && !tgt.currencies.contains(Currency.DOLLAR)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "डलर"));
        if (!src.currencies.contains(Currency.YEN) && tgt.currencies.contains(Currency.YEN)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "येन"));
        if (NE_YUAN.matcher(tgt.originalText).find()) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "युआन"));
    }

    /** ne -> ja */
    public static List<Issue> validateNeToJa(String sourceNe, String ja) {
        return check("check_ja", () -> neToJa(sourceNe, ja), java.util.Arrays.asList(sourceNe, ja));
    }

    private static List<Issue> neToJa(String sourceNe, String ja) {
        List<Issue> issues = new ArrayList<>();
        if (ja == null || ja.trim().isEmpty()) { issues.add(new Issue(Kind.EMPTY, true, null)); return issues; }
        return compareNeToJa(sourceNe(sourceNe), JaAnalyzer.analyze(ja), issues);
    }

    private static final java.util.regex.Pattern NE_ECHO = Patterns.of("([\\u0900-\\u0963\\u0966-\\u097F]{2,})[\\s-]?\\1");

    private static final Pattern NE_SIX_MONTHS = Patterns.of("(?<![0-9०-९.])(?<!(?:साढे|साढ़े|सा\u095Dे)" + WS.replace("]", "-]") + "{0,3})[6६]" + WS + "*महिना");   // साढे ६ महिना = 6.5 months, not 半年 (magi.412; nukta / up to 3 blanks or hyphens magi.419)

    private static final Pattern NE_90_DEG = Patterns.of("(?<![0-9०-९.])(90|९०)\\s*डिग्री");
    private static final Pattern NE_TWO_WEEKS_AGO = Patterns.of("(दुई|२|2)\\s*हप्ता\\s*(अगाडि|अघि|पहिले)");

    /** ६ महिना = 半年: the Japanese has no numeral (KanjiNumber keeps 半年 as text since magi.326), so the 6 counts as kept. */
    static List<String> withHalfYear(String ne, String ja, List<String> jaNumbers) {
        if (ne == null || ja == null) return jaNumbers;
        List<String> out = new ArrayList<>(jaNumbers);
        if (ja.contains("半年") && NE_SIX_MONTHS.matcher(ne).find()) out.add("6");
        //magi.429 (#28): 直角 = ९० डिग्री, 先々週 = दुई हप्ता अगाडि (Japanese words with no numeral; metrics._with_half_year)
        if (ja.contains("直角") && NE_90_DEG.matcher(ne).find()) out.add("90");
        if (ja.contains("先々週") && NE_TWO_WEEKS_AGO.matcher(ne).find()) out.add("2");
        return out;
    }

    /** ne -> ja, on IRs already built. */
    public static List<Issue> compareNeToJa(LanguageIR src, LanguageIR tgt, List<Issue> issues) {
        checkNumbers(src.numbers, withHalfYear(src.originalText, tgt.originalText, tgt.numbersNormalized), issues);   // 三人 in the output = 3 in the source
        if (src.negated && !tgt.negated && neHasNegation(SameMeaning.restNe(src.originalText, tgt.originalText)) && !JA_NEG_MEANING.matcher(jaForNegCover(src.originalText, tgt.originalText)).find() && !answerNoKept(src.originalText, tgt.originalText) && !swallowWholeKept(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.NEGATION_LOST, true, null));
        if (!src.negated && tgt.negated) issues.add(new Issue(Kind.NEGATION_ADDED, false, null));
        if (NE_SCRIPT.matcher(tgt.originalText).find()) issues.add(new Issue(Kind.UNTRANSLATED_SOURCE_SCRIPT, true, null));
        // a 2-letter katakana echo word (ドキドキ) is a translation when the Nepali has an echo word too (ढुकढुक)
        if (tgt.degenerateRepeat && (JaAnalyzer.KATAKANA_LOOP.matcher(tgt.originalText).find() || !NE_ECHO.matcher(src.originalText).find()))
            issues.add(new Issue(Kind.REPETITION, true, null));
        checkNeToJaMeaning(src, tgt, issues);
        String pieces = NePieces.lost(src.originalText, tgt.originalText);   //magi.506: two of a medicine became two days: a dose
        if (pieces != null) issues.add(new Issue(Kind.COUNTER_MISMATCH, true, pieces));
        if (Person.neThirdPersonAsFirst(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.PERSON_REVERSED, true, null));
        if (Person.neToldAsRequest(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.PAST_LOST, true, null));
        if (Traps.alternativeLost(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.ALTERNATIVE_LOST, true, null));
        String unit = pieces != null || !SafetyCheck.enabled() ? null : UnitCheck.wrong(src.originalText, tgt.originalText);
        if (unit != null) issues.add(new Issue(Kind.COUNTER_MISMATCH, true, unit));
        return issues;
    }

    /** magi.429 (#28): a question word inside an instruction to check or report (「कहाँबाट धुवाँ … जाँच गर्नुहोस्」 → 火元を確認して)
     *  is no question of its own: the Japanese may say it with a noun. Kept in sync with metrics._ne_embedded_wh. */
    private static final java.util.regex.Pattern NE_EMBED_AFTER = Patterns.of("(जाँच गर्नुहोस्|जानकारी दिनुहोस्|पक्का भइसकेको)");

    private static final java.util.regex.Pattern NE_SENTENCE_END = Patterns.of("[?？।.!！]");

    static boolean neEmbeddedWh(String src, String surface) {
        int i = src == null || surface == null ? -1 : src.indexOf(surface);
        if (i < 0) return false;
        //magi.431: within the question word's own sentence only (an instruction in the next sentence made a lost
        //question word pass: 「कहाँ जानुहुन्छ? तापक्रम जाँच गर्नुहोस्।」)
        int from = i + surface.length();
        java.util.regex.Matcher s = NE_SENTENCE_END.matcher(src);
        int stop = s.find(from) ? s.start() : src.length();
        return NE_EMBED_AFTER.matcher(src).region(from, stop).find();
    }

    /** ne -> ja meaning checks (question word, currency, place names). All hard: each one is a meaning change. */
    static void checkNeToJaMeaning(LanguageIR src, LanguageIR tgt, List<Issue> issues) {
        for (Map.Entry<WhConcept, String> w : src.whWords.entrySet())
            if (!tgt.whCover.contains(w.getKey()) && !neEmbeddedWh(src.originalText, w.getValue())) issues.add(new Issue(Kind.QUESTION_WORD_LOST, true, w.getValue()));
        if (src.currencies.contains(Currency.RUPEE) && !tgt.currencies.contains(Currency.RUPEE)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "ルピー"));
        if (!src.currencies.contains(Currency.YEN) && tgt.currencies.contains(Currency.YEN)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "円"));
        if (!src.currencies.contains(Currency.DOLLAR) && tgt.currencies.contains(Currency.DOLLAR)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "ドル"));
        if (src.currencies.contains(Currency.YEN) && !tgt.currencies.contains(Currency.YEN)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "円"));
        if (src.currencies.contains(Currency.DOLLAR) && !tgt.currencies.contains(Currency.DOLLAR)) issues.add(new Issue(Kind.CURRENCY_MISMATCH, true, "ドル"));
        for (String place : Places.keys()) {
            boolean inSrc = src.places.contains(place);
            if (inSrc && !tgt.places.contains(place)) issues.add(new Issue(Kind.PLACE_MISSING, true, place));
            // a known place in the output that the source never mentions: hallucinated (ネバダ州シアトル)
            if (!inSrc && tgt.placesAsPlace.contains(place)) issues.add(new Issue(Kind.PLACE_ADDED, true, place));
            // 北ネパール for plain नेपाल: an invented direction
            java.util.regex.Matcher dir = Patterns.of("[北南東西]" + java.util.regex.Pattern.quote(place)).matcher(tgt.originalText);
            if (inSrc && dir.find() && !NE_DIRECTION.matcher(src.originalText).find()) issues.add(new Issue(Kind.PLACE_ADDED, true, dir.group()));
        }
        String anto = Traps.antonymSwapped(src.originalText, tgt.originalText, false);
        if (anto != null) issues.add(new Issue(Kind.ANTONYM_SWAPPED, true, anto));
    }

    /** ja -> ne agreement: what the Japanese source states must be expressible by the candidate's forms. */
    static void checkAgreementJaToNe(LanguageIR src, LanguageIR tgt, List<Issue> issues) {
        if (src.question) {
            for (Map.Entry<WhConcept, String> w : src.whWords.entrySet())
                if (!tgt.whCover.contains(w.getKey())) issues.add(new Issue(Kind.WH_LOST, true, w.getValue()));
        }
        if (src.modalities.contains(Modality.OBLIGATION) && !tgt.modalityCover.contains(Modality.OBLIGATION)) issues.add(new Issue(Kind.OBLIGATION_LOST, true, null));
        if (src.modalities.contains(Modality.REQUEST) && !tgt.modalityCover.contains(Modality.REQUEST) && !SameMeaning.requestKept(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.REQUEST_LOST, true, null));
        // softer: these have many renderings, so they only break ties inside the score
        if (src.modalities.contains(Modality.CONJECTURE) && !tgt.modalityCover.contains(Modality.CONJECTURE)) issues.add(new Issue(Kind.CONJECTURE_LOST, false, null));
        if (src.modalities.contains(Modality.PERMISSION) && !tgt.modalityCover.contains(Modality.PERMISSION)) issues.add(new Issue(Kind.PERMISSION_LOST, false, null));
        // past: hard only for a past statement/question whose candidate has no past/perfect form at all
        // (jn14 先生はもう帰られました -> "is at home")
        if (src.tense == Tense.PAST && tgt.tense != Tense.PAST && !SameMeaning.pastKept(src.originalText, tgt.originalText)) issues.add(new Issue(Kind.PAST_LOST, true, null));
        if (Person.jaStatesOwnAction(src.originalText) && Person.neOnlyListenerImperative(tgt.originalText)) issues.add(new Issue(Kind.PERSON_REVERSED, true, null));
        String sj = src.originalText, tn = tgt.originalText;
        if (Traps.adverbReversed(sj, tn)) issues.add(new Issue(Kind.ADVERB_REVERSED, true, null));
        if (Traps.directionReversed(sj, tn)) issues.add(new Issue(Kind.DIRECTION_REVERSED, true, null));
        if (Traps.medicineDrink(sj, tn)) issues.add(new Issue(Kind.MEDICINE_VERB, false, null));
        if (Traps.guidanceReversed(sj, tn)) issues.add(new Issue(Kind.GUIDANCE_REVERSED, true, null));
        if (Traps.watchOverLost(sj, tn)) issues.add(new Issue(Kind.WATCH_OVER_LOST, false, null));
        if (Traps.careWordSwapped(sj, tn)) issues.add(new Issue(Kind.CARE_WORD_SWAPPED, true, null));
        String anto = Traps.antonymSwapped(sj, tn, true);
        if (anto != null) issues.add(new Issue(Kind.ANTONYM_SWAPPED, true, anto));
        String sense = Traps.wordSense(sj, tn);
        if (sense != null) issues.add(new Issue(Kind.WORD_SENSE, false, sense));
        if (Traps.seasonalReversed(sj, tn)) issues.add(new Issue(Kind.SEASONAL_REVERSED, true, null));
        // same number, another counter (3人 -> ३ पटक): soft, a unit can be legitimately restated
        String cm = Traps.counterMismatch(nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(sj), tn);
        if (cm != null) issues.add(new Issue(Kind.COUNTER_MISMATCH, false, cm));
        String loop = Traps.neLoopBeyond(sj, tn);
        if (loop != null) issues.add(new Issue(Kind.REPETITION, true, loop));
    }

    private static void checkNumbers(List<String> a, List<String> b, List<Issue> issues) {
        List<String> rest = new ArrayList<>(b);
        List<String> lost = new ArrayList<>();
        for (String n : a) {
            if (!rest.remove(n)) lost.add(n);
        }
        // "1" is often said without the numeral (एक्लै / 一人で = alone, एकजना = a person, 1日周期 -> दैनिक = daily,
        // एउटा एउटा = one by one): a lost 1 with no other number in its place is soft; 1 -> 2 stays hard
        boolean onlyOnes = !lost.isEmpty() && rest.isEmpty();
        for (String n : lost) if (!n.equals("1")) onlyOnes = false;
        for (String n : lost) issues.add(new Issue(Kind.NUMBER_LOST, !onlyOnes, n));
        for (String n : rest) issues.add(new Issue(Kind.NUMBER_ADDED, false, n));
        // the same numbers in another order (3月5日 -> 5月3日): soft, a word order change can be right
        if (a.size() >= 2 && rest.isEmpty() && a.size() == b.size()) {
            List<String> sa = new ArrayList<>(a), sb = new ArrayList<>(b);
            java.util.Collections.sort(sa); java.util.Collections.sort(sb);
            if (sa.equals(sb) && !a.equals(b)) issues.add(new Issue(Kind.NUMBER_ORDER_CHANGED, false, null));
        }
    }

    /**
     * Term containment that ignores spelling variants the model produces: NFC, candrabindu vs anusvara
     * (काठमाडौँ / काठमाडौं), and full-width vs ASCII for Latin/digits.
     */
    public static boolean containsTerm(String text, String term) {
        if (text == null || term == null) return false;
        return canonTerm(text).contains(canonTerm(term));
    }

    static String canonTerm(String s) { return IrText.canon(s); }

    /**
     * magi.199: a required glossary term, found also in a spelling Nepali writers use for the same word: व्ह / ह्व
     * (व्हीलचियर / ह्वीलचियर, device 12-08 07:19: Nano's answer rejected, PLaMo 1.3-2.6 s instead), long / short i and
     * u (ी/ि, ू/ु, ई/इ, ऊ/उ), nukta, ZWJ / ZWNJ. Only for required terms (TERM_MISSING); containsTerm stays exact for the
     * name checks (an extra-vowel name form must not match the right one). Mirrored in tools/eval/metrics.py term_fold.
     */
    public static boolean containsTermLoose(String text, String term) {
        if (text == null || term == null) return false;
        String t = termFold(text), w = termFold(term);
        if (t.contains(w)) return true;
        //magi.236: a verb term in its dictionary form (पक्का गर्नु, 確認) is written conjugated in a sentence (पक्का
        //गर्नेछु / पक्का गरी): its stem counts. Device 12-10: Nano's right answers were rejected (TERM_MISSING पक्का
        //गर्नु) and the sentence went to PLaMo (7-27 s). The stem is kept only when long enough not to be anywhere
        String stem = verbStem(w);
        if (stem == null) return false;
        //desk check: at the start of a word only (सार is in अनुसार and संसार, which are everywhere); the danda ends a
        //word (।सारेर after a sentence with no space; from MPtranslation)
        for (int i = t.indexOf(stem); i >= 0; i = t.indexOf(stem, i + 1)) {
            char b = i == 0 ? ' ' : t.charAt(i - 1);
            if (b < '\u0900' || b > '\u097F' || b == '\u0964' || b == '\u0965') return true;
        }
        return false;
    }

    /** the stem of a Nepali infinitive (…नु, dropping a halant before it), or null when too short to be specific */
    static String verbStem(String folded) {
        if (folded == null || !folded.endsWith("\u0928\u0941")) return null;
        String s = folded.substring(0, folded.length() - 2);
        if (s.endsWith("\u094D")) s = s.substring(0, s.length() - 1);
        //a phrase (पक्का गर) keeps its first word; one word needs 3 characters of stem (सार; खा, गर alone are everywhere)
        return s.indexOf(' ') > 0 || s.length() >= 3 ? s : null;
    }

    static String termFold(String s) {
        String c = canonTerm(s).replace("\u200D", "").replace("\u200C", "").replace("\u093C", "");
        c = c.replace("\u0935\u094D\u0939", "\u0939\u094D\u0935");   //व्ह -> ह्व
        return c.replace('\u0940', '\u093F').replace('\u0942', '\u0941').replace('\u0908', '\u0907').replace('\u090A', '\u0909');
    }

    public static int hardCount(List<Issue> issues) {
        int c = 0;
        for (Issue i : issues) if (i.hard) c++;
        return c;
    }
}
