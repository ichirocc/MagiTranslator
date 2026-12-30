package nie.translator.rtranslator.tools;

/**
 * Loads the app's native code: librtranslator_native.so (rtranslator-native, Rust), which has every part, ONNX Runtime's
 * replacement included. (No BuildConfig here: this class is also compiled by the pure-Java tests, which have no library.)
 */
public final class NativeLibs {
    private NativeLibs() {}

    private static final String NAME = "rtranslator_native";
    private static volatile Boolean available;

    /** Loads the library; false where it is not there (checked once). */
    public static synchronized boolean available() {
        if (available == null) {
            boolean there;
            try {
                System.loadLibrary(NAME);
                there = true;
            } catch (UnsatisfiedLinkError e) {
                there = false;
            }
            available = there;
        }
        return available;
    }

    /** The older name of {@link #available}, for Recorder.java until its cut rules are in Rust. */
    public static boolean isRust() { return available(); }

    /** Loads the library for a class that cannot do without it; UnsatisfiedLinkError where it is not there. */
    public static void load() {
        System.loadLibrary(NAME);
    }
}
