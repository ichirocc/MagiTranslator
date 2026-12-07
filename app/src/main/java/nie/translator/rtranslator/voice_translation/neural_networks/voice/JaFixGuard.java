package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.177: whether Gemini Nano's proofread Japanese (NanoJaFix) is used. Plain Java (tested in CI).
 *
 * "same": nothing to do (also when only punctuation or spaces differ: 「田中さん」 -> 「田中さん。」 translated the same
 * sentence again in magi.176). "changed": translate the new sentence. Anything else: the reason the answer is not used.
 *
 * Rules on the sentence without punctuation and spaces:
 * - one line, no explanation brackets
 * - length within +-30 % of the input
 * - at least half of the answer's characters are in the input, OR the same length with at most 2 characters
 *   swapped, kanji for kanji (a short homophone fix: 解除 -> 介助, 気象 -> 起床, which the half rule rejected in magi.176)
 * - up to 4 characters: only the swap rule (the half rule let はい -> いいえ through)
 */
public final class JaFixGuard {
    private JaFixGuard() {}

    static final int MAX_SWAPS = 2;

    /** punctuation, brackets of speech and spaces that do not change what is translated */
    static String bare(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '　') continue;
            if ("。、．，.,!?！？・…~〜「」『』\"'".indexOf(c) >= 0) continue;
            b.append(c);
        }
        return b.toString();
    }

    /** a long-vowel mark after kana is part of the word (ケアー, スプーン): kept */
    private static boolean isKana(char c) {
        return (c >= 'ぁ' && c <= 'ゟ') || (c >= '゠' && c <= 'ヿ');
    }

    /** homophone errors of the recogniser are kanji for kanji (解除/介助); kana swaps change the meaning (はい/いえ) */
    static boolean isKanji(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    public static String check(String input, String fixed) {
        if (fixed == null || fixed.trim().isEmpty()) return "rejected (empty)";
        String in = bare(input), out = bare(fixed);
        if (out.isEmpty()) return "rejected (empty)";
        if (out.equals(in)) return "same";
        if (fixed.indexOf('(') >= 0 || fixed.indexOf('（') >= 0) return "rejected (brackets)";
        int lo = (int) (in.length() * 0.7), hi = (int) (in.length() * 1.3) + 1;
        if (out.length() < lo || out.length() > hi) return "rejected (length)";
        boolean shortInput = in.length() <= 4;
        int kept = 0;
        for (int i = 0; i < out.length(); i++) if (in.indexOf(out.charAt(i)) >= 0) kept++;
        if (!shortInput && kept * 2 >= out.length()) return "changed";
        if (out.length() == in.length()) {
            int swaps = 0;
            boolean kanjiOnly = true;
            for (int i = 0; i < out.length(); i++) {
                char a = in.charAt(i), b = out.charAt(i);
                if (a == b) continue;
                swaps++;
                if (!isKanji(a) || !isKanji(b)) kanjiOnly = false;
            }
            if (swaps <= MAX_SWAPS && kanjiOnly) return "changed";
        }
        return "rejected (too different)";
    }
}
