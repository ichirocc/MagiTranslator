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
        is("はい tie -> gemini", true, p.gemini && !p.drop);
        //Whisper unsure, otherwise equal
        p = AsrArbiter.pick("車椅子に移乗します。", "車椅子に移乗します。", -1.3, 5000, names, null);
        is("unsure whisper -> gemini", true, p.gemini);
        //the same name said again: not a copy (Gemini has it too)
        p = AsrArbiter.pick("鈴木さんをトイレに誘導します。", "鈴木さんをトイレに誘導します。", -0.1, 5000, names, "鈴木さんを居室に");
        is("same name again -> tie gemini", true, p.gemini);
        //Whisper dropped, Gemini a real sentence: kept
        p = AsrArbiter.pick("伊藤さんを", null, 0, 3188, names, null);
        is("short part kept", true, p.gemini && !p.drop);
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
