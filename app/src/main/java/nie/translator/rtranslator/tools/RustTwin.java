package nie.translator.rtranslator.tools;

/**
 * Setting rustFlow: a state machine of the conversation in Rust (flow::row) beside its Java object ({@link HandedParts},
 * {@link InstantRow}) or a rule ({@link TurnRule}, flow::turn). It gets every call, and whether it answers the same and is in the same place is counted; the Java
 * object's answer is used. Numbers only. Called under the lock of its object.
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

    /** @param mine what the Java object answered and holds after the call, in the order of nativeAsk's out */
    void compare(int what, long a, long b, long c, long d, long... mine) {
        if (rust == 0) return;
        boolean same = false, ok = false;
        try {
            ok = nativeAsk(rust, what, new long[]{a, b, c, d}, out);
            same = java.util.Arrays.equals(mine, out);
        } catch (Throwable ignored) {}
        synchronized (RustTwin.class) {
            if (!ok) failed = true;
            asked[kind]++;
            if (ok && !same) {
                different[kind]++;
                if (firstOne == null) firstOne = NAMES[kind] + " " + what + " java " + java.util.Arrays.toString(mine) + " rust " + java.util.Arrays.toString(out);
            }
        }
        if (!same) close();   //no longer in the same place
    }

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
