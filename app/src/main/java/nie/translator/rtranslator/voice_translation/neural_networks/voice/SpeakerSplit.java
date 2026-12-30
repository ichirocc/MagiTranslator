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

import nie.translator.rtranslator.tools.DeviceTurn;
import nie.translator.rtranslator.tools.MemoryGuard;

/**
 * Setting speakerSplit (off by default): a recording of the automatic microphone in which the next person answered
 * before the end of silence was heard is cut where the voice changes, and each person's words are recognised, told
 * apart by language and translated on their own. The voice model is CAM++ (3D-Speaker, Apache-2.0), run by the native
 * code (rtranslator-native src/speaker.rs, where the steps and the numbers are explained).
 *
 * Setting speakerTpu ({@link SpeakerTpu}, off by default): the voices for the cuts are told by the phone's TPU, where it can.
 *
 * How a voice sounds is worked out in memory for one recording and forgotten with it: nothing about a voice is
 * stored, logged, sent, compared with an earlier recording or given a name. Only the settings speakerColors and
 * speakerLanguage ({@link #voice}, VoicePeople) compare the voices of one conversation, in memory, and forget them with it.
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
        cutting = true;
        boolean onTpu = false;
        try {
            boolean[] speech = speech(c, pcm);
            cuts = cutsOnTpu(c, pcm, speech);
            onTpu = cuts != null;
            if (!onTpu) cuts = nativeCuts(handle, pcm, speech, !pausesOnly);
        } catch (Exception e) {
            Log.w(TAG, "voice detector: " + e);
        } finally {
            cutting = false;
        }
        if (cuts == null) return whole;
        float[][] parts = SpeakerParts.split(pcm, cuts);
        Log.i(TAG, pcm.length / 16 + " ms of audio, parts " + parts.length + ", " + (SystemClock.elapsedRealtime() - t0) + " ms" + (onTpu ? ", TPU" : pausesOnly ? ", pauses only" : ""));
        return parts;
    }

    /**
     * Setting speakerTpu: the cuts with the voices told by the TPU, null when the CPU is to tell them. The look inside
     * long parts is always taken: it is left out for the processor's sake only. The first recording's voices are told by
     * both and compared (four windows of 1.5 s).
     */
    private static int[] cutsOnTpu(Context c, float[] pcm, boolean[] speech) {
        try (DeviceTurn turn = SpeakerTpu.wanted(c) ? DeviceTurn.take("speaker", DeviceTurn.HEARING, pcm.length / 16_000.0, DeviceTurn.TPU) : null) {
            if (turn == null || !SpeakerTpu.ready(c)) return null;
            if (!SpeakerTpu.compared() && !SpeakerTpu.compared(nativeNearness(handle, pcm, speech, SpeakerTpu.runner()))) return null;
            int[] cuts = nativeCutsFixed(pcm, speech, true, SpeakerTpu.runner());
            SpeakerTpu.worked(cuts != null);
            if (cuts != null) turn.done();
            return cuts;
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "the TPU's part is not in the native library");
            return null;
        }
    }

    /** for every frame of the sound, whether somebody speaks in it. A detector of its own: the microphone's is in use,
     *  and waits 300 ms before it says that speech has ended */
    private static boolean[] speech(Context c, float[] pcm) throws Exception {
        return speech(c, SpeakerParts.frames(pcm));
    }

    static boolean[] speech(Context c, short[][] frames) throws Exception {
        boolean[] speech = new boolean[frames.length];
        try (VadSilero vad = Vad.builder().setContext(c).setSampleRate(SampleRate.SAMPLE_RATE_16K)
                .setFrameSize(FrameSize.FRAME_SIZE_512).setMode(Mode.NORMAL).setSilenceDurationMs(0).setSpeechDurationMs(0).build()) {
            for (int i = 0; i < frames.length; i++) speech[i] = vad.isSpeech(frames[i]);
        }
        return speech;
    }

    /** setting speakerColors: the rows get the colour of the person who spoke (VoicePeople) */
    public static boolean tellsPeople(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(VoicePeople.KEY, false) && file(c).isFile();
    }

    /** setting speakerLanguage (off by default): while a person has spoken only Nepali or Vietnamese, that model hears
     *  them first; only Japanese, the Nepali model hears less of them (Recognizer.VoiceLanguage) */
    public static final String LANGUAGE_KEY = "speakerLanguage";

    public static boolean restsLanguages(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(LANGUAGE_KEY, false) && file(c).isFile();
    }

    /** a recording is being cut: that takes longer than what the answer of {@link #voiceNow} would save */
    private static volatile boolean cutting = false;
    /** the voice of a sound still in use, for the second one who asks for it; gone with the sound, or with the model (close) */
    private static final java.util.Map<float[], Heard> heard = new java.util.WeakHashMap<>();   //an array is only equal to itself
    private static final class Heard { final float[] voice; final int ms; Heard(float[] voice, int ms) { this.voice = voice; this.ms = ms; } }

    /** as {@link #voice}, for the recogniser, which waits for it; (null, 0) at once while a recording is being cut */
    public static void voiceNow(Context c, float[] pcm, Told told) {
        if (cutting) told.voice(null, 0); else voice(c, pcm, told);
    }

    /** the speech looked at for one voice: more takes longer and says little more */
    private static final int VOICE_SAMPLES = 4 * 16_000;

    /** gets the voice of the speech in the sound and how long that speech is; (null, 0) when it cannot be told */
    public interface Told { void voice(float[] voice, int speechMs); }

    public static void voice(Context c, float[] pcm, Told told) {
        float[] voice = null;
        int ms = 0;
        synchronized (SpeakerSplit.class) {
            Heard before = heard.get(pcm);
            if (before != null) {
                voice = before.voice;
                ms = before.ms;
            } else if (pcm.length >= VoicePeople.LEAST_MS * 16 && ensureLoaded(c)) {
                long t0 = SystemClock.elapsedRealtime();
                try {
                    float[] spoken = SpeakerParts.spoken(pcm, speech(c, pcm), VOICE_SAMPLES);
                    ms = spoken.length / 16;
                    if (ms >= VoicePeople.LEAST_MS) voice = nativeVoice(handle, spoken);
                } catch (Exception | UnsatisfiedLinkError e) {
                    Log.w(TAG, "voice: " + e);
                }
                Log.i(TAG, "voice of " + ms + " ms of speech" + (voice == null ? " not told" : "") + ", " + (SystemClock.elapsedRealtime() - t0) + " ms");
                heard.put(pcm, new Heard(voice, ms));
            }
        }
        told.voice(voice, voice == null ? 0 : ms);
    }

    private static boolean ensureLoaded(Context c) {
        if (handle != 0) return true;
        if (SystemClock.elapsedRealtime() < retryAt || !nie.translator.rtranslator.tools.NativeLibs.available()) return false;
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
        heard.clear();
        SpeakerTpu.close();
    }

    private static native int[] nativeCutsFixed(float[] pcm, boolean[] speech, boolean inside, SpeakerTpu.Run run);
    private static native float nativeNearness(long handle, float[] pcm, boolean[] speech, SpeakerTpu.Run run);
    private static native long nativeLoad(String path);
    private static native int[] nativeCuts(long handle, float[] pcm, boolean[] speech, boolean inside);
    private static native float[] nativeVoice(long handle, float[] pcm);
    private static native void nativeFree(long handle);
}
