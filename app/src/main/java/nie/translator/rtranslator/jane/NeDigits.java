package nie.translator.rtranslator.jane;

/**
 * The digits of a Nepali translation as it is shown: Arabic ones (१७:०० -> 17:00). The model and the phrase book write
 * either kind; staff read times, doses and phone numbers in the digits of the records and the devices around them.
 * Each digit is replaced by the one of the same value and nothing else is touched (colons, points, commas, spaces), so
 * no number changes. Only what is shown, read aloud, copied and saved: the model's own history keeps the digits it wrote.
 * -Djane.neDigits=false turns it off.
 */
public final class NeDigits {
    private NeDigits() {}

    /** @param lang the language of the text; any other than Nepali is returned as it is */
    public static String shown(String lang, String text) {
        if (text == null || !"ne".equals(lang) || !Boolean.parseBoolean(System.getProperty("jane.neDigits", "true"))) return text;
        StringBuilder b = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '०' || c > '९') continue;
            if (b == null) b = new StringBuilder(text);
            b.setCharAt(i, (char) ('0' + (c - '०')));
        }
        return b == null ? text : b.toString();
    }
}
