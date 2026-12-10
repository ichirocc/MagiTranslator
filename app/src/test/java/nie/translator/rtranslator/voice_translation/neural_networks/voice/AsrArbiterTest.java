package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;
import java.util.List;

/** plain-Java checks for AsrArbiter on device magi.162 parts (no JUnit: run by CI with javac/java) */
public class AsrArbiterTest {
    static int fail = 0;
    static void is(String what, boolean want, boolean got) { if (want != got) { fail++; System.out.println("FAIL " + what); } }

    public static void main(String[] a) {
        List<String> names = Arrays.asList("古田", "伊藤美咲", "伊藤", "鈴木", "田中");
        //194839 / 194643: Gemini has the name, Whisper broke it
        AsrArbiter.Pick p = AsrArbiter.pick("伊藤美咲さんをトイレに誘導します。", "糸を見下きさんをトイレに誘導します。", -0.24, 4596, names, null);
        is("伊藤美咲 -> gemini", true, p.gemini);
        //194830: Whisper wrote 鈴木 from its prompt (the previous part), Gemini heard 田中
        p = AsrArbiter.pick("田中さんをベッドから車椅子に移動します。その後、古田さんをベッドから車椅子に移動します。",
                "鈴木さんをベッドから車椅子に移乗します。その後、古田さんをベッドから車椅子に移乗します。", -0.11, 11508, names,
                "もう眠いので鈴木さんを教室にお連れしてベッドで寝てもらってください。");
        is("鈴木 copied -> gemini", true, p.gemini);
        //Gemini's 移動 against Whisper's (fixed) 移乗, same names: the care word wins
        p = AsrArbiter.pick("鈴木さんをベッドから車椅子に移動します。", "鈴木さんをベッドから車椅子に移乗します。", -0.15, 8000, names, null);
        is("移乗 -> whisper", false, p.gemini);
        //noise: 「ピコ。」 from 6 s, Whisper kept nothing -> dropped
        p = AsrArbiter.pick("ピコ。", null, 0, 6152, names, null);
        is("ピコ dropped", true, p.drop);
        //「Then ちゃん、ちょって。」 against Whisper's text
        p = AsrArbiter.pick("Then ちゃん、ちょって。", "それじゃあちょっと待って。", -0.4, 4980, names, null);
        is("Latin -> whisper", false, p.gemini);
        //a short real reply when Whisper also heard it: Gemini (a tie)
        p = AsrArbiter.pick("はい。", "はい。", -0.2, 6772, names, null);
        is("はい tie, sure whisper -> whisper (magi.212, same text)", false, p.gemini || p.drop);
        //Whisper unsure, otherwise equal
        p = AsrArbiter.pick("車椅子に移乗します。", "車椅子に移乗します。", -1.3, 5000, names, null);
        is("unsure whisper -> gemini", true, p.gemini);
        //the same name said again: not a copy (Gemini has it too)
        p = AsrArbiter.pick("鈴木さんをトイレに誘導します。", "鈴木さんをトイレに誘導します。", -0.1, 5000, names, "鈴木さんを居室に");
        is("same name again -> tie, sure whisper (same text)", false, p.gemini);
        // ---- magi.212 ----
        //a tie: Whisper sure (>= -0.35) wins, unsure Gemini wins
        p = AsrArbiter.pick("車椅子に移動します。", "車椅子に移動しますね。", -0.3, 5000, names, null);
        is("tie, whisper -0.30 -> whisper", false, p.gemini);
        p = AsrArbiter.pick("車椅子に移動します。", "車椅子に移動しますね。", -0.4, 5000, names, null);
        is("tie, whisper -0.40 -> gemini", true, p.gemini);
        //「はい」 in 6 s that is mostly kept silence (voiced 600 ms): not tiny
        p = AsrArbiter.pick("はい。", "はいはい、そうです。", -0.6, 6000, 600, names, null);
        is("short voiced はい: no g-tiny", false, p.why.contains("g-tiny"));
        p = AsrArbiter.pick("はい。", "はいはい、そうです。", -0.6, 6000, 5000, names, null);
        is("5 s of sound: g-tiny", true, p.why.contains("g-tiny"));
        p = AsrArbiter.pick("ピコ。", null, 0, 6152, 300, names, null);
        is("ピコ, Whisper empty, little sound: still dropped", true, p.drop);
        is("anchored care word", true, AsrArbiter.anchored("トイレに誘導します", names));
        is("anchored name", true, AsrArbiter.anchored("古田さん", names));
        is("FLEURS ja on Nepali not anchored", false, AsrArbiter.anchored("この動画はここまでです。", names));
        //Whisper dropped, Gemini a real sentence: kept
        p = AsrArbiter.pick("伊藤さんを", null, 0, 3188, names, null);
        is("short part kept", true, p.gemini && !p.drop);
        // ---- magi.184 ----
        //Whisper copied the previous part (its prompt) as a whole; Gemini heard something else
        String prev = "古田さんを居室にお連れしてベッドで休んでもらってください。";
        p = AsrArbiter.pick("お茶をお持ちしましょうか。", "古田さんを居室にお連れしてベッドで休んでもらってください。", -0.2, 3000, names, prev);
        is("whole copy -> gemini", true, p.gemini);
        is("whole copy why", true, p.why.contains("w-copy"));
        //magi.240: Parakeet has no prompt: the same text said again is not a copy
        p = AsrArbiter.pick("お茶をお持ちしましょうか。", "古田さんを居室にお連れしてベッドで休んでもらってください。", -0.2, 3000, 3000, names, prev, 0, false);
        is("parakeet: no w-copy", false, p.why.contains("w-copy"));
        //a care word shared with the previous part no longer favours Whisper (it is its prompt): 移動 vs 移乗 still Whisper's
        p = AsrArbiter.pick("鈴木さんを車椅子に移動します。", "鈴木さんを車椅子に移乗します。", -0.15, 5000, names, "車椅子を持ってきます");
        is("care word with context -> whisper", false, p.gemini);
        //Whisper's ending on silence against Gemini's real words
        p = AsrArbiter.pick("お疲れさまです。", "ご視聴ありがとうございました", -0.3, 3000, names, null);
        is("ending -> gemini", true, p.gemini);
        is("ending why", true, p.why.contains("w-ending"));
        //a decoding loop
        p = AsrArbiter.pick("トイレに行きます。", "トイレに行きます。トイレに行きます。トイレに行きます。", -0.3, 2500, names, null);
        is("loop -> gemini", true, p.gemini);
        //Gemini heard a fraction of a long part, Whisper the whole (not tiny: 5 letters)
        p = AsrArbiter.pick("お願いします", "田中さんを食堂までお連れして、お昼ご飯の準備をお願いします", -0.2, 9000, names, null);
        is("short gemini -> whisper", false, p.gemini);
        //SpO2 is a care word said as letters, not Latin noise
        p = AsrArbiter.pick("SpO2は98です。", "エスピーオーツーは98です。", -0.4, 3000, names, null);
        is("SpO2 not latin -> gemini", true, p.gemini && !p.why.contains("g-latin"));
        //magi.239: Whisper empty, a Japanese sentence with letters in it is kept; mostly Latin is still noise
        p = AsrArbiter.pick("認められた特許技術 FTC 比例制御回路", "", -1.95, 4050, 4040, names, null, 0.92);
        is("FTC in a Japanese sentence -> gemini", true, p.gemini && !p.drop);
        p = AsrArbiter.pick("Thank you.", "", -1.95, 4050, 4040, names, null, 0.92);
        is("Thank you. -> drop", true, p.drop);
        //magi.150: Gemini heard 入浴 as ニューヨーク; Whisper's care word wins, and the context point is Gemini's only
        p = AsrArbiter.pick("ニューヨークの準備をします。", "入浴の準備をします。", -0.3, 3000, names, "お風呂の後に入浴の準備")
        ;
        is("入浴 vs ニューヨーク -> whisper", false, p.gemini);
        //magi.216: Whisper empty, 「いいえ」 at the end of 6 s (kept silence): kept when the part is voiced
        p = AsrArbiter.pick("いいえ。", "", 0, 6000, 400, names, null, 0.9);
        is("voiced いいえ, whisper empty: kept", false, p.drop);
        p = AsrArbiter.pick("ピコ。", "", 0, 6000, 6000, names, null, 0.2);
        is("unvoiced ピコ, whisper empty: g-tiny drop", true, p.drop);
        p = AsrArbiter.pick("ピコ。", "", 0, 6000, 6000, names, null);
        is("not measured: g-tiny drop as before", true, p.drop);
        //magi.219: Whisper empty, a long Gemini text from a part with no pitch period: dropped; voiced: kept
        p = AsrArbiter.pick("おじさん、うん、これが、あ、", "", 0, 3000, 3000, names, null, 0.15);
        is("unvoiced long gemini, whisper empty: dropped", true, p.drop);
        p = AsrArbiter.pick("翻訳できない理由を教えてください。", "", 0, 3000, 3000, names, null, 0.95);
        is("voiced gemini, whisper empty: kept", false, p.drop);
        //similar() bounds
        is("similar same", true, AsrArbiter.similar("鈴木さんを居室に", "鈴木さんを居室に") > 0.99);
        is("similar none", true, AsrArbiter.similar("鈴木さん", "お茶") < 0.01);
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
