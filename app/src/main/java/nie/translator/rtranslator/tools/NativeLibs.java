package nie.translator.rtranslator.tools;

/**
 * Loads the app's native code. The C++ build has one library per part (bergamot_translator_interface,
 * fasttext-lib, ...); the Rust build (./gradlew -Pnative=rust, rtranslator-native) has all of them, ONNX
 * Runtime's replacement included, in librtranslator_native.so. Whichever the APK contains is used.
 * (No BuildConfig here: this class is also compiled by the pure-Java tests.)
 */
public final class NativeLibs {
    private NativeLibs() {}

    public static final String RUST = "rtranslator_native";
    private static volatile Boolean rust;

    /** True when the APK carries the Rust library (checked once). */
    public static synchronized boolean isRust() {
        if (rust == null) {
            boolean r;
            try {
                System.loadLibrary(RUST);
                r = true;
            } catch (UnsatisfiedLinkError e) {
                r = false;
            }
            rust = r;
        }
        return rust;
    }

    /** System.loadLibrary of the C++ library {@code cppName}, or nothing more in the Rust build. */
    public static void load(String cppName) {
        if (!isRust()) System.loadLibrary(cppName);
    }
}
