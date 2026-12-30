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

    /** the highest voice probability in this 16 kHz sound */
    static float highest(float[] pcm) throws IOException, OrtException {
        float highest = 0;
        for (float p : voices(pcm)) highest = Math.max(highest, p);
        return highest;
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
