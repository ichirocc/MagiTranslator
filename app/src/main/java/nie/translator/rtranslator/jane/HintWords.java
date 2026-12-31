package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ふだんの言葉の用語のヒント。PLaMo が訳せない体・物・人・食べ物などの言葉に、訳を用語として添える（読ませる文は変えない）。
 * 言葉は resources/jane/hint_words.tsv。音声認識の優先語には入れない（terms_extra_ne_ja.tsv と同じ理由: 800 語の枠を取るため）。
 * 用語集と利用者の辞書にある言葉は、そちらを使う。
 */
public final class HintWords {
    private HintWords() {}

    static final int MAX = 8;
    private static final String RESOURCE = "/jane/hint_words.tsv";
    // 今日銀行に行く, 最近息切れが多い: the word before is a time word or an adverb, so 銀行 is a word of its own
    private static final String TIME = "今日|明日|昨日|毎日|今朝|毎朝|今晩|毎晩|昨夜|今夜|午前|午後|先日|今週|先週|来週|毎週|今月|先月|来月|今年|去年|来年|最近|時々|普段|突然|全部|全然|一応|実際|夕方|夜中|深夜|早朝|昼間|日中|当日|翌日|翌朝|週末|平日|時|分|頃|前|後|回|度";
    // 森さん, 桃ちゃん, アリさん: a name, not the wood, the peach or the ant
    private static final String TITLE = "さん|さま|様|氏|君|くん|ちゃん|殿|先生";
    //magi.433: a form all in hiragana is a word of its own only next to a non-hiragana letter or a particle / verb ending
    // (もやしを買った, このやかん, ねんざした), not inside a longer hiragana word (もやしました, ひやかん, しらみつぶし);
    //magi.433 review: also ねんざしました / もやしなら / すねね-style endings (しま しち しそう なら しか ね よ ...)
    // a form with kanji (お尻, 歯ぐき) keeps its kanji as the boundary: すごいお皿 is お皿
    private static final String HIRA = "[\\u3041-\\u309F]";
    private static final String HIRA_BEFORE = "(?:(?<!" + HIRA + ")|(?<=[をがにはでともへやの])|(?<=から|まで|より))";
    private static final String HIRA_AFTER = "(?!" + HIRA + ")|(?=[をがにはでともへやのか]|から|まで|より|など|だ|って|した|して|しま|しな|しち|しそう|です|でし|なら|しか|ばかり|くらい|ぐらい|さえ|こそ|ね|よ)";
    //magi.433: a Vietnamese syllable that is part of a known compound (áo măng tô = coat, măng sét, măng sông) is not the word
    private static final Map<String, String> VI_NOT_BEFORE = new HashMap<>(), VI_NOT_AFTER = new HashMap<>(), NE_NOT_BEFORE = new HashMap<>();
    static {
        VI_NOT_BEFORE.put("măng", "tô|sét|sông");
        for (String f : new String[]{"đi tất", "mang tất", "cởi tất", "tháo tất"}) VI_NOT_BEFORE.put(f, "cả|bật|nhiên|yếu");   // tất cả: all, not socks
        VI_NOT_BEFORE.put("bằng kéo", "nhạc|đàn|vĩ|dài|lưới|xe");   // bằng kéo nhạc: by playing, not with scissors
        // the person in care; người sử dụng thuốc, mọi người sử dụng: those who take it, everyone uses
        VI_NOT_BEFORE.put("người sử dụng", "thuốc|nó|biện pháp|những|chiếc|xe|ma túy|mạng|điện thoại|internet|sản phẩm|phần mềm|ứng dụng|thực hiện|duy nhất");
        for (String f : new String[]{"mang xe lăn đến", "đem xe lăn đến"}) VI_NOT_BEFORE.put(f, "phòng|tầng|khu|sảnh|cửa|nhà|giường");   // to a place: taken there, not brought here
        VI_NOT_AFTER.put("người sử dụng", "mọi|nhiều|triệu|ngàn|nghìn|trăm|tỷ lệ|tỉ lệ|số");
        VI_NOT_BEFORE.put("dịch truyền", "nhiễm");   // an infectious epidemic, not a drip
        VI_NOT_BEFORE.put("vàng da", "cam|bò|trời|đất");   // colours, not jaundice
        VI_NOT_BEFORE.put("lão thị", "trấn|xã|dân");
        VI_NOT_AFTER.put("ướt", "ẩm|mít|khàn|khăn");   // humid, a crybaby, a wet voice, a hand towel
        // found in 189,210 subtitle lines (2026-12-31): freckles, cement, itchy, a house front, diabetes, bewitched, a glass jar,
        // "gave fever medicine", a pocket knife, a leaf spring, an idiom (giận cá chém thớt), detox
        VI_NOT_AFTER.put("nhang", "tàn");
        VI_NOT_AFTER.put("măng", "xi");
        VI_NOT_AFTER.put("ngáy", "ngứa");
        VI_NOT_AFTER.put("tiền nhà", "mặt");
        VI_NOT_BEFORE.put("mắc tiểu", "đường");
        VI_NOT_BEFORE.put("bị phù", "phép|thủy|hiệu");
        VI_NOT_BEFORE.put("bình thủy", "tinh");
        VI_NOT_AFTER.put("hạ sốt rồi", "thuốc");
        VI_NOT_AFTER.put("nhíp", "dao");
        VI_NOT_BEFORE.put("nhíp", "cuộn|xe");
        VI_NOT_AFTER.put("thớt", "chém");
        VI_NOT_AFTER.put("lọc máu", "thanh");
        NE_NOT_BEFORE.put("कामी", "-");   // कामी-इना: a place in Nagano, not the blacksmith
        NE_NOT_BEFORE.put("छुट", "कारा");   // छुटकारा: getting rid of
        for (String f : new String[]{"घण्टी", "घन्टी"}) NE_NOT_BEFORE.put(f, "\\s*थिच");   // to press it: the nurse call
        NE_NOT_BEFORE.put("राउन्ड", "\\s*(?:चरण|मा\\s+सार)");   // the round of a game or of funding
    }
    private static final Pattern HAN = Patterns.of("\\p{IsHan}"), HIRAGANA_WORD = Patterns.of(HIRA + "+"), KATAKANA = Patterns.of("[\\u30A1-\\u30FAー]");

