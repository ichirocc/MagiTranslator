package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Two number words of Nepali side by side, before {@link NeNumberNormalizer} (ne->ja only, never throws).
 * - "two or three": दुई तीन मिनेट -> 2-3 मिनेट, पाँच सात जना -> 5-7 जना, दस पन्ध्र मिनेट -> 10-15 मिनेट. As words they came out as
 *   "two people for three minutes", "57 people", "5:45"
 * - tens and ones said apart, of a percentage only: नब्बे दुई प्रतिशत -> 92 प्रतिशत ("oxygen 90 is 2 percent")
 */
final class NeNumberPairs {
    private NeNumberPairs() {}

    private static final String LETTER = "[\\u0900-\\u0963\\u0970-\\u097F]";
    private static final String UNIT = "(?:मिनेट|मिनट|सेकेन्ड|घण्टा|घन्टा|घंटा|दिन|हप्ता|महिना|वर्ष|बर्ष|साल|जना|वटा|ओटा|पटक|चोटि|चोटी|बजे|चक्की|ट्याब्लेट|ट्याबलेट|गोली|क्याप्सुल|चम्चा|गिलास|कप|थोपा|मिटर|किलो|केजी|लिटर|मिलि|एमएल|एमजी|ग्राम|सय|हजार|लाख|रुपैयाँ|पाइला|तला)";
    private static final Pattern PAIR = Patterns.of("(?<![\\u0900-\\u097F0-9.,:/-])(" + LETTER + "+|[0-9]{1,2})\\s+(" + LETTER + "+|[0-9]{1,2})(?=\\s+(" + LETTER + "+))");
    /** Words the first number belongs to: रुम दुई तीन जना, एक चक्की दुई तीन पटक is no case of it (the unit stands between) */
    private static final Pattern NAMED = Patterns.of("(?:कोठा|रुम|रूम|बेड|नम्बर|वार्ड|तला|चक्की|गोली|ट्याब्लेट|ट्याबलेट|दशमलव|पोइन्ट|सय|हजार|लाख|साढे|साडे|सवा|पौने)\\s+$");
    private static final Pattern COUNTED = Patterns.of("^" + UNIT);
    private static final Pattern NUMBER_BEFORE = Patterns.of("(" + LETTER + "+|[0-9]+)\\s+$");

    static String write(String t) {
        try {
            if (t == null) return null;
            Matcher m = PAIR.matcher(t);
            StringBuilder b = new StringBuilder();
            int done = 0, at = 0;
            while (m.find(at)) {
                int x = value(m.group(1)), y = value(m.group(2));
                String unit = m.group(3), to = null, front = t.substring(done, m.start());
                if (x > 0 && y > 0 && !after(front)) {
                    if (range(x, y) && COUNTED.matcher(unit).find()) to = x + "-" + y;
                    else if (x >= 20 && x % 10 == 0 && y <= 9 && unit.startsWith("प्रतिशत")) to = "" + (x + y);
                }
                if (to == null) { at = m.end(1); continue; }
                b.append(t, done, m.start()).append(to);
                done = at = m.end();
            }
            return done == 0 ? t : b.append(t, done, t.length()).toString();
        } catch (RuntimeException e) { return t; }
    }

    private static boolean after(String front) {
        if (NAMED.matcher(front).find()) return true;
        Matcher m = NUMBER_BEFORE.matcher(front);   // एक दुई तीन: counting, or read one by one
        return m.find() && value(m.group(1)) >= 0;
    }

    /** what people say for "about": the next number, 5-7, 2-4, or in fives and tens (10-15, 20-30) */
    private static boolean range(int x, int y) {
        return y == x + 1 || x == 5 && y == 7 || x == 2 && y == 4 || x == 10 && y == 12 || x >= 10 && x % 5 == 0 && (y == x + 5 || y == x + 10 && x % 10 == 0);
    }

    private static int value(String s) {
        if (s.matches("[0-9]{1,3}")) return Integer.parseInt(s);
        if (s.equals("शून्य")) return 0;
        Integer v = NeNumberNormalizer.word(s);
        return v == null ? -1 : v;
    }
}
