package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * People's names in Nepali and Vietnamese speech, given to the model as a hint with さん. The model reads a name that is a word as well
 * as the word (आज आशा दिदीको ड्युटी हो: "Hope's sister is on duty", प्रकाशले फोन गर्नुभयो: "the light called", Chị Nga nghỉ: "the Russian woman
 * is off") and दिदी or दाइ after a name as a relative. A name that is a word too needs its title, नाम before it, or a predicate only a
 * person has. From Japanese the katakana name is given in its own letters (プラカシュさん came out as प्रक्ष, ガーさん as Gar).
 * The names are in resources/jane/person_names.tsv. -Djane.personNames=false turns it off.
 */
final class PersonNames {
    private PersonNames() {}

    private static final String RESOURCE = "/jane/person_names.tsv";
    private static final String LETTER = "[\\u0900-\\u0963\\u0966-\\u097F]", START = "(?<!" + LETTER + ")", END = "(?!" + LETTER + ")";
    private static final String TITLE = "(?:सर|म्याडम|म्याम|मिस|जी|ज्यू|दाइ|दाई|दाजु|भाइ|भाई|दिदी|दिदि|बहिनी|बहिनि)", CASE = "(?:ले|लाई|को|का|की|सँग|संग|सित|कहाँ|बाट)?";
    // राम राम, हे राम (goodness), जय गणेश, कृष्ण मन्दिर, शिवको मन्दिर, सरस्वती पूजा: gods; गंगा नदी, रवि बार (Sunday), सोनी टिभी
    private static final Pattern GOD = Patterns.of(START + "(?:(?:हे|हरे)\\s+(?:राम|कृष्ण|शिव)|जय(?:\\s?श्री)?\\s+\\S+(?:\\s+\\S+(?=\\s*[।!?]?$))?|राम\\s+राम|(?:राम|कृष्ण|शिव|विष्णु|गणेश|लक्ष्मी|सरस्वती|दुर्गा|पार्वती|सीता|राधा|काली|हनुमान|बुद्ध|भगवती|पशुपति)(?:को)?\\s+(?:मन्दिर|पूजा|जयन्ती|अष्टमी|नवमी|भगवान|लीला)\\S*|(?:गंगा|गङ्गा|यमुना|जमुना|सरस्वती|कावेरी|नर्मदा|गोदावरी|अरुण|नारायणी|कमला|काली|कर्णाली|बागमती|विष्णुमती|कोशी|गण्डकी|सेती|भेरी)\\s+नदी\\S*|(?:रवि|सोम|मङ्गल|मंगल|बुध|शुक्र|शनि)\\s+बार(?:को|मा|देखि|सम्म|बाट|का|की|लाई)?|सोनी\\s+(?:टिभी|टीभी|टेलिभिजन|क्यामेरा|फोन|मोबाइल|रेडियो|कम्पनी)\\S*(?!\\s+हेर्दै\\s+हुनुहुन्))" + END);
    /** the honorific verb, which is only used of people */
    private static final String POLITE = "नु(?:हुन्छ|हुन्न|हुँदै|हुन्थ्यो|भयो|भएको|भएन)";
    private static final String FIRST = "(?:(?<=^|[।.!?,]\\s{0,3})|(?<=" + START + "(?:आज|भोलि|हिजो|अहिले|बिहान|बेलुका|राति|भर्खर|र|अनि)\\s))";
    private static final String VI_TITLE = "(?:[Aa]nh|[Cc]hị|[Ee]m|[Cc]ô|[Cc]hú|[Bb]ác|[Ôô]ng|[Bb]à|[Cc]ậu|[Dd]ì)";
    private static final String VI_END = "(?!\\p{L}| ?\\p{Lu})";   // a longer name: Trung Quốc

    // アシャさん, スニタ・シュレスタさん, 名前はアシャです; not おサルさん, クック氏 (the news)
    private static final String KATAKANA = "(?<name>[ァ-ヺー]{1,9})(?:[・ ](?<family>[ァ-ヺー]{1,9}))?";
    private static final Pattern[] JA = {
            Patterns.of("(?<![ァ-ヺー・お])" + KATAKANA + "(?=\\s?(?:さん|さま|様|くん|君|ちゃん|先生|先輩)|と(?:申し|いいます|言います))"),
            Patterns.of("(?<=名前は|名は|私は|わたしは|僕は|担当の|職員の|スタッフの|介護士の|看護師の)" + KATAKANA + "(?=です|だ|。|$)")};

    private static final class Rule {
        final Pattern p;
        final String after;   // さん, or nothing for the speaker's own name
        Rule(String regex, String after) { p = Patterns.of(regex); this.after = after; }
    }

    // neमिना -> ミナ; the other way round, without ー. Replaced whole by load() (again after an edit in Settings, DictOverlay)
    private static volatile Map<String, String> KANA = new HashMap<>(), OWN = new HashMap<>();
    private static volatile List<String> VIETNAMESE = new ArrayList<>();
    private static volatile Map<String, Rule[]> rules;   // "ne", "vi"
    private static volatile long rulesGeneration = Long.MIN_VALUE;

    /** {@code terms} and the names of {@code text}; {@code terms} itself when there is none. */
    static List<Glossary.Term> add(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.personNames", "true"))) return terms;
        Rule[] list = rules().get(src);
        if ("ja".equals(src)) return fromJapanese(tgt, text, terms);
        if (list == null) return terms;
        String t = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder work = new StringBuilder(t);
        if (src.equals("ne")) for (Matcher m = GOD.matcher(t); m.find(); ) for (int i = m.start(); i < m.end(); i++) work.setCharAt(i, '\u0000');
        List<int[]> at = new ArrayList<>();
        List<Glossary.Term> found = new ArrayList<>();
        for (Rule r : list) {
            Matcher m = r.p.matcher(work);
            for (int from = 0; m.find(from); from = m.end()) {
                String kana = KANA.get(src + m.group("name")), family = m.group("family");
                if (family != null) kana = kana == null ? KANA.get("f" + family) : kana + "・" + KANA.get((src.equals("vi") ? "vi" : "f") + family);
                String as = t.substring(m.start(), m.end());
                boolean known = false;   // said twice, or a term already (कान्छी बहिनी=末の妹)
                for (Glossary.Term f : found) if (f.source.equals(as)) known = true;
                if (terms != null) for (Glossary.Term g : terms) if (g.source.length() > name(m).length() && g.source.contains(as)) known = true;
                if (!known) {
                    at.add(new int[]{m.start(), found.size()});
                    found.add(Glossary.Term.hint(as, kana + r.after));
                }
                for (int i = m.start(); i < m.end(); i++) work.setCharAt(i, '\u0000');
            }
        }
        if (found.isEmpty()) return terms;
        List<Glossary.Term> out = new ArrayList<>();
        if (terms != null) for (Glossary.Term g : terms) {   // सुनिता=スニタ inside सुनिता दिदी=スニタさん
            boolean inside = false;
            for (Glossary.Term f : found) if (f.source.contains(g.source)) inside = true;
            if (!inside) out.add(g);
        }
        at.sort(Comparator.comparingInt(a -> a[0]));
        for (int[] a : at) out.add(found.get(a[1]));
        return out;
    }

    private static List<Glossary.Term> fromJapanese(String tgt, String text, List<Glossary.Term> terms) {
        List<Glossary.Term> out = terms == null ? new ArrayList<>() : new ArrayList<>(terms);
        for (Pattern p : JA) {
            for (Matcher m = p.matcher(text); m.find(); ) {
                String given = own(tgt, m.group("name")), last = m.group("family") == null ? "" : OWN.get(tgt + "f" + m.group("family").replace("ー", ""));
                if (given == null || last == null || given.isEmpty()) continue;
                String as = m.group(), own = (given + " " + last).trim();
                boolean known = false;   // the dictionary's own spelling of the name comes first
                for (Glossary.Term g : out) if (g.source.contains(as) || as.contains(g.source) && !own.contains(g.target)) known = true;
                if (known) continue;
                out.removeIf(g -> as.contains(g.source));
                out.add(Glossary.Term.hint(as, own));
            }
        }
        return out.equals(terms) || terms == null && out.isEmpty() ? terms : out;
    }

    private static String own(String tgt, String kana) {
        String k = kana.replace("ー", ""), given = OWN.get(tgt + k);
        return given != null ? given : OWN.get(tgt + "f" + k);
    }

    /** the Japanese spelling of a Nepali given name, surname or both, or null */
    static String kana(String ne) {
        rules();
        String[] w = ne.split("\\s+");
        String given = KANA.get("ne" + w[0]), last = KANA.get("f" + w[w.length - 1]);
        return w.length == 1 ? given != null ? given : last : w.length == 2 && given != null && last != null ? given + "・" + last : null;
    }

    /** the Vietnamese given names, as they are written (with a capital) */
    static List<String> vietnamese() {
        rules();
        return new ArrayList<>(VIETNAMESE);
    }

    private static String name(Matcher m) { return m.group("name") == null ? m.group("family") : m.group("name"); }

    private static Map<String, Rule[]> rules() {
        Map<String, Rule[]> r = rules;
        long g = DictOverlay.generation();
        if (r != null && rulesGeneration == g) return r;
        synchronized (PersonNames.class) {
            if (rules == null || rulesGeneration != g) {
                rules = load();
                rulesGeneration = g;
            }
            return rules;
        }
    }

    private static Map<String, Rule[]> load() {
        List<String> ne = new ArrayList<>(), sure = new ArrayList<>(), family = new ArrayList<>(), sureFamily = new ArrayList<>(), vi = new ArrayList<>(), words = new ArrayList<>();
        Map<String, String> KANA = new HashMap<>(), OWN = new HashMap<>();   // filled here, then published below
        try (java.io.Reader rd = DictOverlay.open(DictOverlay.PERSON_NAMES.id, PersonNames.class.getResourceAsStream(RESOURCE))) {
            if (rd == null) return Collections.emptyMap();
            BufferedReader b = new BufferedReader(rd);
            for (String line; (line = b.readLine()) != null; ) {
                String[] f = line.split("\t");
                if (line.startsWith("#") || f.length < 3) continue;
                if (f[0].equals("vi-word")) { words.addAll(Arrays.asList(Normalizer.normalize(f[1], Normalizer.Form.NFC).split("\\|"))); continue; }
                String spelling = Normalizer.normalize(f[1], Normalizer.Form.NFC), first = spelling.split("\\|")[0];
                String own = (f[0].equals("ne-family") ? "nef" : f[0].equals("vi-family") ? "vi" : f[0]) + f[2].replace("ー", ""), had = f.length > 3 && f[3].equals("heard") ? null : OWN.putIfAbsent(own, first);
                if (had != null && own.startsWith("vi") && !had.equals(first)) OWN.put(own, "");   // フオン is Hương or Phương
                if (f[0].equals("vi-family")) continue;
                for (String name : spelling.split("\\|")) {
                    KANA.put((f[0].equals("ne-family") ? "f" : f[0]) + name, f[2]);
                    (f[0].equals("ne") ? ne : f[0].equals("vi") ? vi : family).add(name);
                    if (f.length < 4 && f[0].equals("ne")) sure.add(name);
                    if (f.length < 4 && f[0].equals("ne-family")) sureFamily.add(name);
                }
            }
        } catch (IOException e) { return Collections.emptyMap(); }
        String name = "(?<name>" + any(ne) + ")", last = "(?<family>" + any(family) + ")", none = "(?<family>(?!))?";
        Map<String, Rule[]> out = new HashMap<>();
        out.put("ne", new Rule[]{
                // मेरो नाम आशा हो: one's own name has no さん
                new Rule("(?<=" + START + "नाम\\s{1,3}(?:चाहिँ\\s)?)" + name + "(?:\\s+" + last + ")?(?=\\s+(?:हो|थियो|रहेछ|हुनुपर्छ)" + END + ")", ""),
                new Rule("(?<=" + START + "म\\s)" + name + "(?:\\s+" + last + ")?(?=\\s+(?:हुँ|हूँ|बोल्दै|बोलेको)" + ")", ""),
                // आशा दिदी, सुनिता श्रेष्ठ जी, थापा सर; मायाजी, श्रेष्ठजी in one word, read as おばあさん, 別の人
                new Rule(START + name + "(?:\\s+" + last + ")?(?:\\s+" + TITLE + "|जी|ज्यू)(?=" + CASE + END + ")", "さん"),
                new Rule(START + "(?<name>(?!))?" + last + "(?:\\s+" + TITLE + "|जी|ज्यू)(?=" + CASE + END + ")", "さん"),
                // called, told, asked
                new Rule(START + name + none + "(?=लाई\\s+(?:फोन|बोलाउ|भन्न|भनि|सोध|भेट|खबर))", "さん"),
                // who said it, who came: with the honorific verb
                new Rule(FIRST + name + none + "(?=ले\\s[^।.!?]{0,40}(?:भन्|सोध्|बोलाउ|ल्याउ|लेख्|सिकाउ|खुवाउ|(?:फोन|काम|मद्दत|सफा)\\s+गर्|औषधि\\s+(?:खा|दि)|खाना\\s+(?:खा|पकाउ|दि))" + POLITE + ")", "さん"),
                new Rule(FIRST + name + none + "(?=\\s+(?:(?:आज|भोलि|हिजो|अहिले|पनि|कहाँ|कहिले|कति|बजे|बिदामा|बिरामी|घर|कोठामा|अब|यहाँ|त्यहाँ|फेरि)\\s+){0,3}(?:आउ|जा|बस्|सुत्|लड्|उठ्|हु|पुग्|आइपुग्|फर्क|निस्क)" + POLITE + ")", "さん"),
                new Rule(START + name + none + "(?=को\\s+(?:ड्युटी|डिउटी|पालो|फोन|सिफ्ट|बिदा|जन्मदिन|झोला)" + END + ")", "さん"),
                // my friend Bikas, Dr. Asha: not साथी माया गर्छ (loves), छोरा बिना (without), छोरी जीवन (life)
                new Rule("(?<=" + START + "(?:साथी|छोरी|छोरा|श्रीमान|श्रीमती|बहिनी|भाइ|नर्स|डाक्टर)\\s)(?!(?:बिना|ज[ीि][वब]न|माया|प्रेम|मान|धन|राज|पूर्ण|विश्व)" + END + ")" + name + "(?:\\s+" + last + ")?(?=" + CASE + END + "(?!\\s+(?:गर|लाग|देख|लेख|पढ|भयो|भए|हुन|छ)))", ""),
                // names that are nothing else
                new Rule(START + "(?<name>" + any(sure) + ")(?:\\s+" + last + ")?(?=" + CASE + END + "[^।.!?]*नु(?:हुन्छ|हुन्न|हुँदै|भयो|भएको|भएन|होस्))", "さん"),
                new Rule(START + "(?<name>" + any(sure) + ")(?:\\s+" + last + ")?(?=" + CASE + END + ")", ""),
                new Rule("(?<=" + START + "थर\\s)(?<name>(?!))?" + last + "(?=\\s+हो" + END + ")", ""),
                new Rule(START + "(?<name>(?!))?(?<family>" + any(sureFamily) + ")(?=" + CASE + END + "[^।.!?]*नु(?:हुन्छ|हुन्न|हुँदै|भयो|भएको|भएन|होस्))", "さん"),
                new Rule(START + "(?<name>(?!))?(?<family>" + any(sureFamily) + ")(?=" + CASE + END + ")", ""),
        });
        PersonNames.KANA = KANA;
        PersonNames.OWN = OWN;
        PersonNames.VIETNAMESE = new ArrayList<>(vi);
        // chị Thanh Mai, not the first part of a word: Quân đội (army), Nam tước (baron)
        String viName = "(?!(?:" + any(words) + ")(?!\\p{L}))(?<name>" + any(vi) + ")(?: (?<family>" + any(vi) + "))?";
        out.put("vi", new Rule[]{
                // not trẻ em Mỹ (American children), quyền anh (boxing), các anh Đức (the Germans)
                new Rule("(?<!\\p{L}|[Đđ]àn |[Tt]rẻ |[Qq]uyền |[Tt]iếng )(?<!(?:[Cc]ác|[Mm]ấy|[Nn]hững|[Hh]ai|[Bb]a|[Nn]hiều|[Mm]ột|\\d) (?=" + VI_TITLE + " (?:Đức|Mỹ|Nga|Thái|Việt|Anh|Hàn)))(?!Anh Quốc)" + VI_TITLE + " " + viName + VI_END, "さん"),
                new Rule("(?<!\\p{L})[Bb]ạn (?!Nga|Việt|Thái|Anh|Mỹ|Quốc|Trung)" + viName + VI_END, "さん"),   // bạn Nga: a Russian friend
                new Rule("(?<!\\p{L})(?!Anh )" + viName + "(?= ơi(?!\\p{L}))", "さん"),   // Anh ơi: excuse me
                // em tên Nga, not một tên Mỹ (an American)
                new Rule("(?<=(?:[Tt]ên|[Tt]ên là|[Tt]ên (?:em|cháu|tôi)(?: là)?) )(?<!(?<!(?:[Ee]m|[Tt]ôi|[Cc]háu|[Cc]on|[Cc]ô|[Cc]hú|[Cc]hị|[Aa]nh|[Bb]ác|[Ôô]ng|[Bb]à|[Bb]ạn|ấy|là|có) )[Tt]ên (?=Đức|Mỹ|Nga|Thái|Việt|Anh|Hàn))" + viName + VI_END, ""),
                // tôi là Nam, not Cha tôi là ... (my father is)
                new Rule("(?<=(?:^|[.,!?] |[Dd]ạ,? |[Vv]âng,? |[Cc]hào (?:anh|chị|cô|chú|bác|ông|bà) )(?:[Tt]ôi|[Ee]m|[Cc]háu) là )" + viName + VI_END, ""),
        });
        return out;
    }

    private static String any(List<String> names) {
        List<String> l = new ArrayList<>(names);
        l.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder b = new StringBuilder();
        for (String n : l) b.append(b.length() == 0 ? "" : "|").append(Pattern.quote(n));
        return b.toString();
    }
}
