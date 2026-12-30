package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * magi.642: a sentence that is only a list of short nouns (マカオ、マニラ、トマト、ピザ。) lost one item in the translation
 * (another item on the next try: a weakness of the model, no rule word). Counted here so that the translator can draw
 * once more and keep the translation that has every item. Only a sentence that is nothing but such a list is counted.
 */
public final class ListItems {
    private ListItems() {}

    // an item: up to 12 letters with no particle, verb or adjective ending (the same idea as the なると row of JaNumberPhrases)
    private static final Pattern ITEM = Patterns.of("[^、。！!？?\\s,はがをにでとてたすまもよねかるい]{1,12}");
    private static final Pattern END = Patterns.of("[。！!]+$");
    private static final Pattern NE_SEP = Patterns.of("\\s*[,、،]\\s*|\\s+र\\s+|\\s+तथा\\s+");
    private static final Pattern VI_SEP = Patterns.of("\\s*[,、]\\s*|\\s+và\\s+");
    private static final Pattern OUT_END = Patterns.of("[।.!?？。]+\\s*$");

    /** the number of items of a Japanese list sentence (3 or more), or 0 when the text is not one */
    public static int items(String ja) {
        if (ja == null) return 0;
        String t = END.matcher(ja.trim()).replaceAll("");
        if (t.isEmpty()) return 0;
        String[] parts = t.split("、", -1);
        if (parts.length < 3) return 0;
        for (String p : parts) if (!ITEM.matcher(p.trim()).matches()) return 0;
        return parts.length;
    }

    /** the items of a Nepali ("ne") or Vietnamese ("vi") translation, split at commas and "and" */
    public static int outputItems(String out, String lang) {
        if (out == null) return 0;
        String t = OUT_END.matcher(out.trim()).replaceAll("");
        if (t.isEmpty()) return 0;
        int n = 0;
        for (String p : ("vi".equals(lang) ? VI_SEP : NE_SEP).split(t)) if (!p.trim().isEmpty()) n++;
        return n;
    }

    /** the translation has fewer items than the Japanese list (a kanji item such as 金銀銅 may give more: not counted as lost) */
    public static boolean dropped(String ja, String out, String lang) {
        int n = items(ja);
        return n >= 3 && outputItems(out, lang) < n;
    }
}
