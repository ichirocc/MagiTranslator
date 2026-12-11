package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * magi.240 (Ken 19:15, the "hotword" idea of the pasted patch): the names in Settings (NameHints) favoured while
 * Parakeet decodes. Parakeet has no prompt (Whisper is given the names in its prompt), so a name is helped inside
 * the greedy decoding instead: each name is cut into the model's own pieces (longest match on vocab.txt) and, at
 * every step, the piece that would continue a name already begun gets {@link #CONTINUE} added to its logit, and the
 * first piece of a name {@link #START}. Only the choice is changed: the score (Recognizer's MIN_SCORE, AsrArbiter)
 * is taken from the logits as the model gave them. Small values on purpose: a name the model hardly heard is not
 * written (the model is sure of its text, a margin of 1-2 logits is a near tie). Plain Java (ParakeetHotwordsTest).
 */
final class ParakeetHotwords {
    static final float START = 1.0f;
    static final float CONTINUE = 2.5f;
    /** names shorter than this (in characters) are not boosted: one character matches everywhere */
    static final int MIN_CHARS = 2;

    private final List<int[]> seqs = new ArrayList<>();
    /** the first piece with the word-start mark (▁古): a name at the start of the text */
    private final List<Integer> altFirst = new ArrayList<>();
    private int[] progress = new int[0];

    /** magi.242 (Ken 19:32, Aqua Voice's dictionary: up to 800 words): care terms (built-in and the user's
     *  dictionaries), at most this many. A term gets only {@link #CONTINUE}, once the model itself has begun it
     *  (褥 -> 瘡): its first piece is never pushed, so a big dictionary cannot put words into speech */
    static final int MAX_TERMS = 800;
    /** partial terms followed at once (a piece shared by many terms) */
    static final int MAX_ACTIVE = 64;

    /** terms by their first piece (and its word-start form) */
    private final Map<Integer, List<int[]>> termsByFirst = new HashMap<>();
    private int termCount = 0;
    /** partial terms: the term and the next piece's index */
    private final List<int[]> activeSeq = new ArrayList<>();
    private final List<Integer> activePos = new ArrayList<>();

    ParakeetHotwords(List<String> names, String[] vocab) {
        this(names, java.util.Collections.emptyList(), vocab);
    }

    ParakeetHotwords(List<String> names, List<String> terms, String[] vocab) {
        Map<String, Integer> ids = new HashMap<>();
        int longest = 1;
        for (int i = 0; i < vocab.length; i++) {
            String v = vocab[i];
            if (v.isEmpty() || v.startsWith("<")) continue;
            ids.putIfAbsent(v, i);
            longest = Math.max(longest, v.length());
        }
        for (String n : names) {
            if (n == null) continue;
            n = n.trim();
            if (n.codePointCount(0, n.length()) < MIN_CHARS) continue;
            int[] s = cut(n, ids, longest);
            if (s == null) continue;
            seqs.add(s);
            //the same name at a word start: its first piece with ▁, when the vocabulary has it
            Integer alt = ids.get("▁" + vocab[s[0]]);
            altFirst.add(alt == null ? -1 : alt);
        }
        progress = new int[seqs.size()];
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String n : names) if (n != null) seen.add(n.trim());   //magi.266: compared with trimmed terms
        for (String t : terms) {
            if (termCount >= MAX_TERMS) break;
            if (t == null) continue;
            t = t.trim();
            if (t.codePointCount(0, t.length()) < MIN_CHARS || !seen.add(t)) continue;
            int[] s = cut(t, ids, longest);
            if (s == null || s.length < 2) continue;   //one piece: nothing to continue
            termsByFirst.computeIfAbsent(s[0], k -> new ArrayList<>()).add(s);
            Integer alt = ids.get("\u2581" + vocab[s[0]]);
            if (alt != null) termsByFirst.computeIfAbsent(alt, k -> new ArrayList<>()).add(s);
            termCount++;
        }
    }

    int terms() { return termCount; }

    /** longest-match cut into vocabulary pieces; null when a character is not in the vocabulary */
    static int[] cut(String text, Map<String, Integer> ids, int longest) {
        List<Integer> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int found = -1, len = 0;
            for (int l = Math.min(longest, text.length() - i); l >= 1; l--) {
                Integer id = ids.get(text.substring(i, i + l));
                if (id != null) { found = id; len = l; break; }
            }
            if (found < 0) return null;
            out.add(found);
            i += len;
        }
        int[] r = new int[out.size()];
        for (int k = 0; k < r.length; k++) r[k] = out.get(k);
        return r;
    }

    int size() { return seqs.size(); }

    void reset() { java.util.Arrays.fill(progress, 0); activeSeq.clear(); activePos.clear(); }

    /** adds the bonuses to a copy of logits[0..nTok) when there is any (the caller picks from it) */
    float[] boosted(float[] logits, int nTok) {
        if (seqs.isEmpty() && activeSeq.isEmpty()) return logits;
        //magi.266: one bonus per piece, the largest: names sharing a first piece (佐藤/佐々木) or many active terms
        //sharing the next piece (介 -> 護 for every 介護… term, up to MAX_ACTIVE) added theirs one on top of another
        Map<Integer, Float> add = new HashMap<>();
        for (int k = 0; k < seqs.size(); k++) {
            int[] s = seqs.get(k);
            int p = progress[k];
            float a = p == 0 ? START : CONTINUE;
            add.merge(s[p], a, Math::max);
            if (p == 0 && altFirst.get(k) >= 0) add.merge(altFirst.get(k), a, Math::max);
        }
        for (int a = 0; a < activeSeq.size(); a++) add.merge(activeSeq.get(a)[activePos.get(a)], CONTINUE, Math::max);
        float[] b = logits.clone();
        for (Map.Entry<Integer, Float> e : add.entrySet()) {
            int id = e.getKey();
            if (id >= 0 && id < nTok) b[id] = logits[id] + e.getValue();
        }
        return b;
    }

    /** the token emitted: each name's progress moves on, restarts, or completes */
    void emitted(int tok) {
        //terms: partial ones move on or end; the ones this piece begins start
        for (int a = activeSeq.size() - 1; a >= 0; a--) {
            int[] s = activeSeq.get(a);
            int p = activePos.get(a);
            if (s[p] == tok && p + 1 < s.length) activePos.set(a, p + 1);
            else { activeSeq.remove(a); activePos.remove(a); }
        }
        List<int[]> begun = termsByFirst.get(tok);
        if (begun != null) {
            for (int[] s : begun) {
                if (activeSeq.size() >= MAX_ACTIVE) break;
                activeSeq.add(s);
                activePos.add(1);
            }
        }
        for (int k = 0; k < seqs.size(); k++) {
            int[] s = seqs.get(k);
            int p = progress[k];
            boolean match = s[p] == tok || (p == 0 && altFirst.get(k) == tok);
            if (match) {
                p++;
                progress[k] = p == s.length ? 0 : p;
            } else {
                progress[k] = (s[0] == tok || altFirst.get(k) == tok) ? (s.length == 1 ? 0 : 1) : 0;
            }
        }
    }
}
