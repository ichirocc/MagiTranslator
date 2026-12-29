package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** When SpeakerTpu may be used in this run of the app: plain Java, so the desk tests run it. */
final class SpeakerTpuTrust {
    /** features the compiled model takes: 4 windows of 150 frames of 80 */
    static final int INPUT = 4 * 150 * 80;
    /**
     * the least likeness to the CPU's voices. With voices moved this far at random the cuts of public talks were found as
     * often as with the CPU's (docs/CONSULT.md, 22); the TPU gave 0.9996 on made-up input.
     */
    static final float LEAST = 0.99f;
    private static final int FAILURES = 2;

    private boolean refused, compared;
    private int failed;

    /** the compiled file is for the Tensor G5 alone */
    static boolean chip(String maker, String model) {
        return "Google".equalsIgnoreCase(maker) && model != null && model.trim().equalsIgnoreCase("Tensor G5");
    }

    boolean off() { return refused; }
    void refuse() { refused = true; }
    boolean compared() { return compared; }

    /** {@code nearness} below -1: it could not be worked out, tried again with the next recording */
    boolean compared(float nearness) {
        if (nearness >= LEAST) compared = true;
        else if (nearness >= -1) refused = true;
        else worked(false);
        return compared && !refused;
    }

    void worked(boolean ok) {
        failed = ok ? 0 : failed + 1;
        if (failed >= FAILURES) refused = true;
    }
}
