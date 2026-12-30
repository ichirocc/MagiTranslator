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
    private static final Pattern JA_NOT = Patterns.of("ないで(?:くださ|下さ|ね|よ|[、。！!]|$)|ないように(?:し|お願|くださ|[、。！!]|$)|(?:て|で)は(?:いけ|だめ|ダメ|なりま)|(?:ちゃ|じゃ)(?:だめ|ダメ|いけ)|禁止|禁食|絶食|(?:て|で)(?:い)?(?:ません|ない(?!か|で))");
    private static final Pattern JA_ANY_NOT = Patterns.of("ない|なく|なか|ません|ぬ|ず|禁|絶食|だめ|ダメ|駄目|いけ|まだ|未|不|控え|やめ|止め|中止|避け|結構|大丈夫|な[。！!よ]*$");
    // the edges written out: Android's engine has no (?U)
    private static final String L = "(?<![\\p{L}\\p{M}])(?:", R = ")(?![\\p{L}\\p{M}])";
    private static final Pattern VI_ANY_NOT = Patterns.of(L + "không|đừng|chưa|chẳng|cấm|chớ|tránh|khỏi|thôi|ngừng|dừng|ngưng|hạn chế|nhịn|kiêng" + R);
    // đừng lo, đừng ngại: said in Japanese without a "not" (安心してください)
    private static final Pattern VI_NOT = Patterns.of(L + "đừng(?! (?:lo|ngại|buồn|bận tâm|khách sáo|để bụng|sợ)(?![\\p{L}\\p{M}]))|cấm|không được|không nên|chưa" + R);
    private static final Pattern VI_ASKS = Patterns.of("(?<![\\p{L}\\p{M}])(?:chưa|không)(?: (?:ạ|nhỉ|vậy|em|anh|chị|bà|ông|bác))* ?[?？]|được không");

    /** ja <-> vi: the number whose unit changed, "not" when a prohibition or a "not yet" was lost, or null */
    public static String wrong(String src, String tgt, String text, String out) {
        return enabled() ? find(src, tgt, text, out) : null;
    }

    /** the same, whatever the setting says */
    public static String find(String src, String tgt, String text, String out) {
        if (text == null || out == null || out.trim().isEmpty()) return null;
        boolean fromJa = "ja".equals(src) && "vi".equals(tgt);
        if (!fromJa && !("vi".equals(src) && "ja".equals(tgt))) return null;
        String unit = UnitCheck.wrong(text, out);
        if (unit != null) return unit;
        String vi = Normalizer.normalize(fromJa ? out : text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (fromJa ? JA_NOT.matcher(text).find() && !VI_ANY_NOT.matcher(vi).find()
                : VI_NOT.matcher(vi).find() && !VI_ASKS.matcher(vi).find() && !JA_ANY_NOT.matcher(out).find()) return "not";
        return null;
    }
}
