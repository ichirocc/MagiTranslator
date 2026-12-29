package nie.translator.rtranslator.jane.ir;

import nie.translator.rtranslator.jane.Patterns;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.text.Numbers;

import static nie.translator.rtranslator.jane.ir.IrText.NE_CH;
import static nie.translator.rtranslator.jane.ir.IrText.NE_L;
import static nie.translator.rtranslator.jane.ir.IrText.NE_R;

/**
 * Nepali Stage 1 analyzer: word-level rules over NFC Devanagari, no stemmer yet. Separate from
 * JaAnalyzer (SPEC v2 part 2, 2.1): Nepali rules are not derived from Japanese ones.
 */
public final class NeAnalyzer {
    private NeAnalyzer() {}

    // --- negation: suffix forms and the negative prefix न- on verbs
    private static final Pattern NEG_WORD = Patterns.of(
            "(छैन|छैनन्|छैनौं|छैनौ|होइन|होइनन्|हुँदैन|हुन्न|दैन|दैनन्|दैनौं|दैनौ|दिनँ|दिनौं|दिनौ|(?:[ँं]|[क-तन-ह]्)दिन|हुन्नँ|न्नँ)[ँं]?(?:थ्यो|थे|थिन्|थ्यौं)?$");   // जाँदिनँ, गर्दैन, सक्दैनन्
    // colloquial negative future: a vowel sign + न्न (खान्न, जान्न, हुन्न). A consonant before न्न is a
    // noun/adjective (प्रसन्न, सम्पन्न); भिन्न-type words are listed explicitly.
    private static final Pattern NEG_NN = Patterns.of("[\\u093E-\\u094C\\u0901\\u0902]न्नँ?$");
    private static final List<String> NN_NOT_NEGATION = Arrays.asList("भिन्न", "विभिन्न", "खिन्न", "छिन्न", "छिन्नभिन्न",
            "सुन्न", "किन्न", "बुन्न", "चिन्न", "थुन्न");   // infinitives of -न् stems (सुन्+न "to hear"), not negation
    // tag question ("…, होइन?" = "…, right?") and "X कि Y-दैन" ("whether or not") are not negated statements
    private static final Pattern TAG_QUESTION = Patterns.of("[,،]?\\s*(?:होइन|हैन)\\s*(?:र|त|नि)?\\s*[?？]");
    /** magi.180: तातो त छैन (नि)? = 熱くないですか？ (asks for agreement, as 〜くない？ in JaAnalyzer); …थिएन र? = 〜ましたよね */
    private static final Pattern CONFIRM_QUESTION = Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])त\\s+छैन\\s*(?:नि|र)?\\s*[?？]|(?:थिएन|छैन)\\s*र\\s*[?？]");
    private static final Pattern ALTERNATIVE = Patterns.of("(\\S+)\\s+कि\\s+\\S+");
    // negative past: गएन / आएन / गरेन / गरेनन् (3rd person), गइनँ / गरिनँ / गइनौं (1st/2nd person).
    // The bare ि+न ending is "day"-like (दिन, बिन) so it only counts with ँ / न् / ौं; loanwords in े+न are listed.
    private static final Pattern NEG_PAST = Patterns.of("(?:[एइ]न|ेन|िनँ|िनन्|िनौं|िनौ)(?:ँ|न्|ौं|ौँ|ौ)?(?:छ)?$");
    private static final List<String> NEG_PAST_NOT = Arrays.asList("येन", "ट्रेन", "प्लेन", "ब्रेन", "स्पेन", "चेन", "लेन", "सेन", "मेन", "जेन", "डेन", "केन", "पेन", "टेन", "हेन", "क्रेन", "भेन", "चिकेन", "सुमिमासेन", "ब्योउइन", "ब्योइन", "किन्डरगार्टेन");
    // न- before a consonant (नगर्नुहोस्, नजानु) or an independent vowel (नआउनु, नआएको)
    private static final Pattern NEG_PREFIX = Patterns.of("^न(?:[क-ह]|[अआइईउऊएऐओऔ])");
    // nouns / adjectives / names that start with न + consonant. Matched as prefixes, so they must not
    // swallow verb negations: "नगर" (city) is listed only with its case endings, because
    // नगर्नुहोस् / नगरेको (do not / not done) are real negations.
    private static final String[] NOT_NEGATION = {"नमस्ते", "नमस्कार", "नर्भस", "नली", "नयाँ", "नजिक", "नदी", "नक्सा", "नक्शा", "नम्बर", "नरम", "नर्स", "नवीकरण", "नवौँ", "नवौं", "नलको", "नलमा", "नलबाट", "नलका", "नलले", "नसाको", "नसामा", "नसाबाट", "नसाले", "नसालाई", "नसाह", "नसाका", "नसाकी", "नक्कली", "नतिजा", "नर्सरी",
            "नगरपालिका", "नगरमा", "नगरको", "नगरका", "नगरले", "नगरबाट", "नगरवासी", "नगद", "नमुना", "नम्र", "नजर", "नरक", "नमन", "नशा", "नकल", "नरिवल", "नवीन", "नवम्बर",
            "नब्बे", "नहर", "नवजात", "नक्सली", "नमक", "नवौं", "नरेन्द्र", "नरेश", "नवराज", "नकारात्मक", "नक्षत्र", "नक्कल", "नवशिशु", "नङ", "नलिहाड"};
    private static final Pattern WORD = Patterns.of("[\\u0900-\\u0963\\u0966-\\u097F]+");   // excludes the danda । ॥
    // whole-word question words: plain substrings matched किन्छु (I buy), किनभने (because), कुनै (any),
    // कतिपय (some) and कहिलेकाहीं (sometimes)
    static final Pattern QUESTION = Patterns.of(
            "(\\?|？|को हो|(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:के|किन|कसरी|कस्तो|कस्ती|कस्ता|कुन|कुनचाहिँ|कुनचाहिं|कहाँ\\S*|कति(?!पय)\\S*|कहिले(?!काहीं|काहीँ|काहिँ|काहिं))(?![\\u0900-\\u0963\\u0966-\\u097F]))");

    /** stated question words. के is left out: it is also the yes/no question particle (के तपाईं आउनुहुन्छ?). */
    private static final Object[][] WH = {
            {WhConcept.QUANTITY, Patterns.of(NE_L + "कति(?!पय|खेर|\\s*बेला)\\S*")},   // कतिखेर / कति बेला = when
            {WhConcept.WHY, Patterns.of(NE_L + "किन" + NE_R)},
            {WhConcept.WHERE, Patterns.of(NE_L + "कह[ाँां]{2}(?!\\s*हुनु[।!?]?$)\\S*")},
            {WhConcept.WHEN, Patterns.of(NE_L + "कहिले(?!काहीं|काहीँ|काहिँ|काहिं)" + NE_R)},
            {WhConcept.HOW, Patterns.of(NE_L + "कसरी" + NE_R)},
            // who / which: the case forms only (bare को is also the genitive "of"); कुन in a direct question only
            {WhConcept.WHO, Patterns.of(NE_L + "(?:कसले|कसलाई|कसको|कसका|कसकी)" + NE_R)},
            {WhConcept.WHICH, Patterns.of(NE_L + "कुन" + NE_R + "(?=[^।]*[?？])")},
    };
    private static Pattern word(String alt) { return Patterns.of("(?<![" + NE_CH + "])(?:" + alt + ")(?![" + NE_CH + "])"); }
    /** Nepali forms that can render a Japanese question word */
    private static final Object[][] WH_COVER = {
            {WhConcept.TIME_OCLOCK, word("बजे\\S*|बज्यो|बेला\\S*")},
            {WhConcept.COUNT_PERSON, word("कति|कतिजना\\S*")},
            {WhConcept.PRICE, word("कति\\S*|मूल्य|दाम|पैसा")},
            {WhConcept.WHO, word("को|कसले|कसको|कसलाई|कोसँग|कोही")},
            {WhConcept.WHERE, word("कहाँ\\S*|कता\\S*|कुन ठाउँ\\S*")},
            {WhConcept.WHEN, word("कहिले\\S*|कुन दिन\\S*|कति बेला|कति बजे|कतिखेर\\S*|कुन बेला\\S*")},
            {WhConcept.WHY, word("किन|कारण\\S*|कसरी")},
            {WhConcept.HOW, word("कसरी|के गर\\S*")},
            {WhConcept.WHICH, word("कुन\\S*|कुनचाहिँ|कुनचाहिं|कि\\s.+\\sकि|कति\\S*|कस्तो\\S*|कता\\S*|कहाँ\\S*|के|\\S+\\sकि\\s.+[?？]")},
    };

    // modality cover: lenient (any accepted form passes)
    private static final Pattern OBLIGATION = Patterns.of("(पर्दो|न\\S+[िीइई]\\s+हुँदैन|पर्छ|पर्छन्|पर्ने|पर्यो|पर्‍यो|पर्थ्यो|पर्दछ|पर्नेछ|पर्नुहुन्छ|नुपर|चाहिन्छ|अनिवार्य)");
    private static final Pattern REQUEST = Patterns.of("(नुहोस्|नुस्|नुहोला|होस्|देऊ|देउ|दिनु|कृपया|अनुरोध|सक्नुहुन्छ|नुहुन्छ\\s*(?:कि\\s*)?\\?|सक्छौ|दिन्छौ|दिन्छ्यौ|(?:(?<=[्उ])|(?<=खा|ला|दि|लि|हु|धु|रु|छु))नू(?=(?:[ \\t\\n\\u000B\\f\\r\\u00A0\\u3000]+(?:न|है|ल))?[ \\t\\n\\u000B\\f\\r\\u00A0\\u3000]*[।!]?[ \\t\\n\\u000B\\f\\r\\u00A0\\u3000]*\\z)|(?:पाउँछु|सक्छु)\\s*कि|मिल्छ\\s*\\?|(?:ौं|ौँ|औं|औँ)(?=\\s*(?:है|न|कि)?\\s*[।?!]?\\s*$)|(?<=[" + NE_CH + "])ऊ(?![" + NE_CH + "])|(?<=[" + NE_CH + "])ओ(?![" + NE_CH + "]))");   // खाऊ / आओ, not the pronoun ऊ
    private static final Pattern CONJECTURE = Patterns.of("(होला|ला(?![" + NE_CH + "])|सक्छ|सक्छन्|जस्तो|जस्तै|लाग्छ|लाग्यो|ठान्छु|सायद|शायद|पक्का|हुनुपर्छ|होइन र)");
    private static final Pattern PERMISSION = Patterns.of("(हुन्छ|सकिन्छ|सक्नुहुन्छ|सक्छ|ठीक|ठिक|अनुमति|पाइन्छ|पर्दैन|मिल्छ)");
    /** past, perfect and negative past (गयो, गए, गएका छन्, थियो, गर्नुभयो, गएन). Vowel-sign ए (गरे) is not
     *  used: it also ends ergative nouns (रामले). */
    private static final Pattern PAST = word("\\S*(?:थियो|थिए|थिइन्|थिएँ|थियौं|ेँ|ें|यौं|यौँ|थ्यो|यो|एको|एका|एकी|भयो|भएको|सक्यो|सके|इन्|इनँ|इनौं|(?<!द)िनँ|(?<!द)िनन्|(?<!द)िनौं|(?<!द)िनौँ|ए|एँ|एन|एनन्|ेन|ेनन्|ेको|ेका|ेकी|्यो|‍यो)");
    //magi.432: the negative past after a consonant (सकिनँ, गरिनँ, गरिनन्) is past too; दिनँ (I do not give) is not
    //magi.432 review: not after द, the present negative गर्दिनँ / जान्दिनँ (I do not do / know)
    // magi.519: "they / he did" ends in a bare े (तौलिया निचोरे, उनले काम गरे). Elsewhere े is many things (अहिले, को घरे), and गरे in the middle
    // is "if / though", so only these verbs, and only as the last word of a sentence; भने (if, he said) is left out
    private static final Pattern PLAIN_PAST = Patterns.of("(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:गर|निचोर|उठ|बस|सुत|हिँड|हिंड|सुन|देख|राख|पुग|निस्क|फर्क|काट|बोल|सोध|खोल|फेर|फाल|पार|मार|पढ|लेख|खेल|हाल|निकाल|उठाल|टेक|समात|ओढ|पस|चढ|ओर्ल|झर|लड|भेट|किन|बेच|तिर|माग|सक|थाल|छोड|जोड|मिल|हाँस|डाक|पोख|खस|खसाल|बिर्स|सम्झ|बढार|पखाल|थुक|मर|हेर|कुर|घुम|दौड|रोक|पर्ख)े(?=[\\s\"'”’」]*(?:[।.!?！？।…]|$))");
    private static final List<String> PAST_NOT = Arrays.asList("यो", "त्यो", "जो", "उनको", "दिनँ", "दिनौं", "दिनौँ");

    private static final Pattern RUPEE = Patterns.of("रुपैयाँ|रुपैयां|रुपियाँ|रुपियां|" + NE_L + "(रु|रू)\\.?\\s*[0-9०-९]|NPR|Rs\\.?\\s*[0-9]");
    //magi.239: with a case ending too (येनको, येनमा): device 12-10 13:45 / 13:48 「…円の…」 -> ४५,००० येनको was CURRENCY_MISMATCH
    private static final Pattern YEN = Patterns.of(NE_L + "(येन|जापानी येन)(?:को|का|की|मा|ले|लाई|सम्म|भन्दा|बाट|जति)?" + NE_R);
    private static final Pattern DOLLAR = Patterns.of(NE_L + "डलर");

    // loanwords / names that end like a negative past (लाइन line, साइन sign, रामेन ramen, आरिमासेन ありません) and
    // किनौँ "let's buy" (the -इनौँ ending). Mirrors metrics._ne_loan_ending
    private static boolean loanEnding(String w) {
        return w.endsWith("ाइन") || w.endsWith("ामेन") || w.endsWith("ासेन") || w.equals("किनौँ") || w.equals("किनौं");
    }

    private static final Pattern DOUBLE_NEG = Patterns.of("नभई(?:कन)?\\s+नहुने");
    private static final Pattern FREELY = Patterns.of("(?:स[ङं]कोच|सङ्कोच)\\s*नमानी(?:कन)?|नहिचकिचाई(?:कन)?|(?<!जबरजस्ती )नरोकी(?:कन)?");   // "freely" / "without pause": adverbs

    public static boolean hasNegation(String ne) {
        String t = ALTERNATIVE.matcher(CONFIRM_QUESTION.matcher(TAG_QUESTION.matcher(IrText.nfc(ne)).replaceAll("")).replaceAll("")).replaceAll("$1").replace("काम नलाग्ने", "");   // "useless" = waste products
        t = DOUBLE_NEG.matcher(t).replaceAll("");   // नभई नहुने = "indispensable"
        t = FREELY.matcher(t).replaceAll("");
        Matcher m = WORD.matcher(t);
        while (m.find()) {
            String w = m.group();
            if (w.equals("दिन")) continue;                 // "day"
            if (w.charAt(0) == 'न' && w.endsWith("न्जेल")) continue;   // magi.180: नआउन्जेल = "until it comes"
            if (NEG_WORD.matcher(w).find()) return true;
            if (w.length() >= 3 && NEG_PAST.matcher(w).find() && !NEG_PAST_NOT.contains(w) && !loanEnding(w)) return true;
            if (NEG_NN.matcher(w).find() && !NN_NOT_NEGATION.contains(w)) return true;
            if (w.length() >= 4 && w.charAt(0) == 'न' && (w.endsWith("ईकन") || w.endsWith("इकन") || w.endsWith("ीकन"))) return true;   // नलुकाईकन "without hiding"
            if (w.length() >= 3 && NEG_PREFIX.matcher(w).find()) {
                boolean excluded = w.equals("नसा");   // a vein; not नसाट्नुहोस् (do not mix up), नसार्नुहोस्
                for (String x : NOT_NEGATION) if (w.startsWith(x)) { excluded = true; break; }
                if (!excluded) return true;
            }
        }
        return false;
    }

    private static boolean hasPast(String nfc) {
        Matcher m = PAST.matcher(nfc);
        while (m.find()) if (!PAST_NOT.contains(m.group())) return true;
        return PLAIN_PAST.matcher(nfc).find();
    }

    public static LanguageIR analyze(String text) {
        String raw = text == null ? "" : text;
        String ne = IrText.nfc(raw);

        LinkedHashMap<WhConcept, String> wh = new LinkedHashMap<>();
        for (Object[] r : WH) {
            Matcher m = ((Pattern) r[1]).matcher(ne);
            if (m.find()) wh.put((WhConcept) r[0], m.group());
        }
        EnumSet<WhConcept> cover = EnumSet.noneOf(WhConcept.class);
        for (Object[] r : WH_COVER) if (((Pattern) r[1]).matcher(ne).find()) cover.add((WhConcept) r[0]);

        EnumSet<Modality> modCover = EnumSet.noneOf(Modality.class);
        if (OBLIGATION.matcher(ne).find()) modCover.add(Modality.OBLIGATION);
        if (REQUEST.matcher(ne).find()) modCover.add(Modality.REQUEST);
        if (CONJECTURE.matcher(ne).find()) modCover.add(Modality.CONJECTURE);
        if (PERMISSION.matcher(ne).find()) modCover.add(Modality.PERMISSION);

        EnumSet<Currency> cur = EnumSet.noneOf(Currency.class);
        if (RUPEE.matcher(ne).find()) cur.add(Currency.RUPEE);
        if (YEN.matcher(ne).find()) cur.add(Currency.YEN);
        if (DOLLAR.matcher(ne).find()) cur.add(Currency.DOLLAR);

        String canon = IrText.canon(raw);
        LinkedHashSet<String> places = new LinkedHashSet<>();
        for (String[] p : Places.TABLE) {
            for (int i = 1; i < p.length; i++) {
                if (Patterns.of(NE_L + Pattern.quote(IrText.canon(p[i])) + "(?!ी)").matcher(canon).find()) { places.add(p[0]); break; }
            }
        }
        List<String> nums = Numbers.numbers(raw);
        return new LanguageIR("ne", raw, hasNegation(raw), QUESTION.matcher(raw).find(), wh, cover,
                EnumSet.noneOf(Modality.class), modCover, hasPast(ne) ? Tense.PAST : Tense.UNKNOWN,
                nums, new ArrayList<>(nums), cur, places, new LinkedHashSet<>(), new ArrayList<>(), false);
    }
}
