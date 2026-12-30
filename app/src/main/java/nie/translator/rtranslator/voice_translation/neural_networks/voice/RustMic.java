package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import nie.translator.rtranslator.tools.NativeLibs;

/**
 * Setting rustMic (trial, off by default): the microphone is read by AAudio in Rust (rtranslator-native src/mic.rs)
 * instead of AudioRecord. The first step of moving the sound path into Rust (2026-12-28): AAudio hands each block to
 * a lock-free ring on its own real-time thread, and {@link #read} takes the sound out like
 * {@code AudioRecord.read(..., READ_BLOCKING)}. Mono only: with micBeamform or tvSkip (stereo) AudioRecord is used.
 * Setting rustMicUnprocessed: the UNPROCESSED input (no gain or noise suppression by the device), to measure soft
 * voices with it; otherwise the same source as AudioRecord (MIC, or VOICE_RECOGNITION with micVoiceRecognition).
 */
final class RustMic {
    private static final String TAG = "rust_mic";
    static final String KEY = "rustMic";
    static final String KEY_UNPROCESSED = "rustMicUnprocessed";
    /** AAudio's input presets */
    static final int GENERIC = 1, VOICE_RECOGNITION = 6, UNPROCESSED = 9;

    /** UNPROCESSED is about 14 dB softer than VOICE_RECOGNITION (CDD): below the fixed gate floors (250, 60) even a
     *  normal voice at 1 m never started a recording. +24 dB on the gate's 16-bit copy only (the voice-level thread,
     *  12-28: 2 m 96-99%, 4 m 94-98% started, household sounds 0); the float sound for recognition is left as it is */
    static final float UNPROCESSED_GATE_GAIN = 15.85f;

    private long handle;
    /** applied to the copy the gate and the VAD read */
    final float gateGain;

    private RustMic(long handle, float gateGain) { this.handle = handle; this.gateGain = gateGain; }

    static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, false);
    }

    /** the preset for the settings: UNPROCESSED when asked for, else the one AudioRecord would use */
    static int preset(boolean unprocessed, boolean voiceRecognition) {
        return unprocessed ? UNPROCESSED : voiceRecognition ? VOICE_RECOGNITION : GENERIC;
    }

    /** a started stream, or null (logged; the caller then uses AudioRecord) */
    @Nullable
    static RustMic open(Context c, int sampleRate) {
        if (!NativeLibs.available()) return null;
        android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
        int preset = preset(sp.getBoolean(KEY_UNPROCESSED, false), sp.getBoolean(Recorder.KEY_VOICE_RECOGNITION_SOURCE, false));
        long h;
        try {
            h = nativeOpen(sampleRate, preset);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "not in this build", e);
            return null;
        }
        if (h == 0) { Log.w(TAG, "AAudio did not open; AudioRecord is used"); return null; }
        float gain = preset == UNPROCESSED ? UNPROCESSED_GATE_GAIN : 1f;
        Log.i(TAG, "open: " + (preset == UNPROCESSED ? "UNPROCESSED" : preset == VOICE_RECOGNITION ? "VOICE_RECOGNITION" : "MIC")
                + ", " + sampleRate + " Hz, gate copy x" + gain + (gain != 1f ? " (levels in the gate lines are after this gain)" : ""));
        return new RustMic(h, gain);
    }

    /** as AudioRecord.read(buf, offset, size, READ_BLOCKING); negative when the stream failed */
    int read(float[] buf, int offset, int size) {
        return handle == 0 ? 0 : nativeRead(handle, buf, offset, size);
    }

    /** stops the recording and logs what it recorded and lost */
    void close() {
        long h = handle;
        handle = 0;
        if (h != 0) nativeClose(h);
    }

    private static native long nativeOpen(int sampleRate, int preset);
    private static native int nativeRead(long handle, float[] buf, int offset, int size);
    private static native void nativeClose(long handle);
    private static native String nativeStats(long handle);
}
