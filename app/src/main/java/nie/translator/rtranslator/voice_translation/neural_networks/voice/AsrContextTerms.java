package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.332: the words of the last few minutes of Japanese, helped while Parakeet decodes the next part (the context
 * correction of MAGI-SPEC-001, reworked for this app). Care talk repeats its topic words (a resident's name, 服薬,
 * 移乗, 嚥下) within minutes; a word recognised a moment ago is likely again. Android's Parakeet decodes greedily in
 * native code (no N-best list), so the words are not re-scored afterwards: they join the dictionary terms, which are
 * helped only once the model itself has begun the word ({@link ParakeetHotwords#CONTINUE}, never its first piece).
 * Negation and numbers are therefore never written in or out: kana, digits and kanji numerals are not taken.
 * Only Japanese recognised with a sure score is kept, not the translations of the other side's speech (a misheard
 * Vietnamese part reads as fluent Japanese after PLaMo, device 12-14 20:29: 「お売りします、目を見て」).
 */
public final class AsrContextTerms {
    /** setting (off by default, pending measurement) */
    public static final String KEY = "asrContextTerms";
    static final long TTL_MILLIS = 180_000;
    static final int MAX_TEXTS = 8;
    static final int MAX_TERMS = 40;
    /** a run of kanji or katakana (2-8 characters) */
    private static final Pattern WORD = Pattern.compile("[\\p{IsHan}\\p{IsKatakana}ー]{2,8}");
    private static final Pattern NUMERAL = Pattern.compile("[〇一二三四五六七八九十百千万億]");

    private final ArrayDeque<Object[]> texts = new ArrayDeque<>();   // {Long at, List<String> words}
    /** counts every change of texts; the last answer of terms(now, dictionary) holds while it stays */
    private long changes = 0, memoChanges = -1;
    private List<String> memo = null, memoDictionary = null;

    private static final AsrContextTerms INSTANCE = new AsrContextTerms();
    static volatile boolean enabled = false;

    public static AsrContextTerms get() { return INSTANCE; }

    /** the context words of a Japanese text */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String w = m.group();
            if (w.startsWith("ー") || NUMERAL.matcher(w).find()) continue;
            if (!out.contains(w)) out.add(w);
        }
        return out;
    }

    /** a final Japanese result (score: Whisper's or Parakeet's; below PromptContext.MIN_SCORE it is not kept) */
    public synchronized void add(String text, double score, long nowMillis) {
        if (text == null || score < PromptContext.MIN_SCORE || PromptContext.fragmentsOnly(text)) return;
        texts.addLast(new Object[]{nowMillis, words(text), text});
        while (texts.size() > MAX_TEXTS) texts.pollFirst();
        changes++;
    }

    /** {@link #terms(long, List)} without a dictionary */
    public synchronized List<String> terms(long nowMillis) { return terms(nowMillis, null); }

    /**
     * magi.338 (rework for real use): the words of the texts not older than TTL_MILLIS, newest first.
     * 1) dictionary terms said in them (移乗 inside 移乗介助 too): one time is enough, the dictionary is checked words,
     *    and a term past the native table's 800 gets in while the talk is about it;
     * 2) other kanji/katakana words only when said in two or more texts: a word misheard once (TV, 参謀員) is not helped.
     */
    public synchronized List<String> terms(long nowMillis, List<String> dictionary) {
        for (Iterator<Object[]> it = texts.iterator(); it.hasNext(); ) {
            if (nowMillis - (Long) it.next()[0] > TTL_MILLIS) { it.remove(); changes++; }
        }
        //magi.644: asked once per recognition and three times per Japanese result, mostly with the same texts and
        //dictionary (3 ms each on a PC with 2,669 terms, on the recognizer thread): the last answer while neither changed
        if (memo != null && memoChanges == changes && java.util.Objects.equals(memoDictionary, dictionary)) return new ArrayList<>(memo);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (dictionary != null) {
            boolean[] usable = new boolean[dictionary.size()];
            for (int i = 0; i < usable.length; i++) {
                String d = dictionary.get(i);
                usable[i] = d != null && d.length() >= 2 && !NUMERAL.matcher(d).find();
            }
            for (Iterator<Object[]> it = texts.descendingIterator(); it.hasNext() && out.size() < MAX_TERMS; ) {
                String t = (String) it.next()[2];
                for (int i = 0; i < usable.length; i++) {
                    if (out.size() >= MAX_TERMS) break;
                    if (usable[i] && t.contains(dictionary.get(i))) out.add(dictionary.get(i));
                }
            }
        }
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (Object[] e : texts) {
            @SuppressWarnings("unchecked") List<String> w = (List<String>) e[1];
            for (String s : w) seen.merge(s, 1, Integer::sum);
        }
        for (Iterator<Object[]> it = texts.descendingIterator(); it.hasNext(); ) {
            @SuppressWarnings("unchecked") List<String> w = (List<String>) it.next()[1];
            for (String s : w) { if (out.size() >= MAX_TERMS) break; if (seen.get(s) >= 2) out.add(s); }
        }
        memo = new ArrayList<>(out);
        memoDictionary = dictionary == null ? null : new ArrayList<>(dictionary);
        memoChanges = changes;
        return new ArrayList<>(out);
    }

    /** magi.338: how many of the favoured context words a new text holds (for the log: counts only) */
    public synchronized int hits(String text, long nowMillis, List<String> dictionary) {
        if (text == null) return 0;
        int n = 0;
        for (String w : terms(nowMillis, dictionary)) if (text.contains(w)) n++;
        return n;
    }

    public synchronized void clear() { texts.clear(); changes++; }
}
