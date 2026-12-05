package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;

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

    /**
     * Built-in words of the place the app is used (Nagano) after the user's names: Whisper prefers the spellings its
     * prompt holds, so 安曇野 / 諏訪 / 茅野 are written as such. Kept short (the user's names come first and the
     * tokens are capped at MAX_TOKENS).
     */
    static final String[] NAGANO_PROMPT_WORDS = {"長野県", "松本", "安曇野", "諏訪", "伊那", "佐久", "茅野", "上田", "飯田", "小諸"};

    /**
     * Care words first among the built-in ones (the app is used in a care home): when a sound could be a care term
     * or another word, Whisper prefers the term it has just read (移乗 not 異常, 排泄 not 排出, 臥床 not 我将).
     */
    static final String[] CARE_PROMPT_WORDS = {"利用者さん", "介護", "移乗", "排泄", "食事介助", "入浴", "臥床", "体位変換", "褥瘡", "口腔ケア", "服薬"};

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
    public static String promptText(String setting, String recent) {
        List<String> e = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (!n.isEmpty() && !e.contains(n)) e.add(n);
        }
        for (String w : builtInWordsIn(recent)) if (!e.contains(w)) e.add(w);
        return e.isEmpty() ? null : " " + String.join("、", e) + "。";
    }

    /** The built-in care and Nagano words that {@code recent} holds, in the lists' order. */
    public static List<String> builtInWordsIn(String recent) {
        List<String> out = new ArrayList<>();
        if (recent == null || recent.isEmpty()) return out;
        for (String w : CARE_PROMPT_WORDS) if (recent.contains(w)) out.add(w);
        for (String w : NAGANO_PROMPT_WORDS) if (recent.contains(w)) out.add(w);
        return out;
    }

    /**
     * The misheard forms the user listed after "=" ("古田=フルタ/フルッタ/ウルタ", separated by / or ／) written as the
     * name; longer forms first, so フルッタ is not left as フ + ルッタ. Text without them is returned unchanged.
     */
    /**
     * Names Whisper writes as a common word, fixed without any setting: 伊藤さん came out as 糸さん (device, Nagano: 糸
     * as a family name is very rare there). Only before an honorific, and not after another kanji (毛糸, 釣り糸 stay).
     */
    private static final java.util.regex.Pattern BUILT_IN_ITO =
            java.util.regex.Pattern.compile("(?<!\\p{IsHan})糸(?=さん|さま|様|くん|君|ちゃん|先生|氏)");

    /**
     * Common family names in Nagano (where the app is used) by their reading: Whisper writes a name it does not know
     * in kana (コバヤシさん, もろずみさん); before an honorific, a reading here is written with the spelling usual in
     * Nagano. Readings with two usual spellings (かみじょう: 上条 / 上條) are not here.
     */
    private static final String[] NAGANO = {
            "コバヤシ", "小林",
            "タナカ", "田中",
            "ナカムラ", "中村",
            "マルヤマ", "丸山",
            "ミヤザワ", "宮沢",
            "コイケ", "小池",
            "シミズ", "清水",
            "イトウ", "伊藤",
            "タケウチ", "竹内",
            "ヤマザキ", "山崎",
            "サトウ", "佐藤",
            "キタザワ", "北沢",
            "タキザワ", "滝沢",
            "カラサワ", "唐沢",
            "ヤナギサワ", "柳沢",
            "シオザワ", "塩沢",
            "ミヤシタ", "宮下",
            "タカハシ", "高橋",
            "ワタナベ", "渡辺",
            "スズキ", "鈴木",
            "ナカジマ", "中島",
            "ツチヤ", "土屋",
            "ミヤサカ", "宮坂",
            "モモセ", "百瀬",
            "アカハネ", "赤羽",
            "フルハタ", "降旗",
            "モロズミ", "両角",
            "ヤジマ", "矢島",
            "オギワラ", "荻原",
            "クボタ", "窪田",
            "ヨシザワ", "吉沢",
            "フジサワ", "藤沢",
            "ニシザワ", "西沢",
            "ミヤジマ", "宮島",
            "コマツ", "小松",
            "イチカワ", "市川",
            "ハギワラ", "萩原",
            "ヤマモト", "山本",
            "ヤマグチ", "山口",
            "マツザワ", "松沢",
            //more Nagano names (4+ kana, or 3 kana unlikely at the end of a longer hiragana word)
            "ウエハラ", "上原",
            "イマイ", "今井",
            "ミヤハラ", "宮原",
            "クマガイ", "熊谷",
            "フジモリ", "藤森",
            "ウシヤマ", "牛山",
            "カスガ", "春日",
            "シノハラ", "篠原",
            "カネコ", "金子",
            "ミヤイリ", "宮入",
            "ヒラバヤシ", "平林",
            "タケイ", "武居",
            "フルタ", "古田",
            "オオツキ", "大月"};
    private static final java.util.Map<String, String> NAGANO_BY_READING = new java.util.HashMap<>();
    private static final java.util.regex.Pattern NAGANO_KANA;
    static {
        StringBuilder alt = new StringBuilder();
        for (int i = 0; i < NAGANO.length; i += 2) {
            String kata = NAGANO[i], hira = toHiragana(kata);
            NAGANO_BY_READING.put(kata, NAGANO[i + 1]);
            NAGANO_BY_READING.put(hira, NAGANO[i + 1]);
            if (alt.length() > 0) alt.append('|');
            alt.append(kata).append('|').append(hira);
        }
        //not inside a longer katakana word (ナカムラタさん stays); a hiragana name may follow a particle (と, の)
        NAGANO_KANA = java.util.regex.Pattern.compile("(?<![\\p{InKatakana}ー])(" + alt
                + ")(?=さん|さま|様|くん|君|ちゃん|先生|氏)");
    }

    private static String toHiragana(String katakana) {
        StringBuilder b = new StringBuilder();
        for (char c : katakana.toCharArray()) b.append(c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c);
        return b.toString();
    }

    /** Nagano place names by reading (3+ kana, one usual spelling): written in kanji when Whisper gives kana. */
    private static final String[] NAGANO_PLACES = {
            "ナガノケン", "長野県",
            "マツモト", "松本",
            "アズミノ", "安曇野",
            "シモスワ", "下諏訪",
            "カミスワ", "上諏訪",
            "コマガネ", "駒ヶ根",
            "シオジリ", "塩尻",
            "オカヤ", "岡谷",
            "イイヤマ", "飯山",
            "スザカ", "須坂",
            "オオマチ", "大町",
            "ハクバ", "白馬",
            "カルイザワ", "軽井沢",
            "チクマ", "千曲",
            "トウミ", "東御",
            "ヤツガタケ", "八ヶ岳",
            "ノザワオンセン", "野沢温泉",
            "キソダニ", "木曽谷",
            "タテシナ", "蓼科",
            "ウツクシガハラ", "美ヶ原",
            "カミコウチ", "上高地",
            "ゼンコウジ", "善光寺",
            "ミノワ", "箕輪",
            "タツノ", "辰野",
            "ミナミミノワ", "南箕輪",
            "ナカノ", "中野",
            "コモロ", "小諸",
            "オブセ", "小布施",
            "ヤマノウチ", "山ノ内",
            "ミヨタ", "御代田",
            "タカトオ", "高遠",
            "アゲマツ", "上松",
            "ナギソ", "南木曽",
            "ハラムラ", "原村",
            "フジミ", "富士見"};
    private static final java.util.Map<String, String> PLACE_BY_READING = new java.util.HashMap<>();
    private static final java.util.regex.Pattern PLACE_KANA;
    static {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < NAGANO_PLACES.length; i += 2) {
            String kata = NAGANO_PLACES[i], hira = toHiragana(kata);
            PLACE_BY_READING.put(kata, NAGANO_PLACES[i + 1]);
            PLACE_BY_READING.put(hira, NAGANO_PLACES[i + 1]);
            keys.add(kata);
            keys.add(hira);
        }
        keys.sort((a, b) -> b.length() - a.length());   //longest first: ミナミミノワ before ミノワ
        //katakana: a whole katakana word only; hiragana: not followed by more hiragana of a longer word is not
        //decidable, so hiragana places only before a particle-like boundary (の, に, で, へ, から, まで, 市, 町, 村)
        StringBuilder kata = new StringBuilder(), hira = new StringBuilder();
        for (String k : keys) {
            StringBuilder b = k.charAt(0) >= 'ァ' ? kata : hira;
            if (b.length() > 0) b.append('|');
            b.append(k);
        }
        PLACE_KANA = java.util.regex.Pattern.compile("(?<![\\p{InKatakana}ー])(" + kata + ")(?![\\p{InKatakana}ー])"
                + "|(?<![\\p{InHiragana}])(" + hira + ")(?=の|に|で|へ|から|まで|は|が|を|と|市|町|村|駅|県|$)");
    }

    public static String builtInFix(String text) {
        if (text == null) return null;
        java.util.regex.Matcher pm = PLACE_KANA.matcher(text);
        StringBuilder po = new StringBuilder();
        while (pm.find()) pm.appendReplacement(po, PLACE_BY_READING.get(pm.group(1) != null ? pm.group(1) : pm.group(2)));
        pm.appendTail(po);
        text = po.toString();
        text = BUILT_IN_ITO.matcher(text).replaceAll("伊藤");
        java.util.regex.Matcher m = NAGANO_KANA.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, NAGANO_BY_READING.get(m.group(1)));
        m.appendTail(out);
        return out.toString();
    }

    public static String fix(String text, String setting) {
        text = builtInFix(text);
        if (text == null || setting == null || setting.isEmpty()) return text;
        List<String[]> pairs = new ArrayList<>();
        for (String entry : entries(setting)) {
            String n = name(entry);
            if (n.isEmpty() || n.length() == entry.length()) continue;
            for (String v : entry.substring(entry.indexOf(n) + n.length()).replaceFirst("^\\s*[=＝]", "").split("[/／]")) {
                v = v.trim();
                if (!v.isEmpty() && !v.equals(n)) pairs.add(new String[]{v, n});
            }
        }
        if (pairs.isEmpty()) return text;
        pairs.sort((a, b) -> b[0].length() - a[0].length());
        StringBuilder out = new StringBuilder();
        int i = 0;
        outer:
        while (i < text.length()) {
            for (String[] p : pairs) {
                if (text.startsWith(p[0], i) && wholeWord(text, i, i + p[0].length())) { out.append(p[1]); i += p[0].length(); continue outer; }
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
