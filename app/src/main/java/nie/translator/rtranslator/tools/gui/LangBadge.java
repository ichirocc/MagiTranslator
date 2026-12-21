package nie.translator.rtranslator.tools.gui;

/**
 * magi.415: the short glyph of a language for the badge of a conversation row (日 / ने / Vi). A badge stands for a
 * language, never for a person. Plain Java (no Android classes) so that a JVM test covers it.
 */
public final class LangBadge {
    private LangBadge() {}

    /** the badge of a row whose language is not known yet (the listening row in automatic mode) */
    public static final String UNKNOWN = "\u2026";

    /** @param languageCode an ISO 639 code, with or without a region ("ja", "ne-NP", "vi_VN"); null when unknown */
    public static String glyph(String languageCode) {
        if (languageCode == null) return UNKNOWN;
        String code = languageCode.trim();
        int cut = indexOfSeparator(code);
        if (cut >= 0) code = code.substring(0, cut);
        if (code.isEmpty()) return UNKNOWN;
        code = code.toLowerCase(java.util.Locale.ROOT);
        switch (code) {
            case "ja": return "\u65E5";          // 日
            case "ne": return "\u0928\u0947";    // ने
            case "hi": return "\u0939\u093F";    // हि
            case "zh": return "\u4E2D";          // 中
            case "ko": return "\uD55C";          // 한
            case "th": return "\u0E44\u0E17";    // ไท
            default:
                String two = code.length() > 2 ? code.substring(0, 2) : code;
                return two.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + two.substring(1);
        }
    }

    private static int indexOfSeparator(String code) {
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '-' || c == '_') return i;
        }
        return -1;
    }
}
