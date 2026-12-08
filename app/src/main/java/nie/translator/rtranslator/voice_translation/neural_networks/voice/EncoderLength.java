package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * How much of Whisper's 30 s input the encoder runs over (whisper.cpp's audio_ctx).
 * <p>
 * Whisper pads every recording to 30 s (3,000 log-mel frames) and the encoder's time does not depend on what was
 * said: 5-6 s on the device even for a 2 s sentence. The native engine can run the encoder over a shorter input
 * (it takes the first rows of the position table, see rtranslator-native {@code SLICE_POSITIONS}); its time is
 * about proportional to the length.
 * <p>
 * Measured (docs/eval/2026-12-02_whisper-encoder-length.md, FLEURS): Japanese keeps its accuracy (CER 10.8% ->
 * 10.6% on whole sentences) when the input is at least {@link #MIN_FRAMES}; much shorter inputs (4-6 s for a
 * 3 s sentence) make the decoder loop. Vietnamese too (CER 14.1% -> 14.3%, FLEURS 30), so Japanese, Vietnamese
 * and the two together are cut. Nepali with the base model collapses at any cut, and the two-language
 * decoding shares one encoding with Nepali: both keep the full 30 s. Plain Java, stateless.
 */
public final class EncoderLength {
    /** Whisper's input: 30 s of 10 ms frames */
    public static final int FULL_FRAMES = 3000;
    /** shorter inputs make the decoder loop (3 s sentences at 4-6 s of input) */
    static final int MIN_FRAMES = 1000;
    /** after the end of the audio: 1 s */
    static final int MARGIN_FRAMES = 100;
    private static final int SAMPLES_PER_FRAME = 160;   // 10 ms at 16 kHz

    private EncoderLength() {}

    /** the frames to encode (even: the encoder's second convolution halves it) */
    public static int frames(int samples, String languageCode, String languageCode2, boolean neDual) {
        return frames(samples, languageCode, languageCode2, neDual, false);
    }

    /**
     * @param neModelCut the part is decoded by the Nepali Whisper and its encoder takes any length: that model keeps
     *                   its accuracy on the cut input (FLEURS ne 20 utterances, CER 37.2% full -> 35.8% at length +1 s;
     *                   19 of 20 texts identical), unlike the base model
     */
    public static int frames(int samples, String languageCode, String languageCode2, boolean neDual, boolean neModelCut) {
        if (neModelCut) return spoken(samples);
        if (neDual || !cuttable(languageCode) || (languageCode2 != null && !cuttable(bare(languageCode2)))) return FULL_FRAMES;
        return spoken(samples);
    }

    /** magi.202: the spoken length (at least {@link #MIN_FRAMES}), whatever the languages: the caller decides */
    public static int spokenFrames(int samples) {
        return spoken(samples);
    }

    private static int spoken(int samples) {
        long n = (long) Math.max(0, samples) / SAMPLES_PER_FRAME + MARGIN_FRAMES;
        n = Math.max(MIN_FRAMES, Math.min(FULL_FRAMES, n));
        return (int) (n + (n & 1));
    }

    /** languages measured to keep their accuracy on the cut input: ja (CER 10.8% -> 10.6%), vi (14.1% -> 14.3%) */
    private static boolean cuttable(String language) {
        return "ja".equals(language) || "vi".equals(language);
    }

    private static String bare(String code) {
        int i = code.indexOf('-');
        if (i < 0) i = code.indexOf('_');
        return i < 0 ? code : code.substring(0, i);
    }

    /** the first {@code frames} frames of each mel row of a [1, mels, total] log-mel (row-major) */
    public static float[] cut(float[] logMel, int mels, int frames) {
        int total = logMel.length / mels;
        if (frames >= total) return logMel;
        float[] out = new float[mels * frames];
        for (int m = 0; m < mels; m++) System.arraycopy(logMel, m * total, out, m * frames, frames);
        return out;
    }
}
