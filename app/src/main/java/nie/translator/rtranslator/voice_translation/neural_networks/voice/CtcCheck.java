package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.365 (setting parakeetCtcCheck, off by default): Parakeet's two heads compared on each part. The transducer
 * (TDT) writes the text; the CTC head of the same encoder decides each frame on its own and so does not share the
 * transducer's habit of stopping after a pause (models trained on broadcast speech leave the second sentence out;
 * device 12-16 14:35:20, 「伊那市の郵便局…」 lost).
 * <ul>
 *   <li>Tail: what the CTC head wrote after the transducer's last piece is added to the text when it holds words
 *   (kana / kanji / letters / digits, two or more), so a dropped second sentence comes back. No pause length or
 *   voicing threshold is involved: the model's own heads decide. The words themselves come from the transducer, which
 *   hears the sound of the tail again on its own ({@link #heardAgain}).</li>
 *   <li>Numbers: the numbers of both texts (kanji numerals read as digits) are compared and a disagreement logged
 *   (「15本」 against 「十本」: the transducer assembles the digits wrongly). The text is not changed for it: the log
 *   collects the cases before either head is trusted for numbers.</li>
 * </ul>
 * A part the transducer wrote nothing for: {@link #whole}. Plain Java (CtcCheckTest).
 */
public final class CtcCheck {
    private CtcCheck() {}

    private static final Pattern WORD = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}\\p{L}\\p{N}]");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");

    /** the CTC tail to add to the transducer's text, or null when it holds fewer than two word characters */
    public static String tailToAdd(String tdt, String ctcTail) { return tailToAdd(tdt, ctcTail, null, false); }

    /** letters the CTC head's text needs to be used when the transducer wrote nothing, and the score it is given: unsure,
     *  so it is translated without the conversation before it */
    static final int WHOLE_MIN_LETTERS = 8;
    static final double WHOLE_SCORE = -1.0;

    /**
     * The CTC head's text for a part the transducer wrote nothing for, or null when it is too short to trust. Device
     * 12-25 (setting parakeetCtcCheck on, a TV beside the speaker): two such parts, nearly right in the CTC text, went to
     * Whisper, which made up other words. Measured: noise alone (cafe, home; 91 parts) left the transducer empty every
     * time and the CTC head never wrote a word there.
     */
    public static String whole(String tdt, String ctcText) {
        if (ctcText == null || tdt != null && !strip(tdt).isEmpty()) return null;
        String t = ctcText.trim();
        int words = 0;
        for (Matcher m = WORD.matcher(t); m.find(); ) words++;
        return words >= WHOLE_MIN_LETTERS ? t : null;
    }

    /** a tail shorter than this is taken only in hiragana (「はい」): 「ダイハツ。」 + 「ゴ買」 (device 12-25) is no word */
    static final int SHORT_TAIL = 4;
    private static final Pattern NOT_HIRAGANA = Pattern.compile("[^\\p{IsHiragana}ー]");

    /** magi.428 (setting ctcOneCharTail, off by default): a one-character tail is taken too when it is one of these
     *  sentence-final kana and the CTC text ends with it (「そうです」 + 「ね」) */
    public static final String ONE_CHAR_KEY = "ctcOneCharTail";
    static final String ONE_CHAR_TAILS = "よねたすかなの";

    /** as {@link #tailToAdd(String, String)}; with {@code oneChar}, a one-character tail from {@link #ONE_CHAR_TAILS}
     *  that {@code ctcText} ends with is returned as well //magi.428 */
    public static String tailToAdd(String tdt, String ctcTail, String ctcText, boolean oneChar) {
        if (ctcTail == null) return null;
        String tail = ctcTail.trim();
        int words = 0;
        Matcher m = WORD.matcher(tail);
        while (m.find()) words++;
        if (words < (oneChar ? 1 : 2)) return null;
        if (tdt != null && strip(tdt).endsWith(strip(tail))) return null;   // already there
        // magi.366 (desk check): the CTC head can place the transducer's last word a few frames later, so the tail may
        // start with it (「行きました」 + tail 「したよ」): the part already written is taken off the tail's start
        String rest = tail;
        if (tdt != null) {
            String t = strip(tdt), u = strip(tail);
            // magi.377 (re-check): two characters at least. One kana in common is as often a new sentence beginning with
            // the same sound (「行きます」 + 「すぐ戻ります」 lost its す: 「ぐ戻ります」) as the last piece written twice
            for (int k = Math.min(t.length(), u.length()); k >= 2; k--) {
                if (t.endsWith(u.substring(0, k))) { rest = dropLeading(tail, k); break; }
            }
        }
        int left = 0;
        Matcher r = WORD.matcher(rest);
        while (r.find()) left++;
        if (left == 1 && oneChar) return oneCharTail(rest, ctcText);
        if (left < SHORT_TAIL && NOT_HIRAGANA.matcher(strip(rest)).find()) return null;
        return left < 2 ? null : rest.replaceFirst("^[\\s。、，．,.？！?!]+", "").trim();
    }

    /** magi.428: the one kana of {@code rest} when it is a sentence-final one the CTC text ends with, else null */
    private static String oneCharTail(String rest, String ctcText) {
        String u = strip(rest);
        if (u.length() != 1 || ONE_CHAR_TAILS.indexOf(u.charAt(0)) < 0) return null;
        if (ctcText == null || !strip(ctcText).endsWith(u)) return null;
        return u;
    }

    /** setting ctcEndTrim (off by default): a last clause only the transducer wrote is taken off a doubtful text */
    public static final String END_TRIM_KEY = "ctcEndTrim";
    /** letters the last clause needs to be taken off: a shorter one is an ending (「です」), not made-up words */
    static final int END_TRIM_MIN = 3;
    private static final Pattern END_MARKS = Pattern.compile("[。？！?!\\s]+$");
    private static final Pattern CLAUSE_END = Pattern.compile("[、。\\s]+$");

    /**
     * The transducer's text without its last clause when the CTC head wrote nothing for it, else the text itself.
     * Device 12-29 (magi.624): after the speaker had stopped, the transducer added a short clause nobody said; the CTC
     * head, which decides every frame on its own, had no letter of it, and AsrDoubt called the text doubtful, yet it
     * was translated. The clause (what follows the last 、 or 。) is taken off only when all of this holds: it has
     * {@link #END_TRIM_MIN} letters or more; no letter of it is needed to match the CTC text (the longest common
     * subsequence with the CTC text is as long without it); the text before it is found in the CTC text by at least
     * half of its letters (a broken CTC text decides nothing); and the CTC text has no more letters left after that
     * match than the text before the clause has, plus one (else the CTC head heard other words there). Measured on
     * the desk: 398 clean public parts and 824 hearings of one voice, never taken; 90 parts in noise as loud as the
     * voice, taken once and wrongly. The caller asks only for a doubtful text.
     */
    public static String withoutUnheardEnd(String tdt, String ctc) {
        if (tdt == null || ctc == null) return tdt;
        String body = END_MARKS.matcher(tdt).replaceFirst("");
        int cut = Math.max(body.lastIndexOf('、'), body.lastIndexOf('。')) + 1;
        if (cut <= 0) return tdt;
        String head = strip(tdt.substring(0, cut)), clause = strip(tdt.substring(cut)), b = strip(ctc);
        //fewer than two letters before the clause: nothing would be left to translate (「、…。」 became 「。」)
        if (clause.length() < END_TRIM_MIN || head.length() < 2 || b.isEmpty()) return tdt;
        String a = head + clause;
        int h = head.length(), m = b.length();
        int[][] t = new int[a.length() + 1][m + 1];   //t[i][j]: longest common subsequence of a's first i and b's first j letters
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= m; j++)
                t[i][j] = a.charAt(i - 1) == b.charAt(j - 1) ? t[i - 1][j - 1] + 1 : Math.max(t[i - 1][j], t[i][j - 1]);
        int n = t[h][m];
        if (n * 2 < h || t[a.length()][m] > n) return tdt;
        int j = 0, i = 0;
        while (t[h][j] < n) j++;   //the CTC letters the text before the clause needs
        while (t[i][m] < n) i++;   //the letters of that text the CTC head has
        if (m - j > h - i + 1) return tdt;
        return CLAUSE_END.matcher(tdt.substring(0, cut)).replaceFirst("") + "。";
    }

    /**
     * Whether {@link #withoutTailAfterCut} looks at a part. One the recorder knows it cut in the middle of speech: always.
     * Any other: when the CTC head is sure of its letters. The recorder takes a voice it lost for a pause (device magi.677,
     * a broadcast: "closed" was written where the sound stopped inside "one lane open"), so its word is not enough. In
     * loud noise the CTC head misses endings that were said, and it is unsure there. Desk: of 87 cut clips with 3 or more
     * sounds nobody said, 41 lose them; of 637 whole sentences in noise 2 lose a right ending (9 without the line).
     */
    static boolean trimsTail(boolean cutInSpeech, double ctcSure) {
        return cutInSpeech || ctcSure >= AsrDoubt.HEARD_SURE;
    }

    /** letters the transducer must have written alone after a cut for them to be taken off */
    static final int CUT_TAIL_MIN = 3;

    /**
     * For a part the recorder cut in the middle of speech (the length cap): the transducer's text up to the last letter
     * the CTC head wrote too, else the text itself. Device 12-30 (magi.642): where the sound stops inside a word, the
     * transducer finishes the word and the sentence on its own (a 「…ません」 nobody said), while the CTC head, which
     * decides every frame on its own, stops where the sound stops. Taken off only when the letters after the last
     * shared one are {@link #CUT_TAIL_MIN} or more and at least half of the text stays. The kept text gets no 「。」:
     * the speaker goes on in the next part, which hears those sounds again. Measured on the desk, 300 public clips cut
     * at 50 to 85% of their length: 26 changed, 23 nearer to what was said, 3 lost letters that were right.
     *
     * A part that ended in a pause: see {@link #trimsTail}.
     */
    public static String withoutTailAfterCut(String tdt, String ctc) {
        if (tdt == null || ctc == null) return tdt;
        String a = strip(tdt), b = strip(ctc);
        int m = b.length();
        if (a.length() < CUT_TAIL_MIN || m == 0) return tdt;
        int[][] t = new int[a.length() + 1][m + 1];   //as in withoutUnheardEnd
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= m; j++)
                t[i][j] = a.charAt(i - 1) == b.charAt(j - 1) ? t[i - 1][j - 1] + 1 : Math.max(t[i - 1][j], t[i][j - 1]);
        int n = t[a.length()][m], keep = 0;
        while (t[keep][m] < n) keep++;   //the letters up to the last one the CTC head has
        if (a.length() - keep < CUT_TAIL_MIN || keep * 2 < a.length()) return tdt;
        int at = 0;
        for (int letters = 0; letters < keep; at++) if (!strip(tdt.substring(at, at + 1)).isEmpty()) letters++;
        return CLAUSE_END.matcher(tdt.substring(0, at)).replaceFirst("");
    }

    /** samples of one encoder frame (80 ms at 16 kHz), of the window the quietest moment is looked for with, and the
     *  shortest sound worth hearing again (0.2 s) */
    private static final int FRAME = 1280, WINDOW = 800;
    static final int AGAIN_MIN = 3200;

    /**
     * Where the sound of the CTC tail begins: the quietest 50 ms between the transducer's last piece and the tail's first
     * piece. From there the part is heard again ({@link #heardAgain}).
     */
    static int quietStart(float[] pcm, int lastFrame, int tailFrame) {
        int from = (lastFrame + 1) * FRAME, to = Math.max((lastFrame + 2) * FRAME, tailFrame * FRAME + FRAME / 2);
        int best = Math.min(from, pcm.length);
        double least = Double.MAX_VALUE;
        for (int s = from; s < to && s + WINDOW <= pcm.length; s += 160) {
            double e = 0;
            for (int i = s; i < s + WINDOW; i++) e += pcm[i] * pcm[i];
            if (e < least) { least = e; best = s; }
        }
        return best;
    }

    /**
     * What to add to the transducer's text when it heard the tail's sound again on its own: its own writing instead of
     * the CTC head's, which is often broken there (device 12-28: letters that are no word were added). Null when
     * it wrote nothing new (fewer than two word characters): the CTC tail is then left out too.
     */
    public static String heardAgain(String tdt, String again) {
        if (again == null) return null;
        String t = strip(tdt), u = strip(again), rest = again.trim();
        for (int k = Math.min(t.length(), u.length()); k >= 2; k--) {
            if (t.endsWith(u.substring(0, k))) { rest = dropLeading(rest, k); break; }
        }
        rest = rest.replaceFirst("^[\\s。、，．,.？！?!]+", "");
        int words = 0;
        for (Matcher m = WORD.matcher(rest); m.find(); ) words++;
        return words < 2 ? null : rest;
    }

    /**
     * As {@link #heardAgain(String, String)}, but null when what would be added is other words than the CTC tail that
     * asked for it: fewer than half of its letters are found, in order, in the tail. Device 12-30 (magi.642, a radio
     * voice): the tail was a few letters heard in noise, and hearing that sound again gave a whole sentence nobody
     * said. Measured on the desk, 500 joined public scenes: 4 additions, all right, with 55 to 100% of their letters in
     * the tail; none after noise alone. Under the setting ctcEndTrim.
     */
    public static String heardAgain(String tdt, String again, String ctcTail) {
        String rest = heardAgain(tdt, again);
        if (rest == null || ctcTail == null) return rest;
        String a = strip(rest), b = strip(ctcTail);
        int[][] t = new int[a.length() + 1][b.length() + 1];
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++)
                t[i][j] = a.charAt(i - 1) == b.charAt(j - 1) ? t[i - 1][j - 1] + 1 : Math.max(t[i - 1][j], t[i][j - 1]);
        return t[a.length()][b.length()] * 2 < a.length() ? null : rest;
    }

    /** the transducer's text with the tail added (a full stop between them when the text ends a sentence without one) */
    public static String withTail(String tdt, String tail) {
        if (tail == null) return tdt;
        String t = tdt == null ? "" : tdt.trim();
        if (t.isEmpty()) return tail;
        //magi.428: a one-kana tail (ctcOneCharTail) ends the sentence: put before its final mark, not after a 。
        if (tail.length() == 1 && ONE_CHAR_TAILS.indexOf(tail.charAt(0)) >= 0) {
            int e = t.length();
            while (e > 0 && "。．.？！?!".indexOf(t.charAt(e - 1)) >= 0) e--;
            //magi.431: a trailing 、 is dropped (「そうです、」+ね was 「そうです、ね」)
            String end = t.substring(e);
            while (e > 0 && "、，,".indexOf(t.charAt(e - 1)) >= 0) e--;
            return t.substring(0, e) + tail + (end.isEmpty() ? "" : end);
        }
        boolean ended = t.endsWith("。") || t.endsWith("？") || t.endsWith("！") || t.endsWith("?") || t.endsWith("!") || t.endsWith("、");
        return t + (ended ? "" : "。") + tail;
    }

    /** the numbers of a Japanese text, kanji numerals read as digits, in order */
    public static List<String> numbers(String ja) {
        List<String> out = new ArrayList<>();
        if (ja == null || ja.isEmpty()) return out;
        String d = nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(toHalfWidth(ja));
        Matcher m = NUMBER.matcher(d);
        while (m.find()) out.add(m.group().replaceFirst("^0+(?=.)", ""));
        return out;
    }

    /** true when both heads wrote numbers and they differ (not when one wrote none: a number in a dropped tail).
     *  magi.366: {@code ctcTail}, the CTC text after the transducer's last piece, is left out of the comparison, so a
     *  dropped second sentence with a number in it is not counted as a misheard number */
    public static boolean numbersDiffer(String tdt, String ctc, String ctcTail) {
        String c = ctc == null ? "" : ctc.trim();
        String t = ctcTail == null ? "" : ctcTail.trim();
        if (!t.isEmpty() && c.endsWith(t)) c = c.substring(0, c.length() - t.length());
        return numbersDiffer(tdt, c);
    }

    /** true when both heads wrote numbers and they differ (not when one wrote none) */
    public static boolean numbersDiffer(String tdt, String ctc) {
        List<String> a = numbers(tdt), b = numbers(ctc);
        return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
    }

    /**
     * magi.367 (setting asrCompareTail): the same tail rule between two recognizers (Whisper or Parakeet against Gemini or
     * Android's recognizer). The kept text's last characters are found in the other text, and what the other text has
     * after them is the sentence the kept one stopped before; null when there is none or the end is not found.
     */
    public static String tailFromOther(String kept, String other) {
        if (kept == null || other == null) return null;
        String k = strip(kept), o = strip(other);
        int n = Math.min(4, k.length());
        if (n < 3) return null;
        String anchor = k.substring(k.length() - n);
        int at = o.indexOf(anchor, Math.max(0, k.length() - n - 4));   // first match near where the kept text ends
        if (at < 0) return null;
        String rest = dropLeading(other, at + n);
        return rest.trim().isEmpty() ? null : tailToAdd(kept, rest);
    }

    /** {@code s} without its first {@code n} characters that are not spaces or punctuation */
    private static String dropLeading(String s, int n) {
        int i = 0;
        while (i < s.length() && n > 0) {
            if (!strip(String.valueOf(s.charAt(i))).isEmpty()) n--;
            i++;
        }
        return s.substring(i);
    }

    private static String strip(String s) { return s.replaceAll("[\\s。、，．,.？！?!]", ""); }

    private static String toHalfWidth(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) b.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c);
        return b.toString();
    }
}
