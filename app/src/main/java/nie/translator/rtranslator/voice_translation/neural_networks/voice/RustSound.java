package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Setting rustFlow: {@link Voicing}, {@link AutoCut#goesOn}, {@link MissedVoice#louder} and
 * {@link HighPass#run} answered by Rust
 * (flow::sound). Java still answers every short sound and differences are counted; a long one is heard by Rust alone
 * (15 s would take the time twice). After a failure Java answers again.
 */
final class RustSound {
    private RustSound() {}

    private static volatile boolean on;
    private static volatile boolean failed;
    private static long asked, different;
    /** a sound up to this many samples is answered by both */
    static final int BOTH_MAX_SAMPLES = 32000;

    static void set(boolean rust) { on = rust && !failed; }

    static boolean on() { return on; }

    /** below 0: Java answers */
    static double periodicity(float[] audio, int sampleRate) {
        try { return nativePeriodicity(audio, sampleRate); } catch (Throwable e) { return off(); }
    }

    static double periodicity(short[] buffer, int begin, int end, int sampleRate) {
        try { return nativePeriodicityShort(buffer, begin, end, sampleRate); } catch (Throwable e) { return off(); }
    }

    /** 1, 0, or below 0: Java answers */
    static int goesOn(float[] part, float[] voices, int sampleRate) {
        try { return nativeGoesOn(part, voices, sampleRate); } catch (Throwable e) { return (int) off(); }
    }

    static boolean louder(short[] window) {
        try { return nativeLouder(window); } catch (Throwable e) { return off() > 0; }
    }

    static boolean highPass(double[] filter, float[] buffer, short[] copy, int offset, int n, float gain) {
        try { return nativeHighPass(filter, buffer, copy, offset, n, gain); } catch (Throwable e) { return off() > 0; }
    }

    private static double off() {
        on = false;
        failed = true;
        return -1;
    }

    static synchronized void count(boolean same) { asked++; if (!same) different++; }

    static synchronized String line() { return asked == 0 && !failed ? "" : ", sounds asked=" + asked + " different=" + different + (failed ? " off" : ""); }

    static native double nativePeriodicity(float[] audio, int sampleRate);
    static native double nativePeriodicityShort(short[] buffer, int begin, int end, int sampleRate);
    static native int nativeGoesOn(float[] part, float[] voices, int sampleRate);
    static native boolean nativeLouder(short[] window);
    static native boolean nativeHighPass(double[] filter, float[] buffer, short[] copy, int offset, int n, float gain);
}
