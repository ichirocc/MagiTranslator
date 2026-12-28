package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.399 (device 12-19 13:18-13:19): counting aloud (十五十六十七十八, 九十十一十二, 二十五。二十六。) went to PLaMo,
 * which lost numbers (१०, १६, १८), read 九十十一 as ९० or added numbers from the conversation (२५, २०, २१, २३। २६।).
 * A text that is only kanji numerals (1-99) and punctuation is written in Nepali digits here instead. Run together,
 * the reading that counts up by one is chosen (九十十一十二: 9, 10, 11, 12); otherwise the fewest numbers.
 */
public final class CountingNumbers {
    private CountingNumbers() {}

    private static final String ONE_TO_NINE = "一二三四五六七八九";
    private static final int MAX_CHARS = 40;

    /** The Nepali text for a counting-only Japanese text, or null when the text is anything else */
    public static String toNe(String ja) { return MagiText.pickOrNull("count", () -> toNeJava(ja), ja); }

    private static String toNeJava(String ja) {
        List<Integer> nums = numbers(ja);
        if (nums == null) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nums.size(); i++) {
            if (i > 0) out.append(", ");
            out.append(devanagari(nums.get(i)));
        }
        return out.append("।").toString();
    }

    /**
     * magi.405 (setting countingFix; device 12-19 8:50, ja->vi): counting aloud in digits for Vietnamese. The model joined
     * the numerals into one number (八十三五 -> 835, 九五 -> 95); here 83, 5 and 9, 5.
     */
    public static String toVi(String ja) {
        List<Integer> nums = numbers(ja);
        if (nums == null) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nums.size(); i++) {
            if (i > 0) out.append(", ");
            out.append(nums.get(i));
        }
        return out.append(".").toString();
    }

    /**
     * magi.406 (setting countingFix; device 12-20 08:50:39): said 「し、80、35」, the transducer wrote 八十三五 (a 十 lost) and
     * the CTC head し八十三十五. Both counting only (the CTC text after one leading kana), the CTC one with more 十:
     * its numerals are used. Null when the transducer's text stays.
     */
    public static String fromCtc(String tdt, String ctc) {
        if (tdt == null || ctc == null || numbers(tdt) == null) return null;
        String c = ctc.trim();
        int k = 0;
        while (k < c.length() && k < 1 && c.charAt(k) >= 'ぁ' && c.charAt(k) <= 'ゖ') k++;
        c = c.substring(k).trim();
        if (c.isEmpty() || numbers(c) == null) return null;
        return tens(c) > tens(tdt) ? c : null;
    }

    private static int tens(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '十') n++;
        return n;
    }

    /** magi.403: the last number of a counting-only text, or -1 */
    public static int last(String ja) {
        List<Integer> nums = numbers(ja);
        return nums == null ? -1 : nums.get(nums.size() - 1);
    }

    /** magi.403: true when the text is counting only (kanji numerals 1-99 and punctuation) */
    public static boolean isCounting(String ja) { return numbers(ja) != null || digitsOnly(ja); }

    /**
     * magi.404 (review of magi.403): Whisper often writes Japanese numbers in digits (「18。」「19、20」): numbers of
     * 1-99 in ASCII or full-width digits and punctuation only. Used for the language choice only (the translation of
     * such a text is left as before)
     */
    static boolean digitsOnly(String ja) {
        if (ja == null) return false;
        String t = ja.trim();
        if (t.isEmpty() || t.length() > MAX_CHARS) return false;
        int run = 0, numbers = 0;
        for (int i = 0; i <= t.length(); i++) {
            char c = i < t.length() ? t.charAt(i) : '。';
            if ((c >= '0' && c <= '9') || (c >= '０' && c <= '９')) { run++; continue; }
            if ("、。・，．,. 　!！".indexOf(c) < 0) return false;
            if (run > 2) return false;
            if (run > 0) numbers++;
            run = 0;
        }
        return numbers > 0;
    }

    private static final String[] KANA_ONES = {"", "いち", "に", "さん", "よん", "ご", "ろく", "なな", "はち", "きゅう"};
    private static final String[][] KANA_ALT = {{"し", "4"}, {"しち", "7"}, {"く", "9"}};

    /** 1-99 read in hiragana (に, さん, じゅうはち, にじゅう), or 0 */
    static int kanaValue(String k) {
        int ten = k.indexOf("じゅう");
        if (ten < 0) return kanaOne(k);
        if (k.indexOf("じゅう", ten + 3) >= 0) return 0;
        String a = k.substring(0, ten), b = k.substring(ten + 3);
        int tens = a.isEmpty() ? 1 : kanaOne(a), ones = b.isEmpty() ? 0 : kanaOne(b);
        if (tens <= 0 || tens == 1 && !a.isEmpty() || (!b.isEmpty() && ones <= 0)) return 0;
        return tens * 10 + ones;
    }

    private static int kanaOne(String k) {
        for (int i = 1; i < KANA_ONES.length; i++) if (KANA_ONES[i].equals(k)) return i;
        for (String[] a : KANA_ALT) if (a[0].equals(k)) return Integer.parseInt(a[1]);
        return 0;
    }

    /**
     * magi.403 (setting countingFix): during counting aloud, a short part recognised as one hiragana number
     * (「に。」「さん。」: the counting's next number, heard without context) in Nepali digits. Only the number after
     * the one counted before ({@code before}), so a particle or 「さん」 on its own is never taken for a number.
     */
    public static String followNe(String ja, int before) {
        if (ja == null || before < 0) return null;
        String t = ja.trim();
        StringBuilder k = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ("、。・，．,. 　!！".indexOf(c) >= 0) continue;
            if (c < 'ぁ' || c > 'ゖ') return null;
            k.append(c);
        }
        if (k.length() == 0 || k.length() > 6) return null;
        int v = kanaValue(k.toString());
        return v > 0 && v == before + 1 ? devanagari(v) + "।" : null;
    }

    private static List<Integer> numbers(String ja) {
        if (ja == null) return null;
        String t = ja.trim();
        if (t.isEmpty() || t.length() > MAX_CHARS) return null;
        List<String> chunks = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '十' || ONE_TO_NINE.indexOf(c) >= 0) cur.append(c);
            else if ("、。・，．,. 　!！".indexOf(c) >= 0) { if (cur.length() > 0) { chunks.add(cur.toString()); cur.setLength(0); } }
            else return null;
        }
        if (cur.length() > 0) chunks.add(cur.toString());
        if (chunks.isEmpty()) return null;
        List<Integer> nums = new ArrayList<>();
        for (String ch : chunks) {
            List<Integer> best = bestParse(ch, nums.isEmpty() ? -1 : nums.get(nums.size() - 1));
            if (best == null) return null;
            nums.addAll(best);
        }
        return nums;
    }

    /** the parse of a run of numerals with the most steps of +1 (the number before it counted), then the fewest numbers */
    static List<Integer> bestParse(String s, int before) {
        // magi.419 (device 12-21 16:41:37): 「一、二、三、三十五、八十、九十。」 gave ९, १० for the last part. A part that
        // is one number by itself (九十) stays one number unless its split continues the count (八、九十 -> 8, 9, 10)
        int whole = value(s);
        if (whole > 0 && s.length() > 1) {
            int first = value(s.substring(0, 1));
            if (before < 0 || first != before + 1) {
                List<Integer> one = new ArrayList<>();
                one.add(whole);
                return one;
            }
        }
        List<List<Integer>> all = new ArrayList<>();
        parse(s, 0, new ArrayList<>(), all);
        List<Integer> best = null;
        int bestSteps = -1;
        for (List<Integer> p : all) {
            int steps = 0, prev = before;
            for (int n : p) { if (prev >= 0 && n == prev + 1) steps++; prev = n; }
            // magi.421 (BUG-03): a run counts on only when it continues the number before it (九十 after 八十 is 90, not 9, 10);
            // with nothing before, a lone +1 step is not counting (二十一 stays 21)
            if (before >= 0 ? p.get(0) != before + 1 : steps < 2) steps = 0;
            if (best == null || steps > bestSteps || (steps == bestSteps && p.size() < best.size())) { best = p; bestSteps = steps; }
        }
        return best;
    }

    private static void parse(String s, int at, List<Integer> sofar, List<List<Integer>> all) {
        if (all.size() > 2000) return;
        if (at == s.length()) { all.add(new ArrayList<>(sofar)); return; }
        for (int len = 1; len <= 3 && at + len <= s.length(); len++) {
            int v = value(s.substring(at, at + len));
            if (v <= 0) continue;
            sofar.add(v);
            parse(s, at + len, sofar, all);
            sofar.remove(sofar.size() - 1);
        }
    }

    /** 1-99 in kanji (九, 十, 十五, 二十, 三十五), or 0 when not such a number */
    static int value(String k) {
        if (k.length() == 1) {
            if (k.charAt(0) == '十') return 10;
            return ONE_TO_NINE.indexOf(k.charAt(0)) + 1;
        }
        int ten = k.indexOf('十');
        if (ten < 0 || k.indexOf('十', ten + 1) >= 0) return 0;
        String a = k.substring(0, ten), b = k.substring(ten + 1);
        int tens = a.isEmpty() ? 1 : ONE_TO_NINE.indexOf(a.charAt(0)) + 1;
        int ones = b.isEmpty() ? 0 : ONE_TO_NINE.indexOf(b.charAt(0)) + 1;
        if (tens <= 0 || (!b.isEmpty() && ones <= 0) || a.length() > 1 || b.length() > 1) return 0;
        if (a.equals("一")) return 0;   //一十 is not said
        return tens * 10 + ones;
    }

    static String devanagari(int n) {
        String d = Integer.toString(n);
        StringBuilder sb = new StringBuilder();
        for (char c : d.toCharArray()) sb.append((char) ('०' + (c - '0')));
        return sb.toString();
    }
}
