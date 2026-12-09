package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.227, setting "geminiAudioPrep" (off by default, to be compared on the device): the part given to Gemini
 * recognition gets 150 ms of silence before and 250 ms after (a short part's first and last sounds were cut by the
 * engine's own speech detection), and a quiet part (peak 0.02-0.25) is raised up to 4x (peak 0.5). A louder or
 * near-silent part keeps its level. Whisper's audio is not changed. Plain Java.
 */
public final class GeminiAudioPrep {
    public static final String KEY = "geminiAudioPrep";
    public static final int LEAD_SAMPLES = 2400;    // 150 ms at 16 kHz
    public static final int TRAIL_SAMPLES = 4000;   // 250 ms
    /** the recognizer's wait grows by about the added length */
    public static final long EXTRA_WAIT_MS = 300L;
    static final float QUIET_MIN = 0.02f, QUIET_MAX = 0.25f, TARGET = 0.5f, MAX_GAIN = 4f;

    private GeminiAudioPrep() {}

    /** the gain for a part of this peak (1 when it is not quiet, or near silence) */
    public static float gain(float peak) {
        if (!(peak >= QUIET_MIN && peak <= QUIET_MAX)) return 1f;
        return Math.min(MAX_GAIN, TARGET / peak);
    }

    /** the padded and raised copy (a NaN or infinite sample becomes 0) */
    public static float[] apply(float[] audio) {
        float peak = 0f;
        for (float s : audio) if (Float.isFinite(s)) peak = Math.max(peak, Math.abs(s));
        float g = gain(peak);
        float[] out = new float[LEAD_SAMPLES + audio.length + TRAIL_SAMPLES];
        for (int i = 0; i < audio.length; i++) {
            float s = audio[i];
            out[LEAD_SAMPLES + i] = Float.isFinite(s) ? Math.max(-1f, Math.min(1f, s * g)) : 0f;
        }
        return out;
    }
}
