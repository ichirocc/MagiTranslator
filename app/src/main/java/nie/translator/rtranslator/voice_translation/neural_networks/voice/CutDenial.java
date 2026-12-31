package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * A Japanese part cut just before the end of a denial is written as the opposite: 「便が出ていません」 as 「便が出ています。」 (public
 * check 12-31: 48 of 288 denials cut there; neither the text nor the CTC tells). The next part begins half a second before
 * the cut, and it had the denial in its first words in all 48: 「出ていません。」. The same predicate must be in both; a sentence of
 * its own that denies something else is left alone. The same in Rust: flow::cut_denial.
 */
final class CutDenial {
    /** the denial begins within so many characters, and at most so many stand before its predicate (the noun, heard twice) */
    private static final int HEAD = 12, BEFORE = 4;
    /** hiragana after the word a predicate begins with */
    private static final int ENDING = 7;
    /** longest first */
    private static final String[] SAID = {"ました", "でした", "ます", "です", "る", "た", "だ", "う", "く", "ぐ", "す", "つ", "ぬ", "ぶ", "む", "い"};
    private static final String[] DENIED = {"ません", "ない", "なかっ", "なく"};
    /** rows of the kana table a verb's ending moves in, with the form before た / て */
    private static final String[] ROWS = {"かきくけこい", "がぎぐげごい", "さしすせそ", "たちつてとっ", "なにぬねのん", "ばびぶべぼん", "まみむめもん", "らりるれろっ", "わいうえおっ"};

    private CutDenial() {}

    private static boolean kana(char c) { return c >= 'ぁ' && c <= 'ゖ'; }
    /** kanji or katakana: what a word is known by */
    private static boolean word(char c) { return c >= '一' && c <= '鿿' || c == '々' || c >= 'ァ' && c <= 'ー'; }
    private static boolean mark(char c) { return "。．.、，,！!？? 　".indexOf(c) >= 0; }

    private static int denial(String t, int from, int to) {
        for (int i = from; i < to; i++) for (String d : DENIED) if (t.startsWith(d, i)) return i;
        return -1;
    }

    /** the start of the last sentence */
    static int lastSentence(String t) {
        int i = t.length();
        while (i > 0 && mark(t.charAt(i - 1))) i--;
        while (i > 0 && "。．？！?!".indexOf(t.charAt(i - 1)) < 0) i--;
        return i;
    }

    /**
     * @param said the last sentence of the part before the cut; {@code next}: the part after it, which begins with sound of the first
     * @return where {@code said} ends and {@code next} goes on, for one sentence with its denial; null: nothing was turned round
     */
    static int[] at(String said, String next) {
        int end = said.length();
        while (end > 0 && mark(said.charAt(end - 1))) end--;
        String b = said.substring(0, end), ending = null;
        for (String s : SAID) if (b.endsWith(s)) { ending = s; break; }
        if (ending == null || denial(b, Math.max(0, end - 8), end) >= 0) return null;
        int stem = end - ending.length();

        int n0 = 0;
        while (n0 < next.length() && mark(next.charAt(n0))) n0++;
        int stop = n0;
        while (stop < next.length() && stop < n0 + HEAD && "。．？！?!".indexOf(next.charAt(stop)) < 0) stop++;
        boolean polite = ending.startsWith("ま");
        if (polite && next.startsWith("せん", n0)) return new int[]{stem + 1, n0};
        int no = denial(next, n0, stop);
        if (no < 0) return null;
        if (no == n0) return polite && next.startsWith("ません", n0) ? new int[]{stem, n0} : null;

        boolean copula = ending.startsWith("で");
        int w = no;   //the end of the word the denied predicate begins with
        while (w > n0 && kana(next.charAt(w - 1))) w--;
        if (w == n0) {   //hiragana only
            String y = next.substring(n0, no);
            if (copula && (y.startsWith("では") || y.startsWith("じゃ"))) return new int[]{stem, n0};
            if (!b.startsWith(y, stem - y.length())) return null;
            return y.length() > 1 || polite && (b.startsWith("てい", stem - 2) || b.startsWith("でい", stem - 2)) ? new int[]{stem - y.length(), n0} : null;
        }
        int v = end;
        while (v > 0 && kana(b.charAt(v - 1))) v--;
        if (v == 0 || end - v > ENDING || no - w > ENDING) return null;
        int same = 0;
        while (same < v && same < w - n0 && word(b.charAt(v - 1 - same)) && b.charAt(v - 1 - same) == next.charAt(w - 1 - same)) same++;
        boolean whole = same > 0 && (same == v || !word(b.charAt(v - 1 - same)) || same == w - n0 || !word(next.charAt(w - 1 - same)));
        if (!whole || w - same - n0 > BEFORE) return null;
        String after = b.substring(v), denied = next.substring(w);
        boolean sameEnding;
        if (after.equals(ending) && copula) sameEnding = denied.startsWith("では") || denied.startsWith("じゃ");
        else if (after.isEmpty()) sameEnding = false;
        else if (after.length() > ending.length() && "がはにもとをのへで".indexOf(after.charAt(0)) >= 0) sameEnding = after.substring(0, stem - v).equals(next.substring(w, no));
        else sameEnding = after.charAt(0) == denied.charAt(0) || after.charAt(0) == 'い' && denied.charAt(0) == 'く' || row(after.charAt(0), denied.charAt(0))
                || polite && after.equals(ending) && denied.startsWith("ません") || after.equals("る") && w == no;
        return sameEnding ? new int[]{v - same, w - same} : null;
    }

    private static boolean row(char a, char b) {
        for (String r : ROWS) if (r.indexOf(a) >= 0 && r.indexOf(b) >= 0) return true;
        return false;
    }
}
