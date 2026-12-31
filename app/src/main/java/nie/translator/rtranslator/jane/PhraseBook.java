package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Whole-sentence phrases from a user dictionary. A hit only adds a candidate: it is validated and
 * ranked like any model output, never returned unconditionally. Lines marked "ja>ne" are not used for
 * ne -> ja (the Nepali is ambiguous when read back). A Nepali sentence that maps to two different
 * Japanese phrases is not used for ne -> ja either. Lines marked "ne>ja" are used only for ne -> ja.
 * A book can have a fallback (the built-in phrases): it is asked only for sentences this book does not
 * know at all, so the user's own entries always win and never become ambiguous because of it.
 */
public final class PhraseBook {
    private final Map<String, String> jaNe = new HashMap<>();
    /** by the usual spelling ({@link #phraseKey}); asked after {@link #jaNe}, so 可愛いです and かわいいです may both have their own line */
    private final Map<String, String> jaNeUsual = new HashMap<>();
    /** by {@link NearPhrase#key}, asked last */
    private final Map<String, String> jaNeNear = new HashMap<>();
    private final Map<String, String> neJa = new HashMap<>();
    private final Set<String> ambiguousNe = new HashSet<>();

    private PhraseBook fallback;

    /** every line as added, for the Rust (MagiTerms) */
    private final java.util.List<Object[]> lines = new java.util.ArrayList<>();
    private MagiTerms.Stamp stamp;   // null after a change

    private String find(String kind, MagiText.Rule jv, String text, String... fields) {
        return MagiTerms.phrase(kind, "given_phrases", stamp(), this::written, jv, text, fields);
    }

    private MagiTerms.Stamp stamp() {
        synchronized (lines) {
            if (stamp == null) stamp = new MagiTerms.Stamp();
            return stamp;
        }
    }

    /** this book given to the Rust: its stamp */
    String given() { return MagiTerms.give("given_phrases", stamp(), this::written); }

    /** this book's lines and its fallback's, an empty line between */
    private String written() {
        StringBuilder b = new StringBuilder();
        for (PhraseBook p = this; p != null; p = p.fallback) {
            if (p != this) b.append('\n');
            synchronized (p.lines) {
                for (Object[] l : p.lines)
                    b.append('\n').append(l[0]).append('\t').append(l[1]).append('\t').append((Boolean) l[2] ? "ja" : (Boolean) l[3] ? "ne" : "")
                            .append('\t').append((Boolean) l[4] ? "1" : "");
            }
        }
        return b.toString();
    }

    /** Sets the book asked for sentences this one has no entry for (a book is not its own fallback). */
    public PhraseBook withFallback(PhraseBook f) {
        if (f == this) throw new IllegalArgumentException("a phrase book cannot fall back to itself");
        fallback = f;
        synchronized (lines) { stamp = null; }
        return this;
    }

    public void add(String ja, String ne, boolean jaToNeOnly) { add(ja, ne, jaToNeOnly, false); }

    public void add(String ja, String ne, boolean jaToNeOnly, boolean neToJaOnly) { add(ja, ne, jaToNeOnly, neToJaOnly, true); }

    /** @param example false: for the whole sentence only (一緒です = the same here), not an example for similar ones (息子と一緒です) */
    public void add(String ja, String ne, boolean jaToNeOnly, boolean neToJaOnly, boolean example) {
        if (ja == null || ne == null || (jaToNeOnly && neToJaOnly)) return;
        String kj = keyJa(ja), kn = keyNe(ne);
        if (kj.isEmpty() || kn.isEmpty()) return;
        synchronized (lines) { lines.add(new Object[]{ja.trim(), ne.trim(), jaToNeOnly, neToJaOnly, example}); stamp = null; }
        if (example) synchronized (pairs) { pairs.add(new Object[]{ja.trim(), ne.trim(), jaToNeOnly, neToJaOnly}); }
        examples = null;
        jaShare.clear();
        if (!neToJaOnly) {
            jaNe.putIfAbsent(kj, ne.trim());
            jaNeUsual.putIfAbsent(phraseKey(ja), ne.trim());
            jaNeNear.putIfAbsent(NearPhrase.key(ja), ne.trim());
        }
        if (ambiguousNe.contains(kn)) return;
        //a ja>ne line is not read back itself, but it still counts as a second Japanese reading of this Nepali:
        //either order (one-way line first or last), the Nepali is then ambiguous and not used for ne -> ja
        String other = neJa.containsKey(kn) ? keyJa(neJa.get(kn)) : oneWayJa.get(kn);
        if (other != null && !other.equals(kj)) {
            neJa.remove(kn);
            oneWayJa.remove(kn);
            ambiguousNe.add(kn);
            return;
        }
        if (jaToNeOnly) oneWayJa.putIfAbsent(kn, kj);
        else neJa.putIfAbsent(kn, ja.trim());
    }

