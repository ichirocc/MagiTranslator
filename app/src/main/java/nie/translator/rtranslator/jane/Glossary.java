package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Terminology for ja -> ne. Terms are injected inline in the source as target-language text
 * ("code-switched" input), which NMT copies far more reliably than it guesses a rare term
 * (target lemma annotation: Exel et al. 2020, Bergmanis & Pinnis 2021).
 * Person names with an honorific (田中さん is kanji, タナカさん katakana) are transliterated.
 */
public final class Glossary {
    private final Map<String, String> terms = new LinkedHashMap<>();
    /** what the Rust knows these terms by (MagiTerms), one for each direction; null after a change */
    private volatile MagiTerms.Stamp[] stamps;

    private synchronized MagiTerms.Stamp stamp(int direction) {   // one for all threads
        MagiTerms.Stamp[] s = stamps;
        if (s == null) stamps = s = new MagiTerms.Stamp[]{new MagiTerms.Stamp(), new MagiTerms.Stamp()};
        return s[direction];
    }
    private static final String COMPOUND_SUFFIX = "語人製産風式的";
    // a katakana name, possibly with middle dots (ラム・バハドゥル), followed by an honorific
    static final Pattern KATAKANA_NAME = Patterns.of("([\\u30A1-\\u30FAー][\\u30A1-\\u30FBー]*[\\u30A1-\\u30FAー])(さん|様|さま|くん|君|ちゃん|氏|先生)");

    /** Only facts that are certain; users extend it with a TSV file (ja<TAB>ne per line). */
    public static Glossary withDefaults() {
        Glossary g = new Glossary();
        g.put("日本", "जापान");
        g.put("日本語", "जापानी भाषा");
        g.put("日本人", "जापानी");
        g.put("ネパール", "नेपाल");
        g.put("ネパール語", "नेपाली भाषा");
        g.put("ネパール人", "नेपाली");
        g.put("東京", "टोकियो");
        g.put("大阪", "ओसाका");
        g.put("カトマンズ", "काठमाडौं");
        g.put("ポカラ", "पोखरा");
        return g;
    }

    public void put(String ja, String ne) {
        stamps = null;
        if (ja != null && ne != null && !ja.trim().isEmpty() && !ne.trim().isEmpty()) terms.put(ja.trim(), ne.trim());
    }

    public int size() { return terms.size(); }

    // ---- user dictionary terms (UserDictionary): PREFERRED only, never required ----
    // Measured on the seed set, required/injected terms helped ne->ja but hurt ja->ne, and user data is
    // not verified: these terms only raise the score of candidates that use them.
    private final Map<String, String> userTerms = new LinkedHashMap<>();
    private final Map<String, String> userReverse = new LinkedHashMap<>();

    public void putUser(String ja, String ne) {
        stamps = null;
        if (ja != null && ne != null && !ja.trim().isEmpty() && !ne.trim().isEmpty()) userTerms.put(ja.trim(), ne.trim());
    }

    public void putUserReverse(String ne, String ja) {
        stamps = null;
        if (ja != null && ne != null && !ja.trim().isEmpty() && !ne.trim().isEmpty()) userReverse.put(ne.trim(), ja.trim());
    }

    /** magi.340: a hint that never replaces an entry already there (the built-in and the user's dictionaries win);
     *  true when added */
    public boolean putUserReverseIfAbsent(String ne, String ja) {
        if (ja == null || ne == null || ja.trim().isEmpty() || ne.trim().isEmpty() || userReverse.containsKey(ne.trim())) return false;
        stamps = null;
        userReverse.put(ne.trim(), ja.trim());
        return true;
    }

    public int userSize() { return userTerms.size() + userReverse.size(); }

