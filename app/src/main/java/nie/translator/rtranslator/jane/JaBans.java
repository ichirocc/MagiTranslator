package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Requests not to do something that the public model read as something else (110 sentences of care, 2026-12-27). Only what the model reads
 * changes. From MPtranslation (core-rs/src/rewrite/bans.rs); keep the two in step.
 */
final class JaBans {
    private JaBans() {}

    /** 柵を外して行かないで: "remove the rail and do not go" */
    private static final Pattern LEFT_SO = Patterns.of("(外し|抜い|はずし|ぬい|下げ|下ろし)て(?:行|い)かないで");
    /** 手を洗わないで触らないで: "do not wash your hands, do not touch" */
    private static final Pattern UNWASHED = Patterns.of("手を洗わ(?:ないで|ずに)(?=[^。、！!？?]{1,10}ないで)");

    static String forNepali(String ja) {
        if (!ja.contains("ないで")) return ja;
        return UNWASHED.matcher(LEFT_SO.matcher(JaRequests.doNotLeave(ja)).replaceAll("$1たまま行かないで")).replaceAll("手を洗う前に");
    }

    /** 水を飲ませないで: "do not give me water", ほかの人の薬を飲ませないで: "do not let others take medicine" */
    private static final Pattern MADE_TO = Patterns.of("(?<=^|[。、！!？?])([^。、！!？?]{0,20}?)"
            + "(飲ませ|食べさせ|入浴させ|寝かせ|行かせ)(ないで(?:ください|下さい|ね|[。！!]|$))");
    private static final Pattern A_PERSON = Patterns.of("(?:人|方|子|子ども|子供|孫|父|母|夫|妻|娘|兄|姉|弟|妹|患者|相手|みんな|さん|様|さま|くん|君|ちゃん|家族|者|誰|だれ|私|わたし|僕|俺)[にを]");
    /** 他の人に触らないで with gloves on: "do not let others touch you" */
    private static final Pattern TOUCH = Patterns.of("((?:ほか|他)の(?:人|方|利用者さん))に触らないで");

    static String forVietnamese(String ja) {
        if (!ja.contains("ないで")) return ja;
        return MADE_TO.matcher(TOUCH.matcher(ja).replaceAll("$1に触れないで")).replaceAll(m -> {
            String others = m.group(1).replace("ほかの人の", "").replace("他の人の", "");
            if (A_PERSON.matcher(others).find() || JaSubject.namesSomebody(others)) return Matcher.quoteReplacement(m.group());
            boolean fed = m.group(2).equals("飲ませ") || m.group(2).equals("食べさせ");
            return Matcher.quoteReplacement("利用者さん" + (fed ? "に" : "を") + m.group(1) + m.group(2) + m.group(3));
        });
    }
}
