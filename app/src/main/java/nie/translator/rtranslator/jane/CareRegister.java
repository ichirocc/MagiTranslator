package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Care-training register for ja -> ne: rewrites the model's literal choices that the owner marked wrong for
 * people and care work (NG/OK table, dictionaries/review/humanitude_ng_ok_2026-12-02.tsv) into the natural
 * wording. The glossary already hints the right words; PLaMo decodes greedily, so a retry would give the same
 * text, and some NG forms still came out. Each rule applies only when the Japanese has the expression it is about
 * (目を合わせ for आँखा मिलाउ-, 現場 for अभ्यास ...), so the same Nepali word elsewhere is left alone.
 * Plain Java, stateless.
 */
public final class CareRegister {
    private CareRegister() {}

    private static final String NE = "\\u0900-\\u0963\\u0966-\\u097F";
    // a message given (not a mail sent): up to three words between सन्देश and the verb
    private static final String MESSAGE = "(सन्देश(?:[" + NE + "]*)(?:\\s+[^\\s।]+){0,3}?\\s+)";
    private static final String MAIL = "メール|LINE|ライン|送信|手紙|ファックス|FAX";

    private static final class Rule {
        final Pattern ja, jaUnless, ne;
        final String replacement;
        Rule(String ja, String jaUnless, String ne, String replacement) {
            this.ja = Patterns.of(ja);
            this.jaUnless = jaUnless == null ? null : Patterns.of(jaUnless);
            this.ne = Patterns.of(ne);
            this.replacement = replacement;
        }
    }

