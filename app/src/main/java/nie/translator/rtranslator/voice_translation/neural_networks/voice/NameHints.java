package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.DictOverlay;

/**
 * Names (and words) the user registers so that Whisper writes them right: device magi.50, 「古田さん」 came out as
 * フルタ / フルッタ / フルーター / ウルタ. They are given to the decoder as the start of its prompt (Whisper's
 * initial_prompt: the model prefers the spellings it has just "read"), Japanese only. Plain Java, unit-tested.
 */
public final class NameHints {
    private NameHints() {}

    /** preference key (Settings, input) */
    public static final String KEY = "recognitionNameHints";
    /** at most this many tokens of hints (the previous text keeps room: Whisper allows 223 in all) */
    public static final int MAX_TOKENS = 64;

    // The built-in names and words are data (resources jane/name_kanji.tsv, place_kanji.tsv, name_fix.tsv,
    // asr_hint_words.tsv), which the user can change in Settings (DictOverlay); not code.
    //
    // asr_hint_words.tsv, by kind:
    //  care: when a sound could be a care term or another word, Whisper prefers the term it has just read (移乗 not 異常)
    //  place: words of the place the app is used (Nagano), so 安曇野 / 諏訪 / 茅野 are written as such
    //  name: names every phone has from the start (magi.202), after the user's own entries. Kept few (magi.239): in the
    //  prompt Whisper wrote 上條 / 大島 on noise (device 12-10 13:29-14:02), so those are readings in name_kanji.tsv

    /** the setting as the recognizer reads it: the user's entries, then the built-in names (kind "name") not already there */
    public static String withDefaults(String setting) {
        List<String> names = new ArrayList<>();
        for (String e : entries(setting)) names.add(name(e));
        StringBuilder b = new StringBuilder(setting == null ? "" : setting.trim());
        for (String n : rules().names) {
            if (names.contains(n)) continue;
            if (b.length() > 0) b.append('、');
            b.append(n);
        }
        return b.toString();
    }

