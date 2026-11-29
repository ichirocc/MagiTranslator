package nie.translator.rtranslator.voice_translation.neural_networks;

/** Pure-Java policy for keeping ONNX Runtime's shared CPU pool bounded on mobile devices. */
public final class OrtThreadPolicy {
    private static final int MAX_INTRA_OP_THREADS = 4;

    private OrtThreadPolicy() {}

    public static ThreadCounts forAvailableProcessors(int availableProcessors) {
        int processors = Math.max(1, availableProcessors);
        // Leave one logical processor for audio capture, UI, and the operating system when possible.
        int intraOp = Math.max(1, Math.min(MAX_INTRA_OP_THREADS, processors - 1));
        return new ThreadCounts(intraOp, 1);
    }

    public static final class ThreadCounts {
        public final int intraOp;
        public final int interOp;

        private ThreadCounts(int intraOp, int interOp) {
            this.intraOp = intraOp;
            this.interOp = interOp;
        }
    }
}
