package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.os.Process;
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
import nie.translator.rtranslator.tools.NoiseGuard;

/**
 * Setting noiseReducer (on by default): in a noisy place, the Japanese recognition hears the sound half as it came and
 * half with the noise taken out (DPDFNet-4 by Ceva, Apache-2.0; rtranslator-native src/denoise.rs, where the steps are
 * explained). In a quiet place nothing changes and nothing is worked out. A voice so loud that the microphone cut it off
 * (1% of the samples at the top) is heard as it came: the reducer took it for no voice. Most of the work is done while the person
 * speaks ({@link #feed}); when a phone is too slow for it, or memory is short, the sound goes on as it came.
 * Measured in ColabMagi (asr/denoise.py).
 * Setting noiseGuard (trial, off): the work goes before the app's other threads, and other work rests before it is given up
 * ({@link NoiseGuard}); the end of a recording does not wait for the piece being worked on.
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
                if (!enabled(c) || !ParakeetJa.enabled(c) || !ensureLoaded(c)) return;
                boolean guard = guarded(c);
                long wall = SystemClock.elapsedRealtime(), cpu = SystemClock.currentThreadTimeMillis();
                boolean fast = first(guard, () -> nativeFeed(handle, pcm));
                wall = SystemClock.elapsedRealtime() - wall;
                cpu = SystemClock.currentThreadTimeMillis() - cpu;
                float pace = nativePace(handle);
                //much less than 100%: other threads had the cores; near 100%: the core itself is slow (heat, a small core)
                String had = "pace " + pace + ", the last piece " + wall + " ms, on a core for " + (wall > 0 ? Math.min(100, 100 * cpu / wall) : 100) + "% of it";
                long off = RETRY_MS;
                if (guard && (fast || pace >= TOO_SLOW)) {   //otherwise not slow but an error: as without the guard
                    NoiseGuard.Step step = NoiseGuard.live().after(now(), pace);
                    if (step == NoiseGuard.Step.REST_OTHERS) Log.i(TAG, "slow (" + had + "): other work rests");
                    if (step != NoiseGuard.Step.STOP) return;
                    off = NoiseGuard.live().offMs();
                } else if (fast) return;
                Log.i(TAG, "too slow (" + had + "): the sound goes on as it came for " + off / 1000 + " s");
                close();
                retryAt = SystemClock.elapsedRealtime() + off;
            } finally {
                feeding.set(false);
            }
        });
    }

    /** as denoise.rs, a little under it for the rounding */
    private static final float TOO_SLOW = 0.799f;

    private static boolean guarded(Context c) {
        boolean on = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(NoiseGuard.KEY, false);
        if (!on) NoiseGuard.live().forget();
        return on;
    }

    /** the clock of {@link NoiseGuard#othersRest} */
    private static long now() { return System.nanoTime() / 1_000_000; }

    /** with {@code guard} the work on this thread goes before the others; afterwards the thread is as it was (threads
     *  made by a thread take its priority over: the native workers must not) */
    private static <T> T first(boolean guard, java.util.function.Supplier<T> work) {
        if (!guard) return work.get();
        int me = Process.myTid(), before = Process.getThreadPriority(me);
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO); } catch (SecurityException ignored) { }   //not allowed: as it is
        try {
            return work.get();
        } finally {
            try { Process.setThreadPriority(before); } catch (SecurityException ignored) { }
        }
    }

    /** what the recognizer should hear: the same array when nothing is to be changed, null when nobody speaks */
    @Nullable
    static float[] heard(Context c, @NonNull float[] pcm) {
        if (!enabled(c) || !ensureLoaded(c)) return pcm;
        long t0 = SystemClock.elapsedRealtime();
        boolean guard = guarded(c);
        float[] y = first(guard, () -> nativeHeard(handle, pcm, guard));
        if (y == null) return pcm;
        Log.i(TAG, pcm.length / 16 + " ms of audio, " + (y.length == 0 ? "no voice" : "noise reduced") + ", "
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
        NoiseGuard.live().forget();
    }

    private static native long nativeLoad(byte[] file);
    private static native boolean nativeFeed(long handle, float[] pcm);
    private static native float[] nativeHeard(long handle, float[] pcm, boolean hurry);
    private static native float nativePace(long handle);
    private static native void nativeFree(long handle);
}
