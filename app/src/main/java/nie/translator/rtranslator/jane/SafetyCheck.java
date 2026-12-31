package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Setting safetyCheck (trial, off in the app until it was seen on a device): the mistakes that can hurt somebody and that the
 * other checks let through. The unit of a number (UnitCheck, all pairs) and, for Japanese and Vietnamese, which have no
 * TranslationValidator, an order not to do something or a "not yet" that lost its "not". Only these, not every negation: すみません,
 * 仕方ない, "được chưa?" are right without one. Pure Java.
 */
public final class SafetyCheck {
    private SafetyCheck() {}

    public static final String KEY = "safetyCheck";

    /** -Djane.safetyCheck=false turns it off; the app sets the property from the setting */
    public static boolean enabled() { return Boolean.parseBoolean(System.getProperty("jane.safetyCheck", "true")); }

    // 食べないでください, 動かさないで。, 飲んではいけません, 立っちゃだめ, 飲食禁止; 飲んでいません, まだ食べていない
    // 起きなくていいです: need not; 急がなくていいですよ is right as "cứ từ từ"
    private static final Pattern JA_NEED_NOT = Patterns.of("(?<!(?:心配し|遠慮し|急が|いそが|あわて|慌て|気に(?:し|なさら)|無理(?:を)?し|緊張し|気を(?:遣|使|つか)わ))なく(?:て|っ)も?(?:いい|良い|よい|大丈夫|結構|(?:構|かま)(?:いません|わない))");
    private static final Pattern JA_NOT = Patterns.of("ないで(?:くださ|下さ|ね|よ|[、。！!]|$)|ないように(?:し|お願|くださ|[、。！!]|$)|(?:て|で)は(?:いけ|だめ|ダメ|なりま)|(?:ちゃ|じゃ)(?:だめ|ダメ|いけ)|禁止|禁食|絶食|(?:て|で)(?:い)?(?:ません|ない(?!か|で))");
    private static final Pattern JA_ANY_NOT = Patterns.of("ない|なく|なか|ません|ぬ|ず|禁|絶食|だめ|ダメ|駄目|いけ|まだ|未|不|控え|やめ|止め|中止|避け|結構|大丈夫|な[。！!よ]*$");
    // the edges written out: Android's engine has no (?U)
    private static final String L = "(?<![\\p{L}\\p{M}])(?:", R = ")(?![\\p{L}\\p{M}])";
    // thay vì nuốt vào: "instead of swallowing" for 飲み込まないで、吐き出して (PC thread, 2026-12-31)
    private static final Pattern VI_ANY_NOT = Patterns.of(L + "không|đừng|chưa|chẳng|cấm|chớ|tránh|khỏi|thôi|ngừng|dừng|ngưng|hạn chế|nhịn|kiêng|thay vì" + R);
    // đừng lo, đừng ngại: said in Japanese without a "not" (安心してください)
    // không cần, khỏi cần (need not) said as "has to" is the same mistake (2026-12-30); không cần vội is right as ゆっくりどうぞ
    private static final Pattern VI_NOT = Patterns.of(L + "(?:đừng|(?:không|khỏi|chẳng|chả) cần|khỏi phải)(?! (?:phải )?(?:lo|ngại|buồn|bận tâm|khách sáo|để bụng|sợ|vội|chỉnh)(?![\\p{L}\\p{M}]))|cấm|không được|không nên|chưa" + R);
    private static final Pattern VI_ASKS = Patterns.of("(?<![\\p{L}\\p{M}])(?:chưa|không)(?: (?:ạ|nhỉ|vậy|em|anh|chị|bà|ông|bác))* ?[?？]|được không");
    // speech has no question mark: "bác uống thuốc chưa" -> お薬は飲みましたか was marked as a lost "not yet" (2026-12-30). A question on both sides only
    private static final Pattern VI_ASKS_SPOKEN = Patterns.of("(?<![\\p{L}\\p{M}])(?<!^|[.,] |(?:dạ|vẫn|còn|cũng|thì|là),? )(?:chưa|không)(?: (?:ạ|nhỉ|vậy|thế|hả|em|anh|chị|bà|ông|bác|cô|chú))*\\s*(?:[.。]|$)");
    private static final Pattern JA_ASKS = Patterns.of("(?:(?:ます|ました|です|でした|ません|の|た|る|い)か|かな|かい|の)[。\\s]*$|[?？]");
    // 一錠しか飲んでいません -> "Tôi chỉ uống một viên": only one, right without a "not"
    private static final Pattern JA_ONLY = Patterns.of("しか[^。、！!？?]{0,14}?(?:ません|ない)");
    private static final Pattern VI_ONLY = Patterns.of(L + "chỉ|mỗi|duy nhất" + R);

    // quên chưa khóa = 鍵をかけ忘れた: the "not yet" belongs to the forgetting
    private static final Pattern VI_FORGOT = Patterns.of("(?<![\\p{L}\\p{M}])quên (?:mất )?(?:vẫn )?(?:chưa|không)(?![\\p{L}\\p{M}])");

    /** letters neither language is written with: a misheard sentence came back as one Hebrew word (device, 2026-12-31) */
    private static final Pattern OTHER_SCRIPT = Patterns.of("[\u0400-\u1CFF\uA8E0-\uA8FF\uAC00-\uD7AF\uFB1D-\uFDFF\uFE70-\uFEFC]");

    /** letters of a third script that the source does not have: never shown, another engine translates */
    static boolean otherScript(String text, String out) {
        return text != null && out != null && OTHER_SCRIPT.matcher(out).find() && !OTHER_SCRIPT.matcher(text).find();
    }

    /** ja <-> vi: the number whose unit changed, "not" when a prohibition or a "not yet" was lost, or null */
    public static String wrong(String src, String tgt, String text, String out) {
        return enabled() ? find(src, tgt, text, out) : null;
    }

    /** the same, whatever the setting says */
    public static String find(String src, String tgt, String text, String out) {
        if (text == null || out == null || out.trim().isEmpty()) return null;
        boolean fromJa = "ja".equals(src) && "vi".equals(tgt);
        if (!fromJa && !("vi".equals(src) && "ja".equals(tgt))) return null;
        if (otherScript(text, out)) return "script";
        String unit = UnitCheck.wrong(text, out);
        if (unit != null) return unit;
        String vi = Normalizer.normalize(fromJa ? out : text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (!fromJa && out.contains("忘れ")) vi = VI_FORGOT.matcher(vi).replaceAll("quên");
        if (fromJa ? (JA_NOT.matcher(VI_ONLY.matcher(vi).find() ? JA_ONLY.matcher(text).replaceAll("だけ") : text).find() || JA_NEED_NOT.matcher(text).find()) && !VI_ANY_NOT.matcher(vi).find()
                : VI_NOT.matcher(vi).find() && !VI_ASKS.matcher(vi).find() && !JA_ANY_NOT.matcher(out).find()
                        && !(VI_ASKS_SPOKEN.matcher(vi).find() && JA_ASKS.matcher(out).find())) return "not";
        return null;
    }
}
