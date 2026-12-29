package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.234: Shinshu (Nagano) dialect words, and the commonest Kansai endings, put into standard Japanese before translation, so PLaMo, HY-MT and Nano
 * translate the meaning instead of writing the sound (「ごしたい」 is "tired", not a word they know). Only words whose
 * dialect form is not also a standard word with another meaning (こわい, かじる, きのどくな are left: Ken to decide).
 * The text shown on the screen stays as said; only what goes to the translator changes. Plain Java.
 */
public final class ShinshuDialect {
    private ShinshuDialect() {}

    private static final String END = "(?=[。、！!？?…\\s」]|$|ね|よ|な|わ)";

    private static final String MAKES = "(?<=\\p{IsHan}[かがさたなばまらわ]せ|\\p{IsHan}[べめえけれてね]?させ|[てで]もらわせ|(?<!\\p{IsHan})(?![損得])\\p{IsHan}せ)";
    private static final Pattern[] FROM = {
            Patterns.of("ごした(?:い|ぁ|ー|ぇ)|ごしてぇ|ごしてー|ごしてえ"),
            Patterns.of("ごしたかった"),
            Patterns.of("しゃっこい"),
            Patterns.of("しゃっこく"),
            Patterns.of("ぬくとい|ぬくい"),
            Patterns.of("ぬくとく|ぬくく"),
            Patterns.of("ちょびっと"),
            Patterns.of("こちょばい"),
            Patterns.of("かたしといて"),
            Patterns.of("かたして"),
            Patterns.of("かたす" + END),
            Patterns.of("ずくなし"),
            Patterns.of("ずく(?=が|を|は|も|出|だ)"),
            Patterns.of("(?<![火灯気電])(?<!を)おつけ(?=[はがを]|の(?!まま)|も(?!の|し|でき))"),   // miso soup; 電気をおつけします is to switch on
            Patterns.of("(?<=[ぁ-んァ-ヶ一-龯ー])ずらか" + END),
            Patterns.of("(?<=[ぁ-んァ-ヶ一-龯ー])ずら" + END),
            Patterns.of("(?<=[ぁ-んァ-ヶ一-龯ー])だに(?=[。！!？?…\\s」]|$|ね|な)"),
            Patterns.of("だもんで|そいだで"),
            Patterns.of("おらほ"),
            Patterns.of("おいでなんし"),
            Patterns.of("おあがりなんし"),
            Patterns.of("じっちゃん"),
            Patterns.of("ばっちゃん"),
            // Kansai endings: 飲むで (I will drink) was read as "drink it", 立たへん (I do not) as "I cannot". へんで before へん:
            // 立たないで would forbid it
            Patterns.of("来[えぇ]?へん(?:で|わ)?(?=[。！!？?、\\s]|$)"),
            Patterns.of("くないで(?=[。！!]|$)"),
            // 飲ませへん (I do not let him drink), 話せへん (cannot speak): the verb goes on before せ, unlike 心配せえへん
            Patterns.of(MAKES + "へんかった"),
            Patterns.of(MAKES + "へん(?:で|わ)?(?=[。！!？?、\\s]|$)"),
            Patterns.of("(?:せ|し)[えいぃぇ]?へん(?:で|わ)(?=[。！!？?、\\s]|$)"),   // 心配せへんで: I am not worried, not "do not worry"
            Patterns.of("(?:せ|し)[えいぃぇ]?へん(?=[。！!？?、\\s]|$|で|の|ね|か|わ)|しいひん"),
            Patterns.of("(?<=[\\p{IsHan}](?:[かがさたなばまらわ]|[えけせてねべめれげきぎじちにびみり])|\\p{IsHan}べ|[てで])へんかった"),
            Patterns.of("(?<=[\\p{IsHan}](?:[かがさたなばまらわ]|[えけせてねべめれげきぎじちにびみり])|\\p{IsHan}べ|[てで])へん(?:で|わ)?(?=[。！!？?、\\s]|$)"),
            Patterns.of("でき(?:へん|ひん)(?:で|わ)?(?=[。！!？?、\\s]|$)"),
            Patterns.of("(?<=[\\p{IsHan}](?:[くぐすつぬぶむる]|[えけせてねべめれげぜきぎじちにびみり]る)|[言買使思洗歌手伝払違会]う|[てで]る|ある|いる|する|くる|なる|やる|いく)(?<![一二三四五六七八九幾]つ)で(?=[。！!]|$)"),
            Patterns.of("(?<=[\\p{IsHan}\\p{IsKatakana}ー]|そう|ええ|あかん)や(?:で|ねん)(?=[。！!]|$)(?<!部屋で|小屋で)"),
            Patterns.of("(?<=[いるた])ねん(?=[。！!]|$)"),
            Patterns.of("(?<=(?:っ|ん|い|し|\\p{IsHan}[えけせねべめれげきぎじちにびみり]?)[てで])や(?=[。！!]|$)"),
            // own sentences, 2026-12-29: 置いとかんといて came out as "please put" (both), 痛いがやって as "do it", ほかしといて
            // as "do it first" / "put it", えらかったら as "if you can go on" (Nepali), 聞かへんねん as "cannot hear"
            Patterns.of("せんといて"),
            Patterns.of("(?:こ|来)んといて"),
            Patterns.of("(?<=[かがさたなばまらわ])んといて"),
            Patterns.of("(?<=い)がやって(?=[。、！!]|$)"),
            Patterns.of("ほかし(?=とい|てお|て[、。ねよ])"),
            Patterns.of("えら(?=かったら|くなったら)"),
            Patterns.of("(?<=言っても)聞か(?:へん|ひん|ん)(?:ねん|のや|のよ)?(?=[。！!]|$)"),
            // あかんよ: was だめだよよ
            Patterns.of("(?<=[てでは]|たら|ちゃ|^)あかん(?:だよ|で|よ)?(?=[。！!、ねな]|$)"),
            Patterns.of("ほんま(?=[にや?？。！!]|$)"),
            Patterns.of("おおきに"),
    };
    private static final String[] TO = {
            "疲れた",
            "疲れた",
            "冷たい",
            "冷たく",
            "暖かい",
            "暖かく",
            "少し",
            "くすぐったい",
            "片付けておいて",
            "片付けて",
            "片付ける",
            "面倒くさがり",
            "やる気",
            "味噌汁",
            "だろうか",
            "だろう",
            "だね",
            "だから",
            "私たち",
            "いらっしゃい",
            "召し上がれ",
            "おじいさん",
            "おばあさん",
            "来ないよ",
            "くないよ",
            "なかった",
            "ないよ",
            "しないよ",
            "しない",
            "なかった",
            "ないよ",
            "できないよ",
            "よ",
            "だよ",
            "んだ",
            "ね",
            "しないで",
            "来ないで",
            "ないで",
            "と言っています",
            "捨て",
            "つら",
            "聞いてくれないんです",
            "だめだよ",
            "本当",
            "ありがとう",
    };

    /** the text with the dialect words in standard Japanese (the same object when nothing changed) */
    public static String toStandard(String ja) {
        if (ja == null || ja.isEmpty()) return ja;
        return MagiText.pick("dialect", () -> toStandardJava(ja), ja);
    }

    private static String toStandardJava(String ja) {
        String out = ja;
        for (int i = 0; i < FROM.length; i++) {
            Matcher m = FROM[i].matcher(out);
            if (m.find()) out = m.replaceAll(Matcher.quoteReplacement(TO[i]));
        }
        return out.equals(ja) ? ja : out;
    }
}
