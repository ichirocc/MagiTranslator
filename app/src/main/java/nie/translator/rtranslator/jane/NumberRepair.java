package nie.translator.rtranslator.jane;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.421 (setting numberRepair, BUG-04; device: 850000000 written ८५०००००००००): one number of the Japanese lost and
 * one added in its place that differs only in trailing zeros (a slip in the count of zeros) is written back as the
 * Japanese has it, in Devanagari digits. Pure Java: the caller validates the result again and keeps it only without
 * hard issues.
 */
public final class NumberRepair {
    public static final String KEY = "numberRepair";

    /** a digit run as {@link nie.translator.rtranslator.jane.text.Numbers#numbers} reads it (a comma before 3 digits groups) */
    private static final Pattern RUN = Pattern.compile("[0-9०-९]+(?:,(?=[0-9०-९]{3})[0-9०-९]+)*");

    private NumberRepair() {}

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
        while (m.find()) {
            if (decimal(output, m.start(), m.end())) continue;
            if (!value(m.group()).equals(added)) continue;
            if (at >= 0) return null;   // two runs of that number: which one is not known
            at = m.start(); end = m.end();
        }
        if (at < 0) return null;
        return output.substring(0, at) + devanagari(lost) + output.substring(end);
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
