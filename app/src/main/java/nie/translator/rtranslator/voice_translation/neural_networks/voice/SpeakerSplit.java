package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import com.konovalov.vad.silero.Vad;
import com.konovalov.vad.silero.VadSilero;
import com.konovalov.vad.silero.config.FrameSize;
import com.konovalov.vad.silero.config.Mode;
import com.konovalov.vad.silero.config.SampleRate;

import java.io.File;

import nie.translator.rtranslator.tools.MemoryGuard;

/**
 * Setting speakerSplit (off by default): a recording of the automatic microphone in which the next person answered
 * before the end of silence was heard is cut where the voice changes, and each person's words are recognised, told
 * apart by language and translated on their own. The voice model is CAM++ (3D-Speaker, Apache-2.0), run by the native
 * code (rtranslator-native src/speaker.rs, where the steps and the numbers are explained).
 *
 * How a voice sounds is worked out in memory for one recording and forgotten with it: nothing about a voice is
 * stored, logged, sent, compared with an earlier recording or given a name.
 *
 * Off, not downloaded, not loadable, or one voice: the recording goes on whole, as without this class.
 * Used by one thread at a time (all methods are synchronized).
 */
public final class SpeakerSplit {
    private static final String TAG = "speaker_split";
    /** the setting, off by default */
    public static final String KEY = "speakerSplit";
    /** the folder in the app's files, and the model's name there and in ModelSources */
    public static final String DIR = "Speaker";
    public static final String FILE = "Speaker_campplus_zh_en.onnx";
    /** a model that could not be loaded is not tried again for this long */
    private static final long RETRY_MS = 5 * 60_000L;

    private static long handle = 0;
    private static long retryAt = 0;

    private SpeakerSplit() {}

    private static File file(Context c) {
        return new File(new File(c.getFilesDir(), DIR), FILE);
    }

    public static boolean enabled(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, false) && file(c).isFile();
    }

    /** the recording (16 kHz mono) in parts of one voice each, in order; the same array alone when it is not cut.
     *  {@code pausesOnly}: a change of voice without a pause is not looked for (HearBrake) */
    public static synchronized float[][] parts(Context c, float[] pcm, boolean pausesOnly) {
        float[][] whole = {pcm};
        if (pcm.length < SpeakerParts.LEAST_SAMPLES || !ensureLoaded(c)) return whole;
        long t0 = SystemClock.elapsedRealtime();
        int[] cuts = null;
        try {
            cuts = nativeCuts(handle, pcm, speech(c, pcm), !pausesOnly);
        } catch (Exception e) {
            Log.w(TAG, "voice detector: " + e);
        }
        if (cuts == null) return whole;
        float[][] parts = SpeakerParts.split(pcm, cuts);
        Log.i(TAG, pcm.length / 16 + " ms of audio, parts " + parts.length + ", " + (SystemClock.elapsedRealtime() - t0) + " ms" + (pausesOnly ? ", pauses only" : ""));
        return parts;
    }

    /** for every frame of the sound, whether somebody speaks in it. A detector of its own: the microphone's is in use,
     *  and waits 300 ms before it says that speech has ended */
    private static boolean[] speech(Context c, float[] pcm) throws Exception {
        short[][] frames = SpeakerParts.frames(pcm);
        boolean[] speech = new boolean[frames.length];
        try (VadSilero vad = Vad.builder().setContext(c).setSampleRate(SampleRate.SAMPLE_RATE_16K)
                .setFrameSize(FrameSize.FRAME_SIZE_512).setMode(Mode.NORMAL).setSilenceDurationMs(0).setSpeechDurationMs(0).build()) {
            for (int i = 0; i < frames.length; i++) speech[i] = vad.isSpeech(frames[i]);
        }
        return speech;
    }

    private static boolean ensureLoaded(Context c) {
        if (handle != 0) return true;
        if (SystemClock.elapsedRealtime() < retryAt || !nie.translator.rtranslator.tools.NativeLibs.isRust()) return false;
        if (!MemoryGuard.hasRoomFor(c, file(c).length())) {
            Log.w(TAG, "not enough free memory: recordings are not cut");
            return false;   //tried again at the next recording
        }
        try {
            handle = nativeLoad(file(c).getPath());
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "not in the native library");
        }
        if (handle == 0) retryAt = SystemClock.elapsedRealtime() + RETRY_MS;
        return handle != 0;
    }

    /** frees the model; the next recording loads it again */
    public static synchronized void close() {
        if (handle != 0) nativeFree(handle);
        handle = 0;
    }

    private static native long nativeLoad(String path);
    private static native int[] nativeCuts(long handle, float[] pcm, boolean[] speech, boolean inside);
    private static native void nativeFree(long handle);
}
