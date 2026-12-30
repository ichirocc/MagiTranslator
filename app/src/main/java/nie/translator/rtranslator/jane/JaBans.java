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

    /**
     * What has to come first, left out: ご飯を食べないで薬を飲まないで, 靴を脱がないで入らないで were read as two bans ("do not eat, do not take the medicine") or as
     * the opposite ("do not take off your shoes when you go in") by the phone's model, a larger one or both; 食べる前に is read right by both
     * (made-up sentences, 2026-12-30). With 、 after it, it can be two bans; 走らないで押さないで are two, and not in the list, and so are
     * 火を消さないで触らないで: only before leaving and sleeping it has to be out.
     */
    private static final Pattern FIRST = Patterns.of("(声を(?:かけ|掛け)|(?:声かけ|声掛け|ノック|確認|消毒|連絡|報告|説明)を?[しせ]|(?:マスク|ガウン|エプロン)を(?:[しせ]|つけ|着け)|ベルトを(?:[しせ]|締め|しめ)"
            + "|靴を脱が|(?:柵|サイドレール)を(?:上げ|あげ)|とろみを(?:つけ|付け)|とろみ剤を(?:入れ|いれ|つけ|混ぜ)|(?:ご飯|ごはん|食事|朝食|昼食|夕食|何か)を(?:食べ|とら|取ら)(?!(?:ないで|ずに)(?:お?水|お茶|飲み物|ジュース))"
            + "|よく(?:噛ま|嚙ま|かま)|(?:噛ま|嚙ま|かま)(?=(?:ないで|ずに)(?:飲|のみ|食べ))|歯を(?:磨か|みがか)|(?:ロック|鍵|カギ|かぎ)を(?:[しせ]|かけ|掛け)|(?:電気|明かり|テレビ|火|ガス)を消さ(?=(?:ないで|ずに)[^、。！!？?も]{0,8}(?:寝|眠|ねない|離れ|はなれ|出|行|いか|帰|外出))"
            + "|(?:私|わたし|職員|スタッフ|看護師|看護師さん|誰か|だれか|家族)(?:に言わ|を呼ば)|支え)"
            + "(?:ないで|ずに)(?=[^、。！!？?も]{1,16}ないで(?:(?:ください|下さい)(?!ま)|[ね。！!]|$))");
    /** 断らずに持って行かないで: "do not refuse, do not take it"; 許可なく is read right */
    private static final Pattern UNASKED = Patterns.of("(?:断ら|ことわら)(?:ないで|ずに)(?=[^、。！!？?も]{1,16}ないで(?:(?:ください|下さい)(?!ま)|[ね。！!]|$))");

    /** 水を飲まないで薬を飲まないで: "do not drink water, do not take the medicine"; 水なしで is read right */
    private static final Pattern DRY = Patterns.of("(お?水|お茶|白湯)を飲ま(?:ないで|ずに)(?=お?薬[^、。！!？?も]{1,12}ないで(?:(?:ください|下さい)(?!ま)|[ね。！!]|$))");

    /** ご飯を食べる前に; 声をかける前に is read as "before I call you", so another word stands for 声をかけずに */
    private static String first(String ja, String uncalled) {
        return FIRST.matcher(DRY.matcher(UNASKED.matcher(ja).replaceAll("許可なく")).replaceAll("$1なしで")).replaceAll(m -> m.group(1).startsWith("声") ? uncalled : Matcher.quoteReplacement(plain(m.group(1)) + "前に"));
    }

    /** the verb before ないで, ずに: 食べ -> 食べる, 脱が -> 脱ぐ, し, せ -> する */
    private static String plain(String stem) {
        String head = stem.substring(0, stem.length() - 1), last = stem.substring(stem.length() - 1);
        int at = "わかがさたなばまら".indexOf(last);
        return last.equals("し") || last.equals("せ") ? head + "する" : at < 0 ? stem + "る" : head + "うくぐすつぬぶむる".charAt(at);
    }

    static String forNepali(String ja) {
        if (!ja.contains("ないで")) return ja;
        return sentHome(first(UNWASHED.matcher(LEFT_SO.matcher(JaRequests.doNotLeave(ja)).replaceAll("$1たまま行かないで")).replaceAll("手を洗う前に"), "一言も言わずに"));
    }

    /** 家族が来るまで帰らせないでください: "do not let me go home" (both models, 2026-12-30) */
    private static final Pattern SENT_HOME = Patterns.of("(?<=^|[。、！!？?])((?:[^。、！!？?]{1,20}まで(?:は)?)?)([^。、！!？?]{0,10}?)(帰らせないで(?:ください|下さい|ね|[。！!]|$))");

    private static String sentHome(String ja) {
        return SENT_HOME.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + (namesSomebody(m.group(2)) ? "" : "利用者さんを") + m.group(2) + m.group(3)));
    }

    private static boolean namesSomebody(String s) { return A_PERSON.matcher(s).find() || JaSubject.namesSomebody(s); }

    /** 水を飲ませないで: "do not give me water", ほかの人の薬を飲ませないで: "do not let others take medicine" */
    private static final Pattern MADE_TO = Patterns.of("(?<=^|[。、！!？?])([^。、！!？?]{0,20}?)"
            + "(飲ませ|食べさせ|入浴させ|寝かせ|行かせ)(ないで(?:ください|下さい|ね|[。！!]|$))");
    private static final Pattern A_PERSON = Patterns.of("(?:人|方|子|子ども|子供|孫|父|母|夫|妻|娘|兄|姉|弟|妹|患者|相手|みんな|さん|様|さま|くん|君|ちゃん|家族|者|誰|だれ|私|わたし|僕|俺)[にを]");
    /** 他の人に触らないで with gloves on: "do not let others touch you" */
    private static final Pattern TOUCH = Patterns.of("((?:ほか|他)の(?:人|方|利用者さん))に触らないで");

    static String forVietnamese(String ja) {
        if (!ja.contains("ないで")) return ja;
        return MADE_TO.matcher(TOUCH.matcher(sentHome(first(ja, "知らせずに"))).replaceAll("$1に触れないで")).replaceAll(m -> {
            String others = m.group(1).replace("ほかの人の", "").replace("他の人の", "");
            if (namesSomebody(others)) return Matcher.quoteReplacement(m.group());
            boolean fed = m.group(2).equals("飲ませ") || m.group(2).equals("食べさせ");
            return Matcher.quoteReplacement("利用者さん" + (fed ? "に" : "を") + m.group(1) + m.group(2) + m.group(3));
        });
    }
}
