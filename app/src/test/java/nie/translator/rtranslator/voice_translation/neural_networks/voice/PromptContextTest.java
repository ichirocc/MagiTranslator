package nie.translator.rtranslator.voice_translation.neural_networks.voice;


/** Which texts are kept as context. Plain Java. */
public class PromptContextTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        for (String t : new String[]{"お金、お金。", "ここ、お金。", "ここ、ここ、ここ、", "やだ。"})
            yes(PromptContext.fragmentsOnly(t), "magi.330: fragments only: " + t);
        for (String t : new String[]{"ちょっと待ってて。", "お金のまま。", "メダルに変えようね。", "Cảm ơn.", "Cái này, cái này.", "", "  "})
            yes(!PromptContext.fragmentsOnly(t), "magi.330: kept as context: " + t);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
