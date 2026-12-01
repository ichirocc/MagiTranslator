package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.List;

/**
 * Whisper decoding loops (plain Java, tested by DecodeLoopTest). Device logs (magi.27, 2026-12-02) showed decodes of 105
 * and 240+ tokens for a few words of speech: the tail repeated one short pattern until the length cap, 0.4-1 s a token.
 */
public final class DecodeLoop {
    private DecodeLoop() {}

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
