package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Translated example sentences (the phrase books) looked up by similarity: the closest one or two are given
 * to PLaMo as previous turns, so a sentence the phrase book does not hold word for word is still translated
 * with the wording and terms of a close one (retrieval-augmented few-shot, as a translation memory does).
 * <p>
 * Lookup is a character-bigram inverted index scored with the Dice coefficient: no model call, a few
 * microseconds per sentence for thousands of entries. An example identical to the input is never returned
 * (the phrase book answers that one itself).
 */
public final class ExampleBank {
    /** one example: {source, target} in the direction it was added for */
    private final List<String[]> jaNe = new ArrayList<>(), neJa = new ArrayList<>();
    private final Map<String, List<Integer>> jaIndex = new HashMap<>(), neIndex = new HashMap<>();
    private final List<Integer> jaSize = new ArrayList<>(), neSize = new ArrayList<>();

    public int size() { return jaNe.size(); }

    interface Finder { String find(String kind, MagiText.Rule jv, String text, String... fields); }

    /** the phrase book these are the examples of, when they are: {@link #similar} by the Rust (MagiTerms) */
    Finder inRust;

    /** inputs shorter than this (normalised, punctuation removed) get no examples */
    static final int MIN_KEY_CHARS = 8;

    /** from Japanese: how alike the closest example must be when it does not stand in the utterance. At 0.67 one led the model astray
     *  (息をしていない came out as the example's "cannot breathe"); of 31 made-up sentences above 0.70 none was reversed, about half got better */
    static final double NEAR = 0.70;

    /** Adds a pair for both directions, or for one (ja>ne / ne>ja lines of a phrase book). */
    public void add(String ja, String ne, boolean jaToNeOnly, boolean neToJaOnly) {
        if (ja == null || ne == null || ja.trim().isEmpty() || ne.trim().isEmpty()) return;
        inRust = null;
        if (!neToJaOnly) index(jaNe, jaIndex, jaSize, PhraseBook.keyJa(ja), new String[]{ja.trim(), ne.trim()});
        if (!jaToNeOnly) index(neJa, neIndex, neSize, PhraseBook.keyNe(ne), new String[]{ne.trim(), ja.trim()});
    }

    private static void index(List<String[]> list, Map<String, List<Integer>> idx, List<Integer> sizes, String key, String[] pair) {
        Set<String> grams = grams(key);
        if (grams.isEmpty()) return;
        int id = list.size();
        list.add(pair);
        sizes.add(grams.size());
        for (String g : grams) idx.computeIfAbsent(g, x -> new ArrayList<>()).add(id);
    }

    // ----- an example that says something else in the same words -----

    private static final java.util.regex.Pattern NOT = Patterns.of("な(?:い|く(?!な)|か[っろ]|けれ|きゃ)|ません|ず(?!つ)|禁止|だめ|ダメ");
    private static final String[] APART = {"右左", "上下", "前後", "朝昼夕夜晩", "内外", "男女", "高低", "強弱", "多少", "早遅", "開閉", "入出", "増減", "熱冷", "0123456789一二三四五六七八九十半"};

    /**
     * Whether a Japanese example can stand beside a sentence it is much alike: a thing was changed, not what is said of it.
     * 雪を下ろしてから運転してください made "do not drive" into "drive", 飲まなかったとき made "could not" into "did not" (own sentences,
     * 2026-12-31): the negations, sides, times and numbers must be the same, and the letters that differ may not be the ending of a verb.
     */
    static boolean sameSense(String a, String b) {
        if (count(a) != count(b)) return false;
        for (String set : APART) {
            String x = only(a, set), y = only(b, set);
            if (!x.isEmpty() && !y.isEmpty() && !x.equals(y)) return false;
        }
        int from = 0, end = 0, most = Math.min(a.length(), b.length());
        while (from < most && a.charAt(from) == b.charAt(from)) from++;
        while (end < most - from && a.charAt(a.length() - 1 - end) == b.charAt(b.length() - 1 - end)) end++;
        String x = a.substring(from, a.length() - end), y = b.substring(from, b.length() - end);
        return !(x + y).matches("[\\u3041-\\u3096]+") || (x + y).matches("[をがはもにへ]{1,2}");
    }

    private static int count(String s) {
        java.util.regex.Matcher m = NOT.matcher(s);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    private static String only(String s, String set) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (set.indexOf(s.charAt(i)) >= 0) out.append(s.charAt(i));
        return out.toString();
    }

    private static final java.util.regex.Pattern NOT_NE = Patterns.of("(?:दैन|छैन|होइन|एन|हुन्न|ैनन्|इनँ|िनँ|दिन)$");
    private static final String[][] APART_NE = {{"दायाँ", "बायाँ"}, {"अघि", "पछि"}, {"पहिले", "पछि"}, {"बिहान", "बेलुका"}, {"बिहान", "राति"}, {"माथि", "तल"}, {"भित्र", "बाहिर"}};

