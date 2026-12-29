package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** magi.225 (plain Java, run by the release workflow) */
public class WhisperQuirksTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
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
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
