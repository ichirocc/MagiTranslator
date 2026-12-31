package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The user's own word table (用語集): one row per word or short set phrase of the facility, read in every direction
 * (ja -> ne, ja -> vi, ne -> ja, vi -> ja) and, by its Japanese column, by the Japanese speech recognition.
 * <pre>
 *   #!jane my-words
 *   japanese&lt;TAB&gt;reading in kana (may be empty)&lt;TAB&gt;nepali (may be empty)&lt;TAB&gt;vietnamese (may be empty)
 * </pre>
 * A row found in the text is given to the model as a hint, and wins over every built-in hint for the same words
 * ({@link #first}). A text that is nothing but a row is answered with its translation as written, without a model
 * ({@link #whole}). {@link #missing} says which chosen words a finished translation does not have; the screen then marks it.
 * The rows are the user's data: only counts are logged. -Djane.userGlossary=false (setting userGlossary) turns it off.
 */
public final class UserGlossary {
    private UserGlossary() {}

    public static final String KEY = "userGlossary";
    public static final String HEADER = "#!jane my-words";
    /** rows whose Japanese the recognizer favours first, at the head of its list. Provisional: the speech side measures how many it bears */
    public static final int ASR_ROWS = 100;

    public static final class Row {
        public final String ja, reading, ne, vi;
        public Row(String ja, String reading, String ne, String vi) {
            this.ja = ja; this.reading = reading; this.ne = ne; this.vi = vi;
        }
        String of(String lang) { return "ja".equals(lang) ? ja : "ne".equals(lang) ? ne : "vi".equals(lang) ? vi : ""; }
    }

    private static volatile List<Row> rows = Collections.emptyList();
    private static volatile String stamp = "";

    public static boolean enabled() { return Boolean.parseBoolean(System.getProperty("jane.userGlossary", "true")); }

    /** the rows in use, none while it is off */
    public static List<Row> rows() { return enabled() ? rows : Collections.<Row>emptyList(); }

    static void set(List<Row> r) {
        rows = Collections.unmodifiableList(new ArrayList<>(r));
        List<String> ja = new ArrayList<>();
        for (Row x : r) ja.add(x.ja);
        LatinCase.set("my-words", ja);
    }

    /** the state of the table {@code of}, for MagiTerms: its rows are given to the Rust once */
    private static final class Given {
        final List<Row> of;
        final MagiTerms.Stamp stamp = new MagiTerms.Stamp();
        Given(List<Row> of) { this.of = of; }
    }
    private static volatile Given given = new Given(rows);

    private static synchronized MagiTerms.Stamp stampOf(List<Row> all) {
        Given g = given;
        if (g.of != all) given = g = new Given(all);
        return g.stamp;
    }

    /** the user's rows given to the Rust: their stamp, "" when there is none */
    static String given() {
        List<Row> all = rows();
        return all.isEmpty() ? "" : MagiTerms.give("given_my_words", stampOf(all), () -> lines(all));
    }

    private static String lines(List<Row> all) {
        StringBuilder b = new StringBuilder();
        for (Row r : all) b.append('\n').append(r.ja).append('\t').append(r.reading).append('\t').append(r.ne).append('\t').append(r.vi);
        return b.toString();
    }

    /** {@link MagiText#pickOrNull} for a rule that reads the table {@code all} */
    private static String pick(String kind, List<Row> all, MagiText.Rule jv, String... fields) {
        if (MagiText.mode() == MagiText.OFF) return jv.run();
        String[] a = new String[fields.length + 1];
        a[0] = MagiTerms.give("given_my_words", stampOf(all), () -> lines(all));
        System.arraycopy(fields, 0, a, 1, fields.length);
        return MagiText.pickOrNull(kind, jv, a);
    }

    /** Reads the table again when its file changed (a cheap check, before every translation). @return whether it was read again */
    public static synchronized boolean refresh(File dir) {
        File f = new File(dir, UserDictionary.Kind.MY_WORDS.fileName);
        String now = f.isFile() ? f.lastModified() + ":" + f.length() : "none";
        if (now.equals(stamp)) return false;
        List<Row> read = new ArrayList<>();
        if (f.isFile() && f.length() <= UserDictionary.MAX_BYTES) {
            try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                read = parse(r);
            } catch (IOException e) {
                read = new ArrayList<>();
            }
        }
        set(read);
        stamp = now;
        return true;
    }

    /** The rows of a table; lines that are no row are skipped, a second row for the same Japanese too. */
    public static List<Row> parse(Reader reader) throws IOException {
        List<Row> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        BufferedReader br = new BufferedReader(reader);
        String line;
        while ((line = br.readLine()) != null && out.size() < UserDictionary.MAX_ENTRIES) {
            Row r = row(line);
            if (r != null && seen.add(r.ja)) out.add(r);
        }
        return out;
    }

    /** One line as a row, null when it is none: Japanese and at least one of reading, Nepali and Vietnamese, each in its own script. */
    public static Row row(String line) {
        if (line == null || line.trim().isEmpty() || line.startsWith("#") || line.startsWith("\uFEFF#")) return null;
        String[] c = line.split("\t", -1);
        if (c.length < 2 || c.length > 4) return null;
        String[] f = {"", "", "", ""};
        for (int i = 0; i < c.length; i++) {
            f[i] = Normalizer.normalize(c[i], Normalizer.Form.NFC).trim().replaceAll("[ \\u3000]+", " ");
            if (f[i].length() > UserDictionary.MAX_FIELD_CHARS) return null;
            for (int k = 0; k < f[i].length(); k++) if (Character.isISOControl(f[i].charAt(k))) return null;
        }
        if (f[0].isEmpty() || (f[1] + f[2] + f[3]).isEmpty()) return null;
        // swapped columns
        if (UserDictionary.hasDevanagari(f[0]) || UserDictionary.hasDevanagari(f[3]) || (!f[2].isEmpty() && !UserDictionary.hasDevanagari(f[2]))
                || kana(f[3]) || !f[1].matches("[\\u3040-\\u30FF ]*")) return null;
        return new Row(f[0], f[1], f[2], f[3]);
    }

    private static boolean kana(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= '\u3040' && s.charAt(i) <= '\u30FF') return true;
        return false;
    }

    /** The whole table written to {@code dir} (the screen that adds, changes and deletes rows): a temp file first. */
    public static synchronized void save(File dir, List<Row> table) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Row r : table) {
            Row clean = row(r.ja + "\t" + r.reading + "\t" + r.ne + "\t" + r.vi);
            if (clean == null) throw new IllegalArgumentException("not a row of the word table");
            sb.append(clean.ja).append('\t').append(clean.reading).append('\t').append(clean.ne).append('\t').append(clean.vi).append('\n');
        }
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir.getName());
        File dst = new File(dir, UserDictionary.Kind.MY_WORDS.fileName), tmp = new File(dir, dst.getName() + ".tmp");
        try (FileOutputStream fo = new FileOutputStream(tmp)) {
            fo.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            fo.getFD().sync();
        }
        if (!tmp.renameTo(dst)) { tmp.delete(); throw new IOException("cannot store the word table"); }
        stamp = "";   // two saves within the file system's clock tick
    }

    /** What adding a table to the stored one does: rows of a new word go to the end, a word already there keeps its row. */
    public static final class Merge {
        public final List<Row> table;
        public final int added, same;
        /** the Japanese of words that are there with another reading or translation, in the order of the file */
        public final List<String> differing;
        Merge(List<Row> table, int added, int same, List<String> differing) {
            this.table = Collections.unmodifiableList(table); this.added = added; this.same = same; this.differing = Collections.unmodifiableList(differing);
        }
    }

    public static Merge merge(List<Row> current, List<Row> incoming) {
        List<Row> table = new ArrayList<>(current);
        java.util.Map<String, Row> have = new java.util.HashMap<>();
        for (Row r : current) have.put(r.ja, r);
        List<String> differing = new ArrayList<>();
        int added = 0, same = 0;
        for (Row r : incoming) {
            Row old = have.get(r.ja);
            if (old == null) {
                if (table.size() >= UserDictionary.MAX_ENTRIES) break;
                table.add(r); have.put(r.ja, r); added++;
            } else if (old.reading.equals(r.reading) && old.ne.equals(r.ne) && old.vi.equals(r.vi)) same++;
            else differing.add(r.ja);
        }
        return new Merge(table, added, same, differing);
    }

    /** Adds the rows of a table file to the stored table ({@link #merge}): the import that keeps the words already there. */
    public static synchronized Merge add(File dir, Reader file) throws IOException {
        Merge m = merge(stored(dir), parse(file));
        if (m.added > 0) save(dir, m.table);
        return m;
    }

    /** The table as stored, also while it is off (for the screen). */
    public static List<Row> stored(File dir) throws IOException {
        File f = new File(dir, UserDictionary.Kind.MY_WORDS.fileName);
        if (!f.isFile()) return new ArrayList<>();
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            return parse(r);
        }
    }

    // ---- one row, for the screen ----

    /** What is wrong with a row as typed (Japanese, reading, Nepali, Vietnamese), in Japanese for the user; null when it is right. */
    public static String problem(String ja, String reading, String ne, String vi) {
        String[] f = {ja, reading, ne, vi};
        String[] names = {"日本語", "読み", "ネパール語", "ベトナム語"};
        for (int i = 0; i < f.length; i++) {
            f[i] = f[i] == null ? "" : f[i].trim();
            if (f[i].length() > UserDictionary.MAX_FIELD_CHARS) return names[i] + "の欄が長すぎます（" + UserDictionary.MAX_FIELD_CHARS + "字まで）";
        }
        if (f[0].isEmpty()) return "日本語の欄を書いてください";
        if ((f[1] + f[2] + f[3]).isEmpty()) return "読み、ネパール語、ベトナム語のどれかを書いてください";
        if (UserDictionary.hasDevanagari(f[0])) return "日本語の欄にネパール語が入っています";
        if (!f[1].matches("[\\u3040-\\u30FF \\u3000]*")) return "読みは、ひらがなかカタカナで書いてください";
        if (!f[2].isEmpty() && !UserDictionary.hasDevanagari(f[2])) return "ネパール語の欄は、ネパール語の文字で書いてください";
        if (UserDictionary.hasDevanagari(f[3]) || kana(f[3])) return "ベトナム語の欄に、ほかの言葉の文字が入っています";
        return f[0].startsWith("#") || row(String.join("\t", f)) == null ? "この内容は保存できません（使えない文字があります）" : null;
    }

    /**
     * Stores one row: in the place of the row whose Japanese is {@code old}, or at the end when {@code old} is null. The table is
     * read again first, so that rows from an import in the meantime stay.
     * @throws IllegalArgumentException with a message for the user, when it is no row or its Japanese is already in another row
     */
    public static synchronized void put(File dir, String old, String ja, String reading, String ne, String vi) throws IOException {
        String wrong = problem(ja, reading, ne, vi);
        if (wrong != null) throw new IllegalArgumentException(wrong);
        Row r = row(String.join("\t", ja, reading == null ? "" : reading, ne == null ? "" : ne, vi == null ? "" : vi));
        List<Row> table = stored(dir);
        int at = -1;
        for (int i = 0; i < table.size(); i++) {
            String other = table.get(i).ja;
            if (other.equals(old)) at = i;
            else if (other.equals(r.ja)) throw new IllegalArgumentException("「" + r.ja + "」はもう用語集にあります。その行を直してください");
        }
        if (at >= 0) table.set(at, r);
        else if (table.size() >= UserDictionary.MAX_ENTRIES) throw new IllegalArgumentException("用語集がいっぱいです");
        else table.add(r);
        save(dir, table);
    }

    /** Takes out the row whose Japanese is {@code ja}. @return whether there was one */
    public static synchronized boolean remove(File dir, String ja) throws IOException {
        List<Row> table = stored(dir);
        boolean gone = table.removeIf(r -> r.ja.equals(ja));
        if (gone) save(dir, table);
        return gone;
    }

    /** The Japanese of the first {@link #ASR_ROWS} rows, for the head of the recognizer's list. */
    public static List<String> japanese() {
        List<String> out = new ArrayList<>();
        for (Row r : rows()) if (out.size() < ASR_ROWS) out.add(r.ja);
        return out;
    }

    /** Word and reading of the rows that have one, a line each, separated by a tab: for the repair by sound of the recognizer. */
    public static String readings() {
        StringBuilder sb = new StringBuilder();
        for (Row r : rows()) if (!r.reading.isEmpty()) sb.append(r.ja).append('\t').append(r.reading.replace(" ", "")).append('\n');
        return sb.toString();
    }

    /** The Japanese of the rows without a reading, for the recognizer's repair of family names (ParakeetJa). */
    public static List<String> withoutReading() {
        List<String> out = new ArrayList<>();
        for (Row r : rows()) if (r.reading.isEmpty()) out.add(r.ja);
        return out;
    }

    // ---- a text ----

    /** Rows of the pair found in {@code text}, longest first; words inside a longer row are not found again. {word as written, chosen translation} */
    private static List<String[]> found(List<Row> all, String src, String tgt, String text) {
        List<String[]> out = new ArrayList<>();
        if (all.isEmpty() || text == null || src == null || tgt == null) return out;
        List<Row> byLength = new ArrayList<>();
        for (Row r : all) if (!r.of(src).isEmpty() && !r.of(tgt).isEmpty()) byLength.add(r);
        byLength.sort((a, b) -> b.of(src).length() - a.of(src).length());
        StringBuilder work = new StringBuilder(Normalizer.normalize(text, Normalizer.Form.NFC));
        for (Row r : byLength) {
            String word = r.of(src);
            int from = -1, to = -1;
            String all1 = work.toString();
            if (src.equals("ne")) {
                Matcher m = Glossary.nepaliWord(word).matcher(all1);
                while (m.find()) { if (from < 0) { from = m.start(); to = m.end(); } blank(work, m.start(), m.end()); }
            } else {
                String hay = src.equals("vi") ? all1.toLowerCase(Locale.ROOT) : all1, needle = src.equals("vi") ? word.toLowerCase(Locale.ROOT) : word;
                for (int i = hay.indexOf(needle); i >= 0; i = hay.indexOf(needle, i + needle.length())) {
                    int end = i + needle.length();
                    if (src.equals("vi") ? letterAt(hay, i - 1) || letterAt(hay, end) : insideWord(hay, needle, i, end)) continue;
                    if (from < 0) { from = i; to = end; }
                    blank(work, i, end);
                }
            }
            if (from >= 0) out.add(new String[]{all1.substring(from, to), r.of(tgt)});
        }
        return out;
    }

    /** One kanji inside a compound (目 in 目標) and katakana inside a longer katakana word (レク in レクサス) are other words. */
    private static boolean insideWord(String t, String word, int start, int end) {
        char first = word.charAt(0), last = word.charAt(word.length() - 1);
        if (word.length() == 1 && kanji(first)) return start > 0 && kanji(t.charAt(start - 1)) || end < t.length() && kanji(t.charAt(end));
        // a short word in hiragana only where a particle or nothing follows: はな is not in はなして, かゆ not in かゆい, たん not in たんす
        if (word.length() <= 3 && word.chars().allMatch(c -> c >= 0x3041 && c <= 0x3096))
            return end < t.length() && hiragana(t.charAt(end)) && !PARTICLE.matcher(t.substring(end)).lookingAt()
                    || start > 0 && hiragana(t.charAt(start - 1)) && "をがはのにでともへやおごなたるいくうんりねよだ".indexOf(t.charAt(start - 1)) < 0;
        return katakana(first) && start > 0 && katakana(t.charAt(start - 1)) || katakana(last) && end < t.length() && katakana(t.charAt(end));
    }

    private static final Pattern PARTICLE = Patterns.of("[をがはのにでともへやだよね]|から|まで|より|なら|か(?![ぁ-ゖ])|さ[んま]|ま[すし]|ませ");
    private static boolean hiragana(char c) { return c >= '\u3041' && c <= '\u3096'; }
    private static boolean kanji(char c) { return c >= '\u4E00' && c <= '\u9FFF'; }
    private static boolean katakana(char c) { return c >= '\u30A1' && c <= '\u30FE' && c != '\u30FB'; }
    private static boolean letterAt(String t, int i) { return i >= 0 && i < t.length() && Character.isLetterOrDigit(t.charAt(i)); }
    private static void blank(StringBuilder b, int from, int to) { for (int i = from; i < to; i++) b.setCharAt(i, '\u0000'); }

    /** {@code terms} with the user's rows of {@code text} in front; hints for the same words, or part of them, are taken out. */
    public static List<Glossary.Term> first(String src, String tgt, String text, List<Glossary.Term> terms) {
        List<Row> all = rows();
        if (all.isEmpty() || text == null || src == null || tgt == null) return terms;
        if (MagiText.mode() == MagiText.OFF) return firstJava(all, src, tgt, text, terms);
        String stamp = MagiTerms.give("given_my_words", stampOf(all), () -> lines(all));
        return MagiTerms.pick("my_first", () -> firstJava(all, src, tgt, text, terms), terms, stamp, src, tgt, text);
    }

    private static List<Glossary.Term> firstJava(List<Row> all, String src, String tgt, String text, List<Glossary.Term> terms) {
        List<String[]> mine = found(all, src, tgt, text);
        if (mine.isEmpty()) return terms;
        List<Glossary.Term> out = new ArrayList<>();
        for (String[] w : mine) out.add(Glossary.Term.hint(w[0], w[1]));
        if (terms != null) outer: for (Glossary.Term t : terms) {
            for (String[] w : mine) if (w[0].contains(t.source) || t.source.contains(w[0])) continue outer;
            out.add(t);
        }
        return out;
    }

    private static final Pattern EDGE = Patterns.of("^[\\s\\u3000]+|[\\s\\u3000。．.!！।、,]+$");

    /** The chosen translation when {@code text} is one row and nothing else (set phrases); a question mark is a difference. Null: not a row. */
    public static String whole(String src, String tgt, String text) {
        List<Row> all = rows();
        if (text == null || src == null || tgt == null || all.isEmpty()) return null;
        return pick("my_whole", all, () -> wholeJava(all, src, tgt, text), src, tgt, text);
    }

    private static String wholeJava(List<Row> all, String src, String tgt, String text) {
        String t = bare(text);
        for (Row r : all) if (!r.of(src).isEmpty() && !r.of(tgt).isEmpty() && bare(r.of(src)).equals(t)) return r.of(tgt);
        return null;
    }

    private static String bare(String s) {
        return EDGE.matcher(Normalizer.normalize(s, Normalizer.Form.NFC)).replaceAll("").toLowerCase(Locale.ROOT).replace('?', '？');
    }

    /**
     * Rows of {@code text} whose chosen translation is not in {@code output}: 0 = all there. Another form of the word counts as
     * there (फेराउने -> फेराउनु, buổi họp gia đình -> họp gia đình): of Nepali words the beginning, of Vietnamese two thirds of the words.
     */
    public static int missing(String src, String tgt, String text, String output) {
        List<Row> all = rows();
        if (output == null || all.isEmpty() || text == null || src == null || tgt == null) return 0;
        return Integer.parseInt(pick("my_missing", all, () -> String.valueOf(missingJava(all, src, tgt, text, output)), src, tgt, text, output));
    }

    private static int missingJava(List<Row> all, String src, String tgt, String text, String output) {
        int n = 0;
        String o = Normalizer.normalize(output, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        for (String[] w : found(all, src, tgt, text)) if (!has(tgt, o, PlamoPrompt.withoutNote(w[1]).toLowerCase(Locale.ROOT))) n++;
        return n;
    }

    private static boolean has(String tgt, String output, String word) {
        if (tgt.equals("ja")) return output.replace(" ", "").contains(word.replace(" ", ""));
        if (output.contains(word) || tgt.equals("ne") && TranslationValidator.containsTermLoose(output, word)) return true;
        String[] parts = word.split(" ");
        String padded = " " + output.replaceAll("[\\p{Punct}।]", " ") + " ";
        int there = 0;
        for (String p : parts) {
            if (tgt.equals("vi") ? padded.contains(" " + p + " ") : padded.contains(" " + (p.length() > 4 ? p.substring(0, p.length() - 2) : p))) there++;
        }
        return tgt.equals("vi") ? there * 3 >= parts.length * 2 : there == parts.length;
    }
}
