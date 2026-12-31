package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import nie.translator.rtranslator.voice_translation.neural_networks.AiCoreGate;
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
 * Too slow (on a hot phone the clock falls: device log magi.638, pace 0.49 to 0.81 in 40 s with a whole core): first only loud
 * noise is worked on (denoise.rs LOUD_DB), where the reducer does nearly all its good, until the phone is cool again; the
 * reducer stops only when even that cannot keep up with the speaker, and then for a minute.
 * Measured in ColabMagi (asr/denoise.py).
 * Setting noiseGuard (trial, off): the work goes before the app's other threads, and other work rests before it is given up
 * ({@link NoiseGuard}).
 * The end of a recording does not wait for the work being done while the person spoke: it stops within 10 ms, and what is
 * left is worked out at the end, when it takes less than 0.7 s (denoise.rs).
 */
public final class NoiseReducer {
    private static final String TAG = "noise_reducer";
    public static final String KEY = "noiseReducer";
    private static final String FILE = "/denoise/dpdfnet4.onnx";
    /** the file while it is read, and the network made from it */
    private static final long BYTES = 40L << 20;
    /** too slow, too little memory or not loadable: not tried again for this long */
    private static final long RETRY_MS = 5 * 60_000L;
    /** off for this long when even loud noise alone cannot be kept up with */
    private static final long LOUD_OFF_MS = 60_000L;
    /** loud noise only: slower than this (time for the time of the sound) and the speaker is not kept up with */
    private static final float KEEPS_UP = 1f;
    /** the recording so far is handed over this often */
    static final long FEED_EVERY_MS = 500;

    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, TAG));
    private static final AtomicBoolean feeding = new AtomicBoolean();
    private static volatile long handle = 0;
    private static volatile long retryAt = 0;
    /** only loud noise is worked on, since loudSince */
    private static volatile boolean loudOnly;
    private static volatile long loudSince;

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
                if (loudOnly && SystemClock.elapsedRealtime() - loudSince >= RETRY_MS && AiCoreGate.thermal() <= 0) {
                    loudOnly(false);
                    Log.i(TAG, "cool again (" + had + "): all noise is worked on again");
                }
                long off = RETRY_MS;
                if (guard && (fast || pace >= TOO_SLOW)) {   //otherwise not slow but an error: as without the guard
                    NoiseGuard.Step step = NoiseGuard.live().after(now(), pace);
                    if (step == NoiseGuard.Step.REST_OTHERS) Log.i(TAG, "slow (" + had + "): other work rests");
                    if (step != NoiseGuard.Step.STOP) return;
                    off = NoiseGuard.live().offMs();
                } else if (fast) return;
                if (guard || pace >= TOO_SLOW) {   //too slow, not an error
                    if (!loudOnly) {
                        loudOnly(true);
                        Log.i(TAG, "too slow (" + had + "): only loud noise is worked on until the phone is cool again");
                        return;
                    }
                    if (!guard) {
                        if (pace < KEEPS_UP) return;
                        off = LOUD_OFF_MS;
                    }
                }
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

    private static void loudOnly(boolean on) {
        loudOnly = on;
        loudSince = SystemClock.elapsedRealtime();
        NoiseGuard.live().forget();
        if (handle != 0) nativeLoudOnly(handle, on);
    }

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
        nie.translator.rtranslator.plamo.PlamoEngine.noiseReduction(true);   //a translation leaves it a core
        try {
            return guard ? raised(work) : work.get();
        } finally {
            nie.translator.rtranslator.plamo.PlamoEngine.noiseReduction(false);
        }
    }

    private static <T> T raised(java.util.function.Supplier<T> work) {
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
        float[] y = first(guard, () -> nativeHeard(handle, pcm, true));
        if (y == null) return pcm;
        Log.i(TAG, pcm.length / 16 + " ms of audio, " + (y.length == 0 ? "no voice" : "noise reduced") + ", "
                + (SystemClock.elapsedRealtime() - t0) + " ms after its end, pace " + nativePace(handle));
        return y.length == 0 ? null : y;
    }

    /**
     * Whether the reducer worked on this sound and a voice was left; false when it has no opinion (a quiet place, off, too
     * far behind). The work is kept, so the recogniser's own question about the same sound costs next to nothing.
     */
    static boolean leavesVoice(Context c, @NonNull float[] pcm) {
        if (!ParakeetJa.enabled(c)) return false;
        float[] y = heard(c, pcm);
        return y != null && y != pcm;
    }

    private static synchronized boolean ensureLoaded(Context c) {
        if (handle != 0) return true;
        if (!nie.translator.rtranslator.tools.NativeLibs.available()) return false;
        long t0 = SystemClock.elapsedRealtime();
        if (MemoryGuard.hasRoomFor(c, BYTES)) {
            try (InputStream in = NoiseReducer.class.getResourceAsStream(FILE)) {
                if (in != null) handle = nativeLoad(in.readAllBytes());
                if (handle != 0 && loudOnly) nativeLoudOnly(handle, true);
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
    private static native void nativeLoudOnly(long handle, boolean on);
    private static native void nativeFree(long handle);
}
