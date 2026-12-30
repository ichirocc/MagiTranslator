package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A short Japanese answer (はい, いいえ, 大丈夫です, 結構です, いいです, ちょっと…) whose meaning depends on the
 * question just asked, written out in full so that the translation carries it:
 * <ul>
 *   <li>after a negative question, はい agrees with what was asked (まだ終わっていませんか？ → はい = not finished
 *       yet) and いいえ contradicts it: both become the statement they mean;</li>
 *   <li>after an offer (手伝いましょうか？ 袋はいりますか？), 大丈夫です / 結構です / いいです decline: not needed;</li>
 *   <li>after a request for permission or a check (使ってもいいですか？ 問題ないですか？) they agree;</li>
 *   <li>ちょっと… after a request declines it softly (ちょっと難しいです).</li>
 * </ul>
 * Translated as is, 結構です to a bag offered came out as हुन्छ ("all right", a yes) and はい to a negative
 * question as a bare हो. Without a question to read (start of a conversation) nothing is changed.
 */
public final class JaAnswer {
    private JaAnswer() {}

    /** What {@link #clarify} decided a short answer means: nothing, a decline (not needed) or a consent. */
    public enum Kind { NONE, DECLINE, CONSENT }

    /** the decline after an offer, as written out for the translation */
    public static final String DECLINE_TEXT = "大丈夫です、必要ありません。";
    /** the consent to a permission question, as written out for the translation */
    public static final String CONSENT_TEXT = "はい、問題ありません。";

    /** The decision {@link #clarify} takes for this answer (its text output unchanged). */
    public static Kind kind(String question, String answer) {
        String c = clarify(question, answer);
        if (c == null || c.equals(answer)) return Kind.NONE;
        return kindOf(c);
    }

    /**
     * The decision read back from the text the model was given (clarify's output, after the later rewrites which
     * leave these sentences as they are): what the translation checks see as the source.
     */
    public static Kind kindOf(String ja) {
        if (ja == null) return Kind.NONE;
        String t = ja.trim();
        if (t.equals(DECLINE_TEXT)) return Kind.DECLINE;
        if (t.equals(CONSENT_TEXT)) return Kind.CONSENT;
        return Kind.NONE;
    }

    private static final String END = "[。！？!?…・\\s]*$";
    private static final Pattern YES = Patterns.of("^(はい|ええ|うん)(、|。)?(そうです)?" + END);
    private static final Pattern NO = Patterns.of("^(いいえ|いえ|いや|ううん)(、|。)?(違います)?" + END);
    private static final Pattern FINE = Patterns.of("^(大丈夫|結構|いい|平気)(です|だよ|よ|ですよ)?" + END);
    private static final Pattern HESITATE = Patterns.of("^ちょっと(…|\\.\\.\\.|、|。)*" + END);

    // the question just asked, by its ending (the last sentence)
    private static final Pattern Q_END = Patterns.of("[？?]\\s*$|か[。\\s]*$");
    /** negative questions about a state: 終わっていませんか, 痛くないですか, ありませんか (not invitations: 行きませんか) */
    private static final Pattern NEG_Q = Patterns.of("(ていません|でいません|ていない|でいない|くない|ありません|がない|はない|もない)(ですか|か|の)?[？?]?\\s*$");
    private static final Pattern NOT_NEG_Q = Patterns.of("(じゃない|ではない|ではありません|じゃありません)(ですか|か)?[？?]?\\s*$");   // "isn't it X?" seeks agreement
    private static final Pattern OFFER = Patterns.of("(ましょうか|しようか|ようか|おうか|てあげようか|いりますか|要りますか|いる？|要る？|必要ですか|いかがですか|ほしいですか|欲しいですか)[？?]?\\s*$");
    private static final Pattern PERMISSION = Patterns.of("(てもいい|でもいい|てもよろしい|でもよろしい|ていい|でいい|問題ない|問題ありません|大丈夫|よろしい|いい)(ですか|でしょうか|か)?[？?]\\s*$");
    private static final Pattern REQUEST = Patterns.of("(てもらえますか|でもらえますか|てくれますか|でくれますか|ていただけますか|でいただけますか|できますか|られますか|てほしい|お願いできますか)[？?]?\\s*$");

    /**
     * 〜は結構です at the end of a sentence declines that thing (レジ袋は結構です = no bag, thank you); it came out
     * as "plastic bags are enough". Not それは結構ですね ("that's fine"), which ends in ね.
     */
    public static String declines(String ja) { return MagiText.pick("declines", () -> declinesJava(ja), ja); }

    private static String declinesJava(String ja) {
        if (ja == null) return "";
        String t = NO_NEED.matcher(ja.replaceAll("は結構です(?=[。！!]|$)", "はいりません")).replaceAll("いりません");
        return MYSELF_SO.matcher(t).replaceAll("いりません、$1ます");
    }