    // 片方 as một chiếc is one of a pair of things (靴, 補聴器). 手は片方しか動きません, 片方しか見えません, 親の片方: a part of the body, a person
    private static final String BODY = "(?:手(?!袋|すり|摺)|足(?!袋)|腕(?!時計)|脚|目(?!薬)|耳(?!栓|当|あて|かけ)|肩|膝|ひざ|肘|ひじ|指(?!輪)|手首|足首|まぶた|頬|胸|乳房|肺|腎臓|股関節|両?親|夫婦|双子)";
    private static final Pattern ONE_THING = Patterns.of("(?:靴|くつ|スリッパ|サンダル|ブーツ|上履き|草履|足袋|手袋|ミトン|補聴器|イヤホン|イヤリング|ピアス|耳栓|サポーター|装具|箸|松葉杖|コンタクト|レンズ)[^。！!？?]*片方"),
            ONE_OF_BODY = Patterns.of(BODY + "[はがもをの]?、?(?:もう|まだ|今は|今)?片方|片方の(?:" + BODY + "|人|方|意見|言い分|話)"),
            ONE_ACTS = Patterns.of("片方(?:しか|だけ|は|が|も)?[^。、！!？?]{0,6}(?:動[かきくけ]|見え|聞こえ|聴こえ|曲が|上が|力が|感覚|しび|痺|痛|腫|いませ|いない|来)"),
            ONLY_ONE = Patterns.of("片方しか(?:あり|な[いくか]|見つか|見当た|残|持|履|はい|つけ|付け|着け|入って|届)");
    private static boolean oneOfThings(String text) {
        if (ONE_OF_BODY.matcher(text).find()) return false;
        return ONE_THING.matcher(text).find() || (text.contains("片方しか") ? ONLY_ONE.matcher(text).find() : !ONE_ACTS.matcher(text).find());
    }

