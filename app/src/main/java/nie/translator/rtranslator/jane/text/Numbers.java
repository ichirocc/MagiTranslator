package nie.translator.rtranslator.jane.text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Number extraction shared by the quality scorer and the Stage 1 IR analyzers. Leaf package: depends on
 * nothing in jane / jane.ir, which removes the jane <-> jane.ir package cycle.
 */
public final class Numbers {
    // a minus before a digit is a sign unless it follows a digit, a Latin letter or a Devanagari letter: "-5度",
    // "気温は-5度", "。-0.5", "(-3)" are negative; "5-10" (range), "COVID-19", "पेज-2" (identifiers) are dashes.
    // Kept identical in tools/eval/metrics.py
    private static final Pattern NUMBER = Pattern.compile("(?:(?<![0-9A-Za-z\\u0900-\\u0963\\u0966-\\u097F])-)?\\d+(?:\\.\\d+)?");
    // whole Nepali number words 1-20, the tens and 25 (एक is also the article "a": at worst a soft NUMBER_ADDED). छ (6)
    // is left out because it is also the copula "is"; सत्र (17) because it also means "session"
    // एक in एक छिन (a moment), एक पटक (once), एक-एक / एक-अर्का (one by one, each other) ... is not a count
    private static final Pattern NE_NUMBER_WORD = Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])(उन्नाइस|पन्ध्र|पच्चीस|सत्तरी|बाह्र|तेह्र|सोह्र|चालीस|नब्बे|पाँच|एघार|अठार|पचास|साठी|दुई|तीन|चार|सात|चौध|बीस|तीस|असी|एक्लै|(?<![-‑])एक(?!\\s*(?:छिन|पटक|चोटि|चोटी|गाँस|किसिम|प्रकार|दम|साथ|-|‑))|आठ|नौ|दश|दस)(?=(?:(?<!एक)ै)?(?:वटा|ओटा|जना|एस)?(?![\\u0900-\\u0963\\u0966-\\u097F]))");   // तीनवटा, दसजना: a counter suffix (large check 2026-11-30)
    private static final Map<String, String> NE_NUMBER_VALUE = new HashMap<>();
    private static final Pattern NE_REPEATED = Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])((उन्नाइस|पन्ध्र|पच्चीस|सत्तरी|बाह्र|तेह्र|सोह्र|चालीस|नब्बे|पाँच|एघार|अठार|पचास|साठी|दुई|तीन|चार|सात|चौध|बीस|तीस|असी|एक्लै|एक|आठ|नौ|दश|दस)(?:वटा|ओटा)?)[\\s\\-‑]+\\1(?![\\u0900-\\u0963\\u0966-\\u097F])");
    private static final Pattern NE_HALF_PAST = Pattern.compile("साढे\\s*(\\d+)\\s*(?=बजे)");
    // पाँचौँ पटक = 5回目 (magi.606, NUMBER_LOST on a right translation). दशौँ, बीसौँ, पचासौँ are left out: also "tens of", "scores of"
    private static final Pattern NE_ORDINAL = Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:(दोस्रो|तेस्रो|चौथो)(?![\\u0900-\\u0963\\u0966-\\u097F])|(पाँच|पाच|छैट|छैठ|छठ|सात|आठ|नव|एघार|बाह्र|तेह्र|चौध|पन्ध्र|सोह्र|सत्र|अठार|उन्नाइस|पच्चीस)(?:ौँ|ौं|औँ|औं)(?=(?:को|का|की|मा|बाट)?(?![\\u0900-\\u0963\\u0966-\\u097F])))");
    private static final Map<String, String> NE_ORDINAL_VALUE = new HashMap<>();
    static {
        String[] w = {"एक", "एक्लै", "दुई", "तीन", "चार", "पाँच", "सात", "आठ", "नौ", "दश", "दस", "एघार", "बाह्र", "तेह्र", "चौध", "पन्ध्र", "सोह्र", "अठार", "उन्नाइस", "बीस", "पच्चीस", "तीस", "चालीस", "पचास", "साठी", "सत्तरी", "असी", "नब्बे"};
        String[] v = {"1", "1", "2", "3", "4", "5", "7", "8", "9", "10", "10", "11", "12", "13", "14", "15", "16", "18", "19", "20", "25", "30", "40", "50", "60", "70", "80", "90"};
        for (int i = 0; i < w.length; i++) NE_NUMBER_VALUE.put(w[i], v[i]);
        String[] o = {"दोस्रो", "तेस्रो", "चौथो", "पाँच", "पाच", "छैट", "छैठ", "छठ", "सात", "आठ", "नव", "एघार", "बाह्र", "तेह्र", "चौध", "पन्ध्र", "सोह्र", "सत्र", "अठार", "उन्नाइस", "पच्चीस"};
        String[] n = {"2", "3", "4", "5", "5", "6", "6", "6", "7", "8", "9", "11", "12", "13", "14", "15", "16", "17", "18", "19", "25"};
        for (int i = 0; i < o.length; i++) NE_ORDINAL_VALUE.put(o[i], n[i]);
    }
    // "N सय / हजार / लाख / करोड" = N x 100 / 1,000 / 100,000 / 10,000,000 (a bare multiplier word is not counted)
    // the whole number before the word, decimals included: "१.५ लाख" = 150000, not "1." + "5 लाख"
    // magi.511: अर्ब / खर्ब (10^9 / 10^11) and the English मिलियन / बिलियन too: २१.५ मिलियन = 21500000, not 21.5
    private static final Pattern NE_MULTIPLIED = Pattern.compile("(?<![\\d.])(\\d+(?:\\.\\d+)?)\\s*(सय|हजार|लाख|करोड|अर्ब|खर्ब|मिलियन|बिलियन)(?![\\u0900-\\u0963\\u0966-\\u097F])");

    // magi.506: ३ लाख ५० हजार = 350000 (35万): one number, each scale below the one before. Kept identical in tools/eval/metrics.py
    private static final Pattern NE_SCALES = Pattern.compile("(?<![\\d.])\\d{1,9}\\s+(?:हजार|लाख|करोड|अर्ब)(?:\\s+\\d{1,3}\\s+(?:सय|हजार|लाख|करोड))+(?![\\u0900-\\u0963\\u0966-\\u097F])");

    // magi.422: a minus said in words before a number is its sign (माइनस ५ डिग्री = -5度, so a right translation of
    // -5度 is not NUMBER_LOST); ऋण also means "loan", so only before degrees. Kept identical in tools/eval/metrics.py
    private static final Pattern NE_MINUS = Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:माइनस|शून्यभन्दा\\s*तल(?:को)?|ऋण(?=\\s*\\d+(?:\\.\\d+)?\\s*डिग्री))\\s*(?=\\d)");

    // digits of a name, not a count: SpO2 (अक्सिजनको मात्रा in Nepali), CO2, HbA1c. Kept identical in tools/eval/metrics.py
    private static final Pattern NAME_DIGITS = Pattern.compile("(?i)(?<![A-Za-z])(?:(?:SpO|SaO|PaO|PaCO|CO|O)2|HbA1c|A1c)(?![A-Za-z0-9])");

    private Numbers() {}

    /**
     * Numbers as canonical ASCII strings: full-width (NFKC) and Devanagari digits are mapped to ASCII,
     * thousands separators are removed ("1,000" / "१,०००" -> "1000") and decimals are kept ("2.5").
     */
    public static List<String> numbers(String s) {
        if (s == null) return new ArrayList<>();
        String t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC);
        StringBuilder ascii = new StringBuilder();
        for (char c : t.toCharArray()) ascii.append(c >= 0x0966 && c <= 0x096F ? (char) ('0' + (c - 0x0966)) : c == '\u2212' ? '-' : c);
        String a = NAME_DIGITS.matcher(ascii).replaceAll(" ").replaceAll("(?<=\\d),(?=\\d{3})", "");
        a = NE_REPEATED.matcher(a).replaceAll("$1");   // दुईवटा दुईवटा, एक-एक (= 2個ずつ, 一つずつ): one number
        Matcher o = NE_ORDINAL.matcher(a);
        StringBuffer ob = new StringBuffer();
        while (o.find()) o.appendReplacement(ob, NE_ORDINAL_VALUE.get(o.group(1) != null ? o.group(1) : o.group(2)));
        o.appendTail(ob);
        a = ob.toString();   // दोस्रो वर्ष = 2年目, दोस्रो तला = 2階
        Matcher w = NE_NUMBER_WORD.matcher(a);
        StringBuffer wb = new StringBuffer();
        while (w.find()) w.appendReplacement(wb, NE_NUMBER_VALUE.get(w.group(1)));
        w.appendTail(wb);
        a = wb.toString();
        a = NE_MINUS.matcher(a).replaceAll(" -");   // माइनस पाँच = -5 (the number word is a digit now)
        a = NE_HALF_PAST.matcher(a).replaceAll("$1 30 ");   // साढे दुई बजे = 2時半 (2:30)
        Matcher sc = NE_SCALES.matcher(a);
        StringBuffer sb = new StringBuffer();
        while (sc.find()) sc.appendReplacement(sb, scales(sc.group()));
        sc.appendTail(sb);
        a = sb.toString();
        Matcher mu = NE_MULTIPLIED.matcher(a);
        StringBuffer mb = new StringBuffer();
        while (mu.find()) {
            //up to 12 digits are multiplied: a longer digit run is left as written. The product is exact (12 digits
            //times करोड, 10^7, overflowed a long), as in the Python port, whose integers do not overflow
            String digits = mu.group(1);
            int dot = digits.indexOf('.');
            if ((dot < 0 ? digits.length() : dot) > 12) { mu.appendReplacement(mb, Matcher.quoteReplacement(mu.group(0))); continue; }
            java.math.BigDecimal base = new java.math.BigDecimal(digits);
            String u = mu.group(2);
            long mult = scale(u);
            java.math.BigDecimal v = base.multiply(java.math.BigDecimal.valueOf(mult)).stripTrailingZeros();
            mu.appendReplacement(mb, v.scale() < 0 ? v.setScale(0).toPlainString() : v.toPlainString());
        }
        mu.appendTail(mb);
        a = mb.toString();
        List<String> out = new ArrayList<>();
        Matcher m = NUMBER.matcher(a);
        while (m.find()) {
            String n = m.group().replaceFirst("^(-?)0+(?=\\d)", "$1");
            out.add(n);
        }
        return out;
    }

    /** the sum of the parts; the text as it stands when the scales do not go down (५० हजार ३ लाख: two numbers) */
    private static String scales(String t) {
        String[] w = t.trim().split("\\s+");
        long sum = 0, above = Long.MAX_VALUE;
        for (int i = 0; i + 1 < w.length; i += 2) {
            long scale = scale(w[i + 1]), part = Long.parseLong(w[i]) * scale;
            if (part >= above) return t;
            sum += part;
            above = scale;
        }
        return Long.toString(sum);
    }

    private static long scale(String u) {
        switch (u) {
            case "सय": return 100L;
            case "हजार": return 1000L;
            case "लाख": return 100000L;
            case "मिलियन": return 1000000L;
            case "करोड": return 10000000L;
            case "अर्ब": case "बिलियन": return 1000000000L;
            case "खर्ब": return 100000000000L;
            default: throw new IllegalArgumentException(u);
        }
    }
}
