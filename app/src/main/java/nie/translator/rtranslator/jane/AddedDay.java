package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * A "1日" that the Japanese adds to a number of tablets or times: ०.५ mg को चक्की एउटा दिनुहोस् ("give one 0.5 mg tablet") came out as
 * 0.5 mgの錠剤を1日1錠投与してください, one tablet a day (the public model, 2026-12-25; a hint 1錠 did not help). It is taken out when the source
 * says nothing about a day, a time of day or "always". The same rule as MPtranslation's without_added_day.
 */
public final class AddedDay {
    private AddedDay() {}

    private static final Pattern PER_DAY = Patterns.of("(?:(?<![0-9０-９一二三四五六七八九十月第])[1１一]日(?:に|あたり)?|毎日)(?=[0-9０-９]{1,3}(?:[.．][0-9０-９]{1,2})?(?:錠|回|カプセル|包|滴))");
    /** दिनुहोस् (please give) is not दिन (a day) */
    private static final Pattern GIVE = Patterns.of("दिनु|दिनहोस्");
    private static final Pattern DAY = Patterns.of("(?iu)दिन|दैनिक|रोज|नित्य|हरेक|प्रति|बिहान|बेलुका|बेलुकी|साँझ|राति|दिउँसो|सधै|नियमित|२४|24|"
            + "ngày|hằng|hàng|mỗi|sáng|trưa|chiều|tối|đêm|luôn|thường xuyên|đều đặn");

    public static String without(String source, String ja) {
        return source == null || ja == null ? ja : MagiText.pick("day", () -> withoutJava(source, ja), ja, source);
    }

    private static String withoutJava(String source, String ja) {
        if (!PER_DAY.matcher(ja).find()) return ja;
        String said = java.text.Normalizer.normalize(GIVE.matcher(source).replaceAll(""), java.text.Normalizer.Form.NFC);
        return DAY.matcher(said).find() ? ja : PER_DAY.matcher(ja).replaceAll("");
    }
}
