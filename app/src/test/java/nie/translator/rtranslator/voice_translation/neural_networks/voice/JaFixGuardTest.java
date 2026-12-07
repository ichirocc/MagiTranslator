package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** When Gemini Nano's proofread Japanese is used (magi.177 desk check cases). Plain Java. */
public class JaFixGuardTest {
    static int failures = 0;

    static void is(String input, String fixed, String expected) {
        String got = JaFixGuard.check(input, fixed);
        if (got.equals(expected)) System.out.println("ok   " + input + " -> " + fixed + " : " + got);
        else { failures++; System.out.println("FAIL " + input + " -> " + fixed + " : " + got + " (expected " + expected + ")"); }
    }

    public static void main(String[] args) {
        // homophone fixes are used
        is("解除お願いします", "介助お願いします", "changed");
        is("古田さんの解除をお願い", "古田さんの介助をお願い", "changed");
        is("食事解除", "食事介助", "changed");
        is("気象しました", "起床しました", "changed");
        is("新党は大丈夫", "寝相は大丈夫", "changed");
        // short ones: magi.176 rejected these ("too different")
        is("解除", "介助", "changed");
        is("解除して", "介助して", "changed");
        is("解除。", "介助。", "changed");
        // short ones: only a same-length swap
        is("はい", "いいえ", "rejected (too different)");
        is("トイレ", "トイレへ", "rejected (too different)");
        is("はい", "いえ", "rejected (too different)");   // a kana swap changes the meaning: only kanji for kanji
        is("右手を上げて", "左手を上げて", "changed");   // kanji for kanji is allowed (Nano is asked to fix recognition errors only)
        // punctuation or spaces only: nothing to translate again (magi.176 translated 「田中さん。」 again)
        is("田中さん", "田中さん。", "same");
        is("お風呂入りますか", "お風呂入りますか？", "same");
        is("田中さん 起きました", "田中さん、起きました。", "same");
        is("「はい」", "はい", "same");
        // still a change when words are added beside punctuation
        is("お風呂入りますか", "お風呂に入りますか？", "changed");
        // rejected
        is("解除お願いします", "介助をお願いします。（解除→介助）", "rejected (brackets)");
        is("トイレ", "トイレに行きたいです", "rejected (length)");
        is("排泄の解除", "排せつの介助", "rejected (too different)");   // kanji rewritten to kana: not a homophone fix
        is("ご視聴ありがとうございました", "ご視聴ありがとうございました", "same");
        is("田中さん", "", "rejected (empty)");
        is("田中さん", "。", "rejected (empty)");
        is("今日は天気がいいですね", "明日の予定を確認します", "rejected (too different)");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("JaFixGuardTest: all passed");
    }
}
