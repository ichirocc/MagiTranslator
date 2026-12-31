package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Settings "names" (recognitionNameHints, "古田=フルタ/フルッタ") for Gemini Nano ja<->vi (magi.165): Whisper reads
 * them, Nano did not, and HY-MT wrote 古田 as Furuya (device magi.162). A registered name found in the sentence is
 * given to Nano with its romaji (the reading after "=", Hepburn without long marks, as Vietnamese staff write
 * Japanese names), and the answer must keep it, or HY-MT translates. Entries without a kana reading are skipped
 * (kanji cannot be read safely). Plain Java, unit-tested (NanoViNamesTest).
 */
public final class NanoViNames {
    private NanoViNames() {}

    /** One registered name: the written name (古田) and its romaji (Furuta). */
    public static final class Name {
        public final String ja, romaji;
        Name(String ja, String romaji) { this.ja = ja; this.romaji = romaji; }
    }

    /** The names with a usable reading; at most 32. */
    public static List<Name> names(String setting) {
        List<Name> out = new ArrayList<>();
        for (String entry : NameHints.entries(setting)) {
            String ja = NameHints.name(entry);
            int eq = Math.max(entry.indexOf('='), entry.indexOf('＝'));
            String reading = eq < 0 ? ja : entry.substring(eq + 1).split("[/／]")[0].trim();   //magi.212: the full-width ／ too (as NameHints)
            String r = romaji(reading);
            if (ja.isEmpty() || r == null || r.length() < 2) continue;
            out.add(new Name(ja, r));
            if (out.size() >= 32) break;
        }
        return out;
    }

    /** The names in this sentence: ja->vi by the written name, vi->ja by the romaji (a whole word, any case/accents). */
    public static List<Name> found(String text, String setting, boolean jaVi) {
        List<Name> out = new ArrayList<>();
        if (text == null || setting == null || setting.isEmpty()) return out;
        String plain = jaVi ? text : fold(text);
        for (Name n : names(setting)) {
            boolean hit = jaVi ? text.contains(n.ja) : containsWord(plain, fold(n.romaji));
            if (hit) out.add(n);
        }
        return out;
    }

    /** The prompt line: "名前: 古田=Furuta、伊藤=Ito\n" (vi->ja: "Furuta=古田"), empty when none. */
    public static String promptLine(List<Name> names, boolean jaVi) {
        if (names.isEmpty()) return "";
        StringBuilder b = new StringBuilder("名前: ");
        for (int i = 0; i < names.size(); i++) {
            Name n = names.get(i);
            if (i > 0) b.append('、');
            b.append(jaVi ? n.ja + "=" + n.romaji : n.romaji + "=" + n.ja);
        }
        return b.append('\n').toString();
    }

    /** null when every name is kept, else "name_missing" (no name: the log may not show conversation text) */
    public static String missing(List<Name> names, String answer, boolean jaVi) {
        String plain = fold(answer);
        for (Name n : names) {
            boolean kept = jaVi ? containsWord(plain, fold(n.romaji)) : answer.contains(n.ja);
            if (!kept) return "name_missing";
        }
        return null;
    }

