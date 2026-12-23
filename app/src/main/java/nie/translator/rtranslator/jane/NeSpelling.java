package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ne->ja: くだけたつづりや打ちまちがい（हिड्न, ठुलो, जीबन, तपाई, केहि, मान्छेहरु）を、ふつうのつづり（हिँड्न, ठूलो, जीवन, तपाईं, केही, मान्छेहरू）に直す。
 * 翻訳モデルはふつうのつづりの文で学んでいて、ゆれた語を別の語に読む（भुईमा 床に → 訳せない、फेरी もう一度 → 船）。
 * 語の表は resources/jane/ne_spelling.tsv（ゆれ<TAB>ふつうのつづり。3 列目が word の行は、その語だけのとき。ほかは को・ले・मा などが付いた形にも当てる）。
 * どちらのつづりでも別の語になるもの（सोध たずねて / शोध 研究、खालि ただ / खाली 空、थिइन）は、表に入れない。
 */
public final class NeSpelling {
    private NeSpelling() {}

    private static final String CASE = "(?:हरू)?(?:को|का|की|ले|लाई|मा|बाट|सँगै?|देखि|सम्म|भन्दा|कै|तिर|भित्र)";
    private static final Pattern WORD = Pattern.compile("[\\u0900-\\u0963\\u0970-\\u097F\\u200C\\u200D]+"), ENDING = Pattern.compile(CASE), JOINER = Pattern.compile("[\\u200C\\u200D]");
    private static final String[][] RULES = {
            {"^तपा[ईइ][ँं]?(?=(?:हर[ुू])?(?:को|का|की|ले|ला[ईइ]|मा|बाट|सँगै?|संगै?|देखि|सम्म|भन्दा|कै|तिर)?$)", "तपाईं"},
            {"(?<=..)हरु(?=(?:को|का|की|ले|ला[ईइ]|मा|बाट|सँगै?|संगै?|देखि|सम्म|भन्दा|कै|तिर|भित्र|मध्ये|बीच|बिच)?$)", "हरू"},
            {"(?<!^प्र|^स|^सत्|^अ|^रं|^त)संग(?=ै?$)", "सँग"},   // तिमीसंग; प्रसंग, सत्संग are other words
            {"(?<=नु)होस$", "होस्"},
            {"दै[ँं](?=$|छ)", "दै"},   // जादैँछु: the sign belongs to the vowel before (जाँदैछु)
            {"(?<=[ािौआ])उं?(?=छ|दै|दा$|दाको|दाखेरि)", "उँ"},   // आउछ, पिउदै, बनाउंदा
            {"(?<=[ाि])(?<!^नि)ं(?=दै|दा$|छ(?:$|ु|ौ|न्))", "ँ"},   // दिंदै, खांदा; not निंदा, वांछित
            {"^(न?)हिं?ड", "$1हिँड"},
            {"^(न?[जख]ा)(?=दै|दि[नउ])", "$1ँ"},   // जादैछु, खादैन; not जादा (more)
            {"^(?:जीब|जिब|जिव)न(?!्)", "जीवन"},
            {"^शरिर", "शरीर"}, {"^बर्ष", "वर्ष"}, {"^बिचार(?![ाी])", "विचार"}, {"^(?:बिश्वा|बिस्वा|विस्वा)स", "विश्वास"}, {"^विरामी", "बिरामी"},
            {"(?<=[गआभदखलाठि])ई(?=रह|सक|दिन|दिए|दियो|एको?|यो$|न्छ|न्थ्यो|ने$|राख)", "इ"},   // गईरहेको, भईसक्यो, पठाईदिनु
            {"(?<!ञ्)(?<=[्ँेै])छन$", "छन्"},   // गर्छन, हुनेछन
    };
    private static final Pattern[] FROM = new Pattern[RULES.length];
    private static final Map<String, String> TABLE = new HashMap<>();
    private static final Set<String> ALONE = new HashSet<>();

    static {
        for (int i = 0; i < RULES.length; i++) FROM[i] = Pattern.compile(RULES[i][0]);
        try (InputStream in = NeSpelling.class.getResourceAsStream("/jane/ne_spelling.tsv")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("\t", -1);
                    if (f.length < 2 || f[0].isEmpty() || f[1].isEmpty()) continue;
                    TABLE.put(f[0], f[1]);
                    if (f.length > 2 && f[2].equals("word")) ALONE.add(f[0]);
                }
            }
        } catch (java.io.IOException ignored) { }
    }

    /** the sentence with the usual spelling; the sentence itself when nothing changes */
    public static String usual(String ne) {
        if (ne == null || ne.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.neSpelling", "true"))) return ne;
        String t = Normalizer.normalize(ne, Normalizer.Form.NFC);
        Matcher m = WORD.matcher(t);
        StringBuilder out = null;
        int from = 0;
        while (m.find()) {
            String w = m.group(), x = word(w);
            if (x.equals(w)) continue;
            if (out == null) out = new StringBuilder(t.length() + 8);
            out.append(t, from, m.start()).append(x);
            from = m.end();
        }
        return out == null ? ne : out.append(t, from, t.length()).toString();
    }

    static String word(String w) {
        String x = JOINER.matcher(w).replaceAll("");
        for (int i = 0; i < FROM.length; i++) x = FROM[i].matcher(x).replaceAll(RULES[i][1]);
        String whole = TABLE.get(x);
        if (whole != null) return whole;
        for (int i = 2; i < x.length() - 1; i++) {   // the word without its case ending
            String stem = x.substring(0, i), usual = TABLE.get(stem);
            if (usual != null && !ALONE.contains(stem) && ENDING.matcher(x.substring(i)).matches()) return usual + x.substring(i);
        }
        return x.length() < w.length() && x.equals(JOINER.matcher(w).replaceAll("")) ? w : x;   // only the joiners differ: left as written
    }

    public static int size() { return TABLE.size(); }
}
