package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.225 (plain Java, run by the release workflow) */
public class WhisperQuirksTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        yes(WhisperQuirks.madeUpDialogue("「アデキダー」", -1.83), "quoted, -1.83: made up");
        yes(WhisperQuirks.madeUpDialogue("「なお、落ちてな、あそこに」", -1.24), "quoted, -1.24: made up");
        yes(WhisperQuirks.madeUpDialogue("「おう」「じばん」「おう、わんわん」", -1.23), "several quoted segments: made up");
        yes(!WhisperQuirks.madeUpDialogue("「帰らないけど、温泉だよ」", -0.60), "quoted but sure: kept");
        yes(!WhisperQuirks.madeUpDialogue("田中さんが「痛い」と言っています。", -1.3), "a quote inside a sentence: not this rule");
        yes(!WhisperQuirks.madeUpDialogue("ここは部屋じゃ。", -1.5), "no quotes: not this rule");
        yes("帰らないけど、温泉だよ。".equals(WhisperQuirks.unquoted("「帰らないけど、温泉だよ」")), "unquoted");
        yes("いただきます。ありがとう。".equals(WhisperQuirks.unquoted("「いただきます」「ありがとう」")), "segments joined");
        yes("はい!".equals(WhisperQuirks.unquoted("「はい!」")), "magi.421 ending mark kept, no 。 added");
        yes("田中さんが「痛い」と言っています。".equals(WhisperQuirks.unquoted("田中さんが「痛い」と言っています。")), "inner quote kept");
        yes("".equals(WhisperQuirks.unquoted("「」")), "empty quotes: nothing left (desk check)");
        yes("".equals(WhisperQuirks.unquoted("「 」「」。")), "blank segments: nothing left");
        yes(WhisperQuirks.keepPrompted("リフトを使ってベッドに移動してください。ユマニチュードの技法を使ってケアを進めてください。", -0.015,
                "リュフトを使ってベッドに動してください。今に中止の技法を使ってケアを進めてください。", -0.198), "09:51:07: the first pass kept");
        yes(!WhisperQuirks.keepPrompted("ユマニチュードの技法を使ってケアを進めてください。", -0.21, "(音)", -1.72), "retry heard a tag: not kept");
        yes(!WhisperQuirks.keepPrompted("お薬を入れてください。", -1.24, "お薬を入れてください。", -1.5), "first pass unsure: not kept");
        yes(!WhisperQuirks.keepPrompted("ノックは3回行い様子を3秒確認します。", -0.1, "雨が降っています。", -0.3), "other words: not kept");
        yes(!WhisperQuirks.keepPrompted("入室します。", -0.2, "入室します。", -0.1), "retry surer: the retry stands");
        yes(WhisperQuirks.madeUpText("1987年(昭和62年)4月1日 東京都交通局(東京都交通局)の駅として開業"), "magi.296: device 19:38 made up");
        yes(WhisperQuirks.madeUpText("東京都交通局(東京都交通局)の駅"), "a name repeated in brackets");
        yes(!WhisperQuirks.madeUpText("1987年4月1日に開業しました。"), "a plain date: kept");
        yes(!WhisperQuirks.madeUpText("体温(37度)を測ります。"), "brackets with other words: kept");
        yes(!WhisperQuirks.madeUpText("翻訳は何語で動いてますか。"), "speech: kept");
        yes(WhisperQuirks.madeUpText("Hãy subscribe cho kênh Ghiền Mì Gõ Để không bỏ lỡ những video hấp dẫn"), "MPtranslation noise: vi channel outro");
        yes(WhisperQuirks.madeUpText("Cảm ơn các bạn đã theo dõi và hẹn gặp lại."), "MPtranslation noise: follow and see you again");
        yes(WhisperQuirks.madeUpText("सब्सक्राइब गर्नुहोस्"), "MPtranslation noise: ne subscribe");
        yes(!WhisperQuirks.madeUpText("Tôi muốn đi vệ sinh."), "vi speech: kept");
        yes(!WhisperQuirks.madeUpText("मलाई टाउको दुख्छ।"), "ne speech: kept");
        for (String t : new String[]{"Ấn Độ Phạm.", "Ấn Độ Phạm", "Ấn Độ.", "Ấn Đại Pháp.", "Ấn Đại Phật", "Ấn Động, Cà Hà", "Ấn Đại."})
            yes(WhisperQuirks.madeUpText(t), "magi.328: night noise written as " + t);
        yes(!WhisperQuirks.madeUpText("Tôi đã đi Ấn Độ."), "magi.328: India in a sentence: kept");
        yes(!WhisperQuirks.madeUpText("Ấn Độ, đúng rồi."), "magi.328: India with more words: kept");
        yes(WhisperQuirks.madeUpAfterEmpty(true, -1.71), "magi.310: 18:20:54 dropped");
        yes(WhisperQuirks.madeUpAfterEmpty(true, -1.30), "magi.310: 18:28:56 clerk dropped");
        yes(!WhisperQuirks.madeUpAfterEmpty(true, -0.47), "magi.310: 18:24:53 speech kept");
        yes(!WhisperQuirks.madeUpAfterEmpty(false, -1.71), "magi.310: Parakeet not empty: other rules");
        yes(WhisperQuirks.endingAfterEmpty(true, "ご視聴ありがとうございました"), "magi.312: ending dropped");
        yes(WhisperQuirks.endingAfterEmpty(true, "チャンネル登録よろしくお願いします"), "magi.312: channel ending dropped");
        yes(!WhisperQuirks.endingAfterEmpty(true, "おやすみなさい。おやすみなさい"), "magi.312: real goodnight kept");
        yes(!WhisperQuirks.endingAfterEmpty(true, "字幕が見えません"), "magi.312: 字幕 alone kept");
        yes(!WhisperQuirks.endingAfterEmpty(false, "ご視聴ありがとうございました"), "magi.312: Parakeet not empty: other rules");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