    /**
     * 自分でできるから大丈夫です: the same with the reason first. Only what the speaker does alone, at the start of a sentence: not
     * 本人が自分でできるから, a question, nor 大丈夫ですか.
     */
    private static final Pattern MYSELF_SO = Patterns.of("(?<=^|[。！!？?]\\s?|いえ、|いいえ、|いや、)((?:自分|一人|ひとり|1人)で(?:でき|食べられ|歩け|着られ|起きられ|立て|行け))(?:る|ます)(?:から|ので)、?(?:大丈夫|結構|けっこう|いい)です(?=[。！!]|$)");

    /**
     * 結構です、自分でできます / いいです、もうお腹がいっぱいです: declines, and says why. It came out as "not much" (धेरै छैन), "good" (राम्रो).
     * Not いいです、自分でやってください (go ahead), not praise (自分でできてすごいですね), a question, a condition (いっぱいなら).
     */
    private static final Pattern NO_NEED = Patterns.of("(?<=^|[。！!？?]\\s?|いえ、|いいえ、|いや、)(?:結構|けっこう|いい)です(?=[、。]\\s?(?![^。！!？?]*(?:[？?]|か(?:ね|な|しら)?(?:[。！!]|$)))(?:"
            + "(?:自分で|一人で|ひとりで|1人で)(?![^。！!？?]*(?:も(?:いい|よい|良い|大丈夫)|なら|たら|れば|[てで](?:もら|いただ|頂|くれ|くださ|下さ)))[^。！!？?]*(?:ます|できる)(?:から|ので)?(?=[。！!]|$)"
            + "|(?:もう)?(?:お腹|おなか)が?いっぱい(?=です|なの|なん|だ|で[、。]|[、。！!]|$)(?!だったら)|もう(?:食べ|飲め|入り)(?:られ)?ません(?!でした)))");

    /** A short answer, whose meaning the question before it may decide ({@link #clarify}). */
    static boolean dependsOnQuestion(String ja) {
        String a = ja.trim();
        return YES.matcher(a).matches() || NO.matcher(a).matches() || FINE.matcher(a).matches() || HESITATE.matcher(a).matches();
    }

    /** The answer written out for the translation, or the answer itself when the question does not decide it. */
    public static String clarify(String question, String answer) {
        if (question == null || answer == null) return answer;
        return MagiText.pick("clarify", () -> clarifyJava(question, answer), question, answer);
    }

    private static String clarifyJava(String question, String answer) {
        String a = answer.trim(), q = JaPerson.lastSentence(question);
        if (q.isEmpty() || !Q_END.matcher(q).find()) return answer;
        boolean yes = YES.matcher(a).matches(), no = NO.matcher(a).matches(), fine = FINE.matcher(a).matches();
        if (!yes && !no && !fine && !HESITATE.matcher(a).matches()) return answer;
        String core = q.replaceAll("[？?。\\s]+$", "").replaceAll("(ですか|でしょうか|か|の)$", "");
        if (NEG_Q.matcher(q).find() && !NOT_NEG_Q.matcher(q).find()) {
            if (yes) return "はい、" + statement(core) + "。";
            if (no) return "いいえ、" + positive(core) + "。";
        }
        if (fine && OFFER.matcher(q).find()) return DECLINE_TEXT;
        if (fine && PERMISSION.matcher(q).find()) return CONSENT_TEXT;
        if (!yes && !no && !fine && REQUEST.matcher(q).find()) return "ちょっと難しいです。";
        return answer;
    }

    // まだ終わっていません / 痛くないです / お怪我はありません
    static String statement(String core) {
        String s = core;
        if (s.endsWith("くない") || s.endsWith("がない") || s.endsWith("はない") || s.endsWith("もない")) s += "です";
        return s;
    }

    // the same statement made positive: 終わっています / 痛いです / お怪我はあります
    static String positive(String core) {
        String s = core;
        Matcher m;
        s = s.replaceFirst("^まだ", "もう");   // まだ終わっていません -> もう終わっています
        if ((m = Patterns.of("(て|で)いません$").matcher(s)).find()) return s.substring(0, m.start()) + m.group(1) + "います";
        if ((m = Patterns.of("(て|で)いない$").matcher(s)).find()) return s.substring(0, m.start()) + m.group(1) + "います";
        if (s.endsWith("くない")) return s.substring(0, s.length() - 3) + "いです";
        if (s.endsWith("くありません")) return s.substring(0, s.length() - 6) + "いです";   // magi.333: 痛くありません -> 痛いです
        if (s.endsWith("ありません")) return s.substring(0, s.length() - 5) + "あります";
        if (s.endsWith("ない")) return s.substring(0, s.length() - 2) + "あります";
        return s;
    }
}
