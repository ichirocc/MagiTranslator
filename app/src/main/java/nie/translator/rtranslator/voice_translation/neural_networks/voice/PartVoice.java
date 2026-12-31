package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Collections;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * Setting partVoiceCheck (trial, off): before a part is recognised (every automatic part; with a button, a part the
 * recorder did not count as spoken), Silero VAD v5 hears the whole of it once
 * more, every frame and from nothing. The recorder's own detector (Silero v4) hears only the loud chunks, one after the
 * other, and takes most loud household sounds for a voice. A part in which no frame reaches {@link #VOICE} is noise.
 * Measured by the voice level work on public recordings (docs/spec_v2/21): 62% less noise reaches the recognition, no
 * sentence lost, 1.0 to 2.5% of the very short replies said softly or whispered lost.
 * The model is made by tools/models/silero_part.py (same weights, all frames of the part in one run).
 */
public final class PartVoice {
    public static final String KEY = "partVoiceCheck";
    /** the highest voice probability of the part's frames is at least this: somebody speaks */
    static final float VOICE = 0.3f;
    private static final String FILE = "/vad/silero_v5_part.onnx";
    /** the model hears 512 new samples (32 ms) with the 64 before them */
    private static final int STEP = 512, BEFORE = 64, FRAME = BEFORE + STEP;

    private static OrtSession session;

    private PartVoice() {}

    /**
     * From this on somebody speaks, although the noise reducer found no voice. Measured on 720 public noises and 3,180
     * voices in noise (12-30): 0.3 and 0.5 let the same 3 noises be written as words; 0.3 saves 10 of the 12 voices
     * the reducer took for none, 0.5 saves 8. The cost is hearing 36% of the loud noises instead of 24%.
     */
    static final float SPEAKS = 0.3f;

    /**
     * Under this (dBFS, the loudest fifth of the 100 ms pieces) a part is heard by the check 24 dB louder: the model takes soft
     * voices for none, and the unprocessed microphone gives them at about -60. 341 public short replies in a quiet room, under
     * the line at -60 / -66 dBFS: 36 / 138, louder: 0 / 0. Soft noises pass as often as loud ones do; words written for them:
     * 5 of 240 as before. The same line and gain as the noise reducer's.
     */
    static final double SOFT_DB = -42;
    static final float SOFT_GAIN = 15.85f;
    private static final int PIECE = 1600;

    /** the sound for the check: the same, or a louder copy of a soft one */
    static float[] forCheck(float[] pcm) {
        if (loudDb(pcm) >= SOFT_DB) return pcm;
        float[] louder = new float[pcm.length];
        for (int i = 0; i < pcm.length; i++) louder[i] = Math.max(-1, Math.min(1, pcm[i] * SOFT_GAIN));
        return louder;
    }

    private static double loudDb(float[] pcm) {
        double[] power = new double[Math.max(1, (pcm.length - PIECE) / (PIECE / 2) + 1)];
        for (int p = 0; p < power.length; p++) {
            int from = p * PIECE / 2, to = Math.min(pcm.length, from + PIECE);
            for (int i = from; i < to; i++) power[p] += pcm[i] * pcm[i] / (double) (to - from);
        }
        java.util.Arrays.sort(power);
        int n = Math.max(1, power.length / 5);
        double sum = 0;
        for (int p = power.length - n; p < power.length; p++) sum += power[p];
        return 10 * Math.log10(sum / n + 1e-12);
    }

    /** the highest voice probability in this 16 kHz sound */
    static float highest(float[] pcm) throws IOException, OrtException {
        float highest = 0;
        for (float p : voices(pcm)) highest = Math.max(highest, p);
        return highest;
    }

    /** a voice in this many frames after the sound heard ahead: the text of it is not the whole part */
    static final int AFTER_FRAMES = 4;
    private static final float AFTER_VOICE = 0.5f;
    private static final int AFTER_CONTEXT = 32, AFTER_LEVEL = 24000;
    private static final double AFTER_SOFTER_DB = 10;

    /**
     * Whether the voice goes on after the first {@code heard} samples of this part. The recorder's detector says that nobody
     * spoke there, but it loses soft voices, and the text heard ahead then ends in made-up words (device magi.677: 5 of 7 such
     * parts lost up to 1.2 s). The detector is given the second before it too, and a soft sound louder. A sound much softer than
     * the last 1.5 s before it is somebody else farther away. 70 public clips at -23 and -58 dBFS: found in 825 of 840 cuts in the
     * speech (0.5 s after it: 96%, 0.9 s: all), in none of 420 that had ended, in none of 140 with another voice 20 dB softer
     * behind, in half of those 12 dB softer.
     */
    static boolean goesOnAfter(float[] part, int heard) throws IOException, OrtException {
        if (heard <= 0 || part.length - heard < AFTER_FRAMES * STEP) return false;
        float[] after = java.util.Arrays.copyOfRange(part, heard, part.length);
        if (loudDb(after) < loudDb(java.util.Arrays.copyOfRange(part, Math.max(0, heard - AFTER_LEVEL), heard)) - AFTER_SOFTER_DB) return false;
        int before = Math.min(AFTER_CONTEXT, heard / STEP), voiced = 0;
        float[] v = voices(forCheck(java.util.Arrays.copyOfRange(part, heard - before * STEP, part.length)));
        for (int i = before; i < v.length; i++) if (v[i] > AFTER_VOICE) voiced++;
        return voiced >= AFTER_FRAMES;
    }

    /** the voice probability of each 32 ms of this 16 kHz sound */
    static synchronized float[] voices(float[] pcm) throws IOException, OrtException {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        if (session == null) {
            try (InputStream in = PartVoice.class.getResourceAsStream(FILE)) {
                if (in == null) throw new FileNotFoundException(FILE);
                session = env.createSession(in.readAllBytes());
            }
        }
        float[] x = frames(pcm);
        if (x.length == 0) return new float[0];
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), new long[]{x.length / FRAME, FRAME});
             OrtSession.Result out = session.run(Collections.singletonMap("frames", in))) {
            return (float[]) out.get(0).getValue();
        }
    }

    /** the frames one after the other; silence before the first and after the last sample */
    static float[] frames(float[] pcm) {
        int n = (pcm.length + STEP - 1) / STEP;
        float[] x = new float[n * FRAME];
        for (int i = 0; i < n; i++) {
            int from = i * STEP - BEFORE, first = Math.max(0, from);
            System.arraycopy(pcm, first, x, i * FRAME + first - from, Math.min(pcm.length, from + FRAME) - first);
        }
        return x;
    }
}
