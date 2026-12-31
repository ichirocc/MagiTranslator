package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

import nie.translator.rtranslator.jane.DictOverlay;

/** NameHints: parsing of the setting and joining hints with the previous text. */
public class NameHintsTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    /** the built-in names changed by the user in Settings (DictOverlay): used at once, and back as they were */
    static void overlay() throws Exception {
        java.io.File tmp = java.nio.file.Files.createTempDirectory("namehints").toFile();
        DictOverlay.init(tmp);
        try {
            DictOverlay.Dict n = DictOverlay.NAME_KANJI, p = DictOverlay.PLACE_KANJI, f = DictOverlay.NAME_FIX, w = DictOverlay.ASR_HINT_WORDS;
            java.util.Map<String, String> bn = builtin(n), bp = builtin(p), bf = builtin(f), bw = builtin(w);
            DictOverlay.save(n, bn, "ソヤ", new String[]{"ソヤ", "曽谷", ""});
            check("曽谷さん".equals(NameHints.builtInFix("ソヤさん")) == false, "ソヤさん goes by the misheard forms first (征矢)");
            java.util.List<String> soya = new java.util.ArrayList<>();
            for (String k : bf.keySet()) if (k.contains("そりゃ") || k.contains("さやさや")) soya.add(k);
            check(soya.size() == 2, "the 征矢 rows are data");
            for (String k : soya) DictOverlay.delete(f, bf, k);
            check("曽谷さん、そりゃさん".equals(NameHints.builtInFix("ソヤさん、そりゃさん")), "征矢 changed: " + NameHints.builtInFix("ソヤさん、そりゃさん"));
            DictOverlay.save(f, bf, null, new String[]{"(?<!\\p{IsHan})宗谷(?=さん)", "征矢"});
            check("征矢さん".equals(NameHints.builtInFix("宗谷さん")), "misheard form added");
            DictOverlay.reset(f);
            DictOverlay.reset(n);
            check("征矢さん、征矢さん".equals(NameHints.builtInFix("ソヤさん、そりゃさん")), "征矢 back");
            DictOverlay.save(n, bn, null, new String[]{"テストダ", "試田$1", ""});
            check("試田$1さんと試田$1さん".equals(NameHints.builtInFix("テストダさんとてすとださん")), "name added, $ taken as written");
            DictOverlay.save(n, bn, "テストダ", new String[]{"テストダ", "試田", "kata"});
            check("試田さんとてすとださん".equals(NameHints.builtInFix("テストダさんとてすとださん")), "kata: katakana only");
            DictOverlay.delete(n, bn, "コバヤシ");
            check("コバヤシさん".equals(NameHints.builtInFix("コバヤシさん")), "name removed");
            DictOverlay.save(p, bp, null, new String[]{"テスト", "試戸", "hira"});
            check("試戸へ、試戸に".equals(NameHints.builtInFix("テストへ、てすとに")), "place added, short hiragana: " + NameHints.builtInFix("テストへ、てすとに"));
            DictOverlay.delete(w, bw, "name\tビクラム");
            check("".equals(NameHints.withDefaults("")) && "古田".equals(NameHints.withDefaults("古田")), "default name removed");
            DictOverlay.save(w, bw, null, new String[]{"care", "歩行器"});
            check(NameHints.builtInWordsIn("歩行器で松本へ").equals(java.util.Arrays.asList("歩行器", "松本")), "hint word added");
            for (String k : bn.keySet()) DictOverlay.delete(n, bn, k);
            for (String k : bp.keySet()) DictOverlay.delete(p, bp, k);
            DictOverlay.delete(n, bn, "テストダ");
            DictOverlay.delete(p, bp, "テスト");
            check("タナカさん、マツモトへ。はい".equals(NameHints.builtInFix("タナカさん、マツモトへ。はい")), "every row removed: text unchanged");
            for (DictOverlay.Dict d : new DictOverlay.Dict[]{n, p, f, w}) DictOverlay.reset(d);
        } finally {
            DictOverlay.init(null);
        }
        check("田中さん、松本へ".equals(NameHints.builtInFix("タナカさん、マツモトへ")) && "ビクラム".equals(NameHints.withDefaults("")), "back to the built-in tables");
    }

    private static java.util.Map<String, String> builtin(DictOverlay.Dict d) throws Exception {
        try (java.io.InputStream in = NameHints.class.getResourceAsStream("/" + d.path)) { return DictOverlay.builtinRows(d, DictOverlay.readAll(in)); }
    }

    public static void main(String[] args) throws Exception {
        check(NameHints.entries("古田さん、山田さん, 古田さん\n佐藤").equals(Arrays.asList("古田さん", "山田さん", "佐藤")), "split and dedup");
        check(NameHints.entries(null).isEmpty() && NameHints.entries(" 、 ").isEmpty(), "empty setting");
        check(" 古田さん、山田さん。".equals(NameHints.promptText("古田さん・山田さん")), "prompt text: names only without recent speech");
        check(NameHints.promptText("") == null && NameHints.promptText("", "こんにちは") == null, "nothing said lately, no names -> no prompt");
        check(" 古田さん、移乗、褥瘡、松本。".equals(NameHints.promptText("古田さん", "松本の褥瘡を見て、移乗します")), "only the built-in words said lately, care then Nagano");
        check(NameHints.builtInWordsIn("それよりも前の姿").isEmpty(), "unrelated speech: no care words");
        //magi.252: dictionary terms said lately join the prompt (Whisper and Parakeet share the dictionary)
        java.util.List<String> terms = java.util.Arrays.asList("ユマニチュード", "上伊那", "松本", "松本市", "x");
        check(" 古田さん、ユマニチュード。".equals(NameHints.promptText("古田さん", "ユマニチュードで介助します", terms)), "a dictionary term said lately");
        check(" 古田さん。".equals(NameHints.promptText("古田さん", "こんにちは", terms)), "dictionary terms not said: not in the prompt");
        check(NameHints.termsIn("松本市から来ました", terms).equals(java.util.Arrays.asList("松本市")), "longest only: 松本市, not 松本 too");
        check(Arrays.equals(NameHints.join(new int[]{1, 2}, new int[]{3}), new int[]{1, 2, 3}), "hints first");
        check(NameHints.join(null, null) == null, "nothing -> null");
        check(Arrays.equals(NameHints.join(null, new int[]{3}), new int[]{3}), "previous only");
        check(NameHints.join(new int[100], null).length == NameHints.MAX_TOKENS, "hints capped");
        String set = "古田=フルタ/フルッタ/フルーター/ウルタ、山田さん";
        check(NameHints.promptText(set).equals(" 古田、山田さん。"), "prompt holds names, not misheard forms");
        check("古田さん、こんにちは".equals(NameHints.fix("フルッタさん、こんにちは", set)), "misheard form -> name");
        check("古田さんと古田さん".equals(NameHints.fix("フルーターさんとウルタさん", set)), "longest form first, all forms");
        check("フルーツ".equals(NameHints.fix("フルーツ", set)), "other words unchanged");
        String one = "古田=フルタ";
        check("古田さんも車椅子".equals(NameHints.fix("フルターさんも車椅子", one)), "long vowel added -> name");
        check("フルーツさん".equals(NameHints.fix("フルーツさん", one)), "other word before honorific unchanged");
        check("フルター".equals(NameHints.fix("フルター", one)), "long-vowel form only before an honorific");
        check("大日方さん、上條さん".equals(NameHints.builtInFix("オビナタさん、かみじょうさん")), "built-in Nagano surnames (magi.117)");
        check("落ち着かない様子です".equals(NameHints.builtInFix("落ち着かない様子です")), "様子 is no honorific");
        check("ホリが深い".equals(NameHints.builtInFix("ホリが深い")), "short reading only before an honorific");
        check("岡田さんと望月さん".equals(NameHints.builtInFix("オカダさんとモチヅキさん")), "magi.235 surnames: " + NameHints.builtInFix("オカダさんとモチヅキさん"));
        check("長谷川さま".equals(NameHints.builtInFix("はせがわさま")), "magi.235 hiragana reading: " + NameHints.builtInFix("はせがわさま"));
        check("ながいさんぽ".equals(NameHints.builtInFix("ながいさんぽ")), "desk check: ながい (長い) not 永井: " + NameHints.builtInFix("ながいさんぽ"));
        check("永井さん".equals(NameHints.builtInFix("ナガイさん")), "ナガイさん still 永井さん");
        check("大島さんと上條主任".equals(NameHints.builtInFix("オオシマさんとカミジョウ主任")), "magi.239 大島 / 上條主任: " + NameHints.builtInFix("オオシマさんとカミジョウ主任"));
        check("ビクラム".equals(NameHints.withDefaults("")), "magi.239 default names: " + NameHints.withDefaults(""));
        check("チバに行く".equals(NameHints.builtInFix("チバに行く")), "magi.235: no honorific, no change");
        // magi.197: a long vowel / small tsu added to a built-in name (device 12-08 07:19)
        check("古田さんをベッドから".equals(NameHints.builtInFix("フルターさんをベッドから")), "フルターさん -> 古田さん: " + NameHints.builtInFix("フルターさんをベッドから"));
        check("古田さん".equals(NameHints.builtInFix("フルッタさん")), "フルッタさん -> 古田さん");
        check("フルーツさん".equals(NameHints.builtInFix("フルーツさん")), "an unknown reading stays");
        check("モーリさん".equals(NameHints.builtInFix("モーリさん")), "2-kana built-in readings are not stretched (モリ)");
        check("フルタイムさん".equals(NameHints.builtInFix("フルタイムさん")), "not inside a longer word");
        String v = "伊藤=イトウ,鈴木=スズキ";
        check("伊藤さんに会いたいです".equals(NameHints.fix("いどうさんに会いたいです", v)), "other voicing, hiragana -> name");
        check("鈴木さん".equals(NameHints.fix("ススキさん", v)), "voicing dropped -> name");
        check("自分がどうしたいか".equals(NameHints.fix("自分がどうしたいか", "加藤=カトウ")), "voicing only before an honorific");
        check("可能かどうか".equals(NameHints.fix("可能かどうか", "加藤=カトウ")), "かどうか is no name");
        check("イドウする".equals(NameHints.fix("イドウする", "伊藤=イト")), "short forms only exact");
        check("フルタ".equals(NameHints.fix("フルタ", "山田")), "no forms -> unchanged");
        check("古田".equals(NameHints.fix("フルタ", "古田＝フルタ")), "full-width =");
        check("ゴミを拾う、五味さん".equals(NameHints.fix("ゴミを拾う、ゴミさん", "五味=ゴミ")), "two kana: only before an honorific");
        check("はなして、花さん".equals(NameHints.fix("はなして、はなさん", "花=はな")), "はなして is no name");
        check("さくらい、桜が、桜さん".equals(NameHints.fix("さくらい、さくらが、さくらさん", "桜=さくら")), "hiragana: not in a longer word");
        check("フルタイムで古田さん".equals(NameHints.fix("フルタイムでフルタさん", "古田=フルタ")), "not inside a longer katakana word");
        check("かふるたい、古田さん".equals(NameHints.fix("かふるたい、ふるたさん", "古田=ふるた")), "hiragana: not after more hiragana");
        check("伊藤さん、こんにちは".equals(NameHints.fix("糸さん、こんにちは", "")), "built in: 糸さん -> 伊藤さん");
        check("伊藤様と伊藤先生".equals(NameHints.fix("糸様と糸先生", null)), "built in: other honorifics");
        check("毛糸さん".equals(NameHints.fix("毛糸さん", "")), "built in: 毛糸 kept");
        check("糸を通す".equals(NameHints.fix("糸を通す", "")), "built in: the word 糸 kept");
        check("小林さんと百瀬さん".equals(NameHints.fix("コバヤシさんとももせさん", "")), "Nagano names: kana -> kanji");
        check("征矢さん横に動いていきますよ".equals(NameHints.fix("さやさや横に動いていきますよ", "")), "さやさや -> 征矢さん");
        check("風がさやさやと".equals(NameHints.fix("風がさやさやと", "")), "さやさや otherwise kept");
        check("はい、征矢さんお待たせしました。征矢しげ子様".equals(NameHints.fix("はい、そりゃさんお待たせしました。そりゃしげ子様", "")), "そりゃさん / そりゃしげ子様 -> 征矢");
        check("そりゃそうだ。そりゃお客様も".equals(NameHints.fix("そりゃそうだ。そりゃお客様も", "")), "そりゃ otherwise kept");
        check("はい、大月さんもお薬".equals(NameHints.fix("はい、お薬さんもお薬", "大月=お薬さん")), "misheard form with honorific keeps it; お薬 alone kept");
        check("中島さんね、お待たせしました".equals(NameHints.fix("中島産年をお待たせしました", "")), "name + 産年を -> さんね、");
        check("古川さんね、はい".equals(NameHints.fix("古川産ね、はい", "古川")), "registered name + 産ね");
        check("北海道産のお米".equals(NameHints.fix("北海道産のお米", "")), "産 otherwise kept");
        check("長野産年".equals(NameHints.fix("長野産年", "")), "not after a non-name");
        check("古田さんと大槻さん".equals(NameHints.fix("フルタさんとおおつきさん", "")), "built-in default names: 古田, 大槻");
        check("小布施から小諸へ".equals(NameHints.fix("オブセからコモロへ", "")), "built-in default places");
        check("サクっと、時間たつのが、佐久へ".equals(NameHints.fix("サクっと、時間たつのが、サクへ", "")), "place: not in サクっと, 時間たつ");
        check("せなかの".equals(NameHints.fix("せなかの", "")), "place: not inside hiragana");
        check("上田市と茅野へ".equals(NameHints.fix("ウエダシとチノへ", "")), "short places: katakana");
        check("うえだから".equals(NameHints.fix("うえだから", "")), "short places: not from hiragana");
        check("原田さんと原さん".equals(NameHints.fix("ハラダさんとハラさん", "")), "names: longest first");
        check("おはらさん".equals(NameHints.fix("おはらさん", "")), "2-kana names: not from hiragana");
        check("胡桃沢さん".equals(NameHints.fix("くるみざわさん", "")), "names: hiragana");
        check("両角先生".equals(NameHints.fix("もろずみ先生", "")), "Nagano names: hiragana");
        check("ナカムラタさん".equals(NameHints.fix("ナカムラタさん", "")), "Nagano names: not inside a longer word");
        check("タパさん".equals(NameHints.fix("タパさん", "")), "other names unchanged");
        check("コバヤシ".equals(NameHints.fix("コバヤシ", "")), "no honorific -> unchanged");
        check("安曇野に行く".equals(NameHints.fix("アズミノに行く", "")), "place: katakana");
        check("しおじり".equals(NameHints.fix("しおじり", "x")) || "塩尻".equals(NameHints.fix("しおじり", "x")), "place: hiragana at the end");
        check("塩尻駅".equals(NameHints.fix("しおじり駅", "")), "place: hiragana before 駅");
        check("南箕輪村".equals(NameHints.fix("ミナミミノワ村", "")), "place: longest first");
        check("マツモトキヨシ".equals(NameHints.fix("マツモトキヨシ", "")), "place: not inside a longer katakana word");
        check("ビクラム".equals(NameHints.withDefaults("")) && "ビクラム".equals(NameHints.withDefaults(null)), "magi.202 defaults alone (magi.239: ビクラム only)");
        check("古田=フルタ、大島、ビクラム".equals(NameHints.withDefaults("古田=フルタ、大島")), "magi.202 defaults after the user's, a name already there not added twice");
        check(" 古田、ビクラム。".equals(NameHints.promptText(NameHints.withDefaults("古田=フルタ"))), "magi.202 defaults in the prompt after the user's names");
        check("小海町に行きます".equals(NameHints.fix("コウミ町に行きます", "")), "magi.207 place: town reading + 町");
        check("喬木村の役場".equals(NameHints.fix("タカギムラの役場", "")), "magi.207 place: ambiguous reading only with 村");
        check("南相木村".equals(NameHints.fix("ミナミアイキ村", "")), "magi.207 place: village");
        check("タカギさん".equals(NameHints.fix("タカギさん", "")) || "高木さん".equals(NameHints.fix("タカギさん", "")), "magi.207 a surname reading is not made a village");
        overlay();
        check("立科町と蓼科".equals(NameHints.fix("タテシナマチとタテシナ", "")), "magi.207 立科町 (with 町) and 蓼科 (alone)");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
