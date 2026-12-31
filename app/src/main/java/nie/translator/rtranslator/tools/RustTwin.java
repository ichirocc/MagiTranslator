package nie.translator.rtranslator.tools;

/**
 * Setting rustFlow (always on): a state machine of the conversation in Rust (flow::row) behind its Java object ({@link HandedParts},
 * {@link InstantRow}) or a rule ({@link TurnRule}, flow::turn). It gets every call and its answer is the one used. The Java
 * object goes on beside it, compared until the first difference, and answers when Rust fails. Numbers only. Called under the lock of its object.
 */
final class RustTwin {
    static final int PARTS = 0, ROW = 1, TURN = 2;
    private static final String[] NAMES = {"parts", "listening row", "turns"};

    private static boolean failed;
    private static final long[] asked = new long[3], different = new long[3];
    private static String firstOne;

    private final int kind;
    private long rust;
    private final long[] out = new long[8];

    private RustTwin(int kind) { this.kind = kind; }

    /** null: off */
    static synchronized RustTwin create(int kind) {
        if (failed) return null;
        RustTwin t = new RustTwin(kind);
        try {
            t.rust = nativeNew(kind);
        } catch (Throwable e) {   //a native library of before
            failed = true;
        }
        return t.rust == 0 ? null : t;
    }

    /** the Java object was somewhere else once: it is not compared any more */
    private boolean apart;

    /**
     * @param mine what the Java object answered and holds after the call, in the order of nativeAsk's out
     * @return the same by Rust, the one to use; {@code mine} when Rust failed
     */
    long[] ask(int what, long a, long b, long c, long d, long... mine) {
        if (rust == 0) return mine;
        boolean ok = false;
        try {
            ok = nativeAsk(rust, what, new long[]{a, b, c, d}, out);
        } catch (Throwable ignored) {}
        synchronized (RustTwin.class) {
            if (!ok) failed = true;
            if (ok && !apart) {
                asked[kind]++;
                if (!java.util.Arrays.equals(mine, out)) {
                    apart = kind != TURN;
                    different[kind]++;
                    if (firstOne == null) firstOne = NAMES[kind] + " " + what + " java " + java.util.Arrays.toString(mine) + " rust " + java.util.Arrays.toString(out);
                }
            }
        }
        if (ok) return out;
        close();
        return mine;
    }

    /** Rust answers */
    boolean works() { return rust != 0; }

    void close() {
        long r = rust;
        rust = 0;
        if (r != 0) nativeFree(r);
    }

    static synchronized String line() {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < 3; k++) if (asked[k] > 0) b.append(", ").append(NAMES[k]).append(" asked=").append(asked[k]).append(" different=").append(different[k]);
        if (firstOne != null) b.append(" (").append(firstOne).append(')');
        return b.append(failed ? ", twins off" : "").toString();
    }

    static native long nativeNew(int kind);
    static native void nativeFree(long twin);
    static native boolean nativeAsk(long twin, int what, long[] in, long[] out);
}
