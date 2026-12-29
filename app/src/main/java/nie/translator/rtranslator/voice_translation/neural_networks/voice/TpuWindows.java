package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * A part longer than the TPU encoder's 10 s, heard through windows that overlap: the features are made once over the
 * whole part, the encoder runs on each window, and its outputs are joined in the middle of each overlap, so that every
 * frame kept has sound on both sides. The decoder then writes the part in one go, as after the CPU encoder.
 * FLEURS ja, 9.7-22 s: ColabMagi asr/tpu_windows.py. No Android in here (TpuWindowsTest).
 */
final class TpuWindows {
    /** frames of 10 ms: one window, the least overlap of two, the longest part (the CPU takes one beyond) */
    static final int T = 1000, OVERLAP = 400, LONGEST = 3000;
    /** the windows start at multiples of this many frames: of every encoder's step (Japanese 8 input frames to an output frame, Nepali 4) */
    static final int STEP = 8;

    interface Encoder {
        /** output [T / step][d] for features [T][mels] and mask [T]; null: failed */
        float[] run(float[] x, float[] mask, int frames);
    }

    private TpuWindows() { }

    /** first frame of each window over {@code frames}: multiples of STEP, evenly spread; the last reaches the end */
    static int[] starts(int frames) {
        if (frames <= T) return new int[]{0};
        int n = (frames - OVERLAP + T - OVERLAP - 1) / (T - OVERLAP), last = (frames - T + STEP - 1) / STEP * STEP;
        int[] s = new int[n];
        for (int i = 0; i < n; i++) s[i] = last * i / (n - 1) / STEP * STEP;
        return s;
    }

    /** output frames of {@code frames} input frames, {@code step} of them to one */
    static int outFrames(int frames, int step) { return (frames - 1) / step + 1; }

    /** features [frames or more][mels] of a whole part to the encoder's output [outFrames][d]; null when a window failed */
    static float[] encode(float[] x, int frames, int mels, int d, int step, Encoder encoder) {
        int[] s = starts(frames);
        int out = outFrames(frames, step);
        float[] all = new float[out * d];
        for (int i = 0; i < s.length; i++) {
            int n = Math.min(T, frames - s[i]);
            float[] w = new float[T * mels], mask = new float[T];
            System.arraycopy(x, s[i] * mels, w, 0, n * mels);
            java.util.Arrays.fill(mask, 0, n, 1f);
            float[] y = encoder.run(w, mask, n);
            if (y == null || y.length < T / step * d) return null;
            int from = i == 0 ? 0 : (s[i - 1] + T + s[i]) / 2 / step;
            int to = i == s.length - 1 ? out : (s[i] + T + s[i + 1]) / 2 / step;
            System.arraycopy(y, (from - s[i] / step) * d, all, from * d, (to - from) * d);
        }
        return all;
    }
}
