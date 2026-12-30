package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * magi.508: a set phrase one language says with a negation, a past or a request and the other without
 * (構いません = हुन्छ, ご迷惑をおかけしました = माफ गर्नुहोला). {@link TranslationValidator} stopped such right
 * translations. Each row needs both sides: the Japanese phrase and the Nepali words that say it; whatever else the
 * sentence negates must still be there. Mirrored in tools/eval/metrics.py (_SAME_*).
 */
final class SameMeaning {
    private SameMeaning() {}

    /** {the negative Japanese, the Nepali that says it without one} */
    private static final Pattern[][] JA_NEGATED = {
            {Patterns.of("開いて(?:い)?(?:ない|ません)"), Patterns.of("बन्द")},
            {Patterns.of("悪く(?:は)?(?:ない|ありません)"), Patterns.of("राम्र|ठिक|ठीक")},
            {Patterns.of("元気(?:が|は)?(?:ない|なさ|ありません)"), Patterns.of("कमजोर|थकित|थाके|उदास")},
            {Patterns.of("麻痺(?:の|が)?ない(?=側|方|ほう|手|足|腕)"), Patterns.of("राम्ररी चल्ने|स्वस्थ")},
            {Patterns.of("(?:構|かま)(?:い|わ)(?:ません|ない(?!で))"), Patterns.of("(?<!न)हुन्छ|ठिक|ठीक|मिल्छ")},
            {Patterns.of("遠慮(?:し|なさら|せ)?(?:ないで|ず)"), Patterns.of("नहिचकिचाई|(?:स[ङं]कोच|सङ्कोच)\\s*नमानी|नि[ःस]स[ंङ]्?कोच")},
            {Patterns.of("滅相も(?:ない|ありません|ございません)|めっそうもない|そんなわけ(?:が|は)?(?:ない|ありません)"), Patterns.of("त्यस्तो[^।]{0,6}कहाँ")},
            {Patterns.of("感謝してもしきれ(?:ない|ません)|かたじけない"), Patterns.of("धन्यवाद|आभार|अनुगृहीत")},
            {Patterns.of("すまな(?:い|かった)(?!か)"), Patterns.of("माफ|गल्ती|क्षमा")},
            {Patterns.of("面目(?:が)?(?:ない|ありません|ございません)"), Patterns.of("लाज")},
            {Patterns.of("(?:しょう|しよう)が(?:ない|ありません)|やむを得(?:ない|ません)"), Patterns.of("के गर्नु|बाध्य")},
            {Patterns.of("(?:な(?:い|かった)|ません)か(?=も?[、]?[^。！？?]{0,16}?(?:聞い|聞き|きいて|声を|確かめ|尋ね|見て|見ま))"), Patterns.of("(?<=[ \\u00a0])कि(?![\\u0900-\\u0963])")},
            {Patterns.of("問題(?:は|が)?ない(?:です|でしょう)か(?=。?$)"), Patterns.of("छैन")},
            {Patterns.of("くない(?:です|でしょう)か(?=。?$)"), Patterns.of("[?？][ \\u00a0]*$")},
    };

