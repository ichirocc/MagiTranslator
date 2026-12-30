package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Listening with a button, a voice over a sound that is not a voice and does not stop (music under a programme, a
 * machine): the room's level is that sound, and the gate asks the voice to be its ratio louder (1.6 or 2.5 times). A
 * voice no louder than that stays under the gate although the VAD hears it, read after read, and nothing starts
 * (device magi.645: 4.5 and 10 minutes without a start, background 702, threshold 1123).
 * <p>
 * The ratio is there to tell a near voice from far voices. When the room's sound is not a voice the VAD tells them
 * apart, so the line comes down to the room's own level while all three hold over the last {@link #WINDOW_READS}:
 * the VAD heard a voice under the gate in {@link #MIN_FAR_VOICE} reads or more, that is three times as often as
 * over it, and the reads without a voice ({@link #MIN_OTHER} or more) have a median of {@link #OTHER_SHARE} of the
 * background or more, in a loud room only (NoiseGate.STEADY_MIN_BACKGROUND, as its rule for a steady sound). The last one keeps a television or a crowd alone (the room's sound is the voices, the reads
 * between them are quiet) out of it. It ends {@link #HOLD_READS} after the last read with a voice, or when the last
 * one does not hold any more.
 * <p>
 * Desk test on public speech, sounds and made music (voice level work, 合格の線_線の下に声が続くとき.md): music 3 dB
 * under the voice, share of the sentences' reads taken as speech 8% -> 38% (test) ; far voices alone, a quiet
 * room, machines alone and music alone unchanged. Plain Java, one instance per recorder; audio thread only.
 */
final class GateRelief {
    /** reads looked back on (2048 samples each: about 10 s) */
    static final int WINDOW_READS = 78;
    static final int MIN_FAR_VOICE = 16;
    static final int FAR_TO_NEAR = 3;
    static final int MIN_OTHER = 8;
    static final double OTHER_SHARE = 0.7;
    static final int HOLD_READS = 78;

    private final double[] levels = new double[WINDOW_READS];
    private final boolean[] voices = new boolean[WINDOW_READS], nears = new boolean[WINDOW_READS];
    private final double[] sorted = new double[WINDOW_READS];
    private int count = 0, next = 0, left = 0;

    /** whether a read of this level is near speech: the gate's line, or the room's own level while this holds */
    boolean near(double level, NoiseGate gate) {
        return level >= line(gate);
    }

    double line(NoiseGate gate) {
        double line = gate.threshold();
        if (left > 0) line = Math.min(line, Math.max(NoiseGate.MIN_BACKGROUND * gate.ratio(), gate.background()));
        return line;
    }

    boolean active() { return left > 0; }

    /** every read, after the gate observed it; {@code near} as {@link #near} said. True when it starts or ends now */
    boolean read(double level, boolean voice, boolean near, NoiseGate gate) {
        levels[next] = level; voices[next] = voice; nears[next] = near;
        next = (next + 1) % WINDOW_READS;
        if (count < WINDOW_READS) count++;
        int far = 0, heard = 0, other = 0;
        for (int i = 0; i < count; i++) {
            if (voices[i]) { if (nears[i]) heard++; else far++; }
            else sorted[other++] = levels[i];
        }
        java.util.Arrays.sort(sorted, 0, other);
        boolean roomIsNoVoice = other >= MIN_OTHER && sorted[other / 2] >= OTHER_SHARE * gate.background();
        boolean loud = gate.background() >= NoiseGate.STEADY_MIN_BACKGROUND;   //a quiet room keeps the full ratio
        if (left > 0) {
            left = voice ? HOLD_READS : left - 1;
            if (!loud || other >= MIN_OTHER && !roomIsNoVoice) left = 0;   //the sound that was the room has stopped: the gate's own line
            return left == 0;
        }
        if (count < WINDOW_READS || far < MIN_FAR_VOICE || far < FAR_TO_NEAR * heard || !roomIsNoVoice || !loud) return false;
        left = HOLD_READS;
        return true;
    }

    void reset() { count = 0; next = 0; left = 0; }
}
