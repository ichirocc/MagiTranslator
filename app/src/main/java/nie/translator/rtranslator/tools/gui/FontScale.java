package nie.translator.rtranslator.tools.gui;

/**
 * The translation history's text size (Settings: 翻訳履歴の文字の大きさ), a factor on top of the system font size.
 * magi.211: only the history's text (MessagesAdapter) grows; buttons and labels keep the system size (at 1.75 the
 * language buttons were cut off: 「パール語」, screenshot 12-03).
 */
public final class FontScale {
    private FontScale() {}

    /** default shared preferences key (a ListPreference with the values below) */
    public static final String KEY = "fontScale";
    public static final String[] VALUES = {"1.0", "1.15", "1.3", "1.5", "1.75"};
    static final float MIN = 1.0f, MAX = 2.0f;

    /** The stored value as a factor (1.0 for none or nonsense; at most MAX). Pure Java: unit-tested on the JVM. */
    public static float parse(String stored) {
        if (stored == null) return 1.0f;
        try {
            float f = Float.parseFloat(stored.trim());
            if (Float.isNaN(f) || f < MIN) return 1.0f;
            return Math.min(f, MAX);
        } catch (NumberFormatException e) {
            return 1.0f;
        }
    }
}
