package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.187: a second-order high-pass filter (Butterworth, RBJ cookbook biquad) for the microphone audio, run on every
 * sample before the VAD, the noise gate and Whisper see it. In a care home most of the background energy is low:
 * air conditioning, fridges, trolleys, footsteps, a hand on the phone. Below the cut-off it raised the level the noise
 * gate compares with (a near voice told apart less well), woke the VAD and went into Whisper's input. Speech keeps
 * its fundamental above about 85 Hz (lower male voices) and its intelligibility far above it: the cut-off is 80 Hz,
 * -3 dB there, about -12 dB at 40 Hz and -24 dB at 20 Hz / DC. Plain Java, tested (HighPassTest).
 */
public final class HighPass {
    public static final double CUTOFF_HZ = 80.0;

    private final double b0, b1, b2, a1, a2;
    private double x1, x2, y1, y2;

    public HighPass(int sampleRate) {
        this(sampleRate, CUTOFF_HZ);
    }

    public HighPass(int sampleRate, double cutoffHz) {
        double w0 = 2 * Math.PI * cutoffHz / sampleRate;
        double cos = Math.cos(w0), alpha = Math.sin(w0) / (2 * Math.sqrt(0.5));   // Q = 1/sqrt(2): Butterworth
        double a0 = 1 + alpha;
        b0 = (1 + cos) / 2 / a0;
        b1 = -(1 + cos) / a0;
        b2 = (1 + cos) / 2 / a0;
        a1 = -2 * cos / a0;
        a2 = (1 - alpha) / a0;
    }

    /** one sample in [-1, 1], filtered (state carried to the next call) */
    public float process(float x) {
        double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1; x1 = x;
        y2 = y1; y1 = y;
        return (float) y;
    }

    /** a new recording: no memory of the last one */
    public void reset() {
        x1 = x2 = y1 = y2 = 0;
    }

    /** buffer[offset, offset + n) filtered where it is, and its 16-bit copy made gain times louder (clamped: a full-scale
     *  sample must not become the opposite sign). With the setting rustFlow by Rust (flow::sound) */
    void run(float[] buffer, short[] copy, int offset, int n, float gain) {
        if (n <= 0) return;
        if (!RustSound.on()) { filter(buffer, offset, copy, offset, n, gain); return; }
        double[] state = {b0, b1, b2, a1, a2, x1, x2, y1, y2};
        float[] sound = java.util.Arrays.copyOfRange(buffer, offset, offset + n);
        short[] loud = new short[n];
        filter(sound, 0, loud, 0, n, gain);
        if (RustSound.highPass(state, buffer, copy, offset, n, gain)) {
            boolean same = state[5] == x1 && state[6] == x2 && state[7] == y1 && state[8] == y2;
            for (int i = 0; same && i < n; i++) same = sound[i] == buffer[offset + i] && loud[i] == copy[offset + i];
            RustSound.count(same);
            x1 = state[5]; x2 = state[6]; y1 = state[7]; y2 = state[8];
        } else {
            System.arraycopy(sound, 0, buffer, offset, n);
            System.arraycopy(loud, 0, copy, offset, n);
        }
    }

    private void filter(float[] buffer, int from, short[] copy, int to, int n, float gain) {
        for (int i = 0; i < n; i++) {
            float y = process(buffer[from + i]);
            buffer[from + i] = y;
            copy[to + i] = (short) Math.max(-32768, Math.min(32767, Math.round(y * 32768 * gain)));
        }
    }
}
