package nie.translator.rtranslator.jane;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The form in which a Nepali verb is given as a hint. The tables hold the infinitive (बढार्नु, to sweep), which is right for a request
 * (掃いてください). In a statement the model completed it to the polite form: 床を掃きました came out as भुइँ बढार्नुभयो ("you swept the floor") in 16 of
 * 34 sentences, and 掃いてから帰ります as बढार्नुअघि ("before sweeping"). So the hint has the form that the Japanese asks for (2026-12-24):
 * <ul>
 *   <li>掃きました, 掃いておきました, nobody else being spoken of: बढारेँ, "I swept";</li>
 *   <li>掃きませんでした: बढारिनँ;</li>
 *   <li>掃いて、 / 掃いてから: बढारेर, "having swept", whoever does it.</li>
 *   <li>なめないで、呼んでください: नचाटीकन, "without licking"; the request नचाट्नुहोस् (or … हुँदैन) stands for なめないでください.</li>
 * </ul>
 * 掃いています, 掃いた後で, 掃いたら教えてください are right with the infinitive.
 */
final class NeVerbHint {
    private NeVerbHint() {}

    /** what happens to somebody, not what he does: औँला च्यापियो, रोग बल्झियो, गाडीले ठक्कर दियो, औषधि साटियो */
    private static final Set<String> HAPPENS = new HashSet<>(Arrays.asList("च्यापिनु", "फेरि बल्झिनु", "छालामा बिबिरा आउनु", "गाडीले ठक्कर दिनु", "झर्नु", "साटिनु"));
    /** नसक्नु, नभ्याउनु: the last word is a verb with न before it */
    private static final Pattern NEGATIVE = Patterns.of("(?:^| )न(?!िल्नु|िकाल्नु|ुहाउनु|ुहाइदिनु|ाच्नु)\\S+$");

    /** from the last letter of the stem on: (い)て, (し)た, (き)ました, をしました */
    private static final String JOIN = "^(?:を|は|も)?(?:し|[いきぎしちにびみりっんえけげせてねべめれ])?";
    private static final String MORE = "(?:よ|けど|けれど|が|ので|から|んです(?:けど|が|よ)?|んだ(?:よ|けど)?)?$";
    private static final Pattern DID = Patterns.of(JOIN + "(?:[てで](?:おき|おい|あげ|しまい|しまっ|き|来|置き|上げ))?(?:まし)?[ただ]" + MORE);
    private static final Pattern DID_NOT = Patterns.of(JOIN + "ませんでした" + MORE);
    /** not 掃いてください / 掃いて頂けますか / 掃いて来ます */
    private static final Pattern HAVING = Patterns.of(JOIN + "[てで](?:から|(?=$|\\p{IsHan})(?!下さ|頂|貰|欲|来|行|置|居|見|上げ|仕舞))");
    /** 召し上がりました: said of the other one; 仲間が残りを拾いました: in the same clause somebody or something has が */
    private static final Pattern HONORIFIC = Patterns.of("召し上が|めしあが|いらっしゃ|おっしゃ|なさ[いっ]");
    private static final Pattern DOER = Patterns.of("(?<!私|わたし|あたし|僕|ぼく|俺|おれ|自分)が(?:(?!ので|から|けど|けれど|たら|て|[。、！？!?…\\s]).)*$");
    private static final Pattern CLAUSE_END = Patterns.of("[。、！？!?…\\s]|$");

    /** {@code target} as {@code text} asks for it; {@code source}: its words in {@code text} */
    static String fit(String text, String source, String target) {
        int from = text.indexOf(source);
        if (from < 0 || source.isEmpty()) return target;
        // बन्द गर्नु हुँदैन, "must not": before 、 it is "without" as well (電気を消さないで、待ってください)
        if (target.endsWith("नु हुँदैन") && source.endsWith("ないで") && text.startsWith("、", from + source.length())) {
            String verb = target.substring(0, target.length() - " हुँदैन".length());
            int last = verb.lastIndexOf(' ') + 1;
            return without(source, verb.substring(0, last) + "न" + verb.substring(last) + "होस्");
        }
        if (target.endsWith("नुहोस्")) return source.endsWith("ないで") && text.startsWith("、", from + source.length()) ? without(source, target) : target;
        if (!target.endsWith("नु")) return target;
        int at = from + source.length();
        if ("てでただ".indexOf(source.charAt(source.length() - 1)) >= 0) at--;   // 掃いて, 拾った: the ending is in the words
        Matcher end = CLAUSE_END.matcher(text);
        String rest = text.substring(at, end.find(at) ? end.start() : text.length());
        if (HAVING.matcher(rest).find()) return NEGATIVE.matcher(target).find() ? target : stem(target, "ेर", "एर");
        boolean did = DID.matcher(rest).find();
        if (HAPPENS.contains(target)) return did ? stem(target, "्यो", "यो") : target;
        if (JaSubject.someoneElse(text, from) || HONORIFIC.matcher(source).find() || DOER.matcher(text.substring(0, from)).find()) return target;
        if (did) return NEGATIVE.matcher(target).find() ? stem(target.replaceFirst("(^| )न(?=\\S+$)", "$1"), "िनँ", "इनँ") : stem(target, "ेँ", "एँ");
        return DID_NOT.matcher(rest).find() && !NEGATIVE.matcher(target).find() ? stem(target, "िनँ", "इनँ") : target;
    }

    /** नचाट्नुहोस् -> नचाटीकन, नचलाउनुहोस् -> नचलाईकन, नजानुहोस् -> नगईकन. The short form (नचाटी) went wrong with 11 of 138 verbs, this one with 4 */
    private static String without(String source, String request) {
        switch (source) {   // बन्द नगरीकन became "not without closing", फोहोर नगरीकन "without not dirtying"
            case "閉めないで": case "しめないで": return "नलगाईकन";
            case "汚さないで": return "नफोहोरीकन";
        }
        String stem = request.substring(0, request.length() - "नुहोस्".length()), before = stem.substring(0, stem.lastIndexOf(' ') + 1);
        switch (stem.substring(before.length())) {
            case "नजा": return before + "नगईकन";
            case "नलैजा": return before.isEmpty() ? "लैजानु नगरी" : before + "नलगीकन";
            case "नरु": return before + "नरोईकन";
            case "नछु": return before + "नछोईकन";
            case "नधु": return before + "नधोईकन";
            case "नहु": return before + "नभईकन";
        }
        char last = stem.charAt(stem.length() - 1);
        if (last == '्' || last == 'उ') stem = stem.substring(0, stem.length() - 1);
        return stem + (last == 'उ' || "ािीुूेैोौ".indexOf(last) >= 0 ? "ईकन" : "ीकन");
    }

    /** बढार्नु -> बढार + ेँ, लगाउनु -> लगा + एँ, जानु -> ग + एँ */
    private static String stem(String verb, String afterConsonant, String afterVowel) {
        int word = verb.lastIndexOf(' ') + 1;
        String last = verb.substring(word), before = verb.substring(0, word);
        switch (last) {
            case "जानु": return before + "ग" + afterVowel;
            case "रुनु": return before + "रो" + afterVowel;
            case "धुनु": return before + "धो" + afterVowel;
            case "आउनु": return before + "आ" + afterVowel;
            case "बिर्सनु": return before + "बिर्स" + afterConsonant;
        }
        if (last.endsWith("्नु")) return before + last.substring(0, last.length() - 3) + afterConsonant;
        if (last.endsWith("ाउनु")) return before + last.substring(0, last.length() - 3) + afterVowel;
        return before + last.substring(0, last.length() - 2) + afterVowel;
    }
}
