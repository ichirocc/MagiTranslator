package nie.translator.rtranslator.tools.gui;

/**
 * magi.415: how a conversation row is drawn for each state of its message. Only the flags the message already has
 * are read (state, isFinal, the placeholder text, sideUnknown): nothing is added to the model. Plain Java so that a
 * JVM test covers the table (docs/spec_v2/21_device_log_review_v2_5.md §128).
 *
 * A row is confirmed only when its speaker badge is filled and its reader badge has a solid outline. A dashed badge
 * and grey text mean "not final yet".
 */
public final class RowLook {
    //the values of GuiMessage.STATE_* (GuiMessage is an Android class and cannot be loaded by the JVM test)
    public static final int STATE_NORMAL = 0;
    public static final int STATE_LISTENING = 1;
    public static final int STATE_HEARD = 2;

    /** the speaker badge: filled in the language's colour */
    public static final int BADGE_SOLID = 0;
    /** the speaker badge: soft fill and a dashed outline in the language's colour (the row is not confirmed) */
    public static final int BADGE_DASHED = 1;
    /** the speaker badge: grey and dashed, glyph "…" (nobody knows yet who speaks) */
    public static final int BADGE_NEUTRAL = 2;

    /** text colours, strongest first: the translation of a final row, the source line / a draft, a placeholder */
    public static final int INK = 0;
    public static final int INK2 = 1;
    public static final int INK3 = 2;

    /** the text of a row whose translation has not arrived (the early bubble, a withdrawn draft) */
    public static final String PLACEHOLDER = "\u2026";

    public final int sourceBadge;
    /** the language name beside the time */
    public final boolean showName;
    /** the thread and the reader badge (a row with both lines) */
    public final boolean showReader;
    public final boolean readerDashed;
    public final int sourceInk;
    public final int textInk;
    /** names and numbers of the source line are marked (not on grey text: the contrast would fall below AA) */
    public final boolean marks;
    /** the translation line shows "translating…" instead of the model's "…" */
    public final boolean translatingLabel;
    /** the number echo and the "may be wrong" line are appended (a final or streaming translation only) */
    public final boolean extras;

    private RowLook(int sourceBadge, boolean showName, boolean showReader, boolean readerDashed, int sourceInk, int textInk,
                    boolean marks, boolean translatingLabel, boolean extras) {
        this.sourceBadge = sourceBadge;
        this.showName = showName;
        this.showReader = showReader;
        this.readerDashed = readerDashed;
        this.sourceInk = sourceInk;
        this.textInk = textInk;
        this.marks = marks;
        this.translatingLabel = translatingLabel;
        this.extras = extras;
    }

    /**
     * @param state       GuiMessage.getState()
     * @param isFinal     GuiMessage.isFinal()
     * @param hasSource   the message has the text that was said (a listening row has none)
     * @param text        the translation line of the message (may be the placeholder)
     * @param sideUnknown GuiMessage.isSideUnknown()
     */
    public static RowLook of(int state, boolean isFinal, boolean hasSource, String text, boolean sideUnknown) {
        if (state == STATE_LISTENING) {
            //no source line, the text is the app's "listening…": grey. The badge is the language's when a language
            //button records, neutral in automatic mode
            return new RowLook(sideUnknown ? BADGE_NEUTRAL : BADGE_DASHED, !sideUnknown, false, true, INK3, INK3, false, false, false);
        }
        if (state == STATE_HEARD) {
            //text heard ahead of the end of the recording: it may still change, and nothing is translated yet
            return new RowLook(BADGE_DASHED, true, hasSource, true, INK3, INK3, false, false, false);
        }
        if (!isFinal) {
            boolean waiting = text == null || text.isEmpty() || PLACEHOLDER.equals(text);
            if (waiting) return new RowLook(BADGE_SOLID, true, hasSource, true, INK2, INK3, true, true, false);
            return new RowLook(BADGE_SOLID, true, hasSource, true, INK2, INK2, true, false, true);   //a draft being written
        }
        return new RowLook(BADGE_SOLID, true, hasSource, false, INK2, INK, true, false, true);
    }
}
