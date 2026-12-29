package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Which recognised texts are kept as the context of the next parts. Pure Java: unit-tested on the JVM. */
public final class PromptContext {
    private PromptContext() {}

    /** an average log-probability below this is not kept */
    public static final double MIN_SCORE = -1.0;

    /** magi.330: the longest piece (between 、。 and other marks) a text of fragments only has */
    static final int FRAGMENT_MAX_CHARS = 3;

    /**
     * magi.330 (device 12-14 20:29-20:46, ja+vi, children and a mother): 「お金、お金。」 (-0.72) and 「ここ、お金。」 (-0.98)
     * were kept as the next part's prompt, and Whisper then wrote 「ここ、お金。」 again on 21 parts, each heard a second
     * time without the prompt (+1.2-1.8 s). A text of short pieces only is not carried as context: it holds no sentence
     * to help the next part and is the form Whisper copies.
     */
    public static boolean fragmentsOnly(String text) {
        if (text == null) return false;
        boolean any = false;
        for (String raw : text.split("[、。，．,.!?！？…]+")) {
            String piece = raw.trim();
            if (piece.isEmpty()) continue;
            any = true;
            if (piece.codePointCount(0, piece.length()) > FRAGMENT_MAX_CHARS) return false;
        }
        return any;
    }
}
