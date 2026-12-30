package nie.translator.rtranslator.jane;

/** A text-completion model (PLaMo 3 Translate on device). Deterministic: the same prompt gives the same text. */
public interface TextCompletion {
    /** Continues {@code prompt} for at most {@code maxTokens} tokens, stopping before any of {@code stops}. */
    String complete(String prompt, int maxTokens, String... stops) throws Exception;

    /**
     * Same in a cache slot: a model that keeps the computed prompt prefix per slot can reuse it when the next
     * prompt of that slot starts the same way (one slot per translation direction). Default: no slots.
     */
    default String complete(int slot, String prompt, int maxTokens, String... stops) throws Exception {
        return complete(prompt, maxTokens, stops);
    }

    /**
     * Same, and {@code draft} (may be null) receives the text generated so far while the model generates, so
     * it can be shown before the end. Default: no drafts.
     */
    default String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, String... stops) throws Exception {
        return complete(slot, prompt, maxTokens, stops);
    }

    /**
     * magi.337: same, for a source that says one phrase {@code sourceRepeats} times in a row (走る、走る、走る、走る、走る):
     * a loop guard lets the output repeat it as often (device 12-15 16:48: cut after one copy, and the sentence after
     * it was lost). Default: the call above.
     */
    default String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, int sourceRepeats, String... stops) throws Exception {
        return complete(slot, prompt, maxTokens, draft, stops);
    }

    /**
     * Reads {@code prefix}, the start of the slot's next prompt, a few tokens at a time, and ends soon after {@code stop}
     * says so; what was read is kept. Default: false, the model has no such reading.
     */
    default boolean readAhead(int slot, String prefix, java.util.function.BooleanSupplier stop) throws Exception { return false; }

    /**
     * The tokens of {@code prefix}, the start of the slot's next prompt, that are not in its cache and would be read
     * while someone waits. Default: -1, not known.
     */
    default int unread(int slot, String prefix) { return -1; }

    /** Another answer to the same prompt, drawn with {@code temperature}. Default: the same one. */
    default String draw(int slot, String prompt, int maxTokens, float temperature, long seed, String... stops) throws Exception {
        return complete(slot, prompt, maxTokens, stops);
    }
}
