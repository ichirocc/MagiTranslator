package nie.translator.rtranslator.voice_translation._text_translation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A sentence of a photo that is one of the phrase books but for a few letters lost, or read as letters of their shape
 * (no Android class: tested on the desk). The phrase is offered beside the readings of {@link PhotoFix}, never put in without
 * a tap: 利用者さんを一人にしないで is no misreading of a phrase that says 二人. Of phrases
 * printed small, blurred and misread (259 not used while writing this) 87% were found at 28 dots, 81% at 22, 66% at 18, none
 * wrong; of 6000 sentences read right 9 got an offer.
 */
final class PhotoPhrases {
    private PhotoPhrases() {}

    static final int MAX = 6;
    private static final int SHORTEST = 6, MOST = 3, MOST_LOST = 2;
    private static final String PUNCTUATION = "、,。.！!？?…ー";
    /** letters read for each other (the voiced marks and the small letters are the first to go) */
    private static final String[] SHAPES = {"かがカガ力", "きぎさざちぢらうキギ", "くぐへべぺクグヘベペ<~〜", "けげはばぱほぼぽま", "こごニ二", "しじレ", "すずむ", "せぜ", "そぞ",
            "ただ大", "っつづ", "てで", "とどトド卜", "ひびぴ", "ふぶぷ", "のめぬ", "ょよ", "ゃや", "ゅゆ", "るろ", "わねれ", "あめ", "ぁあ", "いり", "ぃい", "ぉお", "んえ人入", "んへ", "リり",
            "ソンゾリ", "シジツヅッミ", "ウワラフクヴブプ", "ヌスズタ夕ダ", "マアムァ", "コユエ工ゴュェ", "チヂテデナメ千", "ノソ", "ロ口", "ハバパ八", "サザ", "ケゲ", "セゼ", "ヒビピ", "ホボポ", "ャヤ", "ョヨ", "ィイ", "ォオ"};
    /** letters that stand for each other in sentences of another meaning: seen where the other is, the sentence is another one */
    private static final String[] OTHERS = {"前後", "左右", "上下", "内外中", "朝昼夕夜晩", "男女", "有無", "増減", "高低", "開閉", "入出", "多少", "強弱", "父母兄弟姉妹", "春夏秋冬", "寒暑熱冷温",
            "起寝座立", "早遅", "近遠", "大小", "長短", "始終", "先次", "今昨明", "着脱", "手足腕", "目耳鼻口歯", "月火水木金土日", "押引", "胸腹背腰", "茶薬水湯"};
    private static final String FIGURES = "0123456789一二三四五六七八九十百千万半", NOT = "不無未非否禁", STROKES = "一-—|丨", ENDS = "かねよ";

    /** letters as they are compared, and the place of each in the text */
    private static final class Plain {
        final StringBuilder letters = new StringBuilder();
        final List<Integer> at = new ArrayList<>();

        Plain(String s) {
            for (int i = 0; i < s.length(); i++) {
                String one = Normalizer.normalize(s.substring(i, i + 1), Normalizer.Form.NFKC);
                for (int k = 0; k < one.length(); k++) {
                    char c = one.charAt(k);
                    if (c == ' ' || c == '\t' || PUNCTUATION.indexOf(c) >= 0) continue;
                    letters.append(c);
                    at.add(i);
                }
            }
        }
    }

    /** @param phrases the Japanese of the phrase books */
    static List<PhotoFix.Candidate> find(String text, List<String> phrases) {
        List<PhotoFix.Candidate> found = new ArrayList<>();
        List<Plain> books = new ArrayList<>();
        List<String> written = new ArrayList<>();
        Set<String> known = new HashSet<>();
        Map<String, List<Integer>> pairs = new HashMap<>();   //the phrases with these two letters
        for (String p : phrases) {
            Plain plain = new Plain(p);
            String letters = plain.letters.toString();
            if (letters.isEmpty() || !known.add(letters) || letters.length() < SHORTEST) continue;
            Set<String> own = new HashSet<>();
            for (int i = 0; i + 1 < letters.length(); i++)
                if (own.add(letters.substring(i, i + 2))) pairs.computeIfAbsent(letters.substring(i, i + 2), k -> new ArrayList<>()).add(books.size());
            books.add(plain);
            written.add(p);
        }
        int start = 0;
        for (String line : text.split("\n", -1)) {
            int from = TextParts.markEnd(line);
            for (int i = from; i <= line.length() && found.size() < MAX; i++) {
                if (i < line.length() && "。！？!?\t".indexOf(line.charAt(i)) < 0) continue;
                PhotoFix.Candidate c = sentence(line, from, i, start, known, pairs, books, written);
                if (c != null) found.add(c);
                from = i + 1;
            }
            start += line.length() + 1;
        }
        return found;
    }

