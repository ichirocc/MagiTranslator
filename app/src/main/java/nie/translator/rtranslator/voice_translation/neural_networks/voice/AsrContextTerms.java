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
        List<String> w = words(text);
        if (w.isEmpty()) return;
        texts.addLast(new Object[]{nowMillis, w});
        while (texts.size() > MAX_TEXTS) texts.pollFirst();
    }

    /** the words of the texts not older than TTL_MILLIS, newest first */
    public synchronized List<String> terms(long nowMillis) {
        for (Iterator<Object[]> it = texts.iterator(); it.hasNext(); ) {
            if (nowMillis - (Long) it.next()[0] > TTL_MILLIS) it.remove();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Iterator<Object[]> it = texts.descendingIterator(); it.hasNext(); ) {
            @SuppressWarnings("unchecked") List<String> w = (List<String>) it.next()[1];
            for (String s : w) { if (out.size() >= MAX_TERMS) break; out.add(s); }
        }
        return new ArrayList<>(out);
    }

    public synchronized void clear() { texts.clear(); }
}