    /** The registered entries: split at commas, 、, ・, newlines or spaces; empty ones dropped. */
    public static List<String> entries(String setting) {
        List<String> out = new ArrayList<>();
        if (setting == null) return out;
        for (String e : setting.split("[,，、・\\n\\s]+")) {
            String t = e.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** The name of an entry: "古田=フルタ/フルッタ" -> "古田". */
    public static String name(String entry) {
        int eq = entry.indexOf('=') >= 0 ? entry.indexOf('=') : entry.indexOf('＝');
        return eq < 0 ? entry : entry.substring(0, eq).trim();
    }

    /** The prompt text without recent speech: the registered names only (null when none). */
    public static String promptText(String setting) { return promptText(setting, null); }

    /**
     * The prompt text: " 古田さん、山田さん。" (a leading space as Whisper's prompts have), or null when empty.
     * The built-in care and Nagano words are added only when {@code recent} (the last recognized Japanese) holds
     * them: always in the prompt, Whisper wrote them on unrelated speech and noise (device magi.86: 「それよりも前の
     * 姿は」 -> 「褥瘡の前の姿は」, and 「褥瘡、口腔ケア、服薬、長野県」 copied out on background sound 7 times).
     */
    public static String promptText(String setting, String recent) { return promptText(setting, recent, null); }

    /** magi.252: as above, with the dictionary terms (AsrTerms: built-in glossary and the user's dictionaries, as
     *  Parakeet has them) that {@code recent} holds: the same rule as the built-in words, never always on */
    public static String promptText(String setting, String recent, List<String> terms) {
        List<String> e = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (!n.isEmpty() && !e.contains(n)) e.add(n);
        }
        for (String w : builtInWordsIn(recent)) if (!e.contains(w)) e.add(w);
        for (String w : termsIn(recent, terms)) if (!e.contains(w)) e.add(w);
        return e.isEmpty() ? null : " " + String.join("、", e) + "。";
    }

    /** magi.252: at most this many dictionary terms in the prompt (it is capped at MAX_TOKENS, names first) */
    static final int MAX_PROMPT_TERMS = 6;

    /** magi.252: the dictionary terms (2+ characters) that {@code recent} holds, longest first, at most MAX_PROMPT_TERMS */
    public static List<String> termsIn(String recent, List<String> terms) {
        List<String> out = new ArrayList<>();
        if (recent == null || recent.isEmpty() || terms == null) return out;
        List<String> sorted = new ArrayList<>(terms);
        sorted.sort((a, b) -> b.length() - a.length());
        for (String t : sorted) {
            if (out.size() >= MAX_PROMPT_TERMS) break;
            if (t == null || t.length() < 2 || !recent.contains(t)) continue;
            boolean inLonger = false;   //松本 when 松本市 is already in
            for (String o : out) if (o.contains(t)) { inLonger = true; break; }
            if (!inLonger) out.add(t);
        }
        return out;
    }

    /** The built-in care and Nagano words that {@code recent} holds, in the lists' order. */
    public static List<String> builtInWordsIn(String recent) {
        List<String> out = new ArrayList<>();
        if (recent == null || recent.isEmpty()) return out;
        Tables t = rules();
        for (String w : t.careWords) if (recent.contains(w)) out.add(w);
        for (String w : t.placeWords) if (recent.contains(w)) out.add(w);
        return out;
    }

    /** the built-in tables, read again when the user changed one in Settings (DictOverlay) */
    private static final class Tables {
        long generation;
        final List<String> names = new ArrayList<>(), careWords = new ArrayList<>(), placeWords = new ArrayList<>();
        /** the rows of name_kanji.tsv as {kanji, katakana reading} */
        final List<String[]> surnames = new ArrayList<>();
        final Map<String, String> surnameByReading = new HashMap<>(), placeByReading = new HashMap<>();
        /** the kanji of the surnames, longest first, for {@link #sanNe} */
        final List<String> surnameKanji = new ArrayList<>();
        final List<Pattern> fixFrom = new ArrayList<>();
        final List<String> fixTo = new ArrayList<>();
        Pattern surnameKana, placeKana;
    }

    private static volatile Tables tables;

    private static Tables rules() {   // the name PatternDump calls: ICU reads the patterns in CI
        Tables t = tables;
        long g = DictOverlay.generation();
        if (t != null && t.generation == g) return t;
        synchronized (NameHints.class) {
            if (tables == null || tables.generation != g) tables = build(g);
            return tables;
        }
    }

    private static Tables build(long generation) {
        Tables t = new Tables();
        t.generation = generation;
        for (String[] c : rows(DictOverlay.ASR_HINT_WORDS)) {
            String w = c[1].trim();
            List<String> to = c[0].equals("name") ? t.names : c[0].equals("care") ? t.careWords : c[0].equals("place") ? t.placeWords : null;
            if (to != null && !w.isEmpty() && !to.contains(w)) to.add(w);
        }

        // Family names by reading: Whisper writes a name it does not know in kana (コバヤシさん, もろずみさん); before an
        // honorific, a reading here is written with the spelling usual in Nagano.
        // A 2-kana hiragana reading is too often the end of another word (おはらさん, こもりさん): katakana only. So is
        // ながい (長い: ながいさんぽ became 永井さんぽ, desk check magi.235), marked "kata"
        List<String> keys = new ArrayList<>();
        for (String[] c : rows(DictOverlay.NAME_KANJI)) {
            if (!readable(c)) continue;
            t.surnames.add(new String[]{c[1], c[0]});
            if (!t.surnameKanji.contains(c[1])) t.surnameKanji.add(c[1]);
            addReading(c, 3, t.surnameByReading, keys);
        }
        t.surnameKanji.sort((a, b) -> b.length() - a.length());
        keys.sort((a, b) -> b.length() - a.length());   //longest first: ハラダ before ハラ
        //not inside a longer katakana word (ナカムラタさん stays); a hiragana name may follow a particle (と, の)
        t.surnameKana = Pattern.compile("(?<![\\p{InKatakana}ー])(" + alternatives(keys)
                + ")(?=さん|さま|様(?![子々])|くん|君|ちゃん|先生|氏|主任)");   //様子 / 様々 are no honorific (落ち着かない様子); magi.239: 主任 (上條主任)

        // Nagano place names by reading, written in kanji when Whisper gives kana.
        // Short hiragana readings are also common words (うえだから, ならいに, さかきを): katakana only, except those marked "hira"
        keys = new ArrayList<>();
        for (String[] c : rows(DictOverlay.PLACE_KANJI)) if (readable(c)) addReading(c, 4, t.placeByReading, keys);
        keys.sort((a, b) -> b.length() - a.length());   //longest first: ミナミミノワ before ミノワ
        //katakana: a whole katakana word only; hiragana: not followed by more hiragana of a longer word is not
        //decidable, so hiragana places only before a particle-like boundary (の, に, で, へ, から, まで, 市, 町, 村)
        List<String> kata = new ArrayList<>(), hira = new ArrayList<>();
        for (String k : keys) (k.charAt(0) >= 'ァ' ? kata : hira).add(k);
        t.placeKana = Pattern.compile("(?<![\\p{InKatakana}ー])(" + alternatives(kata) + ")(?![\\p{InKatakana}ーっ])"   //サクっと, 時間たつのが
                + "|(?<![\\p{InHiragana}])(?<!時間|年)(" + alternatives(hira) + ")(?=の|に|で|へ|から|まで|は|が|を|と|市|町|村|駅|県|$)");

        // Names Whisper writes as other words, fixed without any setting: 糸さん (伊藤さん), そりゃさん (征矢さん)
        for (String[] c : rows(DictOverlay.NAME_FIX)) {
            if (c[0].isEmpty()) continue;
            try {
                Pattern p = Pattern.compile(c[0]);
                t.fixFrom.add(p);
                t.fixTo.add(c[1]);
            } catch (RuntimeException ignored) { }   //a bad line is skipped, the others still apply
        }
        return t;
    }

    /** the rows of a built-in table with the user's changes, each with its three columns (missing ones empty) */
    private static List<String[]> rows(DictOverlay.Dict d) {
        List<String[]> out = new ArrayList<>();
        try (java.io.Reader rd = DictOverlay.open(d.id, NameHints.class.getResourceAsStream("/" + d.path))) {
            if (rd != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(rd);
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] c = line.split("\t", -1);
                    if (c.length >= 2) out.add(new String[]{c[0], c[1], c.length > 2 ? c[2].trim() : ""});
                }
            }
        } catch (java.io.IOException ignored) { }
        return out;
    }

    private static boolean readable(String[] c) { return DictOverlay.katakana(c[0]) && !c[1].isEmpty(); }

    /** a reading in katakana, and in hiragana when it has {@code min} kana or is marked "hira" (never when "kata") */
    private static void addReading(String[] c, int min, Map<String, String> byReading, List<String> keys) {
        byReading.put(c[0], c[1]);
        keys.add(c[0]);
        if (c[2].equals("hira") || (c[0].length() >= min && !c[2].equals("kata"))) {
            String hira = toHiragana(c[0]);
            byReading.put(hira, c[1]);
            keys.add(hira);
        }
    }

    /** the keys as alternatives; when the user removed them all, a character no text has (an empty one matches anywhere) */
    private static String alternatives(List<String> keys) { return keys.isEmpty() ? "\uFFFF" : String.join("|", keys); }

    /** magi.211: the built-in names as {kanji, katakana reading} (NeNames checks them in Nepali answers) */
    public static List<String[]> builtInNames() { return new ArrayList<>(rules().surnames); }

    /** the rows of place_kanji.tsv (with the user's changes) as {kanji, katakana reading} */
    static List<String[]> builtInPlaces() {
        List<String[]> out = new ArrayList<>();
        for (String[] c : rows(DictOverlay.PLACE_KANJI)) if (readable(c)) out.add(new String[]{c[1], c[0]});
        return out;
    }

    private static String toHiragana(String katakana) {
        StringBuilder b = new StringBuilder();
        for (char c : katakana.toCharArray()) b.append(c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c);
        return b.toString();
    }

    public static String builtInFix(String text) {
        if (text == null) return null;
        Tables t = rules();
        text = replaceReadings(t.placeKana, t.placeByReading, text);
        for (int i = 0; i < t.fixFrom.size(); i++) {
            try { text = t.fixFrom.get(i).matcher(text).replaceAll(t.fixTo.get(i)); }
            catch (RuntimeException ignored) { }   //a replacement with a group the pattern lacks ($2): the text as it was
        }
        text = replaceReadings(t.surnameKana, t.surnameByReading, text);
        //magi.197: a built-in name with a long vowel or small tsu added (フルターさん, both recognizers on 12-08 07:19,
        //left as it was): the reading without them, katakana of 3+ letters, before an honorific only
        java.util.regex.Matcher st = STRETCHED_KANA.matcher(text);
        StringBuilder out2 = new StringBuilder();
        while (st.find()) {
            String key = stretchless(st.group(1));
            String kanji = key.length() >= 3 && !key.equals(st.group(1)) ? t.surnameByReading.get(key) : null;
            st.appendReplacement(out2, java.util.regex.Matcher.quoteReplacement(kanji != null ? kanji : st.group(1)));
        }
        st.appendTail(out2);
        return sanNe(out2.toString(), t.surnameKanji);
    }

    /** every reading {@code p} finds (its first or second group) written as in {@code byReading} */
    private static String replaceReadings(Pattern p, Map<String, String> byReading, String text) {
        java.util.regex.Matcher m = p.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String k = m.group(1) != null ? m.group(1) : m.group(2);
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(byReading.get(k)));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static final java.util.regex.Pattern STRETCHED_KANA = java.util.regex.Pattern.compile(
            "(?<![\\p{InKatakana}ー])([\\p{InKatakana}ー]{3,8})(?=さん|さま|様(?![子々])|くん|君|ちゃん|先生|氏)");

    /**
     * "中島さんね、お待たせ" came out as 中島産年をお待たせ (device magi.91): after a known name, 産年 / 産ね (+ a stray を)
     * is さんね. 産年 is not a word after a name, so nothing else is changed.
     */
    static String sanNe(String text, java.util.List<String> names) {
        if (text == null || !text.contains("産") || names.isEmpty()) return text;
        StringBuilder alt = new StringBuilder();
        for (String n : names) {
            if (n.isEmpty()) continue;
            if (alt.length() > 0) alt.append('|');
            alt.append(java.util.regex.Pattern.quote(n));
        }
        if (alt.length() == 0) return text;
        return java.util.regex.Pattern.compile("(" + alt + ")産(?:年|ね)(?:を(?=お)|[、,，])?")
                .matcher(text).replaceAll("$1さんね、");
    }

    private static final java.util.regex.Pattern HONORIFIC_AFTER = java.util.regex.Pattern.compile("さん|さま|様|くん|君|ちゃん|先生|氏");
    private static final java.util.regex.Pattern HONORIFIC_END = java.util.regex.Pattern.compile("(さん|さま|様|くん|君|ちゃん|先生|氏)$");

    /**
     * The misheard forms the user listed after "=" ("古田=フルタ/フルッタ/ウルタ", separated by / or ／) written as the
     * name; longer forms first, so フルッタ is not left as フ + ルッタ. Text without them is returned unchanged.
     */
    public static String fix(String text, String setting) {
        return nie.translator.rtranslator.jane.MagiText.pick("name", () -> fixJava(text, setting), text, setting == null ? "" : setting);
    }

    private static String fixJava(String text, String setting) {
        text = builtInFix(text);
        if (text == null || setting == null || setting.isEmpty()) return text;
        List<String> userNames = new ArrayList<>();
        for (String entry : entries(setting)) { String n = name(entry); if (!n.isEmpty()) userNames.add(n); }
        userNames.sort((a, b) -> b.length() - a.length());
        text = sanNe(text, userNames);
        List<String[]> pairs = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (n.isEmpty() || n.length() == entry.length()) continue;
            for (String v : entry.substring(entry.indexOf(n) + n.length()).replaceFirst("^\\s*[=＝]", "").split("[/／]")) {
                v = v.trim();
                if (v.isEmpty() || v.equals(n)) continue;
                //"大月=お薬さん": the form is a common word, so it is given with its honorific, which stays
                java.util.regex.Matcher h = HONORIFIC_END.matcher(v);
                pairs.add(new String[]{v, h.find() && !n.endsWith(h.group()) ? n + h.group() : n});
            }
        }
        if (pairs.isEmpty()) return text;
        pairs.sort((a, b) -> b[0].length() - a[0].length());
        StringBuilder out = new StringBuilder();
        int i = 0;
        outer:
        while (i < text.length()) {
            for (String[] p : pairs) {
                if (text.startsWith(p[0], i) && wholeWord(text, i, i + p[0].length()) && !everydayKana(text, i + p[0].length(), p)) { out.append(p[1]); i += p[0].length(); continue outer; }
            }
            //a kana form of 3+ letters also matches with other voicing (いどう for イトウ, すすき for スズキ):
            //Whisper often mishears voicing, so the registered reading need not list every variant
            for (String[] p : pairs) {
                int n = p[0].length();
                if (n < 3 || i + n > text.length() || !allKana(p[0]) || !allKana(text.substring(i, i + n))) continue;
                //only before an honorific: がどう / かどう are no names (自分がどうしたいか -> 加藤, phrases.tsv)
                if (!HONORIFIC_AFTER.matcher(text).region(i + n, text.length()).lookingAt()) continue;
                if (unvoiced(text.substring(i, i + n)).equals(unvoiced(p[0])) && wholeWord(text, i, i + n)) {
                    out.append(p[1]); i += n; continue outer;
                }
            }
            //a long vowel or small tsu Whisper adds or drops (フルター for フルタ, device magi.137 13:22): the same
            //reading without them, still only before an honorific
            for (String[] p : pairs) {
                int n = p[0].length();
                if (n < 3 || !allKana(p[0])) continue;
                String key = unvoiced(stretchless(p[0]));
                if (key.length() < 2) continue;   //magi.214: a name of long-vowel marks only left an empty key (it matched ーー)
                for (int m = Math.max(2, n - 1); m <= n + 2 && i + m <= text.length(); m++) {
                    String s = text.substring(i, i + m);
                    if (!allKana(s) || !HONORIFIC_AFTER.matcher(text).region(i + m, text.length()).lookingAt()) continue;
                    if (unvoiced(stretchless(s)).equals(key) && wholeWord(text, i, i + m)) {
                        out.append(p[1]); i += m; continue outer;
                    }
                }
            }
            out.append(text.charAt(i++));
        }
        return out.toString();
    }

    /**
     * A heard form is replaced only as a word of its own: not inside a longer katakana word (フルタ in
     * フルタイム) and, in hiragana, not after more hiragana (ふるた in かふるたい), as the built-in place names.
     */
    static boolean wholeWord(String text, int from, int to) {
        char first = text.charAt(from), last = text.charAt(to - 1);
        char before = from > 0 ? text.charAt(from - 1) : ' ', after = to < text.length() ? text.charAt(to) : ' ';
        if (katakana(first) && katakana(before)) return false;
        if (katakana(last) && katakana(after)) return false;
        return !(hiragana(first) && hiragana(before));
    }

    private static final java.util.regex.Pattern WORD_ENDS = java.util.regex.Pattern.compile("[^ぁ-ゖー]|に|は|を|が|の|で|へ|と|から|まで|も|や|って|だ");

    /**
     * Whether the kana form {@code p[0]} of a name in kanji, ending at {@code to}, may be an everyday word: of two letters
     * (ゴミ for 五味), or in hiragana the beginning of a longer word (はな in はなして). Not before an honorific.
     */
    private static boolean everydayKana(String text, int to, String[] p) {
        if (!allKana(p[0]) || !p[1].codePoints().allMatch(Character::isIdeographic)
                || HONORIFIC_AFTER.matcher(text).region(to, text.length()).lookingAt()) return false;
        return p[0].length() <= 2
                || hiragana(p[0].charAt(p[0].length() - 1)) && to < text.length() && !WORD_ENDS.matcher(text).region(to, text.length()).lookingAt();
    }

    /** without long-vowel marks and small tsu (フルター -> フルタ, ふるった -> ふるた) */
    static String stretchless(String s) { return s.replaceAll("[ーッっ]", ""); }

    private static boolean allKana(String s) {
        for (int k = 0; k < s.length(); k++) if (!katakana(s.charAt(k)) && !hiragana(s.charAt(k))) return false;
        return true;
    }

    /** hiragana without voicing marks: イドウ / いどう / いとう -> いとう */
    static String unvoiced(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c >= '\u30A1' && c <= '\u30F6') c = (char) (c - 0x60);
            String d = java.text.Normalizer.normalize(String.valueOf(c), java.text.Normalizer.Form.NFD);
            b.append(d.charAt(0));
        }
        return b.toString();
    }

    private static boolean katakana(char c) { return (c >= '\u30A1' && c <= '\u30FA') || c == '\u30FC'; }

    private static boolean hiragana(char c) { return c >= '\u3041' && c <= '\u3096'; }

    /** hints first, then the previous text of the recording (either may be null); null when both are. */
    public static int[] join(int[] hints, int[] previous) {
        if (hints != null && hints.length > MAX_TOKENS) hints = java.util.Arrays.copyOf(hints, MAX_TOKENS);
        int h = hints == null ? 0 : hints.length, p = previous == null ? 0 : previous.length;
        if (h + p == 0) return null;
        int[] a = new int[h + p];
        if (h > 0) System.arraycopy(hints, 0, a, 0, h);
        if (p > 0) System.arraycopy(previous, 0, a, h, p);
        return a;
    }
}
