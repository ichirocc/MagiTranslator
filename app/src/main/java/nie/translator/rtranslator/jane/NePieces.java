package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.506: how many of a thing, said after it (यो औषधि दुईवटा दिनुहोस्: "give two of this medicine"), came out as days or
 * times (この薬を２日分ください, 薬は三日に一度: the public model, found by MPtranslation, its PR 87). {@link #lost} sees it, and
 * the sentence is translated once more with the count as {@link #asDigits} writes it. MPtranslation rewrites every such
 * sentence; here only a wrong translation is made again, so that a model which reads it right (the user's own) is not
 * disturbed. Pure Java.
 */
public final class NePieces {
    private NePieces() {}

    private static final String LETTER = "\\u0900-\\u0963\\u0966-\\u097F";
    private static final String BEFORE = "(?<![" + LETTER + "])", AFTER_WORD = "(?![" + LETTER + "])";
    private static final String COUNTS = "एउटा|दुईटा|दुइटा|दुईवटा|दुइवटा|तीनटा|तीनवटा|चारवटा|पाँचवटा", COUNT = "(" + COUNTS + ")";
    private static final String APART = "(?:एक|दुई|दुइ|तीन|चार|पाँच) वटा";
    private static final String MEDICINE = "औषधि|औषधी|दबाई|दवाई|दवा|ट्याब्लेट|क्याप्सुल|सिटामोल";
    private static final String OFTEN = "दिन(?:को|मा) (\\S+ (?:पटक|चोटि|चोटी|पल्ट))";

    // ---- the check ----
    private static final Pattern SAID = Patterns.of(BEFORE + "(?:(" + COUNTS + "|" + APART + ")|([1-9१-९]) ?(?:वटा|ओटा|थान|चक्की))" + AFTER_WORD);
    /** एउटा is "a" as well: one piece only of a medicine */
    private static final Pattern DOSE = Patterns.of(BEFORE + "(?:" + MEDICINE + "|चक्की|गोली)");
    /** a day or a time is spoken of in the Nepali too (दिनुहोस् "give" is no दिन) */
    private static final Pattern TIME = Patterns.of("दिन(?!ु|े|्|छ|होस)|पटक|चोटि|चोटी|पल्ट|हप्ता|महिना|महीना|गते|तारिख|खुराक|मात्रा|छाक|रोज|सधैं|सधैँ|हरेक|प्रति|दैनिक");
    private static final Pattern DAYS_OR_TIMES = Patterns.of("(?<![0-9０-９一二三四五六七八九十月第])([1-9１-９一二三四五六七八九])(?:日|回)(?!目)");
    /** every so many days, or for so many days: also beside a real "once a day" */
    private static final Pattern EVERY_DAYS = Patterns.of("(?<![0-9０-９一二三四五六七八九十月第])([2-9２-９二三四五六七八九])日(?:に|おき|ごと|毎|分)");
    private static final Pattern DAYS_SAID = Patterns.of("([1-9१-९]|दुई|दुइ|तीन|चार|पाँच|छ|सात|आठ|नौ)\\s*दिन(?!ु|े|्|छ|होस)");

    /** The count that became days or times in the Japanese, or null. */
    static String lost(String ne, String ja) {
        if (ne == null || ja == null) return null;
        return MagiText.pickOrNull("pieces", () -> lostJava(ne, ja), ne, ja);
    }

    private static String lostJava(String ne, String ja) {
        String src = Normalizer.normalize(ne, Normalizer.Form.NFC);
        Set<Integer> said = new HashSet<>();
        Matcher m = SAID.matcher(src);
        while (m.find()) said.add(m.group(1) != null ? digit(m.group(1)) : Character.getNumericValue(m.group(2).charAt(0)));
        if (!DOSE.matcher(src).find()) said.remove(1);
        if (said.isEmpty()) return null;
        boolean time = TIME.matcher(src).find();
        Matcher d = DAYS_SAID.matcher(src);
        while (d.find()) said.remove(day(d.group(1)));
        Matcher out = (time ? EVERY_DAYS : DAYS_OR_TIMES).matcher(ja);
        while (out.find()) {
            int n = japanese(out.group(1).charAt(0));
            if (said.contains(n)) return Integer.toString(n);
        }
        return null;
    }

    private static int japanese(char c) {
        int kanji = "一二三四五六七八九".indexOf(c);
        return kanji >= 0 ? kanji + 1 : Character.getNumericValue(c);
    }

    private static int day(String word) {
        switch (word) {
            case "दुई": case "दुइ": return 2;
            case "तीन": return 3;
            case "चार": return 4;
            case "पाँच": return 5;
            case "छ": return 6;
            case "सात": return 7;
            case "आठ": return 8;
            case "नौ": return 9;
            default: return Character.getNumericValue(word.charAt(0));
        }
    }

    // ---- the sentence for the second try (rewrite/pieces.rs of MPtranslation) ----
    /** the thing, then the count and what is done with it */
    private static final Pattern THING = Patterns.of(BEFORE + "([" + LETTER + "]{2,}) " + COUNT
            + "(?= (?:मात्रै? )?(?:खाना |खाजा |दिनु|दिए|दिएँ|दिन्छ|दिने|खानु|खाए|खान्छ|खाने|खुवाउ|खुवाए|लिनु|लिए|ल्याउ|ल्याए|बाँकी|चाहि|राख))");
    /** not a thing: a person (आमालाई), a place, a time */
    private static final Pattern NO_THING = Patterns.of("(?:लाई|ले|मा|बाट|को|का|की|र|पनि)$|^(?:पटक|चोटि|चोटी|पल्ट|खाना|यो|त्यो|यी|ती|अर्को|फेरि|अब|आज|भोलि|हिजो|बिहान|दिउँसो|बेलुका|राति)$");
    private static final Pattern A_MEDICINE = Patterns.of("^(?:" + MEDICINE + ")$");
    private static final Pattern THEN_OFTEN = Patterns.of(BEFORE + "(" + MEDICINE + ") " + COUNT + " " + OFTEN + "(?= )(?: (?=खाना |खाजा ))?");
    private static final Pattern OFTEN_THEN = Patterns.of(BEFORE + "(" + MEDICINE + ") " + OFTEN + " " + COUNT + "(?= )(?: (?=खाना |खाजा ))?");

    /** औषधि दुईवटा -> औषधि 2 वटा; औषधि दुईवटा दिनको तीन पटक -> औषधि दैनिक तीन पटक, एक पटकमा 2 वटा. The text itself when there is nothing to write so. */
    static String asDigits(String ne) {
        String s = Normalizer.normalize(ne, Normalizer.Form.NFC);
        s = replace(THEN_OFTEN, s, m -> each(m, 3, 2));
        s = replace(OFTEN_THEN, s, m -> each(m, 2, 3));
        return replace(THING, s, m -> {
            String thing = m.group(1);
            if (NO_THING.matcher(thing).find()) return m.group();
            int n = digit(m.group(2));
            return thing + " " + n + (n == 1 && A_MEDICINE.matcher(thing).find() ? " थान" : " वटा");
        });
    }

    // ---- magi.514: a count far from its medicine, or with no name of the thing (for_model / unnamed there, its PR 94) ----
    private static final String ANY_COUNT = "(" + COUNTS + "|" + APART + "|[1-9१-९] ?(?:वटा|ओटा|थान))";
    private static final String GIVE = "(?= (?:मात्रै? )?(?:दिनु|दिए|दिएँ|दिन्छ|दिने))";
    private static final String TAKE = "(?= (?:मात्रै? )?(?:दिनु|दिए|दिएँ|दिन्छ|दिने|खानु|खाए|खान्छ|खाने|खुवाउ|खुवाए))";
    /** to whom and when: what may stand between a medicine and its count */
    private static final String WHEN = "((?:(?:[\\u0900-\\u0963]+लाई|आज|भोलि|अब|फेरि|बिहान|दिउँसो|बेलुका|बेलुकी|साँझ|राति|र|(?:खाना|खाजा) (?:खाएपछि|खाएर|खानुअघि|खानु अघि)|सुत्नुअघि|सुत्नु अघि|सुत्ने बेला) ){1,5})";
    private static final Pattern NAMELESS = Patterns.of("((?:^|[।?!,] ?)(?:यो |त्यो )?|(?:लाई|को|मा|पछि|बिहान|दिउँसो|बेलुका|राति|अब|फेरि|आज) (?:यो |त्यो )?)" + ANY_COUNT + GIVE);
    private static final Pattern MEDICINE_SAID = Patterns.of(MEDICINE);
    private static final Pattern FAR = Patterns.of(BEFORE + "((?:(?:यो|त्यो) )?(?:" + MEDICINE + ")) " + WHEN + ANY_COUNT + TAKE);
    private static final Pattern FAR_TWICE = Patterns.of(BEFORE + "((?:(?:यो|त्यो) )?(?:" + MEDICINE + ")) " + WHEN + ANY_COUNT + "(,| र|, र) " + WHEN + ANY_COUNT + TAKE);
    private static final Pattern A_DAY = Patterns.of(BEFORE + "(" + MEDICINE + ") दिन(?:को|मा) " + ANY_COUNT + TAKE);

    /**
     * The sentence of the second try: {@link #asDigits}, then a count far from its medicine (यो औषधि आमालाई दुईवटा
     * दिनुहोस्: "two days") goes next to it, and a count with no name of the thing (यो दुईवटा दिनुहोस्) gets सामान, "thing";
     * {@link #unnamed} takes that word out of the Japanese again.
     */
    static String forModel(String ne) { return MagiText.pick("pieces_in", () -> forModelJava(ne), ne); }

    private static String forModelJava(String ne) {
        String s = asDigits(ne);
        if (MEDICINE_SAID.matcher(s).find()) {
            s = replace(FAR_TWICE, s, m -> m.group(2) + m.group(1) + " " + tablets(m.group(3)) + m.group(4) + " " + m.group(5) + m.group(1) + " " + tablets(m.group(6)));
            s = replace(FAR, s, m -> m.group(2) + m.group(1) + " " + tablets(m.group(3)));
            return replace(A_DAY, s, m -> m.group(1) + " दिनमा " + tablets(m.group(2)));
        }
        return replace(NAMELESS, s, m -> m.group(1) + value(m.group(2)) + " वटा सामान");
    }

    private static int value(String count) {
        int n = Character.digit(count.charAt(0), 10);   //२ too
        return n >= 0 ? n : digit(count);
    }

    private static String tablets(String count) {
        int n = value(count);
        return n + (n == 1 ? " थान" : " वटा");
    }

    private static final String JA_COUNT = "(?:[0-9０-９]{1,2}|[一二三四五六七八九])[つ個点]";
    private static final Pattern THIS_THING = Patterns.of("([こそあ])の(?:品物|物)(?=[をは])");
    private static final Pattern THING_THEN = Patterns.of("(?:品物|(?<![\\u4E00-\\u9FFF\\u3005べみりきいけせ])物)を(?=" + JA_COUNT + ")");
    private static final Pattern THEN_THING = Patterns.of("(" + JA_COUNT + "(?:だけ)?)の?(?:品物|物)を");

    /** The Japanese without the 品物 that only {@link #forModel} said. */
    static String unnamed(String ne, String ja) { return MagiText.pick("pieces_out", () -> unnamedJava(ne, ja), ne, ja); }

    private static String unnamedJava(String ne, String ja) {
        if (ne.contains("सामान") || !forModelJava(ne).contains("सामान")) return ja;
        String s = THIS_THING.matcher(ja).replaceAll("$1れ");
        s = THING_THEN.matcher(s).replaceAll("");
        return THEN_THING.matcher(s).replaceAll("$1");
    }

    private static String each(Matcher m, int often, int count) {
        //खाना खाएपछि after it: a pause, or the count is read as meals
        return m.group(1) + " दैनिक " + m.group(often) + ", एक पटकमा " + digit(m.group(count)) + " वटा" + (m.group().endsWith(" ") ? ", " : "");
    }

    private static String replace(Pattern p, String s, java.util.function.Function<Matcher, String> by) {
        Matcher m = p.matcher(s);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (m.find()) {
            b.append(s, from, m.start()).append(by.apply(m));
            from = m.end();
        }
        return from == 0 ? s : b.append(s, from, s.length()).toString();
    }

    private static int digit(String count) {
        switch (count.charAt(0)) {
            case 'ए': return 1;
            case 'द': return 2;
            case 'त': return 3;
            case 'च': return 4;
            default: return 5;
        }
    }
}
