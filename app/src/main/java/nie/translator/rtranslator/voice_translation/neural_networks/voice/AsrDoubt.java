package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;

import nie.translator.rtranslator.tools.StaleQueueDrop;

/**
 * Setting asrDoubt (off by default): Japanese that was probably misheard, although its score looks sure, gets a line
 * under it on the screen. The text, its translation and which recogniser is asked stay as they are. Nepali likewise with lines
 * of its own, and its shortest and least sure texts are not translated ({@link #skipsNepali}). Vietnamese by its score alone.
 *
 * The score is the transducer's own: with other voices beside the speaker it goes on writing fluent Japanese and is sure of
 * it. The CTC head of the same encoder decides each frame on its own; how sure it was of its best path, for each piece
 * the transducer wrote, falls when the sound does not carry the text. The two are weighed together.
 *
 * Measured at the desk (FLEURS Japanese cut to 2-4.5 s, clean and with voices or noise; weight, line and length chosen on 75
 * sentences, tried on 125 others): of the misheard texts that scored -0.3 and up 50 of 78 were found, 26 by the score alone
 * with about as many right ones marked (12 against 11 of 614). Pieces of 0.5-1.6 s: 8 of 179 right ones marked, so texts
 * under 7 letters have their own line ({@link #SHORT_LINE}). Not measured: the phone's microphone, the noise reducer, everyday talk.
 * Plain Java (AsrDoubtTest).
 */
public final class AsrDoubt {
    private AsrDoubt() {}

    public static final String KEY = "asrDoubt";

    /** what the CTC head's sureness counts beside the score, and the line for the two together */
    static final double CTC_WEIGHT = 0.45, LINE = -0.37;
    /** a score under this is unsure on its own (ParakeetJa.FIRST_DUAL_MIN_SCORE) */
    static final double UNSURE = -0.3;
    static final int MIN_LETTERS = 7;
    /** the line for shorter texts, both together. Desk (Parakeet v5, public voices cut to 0.7-1.6 s): 47 of 208 misheard ones and
     *  5 of 195 right ones are under it (at the other line 101 and 25) */
    static final double SHORT_LINE = -0.6;
    /** a text of so many letters that the CTC head was this sure of was spoken: none of 480 public noises (ESC-50: water,
     *  people without words, the home) was written as one, and 207 of 232 short pieces of speech written right were */
    static final int HEARD_LETTERS = 5;
    static final double HEARD_SURE = -0.4;
    /** a text of so many letters needs less (a sentence of 7 s was dropped at -0.44, device magi.677): of 415 public noises and 236
     *  pieces of music, song, English and animals none was written as one. Under {@link #HEARD_SURE} it is always marked */
    static final int HEARD_LONG = 12;
    static final double HEARD_LONG_SURE = -0.6;

    /** somebody said this, whatever the detectors say of the sound */
    static boolean wellHeard(String text, double score, double ctcSure) {
        return letters(text) >= HEARD_LETTERS && score >= UNSURE
                && ctcSure >= (letters(text) >= HEARD_LONG ? HEARD_LONG_SURE : HEARD_SURE) && !oneOverAndOver(text);
    }

    /** the whole text is 1 to 4 letters said four times or more: clapping and knocking are written so (device magi.653) */
    static boolean oneOverAndOver(String text) {
        return text != null && OVER_AND_OVER.matcher(text.replaceAll("[\\p{P}\\p{Z}\\s]", "")).matches();
    }

    private static final java.util.regex.Pattern OVER_AND_OVER = java.util.regex.Pattern.compile("(.{1,4}?)\\1{3,}");

    /** whether the text gets the line under it on the screen: also short ones, and one word over and over */
    static boolean marks(String text, double score, double ctcSure) {
        //the CTC head alone: of 571 public sentences in noise 6 more are marked, none of them heard right
        return doubtful(text, score, ctcSure) || letters(text) >= MIN_LETTERS && ctcSure < HEARD_SURE || oneOverAndOver(text)
                || letters(text) > 1 && letters(text) < MIN_LETTERS && score + CTC_WEIGHT * ctcSure < SHORT_LINE;
    }

    /** @param ctcSure ParakeetJa.Result.ctcSure; NaN: not known, the score alone decides */
    static boolean doubtful(String text, double score, double ctcSure) {
        if (letters(text) < MIN_LETTERS) return false;
        return score < UNSURE || score + CTC_WEIGHT * ctcSure < LINE;
    }

    // ---- Nepali

    /** Nepali, score and CTC head together as above. Desk (Parakeet ne v2, public voices as they are and with another voice 5 dB under
     *  them; lines chosen on half of the clips): one or two words, 85 of 308 misheard ones and 19 of 574 right ones are under
     *  NE_SHORT, 20 and 1 under NE_SKIP; longer texts, 127 of 539 and 6 of 559 under NE_LONG */
    static final double NE_SHORT = -0.8, NE_LONG = -0.6, NE_SKIP = -1.2;
    static final int NE_SHORT_WORDS = 2;

