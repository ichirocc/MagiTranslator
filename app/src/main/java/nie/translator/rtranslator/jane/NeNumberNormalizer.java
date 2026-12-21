package nie.translator.rtranslator.jane;

import java.util.*;
import java.util.regex.*;

/**
 * ネパール語の数詞を数字に置き換える前処理（ne->ja 翻訳の直前、ASR 出力の表記統一にも使える）。
 * - 11〜99 の数詞（不規則な単語・綴りの揺れ込み）を数字へ。例: सत्तरी मिनेट -> 70 मिनेट
 * - सवा/साढे/पौने + 数 + बजे（時刻）-> 2:15 / 2:30 / 1:45 बजे
 * - सवा/साढे/पौने + 数（量）-> 2.25 / 2.5 / 1.75、डेढ -> 1.5、अढाई -> 2.5
 * - デーヴァナーガリー数字 ०-९ -> 0-9
 * 1 桁の数（एक, छ など）は単独では変換しない（छ は「〜です」とも読めるため）。सवा/पौने/साढे の後ろだけ読む。
 * 後ろに सय/हजार/लाख/करोड が続く数は大きな数の一部なので変換しない。
 * Generated from ColabMagi pipeline _NE_NUM_WORDS_11_99 (2026-12-21).
 */
public final class NeNumberNormalizer {
    private NeNumberNormalizer() {}

