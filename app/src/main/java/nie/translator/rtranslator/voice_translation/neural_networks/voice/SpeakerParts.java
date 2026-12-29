package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/** The sound handling around SpeakerSplit's native part: plain Java, so the desk tests run it. */
final class SpeakerParts {
    /** the voice detector's frame (32 ms at 16 kHz), the unit of rtranslator-native src/speaker.rs */
    static final int FRAME = 512;
    /** shorter recordings are not looked at (3 s: src/speaker.rs was measured on longer ones) */
    static final int LEAST_SAMPLES = 2 * 47 * FRAME;

    private SpeakerParts() {}

    /**
     * The whole frames of the sound for the voice detector, brought to half of full scale: soft speech reaches it as
     * loud as the public recordings the limits were measured on.
     */
    static short[][] frames(float[] pcm) {
        float top = 0;
        for (float v : pcm) top = Math.max(top, Math.abs(v));
        float gain = top > 0 ? 0.5f * Short.MAX_VALUE / top : 0;
        short[][] out = new short[pcm.length / FRAME][FRAME];
        for (int f = 0; f < out.length; f++) for (int i = 0; i < FRAME; i++) out[f][i] = (short) (pcm[f * FRAME + i] * gain);
        return out;
    }

    /** the frames in which somebody speaks, one after the other, at most {@code most} samples of them */
    static float[] spoken(float[] pcm, boolean[] speech, int most) {
        float[] out = new float[Math.min(most / FRAME, speech.length) * FRAME];
        int n = 0;
        for (int f = 0; f < speech.length && n + FRAME <= out.length && (f + 1) * FRAME <= pcm.length; f++) {
            if (!speech[f]) continue;
            System.arraycopy(pcm, f * FRAME, out, n, FRAME);
            n += FRAME;
        }
        return Arrays.copyOf(out, n);
    }

    /** the sound cut at these samples, nothing lost or said twice; the sound itself (the same array) without a usable cut */
    static float[][] split(float[] pcm, int[] cuts) {
        if (cuts == null || cuts.length == 0) return new float[][]{pcm};
        float[][] out = new float[cuts.length + 1][];
        int from = 0;
        for (int i = 0; i < out.length; i++) {
            int to = i < cuts.length ? cuts[i] : pcm.length;
            if (to <= from || to > pcm.length) return new float[][]{pcm};
            out[i] = Arrays.copyOfRange(pcm, from, to);
            from = to;
        }
        return out;
    }
}
