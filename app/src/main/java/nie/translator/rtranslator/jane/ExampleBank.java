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
            if (!within || key.contains(pk) || alike) out.add(p);
            if (++taken >= k) break;
        }
        return out;
    }
}
