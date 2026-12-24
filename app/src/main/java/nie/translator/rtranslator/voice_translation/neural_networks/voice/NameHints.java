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

    /**
     * magi.202: names of the facility every phone has from the start (Ken, 12-08: 「デフォルトの名前ヒントに入れる」):
     * device 12-08 16:32, 「上條主任とビクラムくん」 came out as 「カミジョウス・ビクラム」 with no name registered.
     * Added after the user's own entries (theirs come first in the prompt and win over a same name).
     */
    //magi.239 (Ken, 12-10: 「上條と大島は辞書などに移す」): in the prompt Whisper wrote them on noise (「大島 山崎駅」,
    //「「大島」の中で、大島」, device 12-10 13:29-14:02), and each such part was recognised a second time (0.9 s). They are
    //built-in readings now (カミジョウ / オオシマ before an honorific -> 上條 / 大島), as the Nagano surnames
    public static final String[] DEFAULT_NAMES = {"ビクラム"};

    /** the setting as the recognizer reads it: the user's entries, then {@link #DEFAULT_NAMES} not already there */
    public static String withDefaults(String setting) {
        List<String> names = new ArrayList<>();
        for (String e : entries(setting)) names.add(name(e));
        StringBuilder b = new StringBuilder(setting == null ? "" : setting.trim());
        for (String n : DEFAULT_NAMES) {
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

    /** 征矢 (そや, common in 上伊那) heard as そりゃ before an honorific (device magi.91: そりゃさん): not a word there */
    private static final java.util.regex.Pattern BUILT_IN_SOYA =
            java.util.regex.Pattern.compile("(?<![\\p{InHiragana}\\p{IsHan}])(そりゃ|ソリャ|ソヤ|そや)"
                    //right before an honorific, or before a given name + 様 (そりゃしげ子様; not お客様)
                    + "(?=さん|さま|様|くん|君|ちゃん|先生|氏|(?!お|ご)[\\p{InHiragana}\\p{IsHan}]{1,4}(?:様|さま))");

    /** 征矢さん heard as さやさや at the start of a sentence (device magi.98: さやさや横に動いていきますよ) */
    private static final java.util.regex.Pattern BUILT_IN_SOYA_SAYA =
            java.util.regex.Pattern.compile("(?<=^|[。、！？!?\\s])(さやさや|そやそや)(?=[、,]?\\p{IsHan})");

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
            "モロズミ", "両角", "ムカイヤマ", "向山",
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
            "オザワ", "小沢",
            "ナカザワ", "中沢",
            "ミサワ", "三沢",
            "イケダ", "池田",
            "ハラ", "原",
            "ハヤシ", "林",
            "オオタ", "太田",
            "タケダ", "武田",
            "イデ", "井出",
            "アルガ", "有賀",
            "ゴミ", "五味",
            "オグチ", "小口",
            "ミヤタ", "宮田",
            "ウエノ", "上野",
            "キノシタ", "木下",
            "アオキ", "青木",
            "イシカワ", "石川",
            "オガワ", "小川",
            "ナカヤマ", "中山",
            "マキノ", "牧野",
            "ヨコヤマ", "横山",
            "クマイ", "熊井",
            "コダイラ", "小平",
            "クルミザワ", "胡桃沢",
            "イチノセ", "一ノ瀬",
            "ソヤ", "征矢",
            "ネバシ", "根橋",
            "クラシナ", "倉科",
            "ミヤオ", "宮尾",
            "コシハラ", "腰原",
            "シオハラ", "塩原",
            "カサハラ", "笠原",
            "セキ", "関",
            "ホリウチ", "堀内",
            "カナイ", "金井",
            "ヨダ", "依田",
            "イグチ", "井口",
            "ウスダ", "臼田",
            "ササキ", "佐々木",
            "クロイワ", "黒岩",
            "ワカバヤシ", "若林",
            "クリバヤシ", "栗林",
            "コミヤマ", "小宮山",
            "ミヤザキ", "宮崎",
            "ヤマギシ", "山岸",
            "ヤナギハラ", "柳原",
            "ソネハラ", "曽根原",
            "ヒグチ", "樋口",
            "シラトリ", "白鳥",
            "アサカワ", "浅川",
            "シモダイラ", "下平",
            "タケムラ", "竹村",
            "ミヤガワ", "宮川",
            "アカヌマ", "赤沼",
            "スガヌマ", "菅沼",
            "トドロキ", "等々力",
            "カタギリ", "片桐",
            "キタハラ", "北原",
            "オアナ", "小穴",
            "ハラダ", "原田",
            "ヤザキ", "矢崎",
            "ナトリ", "名取",
            "ハナオカ", "花岡",
            "カラキ", "唐木",
            "イケガミ", "池上",
            "ミヤモト", "宮本",
            "ウチヤマ", "内山",
            "ヤマダ", "山田",
            "ヨシダ", "吉田",
            "カトウ", "加藤",
            "ムラタ", "村田",
            "キムラ", "木村",
            "マツモト", "松本",
            "ナカガワ", "中川",
            "コヤマ", "小山",
            "オオイ", "大井",
            "ミヤサワ", "宮沢",
            "オギハラ", "荻原",
            "ツキオカ", "月岡",
            "ヤマウチ", "山内",
            "ノザワ", "野沢",
            "クボ", "久保",
            "ヒラノ", "平野",
            "ニシムラ", "西村",
            "イノウエ", "井上",
            "マツシマ", "松島",
            "カミヤ", "神谷",
            "ミズノ", "水野",
            "ナカツカ", "中塚",
            "モリ", "森",
            "オバラ", "小原",
            "カワシマ", "川島",
            "ハタ", "畑",
            "コバ", "木場",
            "フルタ", "古田",
            "オオツキ", "大槻",   // magi.459: the user's workplace has 大槻 (approved for the built-in list)
            // magi.117: more common Nagano surnames (one spelling per reading; 伊東/中嶋/澤 share a reading, 武井/河西 have several)
            "カミジョウ", "上條",
            "オオシマ", "大島",   //magi.239: from the default name hints
            "サカイ", "酒井",
            "オオイケ", "大池",
            "ツカダ", "塚田",
            "テラシマ", "寺島",
            "フルカワ", "古川",
            "オサダ", "長田",
            "タカギ", "高木",
            "オオクボ", "大久保",
            "イイジマ", "飯島",
            "ヨコザワ", "横沢",
            "ホソダ", "細田",
            "タカミザワ", "高見沢",
            "ウスイ", "臼井",
            "オグラ", "小椋",
            "オビナタ", "大日方",
            "アライ", "新井",
            "キタノ", "北野",
            "モリヤマ", "森山",
            "イザワ", "伊沢",
            "カニサワ", "蟹沢",
            "コシイシ", "輿石",
            "イガラシ", "五十嵐",
            "コスダ", "小須田",
            "サカタ", "坂田",
            "タカヤマ", "高山",
            "ムラマツ", "村松",
            "オノ", "小野",
            "イワサキ", "岩崎",
            "シモムラ", "下村",
            "ノグチ", "野口",
            "ハヤシベ", "林部",
            "マスダ", "増田",
            "ハマ", "浜",
            "ホリ", "堀",
            "フセ", "布施",
            "ニキ", "二木",
            //magi.235: Nagano surnames of the dictionary file (12-10), one reading and one spelling only
            "ミツイ", "三井",
            "ミウラ", "三浦",
            "クラタ", "倉田",
            "ヤギ", "八木",
            "ナイトウ", "内藤",
            "カツヤマ", "勝山",
            "キタムラ", "北村",
            "チバ", "千葉",
            "ハンダ", "半田",
            "ワダ", "和田",
            "ツカハラ", "塚原",
            "オカムラ", "岡村",
            "オカダ", "岡田",
            "シマダ", "島田",
            "カワカミ", "川上",
            "トクタケ", "徳武",
            "シガ", "志賀",
            "ハットリ", "服部",
            "モチヅキ", "望月",
            "スギヤマ", "杉山",
            "ムラカミ", "村上",
            "マツダ", "松田",
            "ヤナギダイラ", "柳平",
            "サクライ", "桜井",
            "ヨコタ", "横田",
            "ハシヅメ", "橋爪",
            "タケイ", "武井",
            "ナガイ", "永井",
            "カサイ", "河西",
            "ユザワ", "湯沢",
            "マチダ", "町田",
            "ホソカワ", "細川",
            "ハニュウダ", "羽生田",
            "トオヤマ", "遠山",
            "ハセガワ", "長谷川",
            "セキグチ", "関口",
            "スドウ", "須藤",
            "イイヅカ", "飯塚",
            "ツルタ", "鶴田",
    };
    private static final java.util.Map<String, String> NAGANO_BY_READING = new java.util.HashMap<>();

    /** magi.211: the built-in names as {kanji, katakana reading} (NeNames checks them in Nepali answers) */
    static java.util.List<String[]> builtInNames() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < NAGANO.length; i += 2) out.add(new String[]{NAGANO[i + 1], NAGANO[i]});
        return out;
    }
    /** built-in surnames whose hiragana reading is a common word before さん (ながいさんぽ): matched in katakana only */
    private static final java.util.Set<String> HIRAGANA_COMMON_WORDS = new java.util.HashSet<>(java.util.Arrays.asList("ナガイ"));
    private static final java.util.regex.Pattern NAGANO_KANA;
    static {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < NAGANO.length; i += 2) {
            String kata = NAGANO[i], hira = toHiragana(kata);
            NAGANO_BY_READING.put(kata, NAGANO[i + 1]);
            keys.add(kata);
            //a 2-kana hiragana reading is too often the end of another word (おはらさん, こもりさん): katakana only
            //desk check magi.235: ながい is also 長い (ながいさんぽ = 長い散歩 became 永井さんぽ): katakana only
            if (kata.length() >= 3 && !HIRAGANA_COMMON_WORDS.contains(kata)) {
                NAGANO_BY_READING.put(hira, NAGANO[i + 1]);
                keys.add(hira);
            }
        }
        keys.sort((a, b) -> b.length() - a.length());   //longest first: ハラダ before ハラ
        String alt = String.join("|", keys);
        //not inside a longer katakana word (ナカムラタさん stays); a hiragana name may follow a particle (と, の)
        NAGANO_KANA = java.util.regex.Pattern.compile("(?<![\\p{InKatakana}ー])(" + alt
                + ")(?=さん|さま|様(?![子々])|くん|君|ちゃん|先生|氏|主任)");   //様子 / 様々 are no honorific (落ち着かない様子); magi.239: 主任 (上條主任)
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
            "タツノ", "辰野", "イナトミ", "伊那富",
            "ミナミミノワ", "南箕輪",
            "ナガノ", "長野",
            "ウエダ", "上田",
            "イイダ", "飯田",
            "チノ", "茅野",
            "スワ", "諏訪",
            "イナ", "伊那",
            "サク", "佐久",
            "キソ", "木曽",
            "サクホ", "佐久穂",
            "ナガワ", "長和",
            "ヤマガタムラ", "山形村",
            "マツカワ", "松川",
            "タカモリ", "高森",
            "アチ", "阿智",
            "ネバ", "根羽",
            "ヒラヤ", "平谷",
            "ウルギ", "売木",
            "ヤスオカ", "泰阜",
            "トヨオカ", "豊丘",
            "オオシカ", "大鹿",
            "オオクワ", "大桑",
            "キソフクシマ", "木曽福島",
            "ナライ", "奈良井",
            "ツマゴ", "妻籠",
            "マゴメ", "馬籠",
            "オタリ", "小谷",
            "タカヤマムラ", "高山村",
            "シナノマチ", "信濃町",
            "イイツナ", "飯綱",
            "サカキ", "坂城",
            "スワコ", "諏訪湖",
            "キリガミネ", "霧ヶ峰",
            "ノベヤマ", "野辺山",
            "ホタカ", "穂高",
            "トヨシナ", "豊科",
            "アカシナ", "明科",
            "ホリガネ", "堀金",
            "シガコウゲン", "志賀高原",
            "トガクシ", "戸隠",
            "キジマダイラ", "木島平",
            "サカエムラ", "栄村",
            "ベッショオンセン", "別所温泉",
            "アサマヤマ", "浅間山",
            "チクマガワ", "千曲川",
            "テンリュウガワ", "天竜川",
            "サイガワ", "犀川",
            "ノリクラ", "乗鞍",
            "シオダ", "塩田",
            "サナダ", "真田",
            "カミイナ", "上伊那",
            "シモイナ", "下伊那",
            "キタアルプス", "北アルプス",
            "ハクバムラ", "白馬村",
            "ミノワマチ", "箕輪町",
            "ナガノシ", "長野市",
            "マツモトシ", "松本市",
            "ウエダシ", "上田市",
            "イイダシ", "飯田市",
            "スワシ", "諏訪市",
            "イナシ", "伊那市",
            "サクシ", "佐久市",
            "チノシ", "茅野市",
            "アヅミノ", "安曇野",
            "ナカノシ", "中野市",
            "ヤマノウチマチ", "山ノ内町",
            "ナカノ", "中野",
            "コモロ", "小諸",
            "オブセ", "小布施",
            "ヤマノウチ", "山ノ内",
            "ミヨタ", "御代田",
            "タカトオ", "高遠",
            "アゲマツ", "上松",
            "ナギソ", "南木曽",
            "ハラムラ", "原村",
            "フジミ", "富士見",
            // magi.207 (Ken, 12-08: 「長野県の地名はすべて」): all 77 municipalities (19 cities, 23 towns, 35 villages);
            // readings that are also a common word or another place (タテシナ 蓼科/立科, キソ 木曽/木祖, タカギ 高木/喬木,
            // アサヒ, オガワ, カワカミ, アオキ, ナカガワ) only with 町 / 村 / 市
            "オカヤシ", "岡谷市",
            "スザカシ", "須坂市",
            "コモロシ", "小諸市",
            "コマガネシ", "駒ヶ根市",
            "オオマチシ", "大町市",
            "イイヤマシ", "飯山市",
            "シオジリシ", "塩尻市",
            "チクマシ", "千曲市",
            "トウミシ", "東御市",
            "アズミノシ", "安曇野市",
            "コウミ", "小海",
            "コウミマチ", "小海町",
            "サクホマチ", "佐久穂町",
            "カルイザワマチ", "軽井沢町",
            "ミヨタマチ", "御代田町",
            "タテシナマチ", "立科町",
            "ナガワマチ", "長和町",
            "シモスワマチ", "下諏訪町",
            "フジミマチ", "富士見町",
            "タツノマチ", "辰野町",
            "イイジマ", "飯島",
            "イイジママチ", "飯島町",
            "マツカワマチ", "松川町",
            "タカモリマチ", "高森町",
            "アナン", "阿南",
            "アナンチョウ", "阿南町",
            "キソマチ", "木曽町",
            "アゲマツマチ", "上松町",
            "ナギソマチ", "南木曽町",
            "イケダマチ", "池田町",
            "サカキマチ", "坂城町",
            "オブセマチ", "小布施町",
            "イイツナマチ", "飯綱町",
            "カワカミムラ", "川上村",
            "ミナミマキ", "南牧",
            "ミナミマキムラ", "南牧村",
            "ミナミアイキ", "南相木",
            "ミナミアイキムラ", "南相木村",
            "キタアイキ", "北相木",
            "キタアイキムラ", "北相木村",
            "アオキムラ", "青木村",
            "ミナミミノワムラ", "南箕輪村",
            "ナカガワムラ", "中川村",
            "ミヤダ", "宮田",
            "ミヤダムラ", "宮田村",
            "アチムラ", "阿智村",
            "ヒラヤムラ", "平谷村",
            "ネバムラ", "根羽村",
            "シモジョウムラ", "下條村",
            "ウルギムラ", "売木村",
            "テンリュウムラ", "天龍村",
            "ヤスオカムラ", "泰阜村",
            "タカギムラ", "喬木村",
            "トヨオカムラ", "豊丘村",
            "オオシカムラ", "大鹿村",
            "キソムラ", "木祖村",
            "オウタキ", "王滝",
            "オウタキムラ", "王滝村",
            "オオクワムラ", "大桑村",
            "オミムラ", "麻績村",
            "イクサカ", "生坂",
            "イクサカムラ", "生坂村",
            "アサヒムラ", "朝日村",
            "チクホク", "筑北",
            "チクホクムラ", "筑北村",
            "マツカワムラ", "松川村",
            "オタリムラ", "小谷村",
            "キジマダイラムラ", "木島平村",
            "ノザワオンセンムラ", "野沢温泉村",
            "オガワムラ", "小川村"};
    /** 3-kana places whose hiragana is not a common word, so also written as kanji from hiragana */
    private static final java.util.Set<String> HIRAGANA_SHORT_PLACES = new java.util.HashSet<>(java.util.Arrays.asList(
            "オカヤ", "スザカ", "ハクバ", "チクマ", "トウミ", "ミノワ", "タツノ", "コモロ", "オブセ", "ミヨタ", "ナカノ"));
    private static final java.util.Map<String, String> PLACE_BY_READING = new java.util.HashMap<>();
    private static final java.util.regex.Pattern PLACE_KANA;
    static {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < NAGANO_PLACES.length; i += 2) {
            String kata = NAGANO_PLACES[i], hira = toHiragana(kata);
            PLACE_BY_READING.put(kata, NAGANO_PLACES[i + 1]);
            keys.add(kata);
            //short hiragana readings are also common words (うえだから, ならいに, さかきを): katakana only
            if (kata.length() >= 4 || HIRAGANA_SHORT_PLACES.contains(kata)) {
                PLACE_BY_READING.put(hira, NAGANO_PLACES[i + 1]);
                keys.add(hira);
            }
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
        text = BUILT_IN_SOYA.matcher(text).replaceAll("征矢");
        text = BUILT_IN_SOYA_SAYA.matcher(text).replaceAll("征矢さん");
        java.util.regex.Matcher m = NAGANO_KANA.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, NAGANO_BY_READING.get(m.group(1)));
        m.appendTail(out);
        //magi.197: a built-in name with a long vowel or small tsu added (フルターさん, both recognizers on 12-08 07:19,
        //left as it was): the reading without them, katakana of 3+ letters, before an honorific only
        java.util.regex.Matcher st = STRETCHED_KANA.matcher(out.toString());
        StringBuilder out2 = new StringBuilder();
        while (st.find()) {
            String key = stretchless(st.group(1));
            String kanji = key.length() >= 3 && !key.equals(st.group(1)) ? NAGANO_BY_READING.get(key) : null;
            st.appendReplacement(out2, java.util.regex.Matcher.quoteReplacement(kanji != null ? kanji : st.group(1)));
        }
        st.appendTail(out2);
        return sanNe(out2.toString(), NAGANO_KANJI);
    }

    private static final java.util.regex.Pattern STRETCHED_KANA = java.util.regex.Pattern.compile(
            "(?<![\\p{InKatakana}ー])([\\p{InKatakana}ー]{3,8})(?=さん|さま|様(?![子々])|くん|君|ちゃん|先生|氏)");

    /** the kanji of the built-in names, longest first, for {@link #sanNe} */
    private static final java.util.List<String> NAGANO_KANJI = new java.util.ArrayList<>();
    static {
        for (int i = 1; i < NAGANO.length; i += 2) if (!NAGANO_KANJI.contains(NAGANO[i])) NAGANO_KANJI.add(NAGANO[i]);
        NAGANO_KANJI.sort((a, b) -> b.length() - a.length());
    }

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

    public static String fix(String text, String setting) {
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
                if (text.startsWith(p[0], i) && wholeWord(text, i, i + p[0].length())) { out.append(p[1]); i += p[0].length(); continue outer; }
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