    private static final Rule[] RULES = {
            // 3: तकनीक (machine / engineering word) -> तरिका, case endings kept (तकनीकको -> तरिकाको); not तकनीकी
            // (technical): a vowel sign after it made तरिकाी
            new Rule("接し方|関わり方", null, "व्यवहार(?:को)?\\s+तकनीक़?(?![\\u093C-\\u094D])", "व्यवहार गर्ने तरिका"),
            new Rule("テクニック|技術|技法|接し方", null, "(?<![" + NE + "])तकनीक़?(?![\\u093C-\\u094D])", "तरिका"),
            // 4: आँखा मिलाउनु (literal) -> आँखा जुधाउनु, any form (मिलाएर, मिलाउने, मिलाइ...)
            new Rule("目を合わせ|アイコンタクト", null, "आँखा(\\s+)मिला(?=[उएइ])", "आँखा$1जुधा"),
            // 5: कार्यहरू हराए(पछि|मा) ("the tasks got lost") -> क्षमताहरू कमजोर हुँदै गए...
            new Rule("機能が(失われ|なくな|低下)", null, "कार्य(हरू|हरु)?\\s+हराए", "क्षमताहरू कमजोर हुँदै गए"),
            // 6: एउटै मानिस (one and the same person) -> समान मानिस
            new Rule("同じ人間", null, "एउटै\\s+मानिस", "समान मानिस"),
            // 6: सन्देश ... पठाउ- (mail / send) -> दि-: पठाउँदै -> दिँदै, पठाउँछ -> दिन्छ, पठाउनु(होस्) / पठाउने ->
            // दिनु(होस्) / दिने, पठाए(र) -> दिए(र), पठाइ- -> दिइ-; any other form (पठाउँला) stays rather than become
            // no word (पठाउनुहोस् had become दिउनुहोस्, पठाउँछु दिँछु)
            new Rule("メッセージ", MAIL, MESSAGE + "पठाउँद", "$1दिँद"),
            new Rule("メッセージ", MAIL, MESSAGE + "पठाउँ(छ|थ)", "$1दिन्$2"),
            new Rule("メッセージ", MAIL, MESSAGE + "पठाउन", "$1दिन"),
            new Rule("メッセージ", MAIL, MESSAGE + "पठा(ए|इ)", "$1दि$2"),
            // 7: अनिच्छुक (office language) -> नमान्नु, the infinitive and the -ने / -मा forms as words (अनिच्छुक
            // हुनुहुन्छ had become नमान्नुहुन्छ)
            new Rule("嫌が", null, "अनिच्छुक\\s+हुनु(?![" + NE + "])", "नमान्नु"),
            new Rule("嫌が", null, "अनिच्छुक\\s+हुने(?![" + NE + "])", "नमान्ने"),
            new Rule("嫌が", null, "अनिच्छुक\\s+भएमा(?![" + NE + "])", "नमानेमा"),
            // 8: हात हटाएर टाढा गर्- (word for word) -> हात पन्छाउ-
            new Rule("払いのけ|払い除け|はらいのけ", null, "हात\\s+हटाएर\\s+टाढा\\s+गर्नु", "हात पन्छाउनु"),
            new Rule("払いのけ|払い除け|はらいのけ", null, "हात\\s+हटाएर\\s+टाढा\\s+गर्ने", "हात पन्छाउने"),
            new Rule("払いのけ|払い除け|はらいのけ", null, "हात\\s+हटाएर\\s+टाढा\\s+गरे", "हात पन्छाए"),
            new Rule("払いのけ|払い除け|はらいのけ", null, "हात\\s+हटाएर\\s+टाढा\\s+गर्छ", "हात पन्छाउँछ"),
            // 9: अन्यायपूर्ण (against law / morals) -> अकारण
            new Rule("理不尽", null, "अन्यायपूर्ण", "अकारण"),
            // 10: लुगा उताराए- (a wrong causative) -> लुगा फुकालिदिए-
            new Rule("脱が", null, "लुगा\\s+उताराए", "लुगा फुकालिदिए"),
            // 11: समाधान गर्ने तरिका ("way of solving") for 関わり方 -> व्यवहार गर्ने तरिका
            new Rule("関わり方|かかわり方|接し方", "解決", "समाधान\\s+गर्ने\\s+तरिका", "व्यवहार गर्ने तरिका"),
            // 12: मानसिक सिद्धान्त -> मानसिक सोच; अभ्यास (practice / drill) for 現場 -> कार्यस्थल
            new Rule("精神論", null, "मानसिक\\s+सिद्धान्त", "मानसिक सोच"),
            new Rule("現場", "練習|実習|訓練|演習|研修", "(?<![" + NE + "])अभ्यास(?=(को|का|की|मा|मै|बाट)?(?![" + NE + "]))", "कार्यस्थल"),
            // 杖 without its glossary hint (a second try after a loop, an input over the budget) came out as the male organ or a word like it
            // (own sentences, both models, 2026-12-31). The word also means gender: not where the Japanese speaks of that or of the body part
            new Rule("(?<!松葉)杖|(?<![ぁ-ん])つえ|ステッキ", "性|陰|男|女|泌尿|尿道|カテーテル|導尿|ペニス|おちん|亀頭|包皮|睾丸|股|松葉", "(?<![" + NE + "])लि(?:ङ्|ं)ग(?:डोरी|्रा|्रो|ा|ो)?(?=(?:ले|लाई|को|का|की|मा|बाट|सँग|हरू|हरु|सहित)*(?![" + NE + "]))", "लौरो"),
            // 2: पाउने मान्छे (colloquial) -> हेरचाह पाउने व्यक्ति, the one wording of the table (सेवा पाउने मान्छे too:
            // it had become सेवा हेरचाह पाउने व्यक्ति)
            new Rule("(ケア|介護|介助|支援)を受ける(人|方)", null, "((?<![" + NE + "])(?:हेरचाह|सेवा)\\s+)?पाउने\\s+मान्छे", "हेरचाह पाउने व्यक्ति"),
            // 1: a person kept "available" like a thing (को रूपमा उपलब्ध राख-) -> respected
            new Rule("人間として|人として|存在", null, "मानिस(['’]?)(\\s*)को\\s+रूपमा\\s+उपलब्ध\\s+राख्(नु|न|ने)(?![" + NE + "])",
                    "व्यक्ति$1$2को रूपमा सम्मान गर्$3"),
    };

    /** The Nepali with the care-register rules applied whose Japanese condition holds. */
    public static String fix(String ja, String ne) {
        if (ja == null || ne == null || ne.isEmpty()) return ne;
        return MagiText.pick("care_ne", () -> fixJava(ja, ne), ja, ne);
    }

    private static String fixJava(String ja, String ne) {
        String out = ne;
        for (Rule r : RULES) {
            if (!r.ja.matcher(ja).find() || (r.jaUnless != null && r.jaUnless.matcher(ja).find())) continue;
            Matcher m = r.ne.matcher(out);
            if (m.find()) out = m.replaceAll(r.replacement);
        }
        return out;
    }
}
