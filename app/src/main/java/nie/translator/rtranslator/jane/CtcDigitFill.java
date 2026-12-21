package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.423 (setting ctcDigitFill, off by default; device magi.419: tdt 「一二三五。」 / ctc 「一二三4五。」 twice, the
 * user said 1, 2, 3, 4, 5): a number the transducer (TDT) heard and left out, put back from the CTC head.
 *
 * Applied only when the CTC text is the TDT text with exactly ONE number token more and nothing else differs.
 * Tokens: a run of ASCII / fullwidth digits is one token, each kanji numeral (〇一二三四五六七八九十百千万) is one token,
 * any other character is one token. 、。 and spaces are separators (ignored in the comparison, they also split tokens).
 * Number tokens compare by value (CTC 4 = TDT 四). The number goes in only between two tokens of the TDT text, at
 * least one of them a number (counting 一二三五, 1、2、3、5); not at the start or end. Not when the inserted number or a neighbour is a place-value kanji
 * (十百千万): 三五 / 三十五 and 一人 / 一万人 change magnitude, they are not a dropped item. A digit run is one token, so
 * 1235 against 12345 is a different number, not an insertion: left (which digit was lost inside a run is ambiguous),
 * and a digit inserted next to an ASCII digit with no separator (it would join that run) is refused too.
 * Written in the TDT's style: a single digit next to a kanji numeral as kanji, otherwise as the CTC wrote it; the
 * separator the TDT used between the two neighbours is repeated after it (1、2、3、5 -> 1、2、3、4、5).
 */
public final class CtcDigitFill {
    public static final String KEY = "ctcDigitFill";
    private static final String KANJI = "〇一二三四五六七八九";

    private CtcDigitFill() {}

    private static final class Tok {
        final String s; final int start, end; final Long value; final boolean kanji;
        Tok(String s, int start, int end, Long value, boolean kanji) { this.s = s; this.start = start; this.end = end; this.value = value; this.kanji = kanji; }
        boolean same(Tok o) { return value != null && o.value != null ? value.longValue() == o.value.longValue() : value == null && o.value == null && s.equals(o.s); }
    }

    static boolean separator(char c) { return c == '、' || c == '。' || c == ' ' || c == '\u3000'; }
    static boolean digit(char c) { return (c >= '0' && c <= '9') || (c >= '０' && c <= '９'); }
    static Long kanjiValue(char c) {
        int i = KANJI.indexOf(c);
        if (i >= 0) return (long) i;
        switch (c) { case '十': return 10L; case '百': return 100L; case '千': return 1000L; case '万': return 10000L; default: return null; }
    }

    private static boolean mult(Tok t) { return t.kanji && t.value >= 10; }

    private static List<Tok> tokens(String t) {
        List<Tok> out = new ArrayList<>();
        int i = 0, n = t.length();
        while (i < n) {
            char c = t.charAt(i);
            if (separator(c)) { i++; continue; }
            if (digit(c)) {
                int j = i;
                StringBuilder v = new StringBuilder();
                while (j < n && digit(t.charAt(j))) { char d = t.charAt(j); v.append((char) (d >= '０' ? d - '０' + '0' : d)); j++; }
                Long value = v.length() > 18 ? null : Long.parseLong(v.toString());
                if (value == null) return null;   //too long to read: no decision
                out.add(new Tok(t.substring(i, j), i, j, value, false));
                i = j;
                continue;
            }
            int cp = t.codePointAt(i), len = Character.charCount(cp);
            Long k = len == 1 ? kanjiValue(c) : null;
            out.add(new Tok(t.substring(i, i + len), i, i + len, k, k != null));
            i += len;
        }
        return out;
    }

    /** the TDT text with the one number the CTC head heard put back, or null: nothing to do */
    public static String fill(String tdt, String ctc) {
        if (tdt == null || ctc == null || tdt.isEmpty()) return null;
        List<Tok> a = tokens(tdt), b = tokens(ctc);
        if (a == null || b == null || b.size() != a.size() + 1) return null;
        int p = 0;
        while (p < a.size() && a.get(p).same(b.get(p))) p++;
        for (int i = p; i < a.size(); i++) if (!a.get(i).same(b.get(i + 1))) return null;
        Tok ins = b.get(p);
        if (ins.value == null || p == 0 || p == a.size()) return null;
        Tok left = a.get(p - 1), right = a.get(p);
        if (left.value == null && right.value == null) return null;
        //a place-value kanji (十百千万) inserted or next to the gap turns a count into a bigger number (三五 -> 三十五,
        //一人 -> 一万人): a change of magnitude, not a lost item -> left alone
        if (mult(ins) || mult(left) || mult(right)) return null;
        String num = (left.kanji || right.kanji) && ins.value < 10 ? String.valueOf(KANJI.charAt(ins.value.intValue())) : ins.s;
        String sep = tdt.substring(left.end, right.start);
        boolean asciiNum = digit(num.charAt(0));
        if (asciiNum && sep.isEmpty() && (!left.kanji && left.value != null || !right.kanji && right.value != null)) return null;
        return tdt.substring(0, right.start) + num + sep + tdt.substring(right.start);
    }

    /** the number put back, for the log */
    public static String inserted(String tdt, String filled) {
        if (filled == null) return null;
        int i = 0;
        while (i < tdt.length() && tdt.charAt(i) == filled.charAt(i)) i++;
        int j = i + 1;
        if (digit(filled.charAt(i))) while (j < filled.length() && digit(filled.charAt(j))) j++;
        return filled.substring(i, j);
    }
}