    /** The same for a Nepali one: खुवाउनुहोस् / नखुवाउनुहोस्, छ / छैन, left / right. */
    static boolean sameSenseNe(String a, String b) {
        Set<String> x = words(a), y = words(b), both = new HashSet<>(x);
        both.retainAll(y);
        x.removeAll(both);
        y.removeAll(both);
        boolean not = false, notY = false;
        for (String w : x) {
            if (y.contains("न" + w) || w.startsWith("न") && y.contains(w.substring(1))) return false;
            not |= NOT_NE.matcher(w).find();
        }
        for (String w : y) notY |= NOT_NE.matcher(w).find();
        if (not != notY) return false;
        for (String[] p : APART_NE) if (x.contains(p[0]) && y.contains(p[1]) || x.contains(p[1]) && y.contains(p[0])) return false;
        return true;
    }

    private static Set<String> words(String ne) {
        Set<String> out = new HashSet<>();
        for (String w : ne.split("[\\s।,.?!]+")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    static Set<String> grams(String key) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i + 2 <= key.length(); i++) out.add(key.substring(i, i + 2));
        if (out.isEmpty() && !key.isEmpty()) out.add(key);
        return out;
    }

    /**
     * Up to {@code k} examples for {@code text} in direction {@code src} ("ja" or "ne"), most similar first,
     * each with a Dice similarity of at least {@code min}; identical sentences are skipped. For "ja" those of the {@code k}
     * that are not a part of {@code text} are left out (switch jane.exampleContains).
     */
    public List<String[]> similar(String text, String src, int k, double min) {
        Finder rust = inRust;
        if (rust == null || MagiText.mode() == MagiText.OFF) return similarJava(text, src, k, min);
        String found = rust.find("examples", () -> {
            StringBuilder b = new StringBuilder();
            for (String[] e : similarJava(text, src, k, min)) b.append(e[0]).append('\t').append(e[1]).append('\n');
            return b.toString();
        }, text, src, String.valueOf(Math.max(0, k)), String.valueOf(min));
        List<String[]> out = new ArrayList<>();
        for (String l : found.split("\n")) if (!l.isEmpty()) out.add(l.split("\t", 2));
        return out;
    }

    private List<String[]> similarJava(String text, String src, int k, double min) {
        boolean ja = "ja".equals(src);
        String key = ja ? PhraseBook.keyJa(text) : PhraseBook.keyNe(text);
        Set<String> q = grams(key);
        // a very short utterance (えっ, どうぞ, はい、そうですよ) shares a bigram or two with unrelated examples, and
        // they led the model astray (えっ came out as अँ, どうぞ as "all right"); the model gets those right alone
        if (key.length() < MIN_KEY_CHARS || k <= 0) return Collections.emptyList();
        List<String[]> list = ja ? jaNe : neJa;
        Map<String, List<Integer>> idx = ja ? jaIndex : neIndex;
        List<Integer> sizes = ja ? jaSize : neSize;
        Map<Integer, Integer> hits = new HashMap<>();
        for (String g : q) {
            List<Integer> ids = idx.get(g);
            if (ids == null || ids.size() > list.size() / 4 + 50) continue;   // a bigram in most entries (です) says nothing
            for (int id : ids) hits.merge(id, 1, Integer::sum);
        }
        List<double[]> scored = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : hits.entrySet()) {
            double dice = 2.0 * e.getValue() / (q.size() + sizes.get(e.getKey()));
            if (dice >= min) scored.add(new double[]{dice, e.getKey()});
        }
        // equally similar ones in book order (the user's lines first): the hits come out of a HashMap, whose
        // order put a later line first when its id hashed to a lower bucket; MPtranslation picks the same ones
        scored.sort((a, b) -> a[0] != b[0] ? Double.compare(b[0], a[0]) : Double.compare(a[1], b[1]));
        // from Japanese only examples that stand in the utterance word for word: one that shares an ending or a word led the model
        // astray (先に手を洗ってから、傷を触ってください came out as "before washing"); it keeps its place, a less similar one in its stead misled it too
        boolean within = ja && Boolean.parseBoolean(System.getProperty("jane.exampleContains", "true"));
        int taken = 0;
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();   //magi.214: the same sentence added twice (phrase book and dictionary) took two places
        for (double[] s : scored) {
            String[] p = list.get((int) s[1]);
            String pk = ja ? PhraseBook.keyJa(p[0]) : PhraseBook.keyNe(p[0]);
            if (pk.equals(key)) continue;   // the input itself
            if (!seen.add(pk)) continue;
            // magi.666: and the closest one when it is very much alike (one word of it changed), its end the same: 飲みますか is not shown 飲みましたか
            boolean alike = taken == 0 && s[0] >= NEAR && pk.endsWith(key.substring(key.length() - 4));
            if (ja ? !within || key.contains(pk) || alike && sameSense(key, pk) : sameSenseNe(text, p[0])) out.add(p);
            if (++taken >= k) break;
        }
        return out;
    }
}
