package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Whether an encoder on the TPU writes what the CPU writes, told on the phone from the first parts heard: each is
 * recognised on both sides, and the TPU's text is used only after {@link #NEEDED} parts were the same but for a few
 * characters. Two parts that are not end it. Plain Java, tested on a PC.
 */
final class TpuTrust {
    /** parts that must agree */
    static final int NEEDED = 3;
    /** the state is one number: parts that agreed, plus {@link #ONE_BAD} after one that did not; REFUSED: not used */
    static final int ONE_BAD = 100, REFUSED = -1;

    private TpuTrust() {}

    static boolean trusted(int state) { return state >= 0 && state % ONE_BAD >= NEEDED; }

    static boolean refused(int state) { return state < 0; }

    /** a part that differed, or an opening the app did not outlive (it may have been closed just then): the second ends it */
    static int strike(int state) { return refused(state) || state >= ONE_BAD ? REFUSED : state + ONE_BAD; }

    static int next(int state, String cpu, String tpu) {
        if (refused(state) || trusted(state)) return state;
        int length = cpu.replaceAll("\\s", "").length();
        if (ParakeetTextDistance.of(cpu, tpu) > Math.max(3, length / 4)) return strike(state);
        return length < 4 ? state : state + 1;   //nothing or next to nothing heard tells nothing
    }
}
