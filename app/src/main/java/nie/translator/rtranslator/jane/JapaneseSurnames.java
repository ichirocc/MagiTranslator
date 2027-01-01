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
    /**
     * The tables, built again when the user changed surnames.txt or given_names.txt in Settings (DictOverlay).
     * Given names with one usual reading (magi.118): the generations in a care home (residents born in the Showa era,
     * staff) and names of Nagano families. Names read two ways (恵美 エミ/ケイミ, 健 ケン/タケシ) are left out.
     * A one-kanji name (進, 茂) is a word too: it is taken only after a surname (宮坂進さん), never alone.
     */
    private static final class Tables {
        final Map<String, String> reading = new HashMap<>(), given = new HashMap<>();
        Pattern name;
        long generation;
    }

    private static volatile Tables tables;

    private static Tables t() {
        Tables t = tables;
        long g = DictOverlay.generation();
        if (t != null && t.generation == g) return t;
        synchronized (JapaneseSurnames.class) {
            if (tables == null || tables.generation != g) tables = build(g);
            return tables;
        }
    }

    private static Tables build(long generation) {
        Tables t = new Tables();
        t.generation = generation;
        String table = load(DictOverlay.SURNAMES);   // magi.283: data, not code
        List<String> keys = new ArrayList<>();
        for (String e : table.trim().split(" +")) {
            int eq = e.indexOf('=');
            if (eq <= 0) continue;   //magi.283: an empty or missing data file
            t.reading.put(e.substring(0, eq), e.substring(eq + 1));
            keys.add(e.substring(0, eq));
        }
        keys.sort((a, b) -> b.length() - a.length());   // longest first: 小松原 before 小松
        StringBuilder alt = new StringBuilder();
        for (String k : keys) alt.append(alt.length() == 0 ? "" : "|").append(Pattern.quote(k));
        List<String> given = new ArrayList<>(), givenLong = new ArrayList<>();
        for (String e : load(DictOverlay.GIVEN_NAMES).trim().split(" +")) {
            int eq = e.indexOf('=');
            if (eq <= 0) continue;
            String k = e.substring(0, eq);
            t.given.put(k, e.substring(eq + 1));
            given.add(k);
            if (k.length() >= 2) givenLong.add(k);
        }
        given.sort((a, b) -> b.length() - a.length());
        givenLong.sort((a, b) -> b.length() - a.length());
        StringBuilder g = new StringBuilder(), gl = new StringBuilder();
        for (String k : given) g.append(g.length() == 0 ? "" : "|").append(Pattern.quote(k));
        for (String k : givenLong) gl.append(gl.length() == 0 ? "" : "|").append(Pattern.quote(k));
        // the user removed every row: a character no text has (an empty alternative would match さん alone)
        for (StringBuilder b : new StringBuilder[]{alt, g, gl}) if (b.length() == 0) b.append('\uFFFF');
        // not preceded by another kanji (大原さん is not 原さん); a surname may be followed by a given name
        // (井上優子さん), and a given name of 2+ kanji may stand alone (優子さん)
        t.name = Patterns.of("(?<![\\u4E00-\\u9FFF\\u3005])((?:" + alt + ")(?:" + g + ")?|" + gl + ")"
                + "(さん|様|さま|くん|君|ちゃん|氏|先生)");
        return t;
    }

    private JapaneseSurnames() {}

    /** the entries of a data file (one 漢字=カナ per line, # comments) joined by spaces; empty when missing */
    private static String load(DictOverlay.Dict d) {
        StringBuilder sb = new StringBuilder();
        try (java.io.Reader rd = DictOverlay.open(d.id, JapaneseSurnames.class.getResourceAsStream("/" + d.path))) {
            if (rd != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(rd);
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
        Tables t = t();
        String r = t.reading.get(kanji);
        if (r != null) return r;
        r = t.given.get(kanji);
        if (r != null) return r;
        // a full name: the longest known surname, then a known given name
        for (int i = kanji.length() - 1; i > 0; i--) {
            String s = t.reading.get(kanji.substring(0, i)), g = t.given.get(kanji.substring(i));
            if (s != null && g != null) return s + g;
        }
        return null;
    }

    /** the katakana reading of a surname or a given name alone; null for both together */
    static String single(String kanji) {
        Tables t = t();
        String r = t.reading.get(kanji);
        return r != null ? r : t.given.get(kanji);
    }

    public static int size() { return t().reading.size(); }

    /** the known kanji surnames before an honorific in {@code ja}, in order, each once */
    public static List<String> found(String ja) {
        List<String> out = new ArrayList<>();
        if (ja == null) return out;
        Matcher m = t().name.matcher(ja);
        while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        return out;
    }

    /** Rewrites known kanji surnames before an honorific to katakana, except those {@code keep} accepts. */
    public static String toKatakana(String ja, Predicate<String> keep) {
        Matcher m = t().name.matcher(ja);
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