    /** Nepali key -> Japanese key of ja>ne lines, kept only to detect ambiguity */
    private final Map<String, String> oneWayJa = new HashMap<>();

    public int size() { return jaNe.size(); }

    /** the Japanese of every line that is asked by it, the fallback's too: what a misread sentence of a photo may be */
    public java.util.List<String> japanese() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (PhraseBook p = this; p != null; p = p.fallback)
            synchronized (p.lines) { for (Object[] l : p.lines) if (!(Boolean) l[3]) out.add((String) l[0]); }
        return out;
    }

    /** every accepted line as written: {ja, ne, jaToNeOnly, neToJaOnly}, for the example bank */
    private final java.util.List<Object[]> pairs = new java.util.ArrayList<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Double> jaShare = new java.util.concurrent.ConcurrentHashMap<>();

    /** Share of the phrase-book lines whose Japanese contains {@code term} (0..1); cached, cleared by add(). */
    public double jaShare(String term) {
        if (term == null || term.isEmpty() || pairs.isEmpty()) return 0;
        return jaShare.computeIfAbsent(term, t -> {
            int n = 0;
            synchronized (pairs) { for (Object[] p : pairs) if (((String) p[0]).contains(t)) n++; return n / (double) pairs.size(); }
        });
    }
    private volatile ExampleBank examples;

    /** This book's lines (then the fallback's) as an example bank, built on first use. */
    public ExampleBank examples() {
        ExampleBank b = examples;
        if (b != null) return b;
        b = new ExampleBank();
        for (PhraseBook p = this; p != null; p = p.fallback)
            for (Object[] e : p.pairs) b.add((String) e[0], (String) e[1], (Boolean) e[2], (Boolean) e[3]);
        b.inRust = this::find;
        examples = b;
        return b;
    }

    public String lookupJaNe(String ja) {
        return ja == null ? null : find("phrase", () -> lookupJaNeJava(ja), ja, "ja");
    }

    private String lookupJaNeJava(String ja) {
        String v = entryJaNe(ja);
        if (v == null) v = greeting(ja, this::lookupJaNeJava, "। ");
        if (v == null) v = nearJaNe(ja);
        return v != null ? v : sentences(ja, this::lookupJaNeJava, "।");
    }

    /**
     * Several sentences said in one breath, every one of them in the book: their translations one after the other. One that is
     * not there, or is too short to stand alone (大丈夫です。 answers something), leaves the whole to the model, which reads them together.
     */
    static String sentences(String ja, java.util.function.UnaryOperator<String> lookup, String stop) {
        java.util.List<String> parts = parts(ja);
        if (parts.size() < 2) return null;
        StringBuilder out = new StringBuilder();
        return known(parts, lookup, stop, out) == parts.size() ? out.toString() : null;
    }

    /**
     * The first sentences of {@code ja} from the book, as {@link #sentences}, when others follow that are not in it: the model
     * is given them as the start of its answer. The others alone lost what they are about (昨日は熱すぎました became a fever).
     */
    String leading(String ja) {
        java.util.List<String> parts = parts(ja);
        StringBuilder out = new StringBuilder();
        int n = known(parts, this::lookupJaNe, "।", out);
        if (n == 0 || n == parts.size()) return null;
        return endsNe(out) ? out.toString() : out + "।";
    }

    /** the translations of the first sentences that are in the book, into {@code out}; how many */
    private static int known(java.util.List<String> parts, java.util.function.UnaryOperator<String> lookup, String stop, StringBuilder out) {
        int n = 0;
        for (String p : parts) {
            String v = NearPhrase.key(p).isEmpty() ? null : lookup.apply(p);
            if (v == null) return n;
            if (out.length() > 0) out.append(endsNe(out) ? " " : stop + " ");
            out.append(v);
            n++;
        }
        return n;
    }

    private static boolean endsNe(CharSequence s) { return "।.?!…".indexOf(s.charAt(s.length() - 1)) >= 0; }

    private static java.util.List<String> parts(String ja) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        int from = 0;
        for (int i = 0; i < ja.length(); i++) {
            if (!endsSentence(ja.charAt(i)) || i + 1 < ja.length() && endsSentence(ja.charAt(i + 1))) continue;
            parts.add(ja.substring(from, i + 1).trim());
            from = i + 1;
        }
        if (!ja.substring(from).trim().isEmpty()) parts.add(ja.substring(from).trim());
        return parts;
    }

    private static boolean endsSentence(char c) { return "。！？!?".indexOf(c) >= 0; }

    private String entryJaNe(String ja) {
        String v = jaNe.get(keyJa(ja));
        if (v == null) v = jaNeUsual.get(phraseKey(ja));
        if (v != null) return questionGuard(ja, v, true);
        return fallback == null ? null : fallback.entryJaNe(ja);
    }

    /** magi.666: a sentence that differs from a line only by what {@link NearPhrase} takes away */
    private String nearJaNe(String ja) {
        String k = NearPhrase.key(ja);
        if (k.isEmpty()) return null;
        for (PhraseBook b = this; b != null; b = b.fallback) {
            String v = b.jaNeNear.get(k);
            if (v != null) return k.endsWith("?") ? questionGuard(ja, v, true) : v;
        }
        return null;
    }

    // A greeting and what is said after it. Other pairs stay with the model: お水、お願いします is one request
    private static final java.util.regex.Pattern GREETING = Patterns.of(
            "^((?:こんにち|こんばん)[はわ]|おはよう(?:ございます)?|(?:はじめ|初め)まして|お?(?:疲れ|つかれ)(?:さま|様)(?:です|でした)?|お世話になっております)ー?[、。！!\\s]+(\\S.*)$");

    /** こんばんは、よろしくお願いします from the two phrases of the book: in one piece the model made "happy holidays together" of it. */
    static String greeting(String ja, java.util.function.UnaryOperator<String> lookup, String stop) {
        String whole = JaNormalizer.normalize(ja), t = whole.replaceFirst("^どうも[、。！!\\s]+(?=\\S)", "");
        if (!t.equals(whole)) return lookup.apply(t);   // どうも、はじめまして
        java.util.regex.Matcher m = GREETING.matcher(t);
        String first = m.matches() ? lookup.apply(m.group(1)) : null, rest = first == null ? null : lookup.apply(m.group(2));
        return rest == null ? null : first.replaceAll("[\\s।.!]+$", "") + stop + rest;
    }

    public String lookupNeJa(String ne) {
        return ne == null ? null : find("phrase", () -> lookupNeJaJava(ne), ne, "ne");
    }

    private String lookupNeJaJava(String ne) {
        String kn = keyNe(ne);
        String v = neJa.get(kn);
        // a Nepali this book knows but does not read back (ambiguous or ja>ne) is not handed to the fallback
        if (v != null) return questionGuard(ne, v, false);
        if (fallback == null || ambiguousNe.contains(kn) || oneWayJa.containsKey(kn)) return null;
        return fallback.lookupNeJaJava(ne);
    }

    // Keys ignore the end punctuation, so "ठिक छ?" (is it OK?) found the entry "ठिक छ।" and was answered
    // with the statement 大丈夫です (same fault in MPtranslation's phrasebook). A question asked with
    // only the question mark gets an entry only if the entry is a question too; otherwise the model translates it.
    private static final java.util.regex.Pattern ENDS_QUESTION = Patterns.of("[?？]\\s*$");
    private static final java.util.regex.Pattern JA_QUESTION_END = Patterns.of("([?？]|か[。．.]?)\\s*$");

    static String questionGuard(String input, String value, boolean valueIsNe) {
        if (!ENDS_QUESTION.matcher(input).find()) return value;
        boolean valueAsks = valueIsNe ? ENDS_QUESTION.matcher(value).find() : JA_QUESTION_END.matcher(value).find();
        return valueAsks ? value : null;
    }

    // compiled once (keys are built for every lookup and every loaded line)
    private static final java.util.regex.Pattern JA_SPACES = Patterns.of("[\\s　]+");
    private static final java.util.regex.Pattern JA_END_PUNCT = Patterns.of("[。．.！!？?、,…]+$");
    private static final java.util.regex.Pattern SPACES = Patterns.of("\\s+");
    private static final java.util.regex.Pattern NE_END_PUNCT = Patterns.of("[\\s।॥.?!,]+$");

    private static final java.util.regex.Pattern QUESTION_END = Patterns.of("[?？][\\s。．.！!、,…।॥]*$");
    // a sentence marked as a question by its words is a question with or without "?" (「痛いですか」, "कस्तो छ")
    private static final java.util.regex.Pattern JA_QUESTION_WORDS = Patterns.of("(?:か|かな|かしら)$");
    private static final java.util.regex.Pattern NE_QUESTION_WORDS = Patterns.of(
            "(?<![\\u0900-\\u0963\\u0966-\\u097F])(?:के|कस्तो|कस्ता|कस्ती|कहाँ|कहां|किन|कति|कसरी|कुन|कसको|कसलाई|कसले|कहिले)(?![\\u0900-\\u0963\\u0966-\\u097F])");

    /**
     * Lookup keys ignore the final punctuation but not whether the sentence asks: 「痛い。」 and 「痛い」 share a
     * key, 「痛い？」 does not (a question answered with the statement turned the asker into the speaker).
     */
    static String keyJa(String s) {
        String t = JaNormalizer.normalize(s);
        t = JA_SPACES.matcher(t).replaceAll("");
        boolean q = QUESTION_END.matcher(t).find();
        t = JA_END_PUNCT.matcher(t).replaceAll("");
        for (Object[] r : JA_SPELLINGS) t = ((java.util.regex.Pattern) r[0]).matcher(t).replaceAll((String) r[1]);
        return t + (q || JA_QUESTION_WORDS.matcher(t).find() ? "?" : "");
    }

    // one phrase in the spellings speech recognition writes (お疲れさまです / お疲れ様です), and with or without the
    // softening ね, よ after a request (見てくださいね); for the key only. 寒いですね keeps its ね: 寒いです is "I am cold"
    private static final Object[][] JA_SPELLINGS = {
            {Patterns.of("お?(?:疲れ|つかれ)(?:さま|さん|様)"), "お疲れ様"}, {Patterns.of("ご?苦労(?:さま|さん|様)"), "ご苦労様"}, {Patterns.of("ご愁傷(?:さま|さん|様)"), "ご愁傷様"},
            {Patterns.of("下さ(?=い|っ)"), "くださ"}, {Patterns.of("(?<=気を)付(?=け)"), "つ"},
            {Patterns.of("(?<=お)じゃま(?=し|いた)"), "邪魔"},
            {Patterns.of("有り?難う"), "ありがとう"}, {Patterns.of("御座い"), "ござい"}, {Patterns.of("宜しく"), "よろしく"},
            {Patterns.of("致し(?=ま|て)"), "いたし"}, {Patterns.of("出来(?=ま|る|た|な)"), "でき"},
            {Patterns.of("(?<=ください|ましょう)(?:よね|ね|よ)ー?$"), ""},
    };

    // everyday sentences are written in kana or kanji and with a drawn-out end (いいですねぇ, こんにちはー); for whole
    // sentences only: the example bank compares the sentences as they are written
    private static final String[][] JA_USUAL = {
            {"ー(?=\\??$)", ""}, {"(?<=です|ます|した|よ)ね[えぇ](?=\\??$)", "ね"}, {"良い", "いい"}, {"良かっ", "よかっ"}, {"(?<=いい)なぁ?(?=\\??$)", "なあ"},
            {"(?<=こちらこそ)、", ""}, {"初めまして", "はじめまして"}, {"(?<=こんにち|こんばん)わ", "は"}, {"おねがい", "お願い"}, {"是非", "ぜひ"}, {"美味し", "おいし"}, {"羨まし", "うらやまし"}, {"懐かし", "なつかし"},
            {"凄", "すご"}, {"可愛", "かわい"}, {"面白", "おもしろ"}, {"一緒", "いっしょ"}, {"だいすき", "大好き"}, {"まったく", "全く"}, {"本当|ほんとう", "ほんと"},
    };
    private static final java.util.regex.Pattern[] JA_USUAL_P = java.util.Arrays.stream(JA_USUAL).map(r -> Patterns.of(r[0])).toArray(java.util.regex.Pattern[]::new);

    /** The key of a whole sentence: {@link #keyJa} in the usual spelling. */
    static String phraseKey(String s) { return MagiText.pick("usual", () -> phraseKeyJava(s), s); }

    static String phraseKeyJava(String s) {
        String t = keyJa(s);
        for (int i = 0; i < JA_USUAL.length; i++) t = JA_USUAL_P[i].matcher(t).replaceAll(JA_USUAL[i][1]);
        return t;
    }

    static String keyNe(String s) {
        // spelling variants Nepali writers mix freely: candrabindu/anusvara, long/short i and u, ZWJ/ZWNJ
        String t = Normalizer.normalize(s, Normalizer.Form.NFC).replace('|', '।').replace('ँ', 'ं')
                .replace('ी', 'ि').replace('ू', 'ु').replace('ई', 'इ').replace('ऊ', 'उ')
                .replace("\u200C", "").replace("\u200D", "");
        t = SPACES.matcher(t).replaceAll(" ").trim();
        boolean q = QUESTION_END.matcher(t).find();
        t = NE_END_PUNCT.matcher(t).replaceAll("");
        return t + (q || NE_QUESTION_WORDS.matcher(t).find() ? "?" : "");
    }
}
