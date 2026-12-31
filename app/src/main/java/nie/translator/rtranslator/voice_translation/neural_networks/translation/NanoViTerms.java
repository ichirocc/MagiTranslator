package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import java.util.List;

/**
 * The words of a Japanese or Vietnamese sentence that the translation models misread, with their translation, for
 * Gemini Nano (the ones PLaMo gets: FixedTerms, HintWords, the built-in terms). Hints: the answer is not checked for
 * them. Plain Java, unit-tested (NanoViTermsTest).
 */
public final class NanoViTerms {
    private NanoViTerms() {}

    /** the entries are dictionary forms (đi ngoài=便が出る), so Nano may bend them */
    static final String RULE = "「用語」は、文の中の言葉とその訳語です。この訳語を、文に合う形にして使ってください。";
    private static final String HEAD = "用語: ", SEPARATOR = "、";
    static final int MAX = 8;

    /** "用語: cầm máu=止血、nhà gái=新婦側\n", empty when none; a word that is given as a name already is left out */
    public static String line(List<String[]> terms, List<NanoViNames.Name> names, boolean jaVi) {
        StringBuilder b = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] t : terms) {
            String source = flat(t[0]), target = flat(t[1]);
            if (source.isEmpty() || target.isEmpty() || isName(source, names, jaVi) || !seen.add(source)) continue;
            b.append(b.length() == 0 ? HEAD : SEPARATOR).append(source).append('=').append(target);
            if (seen.size() == MAX) break;
        }
        return b.length() == 0 ? "" : b.append('\n').toString();
    }

    /** how many words a line of {@link #line} has (for the log) */
    public static int count(String line) {
        return (int) line.chars().filter(c -> c == '=').count();
    }

    private static boolean isName(String source, List<NanoViNames.Name> names, boolean jaVi) {
        for (NanoViNames.Name n : names) if ((jaVi ? n.ja : n.romaji).equalsIgnoreCase(source)) return true;
        return false;
    }

    private static String flat(String s) {
        return s == null ? "" : s.replaceAll("[\\s=、]+", " ").trim();
    }
}
