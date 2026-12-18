package ai.onnxruntime;

/**
 * Whisper's greedy decode loop run natively in one call (rtranslator-native/src/whisper_decode.rs): the port of
 * Recognizer's per-token Java loop. Same tokens and scores; a finished row leaves the batch and the rows' logits are
 * processed in parallel, and no logits are copied to Java.
 */
public final class WhisperDecoder {
    private WhisperDecoder() {}

    public static final int MODE_NO_TIMESTAMPS = 0, MODE_NEPALI = 1, MODE_RAW = 2;

    public static final class Result {
        public final int[][] tokens;
        public final double[] logprobSum, noSpeech;
        public final int[] scored;
        public final boolean[] hitMax, looped;
        public final int steps;
        public final long ms, maxMs;

        Result(Object[] r, int batch) {
            double[] s = (double[]) r[2];
            tokens = new int[batch][];
            logprobSum = new double[batch]; noSpeech = new double[batch]; scored = new int[batch];
            hitMax = new boolean[batch]; looped = new boolean[batch];
            for (int i = 0; i < batch; i++) {
                tokens[i] = (int[]) r[i];
                logprobSum[i] = s[5 * i]; scored[i] = (int) s[5 * i + 1]; noSpeech[i] = s[5 * i + 2];
                hitMax[i] = s[5 * i + 3] != 0; looped[i] = s[5 * i + 4] != 0;
            }
            steps = (int) s[10]; ms = Math.round(s[11]); maxMs = Math.round(s[12]);
        }
    }

    /**
     * @param encoderKV the cache initializer's outputs, key and value per layer (native tensors, batch = prefixes.length)
     * @param prefixes the rows' forced prefixes, all of one length
     * @param modes per row: MODE_NO_TIMESTAMPS, MODE_NEPALI (with neMask, one byte per token) or MODE_RAW
     */
    public static Result decode(OrtSession decoder, OnnxTensor[] encoderKV, int[][] prefixes, int[] modes, byte[] neMask,
                                int maxTokens, boolean prefixAtOnce) throws OrtException {
        long[] enc = new long[encoderKV.length];
        for (int i = 0; i < enc.length; i++) {
            enc[i] = encoderKV[i].nativeHandle();
            if (enc[i] == 0) throw new OrtException("encoder cache tensor is not native");
        }
        int batch = prefixes.length;
        int per = prefixes[0].length;
        int[] flat = new int[batch * per];
        for (int r = 0; r < batch; r++) {
            if (prefixes[r].length != per) throw new OrtException("prefixes of different lengths");
            System.arraycopy(prefixes[r], 0, flat, r * per, per);
        }
        Object[] r;
        decoder.runLock().lock();
        try {
            long h = decoder.nativeHandle();
            if (h == 0) throw new OrtException("session is closed");
            r = nativeDecode(h, enc, flat, batch, modes, neMask, maxTokens, prefixAtOnce);
        } finally {
            decoder.runLock().unlock();
        }
        return new Result(r, batch);
    }

    /**
     * The vocabulary's bytes for the Nepali rows (MODE_NEPALI): the decode then picks the best token that keeps the
     * transcript whole UTF-8 (whisper_decode.rs ne_utf8_advance). Token t is bytes[ends[t - 1]..ends[t]] (ends[-1] = 0).
     * Given once, when the detokenizer is loaded; until then the transcript is not checked.
     */
    public static void setTokenBytes(byte[] bytes, int[] ends) throws OrtException {
        nativeSetTokenBytes(bytes, ends);
    }

    private static native void nativeSetTokenBytes(byte[] bytes, int[] ends) throws OrtException;

    private static native Object[] nativeDecode(long session, long[] encoderKV, int[] prefixes, int batch, int[] modes,
                                                byte[] neMask, int maxTokens, boolean prefixAtOnce);
}
