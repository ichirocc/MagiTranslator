package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/** NameHints: parsing of the setting and joining hints with the previous text. */
public class NameHintsTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check(NameHints.entries("古田さん、山田さん, 古田さん\n佐藤").equals(Arrays.asList("古田さん", "山田さん", "佐藤")), "split and dedup");
        check(NameHints.entries(null).isEmpty() && NameHints.entries(" 、 ").isEmpty(), "empty setting");
        check(" 古田さん、山田さん。".equals(NameHints.promptText("古田さん・山田さん")), "prompt text");
        check(NameHints.promptText("") == null, "no prompt when empty");
        check(Arrays.equals(NameHints.join(new int[]{1, 2}, new int[]{3}), new int[]{1, 2, 3}), "hints first");
        check(NameHints.join(null, null) == null, "nothing -> null");
        check(Arrays.equals(NameHints.join(null, new int[]{3}), new int[]{3}), "previous only");
        check(NameHints.join(new int[100], null).length == NameHints.MAX_TOKENS, "hints capped");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
