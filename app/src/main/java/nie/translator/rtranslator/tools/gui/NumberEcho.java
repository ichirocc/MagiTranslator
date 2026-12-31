package nie.translator.rtranslator.tools.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A display-only line under a translation: the numbers of the original (with their Japanese counter) next to the
 * numbers of the translation, in ASCII digits, so the speaker can see at once that 9時 came out as ९ (9).
 * Times, doses and room numbers are short and easily misheard (correction_dict_candidates, 2026-12-05).
 * The message text itself (TTS, copy, history) is not changed.
 */
public final class NumberEcho {
    private NumberEcho() {}

    private static final String DIGIT = "[0-9０-９०-९]";
    private static final Pattern SOURCE = Pattern.compile(DIGIT + "+(?:[:：.]" + DIGIT + "+)?"
            + "(?:時半|時|分|錠|個|号室|番|度|円|日|月|回|人|歳|階|週間|年|割|ml|mg|kg|cc)?");
    private static final Pattern NUMBER = Pattern.compile(DIGIT + "+(?:[:：.]" + DIGIT + "+)?");

    /** Nepali number words (a correct translation often writes दुई, not २); छ (6) is left out: it is also "is" */
    private static final String[][] NE_WORDS = {{"एक", "1"}, {"एउटा", "1"}, {"दुई", "2"}, {"तीन", "3"}, {"चार", "4"},
            {"पाँच", "5"}, {"सात", "7"}, {"आठ", "8"}, {"नौ", "9"}, {"दस", "10"},
            //magi.212: up to 20 and the tens (बाह्र बजे for 12時 showed "?"); सत्र (17) left out: also "session"
            {"एघार", "11"}, {"बाह्र", "12"}, {"तेह्र", "13"}, {"चौध", "14"}, {"पन्ध्र", "15"}, {"सोह्र", "16"},
            {"अठार", "18"}, {"उन्नाइस", "19"}, {"बीस", "20"}, {"तीस", "30"}, {"चालीस", "40"}, {"पचास", "50"},
            {"पहिलो", "1"}, {"दोस्रो", "2"}, {"तेस्रो", "3"}, {"चौथो", "4"}};
    private static final Pattern NE_WORD;
    static {
        StringBuilder b = new StringBuilder();
        for (String[] w : NE_WORDS) b.append(b.length() == 0 ? "" : "|").append(w[0]);
        //a counter may follow (दुईवटा, तीनजना, दोस्रो पटक); no other letter
        NE_WORD = Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])(" + b + ")(?:वटा|ओटा|जना|पटक)?(?![\\u0900-\\u0963\\u0966-\\u097F])");
    }
    private static final Pattern ONE_WORD = Pattern.compile("प्रत्येक|हरेक|वर्षभरि");
    /** kanji numbers before a counter in a Japanese translation (三時, 二錠) */
    private static final Pattern JA_KANJI = Pattern.compile("[〇一二三四五六七八九十百千]+(?=時|分|錠|個|号|番|度|円|日|月|回|人|歳|階|週|年|つ|枚|本)");

    /** Vietnamese number words before a counter (hai viên, mười phút); năm, ba alone are also "year" and "father", một người is "a person" */
    private static final String[] VI_WORDS = {"một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín", "mười"};
    private static final Pattern VI_WORD = Pattern.compile("(?<![\\p{L}\\p{M}])(mười )?(" + String.join("|", VI_WORDS) + ")(?: giờ| phút| ngày| tuần| tháng| tuổi| viên| giọt| gói| ống| lần| người| ly| cốc| cái| chai| miếng| độ| tầng| phòng)(?![\\p{L}\\p{M}]| nữa)(?<!(?<!mười )một (?:giờ|phút|ngày|tuần|tháng|người|ly|cốc|cái|chai|miếng|phòng))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** "🔢 9時 1錠 → 9 1", or null when the original has no number */
    public static String line(String original, String translation) {
        if (original == null || translation == null) return null;
        //a temperature 38度2分 is written 38.2 in the translation
        original = original.replaceAll("([0-9０-９]+)度([0-9０-９])分", "$1.$2度");
        List<String> src = sourceNumbers(original), dst = numbers(translation);
        if (src.isEmpty()) return null;
        //a lone 1 is often translated by a word: 1ケアごとに "each care" (प्रत्येक, हरेक), 1年間 "all year" (वर्षभरि);
        //only when nothing else was found, so these words never add a 1 to other numbers
        if (dst.isEmpty() && src.size() == 1 && src.get(0).matches("[1１](?![0-9０-９.]).*") && ONE_WORD.matcher(translation).find())
            dst.add("1");
        return "🔢 " + String.join(" ", src) + " → " + (dst.isEmpty() ? "?" : String.join(" ", dst));
    }

    /** magi.214: the original's numbers in reading order, kanji ones before a counter too (三時, 二錠: no line was
     *  shown for them); 十分 alone is "enough", not 10 minutes */
    private static final Pattern JA_KANJI_SOURCE = Pattern.compile("[〇一二三四五六七八九十百]+(時半|時|分|錠|個|号室|番|回|人|歳|階|週間|日|月|年|割)");

    static List<String> sourceNumbers(String original) {
        java.util.TreeMap<Integer, String> at = new java.util.TreeMap<>();
        Matcher m = SOURCE.matcher(original);
        while (m.find()) at.put(m.start(), ascii(m.group()));
        m = JA_KANJI_SOURCE.matcher(original);
        while (m.find()) {
            String num = m.group().substring(0, m.start(1) - m.start());
            if (num.equals("十") && m.group(1).equals("分")) continue;
            at.put(m.start(), kanji(num) + m.group(1));
        }
        return new ArrayList<>(at.values());
    }

    /** the numbers of a translation in reading order: digits, Nepali number words, kanji numbers */
    static List<String> numbers(String s) {
        java.util.TreeMap<Integer, String> at = new java.util.TreeMap<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) at.put(m.start(), ascii(m.group()));
        m = NE_WORD.matcher(s);
        while (m.find()) for (String[] w : NE_WORDS) if (w[0].equals(m.group(1))) at.put(m.start(), w[1]);
        m = JA_KANJI.matcher(s);
        while (m.find()) at.put(m.start(), kanji(m.group()));
        m = VI_WORD.matcher(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC));
        while (m.find()) at.put(m.start(), String.valueOf((m.group(1) == null ? 0 : 10) + java.util.Arrays.asList(VI_WORDS).indexOf(m.group(2).toLowerCase(java.util.Locale.ROOT)) + 1));
        return new ArrayList<>(at.values());
    }

    static String kanji(String t) {
        String d = "〇一二三四五六七八九";
        int v = 0, cur = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            int k = d.indexOf(c);
            if (k >= 0) { cur = cur * 10 + k; continue; }
            int unit = c == '十' ? 10 : c == '百' ? 100 : 1000;
            v += (cur == 0 ? 1 : cur) * unit;
            cur = 0;
        }
        return String.valueOf(v + cur);
    }

    private static List<String> all(Pattern p, String s) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) out.add(ascii(m.group()));
        return out;
    }

    static String ascii(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            else if (c >= '०' && c <= '९') c = (char) ('0' + (c - '०'));
            else if (c == '：') c = ':';
            b.append(c);
        }
        return b.toString();
    }
}
