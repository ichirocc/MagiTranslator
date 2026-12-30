package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * Vietnamese -> Japanese: bà, ông, bác or chị without ấy is the one spoken to, or a person both know, and came out as 彼 / 彼女
 * (Bà giận con hả?: 彼女は私に怒っているのですか). 30 of 76 made-up care sentences on a larger model, a few on the phone's own (2026-12-30).
 * Japanese leaves that person unsaid; before a word that cannot stand alone it is おばあさんの for bà and おじいさんの for ông
 * (Tôi rất lo cho bà.: 彼女のことが心配です). Kept: a third person in the Vietnamese (bà ấy, họ, nó, người đó), a girl or boy friend
 * (彼女 and 彼 too), and an answer that would become empty. Plain Java.
 */
public final class JaUnsaidPerson {
    private JaUnsaidPerson() {}

    private static final Pattern VI_THIRD = Patterns.of("(?iu)(?<!\\p{L})(?:(?:ông|bà|cô|chú|bác|cụ|anh|chị|em|cậu|dì|bạn|cháu|con|người|hắn|thằng|đứa) (?:ấy|ta|đó|kia|nọ|này)"
            + "|ổng|bả|họ|nó|hắn|gã|bạn (?:gái|trai)|người (?:yêu|tình)|bồ)(?!\\p{L})");
    private static final Pattern VI_BA = Patterns.of("(?iu)(?<!\\p{L})(?<!đàn )bà(?!\\p{L}|\\s(?:con|mẹ|xã|chủ|bầu)(?!\\p{L}))"),
            VI_ONG = Patterns.of("(?iu)(?<!\\p{L})(?<!đàn )ông(?!\\p{L}|\\s(?:xã|chủ|trời)(?!\\p{L}))");
    /** what needs 彼の before it: 彼のために, 彼の方を, これは彼の分です, 彼のことが心配です */
    private static final String NOT_ALONE = "こと(?!ば)|よう[なにだで]|ため|せい|おかげ|ほう|ぶん|とこ|場合|件(?!数)|方(?![法針向位面式言角])|所(?![属有持得])|もと[にへで]|番(?!号)|分(?![析別解布野岐])|前[でにへを]|後[でにろを]";
    /** the 彼の / 彼女の that has to be said */
    static final Pattern OWNER = Patterns.of(
            "彼女?の(?=" + NOT_ALONE + "|(?:もの|物)(?:[。、？?！!」]|です|だ|でし|では|でも|じゃ|か|が|を|は|も|に|と|$)|です|だ|でし|では|じゃ|[。？?！!]|$)");
    // 彼女のために (何かお手伝いしましょうか)
    private static final Pattern FOR = Patterns.of("彼女?のために[、,]?");
    // 彼は, 彼女の痰, 彼女と一緒に, 彼女のことが (心配です); not 彼ら, 彼女には
    private static final Pattern GUESSED = Patterns.of("彼女?(?:のこと[がをは][、,]?|[はがを]|に(?![はもとよつ対関])|と(?=一緒|いっしょ)|の(?!" + NOT_ALONE + "|もの|物(?!語)|です|だ|でし|では|じゃ|[。、？?！!]|$))|(?<=^|[。！？!?])彼女?[、,]");

    /** the Japanese without the 彼 / 彼女 the model put in; as it was when the Vietnamese speaks of somebody else */
    public static String drop(String vi, String ja) {
        return vi == null || ja == null ? ja : MagiText.pick("unsaid_ja", () -> dropJava(vi, ja), ja, vi);
    }

    private static String dropJava(String vi, String ja) {
        String v = java.text.Normalizer.normalize(vi, java.text.Normalizer.Form.NFC);
        if (ja.indexOf('彼') < 0 || VI_THIRD.matcher(v).find()) return ja;
        String t = FOR.matcher(ja).replaceAll("");
        boolean ba = VI_BA.matcher(v).find();
        if (ba != VI_ONG.matcher(v).find()) t = OWNER.matcher(t).replaceAll(ba ? "おばあさんの" : "おじいさんの");
        t = GUESSED.matcher(t).replaceAll("").replaceFirst("^[、,]+", "").replace("。、", "。");
        return t.replaceAll("[\\s。、！？!?]", "").isEmpty() ? ja : t;
    }
}
