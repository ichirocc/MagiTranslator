package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.text.Normalizer;
import java.util.Locale;

/**
 * magi.413 (setting speculateStabilityLog, measurement only): how much of a text heard ahead (speculateAsr) is still
 * there in the text of the whole recording. Plain Java, numbers only: nothing here changes what is recognised or shown.
 *
 * Both texts are normalised first (NFKC, lower case, then only letters, digits and combining marks are kept: spaces,
 * punctuation, symbols and format characters such as ZWJ are dropped) and counted in code points, so a surrogate pair
 * is one character.
 *
 * The first half of the text heard ahead is its first ceil(n / 2) characters, made longer so that it never ends between
 * a letter and its combining marks (Devanagari vowel signs, virama, nukta; Vietnamese accents are composed by NFKC).
 * Its edits are the smallest edit distance (insert, delete, replace: 1 each) between that half and any prefix of the
 * final text; the agreement is 1 - edits / half length, not below 0. 1.000 is a half that stays as it was written,
 * 0.000 a half that is written again from the start. The same is counted for the whole text heard ahead.
 * The comparison is anchored at the start: text the final pass adds in front (a filler) counts as edits of the half,
 * as the text on screen would shift. A text heard ahead without any letter or digit is not compared (-1).
 */
public final class SpeculateStability {
    private SpeculateStability() {}

    /** texts longer than this are compared over their first characters only (the cost stays bounded) */
    static final int MAX_CHARS = 2000;

    public static final class Result {
        /** characters (normalised code points) of the text heard ahead, of its first half and of the final text */
        public final int specLen, halfLen, finalLen;
        /** edits between the first half / the whole text heard ahead and the nearest prefix of the final text */
        public final int halfEdits, fullEdits;
        /** leading characters the two texts share */
        public final int commonPrefix;

        Result(int specLen, int halfLen, int finalLen, int halfEdits, int fullEdits, int commonPrefix) {
            this.specLen = specLen; this.halfLen = halfLen; this.finalLen = finalLen;
            this.halfEdits = halfEdits; this.fullEdits = fullEdits; this.commonPrefix = commonPrefix;
        }

        /** agreement of the first half, 0..1; -1 when the text heard ahead has no letter or digit (nothing to compare) */
        public double half() { return ratio(halfEdits, halfLen); }

        /** agreement of the whole text heard ahead, 0..1; -1 as above */
        public double full() { return ratio(fullEdits, specLen); }

        private static double ratio(int edits, int len) {
            return len == 0 ? -1 : Math.max(0, 1 - edits / (double) len);
        }

        /** "half=0.875 full=0.700 lcp=7 spec_len=16 half_len=8 final_len=31": numbers only, no text */
        public String numbers() {
            return "half=" + three(half()) + " full=" + three(full()) + " lcp=" + commonPrefix
                    + " spec_len=" + specLen + " half_len=" + halfLen + " final_len=" + finalLen;
        }
    }

    static String three(double v) {
        return v < 0 ? "-1" : String.format(Locale.ROOT, "%.3f", v);
    }

    public static Result compare(String speculative, String finalText) {
        int[] s = normalise(speculative), f = normalise(finalText);
        if (!hasLetterOrDigit(s)) s = new int[0];   //marks only: nothing to compare (half = full = -1)
        int half = halfLength(s);
        int lcp = 0;
        while (lcp < s.length && lcp < f.length && s[lcp] == f[lcp]) lcp++;
        //one pass: row i holds the distances of s[0..i) to every prefix of f; the row at the half is read on the way
        int[] prev = new int[f.length + 1], cur = new int[f.length + 1];
        for (int j = 0; j <= f.length; j++) prev[j] = j;
        int halfEdits = half == 0 ? 0 : -1;
        for (int i = 1; i <= s.length; i++) {
            cur[0] = i;
            for (int j = 1; j <= f.length; j++) {
                int v = prev[j - 1] + (s[i - 1] == f[j - 1] ? 0 : 1);
                if (prev[j] + 1 < v) v = prev[j] + 1;
                if (cur[j - 1] + 1 < v) v = cur[j - 1] + 1;
                cur[j] = v;
            }
            int[] t = prev; prev = cur; cur = t;
            if (i == half) halfEdits = min(prev);
        }
        return new Result(s.length, half, f.length, halfEdits, min(prev), lcp);
    }

    private static boolean hasLetterOrDigit(int[] a) {
        for (int cp : a) if (Character.isLetterOrDigit(cp)) return true;
        return false;
    }

    private static int min(int[] a) {
        int m = a[0];
        for (int v : a) if (v < m) m = v;
        return m;
    }

    /** the letters, digits and combining marks of the text as code points (see the class comment) */
    static int[] normalise(String text) {
        if (text == null || text.isEmpty()) return new int[0];
        String t = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        int[] out = new int[Math.min(MAX_CHARS, t.length())];
        int n = 0;
        for (int i = 0; i < t.length() && n < out.length; ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp) || isMark(cp)) out[n++] = cp;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    static boolean isMark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    /** ceil(n / 2), moved on past the combining marks of the last letter in it */
    static int halfLength(int[] s) {
        int h = (s.length + 1) / 2;
        while (h < s.length && isMark(s[h])) h++;
        return h;
    }

    /**
     * The numbers of the 16 samples spread evenly over the audio heard ahead, kept to tell whether a later recording
     * starts with the same audio (a recording that was never handed on must not be compared with the next one).
     */
    static final int PROBES = 16;

    public static float[] probes(float[] audio) {
        float[] p = new float[PROBES];
        if (audio == null || audio.length == 0) return p;
        for (int i = 0; i < PROBES; i++) p[i] = audio[(int) ((long) i * (audio.length - 1) / (PROBES - 1))];
        return p;
    }

    /** true when the first aheadLength samples of whole are the audio the probes were read from */
    public static boolean startsWith(float[] whole, int aheadLength, float[] probes) {
        if (whole == null || probes == null || probes.length != PROBES || aheadLength <= 0 || aheadLength > whole.length) return false;
        for (int i = 0; i < PROBES; i++) {
            if (Float.compare(whole[(int) ((long) i * (aheadLength - 1) / (PROBES - 1))], probes[i]) != 0) return false;
        }
        return true;
    }
}