    private static final String[][] WORDS = {
        {"एघार", "11"},
        {"बाह्र", "12"},
        {"तेह्र", "13"},
        {"चौध", "14"},
        {"पन्ध्र", "15"},
        {"सोह्र", "16"},
        {"सत्र", "17"},
        {"अठार", "18"},
        {"उन्नाइस", "19"},
        {"उन्नाईस", "19"},
        {"बिस", "20"},
        {"बीस", "20"},
        {"एक्काइस", "21"},
        {"एक्काईस", "21"},
        {"बाइस", "22"},
        {"बाईस", "22"},
        {"तेइस", "23"},
        {"तेईस", "23"},
        {"चौबीस", "24"},
        {"पच्चीस", "25"},
        {"छब्बीस", "26"},
        {"सत्ताइस", "27"},
        {"सत्ताईस", "27"},
        {"अट्ठाइस", "28"},
        {"अठ्ठाइस", "28"},
        {"अठ्ठाईस", "28"},
        {"उनन्तीस", "29"},
        {"तीस", "30"},
        {"एकतीस", "31"},
        {"बत्तीस", "32"},
        {"तेत्तीस", "33"},
        {"चौँतीस", "34"},
        {"चौंतीस", "34"},
        {"पैँतीस", "35"},
        {"पैंतीस", "35"},
        {"छत्तीस", "36"},
        {"सैँतीस", "37"},
        {"सैंतीस", "37"},
        {"अठतीस", "38"},
        {"अड्तीस", "38"},
        {"उनन्चालीस", "39"},
        {"चालिस", "40"},
        {"चालीस", "40"},
        {"एकचालीस", "41"},
        {"बयालीस", "42"},
        {"त्रिचालीस", "43"},
        {"चवालीस", "44"},
        {"पैँतालीस", "45"},
        {"पैंतालिस", "45"},
        {"पैंतालीस", "45"},
        {"छयालीस", "46"},
        {"सतचालीस", "47"},
        {"अठचालीस", "48"},
        {"उनन्चास", "49"},
        {"पचास", "50"},
        {"एकाउन्न", "51"},
        {"बाउन्न", "52"},
        {"त्रिपन्न", "53"},
        {"चउन्न", "54"},
        {"पचपन्न", "55"},
        {"छपन्न", "56"},
        {"सन्ताउन्न", "57"},
        {"अन्ठाउन्न", "58"},
        {"उनन्साठी", "59"},
        {"साठी", "60"},
        {"साठ्ठी", "60"},
        {"एकसट्ठी", "61"},
        {"बयसट्ठी", "62"},
        {"त्रिसट्ठी", "63"},
        {"चौँसट्ठी", "64"},
        {"चौंसट्ठी", "64"},
        {"पैँसट्ठी", "65"},
        {"पैंसट्ठी", "65"},
        {"छयसट्ठी", "66"},
        {"सतसट्ठी", "67"},
        {"अठसट्ठी", "68"},
        {"उनन्सत्तरी", "69"},
        {"सत्तरी", "70"},
        {"एकहत्तर", "71"},
        {"बहत्तर", "72"},
        {"त्रिहत्तर", "73"},
        {"चौहत्तर", "74"},
        {"पचहत्तर", "75"},
        {"छयहत्तर", "76"},
        {"सतहत्तर", "77"},
        {"अठहत्तर", "78"},
        {"उनासी", "79"},
        {"असी", "80"},
        {"अस्सी", "80"},
        {"एकासी", "81"},
        {"बयासी", "82"},
        {"त्रियासी", "83"},
        {"चौरासी", "84"},
        {"पचासी", "85"},
        {"छयासी", "86"},
        {"सतासी", "87"},
        {"अठासी", "88"},
        {"उनान्नब्बे", "89"},
        {"नब्बे", "90"},
        {"एकान्नब्बे", "91"},
        {"बयान्नब्बे", "92"},
        {"त्रियान्नब्बे", "93"},
        {"चौरान्नब्बे", "94"},
        {"पन्चानब्बे", "95"},
        {"छयान्नब्बे", "96"},
        {"सन्तान्नब्बे", "97"},
        {"अन्ठान्नब्बे", "98"},
        {"उनान्सय", "99"}
    };
    private static final String[][] SMALL = {
        {"एक", "1"},
        {"दुई", "2"},
        {"तीन", "3"},
        {"चार", "4"},
        {"पाँच", "5"},
        {"छ", "6"},
        {"सात", "7"},
        {"आठ", "8"},
        {"नौ", "9"},
        {"दस", "10"},
        {"दश", "10"}
    };
    private static final Map<String, Integer> NUM = new HashMap<>();
    private static final Pattern WORD_RE, FRAC_RE, BIG_AFTER = Pattern.compile("^\\s*(सय|हजार|लाख|करोड)");
    private static final String DEV = "\\u0900-\\u097F";
    static {
        List<String> keys = new ArrayList<>();
        for (String[] e : WORDS) { NUM.put(e[0], Integer.parseInt(e[1])); keys.add(e[0]); }
        List<String> any = new ArrayList<>(keys);
        for (String[] e : SMALL) { NUM.putIfAbsent(e[0], Integer.parseInt(e[1])); any.add(e[0]); }
        Comparator<String> byLen = (a, b) -> b.length() - a.length();
        keys.sort(byLen); any.sort(byLen);
        WORD_RE = Pattern.compile("(?<![" + DEV + "])(" + alt(keys) + ")(?![" + DEV + "])");
        FRAC_RE = Pattern.compile("(?<![" + DEV + "])(सवा|साढे|साढ़े|पौने)\\s+(" + alt(any) + "|[0-9]+)(?![" + DEV + "0-9])(\\s+बजे)?");
    }
    private static String alt(List<String> ws) {
        StringBuilder b = new StringBuilder();
        for (String w : ws) { if (b.length() > 0) b.append('|'); b.append(Pattern.quote(w)); }
        return b.toString();
    }
    private static String digits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) b.append(c >= '०' && c <= '९' ? (char) ('0' + (c - '०')) : c);
        return b.toString();
    }
    private static int val(String w) { Integer v = NUM.get(w); return v != null ? v : Integer.parseInt(w); }
    private static String dec(double v) {
        String s = String.valueOf(v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private static final Pattern BIG_RE;
    static {
        List<String> any = new ArrayList<>(NUM.keySet());
        any.sort((a, b) -> b.length() - a.length());
        String n = "(?:" + alt(any) + "|[0-9]+(?:\\.[0-9]+)?)";
        String g = n + "\\s*(?:करोड|लाख|हजार|सय)";
        BIG_RE = Pattern.compile("(?<![" + DEV + "0-9])(?:(?:सवा|साढे|साढ़े|पौने)\\s+)?" + g + "(?:\\s+" + g + ")*(?:\\s+" + n + ")?(?![" + DEV + "0-9])");
    }
    private static final Pattern PART = Pattern.compile("(\\S+?)\\s*(करोड|लाख|हजार|सय)?(?:\\s+|$)");
    /** 大きな数（करोड=1000万, लाख=10万, हजार=千, सय=百）をまとめて数字へ。例: अठतीस करोड -> 380000000 */
    private static String bigNumbers(String s) {
        Matcher m = BIG_RE.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String span = m.group();
            String[] tok = span.trim().split("\\s+");
            double total = 0, cur = 0, adj = 0; boolean ok = true;
            int i0 = 0;
            if (tok[0].equals("सवा")) { adj = 0.25; i0 = 1; }
            else if (tok[0].startsWith("साढ")) { adj = 0.5; i0 = 1; }
            else if (tok[0].equals("पौने")) { adj = -0.25; i0 = 1; }
            for (int i = i0; i < tok.length; i++) {
                String t = tok[i], mult = null;
                for (String u : new String[]{"करोड", "लाख", "हजार", "सय"}) {
                    if (t.equals(u)) { mult = u; t = null; break; }
                    if (t.endsWith(u) && t.length() > u.length()) { mult = u; t = t.substring(0, t.length() - u.length()); break; }
                }
                if (t != null) {
                    try { cur = val(t) + (i == i0 ? adj : 0); } catch (RuntimeException e) { ok = false; break; }
                    if (mult == null && i + 1 < tok.length) continue;
                }
                if (mult != null) {
                    long f = mult.equals("करोड") ? 10000000L : mult.equals("लाख") ? 100000L : mult.equals("हजार") ? 1000L : 100L;
                    total += cur * f; cur = 0;
                }
            }
            total += cur;
            String r = ok ? dec(Math.round(total * 100) / 100.0).replace("E", "e") : span;
            if (ok && total >= 1e7) r = String.valueOf(Math.round(total));
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString();
    }

    public static String normalize(String text) {
        if (text == null || text.isEmpty()) return text;
        String s = bigNumbers(digits(text));
        // 1) सवा/साढे/पौने + 数 (+ बजे)
        Matcher m = FRAC_RE.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            if (BIG_AFTER.matcher(s.substring(m.end())).find()) { m.appendReplacement(out, Matcher.quoteReplacement(m.group())); continue; }
            String q = m.group(1); int n = val(m.group(2)); boolean clock = m.group(3) != null;
            String r;
            if (clock) {
                if (q.equals("सवा")) r = n + ":15";
                else if (q.startsWith("साढ")) r = n + ":30";
                else r = (n == 1 ? 12 : n - 1) + ":45";
                r += " बजे";
            } else {
                double v = q.equals("सवा") ? n + 0.25 : q.startsWith("साढ") ? n + 0.5 : n - 0.25;
                r = dec(v);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        s = out.toString();
        // 2) डेढ / अढाई
        s = s.replaceAll("(?<![" + DEV + "])डेढ(?![" + DEV + "])", "1.5").replaceAll("(?<![" + DEV + "])अढा(ई|इ)(?![" + DEV + "])", "2.5");
        // 3) 11〜99 の数詞
        m = WORD_RE.matcher(s);
        out = new StringBuffer();
        while (m.find()) {
            String r = BIG_AFTER.matcher(s.substring(m.end())).find() ? m.group() : String.valueOf(NUM.get(m.group(1)));
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString();
    }
}