    private static final class Word {
        final String key, target;
        private final String lang, form;
        private volatile Pattern p;   // made when the word is first met: a sentence has a few of the 1,700 words
        Word(String lang, String form, String target) { this.lang = lang; this.form = form; this.key = HintWords.key(lang, form); this.target = target; }
        Matcher in(CharSequence text) {
            Pattern q = p;
            if (q == null) p = q = pattern(lang, form);
            return q.matcher(text);
        }
    }

    private static final class Table {
        final Map<String, List<Word>> words = new HashMap<>();   // "ja>ne": longest first
        long generation;
    }

    private static volatile Table table;   // read again when the user changed the list in Settings (DictOverlay)

    /** {@code terms} and the hints for the everyday words of {@code text}; {@code terms} itself when there is none. */
    public static List<Glossary.Term> add(String src, String tgt, String text, List<Glossary.Term> terms) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.hintWords", "true"))) return terms;
        List<Word> list = words().get(src + ">" + tgt);
        if (list == null) return terms;
        String t = Normalizer.normalize(text, Normalizer.Form.NFC);
        //magi.433: matched on the new tone placement (thuỷ as thủy); same length, so the indexes are those of t
        StringBuilder work = new StringBuilder(src.equals("vi") ? viTone(t) : t);
        String key = key(src, t);
        // a span that is a term already (車椅子) is not read again for a shorter word (椅子)
        //magi.433: found the way the words are matched (Cái nạng = cái nạng), not case-sensitive
        // a term inside a longer word of the table (体温 in 体温計, भटमास in भटमासको टुसा) gives way to that word
        if (terms != null) {
            List<Glossary.Term> kept = new ArrayList<>(terms.size());
            for (Glossary.Term g : terms) {
                String gk = key(src, Normalizer.normalize(g.source, Normalizer.Form.NFC));
                List<int[]> longer = gk.isEmpty() ? Collections.emptyList() : longerWords(list, key, gk, src.equals("vi") ? viTone(t) : t);
                boolean own = longer.isEmpty();
                for (int i = gk.isEmpty() ? -1 : key.indexOf(gk); i >= 0; i = key.indexOf(gk, i + gk.length())) {
                    if (inside(longer, i, i + gk.length())) continue;
                    own = true;
                    blank(work, i, Math.min(work.length(), i + gk.length()));
                }
                if (own) kept.add(g);
            }
            if (kept.size() < terms.size()) terms = kept;
        }
        List<int[]> at = new ArrayList<>();
        List<Glossary.Term> found = new ArrayList<>();
        for (Word w : list) {
            if (!key.contains(w.key)) continue;   // cheap test before the regex
            Matcher m = w.in(work);
            if (!m.find()) continue;
            // 飲まないで、… : "without"; đừng uống is right only for a request (我慢しないで、呼んで is one all the same)
            if (tgt.equals("vi") && w.form.endsWith("ないで") && !w.form.contains("慢し") && !w.form.contains("まんし") && t.startsWith("、", m.end())) continue;
            if (tgt.equals("vi") && (w.form.equals("片方") || w.form.equals("片方しか")) && !oneOfThings(t)) continue;
            at.add(new int[]{m.start(), found.size()});
            String said = t.substring(m.start(), m.end());   //magi.433: as written
            found.add(Glossary.Term.hint(said, tgt.equals("ne") ? NeVerbHint.fit(t, said, w.target) : w.target));
            do blank(work, m.start(), m.end()); while (m.find());
        }
        if (found.isEmpty()) return terms;
        at.sort(Comparator.comparingInt(a -> a[0]));   // in the order of the text
        List<Glossary.Term> out = terms == null ? new ArrayList<>() : new ArrayList<>(terms);
        for (int[] a : at.subList(0, Math.min(MAX, at.size()))) out.add(found.get(a[1]));
        return out;
    }

    /** the places of the table's words that contain the term {@code gk} and are longer than it */
    private static List<int[]> longerWords(List<Word> list, String key, String gk, String text) {
        List<int[]> at = new ArrayList<>();
        for (Word w : list) {
            if (w.key.length() <= gk.length()) break;   // longest first
            if (!w.key.contains(gk) || !key.contains(w.key)) continue;
            for (Matcher m = w.in(text); m.find(); ) at.add(new int[]{m.start(), m.end()});
        }
        return at;
    }

    private static boolean inside(List<int[]> spans, int from, int to) {
        for (int[] s : spans) if (s[0] <= from && to <= s[1] && s[1] - s[0] > to - from) return true;
        return false;
    }

    /** what the cheap test compares: Vietnamese without case, ँ/ं as one (they are interchangeable in nepaliWord) */
    private static String key(String lang, String s) { return lang.equals("vi") ? viTone(s.toLowerCase(Locale.ROOT)) : s.replace('ँ', 'ं'); }

    //magi.433: the old tone placement (hoà, khoẻ, thuỷ) moved to the first vowel (hòa, khỏe, thủy); one char for one, case kept
    private static final String OLD_A = "àáảãạ", OLD_E = "èéẻẽẹ", OLD_Y = "ỳýỷỹỵ", NEW_O = "òóỏõọ", NEW_U = "ùúủũụ";
    static String viTone(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i + 1 < c.length; i++) {
            char v = Character.toLowerCase(c[i]), n = Character.toLowerCase(c[i + 1]);
            int k = v == 'o' ? Math.max(OLD_A.indexOf(n), OLD_E.indexOf(n)) : v == 'u' ? OLD_Y.indexOf(n) : -1;
            if (k < 0) continue;
            char to = (v == 'o' ? NEW_O : NEW_U).charAt(k), plain = v == 'u' ? 'y' : OLD_A.indexOf(n) >= 0 ? 'a' : 'e';
            c[i] = Character.isUpperCase(c[i]) ? Character.toUpperCase(to) : to;
            c[i + 1] = Character.isUpperCase(c[i + 1]) ? Character.toUpperCase(plain) : plain;
        }
        return new String(c);
    }

    private static void blank(StringBuilder b, int from, int to) { for (int i = from; i < to; i++) b.setCharAt(i, '\u0000'); }

    private static Map<String, List<Word>> words() {
        Table old = table;
        long g = DictOverlay.generation();
        if (old != null && old.generation == g) return old.words;
        Table t = new Table();
        t.generation = g;
        try (Reader in = DictOverlay.open(DictOverlay.HINT_WORDS.id, HintWords.class.getResourceAsStream(RESOURCE))) {
            t.words.putAll(read(in));
        } catch (IOException e) {   // the translation goes on without hints
        }
        table = t;
        return t.words;
    }

    private static volatile Map<String, List<Word>> shipped;

    /** {@code hint}, given for {@code text}, is one of the list as it is installed: not of a row the user added or changed in Settings */
    static boolean isShipped(String src, String tgt, String text, Glossary.Term hint) {
        Map<String, List<Word>> all = shipped;
        if (all == null) {
            try (java.io.InputStream in = HintWords.class.getResourceAsStream(RESOURCE)) {
                if (in == null) return false;
                shipped = all = read(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) {
                return false;
            }
        }
        List<Word> list = all.get(src + ">" + tgt);
        if (list == null) return false;
        String key = key(src, hint.source), t = Normalizer.normalize(text, Normalizer.Form.NFC);
        for (Word w : list) {
            if (!hint.target.equals(w.target) && !(tgt.equals("ne") && hint.target.equals(NeVerbHint.fit(t, hint.source, w.target)))) continue;
            if (w.key.equals(key)) return true;
            Matcher m = src.equals("ne") ? w.in(hint.source) : null;   // a stem of the list (ढाँट~) stands for every form of the word
            if (m != null && m.find() && m.start() == 0 && m.end() == hint.source.length()) return true;
        }
        return false;
    }

    /** "ja>ne" and the other ways, longest first */
    private static Map<String, List<Word>> read(Reader in) throws IOException {
        Map<String, Map<String, Word>> w = new HashMap<>();   // way -> spelling -> word
        if (in != null) {
            BufferedReader r = new BufferedReader(in);
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] c = Normalizer.normalize(line, Normalizer.Form.NFC).split("\t", -1);
                if (c.length < 6) continue;
                put(w, "ja>ne", c[0], c[1]);
                put(w, "ja>vi", c[0], c[2]);
                put(w, "ne>ja", c[4], c[3]);
                put(w, "vi>ja", c[5], c[3]);
            }
        }
        Map<String, List<Word>> out = new HashMap<>();
        for (Map.Entry<String, Map<String, Word>> e : w.entrySet()) out.put(e.getKey(), new ArrayList<>(e.getValue().values()));
        for (List<Word> l : out.values()) l.sort(Collections.reverseOrder(Comparator.comparingInt(x -> x.key.length())));
        return out;
    }

    /** a spelling stands once in the list; when a row the user added has it too, that row (read last) is used */
    private static void put(Map<String, Map<String, Word>> w, String way, String forms, String target) {
        if (forms.equals("-") || target.equals("-")) return;
        String lang = way.substring(0, 2);
        for (String f : forms.split("\\|")) if (!f.isEmpty()) w.computeIfAbsent(way, k -> new LinkedHashMap<>()).put(f, new Word(lang, f, target));
    }

    /** The word on its own: 椅子 not in 車椅子, スイカ not in スイカズラ, 桃 not in 桃さん, đùi not in a longer word. */
    static Pattern pattern(String lang, String form) {
        if (lang.equals("ne")) {
            String not = NE_NOT_BEFORE.get(form);
            return not == null ? Glossary.nepaliWord(form) : Patterns.of(Glossary.nepaliWord(form).pattern() + "(?!" + not + ")");
        }
        String q = Pattern.quote(form);
        if (lang.equals("vi")) {
            String not = VI_NOT_BEFORE.get(form.toLowerCase(Locale.ROOT)), prev = VI_NOT_AFTER.get(form.toLowerCase(Locale.ROOT));
            String after = not == null ? "" : "(?!\\s+(?:" + not + ")(?![\\p{L}\\p{M}]))", before = prev == null ? "" : "(?<!(?<![\\p{L}\\p{M}])(?:" + prev + ")\\s)";
            return Patterns.of("(?<![\\p{L}\\p{M}])" + before + Pattern.quote(viTone(form)) + "(?![\\p{L}\\p{M}])" + after, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
        String first = form.substring(0, 1), last = form.substring(form.length() - 1);
        String before = HAN.matcher(first).matches() ? "(?:(?<!\\p{IsHan})|(?<=" + TIME + "))" : KATAKANA.matcher(first).matches() ? "(?<![\\u30A1-\\u30FA・ー])" : HIRAGANA_WORD.matcher(form).matches() ? HIRA_BEFORE : "";
        String after = HAN.matcher(form).matches() ? "(?!\\p{IsHan}|" + TITLE + ")" : HAN.matcher(last).matches() ? "(?!\\p{IsHan})" : KATAKANA.matcher(last).matches() ? "(?![\\u30A1-\\u30FA・ー]|" + TITLE + ")" : HIRAGANA_WORD.matcher(form).matches() ? "(?:" + HIRA_AFTER + ")" : "";
        // 飲まないで(ください) asks not to; 飲まないで寝た is "without drinking", so is 飲まないで、待っていて (NeVerbHint gives नपिईकन)
        if (form.endsWith("ないで")) after = "(?:ください|下さい|(?=ね|よ|[、。！!」]|$))";
        // ひげを(そる) ends with its particle; a long word is no part of another one, whatever stands beside it (伴うけいれん, 長くしゃっくり, 知らないおじさん)
        else if (HIRAGANA_WORD.matcher(form).matches() && (form.length() > 3 || form.endsWith("を"))) after = "";
        if (HIRAGANA_WORD.matcher(form).matches() && form.length() > 3) before = "";
        if (form.endsWith("曲がらない")) after = "(?!よう)";   // 膝が曲がらないように支える: so that it does not bend, not that it cannot
        return Patterns.of(before + q + after);
    }
}
