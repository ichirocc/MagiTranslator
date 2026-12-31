package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * The user's changes to a built-in dictionary (the files in assets/jane and resources/jane), kept on the device only in
 * files/user_dict/overlay/&lt;id&gt;.tsv (no backup: the app backs up nothing). The built-in file stays the single source;
 * the overlay holds only the differences, one per line:
 * <pre>
 *   +&lt;a row as written in the built-in file&gt;   add, or replace the built-in row with the same key
 *   -&lt;key&gt;                                    remove the built-in row with this key
 * </pre>
 * A later line for a key wins over an earlier one. The key of a row is what the dictionary's reader keys it by (see
 * {@link Dict#key}). {@link #open} gives the readers the merged text: comments and headers kept, a removed row
 * dropped, a replaced row in its place, an added row at the end. Before {@link #init} (JVM tests) there is no overlay
 * and {@link #open} gives the built-in text unchanged. Plain Java; contents are never logged.
 */
public final class DictOverlay {
    private DictOverlay() {}

    public static final String DIR_NAME = "overlay";   // under UserDictionary.DIR_NAME ("user_dict")
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static final int MAX_ENTRIES = 20_000;
    public static final int MAX_ROW_CHARS = 2000;

    private static final String NE_JA = "ne>ja";   // UserDictionary.NE_TO_JA_ONLY (this class stands alone: JaCareAsrFix's tests compile it apart)
    private static volatile File dir;
    private static final AtomicLong GENERATION = new AtomicLong();
    private static final Object LOCK = new Object();

    /** files/user_dict/overlay under the app's files dir; once, at start (Global.onCreate). Null: no overlay */
    public static void init(File filesDir) {
        dir = filesDir == null ? null : new File(new File(filesDir, "user_dict"), DIR_NAME);
        GENERATION.incrementAndGet();
    }

    /** changes whenever an overlay is saved (a cache built from a dictionary is rebuilt when it differs) */
    public static long generation() { return GENERATION.get(); }

    // ---------------------------------------------------------------- the dictionaries

    private static final int TERMS = 0, PHRASES = 1, TAB = 2, SURNAME = 3, PERSON = 4, REGEX = 5,
            READING = 6, KIND = 7, HINT = 8;

    /** one built-in dictionary: where it is, its columns and how its reader keys a row */
    public static final class Dict {
        public final String id, title;
        /** true: app/src/main/assets/&lt;path&gt; (AssetManager); false: a class-path resource "/&lt;path&gt;" */
        public final boolean asset;
        public final String path;
        public final String[] labels;
        public final int required;
        final int type;
        final String ne;   // TERMS: which column is Nepali (0 or 1)

        Dict(String id, String title, boolean asset, String path, int type, int required, String ne, String... labels) {
            this.id = id; this.title = title; this.asset = asset; this.path = path; this.type = type;
            this.required = required; this.ne = ne; this.labels = labels;
        }

        public char separator() { return type == SURNAME ? '=' : '\t'; }

        /** the key of a data row as its reader keys it; null for a comment, a header, a blank or an unreadable line */
        public String key(String line) {
            if (line == null || line.isEmpty() || line.startsWith("#") || line.trim().isEmpty()) return null;
            switch (type) {
                case SURNAME: {   // JapaneseSurnames: trimmed, 漢字=カナ
                    String l = line.trim();
                    int eq = l.indexOf('=');
                    return eq > 0 ? l.substring(0, eq) : null;
                }
                case PERSON: {   // PersonNames: kind TAB spellings TAB katakana [TAB word or heard]
                    String[] f = line.split("\t");
                    if (f.length < 3) return null;
                    return f[0] + "\t" + Normalizer.normalize(f[1], Normalizer.Form.NFC);
                }
                case REGEX: {   // JaCareAsrFix: pattern TAB replacement
                    int tab = line.indexOf('\t');
                    return tab > 0 ? line.substring(0, tab) : null;
                }
                case READING: {   // NameHints: katakana TAB kanji [TAB kata / hira]
                    int tab = line.indexOf('\t');
                    return tab > 0 ? line.substring(0, tab).trim() : null;
                }
                case KIND: {   // NameHints: kind TAB word
                    String[] f = line.split("\t", -1);
                    return f.length < 2 || f[1].trim().isEmpty() ? null : f[0] + "\t" + f[1].trim();
                }
                case HINT: {   // HintWords: the first spelling (each stands once in its column), so a spelling added to a row keeps its key
                    String[] f = Normalizer.normalize(line, Normalizer.Form.NFC).split("\t", -1);
                    if (f.length < 6) return null;
                    for (int i : HINT_SPELLINGS) {
                        String first = spellings(f[i]);
                        if (!first.equals(NONE)) return i + "\t" + first.split("\\|")[0];
                    }
                    return null;
                }
                default: {   // UserDictionary / ViPhrases / ja-vi terms: the first column, trimmed (NFC)
                    String[] c = line.split("\t", -1);
                    String a = Normalizer.normalize(c[0], Normalizer.Form.NFC).trim();
                    if (a.isEmpty()) return null;
                    // a ne>ja phrase is keyed by its Nepali side (UserDictionary.Entry.key): it may share its Japanese
                    if (type == PHRASES && c.length >= 3 && NE_JA.equals(c[2].trim()))
                        return NE_JA + "\t" + Normalizer.normalize(c[1], Normalizer.Form.NFC).trim();
                    return a;
                }
            }
        }

        /** the columns of a row (as many as there are labels; missing ones empty) */
        public String[] fields(String row) {
            String[] out = new String[labels.length];
            Arrays.fill(out, "");
            if (row == null) return out;
            String r = type == SURNAME ? row.trim() : row;
            String[] c = type == SURNAME ? r.split("=", 2) : r.split("\t", -1);
            for (int i = 0; i < c.length && i < out.length; i++) out[i] = c[i];
            if (c.length > out.length) {   // more columns than labels: kept in the last one
                StringBuilder b = new StringBuilder(out[out.length - 1]);
                for (int i = out.length; i < c.length; i++) b.append(separator()).append(c[i]);
                out[out.length - 1] = b.toString();
            }
            if (type == HINT) for (int i = 0; i < out.length; i++) if (out[i].trim().equals(NONE)) out[i] = "";   // "-": not used
            return out;
        }

        /** a row from its columns (trimmed; empty trailing optional columns left out) */
        public String row(String[] fields) {
            if (type == HINT) {   // always six columns, "-" where there is nothing
                String[] f = new String[labels.length];
                for (int i = 0; i < f.length; i++) {
                    String v = i < fields.length && fields[i] != null ? fields[i].trim() : "";
                    f[i] = i == 0 || i >= 4 ? spellings(v) : v.isEmpty() ? NONE : v;
                }
                return String.join("\t", f);
            }
            int n = fields.length;
            while (n > required && (fields[n - 1] == null || fields[n - 1].trim().isEmpty())) n--;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < n; i++) {
                if (i > 0) b.append(separator());
                b.append(fields[i] == null ? "" : fields[i].trim());
            }
            return b.toString();
        }

        /** what is wrong with these columns, in Japanese for the edit dialog; null when the row can be saved */
        public String check(String[] fields) {
            for (int i = 0; i < fields.length; i++) {
                String f = fields[i] == null ? "" : fields[i];
                if (i < required && f.trim().isEmpty()) return "「" + labels[i] + "」を入れてください";
                for (int k = 0; k < f.length(); k++) if (Character.isISOControl(f.charAt(k))) return "「" + labels[i] + "」にタブや改行は使えません";
            }
            String row = row(fields);
            if (row.length() > MAX_ROW_CHARS) return "長すぎます";
            String a = fields[0].trim(), b = fields.length > 1 ? fields[1].trim() : "";
            switch (type) {
                case TERMS: case PHRASES: {
                    if (a.length() > 400 || b.length() > 400) return "長すぎます";
                    String neSide = "0".equals(ne) ? a : b, jaSide = "0".equals(ne) ? b : a;
                    if (!devanagari(neSide)) return "ネパール語の列はネパール文字で書いてください";
                    if (devanagari(jaSide)) return "日本語の列にネパール文字があります";
                    if (type == PHRASES && fields.length > 2) {
                        String flag = fields[2].trim();
                        if (!(flag.isEmpty() || flag.equals("ja>ne") || flag.equals(NE_JA) || flag.equals("ja>ne=")))
                            return "向きは 空欄 / ja>ne / ne>ja / ja>ne= のどれかです";
                    }
                    return null;
                }
                case SURNAME:
                    if (a.indexOf('=') >= 0 || a.indexOf(' ') >= 0 || a.indexOf('\u3000') >= 0 || b.indexOf(' ') >= 0 || b.indexOf('\u3000') >= 0)
                        return "空白や = は使えません";
                    return null;
                case PERSON:
                    if (!Arrays.asList("ne", "ne-family", "vi", "vi-family", "vi-word").contains(a)) return "種類は ne / ne-family / vi / vi-family / vi-word のどれかです";
                    return null;
                case REGEX:
                    try { Pattern.compile(a); } catch (RuntimeException e) { return "聞き違いの書き方（正規表現）が正しくありません"; }
                    // the replacement tried on a match with every group of the pattern: $2 without a second group throws
                    try { Pattern.compile("(?:" + a + ")|").matcher("").replaceAll(b); } catch (RuntimeException e) { return "直しの書き方が正しくありません（$ と数字は、括弧の数まで）"; }
                    return null;
                case READING: {
                    if (a.length() < 2 || !katakana(a)) return "読みはカタカナ2文字以上で書いてください";
                    String flag = fields.length > 2 ? fields[2].trim() : "";
                    if (!(flag.isEmpty() || flag.equals("kata") || flag.equals("hira"))) return "ひらがなは 空欄 / kata / hira のどれかです";
                    return null;
                }
                case KIND:
                    if (!Arrays.asList("name", "care", "place").contains(a)) return "種類は name / care / place のどれかです";
                    for (int i = 0; i < b.length(); i++)
                        if (Character.isWhitespace(b.charAt(i)) || ",，、・=＝".indexOf(b.charAt(i)) >= 0) return "言葉は1行に1つだけ書いてください（空白・読点・= は使えません）";
                    return null;
                case HINT: {
                    String[] f = row.split("\t", -1);
                    boolean toNe = !f[1].equals(NONE), toVi = !f[2].equals(NONE), fromNe = !f[4].equals(NONE), fromVi = !f[5].equals(NONE);
                    if (f[0].equals(NONE) == (toNe || toVi)) return "日本語の書き方と、その訳（ネパール語かベトナム語）は、両方書いてください";
                    if (f[3].equals(NONE) == (fromNe || fromVi)) return "日本語の訳と、ネパール語かベトナム語の書き方は、両方書いてください";
                    if (f[0].equals(NONE) && f[3].equals(NONE)) return "言葉と訳を入れてください";
                    if (toNe && !devanagari(f[1])) return "ネパール語の列はネパール文字で書いてください";
                    if (fromNe) for (String x : f[4].split("\\|")) if (!devanagari(x)) return "ネパール語の列はネパール文字で書いてください";
                    if (devanagari(f[0] + f[2] + f[3] + f[5])) return "日本語・ベトナム語の列にネパール文字があります";
                    for (String x : f[0].split("\\|")) if (x.matches("[ぁ-ん]{1,2}")) return "ひらがな2文字までの言葉は、ほかの言葉の一部になるので使えません";
                    return null;
                }
                default:
                    return null;
            }
        }
    }

    /** a column of a HINT row that is not used */
    private static final String NONE = "-";
    /** the columns of a HINT row that hold spellings (separated by |): Japanese, Nepali, Vietnamese */
    private static final int[] HINT_SPELLINGS = {0, 4, 5};

    /** spellings separated by |, each trimmed, empty ones dropped; "-" when there is none */
    private static String spellings(String s) {
        StringBuilder b = new StringBuilder();
        for (String x : s.split("[|｜]")) {
            x = x.trim();
            if (!x.isEmpty() && !x.equals(NONE)) b.append(b.length() > 0 ? "|" : "").append(x);
        }
        return b.length() == 0 ? NONE : b.toString();
    }

    /** katakana letters and the long-vowel mark only, at least one */
    public static boolean katakana(String s) {
        for (int i = 0; i < s.length(); i++) { char ch = s.charAt(i); if (!(ch >= 0x30A1 && ch <= 0x30FA) && ch != 0x30FC) return false; }
        return !s.isEmpty();
    }

    private static boolean devanagari(String s) {
        for (int i = 0; i < s.length(); i++) { char ch = s.charAt(i); if (ch >= 0x0900 && ch <= 0x097F) return true; }
        return false;
    }

    public static final Dict TERMS_JA_NE = new Dict("terms_builtin_ja_ne", "介護・医療の言葉（日本語→ネパール語）", true, "jane/terms_builtin_ja_ne.tsv", TERMS, 2, "1", "日本語", "ネパール語");
    public static final Dict TERMS_NE_JA = new Dict("terms_builtin_ne_ja", "介護・医療の言葉（ネパール語→日本語）", true, "jane/terms_builtin_ne_ja.tsv", TERMS, 2, "0", "ネパール語", "日本語");
    public static final Dict TERMS_EXTRA_NE_JA = new Dict("terms_extra_ne_ja", "ネパール語の言葉のヒント（ネパール語→日本語）", true, "jane/terms_extra_ne_ja.tsv", TERMS, 2, "0", "ネパール語", "日本語");
    public static final Dict TERMS_JA_VI = new Dict("terms_builtin_ja_vi", "介護・医療の言葉（日本語→ベトナム語）", true, "jane/terms_builtin_ja_vi.tsv", TAB, 2, null, "日本語", "ベトナム語");
    public static final Dict PHRASES_JA_NE = new Dict("phrases_builtin", "決まった文（日本語⇔ネパール語）", true, "jane/phrases_builtin.tsv", PHRASES, 2, "1", "日本語", "ネパール語", "向き（ふつうは空欄）");
    public static final Dict PHRASES_JA_VI = new Dict("phrases_ja_vi", "決まった文（日本語→ベトナム語）", true, "jane/phrases_ja_vi.tsv", TAB, 2, null, "日本語", "ベトナム語");
    public static final Dict SURNAMES = new Dict("surnames", "名字の読み方", false, "jane/surnames.txt", SURNAME, 2, null, "名字（漢字）", "読み（カタカナ）");
    public static final Dict PERSON_NAMES = new Dict("person_names", "ネパール・ベトナムの人の名前", false, "jane/person_names.tsv", PERSON, 3, null,
            "種類（ne / ne-family / vi / vi-family / vi-word）", "つづり（| で区切る）", "カタカナ", "印（word = ふつうの言葉でもある、heard = ネパール語で読むだけ）");
    public static final Dict ASR_CARE_FIX = new Dict("asr_care_fix", "介護の言葉の聞き違い直し", false, "jane/asr_care_fix.tsv", REGEX, 2, null, "聞き違い（正規表現）", "直し（$1 などで括弧の中身）");
    public static final Dict GIVEN_NAMES = new Dict("given_names", "下の名前の読み方", false, "jane/given_names.txt", SURNAME, 2, null, "名前（漢字）", "読み（カタカナ）");
    public static final Dict NAME_KANJI = new Dict("name_kanji", "聞き取った名字を漢字にする", false, "jane/name_kanji.tsv", READING, 2, null,
            "読み（カタカナ）", "漢字", "ひらがな（空欄 = 3文字以上なら直す / kata = カタカナだけ / hira = いつも直す）");
    public static final Dict PLACE_KANJI = new Dict("place_kanji", "聞き取った地名を漢字にする（長野）", false, "jane/place_kanji.tsv", READING, 2, null,
            "読み（カタカナ）", "漢字", "ひらがな（空欄 = 4文字以上なら直す / kata = カタカナだけ / hira = いつも直す）");
    public static final Dict NAME_FIX = new Dict("name_fix", "名前の聞き違い直し（征矢・伊藤など）", false, "jane/name_fix.tsv", REGEX, 2, null, "聞き違い（正規表現）", "直し（$1 などで括弧の中身）");
    public static final Dict ASR_HINT_WORDS = new Dict("asr_hint_words", "音声認識に先に見せる言葉", false, "jane/asr_hint_words.tsv", KIND, 2, null,
            "種類（name = いつも / care・place = 話に出たとき）", "言葉");
    public static final Dict HINT_WORDS = new Dict("hint_words", "ふだんの言葉のヒント（日本語⇔ネパール語・ベトナム語）", false, "jane/hint_words.tsv", HINT, 0, null,
            "日本語の書き方（| で区切る）", "→ ネパール語の訳", "→ ベトナム語の訳", "日本語の訳（下の2つから）", "ネパール語の書き方（| で区切る）", "ベトナム語の書き方（| で区切る）");

    public static final List<Dict> ALL = Collections.unmodifiableList(Arrays.asList(
            TERMS_JA_NE, TERMS_NE_JA, TERMS_EXTRA_NE_JA, TERMS_JA_VI, HINT_WORDS, PHRASES_JA_NE, PHRASES_JA_VI,
            SURNAMES, GIVEN_NAMES, NAME_KANJI, PLACE_KANJI, NAME_FIX, PERSON_NAMES, ASR_CARE_FIX, ASR_HINT_WORDS));

    public static Dict dict(String id) {
        for (Dict d : ALL) if (d.id.equals(id)) return d;
        return null;
    }

    // ---------------------------------------------------------------- reading

    /**
     * The merged text of a built-in dictionary for its reader. Null only when {@code builtin} is null and there is no
     * overlay (the reader then does what it did for a missing file). Closing the reader closes {@code builtin}.
     */
    public static Reader open(String id, InputStream builtin) throws IOException {
        Dict d = dict(id);
        Map<String, String> ov = d == null ? Collections.<String, String>emptyMap() : read(d);
        if (ov.isEmpty()) return builtin == null ? null : new InputStreamReader(builtin, StandardCharsets.UTF_8);
        String text = "";
        if (builtin != null) try (InputStream in = builtin) { text = readAll(in); }
        return new StringReader(merge(d, text, ov));
    }

    /** the built-in text with the overlay applied (see the class comment) */
    static String merge(Dict d, String text, Map<String, String> ov) {
        StringBuilder out = new StringBuilder(text.length() + 256);
        Set<String> done = new HashSet<>();
        for (String line : lines(text)) {
            String k = d.key(line);
            if (k == null || !ov.containsKey(k)) { out.append(line).append('\n'); continue; }
            // the change applies to the first row of a key (the one the editor shows). A later duplicate: dropped
            // where the reader uses only the first anyway; kept as it is where the reader uses every row (REGEX, TAB)
            if (!done.add(k)) { if (d.type == REGEX || d.type == TAB) out.append(line).append('\n'); continue; }
            String v = ov.get(k);
            if (v != null) out.append(v).append('\n');
        }
        for (Map.Entry<String, String> e : ov.entrySet())
            if (e.getValue() != null && !done.contains(e.getKey())) out.append(e.getValue()).append('\n');
        return out.toString();
    }

    /** the overlay of a dictionary: key -> row, or null for a removed row. Empty before init, when missing or too large */
    public static Map<String, String> read(Dict d) {
        Map<String, String> m = new LinkedHashMap<>();
        File f = file(d);
        if (f == null || !f.isFile() || f.length() > MAX_BYTES) return m;
        try (InputStream in = new FileInputStream(f)) {
            parseOverlay(d, readAll(in), m);
        } catch (IOException ignored) { }
        return m;
    }

    static void parseOverlay(Dict d, String text, Map<String, String> m) {
        for (String line : lines(text)) {
            if (line.length() < 2 || line.length() > MAX_ROW_CHARS + 1) continue;   // a broken line is skipped
            char op = line.charAt(0);
            String rest = line.substring(1);
            if (op == '+') {
                String k = d.key(rest);
                if (k == null) continue;
                if (!m.containsKey(k) && m.size() >= MAX_ENTRIES) continue;
                m.put(k, rest);
            } else if (op == '-') {
                if (!m.containsKey(rest) && m.size() >= MAX_ENTRIES) continue;
                m.put(rest, null);
            }
        }
    }

    private static File file(Dict d) {
        File dd = dir;
        return dd == null || d == null ? null : new File(dd, d.id + ".tsv");
    }

    // ---------------------------------------------------------------- the rows for the editor

    public enum Status { BUILTIN, CHANGED, ADDED, DELETED }

    public static final class Row {
        public final String key, text, builtin;
        public final Status status;
        Row(String key, String text, String builtin, Status status) { this.key = key; this.text = text; this.builtin = builtin; this.status = status; }
    }

    /** the rows of a built-in text: key -> the row its reader uses first (comments left out) */
    public static Map<String, String> builtinRows(Dict d, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String line : lines(text)) {
            String k = d.key(line);
            if (k != null && !m.containsKey(k)) m.put(k, line);
        }
        return m;
    }

    /** every row with its state: the built-in rows in order (removed ones as DELETED), then the added ones */
    public static List<Row> rows(Dict d, Map<String, String> builtin, Map<String, String> ov) {
        List<Row> out = new ArrayList<>();
        for (Map.Entry<String, String> e : builtin.entrySet()) {
            String k = e.getKey(), b = e.getValue();
            if (!ov.containsKey(k)) { out.add(new Row(k, b, b, Status.BUILTIN)); continue; }
            String v = ov.get(k);
            if (v == null) out.add(new Row(k, b, b, Status.DELETED));
            else out.add(new Row(k, v, b, same(d, v, b) ? Status.BUILTIN : Status.CHANGED));
        }
        for (Map.Entry<String, String> e : ov.entrySet())
            if (e.getValue() != null && !builtin.containsKey(e.getKey())) out.add(new Row(e.getKey(), e.getValue(), null, Status.ADDED));
        return out;
    }

    static boolean same(Dict d, String a, String b) { return a != null && b != null && d.row(d.fields(a)).equals(d.row(d.fields(b))); }

    // ---------------------------------------------------------------- changes (each one written at once)

    /**
     * Saves a new or edited row. {@code oldKey}: the key of the row edited (null for a new one); when the edit changes
     * the key, the old row is removed. A row the same as the built-in one leaves no difference.
     * @throws IllegalArgumentException with a Japanese message when the row cannot be saved
     */
    public static String save(Dict d, Map<String, String> builtin, String oldKey, String[] fields) throws IOException {
        String err = d.check(fields);
        if (err != null) throw new IllegalArgumentException(err);
        String row = d.row(fields), k = d.key(row);
        if (k == null) throw new IllegalArgumentException("この行は読めません");
        synchronized (LOCK) {
            Map<String, String> m = read(d);
            if (oldKey != null && !oldKey.equals(k)) {
                if (builtin.containsKey(oldKey)) m.put(oldKey, null); else m.remove(oldKey);
            }
            if (same(d, row, builtin.get(k))) m.remove(k);
            else { m.remove(k); m.put(k, row); }
            write(d, m);
        }
        return k;
    }

    /** removes a row: a built-in one is marked removed, an added one is forgotten */
    public static void delete(Dict d, Map<String, String> builtin, String key) throws IOException {
        synchronized (LOCK) {
            Map<String, String> m = read(d);
            if (builtin.containsKey(key)) m.put(key, null); else m.remove(key);
            write(d, m);
        }
    }

    /** the built-in row back (a change or a removal undone; an added row removed) */
    public static void revert(Dict d, String key) throws IOException {
        synchronized (LOCK) {
            Map<String, String> m = read(d);
            m.remove(key);
            write(d, m);
        }
    }

    /** every change to this dictionary forgotten */
    public static void reset(Dict d) {
        synchronized (LOCK) {
            File f = file(d);
            if (f != null) f.delete();
            GENERATION.incrementAndGet();
        }
    }

    /** the number of changes (added, changed, removed) */
    public static int changes(Dict d) { return read(d).size(); }

    private static void write(Dict d, Map<String, String> m) throws IOException {
        File f = file(d);
        if (f == null) throw new IOException("overlay not ready");
        if (m.size() > MAX_ENTRIES) throw new IllegalArgumentException("変更が多すぎます（" + MAX_ENTRIES + " 件まで）");
        StringBuilder b = new StringBuilder("# MagiTranslator: changes to the built-in " + d.id + " (+row / -key)\n");
        for (Map.Entry<String, String> e : m.entrySet()) b.append(e.getValue() == null ? "-" + e.getKey() : "+" + e.getValue()).append('\n');
        byte[] data = b.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IllegalArgumentException("変更が多すぎます");
        File dd = f.getParentFile();
        if (!dd.isDirectory() && !dd.mkdirs()) throw new IOException("cannot create the overlay folder");
        if (m.isEmpty()) {
            f.delete();
        } else {
            File tmp = new File(dd, f.getName() + ".tmp");
            try (FileOutputStream fo = new FileOutputStream(tmp); Writer w = new OutputStreamWriter(fo, StandardCharsets.UTF_8)) {
                w.write(b.toString());
                w.flush();
                fo.getFD().sync();
            }
            if (!tmp.renameTo(f)) { tmp.delete(); throw new IOException("cannot store the overlay"); }
        }
        GENERATION.incrementAndGet();
    }

    // ---------------------------------------------------------------- text

    public static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new StringReader(text))) {
            for (String l; (l = r.readLine()) != null; ) out.add(l);
        } catch (IOException ignored) { }
        return out;
    }
}