    static int words(String text) {
        String t = text == null ? "" : text.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    /** with the CTC head not known: never */
    static boolean marksNepali(String text, double score, double ctcSure) {
        int n = words(text);
        return n > 0 && score + CTC_WEIGHT * ctcSure < (n <= NE_SHORT_WORDS ? NE_SHORT : NE_LONG);
    }

    /** one or two words that are most likely not what was said: shown, not translated. What may be a number, a medicine, a "not" or an
     *  emergency is translated all the same */
    static boolean skipsNepali(String text, double score, double ctcSure) {
        int n = words(text);
        return n > 0 && n <= NE_SHORT_WORDS && score + CTC_WEIGHT * ctcSure < NE_SKIP && !StaleQueueDrop.keep(text);
    }

    /** a few Nepali or Vietnamese words that were marked: known again only as a whole, a letter pair of theirs is in many texts */
    private static final LinkedHashSet<String> SHORT_MARKS = new LinkedHashSet<>();
    private static final LinkedHashSet<String> SKIPS = new LinkedHashSet<>();

    /** a Nepali text about to be shown */
    static synchronized void recordNepali(String text, double score, double ctcSure) {
        boolean marked = marksNepali(text, score, ctcSure);
        if (words(text) <= NE_SHORT_WORDS) put(SHORT_MARKS, text, marked);
        else record(text, marked);
        put(SKIPS, text, skipsNepali(text, score, ctcSure));
    }

    /** whether this Nepali text is left untranslated; once for each time it was heard, so asking for it again translates it */
    public static synchronized boolean takeSkip(String text) { return text != null && SKIPS.remove(bare(text)); }

    private static void put(LinkedHashSet<String> set, String text, boolean in) {
        String t = bare(text);
        set.remove(t);
        if (!in) return;
        if (set.size() >= MAX) set.remove(set.iterator().next());
        set.add(t);
    }

    private static String bare(String text) { return text.replaceAll("[\\p{P}\\p{Z}\\s]", ""); }

    // ---- Vietnamese (VietASR has no second head: the score alone)

    /** Desk (VietASR v4, public voices, line chosen on half of the clips), texts under it: one to three words, 43 of 85 misheard ones and
     *  8 of 55 right ones; longer ones, none of 250 right ones and 1 of 1127 with a word wrong, so there it finds
     *  only other sounds that got a text (Japanese in noise: 6 of 6) */
    static final double VI_LINE = -0.5;
    static final int VI_SHORT_WORDS = 3;

    static boolean marksVietnamese(String text, double score) { return words(text) > 0 && score < VI_LINE; }

    /** a Vietnamese text about to be shown */
    static synchronized void recordVietnamese(String text, double score) {
        boolean marked = marksVietnamese(text, score);
        if (words(text) <= VI_SHORT_WORDS) put(SHORT_MARKS, text, marked);
        else record(text, marked);
    }

    // ---- the texts marked; in memory only, never logged

    private static final int MAX = 32;
    /** the share of a marked text's letter pairs a shown text must hold: words are put right between the two, and
     *  several parts may be shown as one sentence */
    static final double SAME = 0.7;
    private static final ArrayDeque<Map<String, Integer>> MARKS = new ArrayDeque<>();

    /** a text about to be shown; the same words heard well afterwards take the mark away */
    static synchronized void record(String text, boolean doubtful) {
        Map<String, Integer> p = pairs(text);
        if (p.isEmpty()) return;
        for (Iterator<Map<String, Integer>> i = MARKS.iterator(); i.hasNext(); ) if (share(i.next(), p) >= SAME) i.remove();
        if (!doubtful) return;
        if (MARKS.size() >= MAX) MARKS.removeFirst();
        MARKS.addLast(p);
    }

    /** whether the recognised text of a row holds one that was marked */
    public static synchronized boolean isMarked(String shown) {
        if (shown == null) return false;
        if (!SHORT_MARKS.isEmpty() && SHORT_MARKS.contains(bare(shown))) return true;
        if (MARKS.isEmpty()) return false;
        Map<String, Integer> p = pairs(shown);
        for (Map<String, Integer> m : MARKS) if (share(m, p) >= SAME) return true;
        return false;
    }

    public static synchronized void clear() {
        MARKS.clear();
        SHORT_MARKS.clear();
        SKIPS.clear();
    }

    private static double share(Map<String, Integer> of, Map<String, Integer> in) {
        int all = 0, there = 0;
        for (Map.Entry<String, Integer> e : of.entrySet()) {
            all += e.getValue();
            there += Math.min(e.getValue(), in.getOrDefault(e.getKey(), 0));
        }
        return all == 0 ? 0 : (double) there / all;
    }

    private static Map<String, Integer> pairs(String s) {
        Map<String, Integer> m = new HashMap<>();
        if (s == null) return m;
        StringBuilder l = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) l.append(s.charAt(i));
        for (int i = 0; i + 1 < l.length(); i++) m.merge(l.substring(i, i + 2), 1, Integer::sum);
        return m;
    }

    private static int letters(String s) {
        int n = 0;
        if (s != null) for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) n++;
        return n;
    }
}
