package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints;
import java.util.ArrayList;
import java.util.List;

/**
 * magi.211: names in a ja->ne answer of Gemini Nano. Device magi.172: 古田さん came out as कुतासा / कुताडा while PLaMo
 * wrote फुरुताजी. The names of the Japanese text (registered ones and the built-in Nagano surnames, before an
 * honorific) are compared with the Nepali answer by their consonants (Furuta f-r-t, फुरुता f-r-t; कुतासा k-t-s
 * is not it); a missing name sends the sentence to the usual path. Plain Java, unit-tested (NeNamesTest).
 */
public final class NeNames {
    private NeNames() {}

    private static final String HONORIFIC = "(さん|様|さま|ちゃん|くん|君)";

    /** {kanji, romaji} of the names said in ja (before an honorific) */
    /** magi.239: whether {@code source} stands before an honorific in ja (古田さん): a person's name */
    public static boolean asName(String ja, String source) {
        return ja != null && source != null && !source.isEmpty()
                && ja.matches("(?s).*" + java.util.regex.Pattern.quote(source) + HONORIFIC + ".*");
    }

    public static List<String[]> found(String ja, String setting) {
        List<String[]> out = new ArrayList<>();
        if (ja == null) return out;
        List<String[]> all = new ArrayList<>();
        for (NanoViNames.Name n : NanoViNames.names(setting == null ? "" : setting)) all.add(new String[]{n.ja, n.romaji});
        for (String[] b : NameHints.builtInNames()) {
            String r = NanoViNames.romaji(b[1]);
            if (r != null) all.add(new String[]{b[0], r});
        }
        for (String[] n : all) {
            if (n[0].isEmpty() || !ja.matches("(?s).*" + java.util.regex.Pattern.quote(n[0]) + HONORIFIC + ".*")) continue;
            boolean dup = false;
            for (String[] o : out) if (o[0].equals(n[0])) dup = true;
            if (!dup) out.add(n);
        }
        return out;
    }

    /**
     * magi.223: the names of {@code names} in ja written in Latin letters before their honorific (古田さん -> Furutaさん),
     * for Gemini Nano: from the kanji it guessed a reading (device 12-09: 古田さん -> कुता-सान, PLaMo फुरुताजी); from
     * the reading it writes the name. The longest names first (a name inside another is not split).
     */
    public static String romanized(String ja, List<String[]> names) {
        if (ja == null || names == null || names.isEmpty()) return ja;
        List<String[]> byLength = new ArrayList<>(names);
        byLength.sort((a, b) -> b[0].length() - a[0].length());
        String s = ja;
        for (String[] n : byLength) {
            if (n[0].isEmpty() || n[1] == null || n[1].isEmpty()) continue;
            String latin = Character.toUpperCase(n[1].charAt(0)) + n[1].substring(1).toLowerCase();
            s = s.replaceAll(java.util.regex.Pattern.quote(n[0]) + "(?=" + HONORIFIC + ")", java.util.regex.Matcher.quoteReplacement(latin));
        }
        return s;
    }

    /** null when every name is in the answer, else "name_missing" (no name: the log may not show text) */
    public static String missing(List<String[]> names, String ne) {
        String answer = skeleton(devanagari(ne));
        for (String[] n : names) {
            String want = skeleton(n[1].toLowerCase());
            if (want.isEmpty()) continue;
            if (!answer.contains(want)) return "name_missing";
        }
        return null;
    }

    /** the consonants of a Latin text, the same sounds folded (f/h, z/j, sh/s, ch, ts) */
    static String skeleton(String latin) {
        String s = latin.toLowerCase().replace("sh", "s").replace("ch", "c").replace("ts", "t").replace("ph", "f")
                .replace("z", "j").replace("v", "b").replace("w", "b").replace("l", "r");
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= 'a' && c <= 'z' && "aeiou".indexOf(c) < 0) b.append(c == 'h' ? "" : c);
            else if (c == ' ' || c == '|') b.append('|');   //word break: a name is within one word
        }
        return b.toString();
    }

    /** Devanagari consonants as Latin letters (vowels dropped, aspiration and retroflex folded) */
    static String devanagari(String ne) {
        StringBuilder b = new StringBuilder();
        if (ne == null) return "";
        for (char c : ne.toCharArray()) {
            String l;
            switch (c) {
                case 'क': case 'ख': l = "k"; break;
                case 'ग': case 'घ': l = "g"; break;
                case 'ङ': case 'ञ': case 'ण': case 'न': case 'ं': case 'ँ': l = "n"; break;
                case 'च': case 'छ': l = "c"; break;
                case 'ज': case 'झ': l = "j"; break;
                case 'ट': case 'ठ': case 'त': case 'थ': l = "t"; break;
                case 'ड': case 'ढ': case 'द': case 'ध': l = "d"; break;
                case 'प': l = "p"; break;
                case 'फ': l = "f"; break;
                case 'ब': case 'भ': case 'व': l = "b"; break;
                case 'म': l = "m"; break;
                case 'य': l = "y"; break;
                case 'र': case 'ल': l = "r"; break;
                case 'श': case 'ष': case 'स': l = "s"; break;
                case 'ह': l = "h"; break;
                case ' ': case '।': case ',': case '.': l = " "; break;
                default: l = "";
            }
            b.append(l);
        }
        return b.toString();
    }

    /** magi.211: words of Hindi that Nepali does not use (Nepali: तपाईं, भित्र, ल्याउनु, गर्नु, छ / हो, छैन, यो, त्यो, र).
     *  Left out, being Nepali too: है (a particle: स्वादिष्ट छ है), कहाँ (where), रहे (stayed). Desk check: none of the
     *  3380 Nepali lines of FLEURS and the built-in phrase and term tables is hit. Device magi.172: 入れれば -> यदि आप अंदर लाते हैं */
    private static final java.util.Set<String> HINDI = new java.util.HashSet<>(java.util.Arrays.asList(
            "हैं", "आप", "अंदर", "लाते", "करते", "करता", "करती", "रहा", "रही", "था", "थी", "थे", "नहीं", "यह", "वह",
            "और", "क्या", "क्यों", "मैं", "हम", "आपको", "आपका", "मुझे", "हूँ", "हूं", "जाता", "जाती", "सकते", "चाहिए"));

    /** "hindi <word>" when the answer has a Hindi-only word, else null */
    public static String hindi(String ne) {
        if (ne == null) return null;
        for (String w : ne.split("[\\s,.!?।॥\"'“”‘’()（）、。:;-]+")) {
            if (HINDI.contains(w)) return "hindi " + w;
        }
        return null;
    }
}
