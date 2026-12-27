package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.tools.MemoryGuard;

/**
 * Setting noiseReducer (on by default): in a noisy place, the Japanese recognition hears the sound half as it came and
 * half with the noise taken out (DPDFNet-4 by Ceva, Apache-2.0; rtranslator-native src/denoise.rs, where the steps are
 * explained). In a quiet place nothing changes and nothing is worked out. A voice so loud that the microphone cut it off
 * (1% of the samples at the top) is not reduced, which took it for no voice: its cut tops are drawn again instead. Most of the work is done while the person
 * speaks ({@link #feed}); when a phone is too slow for it, or memory is short, the sound goes on as it came.
 * Measured in ColabMagi (asr/denoise.py).
 */
public final class NoiseReducer {
    private static final String TAG = "noise_reducer";
    public static final String KEY = "noiseReducer";
    private static final String FILE = "/denoise/dpdfnet4.onnx";
    /** the file while it is read, and the network made from it */
    private static final long BYTES = 40L << 20;
    /** too slow, too little memory or not loadable: not tried again for this long */
    private static final long RETRY_MS = 5 * 60_000L;
    /** the recording so far is handed over this often */
    static final long FEED_EVERY_MS = 500;

    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, TAG));
    private static final AtomicBoolean feeding = new AtomicBoolean();
    private static volatile long handle = 0;
    private static volatile long retryAt = 0;

    private NoiseReducer() {}

    /** whether recordings should be handed over while they go on */
    public static boolean enabled(Context c) {
        return SystemClock.elapsedRealtime() >= retryAt
                && androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true);
    }

    /** the recording so far, from any thread; left out while the one before is still being worked on */
    public static void feed(Context c, @NonNull float[] pcm) {
        if (!feeding.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                if (enabled(c) && ParakeetJa.enabled(c) && ensureLoaded(c) && !nativeFeed(handle, pcm)) {
                    Log.i(TAG, "too slow (" + nativePace(handle) + " of the sound's length): off for a while");
                    close();
                    retryAt = SystemClock.elapsedRealtime() + RETRY_MS;
                }
            } finally {
                feeding.set(false);
            }
        });
    }

    /** what the recognizer should hear: the same array when nothing is to be changed, null when nobody speaks */
    @Nullable
    static float[] heard(Context c, @NonNull float[] pcm) {
        if (!enabled(c) || !ensureLoaded(c)) return pcm;
        long t0 = SystemClock.elapsedRealtime();
        float[] y = nativeHeard(handle, pcm);
        if (y == null) return pcm;
        Log.i(TAG, pcm.length / 16 + " ms of audio, " + (y.length == 0 ? "no voice" : "changed (noise reduced, or a voice cut off by its loudness drawn again)") + ", "
                + (SystemClock.elapsedRealtime() - t0) + " ms after its end, pace " + nativePace(handle));
        return y.length == 0 ? null : y;
    }

    private static synchronized boolean ensureLoaded(Context c) {
        if (handle != 0) return true;
        if (!nie.translator.rtranslator.tools.NativeLibs.isRust()) return false;
        long t0 = SystemClock.elapsedRealtime();
        if (MemoryGuard.hasRoomFor(c, BYTES)) {
            try (InputStream in = NoiseReducer.class.getResourceAsStream(FILE)) {
                if (in != null) handle = nativeLoad(in.readAllBytes());
            } catch (IOException | UnsatisfiedLinkError e) {   //the file cut short, or a native library of before
                Log.w(TAG, "not loaded: " + e);
            }
        }
        if (handle == 0) retryAt = t0 + RETRY_MS;
        Log.i(TAG, handle == 0 ? "not loaded: the sound goes on as it came" : "loaded in " + (SystemClock.elapsedRealtime() - t0) + " ms, pace " + nativePace(handle));
        return handle != 0;
    }

    /** frees the network; the next noisy recording loads it again */
    static synchronized void close() {
        if (handle != 0) nativeFree(handle);
        handle = 0;
    }

    private static native long nativeLoad(byte[] file);
    private static native boolean nativeFeed(long handle, float[] pcm);
    private static native float[] nativeHeard(long handle, float[] pcm);
    private static native float nativePace(long handle);
    private static native void nativeFree(long handle);
}
