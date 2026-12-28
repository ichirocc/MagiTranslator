package nie.translator.rtranslator.jane;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.421 (setting numberRepair, BUG-04; device: 850000000 written ८५०००००००००): one number of the Japanese lost and
 * one added in its place that differs only in trailing zeros (a slip in the count of zeros) is written back as the
 * Japanese has it, in Devanagari digits. Pure Java: the caller validates the result again and keeps it only without
 * hard issues.
 * magi.503: a number with its scale word too (50万 written ५० लाख, ten times too much -> ५ लाख), and numbers of five
 * digits or more are repaired without the setting. A number before a unit of measure is never touched: 1000ミリリットル
 * written १ लिटर is right, and became १००० लिटर.
 * magi.511: 215万 written २१.५ मिलियन (ten times too much) -> २१.५ लाख.
 */
public final class NumberRepair {
    public static final String KEY = "numberRepair";

    /** a digit run as {@link nie.translator.rtranslator.jane.text.Numbers#numbers} reads it (a comma before 3 digits groups) */
    private static final Pattern RUN = Patterns.of("[0-9०-९]+(?:,(?=[0-9०-९]{3})[0-9०-९]+)*");

    private static final Pattern SCALE = Patterns.of("\\s*(?:सय|हजार|लाख|करोड|अर्ब|खर्ब|मिलियन|बिलियन)(?![\\u0900-\\u0963\\u0966-\\u097F])");
    private static final Pattern UNIT = Patterns.of("(?i)[\\s-]*(?:किलो|केजी|के\\.?जी|ग्राम|मिलि|मि\\.|लिटर|लीटर|मिटर|मीटर|सेन्टि|सेमी|से\\.|टन|माइक्रो|दशक|शताब्दी"
            + "|(?:kg|g|mg|µg|mcg|km|m|cm|mm|l|ml|dl|cc|t)(?![a-z]))");
    private static final String[] SCALES = {"अर्ब", "करोड", "लाख", "हजार"};
    private static final long[] SCALE_VALUES = {1000000000L, 10000000L, 100000L, 1000L};

    private NumberRepair() {}

    /** {@link #repair(String, List)}; without the setting only for a number of five digits or more */
    public static String repair(String output, List<TranslationValidator.Issue> issues, boolean setting) {
        if (output == null || issues == null) return null;
        List<String> fields = new java.util.ArrayList<>(List.of(output, setting ? "1" : ""));
        for (TranslationValidator.Issue i : issues) {
            boolean lost = i.kind == TranslationValidator.Kind.NUMBER_LOST;
            if (!lost && i.kind != TranslationValidator.Kind.NUMBER_ADDED) continue;
            fields.addAll(List.of(lost ? "lost" : "added", i.hard ? "1" : "", i.detail == null ? "" : i.detail));
        }
        if (fields.size() == 2) return null;
        return MagiText.pickOrNull("zeros", () -> repairJava(output, issues, setting), fields.toArray(new String[0]));
    }

    private static String repairJava(String output, List<TranslationValidator.Issue> issues, boolean setting) {
        if (!setting) for (TranslationValidator.Issue i : issues)
            if (i.kind == TranslationValidator.Kind.NUMBER_LOST && !PlamoTranslator.bigNumber(i.detail)) return null;
        return repair(output, issues);
    }

    /** the output with the added number replaced by the lost one, or null when the issues are not that one case */
    public static String repair(String output, List<TranslationValidator.Issue> issues) {
        if (output == null || issues == null) return null;
        String lost = null, added = null;
        int nLost = 0, nAdded = 0;
        for (TranslationValidator.Issue i : issues) {
            if (i.kind == TranslationValidator.Kind.NUMBER_LOST) { nLost++; if (i.hard) lost = i.detail; }
            if (i.kind == TranslationValidator.Kind.NUMBER_ADDED) { nAdded++; added = i.detail; }
        }
        if (nLost != 1 || nAdded != 1 || lost == null || added == null) return null;
        if (!lost.matches("\\d+") || !added.matches("\\d+") || lost.equals(added)) return null;
        if (!significant(lost).equals(significant(added))) return null;
        Matcher m = RUN.matcher(output);
        int at = -1, end = -1;
        boolean scaled = false;
        while (m.find()) {
            int from = m.start(), to = m.end();
            if (from >= 2 && output.charAt(from - 1) == '.' && digit(output.charAt(from - 2))) continue;   // the decimals of a number seen already
            if (to + 1 < output.length() && output.charAt(to) == '.' && digit(output.charAt(to + 1))) {
                to++;
                while (to < output.length() && digit(output.charAt(to))) to++;
            }
            Matcher s = SCALE.matcher(output).region(to, output.length()).useTransparentBounds(true);
            boolean scale = s.lookingAt();
            if (scale) to = s.end();
            else if (decimal(output, m.start(), m.end())) continue;
            List<String> read = scale ? nie.translator.rtranslator.jane.text.Numbers.numbers(output.substring(from, to)) : List.of(value(m.group()));
            if (read.size() != 1 || !read.get(0).equals(added)) continue;
            if (at >= 0) return null;   // two runs of that number: which one is not known
            if (UNIT.matcher(output).region(to, output.length()).useTransparentBounds(true).lookingAt()) return null;
            at = from; end = to; scaled = scale;
        }
        if (at < 0) return null;
        return output.substring(0, at) + (scaled ? withScale(lost) : devanagari(lost)) + output.substring(end);
    }

    /** 500000 -> ५ लाख, 85000000 -> ८.५ करोड, 45000 -> ४५ हजार; digits alone when it is no round number of a scale */
    static String withScale(String digits) {
        if (digits.length() > 15) return devanagari(digits);
        long v = Long.parseLong(digits);
        for (int i = 0; i < SCALES.length; i++) {
            long unit = SCALE_VALUES[i];
            if (v < unit || v % (unit / 10) != 0) continue;
            long tenths = v % unit / (unit / 10);
            return devanagari(Long.toString(v / unit)) + (tenths == 0 ? "" : "." + devanagari(Long.toString(tenths))) + " " + SCALES[i];
        }
        return devanagari(digits);
    }

    static String significant(String digits) {
        String s = digits.replaceFirst("^0+(?=\\d)", "").replaceFirst("0+$", "");
        return s.isEmpty() ? "0" : s;
    }

    private static boolean decimal(String s, int start, int end) {
        boolean before = start >= 2 && s.charAt(start - 1) == '.' && digit(s.charAt(start - 2));
        boolean after = end + 1 < s.length() && s.charAt(end) == '.' && digit(s.charAt(end + 1));
        return before || after;
    }

    private static boolean digit(char c) { return (c >= '0' && c <= '9') || (c >= '०' && c <= '९'); }

    static String value(String run) {
        StringBuilder b = new StringBuilder();
        for (char c : run.toCharArray()) {
            if (c >= '०' && c <= '९') b.append((char) ('0' + (c - '०')));
            else if (c != ',') b.append(c);
        }
        return b.toString().replaceFirst("^0+(?=\\d)", "");
    }

    static String devanagari(String digits) {
        StringBuilder b = new StringBuilder();
        for (char c : digits.toCharArray()) b.append((char) ('०' + (c - '0')));
        return b.toString();
    }
}
