package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Japanese -> Vietnamese: a symptom or state said without a subject (頭が少し痛いです, 昨日の夜から寒気がします) came out with
 * "tôi" (Đầu tôi hơi đau, Tôi bị tức ngực): the model decided it was the speaker. Japanese leaves the person unsaid, and the
 * sentence may be the resident's or the carer's report; Vietnamese can leave it unsaid too (Đầu hơi đau, Bị tức ngực).
 * Own sentences 2026-12-29: 9 of 20 symptom sentences and 8 of 30 reports got "tôi" (production model, app rules).
 * Only when the Japanese names nobody (no 私 / 自分, no さん or family word), asks nothing of the listener and speaks of the body;
 * only the "tôi" of the body part (Đầu tôi, của tôi) and of the subject before a state verb (tôi bị, tôi đã) goes.
 * Not a guess of who it is: bác or bà is never put in. người tôi (my body) stays: người bị ... reads "a person". Plain Java.
 */
public final class ViUnsaidSubject {
    private ViUnsaidSubject() {}

    private static final Pattern JA_SOMEBODY = Patterns.of("私|わたし|わたくし|あたし|僕|ぼく|俺|おれ|自分|さん|様|さま|ちゃん|くん|君|先生|彼|父|母|夫|妻|息子|娘|主人|家族|利用者|患者|本人"
            + "|あなた|お前|子ども|子供|皆|みんな|方[がはもに]|ください|下さい|ちょうだい|ましょう|て(?:ね|よ|ほしい)|もらえ|くれ(?:ます|る|ない)か|ませんか|(?<!く)[てで][。！!？?…]*$");
    private static final Pattern JA_BODY = Patterns.of("痛|いた[いくかけ]|(?<!お)かゆ|痒|しびれ|痺れ|苦し|だる|寒気|悪寒|めまい|目眩|吐|むくん|むくみ|(?<!頑)張って|もたれ"
            + "|熱(?![心中])|咳|息が切れ|息切れ|気持ち悪|ふらつ|ふらふら|体重|下痢|便秘|かす[むみ]|イガイガ|ぼーっと|ぼうっと|震え|しんど|眠れな|寝られな|まだ(?:来|着い|届い|戻っ|帰っ)てい?(?:ません|ない)|食欲|転ん|転倒|[をに]打[ちっ]");
    private static final Pattern VI_ME = Patterns.of("(?<!\\p{L})(?<![Nn]gười )(?: của tôi|tôi |Tôi )(?=(?:đã|đang|vẫn|cứ|lại|cũng|hơi|rất|thấy|cảm thấy|bị|có|không|chưa|bắt đầu|đau|ngứa|tê|mờ|lạnh|sưng|phù|chướng|nôn|ói|ho|sốt|giảm|tăng)(?!\\p{L}))"
            + "|(?<=\\p{L}) của tôi(?!\\p{L})");
    private static final Pattern SENTENCE_HEAD = Patterns.of("(^|[.!?…]\\s+)(\\p{Ll})");

    /** the Vietnamese without the "tôi" the model put in; as it was when the Japanese says who it is or speaks of no symptom */
    public static String drop(String ja, String vi) {
        return ja == null || vi == null ? vi : MagiText.pick("unsaid", () -> dropJava(ja, vi), vi, ja);
    }

    private static String dropJava(String ja, String vi) {
        if (!vi.contains("tôi") && !vi.contains("Tôi")) return vi;
        if (JA_SOMEBODY.matcher(ja).find() || !JA_BODY.matcher(ja).find()) return vi;
        String t = VI_ME.matcher(vi).replaceAll("");
        Matcher m = SENTENCE_HEAD.matcher(t);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2).toUpperCase(java.util.Locale.ROOT)));
        m.appendTail(sb);
        t = sb.toString();
        return t.replaceAll("[\\s.,!?…]", "").isEmpty() ? vi : t;
    }
}
