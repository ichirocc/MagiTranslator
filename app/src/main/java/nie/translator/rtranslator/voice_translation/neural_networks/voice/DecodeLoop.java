package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/**
 * Whisper decoding loops (plain Java, tested by DecodeLoopTest). Device logs (magi.27, 2026-12-02) showed decodes of 105
 * and 240+ tokens for a few words of speech: the tail repeated one short pattern until the length cap, 0.4-1 s a token.
 */
public final class DecodeLoop {
    private DecodeLoop() {}

    /**
     * The Nepali rows' whole-UTF-8 rule (whisper_decode.rs ne_utf8_advance; the script filter of MPtranslation): the
     * transcript's bytes must stay a prefix of ASCII and Devanagari text (U+0900-U+097F, E0 A4|A5 80-BF). The mask lets
     * through pieces of a Devanagari letter (a lone E0, "A4 95" without its lead), each fine alone; two that do not fit
     * together (a continuation byte after a whole letter, a letter left unfinished before a space) made invalid UTF-8,
     * U+FFFD on screen, and nepaliHardScore then rejected the whole row. States: 0 at a character start, 1 after E0,
     * 2 after E0 A4|A5; -1: the bytes {@code b[from..to)} cannot continue the text.
     */
    public static int neUtf8Advance(int s, byte[] b, int from, int to) {
        for (int i = from; i < to && s >= 0; i++) {
            int x = b[i] & 0xff;
            if (s == 0 && x < 0x80) s = 0;
            else if (s == 0 && x == 0xE0) s = 1;
            else if (s == 1 && (x == 0xA4 || x == 0xA5)) s = 2;
            else if (s == 2 && x >= 0x80 && x <= 0xBF) s = 0;
            else s = -1;
        }
        return s;
    }

    /**
     * The best token that keeps the transcript ({@code generated} from {@code start}) whole: tokens whose bytes cannot
     * continue it are set to -Infinity in {@code logits}, best first, until the best one fits. EOS always may end the
     * transcript; tokens without bytes are not limited; with no bytes ({@code ends == null}) or a transcript already
     * broken nothing changes. Same choice as whisper_decode.rs constrained_argmax (DecodeLoopTest.nepaliUtf8).
     */
    public static void keepUtf8Whole(float[] logits, byte[] bytes, int[] ends, List<Integer> generated, int start, int eos) {
        if (bytes == null || ends == null) return;
        int s = 0;
        for (int k = start; k < generated.size() && s >= 0; k++) {
            int t = generated.get(k);
            if (t != eos && t >= 0 && t < ends.length) s = neUtf8Advance(s, bytes, t == 0 ? 0 : ends[t - 1], ends[t]);
        }
        if (s < 0) return;
        int best = indexOfLargest(logits);
        while (best != eos && logits[best] > -Float.MAX_VALUE && best < ends.length
                && neUtf8Advance(s, bytes, best == 0 ? 0 : ends[best - 1], ends[best]) < 0) {
            logits[best] = Float.NEGATIVE_INFINITY;
            best = indexOfLargest(logits);
        }
    }

    /** Utils.getIndexOfLargest (the first of equal values; -Float.MAX_VALUE and below never win over index 0). */
    static int indexOfLargest(float[] v) {
        int idx = 0;
        float best = -Float.MAX_VALUE;
        for (int i = 0; i < v.length; i++) if (v[i] > best) { idx = i; best = v[i]; }
        return idx;
    }

    /**
     * If the generated tokens (from index {@code from}) end with one pattern of 1-12 tokens repeated (a single token 6
     * times, 2-3 tokens 4 times, 4-12 tokens 3 times), the number of tokens to drop so that one copy remains; else 0.
     */
    public static int repeatedTail(List<Integer> seq, int from) {
        int len = seq.size() - from;
        // phrases up to 48 tokens: a device log had a 445-token runaway (5 minutes of decoding, then thermal
        // throttling) that repeated a sentence longer than the 12 tokens checked before
        for (int k = 1; k <= 48; k++) {
            int reps = k == 1 ? 6 : k <= 3 ? 4 : 3;
            if (len < k * reps) continue;
            boolean periodic = true;
            for (int i = seq.size() - k * reps; i < seq.size() - k && periodic; i++) {
                if (!seq.get(i).equals(seq.get(i + k))) periodic = false;
            }
            if (periodic) return k * (reps - 1);
        }
        return 0;
    }
}
