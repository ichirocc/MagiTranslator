package nie.translator.rtranslator.tools.gui.messages;

/**
 * magi.417: one tap on a conversation row opens it in full screen (it was a double tap; a single tap only showed a
 * hint). Pure Java: unit-tested on the JVM (RowTapTest).
 */
public final class RowTap {
    private RowTap() {}

    /** a second tap within this time of an opening is ignored (two taps would open the full screen twice) */
    public static final long GUARD_MS = 600;

    /**
     * @param normalRow not the "listening…" row
     * @param isFinal   the translation is complete (a row still being written changes under the finger)
     * @param text      the row's translated text
     * @param lastOpen  uptime of the last opening, 0 for none
     * @param now       uptime now
     */
    public static boolean opens(boolean normalRow, boolean isFinal, String text, long lastOpen, long now) {
        if (!normalRow || !isFinal) return false;
        if (!hasText(text)) return false;
        return lastOpen <= 0 || now - lastOpen >= GUARD_MS || now < lastOpen;
    }

    /** something to show: not empty and not only the "…" of a translation that has not started */
    public static boolean hasText(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c != '…' && c != '.' && c != ' ' && c != '　') return true;
        }
        return false;
    }
}
