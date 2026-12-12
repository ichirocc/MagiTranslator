package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Common Japanese surnames written in kanji, with their usual reading. A surname followed by an honorific
 * (古田さん) is rewritten to katakana (フルタさん) before translation, so the name goes through the
 * katakana-name path (KanaDevanagari: फुरुता) instead of being translated word by word or guessed.
 * Covers the nationally common surnames and those typical of Nagano, down to about as common as 古田.
 * Only the usual reading is known; a user dictionary entry for the same kanji takes priority.
 */
public final class JapaneseSurnames {
    private static final String TABLE = load("/jane/surnames.txt");   // magi.283: data, not code

    /**
     * Given names with one usual reading (magi.118): the generations in a care home (residents born in the Showa era,
     * staff) and names of Nagano families. Names read two ways (恵美 エミ/ケイミ, 健 ケン/タケシ) are left out.
     * A one-kanji name (進, 茂) is a word too: it is taken only after a surname (宮坂進さん), never alone.
     */
    private static final String GIVEN_TABLE = load("/jane/given_names.txt");

    private static final Map<String, String> READING = new HashMap<>();
    private static final Map<String, String> GIVEN = new HashMap<>();
    private static final Pattern NAME;

    static {
        List<String> keys = new ArrayList<>();
        for (String e : TABLE.trim().split(" +")) {
            int eq = e.indexOf('=');
            if (eq <= 0) continue;   //magi.283: an empty or missing data file
            READING.put(e.substring(0, eq), e.substring(eq + 1));
            keys.add(e.substring(0, eq));
        }
        keys.sort((a, b) -> b.length() - a.length());   // longest first: 小松原 before 小松
        StringBuilder alt = new StringBuilder();
        for (String k : keys) alt.append(alt.length() == 0 ? "" : "|").append(Pattern.quote(k));
        List<String> given = new ArrayList<>(), givenLong = new ArrayList<>();
        for (String e : GIVEN_TABLE.trim().split(" +")) {
            int eq = e.indexOf('=');
            if (eq <= 0) continue;
            String k = e.substring(0, eq);
            GIVEN.put(k, e.substring(eq + 1));
            given.add(k);
            if (k.length() >= 2) givenLong.add(k);
        }
        given.sort((a, b) -> b.length() - a.length());
        givenLong.sort((a, b) -> b.length() - a.length());
        StringBuilder g = new StringBuilder(), gl = new StringBuilder();
        for (String k : given) g.append(g.length() == 0 ? "" : "|").append(Pattern.quote(k));
        for (String k : givenLong) gl.append(gl.length() == 0 ? "" : "|").append(Pattern.quote(k));
        // not preceded by another kanji (大原さん is not 原さん); a surname may be followed by a given name
        // (井上優子さん), and a given name of 2+ kanji may stand alone (優子さん)
        NAME = Pattern.compile("(?<![\\u4E00-\\u9FFF\\u3005])((?:" + alt + ")(?:" + g + ")?|" + gl + ")"
                + "(さん|様|さま|くん|君|ちゃん|氏|先生)");
    }

    private JapaneseSurnames() {}

    /** the entries of a data file (one 漢字=カナ per line, # comments) joined by spaces; empty when missing */
    private static String load(String path) {
        StringBuilder sb = new StringBuilder();
        try (java.io.InputStream in = JapaneseSurnames.class.getResourceAsStream(path)) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    line = line.trim();
                    if (!line.isEmpty() && !line.startsWith("#") && line.indexOf('=') > 0) sb.append(line).append(' ');
                }
            }
        } catch (java.io.IOException ignored) { }
        return sb.toString();
    }

    /** Usual katakana reading, or null when the surname is not in the table. */
    public static String reading(String kanji) {
        if (kanji == null) return null;
        String r = READING.get(kanji);
        if (r != null) return r;
        r = GIVEN.get(kanji);
        if (r != null) return r;
        // a full name: the longest known surname, then a known given name
        for (int i = kanji.length() - 1; i > 0; i--) {
            String s = READING.get(kanji.substring(0, i)), g = GIVEN.get(kanji.substring(i));
            if (s != null && g != null) return s + g;
        }
        return null;
    }

    public static int size() { return READING.size(); }

    /** the known kanji surnames before an honorific in {@code ja}, in order, each once */
    public static List<String> found(String ja) {
        List<String> out = new ArrayList<>();
        if (ja == null) return out;
        Matcher m = NAME.matcher(ja);
        while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        return out;
    }

    /** Rewrites known kanji surnames before an honorific to katakana, except those {@code keep} accepts. */
    public static String toKatakana(String ja, Predicate<String> keep) {
        Matcher m = NAME.matcher(ja);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String k = m.group(1);
            String r = keep != null && keep.test(k) ? k : reading(k);
            m.appendReplacement(out, Matcher.quoteReplacement(r + m.group(2)));
        }
        m.appendTail(out);
        return out.toString();
    }
}