    /**
     * magi.207 (Ken, 12-08): common Vietnamese family and given names, places, dishes and festivals as Japanese writes
     * them, with their Vietnamese spelling. Found in a sentence they go to Nano as hints (the 名前 line), not checked
     * in the answer (only the user's registered names are). Vietnamese spellings by Claude (UNVERIFIED).
     */
    static final String[][] BUILT_IN_VI = {
            // family names
            {"グエン", "Nguyễn"}, {"チャン", "Trần"}, {"ファム", "Phạm"}, {"ホアン", "Hoàng"}, {"フイン", "Huỳnh"}, {"ファン", "Phan"},
            {"ヴー", "Vũ"}, {"ブイ", "Bùi"}, {"ドー", "Đỗ"}, {"ゴー", "Ngô"}, {"ズオン", "Dương"}, {"ダン", "Đặng"},
            // given names
            {"アイン", "Anh"}, {"リン", "Linh"}, {"トゥアン", "Tuấn"}, {"フオン", "Hương"}, {"ミン", "Minh"}, {"フン", "Hùng"},
            {"ズン", "Dũng"}, {"タオ", "Thảo"}, {"ホア", "Hoa"}, {"トゥイ", "Thúy"}, {"ゴック", "Ngọc"}, {"ヒエウ", "Hiếu"},
            {"クアン", "Quang"}, {"ティエン", "Tiến"},
            // places
            {"ハノイ", "Hà Nội"}, {"ホーチミン", "Hồ Chí Minh"}, {"ダナン", "Đà Nẵng"}, {"ハイフォン", "Hải Phòng"}, {"カントー", "Cần Thơ"},
            {"フエ", "Huế"}, {"ニャチャン", "Nha Trang"}, {"ハロン", "Hạ Long"}, {"ダラット", "Đà Lạt"}, {"ゲアン", "Nghệ An"},
            {"タインホア", "Thanh Hóa"}, {"ナムディン", "Nam Định"}, {"ハイズオン", "Hải Dương"}, {"ビンズオン", "Bình Dương"},
            {"ドンナイ", "Đồng Nai"}, {"クアンニン", "Quảng Ninh"}, {"バクニン", "Bắc Ninh"}, {"フーコック", "Phú Quốc"}, {"メコン", "Mê Kông"},
            // dishes and festivals
            {"フォー", "phở"}, {"バインミー", "bánh mì"}, {"ブンチャー", "bún chả"}, {"生春巻き", "gỏi cuốn"}, {"揚げ春巻き", "chả giò"},
            {"バインセオ", "bánh xèo"}, {"コムタム", "cơm tấm"}, {"ブンボーフエ", "bún bò Huế"}, {"ヌクマム", "nước mắm"}, {"チェー", "chè"},
            {"フーティウ", "hủ tiếu"}, {"テト", "Tết"},
    };

