package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Simultaneous translation in the manual mode (a language button): while the speaker goes on talking, the
 * recording is cut at each pause and the part so far is recognised and translated at once; the recording itself
 * goes on. The recording still ends after {@link #END_PAUSE_MILLIS} of silence (or a tap).
 * <p>
 * A part ends at a pause of {@link #PAUSE_MILLIS} after near speech (a clause or a sentence; the pauses inside
 * a word or between quick words are shorter) once it holds {@link #MIN_PART_MILLIS} of audio (a short "はい、"
 * stays with what follows: a part translated alone loses its context). A part that reaches the length cap
 * without a pause is cut there too, so a long talk is no longer cut off at 29 s.
 * <p>
 * Times are milliseconds of System.currentTimeMillis; a "last speech" or "cut" of 0 means none. Plain Java.
 */
public final class PhraseSplit {
    /** silence after near speech that ends a part */
    static final int PAUSE_MILLIS = 800;
    /** audio a part must hold (pre-roll included) before a pause ends it */
    static final int MIN_PART_MILLIS = 2000;
    /** silence that ends the whole recording (the recorder's MANUAL_SILENCE_END_MILLIS) */
    static final int END_PAUSE_MILLIS = 1500;
    /** silence kept at the start of the next part (lead-in; the pause before it is at least PAUSE_MILLIS) */
    static final int LEAD_IN_MILLIS = 200;

    private PhraseSplit() {}

    /** whether the recording is cut here: the speaker spoke since the last cut, then paused, and the part is long enough */
    public static boolean shouldCut(long now, long lastSpeech, long lastCut, int partSamples, int sampleRate) {
        if (lastSpeech == 0 || lastSpeech <= lastCut || sampleRate <= 0) return false;
        long pause = now - lastSpeech;
        return pause > PAUSE_MILLIS && pause <= END_PAUSE_MILLIS
                && (long) partSamples * 1000 >= (long) MIN_PART_MILLIS * sampleRate;
    }

    /** whether anything was said after the last cut (if not, the audio left at the end is silence and is not recognised) */
    public static boolean saidSinceCut(long lastSpeech, long lastCut) {
        return lastCut == 0 || lastSpeech > lastCut;
    }

    /** samples of the lead-in kept for the next part, at most what the part holds */
    public static int leadInSamples(int partSamples, int sampleRate) {
        return (int) Math.max(0, Math.min(partSamples, (long) LEAD_IN_MILLIS * sampleRate / 1000));
    }
}
