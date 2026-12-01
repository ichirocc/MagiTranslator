package ai.onnxruntime;

/** Drop-in replacement: a process-wide environment (no native state). */
public final class OrtEnvironment implements AutoCloseable {
    static {
        System.loadLibrary("rtranslator_native");
    }

    private static final OrtEnvironment INSTANCE = new OrtEnvironment();

    private OrtEnvironment() {}

    public static OrtEnvironment getEnvironment() { return INSTANCE; }
    public static OrtEnvironment getEnvironment(OrtLoggingLevel level) { return INSTANCE; }
    public static OrtEnvironment getEnvironment(String name) { return INSTANCE; }
    public static OrtEnvironment getEnvironment(OrtLoggingLevel level, String name) { return INSTANCE; }

    /** The global intra-op thread count becomes the interpreter's worker count (results do not depend on it). */
    public static synchronized OrtEnvironment getEnvironment(OrtLoggingLevel level, String name, ThreadingOptions options) {
        if (options != null && options.intraOp > 0) nativeSetThreads(options.intraOp);
        return INSTANCE;
    }

    public static final class ThreadingOptions implements AutoCloseable {
        int intraOp;
        public ThreadingOptions() {}
        public void setGlobalIntraOpNumThreads(int n) { intraOp = n; }
        public void setGlobalInterOpNumThreads(int n) {}
        public void setGlobalSpinControl(boolean allowSpinning) {}
        public void setGlobalDenormalAsZero() {}
        @Override public void close() {}
    }

    private static native void nativeSetThreads(int n);

    public OrtSession createSession(String modelPath) throws OrtException {
        return new OrtSession(modelPath, 99);
    }

    public OrtSession createSession(String modelPath, OrtSession.SessionOptions options) throws OrtException {
        return new OrtSession(modelPath, options == null ? 99 : options.optLevel);
    }

    /** A model given as bytes (android-vad's Silero model from the assets): loaded from a temporary file. */
    public OrtSession createSession(byte[] model) throws OrtException { return createSession(model, null); }

    public OrtSession createSession(byte[] model, OrtSession.SessionOptions options) throws OrtException {
        java.io.File f = null;
        try {
            f = java.io.File.createTempFile("ort-model", ".onnx");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(model); }
            return createSession(f.getAbsolutePath(), options);
        } catch (java.io.IOException e) {
            throw new OrtException(OrtException.OrtErrorCode.ORT_FAIL, "cannot stage the model: " + e.getMessage());
        } finally {
            if (f != null) f.delete();   // the interpreter keeps what it needs in memory
        }
    }

    @Override public void close() {}
}