    /** magi.207: the built-in Vietnamese terms in this sentence (longest first, a span used once), not the user's names */
    public static List<Name> builtIn(String text, boolean jaVi, List<Name> registered) {
        List<Name> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String[][] sorted = BUILT_IN_VI.clone();
        java.util.Arrays.sort(sorted, (x, y) -> (jaVi ? y[0].length() - x[0].length() : y[1].length() - x[1].length()));
        String work = jaVi ? text : fold(text);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Name r : registered) seen.add(r.ja);
        for (String[] t : sorted) {
            String key = jaVi ? t[0] : fold(t[1]);
            int at = jaVi ? work.indexOf(key) : wordAt(work, key);
            if (at < 0 || !seen.add(t[0])) continue;
            //katakana: a whole katakana word only (グエンさん, not 「リンゴ」 for リン)
            if (jaVi && t[0].charAt(0) >= 'ァ' && t[0].charAt(0) <= 'ヶ') {
                int e = at + key.length();
                boolean left = at == 0 || !isKatakana(work.charAt(at - 1));
                boolean right = e >= work.length() || !isKatakana(work.charAt(e));
                if (!left || !right) { seen.remove(t[0]); continue; }
            }
            out.add(new Name(t[0], t[1]));
            char[] w = work.toCharArray();
            java.util.Arrays.fill(w, at, at + key.length(), '\u0000');
            work = new String(w);
        }
        return out;
    }

    private static boolean isKatakana(char c) { return (c >= 'ァ' && c <= 'ヶ') || c == 'ー'; }

    /** index of [word] as a whole word in [hay], -1 if none */
    private static int wordAt(String hay, String word) {
        int from = 0;
        while (true) {
            int i = hay.indexOf(word, from);
            if (i < 0) return -1;
            int e = i + word.length();
            boolean left = i == 0 || !Character.isLetter(hay.charAt(i - 1));
            boolean right = e >= hay.length() || !Character.isLetter(hay.charAt(e));
            if (left && right) return i;
            from = i + 1;
        }
    }

    static String fold(String s) {
        String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return d.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT);
    }

    static boolean containsWord(String hay, String word) {
        int from = 0;
        while (true) {
            int i = hay.indexOf(word, from);
            if (i < 0) return false;
            int e = i + word.length();
            boolean left = i == 0 || !Character.isLetter(hay.charAt(i - 1));
            boolean right = e >= hay.length() || !Character.isLetter(hay.charAt(e));
            if (left && right) return true;
            from = i + 1;
        }
    }

    private static final String[][] DIGRAPHS = {
            {"きゃ","kya"},{"きゅ","kyu"},{"きょ","kyo"},{"しゃ","sha"},{"しゅ","shu"},{"しょ","sho"},{"ちゃ","cha"},{"ちゅ","chu"},{"ちょ","cho"},
            {"にゃ","nya"},{"にゅ","nyu"},{"にょ","nyo"},{"ひゃ","hya"},{"ひゅ","hyu"},{"ひょ","hyo"},{"みゃ","mya"},{"みゅ","myu"},{"みょ","myo"},
            {"りゃ","rya"},{"りゅ","ryu"},{"りょ","ryo"},{"ぎゃ","gya"},{"ぎゅ","gyu"},{"ぎょ","gyo"},{"じゃ","ja"},{"じゅ","ju"},{"じょ","jo"},
            {"びゃ","bya"},{"びゅ","byu"},{"びょ","byo"},{"ぴゃ","pya"},{"ぴゅ","pyu"},{"ぴょ","pyo"}};
    private static final String KANA = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをんがぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽ";
    private static final String[] ROMA = {"a","i","u","e","o","ka","ki","ku","ke","ko","sa","shi","su","se","so","ta","chi","tsu","te","to",
            "na","ni","nu","ne","no","ha","hi","fu","he","ho","ma","mi","mu","me","mo","ya","yu","yo","ra","ri","ru","re","ro","wa","o","n",
            "ga","gi","gu","ge","go","za","ji","zu","ze","zo","da","ji","zu","de","do","ba","bi","bu","be","bo","pa","pi","pu","pe","po"};

    /** Hepburn without long marks (いとう -> Ito, おおしま -> Oshima), capitalised; null when not all kana. */
    static String romaji(String kana) {
        if (kana == null || kana.isEmpty()) return null;
        StringBuilder h = new StringBuilder();
        for (char c : kana.toCharArray()) h.append(c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c);
        String s = h.toString();
        StringBuilder r = new StringBuilder();
        boolean geminate = false;
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == 'っ') { geminate = true; i++; continue; }
            if (c == 'ー') { i++; continue; }
            String syl = null;
            if (i + 1 < s.length()) for (String[] d : DIGRAPHS) if (s.startsWith(d[0], i)) { syl = d[1]; i += 2; break; }
            if (syl == null) {
                int k = KANA.indexOf(c);
                if (k < 0) return null;
                syl = ROMA[k];
                i++;
                //a long vowel (いとう, ゆうこ, おおしま) is not written; 井上 いのうえ keeps its う (a vowel follows)
                char next = i < s.length() ? s.charAt(i) : 0;
                boolean vowelNext = next != 0 && "あいうえお".indexOf(next) >= 0;
                int len = r.length();
                char prev = len == 0 ? 0 : r.charAt(len - 1);
                if (!vowelNext && ((c == 'う' && (prev == 'o' || prev == 'u')) || (c == 'お' && prev == 'o'))) continue;
            }
            if (geminate) { r.append(syl.startsWith("ch") ? 't' : syl.charAt(0)); geminate = false; }
            r.append(syl);
        }
        String out = r.toString();
        return out.isEmpty() ? null : Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }
}
