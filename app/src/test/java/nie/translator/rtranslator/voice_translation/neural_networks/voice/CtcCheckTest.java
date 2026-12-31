package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.365: the CTC tail and the number comparison */
public class CtcCheckTest {
    static int failed = 0;
    static void eq(Object want, Object got, String what) {
        if (want == null ? got != null : !want.equals(got)) { System.out.println("FAIL " + what + ": " + got + " (want " + want + ")"); failed++; }
        else System.out.println("ok " + what);
    }

    public static void main(String[] a) {
        // the second sentence the transducer left out
        String tail = CtcCheck.tailToAdd("南箕輪村の役場に行きました。", "伊那市の郵便局にも行きました");
        eq("伊那市の郵便局にも行きました", tail, "dropped second sentence is taken");
        eq("南箕輪村の役場に行きました。伊那市の郵便局にも行きました", CtcCheck.withTail("南箕輪村の役場に行きました。", tail), "joined after the full stop");
        eq("はい。そうです", CtcCheck.withTail("はい", "そうです"), "a full stop put between");
        eq(null, CtcCheck.tailToAdd("はい、わかりました。", "た"), "one character (a shifted last piece) is not taken");
        eq(null, CtcCheck.tailToAdd("はい、わかりました。", "。"), "punctuation only is not taken");
        eq(null, CtcCheck.tailToAdd("はい、わかりました。", ""), "nothing after the transducer");
        eq(null, CtcCheck.tailToAdd("今日は寒いですね。", "寒いですね"), "already at the end");
        eq("お茶です", CtcCheck.tailToAdd("", "お茶です"), "transducer wrote nothing: the CTC text");
        // ctcEndTrim: a last clause only the transducer wrote
        eq("山田さん、鈴木さん。", CtcCheck.withoutUnheardEnd("山田さん、鈴木さん、小川です。", "山田さん鈴木さ。"), "a clause the CTC head has no letter of is taken off");
        eq("山田さん、鈴木さん、小川です。", CtcCheck.withoutUnheardEnd("山田さん、鈴木さん、小川です。", "山田さん鈴木さん小川です"), "both heads wrote it: kept");
        eq("山田さん、鈴木さん、小川です。", CtcCheck.withoutUnheardEnd("山田さん、鈴木さん、小川です。", "山田さん鈴木さん大きな声で"), "the CTC head heard other words there: kept");
        eq("はい、そうです、ね。", CtcCheck.withoutUnheardEnd("はい、そうです、ね。", "はいそうです"), "a short ending is not made-up words: kept");
        eq("今日は寒いですね。", CtcCheck.withoutUnheardEnd("今日は寒いですね。", "今日は"), "one clause only: kept");
        eq("しかし、明日は仕事がで", CtcCheck.withoutTailAfterCut("しかし、明日は仕事ができません。", "しかし明日は仕事がで"), "cut part: the ending only the transducer wrote is taken off");
        eq("しかし、明日は仕事ができる。", CtcCheck.withoutTailAfterCut("しかし、明日は仕事ができる。", "しかし明日は仕事がで"), "cut part: two letters are an ending, kept");
        eq("しかし、明日は仕事ができません。", CtcCheck.withoutTailAfterCut("しかし、明日は仕事ができません。", "しかし明日は仕事ができません"), "cut part: both heads wrote it, kept");
        eq("しかし、明日は仕事ができません。", CtcCheck.withoutTailAfterCut("しかし、明日は仕事ができません。", "しか"), "cut part: less than half would stay, kept");
        eq("はい、そうです", CtcCheck.withoutTailAfterCut("はい、そうです、ありがとう。", "はいそうです"), "cut part: no mark is left at the end");
        eq("はい。", CtcCheck.withoutTailAfterCut("はい。", ""), "cut part: no CTC text, kept");
        eq(null, CtcCheck.withoutTailAfterCut(null, "はい"), "cut part: no text");
        eq("高速道路は、雪のため", CtcCheck.withoutTailAfterCut("高速道路は、雪のため通行止め。", "高速道路は雪のため。"), "cut part: words nobody said");
        eq("true true false false", CtcCheck.trimsTail(true, -2) + " " + CtcCheck.trimsTail(false, -0.4) + " " + CtcCheck.trimsTail(false, -0.41)
                + " " + CtcCheck.trimsTail(false, Double.NaN), "looked at: cut in speech, or the CTC head is sure");
        eq("熱はありません。", CtcCheck.heardAgain("薬を飲みました。", "熱はありません。", "熱はありませ"), "heard again: the CTC tail's own words are added");
        eq(null, CtcCheck.heardAgain("薬を飲みました。", "明日は病院へ行きます。", "あすにして"), "heard again: other words than the CTC tail are not added");
        eq("明日は病院へ行きます。", CtcCheck.heardAgain("薬を飲みました。", "明日は病院へ行きます。", null), "heard again: no CTC tail known, as before");
        eq(null, CtcCheck.heardAgain("薬を飲みました。", null, "熱は"), "heard again: nothing heard");
        eq("山田さん、鈴木さん、小川です。", CtcCheck.withoutUnheardEnd("山田さん、鈴木さん、小川です。", "あ"), "a broken CTC text decides nothing");
        eq("山田さん、鈴木さん、小川です。", CtcCheck.withoutUnheardEnd("山田さん、鈴木さん、小川です。", ""), "no CTC text: kept");
        eq("、小川さんですよね。", CtcCheck.withoutUnheardEnd("、小川さんですよね。", "あ"), "nothing before the clause: kept, not 「。」");
        eq("あ、小川さんですよね。", CtcCheck.withoutUnheardEnd("あ、小川さんですよね。", "あ"), "one letter before the clause: kept");
        // numbers
        eq(java.util.Arrays.asList("15"), CtcCheck.numbers("一箱十五本です"), "kanji numeral read");
        eq(java.util.Arrays.asList("15"), CtcCheck.numbers("一箱１５本です"), "full-width digits");
        eq(true, CtcCheck.numbersDiffer("一箱十本です", "一箱15本です"), "十本 against 15本 differs");
        eq(false, CtcCheck.numbersDiffer("一箱15本です", "一箱十五本です"), "15 and 十五 agree");
        eq(false, CtcCheck.numbersDiffer("はい", "3時です"), "no number on one side: not a disagreement");
        eq(true, CtcCheck.numbersDiffer("24時間です", "201時間です"), "24 against 201 differs");
        // magi.366: the transducer's last word repeated at the start of the tail is taken off
        eq(null, CtcCheck.tailToAdd("行きました", "したよ"), "repeated last word: one character left is dropped");
        eq("郵便局にも行きました", CtcCheck.tailToAdd("役場に行きました。", "した。郵便局にも行きました"), "repeated last word taken off the tail");
        eq(false, CtcCheck.numbersDiffer("3時に来ます。", "3時に来ます。5時にも来ます", "5時にも来ます"), "a number in the dropped tail is not a disagreement");
        eq(true, CtcCheck.numbersDiffer("一箱十本です。", "一箱15本です。", ""), "misheard number with no tail still differs");
        // magi.367: between two recognizers
        eq("郵便局にも行きました。", CtcCheck.tailFromOther("役場に行きました。", "役場へ行きました。郵便局にも行きました。"), "other recognizer's second sentence");
        eq(null, CtcCheck.tailFromOther("役場に行きました。", "役場へ行きました。"), "nothing more in the other text");
        eq(null, CtcCheck.tailFromOther("はい", "はい、そうです"), "kept text too short to find");
        eq(null, CtcCheck.tailFromOther("お茶を飲みました。", "お水を飲んだ。"), "end not found in the other text");
        // magi.377: one character in common is not taken for the transducer's last piece written again
        eq("すぐ戻ります", CtcCheck.tailToAdd("行きます", "すぐ戻ります"), "one shared kana kept (a new sentence)");
        // the tail's sound heard again by the transducer
        eq("お風呂は夕方にします。", CtcCheck.heardAgain("朝食は終わりました。", "お風呂は夕方にします。"), "the transducer's own words");
        eq("郵便局にも行きました。", CtcCheck.heardAgain("役場に行きました。", "した。郵便局にも行きました。"), "the last word heard twice is taken off");
        eq(null, CtcCheck.heardAgain("朝食は終わりました。", ""), "nothing heard again: the CTC tail is not used");
        eq(null, CtcCheck.heardAgain("そうです。", "ね。"), "one character is not taken");
        float[] pcm = new float[16000];
        java.util.Arrays.fill(pcm, 0.1f);
        java.util.Arrays.fill(pcm, 6400, 7600, 0f);
        int start = CtcCheck.quietStart(pcm, 3, 8);
        eq(true, start >= 6400 && start + 800 <= 7600, "the pause between the two is found");
        eq(16000, CtcCheck.quietStart(pcm, 20, 22), "past the end: nothing to hear");
        eq("たくさんあります", CtcCheck.tailToAdd("見ました。", "たくさんあります"), "one shared kana kept after a full stop");
        // magi.428 (ctcOneCharTail): a sentence-final kana the transducer left out
        eq(null, CtcCheck.tailToAdd("そうです。", "ね", "そうですね。", false), "one kana: off, not taken");
        eq("ね", CtcCheck.tailToAdd("そうです。", "ね", "そうですね。", true), "one kana: on, taken");
        eq("そうですね。", CtcCheck.withTail("そうです。", "ね"), "one kana put before the full stop");
        eq("行きますか", CtcCheck.withTail("行きます", "か"), "one kana, no full stop");
        eq("そうですね", CtcCheck.withTail("そうです、", "ね"), "magi.431: one kana, a trailing comma dropped");
        eq(null, CtcCheck.tailToAdd("そうです。", "ね", "そうですね、はい", true), "the CTC text does not end with it");
        eq(null, CtcCheck.tailToAdd("そうです。", "は", "そうですは", true), "not a sentence-final kana");
        eq(null, CtcCheck.tailToAdd("はい、わかりました。", "た", "はい、わかりました", true), "already at the end (shifted last piece)");
        eq("よ", CtcCheck.tailToAdd("行きました", "したよ", "行きましたよ", true), "after the repeated last word, one kana left");
        eq(null, CtcCheck.tailToAdd("行きました", "したよ", "行きましたよ", false), "the same, off");
        eq(null, CtcCheck.tailToAdd("そうです。", "ね", null, true), "no CTC text");
        eq("伊那市の郵便局にも行きました", CtcCheck.tailToAdd("南箕輪村の役場に行きました。", "伊那市の郵便局にも行きました", "x", true), "on: longer tails as before");
        // a part the transducer wrote nothing for
        eq("明日は雨が降るそうです。", CtcCheck.whole("", "明日は雨が降るそうです。"), "nothing from the transducer: a long CTC text is used");
        eq(null, CtcCheck.whole("", "明日は雨。"), "too short a CTC text: Whisper decides");
        eq(null, CtcCheck.whole("", "。、、。、。、。、。"), "punctuation only");
        eq(null, CtcCheck.whole("明日は雨です。", "明日は雨が降るそうです。"), "the transducer wrote something: its text stays");
        eq(null, CtcCheck.whole("", null), "the check is off");
        // a short tail must be a word in hiragana
        eq(null, CtcCheck.tailToAdd("ダイハツ。", "ゴ買。"), "two letters that are no word are not added");
        eq("はい。", CtcCheck.tailToAdd("分かりました。", "はい。"), "a short answer in hiragana is added");
        eq("郵便局へ", CtcCheck.tailToAdd("役場です。", "郵便局へ"), "four letters are added as before");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
    }
}
