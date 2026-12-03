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
        check(NameHints.promptText("古田さん・山田さん").startsWith(" 古田さん、山田さん、利用者さん、介護、移乗"), "prompt text: names, then care words");
        check(NameHints.promptText("").startsWith(" 利用者さん、") && NameHints.promptText("").contains("長野県"), "care, then Nagano words, without names");
        check(Arrays.equals(NameHints.join(new int[]{1, 2}, new int[]{3}), new int[]{1, 2, 3}), "hints first");
        check(NameHints.join(null, null) == null, "nothing -> null");
        check(Arrays.equals(NameHints.join(null, new int[]{3}), new int[]{3}), "previous only");
        check(NameHints.join(new int[100], null).length == NameHints.MAX_TOKENS, "hints capped");
        String set = "古田=フルタ/フルッタ/フルーター/ウルタ、山田さん";
        check(NameHints.promptText(set).startsWith(" 古田、山田さん、利用者さん"), "prompt holds names, not misheard forms");
        check("古田さん、こんにちは".equals(NameHints.fix("フルッタさん、こんにちは", set)), "misheard form -> name");
        check("古田さんと古田さん".equals(NameHints.fix("フルーターさんとウルタさん", set)), "longest form first, all forms");
        check("フルーツ".equals(NameHints.fix("フルーツ", set)), "other words unchanged");
        check("フルタ".equals(NameHints.fix("フルタ", "山田")), "no forms -> unchanged");
        check("古田".equals(NameHints.fix("フルタ", "古田＝フルタ")), "full-width =");
        check("フルタイムで古田さん".equals(NameHints.fix("フルタイムでフルタさん", "古田=フルタ")), "not inside a longer katakana word");
        check("かふるたい、古田さん".equals(NameHints.fix("かふるたい、ふるたさん", "古田=ふるた")), "hiragana: not after more hiragana");
        check("伊藤さん、こんにちは".equals(NameHints.fix("糸さん、こんにちは", "")), "built in: 糸さん -> 伊藤さん");
        check("伊藤様と伊藤先生".equals(NameHints.fix("糸様と糸先生", null)), "built in: other honorifics");
        check("毛糸さん".equals(NameHints.fix("毛糸さん", "")), "built in: 毛糸 kept");
        check("糸を通す".equals(NameHints.fix("糸を通す", "")), "built in: the word 糸 kept");
        check("小林さんと百瀬さん".equals(NameHints.fix("コバヤシさんとももせさん", "")), "Nagano names: kana -> kanji");
        check("両角先生".equals(NameHints.fix("もろずみ先生", "")), "Nagano names: hiragana");
        check("ナカムラタさん".equals(NameHints.fix("ナカムラタさん", "")), "Nagano names: not inside a longer word");
        check("タパさん".equals(NameHints.fix("タパさん", "")), "other names unchanged");
        check("コバヤシ".equals(NameHints.fix("コバヤシ", "")), "no honorific -> unchanged");
        check("安曇野に行く".equals(NameHints.fix("アズミノに行く", "")), "place: katakana");
        check("しおじり".equals(NameHints.fix("しおじり", "x")) || "塩尻".equals(NameHints.fix("しおじり", "x")), "place: hiragana at the end");
        check("塩尻駅".equals(NameHints.fix("しおじり駅", "")), "place: hiragana before 駅");
        check("南箕輪村".equals(NameHints.fix("ミナミミノワ村", "")), "place: longest first");
        check("マツモトキヨシ".equals(NameHints.fix("マツモトキヨシ", "")), "place: not inside a longer katakana word");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