    /** {the negative Nepali, the Japanese that says it without one} */
    private static final Pattern[][] NE_NEGATED = {
            {Patterns.of("नसुत्ने"), Patterns.of("眠るまで|寝るまで|ねるまで")},
            {Patterns.of("मन\\s*नपर्ने"), Patterns.of("好み|好き嫌い")},
            {Patterns.of("नभ्याउन"), Patterns.of("乗り遅れ|間に合")},
            {Patterns.of("नहुनुपर्ने"), Patterns.of("まさか")},
            {Patterns.of("नगरौ[ँं]"), Patterns.of("やめ")},
            {Patterns.of("मिलेन"), Patterns.of("変[だでな]")},
            {Patterns.of("छैन[ \\u00a0]*(?:नि|र|होला)?[ \\u00a0]*[?？]"), Patterns.of("ない(?:です|でしょう)か|ません(?:でした)?か")},
            {Patterns.of("नसक्ने|नसक्नु"), Patterns.of("なくな[るっりら]")},
            // magi.512: 変わりなく / 熱もなく / 異常なし: なく and なし are read as a negation only beside the same thing in Nepali
            {Patterns.of("(?:परिवर्तन|फरक|समस्या|असामान्य|गडबडी?)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:変化|変わり|違い|問題|異常|異状|支障)(?:[はがも]?(?:なく(?![なてし])|なし(?!で))|は?ありません|は?ない)")},
            {Patterns.of("(?:ज्वरो|जरो)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:熱|発熱)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:दुखाइ|पीडा)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)|दुखेको[ \\u00a0]*(?:छैन|थिएन)|दुखेन|नदुखी|नदुखे"),
                    Patterns.of("(?:痛み|疼痛|苦痛)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:खाने[ \\u00a0]*मन|भोक|खानाको[ \\u00a0]*रुचि)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("食欲(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:दिसा)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:便|お通じ|排便)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:पिसाब)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:尿|おしっこ|排尿)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:वान्ता|बान्ता|वाकवाकी|वाक्वाकी)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:吐き気|嘔吐|嘔気)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:खोकी)(?:[ \\u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \\u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
                    Patterns.of("(?:咳|せき)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("(?:लड्नु|ढल्नु|लडे|लडेको|ढलेको)(?:भएको|भएको[ \\u00a0]*पनि)?[ \\u00a0]*(?:छैन|थिएन|भएन)|नलडी|नलडिकन"),
                    Patterns.of("(?:転倒|転落)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("सर्केको[ \\u00a0]*(?:छैन|थिएन)|सर्केन|नसर्की"),
                    Patterns.of("むせ(?:込み|こみ)?(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")},
            {Patterns.of("सकेन"), Patterns.of("ご無沙汰|ごぶさた")},
            // सहारा नलिई उठ्नुभयो = 支えなしで: "without" said with なしで, only for the word that says "without"; not 異常なしです
            {Patterns.of("(?<![\\u0900-\\u0963])न[\\u0900-\\u0963]+(?:(?:ी|ई)(?:कन)?|(?:ि|इ)कन)(?![\\u0900-\\u0963])"), Patterns.of("なし(?:で(?![すし])|に)")},
    };

    /** {a past Japanese, the Nepali that says it without a past the check knows} */
    private static final Pattern[][] PAST = {
            {Patterns.of("(?:迷惑|心配|不安|手数|面倒)[^。]{0,4}おかけ(?:いた)?しました|お騒がせ(?:いた)?しました"), Patterns.of("माफ|क्षमा")},
            {Patterns.of("畏まりました"), Patterns.of("हस|हुन्छ")},
            {Patterns.of("した"), Patterns.of("सक्यौ(?![\\u0900-\\u0963])")},
            {Patterns.of("[しいっ]た|かった"), Patterns.of("रहेछ(?:न्|ौ)?(?![\\u0900-\\u0963])")},   // 残していました = बाँकी रहेछ (so it turned out)
    };

    /** {a request in Japanese, the Nepali that says it as a statement} */
    private static final Pattern[][] REQUEST = {
            {Patterns.of("(?:払い|カード|現金|持ち帰り)で、?お願いします"), Patterns.of("तिर्छु|लैजान|लिएर जान्छु")},
            {Patterns.of("あとは?お願いします"), Patterns.of("छोडे[ँं]|जिम्मा")},
            {Patterns.of("聞いてください"), Patterns.of("सोध्नुभए\\s*पनि\\s*हुन्छ|सोध्दा\\s*(?:पनि\\s*)?हुन्छ")},
            // magi.524: 入浴しないでください -> नुहाउनु हुँदैन, "you must not". Not नखोल्नु हुँदैन ("must open"), nor गर्नुहुन्न in one word ("he does not do")
            {Patterns.of("ないで(?:ください|下さい|くださいね|ね|よ)"), Patterns.of("(?<![\\u0900-\\u0963])(?<!नबन्द )(?!न(?!ुहा|ाच|ाप|ाघ|िका|िको|िचो|िल|िस्क|िदा|िभा|िहु))[\\u0900-\\u0963]+नु\\s+(?:हुँदैन|हुदैन|हुन्न)")},
    };

    /** {@code ja} without the negative phrases that {@code ne} says in another way */
    static String restJa(String ja, String ne) {
        return rest(JA_NEGATED, Normalizer.normalize(ja, Normalizer.Form.NFKC), Normalizer.normalize(ne, Normalizer.Form.NFC));
    }

    /** {@code ne} without the negative phrases that {@code ja} says in another way */
    static String restNe(String ne, String ja) {
        return rest(NE_NEGATED, Normalizer.normalize(ne, Normalizer.Form.NFC), Normalizer.normalize(ja, Normalizer.Form.NFKC));
    }

    static boolean pastKept(String ja, String ne) {
        return kept(PAST, ja, ne);
    }

    static boolean requestKept(String ja, String ne) {
        return kept(REQUEST, ja, ne);
    }

    private static String rest(Pattern[][] rows, String from, String to) {
        String rest = from;
        for (Pattern[] r : rows) if (r[1].matcher(to).find()) rest = r[0].matcher(rest).replaceAll("");
        return rest;
    }

    private static boolean kept(Pattern[][] rows, String ja, String ne) {
        String j = Normalizer.normalize(ja, Normalizer.Form.NFKC), n = Normalizer.normalize(ne, Normalizer.Form.NFC);
        for (Pattern[] r : rows) if (r[0].matcher(j).find() && r[1].matcher(n).find()) return true;
        return false;
    }
}
