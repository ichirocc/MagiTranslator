package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A sentence of the phrase book said with somebody's name: 田中さん、手を洗ってください is a line of the book after a call, and
 * 田中さんの部屋の温度を確認してください is one with the name for 利用者さん. Only for a name whose reading is known.
 */
final class NamedPhrase {
    private NamedPhrase() {}

    private static final String NAME = "([\\u4E00-\\u9FFF々]{1,8}|[ァ-ヺー・]{1,19})(?:さん|さま|様)";
    private static final Pattern ANY = Patterns.of("(?<![\\u4E00-\\u9FFF々ァ-ヺー・])" + NAME);
    private static final Pattern CALL = Patterns.of("^" + NAME + "[、。！!\\s]+(\\S.*)$");
    // asked of the one called, or a greeting: 田中さん、お風呂に入りました tells about 田中さん
    private static final Pattern SAID_TO = Patterns.of("(?:(?:ください|下さい|ましょう|お願いします|ございます|ございました|(?:です|ます|ません|でした|ました|でしょう)か)(?:ね|よ|よね)?|[てで](?:ね|よ)ー?|[?？]|^(?:おはよう|こんにちは|こんばんは|ありがとう|お疲れ(?:様|さま)(?:です|でした)?|お?待たせしました|お?やすみなさい|すみません|ごめんなさい|もしもし|頑張って|お大事に))[。！!?？\\s]*$");
    // ほかの田中さん, 近くの: the line is about others; 田中さんごとに is said of no one
    private static final Pattern OTHERS = Patterns.of("(?:ほか|他|別|近く|周り|周囲|次|前|個々|全員|すべて|全て)の$");
    private static final Pattern ANH_CHI = Patterns.of("(?i)(?<!\\p{L})(?:anh|chị)(?!\\p{L})");
    private static final String RESIDENT = "सेवाग्राही";

    static boolean may(String ja) { return ANY.matcher(ja).find(); }

    /** @param names the names of {@code ja} with their Nepali spelling; {@code terms}: all its hints (the user's own spelling of a name goes to the model) */
    static String ne(String ja, UnaryOperator<String> lookup, List<Glossary.Term> names, List<Glossary.Term> terms) {
        Matcher any = ANY.matcher(ja);
        if (!any.find()) return null;
        String name = any.group(1), ne = spelled(name, names, terms);
        int start = any.start(), end = any.end();
        if (ne == null || any.find()) return null;
        Matcher call = CALL.matcher(ja);
        if (call.matches()) {
            if (!saidTo(call.group(2))) return null;
            String rest = lookup.apply(call.group(2));
            return rest == null ? null : ne + "-सान, " + rest;
        }
        String before = ja.substring(0, start), after = ja.substring(end);
        if (OTHERS.matcher(before).find() || after.startsWith("ごと") || after.startsWith("が変わる") || ja.contains("利用者")) return null;
        String line = lookup.apply(before + "利用者さん" + after);
        int at = line == null ? -1 : line.indexOf(RESIDENT);
        if (at < 0 || line.indexOf(RESIDENT, at + 1) >= 0) return null;
        return line.substring(0, at) + ne + "जी" + line.substring(at + RESIDENT.length());
    }

    private static boolean saidTo(String rest) {
        for (String s : rest.split("(?<=[。！？!?])")) if (!s.trim().isEmpty() && !SAID_TO.matcher(s.trim()).find()) return false;
        return true;
    }

    /**
     * 田中さん、手を洗ってください in Vietnamese: "Tanaka san ơi, ...", which says neither man nor woman (the model writes Anh Tanaka).
     * Only a call, and no line with anh/chị in it. Null for a name of the user's own words: their spelling goes to the model.
     */
    static String vi(String ja, UnaryOperator<String> lookup) {
        Matcher call = CALL.matcher(ja);
        if (!call.matches() || may(call.group(2)) || !saidTo(call.group(2))) return null;
        String name = call.group(1), romaji = KanaRomaji.of(JapaneseSurnames.single(name));
        if (romaji == null) return null;
        for (Glossary.Term t : UserGlossary.first("ja", "vi", ja, Collections.emptyList())) if (t.source.contains(name)) return null;
        String rest = lookup.apply(call.group(2));
        if (rest == null || rest.length() < 2 || ANH_CHI.matcher(rest).find()) return null;
        boolean word = Character.isUpperCase(rest.charAt(0)) && !Character.isUpperCase(rest.charAt(1));
        return romaji + " san ơi, " + (word ? Character.toLowerCase(rest.charAt(0)) + rest.substring(1) : rest);
    }

    private static String spelled(String name, List<Glossary.Term> names, List<Glossary.Term> terms) {
        String ne = null;
        for (Glossary.Term t : names) if (t.source.equals(name)) ne = t.target;
        for (Glossary.Term t : terms) if (t.source.contains(name) && !t.target.equals(ne)) return null;
        return ne;
    }
}