    private static PhotoFix.Candidate sentence(String line, int from, int to, int at, Set<String> known, Map<String, List<Integer>> pairs, List<Plain> books, List<String> written) {
        Plain read = new Plain(line.substring(from, to));
        String a = read.letters.toString();
        if (a.length() < SHORTEST || known.contains(a)) return null;
        Map<Integer, Integer> shared = new java.util.TreeMap<>();
        Set<String> own = new HashSet<>();
        for (int i = 0; i + 1 < a.length(); i++)
            if (own.add(a.substring(i, i + 2))) for (int b : pairs.getOrDefault(a.substring(i, i + 2), new ArrayList<>())) shared.merge(b, 1, Integer::sum);
        int best = -1, least = MOST + 1;
        boolean several = false;
        for (Map.Entry<Integer, Integer> e : shared.entrySet()) {
            String b = books.get(e.getKey()).letters.toString();
            int longer = Math.max(a.length(), b.length()), most = Math.min(MOST, Math.max(1, longer / 6));
            if (Math.abs(a.length() - b.length()) > most || 2 * e.getValue() < own.size() - 4 * most) continue;
            int d = left(a, b)[0][0];
            if (d > most || d > least) continue;
            several = d == least;
            least = d;
            best = e.getKey();
        }
        if (best < 0 || several) return null;   //two phrases as near: which one is not known
        Plain phrase = books.get(best);
        int[] of = misread(a, phrase.letters.toString());
        if (of == null) return null;
        //from the first letter that differs to the last one, as they are written
        String whole = written.get(best);
        int i = of[0] < a.length() ? read.at.get(of[0]) : read.at.get(a.length() - 1) + 1, k = phrase.at.get(of[1]);
        int iEnd = of[2] == 0 ? i : read.at.get(of[2] - 1) + 1, kEnd = phrase.at.get(of[3] - 1) + 1;
        if (iEnd < i) iEnd = i;
        String before = line.substring(from + i, from + iEnd), after = whole.substring(k, kEnd);
        int left = Math.max(from, from + i - 3), right = Math.min(line.length(), from + iEnd + 3);
        String head = line.substring(left, from + i), tail = line.substring(from + iEnd, right);
        return new PhotoFix.Candidate(at + from + i, before, after, head + before + tail, head + after + tail, false, head.length());
    }

    /** of the letters from each place on, how many are to be changed, lost or put in */
    private static int[][] left(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = a.length(); i >= 0; i--) for (int k = b.length(); k >= 0; k--) {
            if (i == a.length()) d[i][k] = b.length() - k;
            else if (k == b.length()) d[i][k] = a.length() - i;
            else d[i][k] = Math.min(d[i + 1][k + 1] + (a.charAt(i) == b.charAt(k) ? 0 : 1), 1 + Math.min(d[i + 1][k], d[i][k + 1]));
        }
        return d;
    }

    /** What differs can come from the reader's eye: where it begins in {@code a} and {@code b}, and where it ends; null: another sentence. */
    private static int[] misread(String a, String b) {
        int[][] d = left(a, b);
        int[] of = null;
        int lost = 0;
        boolean kanji = false;   //the letter before was a kanji read for another
        for (int i = 0, k = 0; i < a.length() || k < b.length(); ) {
            boolean both = i < a.length() && k < b.length();
            if (both && a.charAt(i) == b.charAt(k) && d[i][k] == d[i + 1][k + 1]) {
                i++;
                k++;
                lost = 0;
                kanji = false;
                continue;
            }
            if (of == null) of = new int[]{i, k, i, k};
            if (both && d[i][k] == 1 + d[i + 1][k + 1]) {
                //施設長 for 看護師 is another person: of two kanji side by side one is read right
                if (!alike(a.charAt(i), b.charAt(k)) || kanji && kanji(a.charAt(i)) || k == b.length() - 1 && ENDS.indexOf(b.charAt(k)) >= 0) return null;
                kanji = kanji(a.charAt(i));
                i++;
                k++;
                lost = 0;
            } else if (k < b.length() && d[i][k] == 1 + d[i][k + 1]) {
                char c = b.charAt(k);
                if (++lost > MOST_LOST || FIGURES.indexOf(c) >= 0 || NOT.indexOf(c) >= 0 || k == b.length() - 1 && ENDS.indexOf(c) >= 0) return null;
                //書いて is not 書かないで, できます not できません: a lost ない is offered by PhotoShapes, from the words left
                if (c == 'な' && k + 1 < b.length() && "いくけ".indexOf(b.charAt(k + 1)) >= 0 || c == 'ん' && k > 0 && b.charAt(k - 1) == 'せ') return null;
                k++;
            } else {
                if (STROKES.indexOf(a.charAt(i)) < 0) return null;
                i++;
            }
            of[2] = i;
            of[3] = k;
        }
        return of == null || of[3] == of[1] ? null : of;   //a stroke too many is no reason to ask
    }

    private static boolean alike(char read, char right) {
        if (read == 'ず' && right == 'す') return false;   //飲まず is what is written: す would lose the "not"
        for (String s : SHAPES) if (s.indexOf(read) >= 0 && s.indexOf(right) >= 0) return true;
        if (!kanji(read) || !kanji(right) || FIGURES.indexOf(read) >= 0 || FIGURES.indexOf(right) >= 0 || NOT.indexOf(read) >= 0 || NOT.indexOf(right) >= 0) return false;
        for (String s : OTHERS) if (s.indexOf(read) >= 0 && s.indexOf(right) >= 0) return false;
        return true;
    }

    private static boolean kanji(char c) {
        return c >= '一' && c <= '龥';
    }
}
