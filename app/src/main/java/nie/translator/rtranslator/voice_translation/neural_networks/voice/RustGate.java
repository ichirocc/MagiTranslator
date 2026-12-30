package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Setting rustFlow: {@link NoiseGate} and {@link GateRelief} answered by Rust (flow::gate). Fed with the same blocks as
 * the Java ones from the start of the recorder; after a failure Java answers again. {@link #release} may come from
 * another thread than the blocks.
 */
final class RustGate {
    private static volatile boolean failed;
    private static long asked, different;

    private long gate;

    /** null with the setting off, or without the native library */
    static RustGate create(boolean on, double ratio) {
        if (!on || failed) return null;
        try {
            RustGate g = new RustGate();
            g.gate = nativeNew(ratio);
            return g.gate == 0 ? null : g;
        } catch (Throwable e) {   //a native library of before
            failed = true;
            return null;
        }
    }

    /** whether a block of this level is near speech; {@code relief} = listening with a button ({@link GateRelief}) */
    synchronized boolean near(double level, boolean relief, boolean java) {
        if (gate == 0) return java;
        int rust = nativeNear(gate, level, relief);
        if (rust < 0) return java;
        boolean near = rust > 0;
        synchronized (RustGate.class) { asked++; if (near != java) different++; }
        return near;
    }

    /** a block of the room's sound, after {@link #near}; {@code relief} as there */
    synchronized void observe(double level, boolean voice, boolean near, boolean relief) {
        if (gate != 0) nativeObserve(gate, level, voice, near, relief);
    }

    synchronized void setCap(double cap) { if (gate != 0) nativeSetCap(gate, cap); }

    synchronized void reset() { if (gate != 0) nativeReset(gate); }

    synchronized void release() {
        long g = gate;
        gate = 0;
        if (g != 0) nativeFree(g);
    }

    static synchronized String line() { return asked == 0 && !failed ? "" : ", near blocks asked=" + asked + " different=" + different + (failed ? " off" : ""); }

    static native long nativeNew(double ratio);
    static native void nativeFree(long gate);
    static native int nativeNear(long gate, double level, boolean relief);
    static native void nativeObserve(long gate, double level, boolean voice, boolean near, boolean relief);
    static native void nativeSetCap(long gate, double cap);
    static native void nativeReset(long gate);
}
