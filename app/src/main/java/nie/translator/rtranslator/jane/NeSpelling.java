package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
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
 * どちらのつづりでも別の語になるもの（सोध たずねて / शोध 研究、खालि ただ / खाली 空、थिइन、फुल 卵 / फूल 花、सिस्ट 嚢胞）は、表に入れない。前後の語で決まるものは SENTENCE に書く。
 */
public final class NeSpelling {
    private NeSpelling() {}

    private static final String CASE = "(?:हरू)?(?:को|का|की|ले|लाई|मा|बाट|स[ँं]गै?|देखि|सम्म|भन्दा|कै|तिर|भित्र)";
    private static final Pattern WORD = Patterns.of("[\\u0900-\\u0963\\u0970-\\u097F\\u200C\\u200D]+"), ENDING = Patterns.of(CASE), JOINER = Patterns.of("[\\u200C\\u200D]");
    private static final String[][] RULES = {
            {"^तपा[ईइ][ँं]?(?=(?:हर[ुू])?(?:को|का|की|ले|ला[ईइ]|मा|बाट|सँगै?|संगै?|देखि|सम्म|भन्दा|कै|तिर)?$)", "तपाईं"},
            {"(?<=..)हरु(?=(?:को|का|की|ले|ला[ईइ]|मा|बाट|सँगै?|संगै?|देखि|सम्म|भन्दा|कै|तिर|भित्र|मध्ये|बीच|बिच)?$)", "हरू"},
            {"(?<=नु)होस$", "होस्"},
            {"दै[ँं](?=$|छ)", "दै"},   // जादैँछु: the sign belongs to the vowel before (जाँदैछु)
            {"(?<=[ािौआ])उं?(?=छ|दै|दा$|दाको|दाखेरि)", "उँ"},   // आउछ, पिउदै, बनाउंदा
            {"^(न?)हिं?ड", "$1हिँड"},
            {"^(न?[जख]ा)(?=दै|दि[नउ])", "$1ँ"},   // जादैछु, खादैन; not जादा (more)
            {"^(?:जीब|जिब|जिव)न(?!्)", "जीवन"},
            {"^शरिर", "शरीर"}, {"^बर्ष", "वर्ष"}, {"^विरामी", "बिरामी"},
            {"(?<=[गआभदखलाठि])ई(?=रह|सक|दिन|दिए|दियो|एको?|यो$|न्छ|न्थ्यो|ने$|राख)", "इ"},   // गईरहेको, भईसक्यो, पठाईदिनु
    };
    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F]", START = "(?<!" + LETTER + ")", END = "(?!" + LETTER + ")", ENDS = "(?:हर[ूु])?(?:को|का|की|ले|लाई|मा|बाट|स[ँं]गै?|देखि|सम्म|भन्दा|कै|तिर|भित्र)?", FOOD = "(?:पिज्जा|रोटी|पाउरोटी|ब्रेड|बर्गर|स्यान्डविच|केक|पास्ता|दूध|न?खान|न?खाने|न?खाए|न?खाना|न?खाँ|न?खाइ)";
    /** फुल is an egg after these, and before these */
    static final String EGG_AFTER = START + "(?:कुखुराको|हाँसको|लोकल|उमालेको|उसिनेको|भुटेको|काँचो|पाकेको)";
    static final String EGG_BEFORE = "\\s+(?:" + LETTER + "{1,6}\\s+)?(?:न?खा|न?खुवा|उमाल|उसिन|भुट|पका|तरकारी|अम्लेट|झोल|एलर्जी)";
    private static final String LITTLE = "(?:कति(?!\\s+(?:बजे|जना|वटा|ओटा|दिन|वर्ष|बर्ष|साल|महिना|पटक|समय|हो|छ))|बढ[ीि]|कम" + END + "|धेरै|थोरै|गा(?:ह्र|र्ह)|सजिलो|सन्चो|असजिलो|अ[पफ]्ठ्यारो|छि(?:टो|ट्टै)|चाँ?डो|चाँ?डै|ढिल|टाढा|नजिक|(?:पर|वर|तल|अघि|पछि|यता|उता)" + END + "|माथि|अगाडि|पछाडि|पहिले|ठ[ूु]ल|सान|अग्ल|होच|लामो|छोट|मोट|पातल|चिस|तात|न्यान|गुलिय|नुनिल|पिरो|अमिल|नरम|कडा|साह्र|कमजोर|थाक|थक|[वब]्यस्त|फरक|अनौ|अजीब|अचम्म|चिन्त|गम्भीर|रिस(?:" + END + "|ाए)|डर(?:" + END + "|ाए|लाग)|समय|बेर" + END + "|न?राम्र|असहज|मह[ँं]ग|सस्त|सुन्नि|दुख|पोल|चिला|बिस्तार|हतार|झुक|निहुर|रोकि|थपि|मिलाइ|सघाइ|हल्का|हलुका|भारी|गह्रौ|गह्रु|गहिर|अँध्यार|उज्याल|चर्क|मसिन|बाक्ल|सुस्त|पागल|जोड|जोर|जिद्दी|साँघुर|खुकुल)";
    /** what is pressed, or with what; हातमा दबाई दिनुहोस्: medicine on the hand */
    private static final String PRESSED = START + "(?:बटन|स्विच|घण्टी|घन्टी|बेल|रिमोट|खुट्टा|गोडा|ढाड|कम्मर|काँध|टाउको|हात|पिठ्युँ|घाँटी|घाउ|पेट|छाती|नसा|कपडाले|हातले|औ[ँं]लाले|जोरले|बेस्सरी|कसेर)\\s";
    /** न after a request softens it (बस्नु न, यता आऊ न: do sit down, do come). It is a "not" before the verb it denies, written apart (आउनु न भएको, खानु न पर्ने, बस्नु न उठ्नु) */
    private static final String SOFT = "\\s+न" + END + "(?!\\s+(?:त\\s+)?(?:" + LETTER + "{0,24}(?:नु(?:होस्?|स्?|होला|भ" + LETTER + "*|हु" + LETTER + "*|पर" + LETTER + "*)?|[ऊउ])"
            + "|(?:गर|जा|हेर|भन|बोल|छोड|छाड|उठ|हिँड|हिड|दौड|चल|खोल|सुत|बस|राख|हो(?:स्?|ला))"
            + "|(?:भ[एई]|हु(?:ने|न(?!्)|ँद)|पर(?:्न|्द|े|ोस)|पा(?:ए|उन|उँद|ई)|सक(?:्न|े|्द|ी)|मिल(?:्न|े|्द)|दि(?:ने|ए|ई))" + LETTER + "*)" + END + ")";
    /** न खानु न पिउनु, न खाना खानु न पानी पिउनु: neither ... nor; not the न of the request before (बस्नु न औषधि खानु न) */
    private static final String A_WORD = LETTER + "{1,24}\\s", NOR = "(?<!(?:नु|स्|ला)\\s)" + START + "न\\s", NOT_NOR = "(?<!" + NOR + ")(?<!" + NOR + A_WORD + ")(?<!" + NOR + A_WORD + A_WORD + ")";
    /** ends in -नु, but is no verb: a menu, people's names */
    private static final String NO_VERB = "(?!(?:मे|भा|सा|रे|धे|बि|मि|म|अ|त|ध|का|सो|मो|टि|चि|शा|बा)नु" + END + ")";
    private static final String CLOSE = "न?(?:गर|बस|राख|उठ|सोध|बोल|खोल|लेख|पढ|हिँड|हिड|पर्ख|सुत|छोड|छाड|थाप|समात|निकाल|पुछ|फाल|रोक|थिच|तान|मान|दौड|चल|घुम|खेल|बुझ|सम्झ|फर्क|टेक|झर|चढ|पस|निस्क|काट|ठेल|लैजा|जा|खा|आइज|दे|ले)";
    /** spellings that are words of their own as well: only where the words around them decide it */
    private static final Object[][] SENTENCE = {
            // both models read the softening न as "not": 薬を飲まないで for औषधि खानु न (made-up sentences, 2026-12-30: 22 of 34 with the large model,
            // 7 of 24 with the phone's own when more words follow)
            {Patterns.of(NOT_NOR + START + NO_VERB + "(" + LETTER + "{1,24}नु)(?:होस्?|स्?)?" + SOFT), "$1होस्"},
            {Patterns.of(NOT_NOR + START + "(" + LETTER + "{1,24}नुहोला)" + SOFT), "$1"},
            {Patterns.of(NOT_NOR + START + "(?!भाउ" + END + ")(" + LETTER + "{0,12}[ऊउ]|न?(?:हेर|सुन|भन))" + SOFT), "$1"},
            {Patterns.of(NOT_NOR + START + "(" + CLOSE + ")\\s+न(?=\\s*(?:[।,.?!]|$)|\\s+(?:है|त|ल|नि|हजुर|सर|म्याडम|म्याम|दिदी|दाइ|दाई|भाइ|भाई|बहिनी|आमा|बुवा|बुबा|बा|बाबु)" + END + ")"), "$1"},
            // होस गर्नुहोस्, be careful; होस् is "may it be" (जे होस्: whatever)
            {Patterns.of("(?<!" + START + "(?:जे|जो|जस्तो|भलो|यस्तै|त्यस्तै|शुभ)\\s)" + START + "(?:होस्|होश)(?=\\s+(?:गर|पुर्))"), "होस"},
            // half past, before a number; साँढे is also a bull
            {Patterns.of(START + "साँढे(?=\\s*(?:[0-9०-९]|(?:एक|दुई|दुइ|तीन|तिन|चार|पाँच|पांच|छ|सात|आठ|नौ|दश|दस|एघार|बाह्र)" + END + "))"), "साढे"},
            // the village, with an ending or before another word; at the end of a sentence and after गीत it is "let us sing"
            {Patterns.of("(?<!" + START + "(?:गीत|भजन|गाना)\\s)" + START + "गाऊँ(?=(?:को|का|की|ले|लाई|मा|बाट|देखि|सम्म|तिर|भित्र|घर|भरि)" + END + "|\\s+(?!भन|(?:जस्तो|न|नि|है|त|ल|कि|र|अनि|होला)" + END + ")" + LETTER + ")"), "गाउँ"},
            // tears; आशु is also a name (बुवालाई आशु भेट्न आउनुहुन्छ: Ashu comes to see father)
            {Patterns.of("(?<=" + START + "आँखा(?:बाट|मा|भरि)?\\s)आशु" + END
                    + "|(?<=" + START + LETTER + "{1,12}लाई\\s)आशु(?=\\s+आ(?:यो|उँ?छ|उँ?दै|इरह|इहाल|एको|एन|उन\\s+(?:थाल|लाग)))"
                    + "|" + START + "आशु(?=\\s+(?:झर|झार|पुछ|पुस|बग|रोक(?!िनु)|थाम|खस))"), "आँसु"},
            // a thing; चिज with food is cheese
            {Patterns.of("(?<!" + START + FOOD + LETTER + "{0,3}\\s(?:" + LETTER + "{1,8}\\s)?)" + START + "चिज(?=" + ENDS + END + ")(?![^।.!?]*" + START + FOOD + ")|(?<=" + START + "(?:खाने|यस्तो|त्यस्तो|कस्तो|कुनै|केही|केहि|अरू|अरु|अर्को|अनौठो|के|सबै|हरेक)\\s)चिज(?=" + ENDS + END + ")"), "चीज"},
            // medicine; दबाई of a button, a leg or a wound is "press": the short spelling has no hint
            {Patterns.of("(?<=" + PRESSED + ")दबाई(?=\\s*दि|\\s+(?:राख|रह|हेर|छाड|हाल))"), "दबाइ"},
            {Patterns.of("(?:(?<!" + PRESSED + ")" + START + "दबाइ|" + START + "दबाइ(?=\\s+(?:लगा|खा|छ|सकि)))(?=" + ENDS + END + ")(?!\\s+(?:राख|रह|हेर|छाड|हाल))"), "दबाई"},
            // a flower, by the words beside it; फुल and फुलहरू alone may be eggs
            {Patterns.of(START + "फुल(?=" + ENDS + "\\s+(?:फुल(?:्|े|ि|न|दै)|फक्र|टिप|ओइला|चढा|बगान|माला|बोट|गुच्छा|झुप्पा|गमला|थुँगा|बगै|बिरुवा|सुगन्ध|बास्ना|पसल|सुन्दर|कति\\s+(?:राम्र|सुन्दर)))"
                    + "|(?<=" + START + "(?:सुन्दर|रातो|पहे[ँं]लो|नीलो|निलो|गुलाबी|बैजनी|(?:गुलाब|गुलाफ|कमल|सयपत्री|मखमली|सुनाखरी|लालीगुराँस|सूर्यमुखी|चमेली|तोरी|बगै[ँं]चा)को|बगै[ँं]चामा)\\s(?:" + LETTER + "{1,12}\\s)?)फुल(?=" + ENDS + END + ")"), "फूल"},
            {Patterns.of(START + "अलि\\s+कति" + END), "अलिकति"},   // a little; written apart, कति was read as "how much"
            // a little, before what there is a little of; अली is also a name
            {Patterns.of(START + "अली(?=\\s+(?:अल[िी]" + END + "|" + LITTLE + "))"), "अलि"},
    };
    /** casual spellings that are given names as well: with the usual spelling the model translates the common word (बिजय सर as victory); प्रकाश and पूजा have a hint */
    private static final Set<String> NAMES = new HashSet<>(Arrays.asList("बिजय", "बिकाश", "बिशाल", "आसा", "शितल", "सितल", "आकास", "सुर्य", "प्रवेस",
            "प्रतिक्षा", "समिक्षा", "सन्देस", "संदेश", "करिस्मा", "बिश्व", "पुर्ण", "भुमिका", "प्रगती", "जिबन", "जिवन", "जीबन"));
    private static final Pattern PERSON = Patterns.of("\\s+(?:सर|म्याडम|म्याम|मिस|जी|ज्यू|दाइ|दाई|दाजु|भाइ|भाई|दिदी|दिदि|बहिनी|बहिनि)" + ENDS + END
            + "|ले" + END + "[^।.!?]*नु(?:हुन्छ|हुन्न|भयो|भएको|भएन)|लाई\\s+(?:फोन|बोलाउ|भन|सोध|भेट)");
    private static final Pattern[] FROM = new Pattern[RULES.length];
    private static final Map<String, String> TABLE = new HashMap<>();
    private static final Set<String> ALONE = new HashSet<>();

    static {
        for (int i = 0; i < RULES.length; i++) FROM[i] = Patterns.of(RULES[i][0]);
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
    public static String usual(String ne) { return MagiText.pick("spell", () -> usualJava(ne), ne); }

    private static String usualJava(String ne) {
        if (ne == null || ne.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.neSpelling", "true"))) return ne;
        String t = Normalizer.normalize(ne, Normalizer.Form.NFC), asWritten = t;
        for (Object[] r : SENTENCE) t = ((Pattern) r[0]).matcher(t).replaceAll((String) r[1]);
        Matcher m = WORD.matcher(t);
        StringBuilder out = null;
        int from = 0;
        while (m.find()) {
            String w = m.group(), x = isName(t, m.start(), w) ? w : word(w);
            if (x.equals(w)) continue;
            if (out == null) out = new StringBuilder(t.length() + 8);
            out.append(t, from, m.start()).append(x);
            from = m.end();
        }
        return out != null ? out.append(t, from, t.length()).toString() : t.equals(asWritten) ? ne : t;
    }

    /** a person here: before सर or दिदी, who does or is told something, or after नाम */
    private static boolean isName(String t, int start, String w) {
        String stem = NAMES.contains(w) ? w : w.replaceFirst("(?:ले|लाई)$", "");
        if (!NAMES.contains(stem)) return false;
        return t.startsWith("नाम ", start - 4) || PERSON.matcher(t).region(start + stem.length(), t.length()).lookingAt();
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
