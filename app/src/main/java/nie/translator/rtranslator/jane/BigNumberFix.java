package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.text.Numbers;

/**
 * magi.419 (device 12-21 16:41:44): 「8億5000万」 came out as ८५००००००००० (a hundred times too large). The model
 * keeps the place of a large number but miscounts its zeros. When the Japanese text has one number of 5 digits or
 * more that the Nepali text lacks, and the Nepali text has exactly one large number that the Japanese text lacks,
 * that number is written again from the Japanese one (85 करोड, 5 लाख, or grouped digits when it is not a round value).
 */
public final class BigNumberFix {
    private BigNumberFix() {}

    private static final Pattern NE_NUMBER = Pattern.compile(
            "[0-9०-९][0-9०-९,]*(?:\\.[0-9०-९]+)?(?:\\s*(?:करोड|लाख|हजार)(?![\\u0900-\\u0963\\u0966-\\u097F]))?");

    /** The corrected Nepali text, or null when nothing is to be changed */
    public static String ne(String ja, String ne) {
        if (ja == null || ne == null) return null;
        List<String> src = Numbers.numbers(nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(ja));
        List<String> out = Numbers.numbers(ne);
        List<String> lost = new ArrayList<>();
        for (String n : src) if (big(n) && !out.contains(n)) lost.add(n);
        if (lost.size() != 1) return null;
        String want = lost.get(0);
        if (want.indexOf('.') >= 0) return null;
        Matcher m = NE_NUMBER.matcher(ne);
        int start = -1, end = -1;
        boolean devanagari = false;
        while (m.find()) {
            List<String> v = Numbers.numbers(m.group().replace(",", ""));   // ४,५०,००० (grouped the South Asian way) too
            if (v.size() != 1 || !big(v.get(0)) || src.contains(v.get(0))) continue;
            if (start >= 0) return null;   // two unknown large numbers: which one is wrong is not known
            start = m.start();
            end = m.end();
            devanagari = m.group().charAt(0) >= '०';
        }
        if (start < 0) return null;
        return ne.substring(0, start) + write(want, devanagari) + ne.substring(end);
    }

    private static boolean big(String n) {
        int dot = n.indexOf('.');
        String whole = dot < 0 ? n : n.substring(0, dot);
        if (whole.startsWith("-")) whole = whole.substring(1);
        return whole.length() >= 5 && whole.length() <= 15;
    }

    /** 850000000 -> 85 करोड, 500000 -> 5 लाख, 45000 -> 45 हजार, 123456 -> 123,456 */
    static String write(String n, boolean devanagari) {
        long v = Long.parseLong(n);
        String s;
        if (v % 10000000L == 0) s = v / 10000000L + " करोड";
        else if (v < 10000000L && v % 100000L == 0) s = v / 100000L + " लाख";
        else if (v < 100000L && v % 1000L == 0) s = v / 1000L + " हजार";
        else {
            StringBuilder g = new StringBuilder(n);
            for (int i = g.length() - 3; i > 0; i -= 3) g.insert(i, ',');
            s = g.toString();
        }
        if (!devanagari) return s;
        StringBuilder d = new StringBuilder();
        for (char c : s.toCharArray()) d.append(c >= '0' && c <= '9' ? (char) ('०' + (c - '0')) : c);
        return d.toString();
    }
}
