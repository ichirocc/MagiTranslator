package nie.translator.rtranslator.voice_translation.neural_networks;

import android.util.Log;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtLoggingLevel;
import ai.onnxruntime.OrtSession;

/** Owns the app-wide ONNX Runtime environment and opts app-managed sessions into its shared pools. */
public final class OrtRuntimeConfig {
    private static final String TAG = "ort-threads";
    private static final Object LOCK = new Object();

    private static volatile OrtEnvironment environment;
    private static volatile boolean sharedThreadPoolEnabled;

    private OrtRuntimeConfig() {}

    /** Call before VAD, Whisper, translation, or model-checking code can initialize ORT. */
    public static void initialize() {
        try {
            getEnvironment();
        } catch (RuntimeException | LinkageError error) {
            // Do not make Application startup fail if the native runtime cannot be loaded here.
            // The normal inference entry point will retry and surface the usual model error.
            Log.w(TAG, "early ONNX Runtime initialization deferred", error);
        }
    }

    public static OrtEnvironment getEnvironment() {
        OrtEnvironment current = environment;
        if (current != null) return current;
        synchronized (LOCK) {
            if (environment != null) return environment;

            OrtEnvironment.ThreadingOptions threadingOptions = null;
            try {
                OrtThreadPolicy.ThreadCounts counts = OrtThreadPolicy.forAvailableProcessors(
                        Runtime.getRuntime().availableProcessors());
                threadingOptions = new OrtEnvironment.ThreadingOptions();
                // 0 = the native library's own count: on the Tensor G5 (1 big + 5 mid + 2 little cores) the Rust
                // interpreter uses the capable cores minus one for audio / UI (5), where this generic policy gave 4
                threadingOptions.setGlobalIntraOpNumThreads(0);
                threadingOptions.setGlobalInterOpNumThreads(counts.interOp);
                threadingOptions.setGlobalSpinControl(false);
                environment = OrtEnvironment.getEnvironment(
                        OrtLoggingLevel.ORT_LOGGING_LEVEL_WARNING,
                        "magi-translator",
                        threadingOptions);
                sharedThreadPoolEnabled = true;
                Log.i(TAG, "shared CPU pool enabled: intra-op=native default (generic policy " + counts.intraOp + ")"
                        + ", inter-op=" + counts.interOp);
            } catch (IllegalStateException alreadyInitialized) {
                // ORT allows threading options only on the first environment creation.
                // Reuse an environment created by a dependency, but do not disable per-session pools.
                environment = OrtEnvironment.getEnvironment();
                sharedThreadPoolEnabled = false;
                Log.w(TAG, "ORT was initialized before app thread policy; using session defaults");
            } catch (Exception configurationFailure) {
                // Keep inference available if this ORT build/device rejects global pool settings.
                environment = OrtEnvironment.getEnvironment();
                sharedThreadPoolEnabled = false;
                Log.w(TAG, "shared ORT pool unavailable; using session defaults", configurationFailure);
            } finally {
                if (threadingOptions != null) {
                    threadingOptions.close();
                }
            }
            return environment;
        }
    }

    /** Uses the environment pool only when this class successfully created it with global options. */
    public static void configureSessionOptions(OrtSession.SessionOptions options) throws OrtException {
        getEnvironment();   //magi.214: the environment (and the decision on the shared pool) first: before it, the flag was false
        if (sharedThreadPoolEnabled) {
            options.disablePerSessionThreads();
        }
    }

    static boolean isSharedThreadPoolEnabled() {
        return sharedThreadPoolEnabled;
    }
}
