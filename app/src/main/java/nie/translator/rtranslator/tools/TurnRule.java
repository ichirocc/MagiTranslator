package nie.translator.rtranslator.tools;

import nie.translator.rtranslator.jane.PlamoTranslator;

/**
 * How a sentence is translated when its turn in the queue comes, by how long it waited and how many wait behind it: the
 * rules of {@link StaleQueueDrop} and PlamoTranslator.busy in the order Translator asks them. With the setting rustFlow
 * (always on) by Rust (flow::turn); the same here is compared, and answers when Rust fails. Translation worker only.
 */
public final class TurnRule {
    /** on, of {@link #turn} */
    public static final int DROP_STALE = 1, LONG_KEEPS_HISTORY = 2, LAST_TURN_ON = 4, NO_EXAMPLES_ON = 8;
    /** the sentence: not from the text screen; a draft or its correction; it must be translated however late */
    public static final int VOICE = 16, PLANNED = 32, KEEP = 64;
    /** the answer: not translated; without the conversation (LAST_TURN: with its last turn); without examples */
    public static final int STALE = 1, NO_HISTORY = 2, LAST_TURN = 4, NO_EXAMPLES = 8;

    private RustTwin twin;

    /** @param keep asked only when the sentence would be left out for being late (it reads the whole text): it must be translated however late */
    public int turn(long waitedMs, int behind, String text, int flags, java.util.function.BooleanSupplier keep, boolean rust) {
        String t = text == null ? "" : text;
        int answer = turn(waitedMs, behind, t, flags, rust);
        return answer == STALE && keep.getAsBoolean() ? turn(waitedMs, behind, t, flags | KEEP, rust) : answer;
    }

    public synchronized int turn(long waitedMs, int behind, String text, int flags, boolean rust) {
        int answer = java(waitedMs, behind, text, flags);
        if (rust && twin == null) twin = RustTwin.create(RustTwin.TURN);
        return rust && twin != null ? (int) twin.ask(0, waitedMs, behind, (long) text.length() << 32 | text.trim().length(), flags, answer, 0, 0, 0, 0, 0, 0, 0)[0] : answer;
    }

    private static int java(long waitedMs, int behind, String text, int flags) {
        if (StaleQueueDrop.drop((flags & VOICE) != 0, (flags & PLANNED) != 0, waitedMs, behind, (flags & DROP_STALE) != 0) && (flags & KEEP) == 0) return STALE;
        if (!PlamoTranslator.busy(waitedMs, behind, text, (flags & LONG_KEEPS_HISTORY) != 0)) return 0;
        return NO_HISTORY | (PlamoTranslator.keepLastTurn(waitedMs, behind, text) && (flags & LAST_TURN_ON) != 0 ? LAST_TURN : 0)
                | (PlamoTranslator.busyNoExamples(waitedMs, behind) && (flags & NO_EXAMPLES_ON) != 0 ? NO_EXAMPLES : 0);
    }
}
