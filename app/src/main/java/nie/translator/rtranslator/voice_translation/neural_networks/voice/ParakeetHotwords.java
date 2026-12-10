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

    ParakeetHotwords(List<String> names, String[] vocab) {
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
    }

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

    void reset() { java.util.Arrays.fill(progress, 0); }

    /** adds the bonuses to a copy of logits[0..nTok) when there is any (the caller picks from it) */
    float[] boosted(float[] logits, int nTok) {
        if (seqs.isEmpty()) return logits;
        float[] b = null;
        for (int k = 0; k < seqs.size(); k++) {
            int[] s = seqs.get(k);
            int p = progress[k];
            float add = p == 0 ? START : CONTINUE;
            if (b == null) b = logits.clone();
            bump(b, s[p], nTok, add);
            if (p == 0 && altFirst.get(k) >= 0) bump(b, altFirst.get(k), nTok, add);
        }
        return b == null ? logits : b;
    }

    private static void bump(float[] b, int id, int nTok, float add) {
        if (id >= 0 && id < nTok) b[id] = Math.max(b[id], b[id] + add);
    }

    /** the token emitted: each name's progress moves on, restarts, or completes */
    void emitted(int tok) {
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