    /** magi.242: the Japanese side of the terms (user and built-in dictionaries first), for the speech recognizer
     *  (Parakeet favours them, parakeet.rs Hotwords); stem patterns (~) left out */
    public List<String> japaneseTerms() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        //desk check: the user's own files are loaded after the built-in lists, so the latest first (Parakeet keeps
        //at most 800: a big user dictionary is not crowded out by the ~600 built-in terms)
        List<String> keys = new ArrayList<>(userTerms.keySet());
        java.util.Collections.reverse(keys);
        for (String k : keys) if (!k.contains(STEM_MARK)) out.add(k);
        List<String> rev = new ArrayList<>(userReverse.values());
        java.util.Collections.reverse(rev);
        for (String v : rev) if (!v.contains(STEM_MARK)) out.add(v);
        for (String k : terms.keySet()) if (!k.contains(STEM_MARK)) out.add(k);
        return new ArrayList<>(out);
    }

    /**
     * Nepali renderings of user terms found in a Japanese source: longest first, a matched span is not
     * reused by a shorter term, and a term followed by a derivational suffix is skipped (日本語 is not 日本).
     */
    public List<String> userPreferred(String ja) {
        List<String> out = new ArrayList<>();
        if (ja == null || userTerms.isEmpty()) return out;
        StringBuilder work = new StringBuilder(ja);
        List<String> keys = new ArrayList<>(userTerms.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        for (String k : keys) {
            if (terms.containsKey(k)) continue;   // built-in glossary entries are handled by inject()
            if (work.indexOf(k) < 0) continue;   // the pattern needs the literal term: cheap test first
            Matcher m = jaTerm(k).matcher(work);
            if (!m.find()) continue;
            //magi.238 desk check: as termsJaNe (目 of 目指す was a preferred word of PLaMo's candidates too)
            if (insideCompoundOnly(k, ja, work)) continue;
            m = jaTerm(k).matcher(work);
            m.find();
            String v = userTerms.get(k);
            if (!out.contains(v)) out.add(v);
            do { for (int i = m.start(); i < m.end(); i++) work.setCharAt(i, '\u0000'); } while (m.find());
        }
        return out;
    }

    /**
     * ne -> ja user terms: annotates the Nepali source with the Japanese term (like injectReverse) but
     * returns the terms as preferred, not required. Longest Nepali first, word-bounded.
     */
    public Injection injectReverseUser(String ne) {
        List<String> preferred = new ArrayList<>();
        String t = ne;
        if (ne == null || userReverse.isEmpty()) return new Injection(ne == null ? "" : ne, new ArrayList<>(), preferred);
        List<String> keys = new ArrayList<>(userReverse.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        for (String neTerm : keys) {
            String jaTerm = userReverse.get(neTerm);
            if (!mayContainNe(t, neTerm)) continue;   // cheap test first (ँ/ं folded like the pattern)
            Matcher m = nepaliWord(neTerm).matcher(t);
            if (!m.find()) continue;
            t = m.replaceAll(Matcher.quoteReplacement(jaTerm));
            if (!preferred.contains(jaTerm)) preferred.add(jaTerm);
        }
        return new Injection(t, new ArrayList<>(), preferred);
    }

    /** Reads "ja<TAB>ne" lines; lines starting with # are comments. */
    public void load(Reader reader) throws IOException {
        BufferedReader br = new BufferedReader(reader);
        String line;
        while ((line = br.readLine()) != null) {
            if (line.startsWith("\uFEFF")) line = line.substring(1);   // UTF-8 BOM (Windows Notepad)
            if (line.startsWith("#")) continue;
            String[] cols = line.split("\t");
            if (cols.length >= 2) put(cols[0], cols[1]);
        }
    }

    /**
     * Result of injecting terminology: the rewritten source, the target terms that must appear (glossary
     * entries: a missing one is a hard error) and the preferred ones (names transliterated by rule).
     * Rule-based kana -> Devanagari is lossy for Nepali names written in katakana (バハドゥル -> बाहाडुरु,
     * the real spelling is बहादुर), so a candidate where the model restored the correct spelling must not
     * be rejected: rule-transliterated names only lower the score. Put the right spelling in the
     * glossary (バハドゥル<TAB>बहादुर) to make it required.
     */
    public static final class Injection {
        public final String text;
        public final List<String> requiredTargets;
        public final List<String> preferredTargets;
        /** ja source term/name -> target rendering actually injected (glossary, memory or rule) */
        public final Map<String, String> applied;
        Injection(String text, List<String> requiredTargets, List<String> preferredTargets) {
            this(text, requiredTargets, preferredTargets, new LinkedHashMap<>());
        }
        Injection(String text, List<String> requiredTargets, List<String> preferredTargets, Map<String, String> applied) {
            this.text = text; this.requiredTargets = requiredTargets; this.preferredTargets = preferredTargets; this.applied = applied;
        }
        public boolean changed(String original) { return !text.equals(original); }
    }

    private static final String NE_CASE_MARKERS = "(?:मा|बाट|को|का|की|ले|लाई|स[ँं]ग|तिर|देखि|सम्म|हरू|भन्दा|मै)(?![\\u093E-\\u094D])";

    public Injection inject(String ja) { return inject(ja, null, true); }

    /**
     * ne -> ja: replaces known Nepali renderings in a Nepali source by the Japanese term (target lemma
     * annotation in the other direction) and returns the Japanese terms that must appear in the output.
     * Nepali case markers attach to the word (काठमाडौंमा = in Kathmandu), so a term matches at the start of a
     * word; candrabindu/anusvara spelling variants (ँ / ं) are treated as equal.
     */
    public Injection injectReverse(String ne) {
        List<String> required = new ArrayList<>();
        String t = ne;
        List<Map.Entry<String, String>> entries = new ArrayList<>(terms.entrySet());
        entries.sort((a, b) -> Integer.compare(b.getValue().length(), a.getValue().length()));   // longest Nepali first
        for (Map.Entry<String, String> e : entries) {
            String neTerm = e.getValue(), jaTerm = e.getKey();
            if (neTerm.isEmpty() || !neTerm.chars().anyMatch(c -> c >= 0x0900 && c <= 0x097F)) continue;
            // demonyms are ambiguous in Nepali (नेपाली = Nepali person / language / adjective): not reversed
            if (jaTerm.endsWith("人")) continue;
            // the term must end the word or be followed by a case marker / plural (काठमाडौंमा, नेपालबाट);
            // नेपाल must not match inside नेपाली (nepaliWord)
            if (!mayContainNe(t, neTerm)) continue;   // cheap test first (ँ/ं folded like the pattern)
            Matcher m = nepaliWord(neTerm).matcher(t);
            if (!m.find()) continue;
            t = m.replaceAll(Matcher.quoteReplacement(jaTerm));
            if (!required.contains(jaTerm)) required.add(jaTerm);
        }
        return new Injection(t, required, new ArrayList<>());
    }

    // ---- term lists for a model that takes a glossary as input (PLaMo 3 Translate) ----

    /** A source term found in a text and the rendering the model is given for it. */
    public static final class Term {
        public final String source, target;
        /** glossary (and conversation memory) entries: the output must contain the target; user terms are not */
        public final boolean required;
        Term(String source, String target, boolean required) { this.source = source; this.target = target; this.required = required; }
        /** a hint the output need not contain (magi.304: the ja->vi PLaMo glossary) */
        public static Term hint(String source, String target) { return new Term(source, target, false); }
        @Override public String toString() { return source + "=" + target + (required ? "" : "?"); }
    }

    /**
     * Japanese terms in {@code ja} with their Nepali rendering: the glossary, then the conversation memory,
     * then the user's terms. Longest first, and a matched span is not reused by a shorter term, so
     * 車椅子 is given as one term and 椅子 (chair) is not added; a term followed by a derivational suffix is
     * skipped (日本語 is not 日本). At most {@code max} terms (required ones first), in source order.
     */
    public List<Term> termsJaNe(String ja, Map<String, String> memory, int max) {
        if (ja == null || ja.isEmpty()) return new ArrayList<>();
        if (memory != null) return termsJaNeJava(ja, memory, max);
        return MagiTerms.find("given_ja_ne", stamp(0), this::rowsJaNe, () -> termsJaNeJava(ja, null, max), ja, max);
    }

    private List<Term> rowsJaNe() {
        Map<String, String> all = new LinkedHashMap<>();
        Map<String, Boolean> req = new LinkedHashMap<>();
        allJaNe(null, all, req);
        return rows(all, req);
    }

    private List<Term> rowsNeJa() {
        Map<String, String> all = new LinkedHashMap<>();
        Map<String, Boolean> req = new LinkedHashMap<>();
        allNeJa(all, req);
        return rows(all, req);
    }

    /** the lists of both directions given to the Rust: their stamps, a space between */
    String given() { return MagiTerms.giveRows("given_ja_ne", stamp(0), this::rowsJaNe) + " " + MagiTerms.giveRows("given_ne_ja", stamp(1), this::rowsNeJa); }

    private static List<Term> rows(Map<String, String> all, Map<String, Boolean> req) {
        List<Term> out = new ArrayList<>();
        for (Map.Entry<String, String> e : all.entrySet()) out.add(new Term(e.getKey(), e.getValue(), req.get(e.getKey())));
        return out;
    }

    private void allJaNe(Map<String, String> memory, Map<String, String> all, Map<String, Boolean> req) {
        for (Map.Entry<String, String> e : userTerms.entrySet()) { all.put(e.getKey(), e.getValue()); req.put(e.getKey(), false); }
        if (memory != null) for (Map.Entry<String, String> e : memory.entrySet()) { all.put(e.getKey(), e.getValue()); req.put(e.getKey(), true); }
        for (Map.Entry<String, String> e : terms.entrySet()) { all.put(e.getKey(), e.getValue()); req.put(e.getKey(), true); }   // glossary wins
    }

    private List<Term> termsJaNeJava(String ja, Map<String, String> memory, int max) {
        List<Term> out = new ArrayList<>();
        Map<String, String> all = new LinkedHashMap<>();
        Map<String, Boolean> req = new LinkedHashMap<>();
        allJaNe(memory, all, req);
        List<String> keys = new ArrayList<>(all.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder work = new StringBuilder(ja);
        List<int[]> at = new ArrayList<>();
        for (String k : keys) {
            if (ja.indexOf(k) < 0) continue;   // cheap test before the regex
            Matcher m = jaTerm(k).matcher(work);
            if (!m.find()) continue;
            //magi.237: a user term of one kanji (目, 指, 額) only as a word of its own, not inside a compound (目指す,
            //増額): it was given to Nano and PLaMo as a term of the sentence (device 12-10 12:07:29)
            if (!req.get(k) && insideCompoundOnly(k, ja, work)) continue;
            m = jaTerm(k).matcher(work);
            m.find();
            at.add(new int[]{m.start(), out.size()});
            out.add(new Term(k, all.get(k), req.get(k)));
            do { for (int i = m.start(); i < m.end(); i++) work.setCharAt(i, '\u0000'); } while (m.find());
        }
        //From MPtranslation: 錠 as a counter (2錠) names the tablets (without it PLaMo wrote ２ वटा औषधि, "2 medicines");
        //a one-kanji term would also hit 施錠 (locking), so only right after a numeral, and only as a hint
        int tab = tabletCounterAt(ja);
        if (tab >= 0 && out.stream().noneMatch(t -> t.source.indexOf('錠') >= 0)) {
            at.add(new int[]{tab, out.size()});
            out.add(Term.hint("錠", "गोली"));
        }
        return limit(out, at, max);
    }

    /**
     * The rows {source, target} of a term table found in {@code text}, as hints in table order. A term inside a longer
     * one is left out, as in {@link #termsJaNe}: 端座位 (sitting on the edge of the bed) does not also give 座位.
     */
    public static List<Term> longestHints(String text, List<String[]> table) {
        return MagiTerms.find("given_ja_vi", hintStamp(table), () -> hintRows(table), () -> longestHintsJava(text, table), text, 0);
    }

    private static List<Term> hintRows(List<String[]> table) {
        List<Term> rows = new ArrayList<>();
        for (String[] r : table) rows.add(Term.hint(r[0], r[1]));
        return rows;
    }

    private static synchronized MagiTerms.Stamp hintStamp(List<String[]> table) {
        if (hintTable != table) { hintTable = table; hintStamp = new MagiTerms.Stamp(); }
        return hintStamp;
    }

    /** the table of {@link #longestHints} given to the Rust: its stamp */
    static String givenHints(List<String[]> table) { return MagiTerms.giveRows("given_ja_vi", hintStamp(table), () -> hintRows(table)); }

    private static List<String[]> hintTable;   // the table hintStamp is of (the app reads it once and leaves it as it is)
    private static MagiTerms.Stamp hintStamp;

    private static List<Term> longestHintsJava(String text, List<String[]> table) {
        List<String[]> rows = new ArrayList<>(table);
        rows.sort(Comparator.comparingInt((String[] r) -> r[0].length()).reversed());
        StringBuilder work = new StringBuilder(text);
        java.util.Set<String> found = new java.util.HashSet<>();
        for (String[] r : rows) {
            for (int i = work.indexOf(r[0]); i >= 0; i = work.indexOf(r[0], i + r[0].length())) {
                found.add(r[0]);
                for (int j = i; j < i + r[0].length(); j++) work.setCharAt(j, '\u0000');
            }
        }
        List<Term> out = new ArrayList<>();
        for (String[] r : table) if (found.remove(r[0])) out.add(Term.hint(r[0], r[1]));
        return out;
    }

    /**
     * From MPtranslation: the ja -> ne input when tablets are counted with no word for them. PLaMo wrote
     * 「2錠飲んでください」 as २ वटा लिनुहोस् ("take 2"); with 「錠剤を」 in front, २ वटा चक्की सेवन गर्नुहोस्. Only with
     * 飲む (to take), a digit / kanji numeral / 半 before 錠, and no medicine word in the sentence; 何錠 is left
     * alone (with the prefix, 「…何錠飲みましたか」 was answered with a made-up 3). Other targets: unchanged.
     */
    public static String nameTablets(String ja, String target) {
        if (ja == null || !"ne".equals(target) || ja.indexOf('飲') < 0) return ja;
        for (String m : new String[]{"薬", "くすり", "クスリ", "錠剤", "カプセル", "サプリ"}) if (ja.contains(m)) return ja;
        int at = tabletCounterAt(ja);
        if (at < 0 || "何数".indexOf(ja.charAt(at - 1)) >= 0) return ja;
        return "錠剤を" + ja;
    }

    /** where 錠 follows a numeral (2錠, ２錠, 半錠, 何錠), or -1 */
    static int tabletCounterAt(String ja) {
        for (int i = ja.indexOf('錠'); i > 0; i = ja.indexOf('錠', i + 1)) {
            char c = ja.charAt(i - 1);
            if ((c >= '0' && c <= '9') || (c >= '０' && c <= '９') || "一二三四五六七八九十半何数".indexOf(c) >= 0) return i;
        }
        return -1;
    }

    /**
     * Nepali terms in {@code ne} with their Japanese rendering: reversed glossary entries (not demonyms:
     * नेपाली is a person, the language or an adjective), then the user's Nepali -> Japanese terms. A term
     * matches at the start of a word and may carry a case marker (काठमाडौंमा); ँ/ं spellings are equal.
     */
    public List<Term> termsNeJa(String ne, int max) {
        if (ne == null || ne.isEmpty()) return new ArrayList<>();
        return MagiTerms.find("given_ne_ja", stamp(1), this::rowsNeJa, () -> termsNeJaJava(ne, max), ne, max);
    }

    private void allNeJa(Map<String, String> all, Map<String, Boolean> req) {
        for (Map.Entry<String, String> e : userReverse.entrySet()) { all.put(e.getKey(), e.getValue()); req.put(e.getKey(), false); }
        for (Map.Entry<String, String> e : terms.entrySet()) {
            String neTerm = e.getValue(), jaTerm = e.getKey();
            if (jaTerm.endsWith("人") || !neTerm.chars().anyMatch(c -> c >= 0x0900 && c <= 0x097F)) continue;
            //magi.214: one Nepali word for several Japanese terms (the last one won and was required): the first kept as
            //a hint, required by none
            String had = all.get(neTerm);
            if (had != null && !had.equals(jaTerm)) { if (Boolean.TRUE.equals(req.get(neTerm))) req.put(neTerm, false); continue; }
            all.put(neTerm, jaTerm);
            req.put(neTerm, true);
        }
    }

    private List<Term> termsNeJaJava(String ne, int max) {
        List<Term> out = new ArrayList<>();
        Map<String, String> all = new LinkedHashMap<>();
        Map<String, Boolean> req = new LinkedHashMap<>();
        allNeJa(all, req);
        List<String> keys = new ArrayList<>(all.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder work = new StringBuilder(ne);
        List<int[]> at = new ArrayList<>();
        for (String k : keys) {
            if (!mayContainNe(ne, k)) continue;   // cheap test before the regex
            Matcher m = nepaliWord(k).matcher(work);
            if (!m.find()) continue;
            at.add(new int[]{m.start(), out.size()});
            out.add(new Term(k.endsWith(STEM_MARK) ? m.group() : k, all.get(k), req.get(k)));   // a stem: the word as written
            do { for (int i = m.start(); i < m.end(); i++) work.setCharAt(i, '\u0000'); } while (m.find());
        }
        return limit(out, at, max);
    }

    /** marks a Nepali verb stem in a term list (ne-ja-terms): ढाँट~ */
    public static final String STEM_MARK = "~";

    static String stem(String neTerm) {
        return neTerm.endsWith(STEM_MARK) ? neTerm.substring(0, neTerm.length() - STEM_MARK.length()) : neTerm;
    }

    // ँ/ं are interchangeable in nepaliWord(): compare with both folded to ं
    private static boolean mayContainNe(String text, String term) {
        return text.replace('ँ', 'ं').contains(stem(term).replace('ँ', 'ं'));
    }

    private static final Map<String, Pattern> NE_WORD_CACHE = java.util.Collections.synchronizedMap(new LinkedHashMap<String, Pattern>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Pattern> e) { return size() > 4096; }
    });

    private static final Map<String, Pattern> JA_TERM_CACHE = java.util.Collections.synchronizedMap(new LinkedHashMap<String, Pattern>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Pattern> e) { return size() > 8192; }
    });

    /** A Japanese term not followed by a derivational suffix (日本語 is not 日本); compiled once per term. */
    /** a one-kanji term found only inside kanji compounds (目 of 目指す, 額 of 増額): no term of the sentence */
    private static boolean insideCompoundOnly(String k, String ja, CharSequence work) {
        if (k.length() != 1 || !isHan(k.charAt(0))) return false;
        Matcher m = jaTerm(k).matcher(work);
        while (m.find()) if (!hanAt(ja, m.start() - 1) && !hanAt(ja, m.end())) return false;
        return true;
    }

    private static boolean isHan(char c) { return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN; }
    private static boolean hanAt(String s, int i) { return i >= 0 && i < s.length() && isHan(s.charAt(i)); }

    static Pattern jaTerm(String k) {
        Pattern p = JA_TERM_CACHE.get(k);
        if (p == null) {
            p = Patterns.of(Pattern.quote(k) + "(?![" + COMPOUND_SUFFIX + "])");
            JA_TERM_CACHE.put(k, p);
        }
        return p;
    }

    /**
     * A Nepali term at the start of a word, ending the word or followed by a case marker / plural. A term
     * ending in {@value #STEM_MARK} is a verb stem and matches the whole word in any conjugation:
     * ढाँट~ is ढाँट्नु, ढाँट्छ, ढाँटेको ... (a verb has dozens of forms; listing them failed: लड्नुभयो, लडेर, ...).
     */
    static Pattern nepaliWord(String neTerm) {
        Pattern p = NE_WORD_CACHE.get(neTerm);
        if (p != null) return p;
        boolean isStem = neTerm.endsWith(STEM_MARK);
        StringBuilder rx = new StringBuilder("(?<![\\u0900-\\u0963\\u0966-\\u097F])");
        for (char c : stem(neTerm).toCharArray()) {
            if (c == 'ँ' || c == 'ं') rx.append("[\\u0901\\u0902]");
            else rx.append(Pattern.quote(String.valueOf(c)));
        }
        if (isStem) rx.append("[\\u0900-\\u0963\\u0966-\\u097F]*");
        else rx.append("(?=$|[^\\u0900-\\u0963\\u0966-\\u097F]|").append(NE_CASE_MARKERS).append(")");
        p = Patterns.of(rx.toString());
        NE_WORD_CACHE.put(neTerm, p);
        return p;
    }

    // keeps at most max terms, required (verified glossary) ones first, and returns them in source order:
    // the longest terms were found first, the model reads them in the order of the text
    private static List<Term> limit(List<Term> found, List<int[]> at, int max) {
        List<int[]> keep = new ArrayList<>(at);
        keep.sort((a, b) -> Boolean.compare(found.get(b[1]).required, found.get(a[1]).required));
        if (keep.size() > max) keep = new ArrayList<>(keep.subList(0, Math.max(0, max)));
        keep.sort(Comparator.comparingInt(a -> a[0]));
        List<Term> out = new ArrayList<>();
        for (int[] a : keep) out.add(found.get(a[1]));
        return out;
    }

    /** Whether {@code ja} is a known glossary entry. */
    public boolean contains(String ja) { return ja != null && terms.containsKey(ja); }

    /**
     * @param memory conversation renderings (TranslationMemory); used after the glossary (glossary wins)
     *               and required like glossary entries, so a term keeps the same rendering in a conversation
     * @param transliterateUnknown false leaves unknown katakana names untouched (ProperNameResolver decides)
     */
    public Injection inject(String ja, Map<String, String> memory, boolean transliterateUnknown) {
        Map<String, String> applied = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        List<String> preferred = new ArrayList<>();
        String t = ja;
        // names first: タナカさん -> तानाका さん (honorific left for the model to render as "जी"/"ज्यू")
        Matcher m = KATAKANA_NAME.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(1);
            boolean fromGlossary = terms.containsKey(name) || (memory != null && memory.containsKey(name));
            if (!fromGlossary && !transliterateUnknown) { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
            String dev = terms.containsKey(name) ? terms.get(name)
                    : fromGlossary ? memory.get(name) : KanaDevanagari.transliterate(name);
            if (dev == null) { m.appendReplacement(sb, Matcher.quoteReplacement(m.group())); continue; }
            List<String> into = fromGlossary ? required : preferred;
            if (!into.contains(dev)) into.add(dev);
            applied.put(name, dev);
            m.appendReplacement(sb, Matcher.quoteReplacement(dev + m.group(2)));
        }
        m.appendTail(sb);
        t = sb.toString();
        // longest terms first so that "東京都" wins over "東京"
        Map<String, String> all = new LinkedHashMap<>();
        if (memory != null) all.putAll(memory);
        all.putAll(terms);   // glossary wins over memory
        List<String> keys = new ArrayList<>(all.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        for (String k : keys) {
            // a term directly followed by a derivational suffix is only the head of another word
            // (日本語 = Japanese language, not "Japan" + 語); such occurrences are left to the model
            if (t.indexOf(k) < 0) continue;   // the pattern needs the literal term: cheap test first
            Matcher tm = jaTerm(k).matcher(t);
            if (!tm.find()) continue;
            String v = all.get(k);
            t = tm.replaceAll(Matcher.quoteReplacement(v));
            if (!required.contains(v)) required.add(v);
            applied.put(k, v);
        }
        preferred.removeAll(required);
        return new Injection(t, required, preferred, applied);
    }
}
