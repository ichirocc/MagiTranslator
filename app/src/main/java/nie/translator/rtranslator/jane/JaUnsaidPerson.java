package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * Vietnamese -> Japanese: bà, ông, bác or chị without ấy is the one spoken to, or a person both know, and came out as 彼 / 彼女
 * (Bà giận con hả?: 彼女は私に怒っているのですか). 30 of 76 made-up care sentences on a larger model, a few on the phone's own (2026-12-30).
 * Japanese leaves that person unsaid; before a word that cannot stand alone it is おばあさんの for bà and おじいさんの for ông
 * (Tôi rất lo cho bà.: 彼女のことが心配です). Kept: a third person in the Vietnamese (bà ấy, họ, nó, người đó), a girl or boy friend
 * (彼女 and 彼 too), and an answer that would become empty. The other way round, the one a colleague is told about is said when the
 * Japanese names nobody (Chị ơi, hôm nay bà không khỏe.: 今日は体調が悪いです reads as the speaker's own illness). Plain Java.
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

    // Chị ơi, tối qua ông không ngủ được: the one called is not the one told about
    private static final Pattern VI_REPORT = Patterns.of("(?iu)^\\s*(?:dạ,? )?(?!(?:ông|bà|cụ|ngoại|nội)(?!\\p{L}))\\p{L}{1,7}(?: (?!ơi)\\p{L}{1,7}){0,3} ơi[,.!]? "
            + "(?:(?:(?:sáng|trưa|chiều|tối|đêm) (?:nay|qua|hôm qua)|hôm (?:nay|qua)|mấy (?:hôm|bữa|ngày) nay|cả (?:đêm|ngày)|lúc nãy|hồi nãy|vừa nãy|nãy giờ|từ (?:sáng|trưa|hôm qua|tối qua)(?: (?:đến|tới) giờ)?|hình như|sao|(?:tay|chân|da|mặt|lưng|huyết áp|nhiệt độ|vết thương)(?: của)?),? ){0,2}"
            + "(ông cụ|cụ ông|bà cụ|cụ bà|ông|bà|cụ)(?: ấy)? (?!(?-i:\\p{Lu})|(?:nào|ngoại|nội|xã|chủ|con|mẹ|bầu|trời|nhà|khác)(?!\\p{L}))");
    /** somebody else in the report: who does what is then not said by a name put in front */
    private static final Pattern VI_OTHER = Patterns.of("(?iu)(?<!\\p{L})(?:em|tôi|tui|con|cháu|mình|chị|anh|cô|chú|bác|nó|họ|ai|người|bạn|chồng|vợ|mẹ|bố|má|cha|khách|y tá|nhau|gia đình)(?!\\p{L})"),
            // bà không cho em đo huyết áp: 血圧を測らせてくれません
            VI_REFUSED = Patterns.of("(?iu)^(?:không|chẳng|hổng|chả|cứ không|nhất định không) (?:chịu )?(?:cho|để) (?:em|tôi|con|cháu|mình|ai) ");
    private static final Pattern CALLS = Patterns.of("^(?:(?:はい|ええ|あの|あのう|ねえ|ねぇ|すみません|[^。！？!?、,]{1,12}さん)[、,。]\\s*)+"),
            JA_PERSON = Patterns.of("おばあ|おじい|お婆|お爺|祖母|祖父|ばあ|じい|利用者|患者|入居者|彼|[あこそ]の[人方子]|本人|(?<!たく)さん|様(?!子)|さま|旦那|主人|お年寄り|高齢者|女性|男性|誰|私|僕|俺"),
            JA_ASKED = Patterns.of("(?:ください|下さい|なさい|ましょう|ましょうか|てね|てよ|お願いします|くれますか|もらえますか|いただけますか)[。！？!?\\s]*$"),
            JA_REFUSED = Patterns.of("てくれ(?:ません|ない|なかった|なく)");

    /** the Japanese without the 彼 / 彼女 the model put in, and with the one a colleague is told about; as it was when the Vietnamese speaks of somebody else */
    public static String drop(String vi, String ja) {
        return vi == null || ja == null ? ja : MagiText.pick("unsaid_ja", () -> dropJava(vi, ja), ja, vi);
    }

    private static String dropJava(String vi, String ja) {
        String v = java.text.Normalizer.normalize(vi, java.text.Normalizer.Form.NFC);
        if (ja.indexOf('彼') < 0) return said(v, ja);
        if (VI_THIRD.matcher(v).find()) return ja;
        String t = FOR.matcher(ja).replaceAll("");
        boolean ba = VI_BA.matcher(v).find();
        if (ba != VI_ONG.matcher(v).find()) t = OWNER.matcher(t).replaceAll(ba ? "おばあさんの" : "おじいさんの");
        t = GUESSED.matcher(t).replaceAll("").replaceFirst("^[、,]+", "").replace("。、", "。");
        return t.replaceAll("[\\s。、！？!?]", "").isEmpty() ? ja : said(v, t);
    }

    /** すみません、今日は体調が悪いです -> すみません、おばあさんは今日は体調が悪いです: 15 of 89 made-up reports on the phone's own model had nobody in them, 6 of 49 on PLaMo 8B (2026-12-31) */
    private static String said(String v, String ja) {
        java.util.regex.Matcher m = VI_REPORT.matcher(v), c = CALLS.matcher(ja);
        if (!m.find()) return ja;
        String who = m.group(1).toLowerCase(java.util.Locale.ROOT), more = v.substring(m.end());
        int from = c.find() ? c.end() : 0;
        boolean ba = who.contains("bà"), ong = who.contains("ông");
        if (VI_OTHER.matcher(more).find() && !(VI_REFUSED.matcher(more).find() && JA_REFUSED.matcher(ja).find())) return ja;
        if ((ba || !ong) && VI_ONG.matcher(more).find() || (ong || !ba) && VI_BA.matcher(more).find()) return ja;
        if (ja.length() - from < 5 || JA_PERSON.matcher(ja.substring(from)).find() || JA_ASKED.matcher(ja).find()) return ja;
        return ja.substring(0, from) + (ba ? "おばあさんは" : ong ? "おじいさんは" : "利用者さんは") + ja.substring(from);
    }
}
