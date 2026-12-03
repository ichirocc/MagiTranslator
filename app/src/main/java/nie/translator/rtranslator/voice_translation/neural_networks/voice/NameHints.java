package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * Names (and words) the user registers so that Whisper writes them right: device magi.50, 「古田さん」 came out as
 * フルタ / フルッタ / フルーター / ウルタ. They are given to the decoder as the start of its prompt (Whisper's
 * initial_prompt: the model prefers the spellings it has just "read"), Japanese only. Plain Java, unit-tested.
 */
public final class NameHints {
    private NameHints() {}

    /** preference key (Settings, input) */
    public static final String KEY = "recognitionNameHints";
    /** at most this many tokens of hints (the previous text keeps room: Whisper allows 223 in all) */
    public static final int MAX_TOKENS = 48;

    /** The registered entries: split at commas, 、, ・, newlines or spaces; empty ones dropped. */
    public static List<String> entries(String setting) {
        List<String> out = new ArrayList<>();
        if (setting == null) return out;
        for (String e : setting.split("[,，、・\\n\\s]+")) {
            String t = e.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** The name of an entry: "古田=フルタ/フルッタ" -> "古田". */
    public static String name(String entry) {
        int eq = entry.indexOf('=') >= 0 ? entry.indexOf('=') : entry.indexOf('＝');
        return eq < 0 ? entry : entry.substring(0, eq).trim();
    }

    /** The prompt text: " 古田さん、山田さん。" (a leading space as Whisper's prompts have), or null. */
    public static String promptText(String setting) {
        List<String> e = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (!n.isEmpty() && !e.contains(n)) e.add(n);
        }
        if (e.isEmpty()) return null;
        return " " + String.join("、", e) + "。";
    }

    /**
     * The misheard forms the user listed after "=" ("古田=フルタ/フルッタ/ウルタ", separated by / or ／) written as the
     * name; longer forms first, so フルッタ is not left as フ + ルッタ. Text without them is returned unchanged.
     */
    /**
     * Names Whisper writes as a common word, fixed without any setting: 伊藤さん came out as 糸さん (device, Nagano: 糸
     * as a family name is very rare there). Only before an honorific, and not after another kanji (毛糸, 釣り糸 stay).
     */
    private static final java.util.regex.Pattern BUILT_IN_ITO =
            java.util.regex.Pattern.compile("(?<!\\p{IsHan})糸(?=さん|さま|様|くん|君|ちゃん|先生|氏)");

    public static String builtInFix(String text) {
        return text == null ? null : BUILT_IN_ITO.matcher(text).replaceAll("伊藤");
    }

    public static String fix(String text, String setting) {
        text = builtInFix(text);
        if (text == null || setting == null || setting.isEmpty()) return text;
        List<String[]> pairs = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (n.isEmpty() || n.length() == entry.length()) continue;
            for (String v : entry.substring(entry.indexOf(n) + n.length()).replaceFirst("^\\s*[=＝]", "").split("[/／]")) {
                v = v.trim();
                if (!v.isEmpty() && !v.equals(n)) pairs.add(new String[]{v, n});
            }
        }
        if (pairs.isEmpty()) return text;
        pairs.sort((a, b) -> b[0].length() - a[0].length());
        StringBuilder out = new StringBuilder();
        int i = 0;
        outer:
        while (i < text.length()) {
            for (String[] p : pairs) {
                if (text.startsWith(p[0], i)) { out.append(p[1]); i += p[0].length(); continue outer; }
            }
            out.append(text.charAt(i++));
        }
        return out.toString();
    }

    /** hints first, then the previous text of the recording (either may be null); null when both are. */
    public static int[] join(int[] hints, int[] previous) {
        if (hints != null && hints.length > MAX_TOKENS) hints = java.util.Arrays.copyOf(hints, MAX_TOKENS);
        int h = hints == null ? 0 : hints.length, p = previous == null ? 0 : previous.length;
        if (h + p == 0) return null;
        int[] a = new int[h + p];
        if (h > 0) System.arraycopy(hints, 0, a, 0, h);
        if (p > 0) System.arraycopy(previous, 0, a, h, p);
        return a;
    }
}
