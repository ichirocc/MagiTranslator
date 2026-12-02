package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Where a manual recording is cut into parts while the speaker goes on (simultaneous translation). Plain Java. */
public class PhraseSplitTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    /**
     * Replays a talk on the recorder's rule, 32 ms blocks: speech[i] says whether block i holds near speech.
     * Returns the part lengths in blocks, the last one (the recording's end) negative when it is silence only.
     */
    static java.util.List<Integer> replay(boolean[] speech) {
        final int rate = 16000, block = 512;
        long t0 = 1_000_000, lastSpeech = 0, lastCut = 0;
        int partStart = 0;
        java.util.List<Integer> parts = new java.util.ArrayList<>();
        for (int i = 0; i < speech.length; i++) {
            long now = t0 + i * 32L;
            if (speech[i]) lastSpeech = now;
            if (lastSpeech != 0 && now - lastSpeech > PhraseSplit.END_PAUSE_MILLIS) {
                parts.add(PhraseSplit.saidSinceCut(lastSpeech, lastCut) ? i - partStart : -(i - partStart));
                return parts;
            }
            if (PhraseSplit.shouldCut(now, lastSpeech, lastCut, (i - partStart) * block, rate)) {
                parts.add(i - partStart);
                lastCut = now;
                partStart = i - PhraseSplit.leadInSamples((i - partStart) * block, rate) / block;
            }
        }
        parts.add(speech.length - partStart);
        return parts;
    }

    /** blocks of 32 ms: speech for s ms, then silence for q ms, repeated */
    static boolean[] talk(int[]... pieces) {
        java.util.List<Boolean> b = new java.util.ArrayList<>();
        for (int[] p : pieces) {
            for (int i = 0; i < p[0] / 32; i++) b.add(true);
            for (int i = 0; i < p[1] / 32; i++) b.add(false);
        }
        boolean[] out = new boolean[b.size()];
        for (int i = 0; i < out.length; i++) out[i] = b.get(i);
        return out;
    }

    public static void main(String[] args) {
        // three sentences with 1 s pauses, then the speaker stops: three parts, the end is silence only
        java.util.List<Integer> p = replay(talk(new int[]{3000, 1000}, new int[]{2500, 1000}, new int[]{4000, 2000}));
        yes(p.size() == 4 && p.get(3) < 0, "three sentences -> three parts, the silence after the last is not recognised: " + p);
        // short pauses inside a sentence (0.3 s) do not cut
        p = replay(talk(new int[]{1000, 300}, new int[]{1000, 300}, new int[]{1000, 2000}));
        yes(p.size() == 2 && p.get(1) < 0, "pauses of 0.3 s inside a sentence: one part: " + p);
        // a short reply then a pause: not cut alone (shorter than MIN_PART_MILLIS), joined with what follows
        p = replay(talk(new int[]{600, 1000}, new int[]{3000, 2000}));
        yes(p.size() == 2 && p.get(1) < 0, "「はい、」 (0.6 s) stays with the next sentence: " + p);
        // a single sentence then silence: handed on at the 0.8 s pause (0.7 s before the recording ends), the end is silence
        p = replay(talk(new int[]{2500, 2000}));
        yes(p.size() == 2 && p.get(0) > 0 && p.get(1) < 0, "one sentence: handed on at the pause, not at the end: " + p);
        // a tap while the speaker is still talking: the end carries the speech after the last cut
        p = replay(talk(new int[]{3000, 1000}, new int[]{2000, 0}));
        yes(p.size() == 2 && p.get(1) > 0, "a tap during speech: the last part is the end's audio: " + p);
        yes(!PhraseSplit.shouldCut(5000, 0, 0, 16000 * 5, 16000), "nothing said: no cut");
        yes(PhraseSplit.leadInSamples(100, 16000) == 100, "lead-in never longer than the part");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
