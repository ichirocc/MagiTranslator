package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * magi.242 (Ken 19:40, Aqua Voice's "Replacements" beside its dictionary): the user's own list of mishearings and
 * what to write instead (Settings, one pair per entry: 「かみいな→上伊那、ゆまにちゅーど→ユマニチュード」). Applied to
 * every recognised Japanese text (Parakeet, Whisper, Gemini) after the built-in fixes, longest first, before the
 * translation; a pair is a plain text replacement, so a wrong form of 2+ characters only. Plain Java
 * (AsrReplacementsTest).
 */
public final class AsrReplacements {
    private AsrReplacements() {}

    /** preference key (Settings) */
    public static final String KEY = "asrReplacements";
    static final int MIN_CHARS = 2;
    static final int MAX_PAIRS = 500;

    /** the pairs of the setting: entries split by new lines, 、 or commas; wrong and right by →, ->, ⇒ or = */
    public static List<String[]> parse(String setting) {
        List<String[]> out = new ArrayList<>();
        if (setting == null) return out;
        for (String e : setting.split("[\\n\\r、，,;；]+")) {
            if (out.size() >= MAX_PAIRS) break;
            String[] p = e.split("→|->|⇒|＝|=", 2);
            if (p.length != 2) continue;
            String from = p[0].trim(), to = p[1].trim();
            if (from.codePointCount(0, from.length()) < MIN_CHARS || from.equals(to)) continue;
            out.add(new String[]{from, to});
        }
        out.sort((a, b) -> b[0].length() - a[0].length());   //longest first: 上伊那郡 before 上伊那
        return out;
    }

    /** the text with the pairs applied; a part already replaced is not replaced again */
    public static String apply(String text, List<String[]> pairs) {
        if (text == null || text.isEmpty() || pairs == null || pairs.isEmpty()) return text;
        StringBuilder out = new StringBuilder();
        int i = 0;
        outer:
        while (i < text.length()) {
            for (String[] p : pairs) {
                if (text.startsWith(p[0], i)) {
                    out.append(p[1]);
                    i += p[0].length();
                    continue outer;
                }
            }
            out.append(text.charAt(i++));
        }
        return out.toString();
    }
}
