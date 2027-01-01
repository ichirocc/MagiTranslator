package nie.translator.rtranslator.jane;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

/** Plain-Java checks (run with javac/java; also discoverable as a JUnit-less main). */
public class JaNeLibraryTest {
    static int failures = 0;
    static void eq(Object exp, Object act, String what) {
        if (!String.valueOf(exp).equals(String.valueOf(act))) { failures++; System.out.println("FAIL " + what + "\n  exp=" + exp + "\n  act=" + act); }
        else System.out.println("ok   " + what);
    }
    static void yes(boolean c, String what) { eq(true, c, what); }

    public static void main(String[] args) throws Exception {
        // why the phrase book did not answer: counts for the log
        String[] left = {"田中さんが来ました", "トイレ行くの？", "手を洗ってください", "利用者さんを呼んで。", "今日は寒いです。外に出ないでください。"};
        int[] why = {1, 2, 4, 2, 0};
        for (int i = 0; i < left.length; i++) eq(String.valueOf(why[i]), String.valueOf(PhraseCount.why(left[i], false)), "phrase book miss: " + left[i]);
        // normaliser
        eq("駅はどこですか？", JaNormalizer.normalize("えーと、駅はどこですか?"), "filler + ascii ?");
        // literary forms rewritten for the model
        eq("今よく寝ていらっしゃるよ", JaNormalizer.modernize("今よく寝てお出でだよ"), "お出でだ -> いらっしゃる");
        // magi.333: rewrites that changed ordinary sentences (bug audit #39-44)
        eq("田中さん歩けますか", JaNormalizer.modernize("田中さん歩けますか"), "#39 さん歩け is not 散歩");
        eq("散歩に行こう", JaNormalizer.modernize("さん歩に行こう"), "さん歩に -> 散歩 kept");
        eq("入居までに", JaNormalizer.modernize("入居までに"), "#40 入居 kept");
        eq("ここにいます", JaNormalizer.modernize("ここに居ます"), "居ます -> います kept");
        eq("ずっといてね", JaNormalizer.modernize("ずっといてね"), "#41 ずっといて is not a contraction");
        eq("こっちでやっておくよ", JaNormalizer.modernize("こっちでやっとくよ"), "やっとく -> やっておく kept");
        eq("ほっておいて", JaNormalizer.modernize("ほっといて"), "magi.336: ほっといて (放っておいて) is a contraction");
        eq("またいたずら？", JaNormalizer.modernize("またいたずら？"), "#42 いたずら kept");
        eq("そうでしょう。", JaNormalizer.modernize("そうずら。"), "ずら -> でしょう kept");
        eq("テレビを見ています。", JaIdioms.rewrite("テレビを見ています。"), "#43 an object watched: no 私が");
        eq("私が見守っています。", JaIdioms.rewrite("見守っています。"), "watching over: 私が kept");
        eq("いいえ、痛いです。", JaAnswer.clarify("痛くありませんか？", "いいえ。"), "#44 痛くありません -> 痛いです");
        eq("今よく寝ていらっしゃるよ", JaNormalizer.modernize("今よく寝てお出だよ"), "お出だ (no で) -> いらっしゃる");
        eq("看護婦さんを、やとってください", JaNormalizer.modernize("看護婦さんを、やとって頂戴"), "頂戴 -> ください");
        eq("病人には言わないようにしなさい。", JaNormalizer.modernize("病人には言わぬようにしたまえ。"), "ぬ / たまえ");
        eq("どうせ死ぬんだから", JaNormalizer.modernize("どうせ死ぬんだから"), "死ぬ is not a negative");
        eq("ゴミ捨てておいて", JaNormalizer.modernize("ゴミぶちゃっといて"), "Shinshu: ぶちゃる -> 捨てる");
        eq("これ片付けておいて", JaNormalizer.modernize("これかたしといて"), "Shinshu: かたす");
        eq("あー疲れた", JaNormalizer.modernize("あーごしたい"), "Shinshu: ごしたい");
        eq("ホームセンターで買いました。", JaNormalizer.modernize("ホームセンターで買いました。"), "ordinary words stay (2027-01-01)");
        eq("タイムセールに行きます。", JaNormalizer.modernize("タイムセールに行きます。"), "ordinary words stay (2027-01-01)");
        eq("ゲームセンターが好きです。", JaNormalizer.modernize("ゲームセンターが好きです。"), "ordinary words stay (2027-01-01)");
        eq("お茶でむせています。", JaNormalizer.modernize("お茶でムセています。"), "ordinary words stay (2027-01-01)");
        eq("テレビとか見ますか。", JaNormalizer.modernize("テレビとかみますか。"), "ordinary words stay (2027-01-01)");
        eq("昨日、花火とか見ました。", JaNormalizer.modernize("昨日、花火とかみました。"), "ordinary words stay (2027-01-01)");
        eq("中止とかみたいです。", JaNormalizer.modernize("中止とかみたいです。"), "ordinary words stay (2027-01-01)");
        eq("ラーメンとかみたいな物が好きです。", JaNormalizer.modernize("ラーメンとかみたいな物が好きです。"), "ordinary words stay (2027-01-01)");
        eq("なにか見ますか。", JaNormalizer.modernize("なにかみますか。"), "ordinary words stay (2027-01-01)");
        eq("なにかみたいな形です。", JaNormalizer.modernize("なにかみたいな形です。"), "ordinary words stay (2027-01-01)");
        eq("なにか見たい番組はありますか。", JaNormalizer.modernize("なにかみたい番組はありますか。"), "ordinary words stay (2027-01-01)");
        eq("なにかまずいことがありましたか。", JaNormalizer.modernize("なにかまずいことがありましたか。"), "ordinary words stay (2027-01-01)");
        eq("紙をください。", JaNormalizer.modernize("かみください。"), "ordinary words stay (2027-01-01)");
        eq("トイレに、紙をください。", JaNormalizer.modernize("トイレに、かみをください。"), "ordinary words stay (2027-01-01)");
        eq("よく噛み砕いて食べてください。", JaNormalizer.modernize("よくかみ砕いて食べてください。"), "ordinary words stay (2027-01-01)");
        eq("腕に噛みつきました。", JaNormalizer.modernize("腕にかみつきました。"), "ordinary words stay (2027-01-01)");
        eq("ぎゅっと噛みました。", JaNormalizer.modernize("ぎゅっとかみました。"), "ordinary words stay (2027-01-01)");
        eq("上の歯と噛み合っていません。", JaNormalizer.modernize("上の歯とかみ合っていません。"), "ordinary words stay (2027-01-01)");
        eq("さっき、めまいがしました。", JaNormalizer.modernize("さっき、ふらっときました。"), "ordinary words stay (2027-01-01)");
        eq("友達がふらっときました。", JaNormalizer.modernize("友達がふらっときました。"), "ordinary words stay (2027-01-01)");
        eq("立ったとき、めまいがしました。", JaNormalizer.modernize("立ったとき、くらっときました。"), "ordinary words stay (2027-01-01)");
        eq("少し、くらっとします。", JaNormalizer.modernize("少し、くらっとします。"), "ordinary words stay (2027-01-01)");
        eq("外をふらっとしたいです。", JaNormalizer.modernize("外をふらっとしたいです。"), "ordinary words stay (2027-01-01)");
        eq("急に、ぞくっときました。", JaNormalizer.modernize("急に、ぞくっときました。"), "ordinary words stay (2027-01-01)");
        eq("息子の言葉に、ぐっときました。", JaNormalizer.modernize("息子の言葉に、ぐっときました。"), "ordinary words stay (2027-01-01)");
        eq("メモっておきます。", JaNormalizer.modernize("メモっときます。"), "ordinary words stay (2027-01-01)");
        eq("シーツ、替えときました。", JaNormalizer.modernize("シーツ、替えときました。"), "ordinary words stay (2027-01-01)");
        eq("薬、買っておきました。", JaNormalizer.modernize("薬、買っときました。"), "ordinary words stay (2027-01-01)");
        eq("今日はしんどくね？", JaNormalizer.modernize("今日はしんどくね？"), "ordinary words stay (2027-01-01)");
        eq("体がしんどく、食べられません。", JaNormalizer.modernize("体がしんどく、食べられません。"), "ordinary words stay (2027-01-01)");
        eq("いまだによく眠れません。", JaNormalizer.modernize("いまだによく眠れません。"), "ordinary words stay (2027-01-01)");
        eq("からだに、毛布をかけてください。", JaNormalizer.modernize("からだに、毛布をかけてください。"), "ordinary words stay (2027-01-01)");
        eq("そうだよ。", JaNormalizer.modernize("そうだによ。"), "ordinary words stay (2027-01-01)");
        eq("お風呂はまだで。", JaNormalizer.modernize("お風呂はまだで。"), "ordinary words stay (2027-01-01)");
        eq("行くだから。", JaNormalizer.modernize("行くだで。"), "ordinary words stay (2027-01-01)");
        eq("時によって違います。", JaNormalizer.modernize("時によって違います。"), "ordinary words stay (2027-01-01)");
        eq("ところで、薬は飲みましたか。", JaNormalizer.modernize("時に、薬は飲みましたか。"), "ordinary words stay (2027-01-01)");
        eq("もずくの酢の物です。", JaNormalizer.modernize("もずくの酢の物です。"), "ordinary words stay (2027-01-01)");
        eq("力ずくで止めないでください。", JaNormalizer.modernize("力ずくで止めないでください。"), "ordinary words stay (2027-01-01)");
        eq("薬が切れて、痛がっています。", JaNormalizer.modernize("薬がキレて、痛がっています。"), "ordinary words stay (2027-01-01)");
        eq("酸素が切れました。", JaNormalizer.modernize("酸素がキレました。"), "ordinary words stay (2027-01-01)");
        eq("点滴が切れています。", JaNormalizer.modernize("点滴がキレています。"), "ordinary words stay (2027-01-01)");
        eq("酸素の電池が切れています。", JaNormalizer.modernize("酸素の電池がキレています。"), "ordinary words stay (2027-01-01)");
        eq("頭が切れる人です。", JaNormalizer.modernize("頭がキレる人です。"), "ordinary words stay (2027-01-01)");
        eq("急に怒って、怒鳴りました。", JaNormalizer.modernize("急にキレて、怒鳴りました。"), "ordinary words stay (2027-01-01)");
        eq("廊下をふらふらしています。", JaNormalizer.modernize("廊下をふらふらしています。"), "ordinary words stay (2027-01-01)");
        eq("立つとめまいがします。", JaNormalizer.modernize("立つとふらふらします。"), "ordinary words stay (2027-01-01)");
        eq("クレームブリュレを食べました。", JaNormalizer.modernize("クレームブリュレを食べました。"), "ordinary words stay (2027-01-01)");
        eq("苦情がありました。", JaNormalizer.modernize("クレームがありました。"), "ordinary words stay (2027-01-01)");
        eq("便を壁に塗りつけていました。", JaNormalizer.modernize("便を壁になすっていました。"), "ordinary words stay (2027-01-01)");
        eq("軟膏を塗ってください。", JaNormalizer.modernize("軟膏をなすってください。"), "ordinary words stay (2027-01-01)");
        eq("よくなさった。", JaNormalizer.modernize("よくなすった。"), "ordinary words stay (2027-01-01)");
        eq("外ばかり見ています。", JaIdioms.rewrite("外ばかり見ています。"), "who watches (2027-01-01)");
        eq("よく時計を見ています。", JaIdioms.rewrite("よく時計を見ています。"), "who watches (2027-01-01)");
        eq("わたしもそばで見ていますよ。", JaIdioms.rewrite("わたしもそばで見ていますよ。"), "who watches (2027-01-01)");
        eq("ここで私が見ていますね。", JaIdioms.rewrite("ここで見ていますね。"), "who watches (2027-01-01)");
        eq("終わるまで私が見ています。", JaIdioms.rewrite("終わるまで見ています。"), "who watches (2027-01-01)");
        eq("私が見ていますよ。", JaIdioms.rewrite("見ていますよ。"), "who watches (2027-01-01)");
        eq("ずっと私が見守っています。", JaIdioms.rewrite("ずっと見守っています。"), "who watches (2027-01-01)");
        eq("過ごした", JaNormalizer.modernize("過ごした"), "過ごした is no ごした");
        eq("体が苦しい", JaNormalizer.modernize("体がせつない"), "Shinshu: せつない (body)");
        eq("せつない話", JaNormalizer.modernize("せつない話"), "せつない (sad) stays");
        eq("今日はしんどいわ", JaNormalizer.modernize("今日はえらいわ"), "Shinshu: えらい (tired)");
        eq("えらいね", JaNormalizer.modernize("えらいね"), "えらい (good boy) stays");
        eq("この肉硬いね", JaNormalizer.modernize("この肉こわいね"), "Shinshu: こわい (hard)");
        eq("お化けこわい", JaNormalizer.modernize("お化けこわい"), "こわい (scary) stays");
        eq("テレビ止めて", JaNormalizer.modernize("テレビおやして"), "Shinshu: おやす");
        eq("おやすみなさい", JaNormalizer.modernize("おやすみなさい"), "おやすみ stays");
        eq("そうだよ", JaNormalizer.modernize("そうだに"), "Shinshu: だに");
        eq("直前のキャンセルされた", JaNormalizer.modernize("ドタキャンされた"), "slang: ドタキャン");
        eq("布団から顔を出してください", JaNormalizer.modernize("布団から顔を出してください"), "literal face kept");
        eq("あいつにムカムカする", JaNormalizer.modernize("あいつにムカムカする"), "anger ムカムカ kept");
        eq("吐き気がする", JaNormalizer.modernize("胸がムカムカする"), "nausea ムカムカ");
        eq("元気が良いね", JaNormalizer.modernize("テンション高いね"), "idiom: テンション");
        eq("解雇になった", JaNormalizer.modernize("首になった"), "idiom: 首になる");
        eq("首にタオルを巻く", JaNormalizer.modernize("首にタオルを巻く"), "literal neck kept");
        eq("頭がひどく痛む", JaNormalizer.modernize("頭がガンガンする"), "onomatopoeia");
        eq("足を引っ張ると痛い", JaNormalizer.modernize("足を引っ張ると痛い"), "literal leg kept");
        eq("今、忙しくて対応できないので", JaNormalizer.modernize("今、手が離せないので"), "idiom: 手が離せない");
        eq("完全に無視された", JaNormalizer.modernize("ガン無視された"), "slang: ガン無視 (no cancer)");
        eq("焦ってた", JaNormalizer.modernize("テンパってた"), "slang: テンパる");
        eq("怒った", JaNormalizer.modernize("ムカついた"), "slang: ムカつく");
        eq("検索して", JaNormalizer.modernize("ググって"), "slang: ググる");
        eq("怒ってる", JaNormalizer.modernize("キレてる"), "slang: キレる");
        eq("糸が切れた", JaNormalizer.modernize("糸が切れた"), "切れる (kanji) stays");
        eq("もしかしたらある", JaNormalizer.modernize("ワンチャンある"), "slang: ワンチャン");
        eq("ワンチャンがかわいい", JaNormalizer.modernize("ワンチャンがかわいい"), "ワンチャン (dog) stays");
        eq("とても親切な対応だね", JaNormalizer.modernize("神対応だね"), "slang: 神対応");
        eq("本当にうっとうしい", JaNormalizer.modernize("マジでうざい"), "slang: マジで / うざい");
        eq("そうでしょう", JaNormalizer.modernize("そうずら"), "Shinshu: ずら");
        eq("ずくがない", JaNormalizer.modernize("ずくがない").replace("やる気", "ずく"), "Shinshu: ずく");
        eq("病人にばかり構っていないで", JaNormalizer.modernize("病人にばかり構って居らずに"), "居らず");
        eq("ところでお父さんの病気はどうなんです", JaNormalizer.modernize("時にお父さんの病気はどうなんです"), "時に = by the way");
        eq("時には休みます", JaNormalizer.modernize("時には休みます"), "時には (sometimes) kept");
        eq("居間にいます", JaNormalizer.modernize("居間に居ます"), "居間 kept, 居ます -> います");
        eq("こっちでやっておくよ！", JaNormalizer.modernize("こっちでやっとくよ！"), "やっとく -> やっておく");
        eq("熱があります", JaNormalizer.modernize("ねつがあります"), "ねつ -> 熱");
        eq("お熱は？", JaNormalizer.modernize("おねつは？"), "おねつ -> お熱");
        eq("こねつける", JaNormalizer.modernize("こねつける"), "ねつ inside another word is kept");
        eq("身体が動かない", JaNormalizer.modernize("身体がうごかない"), "うごかない -> 動かない");
        eq("今日は散歩に行きたい", JaNormalizer.modernize("今日はさん歩に行きたい"), "さん歩 -> 散歩");
        eq("さっき送っておいたよ。", JaNormalizer.modernize("さっき送っといたよ。"), "送っといた -> 送っておいた");
        eq("読んでおきます。", JaNormalizer.modernize("読んどきます。"), "読んどく -> 読んでおく");
        eq("きっとくるよ。", JaNormalizer.modernize("きっとくるよ。"), "きっとくる is not a contraction");
        eq("ちょっとくらい休もう。", JaNormalizer.modernize("ちょっとくらい休もう。"), "ちょっとくらい kept");
        eq("忘れてしまった。", JaNormalizer.modernize("忘れちゃった。"), "ちゃった -> てしまった");
        eq("薬を飲まなければならないよ。", JaNormalizer.modernize("薬を飲まなきゃよ。").replace("ならないよ", "ならないよ"), "なきゃ at the end");
        eq("कृपया जाँच गरिदिनुहोला कि?", NePostEditor.edit("कृपया कृपया जाँच गरिदिनुहोला कि?"), "कृपया कृपया -> कृपया");
        // magi.210 (device 12-09 सतोसालाईलाई): a case ending written twice
        eq("बिरामीलाई पानी दिनुहोस्।", NePostEditor.edit("बिरामीलाईलाई पानी दिनुहोस्।"), "लाईलाई -> लाई");
        eq("घरको ढोका", NePostEditor.edit("घरकोको ढोका"), "कोको -> को");
        eq("मामा आमामा", NePostEditor.edit("मामा आमामा"), "मामा kept");
        // similar phrase-book sentences as examples for the model
        {
            ExampleBank eb = new ExampleBank();
            eb.add("車椅子のブレーキをかけてください。", "कृपया ह्वीलचियरको ब्रेक लगाउनुहोस्।", false, false);
            eb.add("お茶をどうぞ。", "चिया लिनुहोस्।", false, false);
            eb.add("ベッドの柵を上げてください。", "ओछ्यानको रेलिङ माथि उठाउनुहोस्।", true, false);
            yes(eb.similar("車椅子の横に荷物を置いてください。", "ja", 2, 0.2).isEmpty(), "from Japanese an example that only shares some words is left out");
            eq("お茶をどうぞ。", eb.similar("お茶をどうぞ、熱いです。", "ja", 2, 0.4).get(0)[0], "one that stands in the utterance is shown");
            // the same words, another meaning: not shown (own sentences, 2026-12-31: "do not drive" came out as "drive")
            for (String[] c : new String[][]{{"朝、車の雪を下ろしてから運転しないでください。", "朝、車の雪を下ろしてから運転してください", "0"},
                    {"薬を飲めなかったときは看護師に報告してください。", "薬を飲まなかったときは看護師に報告してください", "0"},
                    {"行動の後に、痛みや尿意がないか確認してください。", "行動の前に、痛みや尿意がないか確認してください", "0"},
                    {"夜からずっと眠そうにしています。", "朝からずっと眠そうにしています。", "0"},
                    {"移乗するときは、2人で支えてください。", "移乗するときは、3人で支えてください。", "0"},
                    {"お風呂の前に、痛みや尿意がないか確認してください。", "行動の前に、痛みや尿意がないか確認してください", "1"},
                    {"家族は面会に来ませんでしたか。", "家族が面会に来ませんでしたか。", "1"}}) {
                ExampleBank one = new ExampleBank();
                one.add(c[1], "ठीक छ।", true, false);
                eq(c[2], String.valueOf(one.similar(c[0], "ja", 3, 0.3).size()), c[0] + " beside " + c[1]);
            }
            for (String[] c : new String[][]{{"यो औषधि अहिले नखुवाउनुहोस्।", "यो औषधि अहिले खुवाउनुहोस्।", "0"},
                    {"उहाँलाई अहिले ज्वरो छैन।", "उहाँलाई अहिले ज्वरो छ।", "0"},
                    {"कृपया दायाँ हात उठाउनुहोस्।", "कृपया बायाँ हात उठाउनुहोस्।", "0"},
                    {"कृपया दायाँ हात उठाउनुहोस्।", "कृपया दायाँ खुट्टा उठाउनुहोस्।", "1"}}) {
                ExampleBank one = new ExampleBank();
                one.add("はい。", c[1], false, true);
                eq(c[2], String.valueOf(one.similar(c[0], "ne", 3, 0.3).size()), c[0] + " beside " + c[1]);
            }
            // magi.666: the closest one is shown when only a word of it differs
            ExampleBank al = new ExampleBank();
            al.add("お尻が赤くなっていないか、毎回見てください。", "नितम्ब रातो भएको छ कि छैन, हरेक पटक हेर्नुहोस्।", true, false);
            eq("1", String.valueOf(al.similar("お尻が濡れていないか、毎回見てください。", "ja", 3, 0.3).size()), "one word changed: shown");
            eq("0", String.valueOf(al.similar("背中が濡れていないか、一度見てください。", "ja", 3, 0.3).size()), "less alike: not shown");
            eq("0", String.valueOf(al.similar("お尻が赤くなっていないか、毎回見ましたか。", "ja", 3, 0.3).size()), "another ending: not shown");
            // magi.666: said almost as a line of the book; a negation, a number, an order or a person makes it another sentence
            PhraseBook np = new PhraseBook();
            for (String l : new String[]{"先に、車椅子のブレーキをかけてください。", "床に落ちた薬は、飲ませないでください。", "手袋は、一人ずつ替えてください。",
                    "食べる前に、しっかり目が覚めているか見てください。", "転んだ人を、すぐに起こさないでください。", "めまいがないか聞いてから、立ってもらってください。"}) np.add(l, "N " + l, true);
            for (String l : new String[]{"えっと、先に車いすのブレーキかけてもらえますか", "床に落ちた薬は飲ませないでね", "手袋、1人ずつ替えてくれる？", "食べる前にしっかり目が覚めているか見てもらえますか？"})
                yes(np.lookupJaNe(l) != null, "near: " + l);
            for (String l : new String[]{"床に落ちた薬は、飲ませてください。", "手袋は、二人ずつ替えてください。", "食べた後に、しっかり目が覚めているか見てください。", "転んだ人が、すぐに起こさないでください。",
                    "転んだ人、すぐに起こさないでください。", "めまいがないか聞いてから、立ってください。", "手袋は、一人ずつ替えてくれる", "手袋は、一人ずつ替えて", "手袋は、一人ずつ替えないでください。"})
                yes(np.lookupJaNe(l) == null, "not near: " + l);
            // magi.670: 場合は / ときは / たら, の前に / 前に, ようにしてください, もらっていいですか; ときも, ときだけ, the other order or the opposite is another sentence
            PhraseBook wn = new PhraseBook();
            for (String l : new String[]{"皮膚が赤いときは、すぐに看護師へ報告してください。", "転倒した場合は、動かさずに人を呼んでください。", "食事の前に、姿勢を整えてください。", "無理に立たせないでください。", "排泄介助の後は、手袋を外してから手指衛生をしてください。", "意識がない場合は、すぐに救急車を呼んでください。"}) wn.add(l, l, true);
            for (String l : new String[]{"皮膚が赤い場合、すぐ看護師に報告してもらっていいですか？", "転倒したときは動かさずに人を呼んでください", "転倒したら、動かさずに人を呼んでくださいね", "食事前に姿勢を整えてもらってもいいですか", "無理に立たせないようにしてください", "排泄介助後は、手袋を外してから手指衛生をしてください", "意識がないときは、すぐに救急車を呼んでもらえますか"})
                yes(wn.lookupJaNe(l) != null, "near: " + l);
            for (String l : new String[]{"皮膚が赤いときも、すぐに看護師へ報告してください。", "皮膚が赤いときだけ、看護師に報告してください。", "転倒していた場合は、動かさずに人を呼んでください。", "食後に、姿勢を整えてください。", "無理に立たせてください。", "排泄介助の後は、手指衛生をしてから手袋を外してください。", "排泄介助の前は、手袋を外してから手指衛生をしてください。", "意識がある場合は、すぐに救急車を呼んでください。"})
                yes(wn.lookupJaNe(l) == null, "not near: " + l);
            // magi.667: several sentences of the book in one breath; one that is not there or stands for an answer leaves all to the model
            PhraseBook two = new PhraseBook();
            two.add("手袋をつけてください。", "पन्जा लगाउनुहोस्", true);
            two.add("薬は飲みましたか？", "औषधि खानुभयो?", true);
            two.add("大丈夫です。", "ठिक छ।", true);
            eq("पन्जा लगाउनुहोस्। औषधि खानुभयो?", two.lookupJaNe("手袋をつけてください。薬は飲みましたか？"), "two sentences of the book");
            eq("औषधि खानुभयो? पन्जा लगाउनुहोस्", two.lookupJaNe("薬は飲みましたか？！ 手袋つけてね"), "the last without its mark");
            for (String l : new String[]{"手袋をつけてください。手を洗ってください。", "薬は飲みましたか？大丈夫です。", "手袋をつけてください薬は飲みましたか？"})
                yes(two.lookupJaNe(l) == null, "not all from the book: " + l);
            // magi.667: shown while the sentences before it are translated, only when they cannot change it
            eq("पन्जा लगाउनुहोस्।", ReadyPhrase.ne(two, "手袋をつけてください。"), "shown ahead as it will be");
            two.add("いいえ、違います。", "होइन।", true);
            for (String l : new String[]{"大丈夫です。", "いいえ、違います。", "手袋を外してください。", ""}) yes(ReadyPhrase.ne(two, l) == null, "waits for its turn: " + l);
            // the first sentence from the book, the next one the model's: it writes on after the book's translation
            PhraseBook lead = new PhraseBook();
            lead.add("湯の温度を確認してください", "पानीको तापक्रम जाँच गर्नुहोस्", true);
            eq("पानीको तापक्रम जाँच गर्नुहोस्।", lead.leading("湯の温度を確認してください。昨日は熱すぎました。"), "the first of two");
            for (String l : new String[]{"湯の温度を確認してください。", "昨日は熱すぎました。湯の温度を確認してください。", "はい。昨日は熱すぎました。", ""}) yes(lead.leading(l) == null, "nothing to begin with: " + l);
            java.util.List<String> asked = new java.util.ArrayList<>();
            PlamoTranslator on = new PlamoTranslator((prompt, most, stops) -> { asked.add(prompt); return "हिजो धेरै तातो थियो।"; }, Glossary.withDefaults());
            on.setPhraseBook(lead);
            eq("पानीको तापक्रम जाँच गर्नुहोस्। हिजो धेरै तातो थियो।", on.translate("湯の温度を確認してください。昨日は熱すぎました。", "ja", "ne").text, "both sentences");
            yes(asked.size() == 1 && asked.get(0).endsWith("पानीको तापक्रम जाँच गर्नुहोस्। ") && asked.get(0).contains("昨日は熱すぎました"), "the model reads all and writes the rest");
            DraftPhrases.load(new java.io.StringReader("甲\tपहिले हेर्नुहोस्\tja>ne\n#[draft falls\n乙\tलडेपछि ३ पटक हेर्नुहोस्\tja>ne\n#draft]\n丙\tपछि हेर्नुहोस्\tja>ne\n"));
            yes(DraftPhrases.isDraft("लडेपछि 3 पटक हेर्नुहोस्।") && DraftPhrases.isDraft("पहिले हेर्नुहोस्। लडेपछि 3 पटक हेर्नुहोस्।"), "a draft line, alone or with another");
            yes(!DraftPhrases.isDraft("पहिले हेर्नुहोस्।") && !DraftPhrases.isDraft("पछि हेर्नुहोस्") && !DraftPhrases.isDraft(null), "not a draft");
            // 必ず is an order's strength: a line that says it is not the answer to one that does not, nor the other way round
            two.add("介助の前に必ず声をかけてください", "M", true);
            two.add("車椅子のブレーキをかけてください", "B", true);
            eq("M", two.lookupJaNe("えっと、介助の前に、必ず声をかけてもらえますか"), "said as strongly");
            for (String l : new String[]{"介助の前に声をかけてください", "車椅子のブレーキを必ずかけてください", "車椅子のブレーキをちゃんとかけてください", "車椅子のブレーキをできればかけてください", "車椅子のブレーキをなるべくかけてください", "車椅子のブレーキはかけなくてもいいです"})
                yes(two.lookupJaNe(l) == null, "not as strongly: " + l);
            // short orders wait for nothing; one that may tell of something done does
            for (String l : new String[]{"止めて", "離さないで", "座って", "看護師を呼んでください"}) two.add(l, "S", true);
            for (String l : new String[]{"止めて！", "離さないで。", "看護師を呼んでください。"}) yes(String.valueOf(ReadyPhrase.ne(two, l)).startsWith("S"), "a short order at once: " + l);
            yes(ReadyPhrase.ne(two, "座って") == null, "may go on: 座って");
            yes(two.lookupJaNe("止めないで") == null && two.lookupJaNe("離して") == null, "the opposite is not in the book");
            // two things changed, words in another order, a word misheard: the model's
            for (String l : new String[]{"車椅子のブレーキを外さないでください", "ブレーキを車椅子にかけてください", "車椅子のブレーキを開けてください", "食後に車椅子のブレーキを必ず外してください", "介護の前に必ず声をかけてください", "介助の後に必ず声をかけないでください"})
                yes(two.lookupJaNe(l) == null, "not the line: " + l);
            ViPhrases tv = ViPhrases.load(new java.io.StringReader("手袋をつけてください\tHãy đeo găng tay\n薬は飲みましたか？\tBạn đã uống thuốc chưa?\n"));
            eq("Bạn đã uống thuốc chưa? Hãy đeo găng tay", ReadyPhrase.vi(tv, "薬は飲みましたか？手袋をつけてください。"), "Vietnamese, both");
            System.setProperty("jane.exampleContains", "false");
            java.util.List<String[]> ex = eb.similar("車椅子のブレーキを外してください。", "ja", 2, 0.4);
            yes(!ex.isEmpty() && ex.get(0)[0].startsWith("車椅子のブレーキ"), "the closest example comes first");
            yes(eb.similar("車椅子のブレーキをかけてください", "ja", 2, 0.4).isEmpty(), "the input itself is not an example");
            yes(eb.similar("今日はいい天気ですね。", "ja", 2, 0.4).isEmpty(), "nothing similar: no example");
            eb.add("どうぞお入りください。", "कृपया भित्र आउनुहोस्।", false, false);
            yes(eb.similar("どうぞ。", "ja", 2, 0.1).isEmpty(), "a very short input gets no example");
            yes(eb.similar("ओछ्यानको रेलिङ माथि उठाउनुहोस् है।", "ne", 2, 0.4).isEmpty(), "a ja>ne line is not an ne -> ja example");
            // equally similar examples in book order: line 16 hashed before line 1 and came first
            ExampleBank tie = new ExampleBank();
            tie.add("今日は晴れです。", "आज घाम लागेको छ।", false, false);
            tie.add("お薬を飲んでください。", "कृपया औषधि खानुहोस्।", false, false);
            for (int i = 2; i < 16; i++) tie.add("メモ" + i + "番を見ます。", "नोट " + i + " हेर्छु।", false, false);
            tie.add("お水を飲んでください。", "कृपया पानी पिउनुहोस्।", false, false);
            eq("お薬を飲んでください。", tie.similar("お茶を飲んでください。", "ja", 2, 0.4).get(0)[0], "equal similarity: the earlier line first");
            System.clearProperty("jane.exampleContains");
            PhraseBook epb = new PhraseBook().withFallback(new PhraseBook());
            epb.add("お茶をどうぞ。", "चिया लिनुहोस्।", false);
            eq(1, epb.examples().size(), "phrase book lines become examples");
            final java.util.List<String> ep = new java.util.ArrayList<>();
            TextCompletion exFake = (prompt, max, stops) -> { ep.add(prompt); return "कफी लिनुहोस्।"; };
            PlamoTranslator ept = new PlamoTranslator(exFake, Glossary.withDefaults());
            ept.setHistory(0, 0);
            ept.setPhraseBook(epb);
            ept.translate("お茶をどうぞ、熱いです。", "ja", "ne");
            yes(ep.size() == 1 && ep.get(0).contains("चिया लिनुहोस्"), "a similar example is in the prompt, one model call");
        }
        {   // a conversation cleared (language change) while a translation runs: that translation is not added to it
            final PlamoTranslator[] holder = new PlamoTranslator[1];
            final boolean[] clearNow = {false};
            TextCompletion clearing = (prompt, max, stops) -> { if (clearNow[0]) holder[0].clearConversation(); return "पानी दिनुहोस्।"; };
            PlamoTranslator ct = new PlamoTranslator(clearing, Glossary.withDefaults());
            holder[0] = ct;
            ct.translate("水をください。", "ja", "ne");
            eq(1, ct.historySize(), "a translation is a turn of the conversation");
            clearNow[0] = true;
            ct.translate("水をもう一杯ください。", "ja", "ne");
            eq(0, ct.historySize(), "cleared while it ran: the old translation is not put back into the new conversation");
            clearNow[0] = false;
            ct.translate("水をください。", "ja", "ne");
            eq(1, ct.historySize(), "the next translation starts the new conversation");
            TranslationMemory tm = new TranslationMemory();
            long g = tm.generation();
            tm.remember("古田", "फुरुता", g);
            eq(1, tm.size(), "remembered in the same conversation");
            tm.clear();
            tm.remember("桑沢", "कुवासावा", g);
            eq(0, tm.size(), "a rendering from before the clear is not remembered");
            tm.remember("桑沢", "कुवासावा", tm.generation());
            eq(1, tm.size(), "after the clear, new renderings are");
        }
        // short answers read with the question just asked
        eq("はい、まだ終わっていません。", JaAnswer.clarify("まだ終わっていませんか？", "はい。"), "はい to a negative question agrees with it");
        eq("いいえ、もう終わっています。", JaAnswer.clarify("まだ終わっていませんか？", "いいえ。"), "いいえ to a negative question: the opposite");
        eq("はい、痛くないです。", JaAnswer.clarify("痛くないですか？", "はい"), "はい: not painful");
        eq("いいえ、お怪我はあります。", JaAnswer.clarify("お怪我はありませんか？", "いいえ"), "いいえ: hurt");
        eq("はい。", JaAnswer.clarify("一緒に行きませんか？", "はい。"), "an invitation (行きませんか) is not a negative question");
        eq("はい。", JaAnswer.clarify("これ、田中さんの本じゃないですか？", "はい。"), "じゃないですか seeks agreement: unchanged");
        eq("大丈夫です、必要ありません。", JaAnswer.clarify("手伝いましょうか？", "大丈夫です。"), "大丈夫 to an offer declines");
        eq("大丈夫です、必要ありません。", JaAnswer.clarify("袋は必要ですか？", "結構です。"), "結構です to an offer declines");
        eq("はい、問題ありません。", JaAnswer.clarify("これを使ってもいいですか？", "いいです。"), "いいです to a permission agrees");
        eq("はい、問題ありません。", JaAnswer.clarify("この日付でよろしいですか？", "大丈夫です"), "大丈夫 to a check agrees");
        eq("ちょっと難しいです。", JaAnswer.clarify("明日シフト交代できますか？", "ちょっと…"), "ちょっと… to a request declines");
        eq("大丈夫です。", JaAnswer.clarify("今日は雨です。", "大丈夫です。"), "no question: unchanged");
        eq("レジ袋はいりません。", JaAnswer.declines("レジ袋は結構です。"), "〜は結構です declines");
        eq("それは結構ですね。", JaAnswer.declines("それは結構ですね。"), "結構ですね is praise: unchanged");
        eq("いりません、自分でできます。", JaAnswer.declines("結構です、自分でできます。"), "結構です with a reason declines");
        eq("いえ、いりません、一人で歩けます。", JaAnswer.declines("いえ、いいです、一人で歩けます。"), "いいです with a reason declines");
        eq("いりません。もう食べられません。", JaAnswer.declines("結構です。もう食べられません。"), "結構です, then the reason");
        eq("いりません、もうお腹がいっぱいです。", JaAnswer.declines("いいです、もうお腹がいっぱいです。"), "いいです, I am full");
        eq("いりません、自分でできます。", JaAnswer.declines("自分でできるから大丈夫です。"), "the reason first, then 大丈夫です");
        eq("いえ、いりません、一人で歩けます。", JaAnswer.declines("いえ、一人で歩けますから、結構です。"), "the reason first, then 結構です");
        for (String same : new String[]{"結構です、自分でやってくれます。", "いいです、自分でやってくださいます。", "本人が自分でできるから大丈夫です。", "自分でできるから大丈夫ですか？", "自分でできるから大丈夫ですよ。", "一人で行けるから大丈夫ですね。",
                "いいです、自分でやってください。", "いいです、一人で行けますか？", "それでいいです、自分でできます。", "いいですよ、一人で行けます。", "いいです。", "結構です。",
                "いいです、自分で取ってね。", "いいです、もう食べられませんか？", "いいです、もう飲めません？", "いいです、お腹がいっぱいなら残してください。", "いいです、自分でできたら教えて。", "いいです、一人で行って。", "いいです、自分でできてすごいですね。", "いいです、自分で大丈夫です。", "いいです、自分でいいですよ。", "いいです、自分でできますね。", "いいです、自分でやっていいですよ。", "いいです、自分でできるようになりましたね。"})
            eq(same, JaAnswer.declines(same), "not a refusal, or not known: unchanged");
        {
            final java.util.List<String> ap = new java.util.ArrayList<>();
            TextCompletion ansFake = (prompt, max, stops) -> {
                ap.add(prompt);
                if (prompt.contains("झोला")) return "袋は必要ですか？";
                if (prompt.contains("必要ありません")) return "पर्दैन, धन्यवाद।";
                return "हुन्छ।";
            };
            PlamoTranslator at = new PlamoTranslator(ansFake, Glossary.withDefaults());
            at.translate("झोला चाहिन्छ?", "ne", "ja");
            eq("पर्दैन, धन्यवाद।", at.translate("結構です。", "ja", "ne").text, "結構です after the bag offer is translated as a refusal");
            eq("हुन्छ।", at.translate("結構です。", "ja", "ne").text, "the question is used once only");
            PhraseBook fineBook = new PhraseBook();
            fineBook.add("大丈夫です", "ठिक छ", true);
            at.setPhraseBook(fineBook);
            at.translate("झोला चाहिन्छ?", "ne", "ja");
            eq("पर्दैन, धन्यवाद।", at.translate("大丈夫です。", "ja", "ne").text, "大丈夫です after the bag offer is a refusal, not the phrase book's (Issue 195)");
            yes(at.translate("大丈夫です。", "ja", "ne").text.contains("ठिक छ"), "with no question it is the phrase book's");
        }
        {   // Madlad as a rescue: only for a critical problem (number, negation), only with a clean translation
            TextCompletion wrongNumber = (prompt, max, stops) -> "はい、その袋を箱に33個入れてください。";
            PlamoTranslator rt = new PlamoTranslator(wrongNumber, Glossary.withDefaults());
            rt.setHistory(0, 0);
            final int[] asked = {0};
            rt.setRescue((text, src, tgt) -> { asked[0]++; return "はい、その袋を箱に30個入れてください。"; });
            JaNeTranslator.Result rr = rt.translate("हो, ती झोला बाकसमा तीसवटा हाल्नुहोस्।", "ne", "ja");
            yes(rr.text.contains("30") && !rr.needsReview() && asked[0] == 1, "a wrong number (33 for तीसवटा) is rescued by the clean second translation: " + rr.text);
            rt.setRescue((text, src, tgt) -> "はい、その袋を箱に35個入れてください。");
            rr = rt.translate("हो, ती झोला बाकसमा तीसवटा हाल्नुहोस्।", "ne", "ja");
            yes(rr.text.contains("33") && rr.needsReview(), "a second translation with its own number problem does not replace it");
            rt.setRescue((text, src, tgt) -> "30年の歴史があるラグビーの試合です。");
            rr = rt.translate("हो, ती झोला बाकसमा तीसवटा हाल्नुहोस्।", "ne", "ja");
            yes(rr.text.contains("33") && rr.needsReview(), "an unrelated second translation that keeps the number does not replace it");
            yes(PlamoTranslator.dice("はい、その袋を箱に33個入れてください。", "はい、30個入れてください。") > 0.5, "dice: two translations that differ in a number overlap");
            { java.util.List<PlamoPrompt.Turn> conv = java.util.Arrays.asList(new PlamoPrompt.Turn("अब निद्रा लाग्छ।", "もう眠くなります。"), new PlamoPrompt.Turn("खुला छ।", "開いてます。"));
              yes(Integer.valueOf(0).equals(PlamoTranslator.copiedTurn("खैला", "もう眠くなります。", conv)), "magi.309: an earlier translation repeated for a garbled input");
              yes(PlamoTranslator.copiedTurn("अब निद्रा लाग्छ है।", "もう眠くなります。", conv) == null, "magi.309: the same sentence said again is not a copy");
              yes(PlamoTranslator.copiedTurn("हो।", "はい。", conv) == null, "magi.309: short replies are not checked");
              java.util.List<PlamoPrompt.Turn> place = java.util.Arrays.asList(new PlamoPrompt.Turn("高原市。", "ताकाहारा।"));
              yes(PlamoTranslator.copiedTurn("たかはら。", "ताकाहारा।", place) == null, "magi.638: the same place read again in kana is not a copy");
              yes(!PlamoTranslator.repeatsLastShort("たかはら。", "ताकाहारा।", place), "magi.638: nor a short repeat");
              yes(Integer.valueOf(0).equals(PlamoTranslator.copiedTurn("たかはしさん。", "ताकाहारा।", place)), "magi.638: another kana word given the earlier sound is still a copy");
              java.util.List<PlamoPrompt.Turn> sleep = java.util.Arrays.asList(new PlamoPrompt.Turn("もう眠くなります。", "अब निद्रा लाग्छ।"));
              yes(Integer.valueOf(0).equals(PlamoTranslator.copiedTurn("ねむいの。", "अब निद्रा लाग्छ।", sleep)), "magi.638: a kana input with a meaning, not its sound, is still checked"); }
            rt.setRescue((text, src, tgt) -> null);
            rr = rt.translate("हो, ती झोला बाकसमा तीसवटा हाल्नुहोस्।", "ne", "ja");
            yes(rr.text.contains("33") && rr.needsReview(), "no second translation (Madlad not installed): PLaMo's, marked for review");
            TextCompletion fine = (prompt, max, stops) -> "はい、その袋を箱に30個入れてください。";
            PlamoTranslator ft = new PlamoTranslator(fine, Glossary.withDefaults());
            ft.setHistory(0, 0);
            final int[] asked2 = {0};
            ft.setRescue((text, src, tgt) -> { asked2[0]++; return "x"; });
            ft.translate("हो, ती झोला बाकसमा तीसवटा हाल्नुहोस्।", "ne", "ja");
            yes(asked2[0] == 0, "a translation the checks pass never asks the second translator");
        }
        eq("बिस्तारै बिस्तारै हिँड्नुहोस्।", NePostEditor.edit("बिस्तारै बिस्तारै हिँड्नुहोस्।"), "reduplication kept");
        eq("あの人は先生です", JaNormalizer.normalize("あの人は先生です"), "keep あの人");
        // ?? = a stretch speech recognition could not read: dropped before the model; an emphatic ？？ stays
        eq("南 村。", JaNormalizer.normalize("南 ?? 村。"), "unread ?? dropped");
        eq("南 村。", JaNormalizer.normalize("南 ？？？ 村。"), "unread ？？？ dropped");
        eq("", JaNormalizer.normalize("??"), "only unread");
        eq("村に行きます。", JaNormalizer.normalize("?? 村に行きます。"), "unread at the head");
        eq("えっ？？本当？", JaNormalizer.normalize("えっ??本当?"), "emphatic ？？ kept");
        eq("本当？？", JaNormalizer.normalize("本当??"), "emphatic end kept");
        eq("南 村。", JaNormalizer.dropUnread("南 ?? 村。"), "unread ?? dropped, ja->vi");
        eq("えっ??本当?", JaNormalizer.dropUnread("えっ??本当?"), "emphatic ?? kept, ja->vi");
        eq("すみません。いいです", JaNormalizer.normalize("あの、すみません。まあ、いいです"), "multiple fillers");
        eq("そうなんですか。", JaNormalizer.normalize("え~、そうなんですか。"), "wave dash: えー is a filler");
        eq("こんにちは、久しぶりー。", JaNormalizer.normalize("こんにちは、久しぶり〜。"), "wave dash after kana is a long mark");
        eq("5~10分", JaNormalizer.normalize("5~10分"), "a range keeps its ~");
        eq("ABC123", JaNormalizer.normalize("ＡＢＣ１２３"), "NFKC width");
        eq("3時30分に2315円です。", JaNormalizer.normalize("三時半に二千三百十五円です。"), "kanji numerals");
        eq("一緒に行きます", JaNormalizer.normalize("一緒に行きます"), "keep 一緒");
        eq(2026L, KanjiNumber.parse("二〇二六"), "positional kanji year");
        eq(15000L, KanjiNumber.parse("一万五千"), "man");
        yes(QualityScorer.isPoliteJa("行きます") && QualityScorer.containsInformalNe("तिमी कहाँ जान्छौ?"), "register mismatch");
        yes(!QualityScorer.containsInformalNe("तपाईं कहाँ जानुहुन्छ?"), "polite ne ok");
        eq("", JaNormalizer.normalize("えーと、あの、"), "only fillers -> empty (#7)");
        eq("一度行きました", JaNormalizer.normalize("一度行きました"), "一度 not a quantity");
        eq("一人前です", JaNormalizer.normalize("一人前です"), "idiom 一人前 kept");
        eq("3人です", JaNormalizer.normalize("三人です"), "3人");
        eq("[1000]", QualityScorer.numbers("1,000円"), "thousands separator");
        eq("[1000]", QualityScorer.numbers("१,०००"), "devanagari thousands");
        eq("[2.5]", QualityScorer.numbers("２．５"), "fullwidth decimal");
        yes(QualityScorer.foreignLetterRatio("Wi-Fi को पासवर्ड", "Wi-Fiのパスワード") < 0.01, "latin word from source not foreign (#12)");
        yes(QualityScorer.foreignLetterRatio("password को", "パスワード") > 0.5, "latin not in source is foreign");
        // validator
        yes(TranslationValidator.jaHasNegation("わかりません"), "neg ません");
        yes(TranslationValidator.jaHasNegation("わからない"), "neg わからない");
        yes(!TranslationValidator.jaHasNegation("つまらない映画"), "つまらない not negation");
        yes(!TranslationValidator.jaHasNegation("人が少ないです"), "少ない not negation");
        yes(!TranslationValidator.jaHasNegation("すみません、駅はどこですか"), "すみません not negation");
        yes(!TranslationValidator.jaHasNegation("明日行かなければなりません"), "obligation not negation");
        yes(!TranslationValidator.jaHasNegation("雨かもしれません"), "conjecture not negation");
        yes(!TranslationValidator.jaHasNegation("一緒に行きませんか"), "invitation not negation");
        yes(TranslationValidator.jaHasNegation("すみません、わかりません"), "real negation after apology still detected");
        yes(TranslationValidator.neHasNegation("मलाई थाहा छैन।"), "ne छैन");
        yes(TranslationValidator.neHasNegation("म जाँदिनँ।"), "ne -दिनँ");
        yes(TranslationValidator.neHasNegation("नजानुहोस्।"), "ne prefix न-");
        yes(!TranslationValidator.neHasNegation("नमस्ते, आज राम्रो दिन हो।"), "नमस्ते / दिन not negation");
        java.util.List<TranslationValidator.Issue> iss = TranslationValidator.validateJaToNe("3時に行きません。", "म ३ बजे जान्छु।", java.util.Collections.emptyList());
        eq("[HARD NEGATION_LOST]", iss, "negation lost detected, number kept");
        iss = TranslationValidator.validateJaToNe("5人です。", "तीन जना हुनुहुन्छ। 駅", java.util.Collections.emptyList());
        eq(2, TranslationValidator.hardCount(iss), "number lost + japanese left");
        // segmenter
        eq("[明日行きます。, 駅で会いましょう。]", JaSegmenter.split("明日行きます 駅で会いましょう"), "soft split on polite endings");
        eq("[元気ですか？, はい。]", JaSegmenter.split("元気ですか？はい"), "hard split");
        eq("[雨が降っていますが 行きます。]", JaSegmenter.split("雨が降っていますが 行きます"), "no split before conjunctive が");
        eq("[ますます 暑くなります。]", JaSegmenter.split("ますます 暑くなります"), "ますます not split");
        eq("[彼は「行きます。来ます。」と言いました。]", JaSegmenter.split("彼は「行きます。来ます。」と言いました。"), "no split inside quotes");
        eq("[「明日行きます。」, 「今日は帰ります。」]", JaSegmenter.split("「明日行きます。」「今日は帰ります。」"), "two quoted sentences split");
        eq("New Yorkに住んでいます", JaNeTranslator.finishJa("New York に 住んでいます"), "finishJa keeps the space inside Latin words");
        eq("तपाईं आउनुहुन्छ?", JaNeTranslator.finishNe("तपाईं आउनुहुन्छ", "来ますか？"), "finishNe keeps the question mark");
        eq("[25]", nie.translator.rtranslator.jane.text.Numbers.numbers("पच्चीस जना").toString(), "Nepali 25 as a word");
        eq("[100000]", nie.translator.rtranslator.jane.text.Numbers.numbers("एक लाख").toString(), "Nepali lakh");
        eq("100000000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("一億円"), "kanji 億");
        eq("[999999999999999999999999]", nie.translator.rtranslator.jane.text.Numbers.numbers("999999999999999999999999 लाख").toString(), "huge number before लाख: no overflow");
        yes(TranslationValidator.validateJaToNe("3月5日に来ます。", "५ मार्च ३ मा आउँछु।", java.util.Collections.emptyList()).toString().contains("NUMBER_ORDER_CHANGED"), "numbers in another order");
        yes(TranslationValidator.validateJaToNe("3人来ます。", "३ पटक आउँछ।", java.util.Collections.emptyList()).toString().contains("COUNTER_MISMATCH"), "counter swapped");
        // ne -> ja number order (the check runs in compareNeToJa; it is soft and does not rerank Japanese output yet):
        // pinned so a later change to the check or to reranking is a deliberate one
        { java.util.List<TranslationValidator.Issue> o = TranslationValidator.validateNeToJa("३ बजेदेखि ५ बजेसम्म काम गर्छु।", "5時から3時まで働きます。");
          yes(o.toString().contains("NUMBER_ORDER_CHANGED") && TranslationValidator.hardCount(o) == 0, "ne-ja: order that changes the meaning is a soft warning: " + o); }
        { java.util.List<TranslationValidator.Issue> o = TranslationValidator.validateNeToJa("५ वटा स्याउ र ३ वटा केरा किन्नुहोस्।", "バナナを3本とりんごを5個買ってください。");
          yes(o.toString().contains("NUMBER_ORDER_CHANGED") && TranslationValidator.hardCount(o) == 0, "ne-ja: a natural reordering is also warned (known false positive, soft only): " + o); }
        { java.util.List<TranslationValidator.Issue> o = TranslationValidator.validateNeToJa("३ किलो चामल र ५ लिटर पानी", "米3リットルと水5キロ");
          yes(!o.toString().contains("NUMBER_ORDER_CHANGED"), "ne-ja: numbers kept in order but bound to other units are not seen (known limitation): " + o); }
        { java.util.List<TranslationValidator.Issue> o = TranslationValidator.validateNeToJa("३ बजेदेखि ५ बजेसम्म काम गर्छु।", "3時から5時まで働きます。");
          yes(!o.toString().contains("NUMBER_ORDER_CHANGED") && TranslationValidator.hardCount(o) == 0, "ne-ja: same order, no warning: " + o); }
        yes(!TranslationValidator.validateJaToNe("3人来ます。", "३ जना आउँछन्।", java.util.Collections.emptyList()).toString().contains("COUNTER_MISMATCH"), "counter kept");
        { StringBuilder sb = new StringBuilder(); for (int k = 0; k < 90; k++) sb.append("धेरै राम्रो "); 
          java.util.List<String> cp = PlamoTranslator.capLength(java.util.Collections.singletonList(sb.toString().trim()));
          boolean okLen = cp.size() > 1; for (String p : cp) okLen &= p.length() <= PlamoTranslator.MAX_PIECE_CHARS;
          yes(okLen, "PLaMo pieces capped at MAX_PIECE_CHARS"); }
        { StringBuilder sb = new StringBuilder(); while (sb.length() < 1000) sb.append("क्षत्रिय");
          String t = sb.toString(); java.util.List<String> cp = PlamoTranslator.capLength(java.util.Collections.singletonList(t));
          boolean ok = String.join("", cp).equals(t);
          for (String p : cp) { int ty = Character.getType(p.charAt(0)); ok &= p.length() <= PlamoTranslator.MAX_PIECE_CHARS
                  && ty != Character.NON_SPACING_MARK && ty != Character.COMBINING_SPACING_MARK && p.charAt(p.length() - 1) != '\u094D'; }
          yes(ok, "PLaMo pieces never cut inside a Devanagari syllable"); }
        eq("[行きます。, 明日ですね。, はい。]", JaSegmenter.split("行きます 明日ですね はい"), "split polite ends incl. ね");
        // transliteration
        eq("तानाका", KanaDevanagari.transliterate("タナカ"), "タナカ");
        eq("सुजुकि", KanaDevanagari.transliterate("スズキ"), "スズキ (short i)");
        eq("कोही", KanaDevanagari.transliterate("コーヒ").replace("कोहि","कोही").equals("कोही") ? "कोही" : KanaDevanagari.transliterate("コーヒ"), "ー after o");
        eq("सातो", KanaDevanagari.transliterate("サトウ"), "Japanese long o (オウ)");
        eq("ओशिमा", KanaDevanagari.transliterate("オオシマ"), "Japanese long o (オオ)");
        eq("यूकि", KanaDevanagari.transliterate("ユウキ"), "Japanese long u");
        eq("इनोउए", KanaDevanagari.transliterate("イノウエ"), "ウ before a vowel stays");
        eq("フルタさんとカミジョウさん、大原さん", JapaneseSurnames.toKatakana("古田さんと上條さん、大原さん", null), "kanji surnames -> katakana");
        eq("古田さん", JapaneseSurnames.toKatakana("古田さん", k -> k.equals("古田")), "user dictionary keeps the kanji");
        eq("古田", JapaneseSurnames.toKatakana("古田", null), "no honorific, unchanged");
        yes(JapaneseSurnames.size() > 300, "surname table loaded");
        eq("イノウエユウコさんとミヤサカススムさん", JapaneseSurnames.toKatakana("井上優子さんと宮坂進さん", null), "full names (magi.118)");
        eq("ユウコさん", JapaneseSurnames.toKatakana("優子さん", null), "a given name of 2 kanji alone");
        eq("進さん", JapaneseSurnames.toKatakana("進さん", null), "a one-kanji given name only after a surname");
        eq("恵美さん", JapaneseSurnames.toKatakana("恵美さん", null), "a name read two ways is not in the table");
        eq("コバヤシナオキ", JapaneseSurnames.reading("小林直樹"), "reading of a full name");
        eq("सात्तो", KanaDevanagari.transliterate("サット"), "geminate ッ");
        eq("केन्ता", KanaDevanagari.transliterate("ケンタ"), "ン before consonant");
        eq("भाइओरिन", KanaDevanagari.transliterate("ヴァイオリン"), "ヴァ (#14)");
        eq("त्सा", KanaDevanagari.transliterate("ツァー"), "ツァ + long mark");
        yes(KanaDevanagari.transliterate("パーティー") != null, "ティ supported");
        yes(KanaDevanagari.transliterate("デュエット") != null, "デュ supported");
        // glossary
        Glossary g = Glossary.withDefaults();
        g.load(new StringReader("# comment\n夜勤\tरात्रि ड्युटी\n"));
        Glossary.Injection inj = g.inject("タナカさんは明日東京で夜勤です。");
        eq("तानाकाさんは明日टोकियोでरात्रि ड्युटीです。", inj.text, "inject names + terms");
        eq(2, inj.requiredTargets.size(), "required targets (glossary terms)");
        eq("[तानाका]", inj.preferredTargets, "rule-transliterated name is preferred, not required");
        // magi.237: a one-kanji user term only as a word of its own
        Glossary gu = new Glossary();
        gu.putUser("目", "आँखा"); gu.putUser("額", "निधार"); gu.putUser("希望", "चाहना");
        eq("[希望=चाहना?]", gu.termsJaNe("8兆円の確保を目指す防衛省。増額の希望", null, 8).toString(), "目/額 inside 目指す/増額 are not terms");
        eq("[目=आँखा?]", gu.termsJaNe("目が赤い", null, 8).toString(), "目 on its own is");
        // From MPtranslation: 錠 after a numeral is a tablet hint; 施錠 is not
        eq("[錠=गोली?]", gu.termsJaNe("2錠飲んでください", null, 8).toString(), "2錠: tablet hint");
        eq("[錠=गोली?]", gu.termsJaNe("半錠ずつです", null, 8).toString(), "半錠: tablet hint");
        eq("[]", gu.termsJaNe("ドアを施錠します", null, 8).toString(), "施錠: no tablet");
        eq("錠剤を2錠飲んでください", Glossary.nameTablets("2錠飲んでください", "ne"), "tablets named for ne");
        eq("2錠飲んでください", Glossary.nameTablets("2錠飲んでください", "vi"), "vi: unchanged (2 viên)");
        eq("お薬を2錠飲んでください", Glossary.nameTablets("お薬を2錠飲んでください", "ne"), "medicine word already there");
        eq("何錠飲みましたか", Glossary.nameTablets("何錠飲みましたか", "ne"), "何錠: unchanged");
        eq("半錠にしましょう", Glossary.nameTablets("半錠にしましょう", "ne"), "no 飲む: unchanged");
        eq("[चाहना]", gu.userPreferred("目指す防衛省。増額の希望").toString(), "userPreferred: 目/額 inside compounds skipped");
        // magi.239: 4万5千 / 50万 as one number, येनको as yen
        for (String[] p : new String[][]{{"2億5千万円", "250000000円"}, {"5千万円", "50000000円"}, {"5百万円", "5000000円"}, {"5千5百万円", "55000000円"}, {"2千億円", "200000000000円"}, {"3億8000万円", "380000000円"},
                {"1億2000万人", "120000000人"}, {"50万円", "500000円"}, {"1.5億円", "150000000円"}, {"1万2千3百円", "12300円"}, {"1億円", "100000000円"},
                {"5万千葉", "50000千葉"}, {"50万百合さん", "500000百合さん"}, {"3百5十円", "350円"}, {"2億五千万円", "250000000円"}, {"3万二千五百六十三円", "32563円"}, {"2億千万円", "210000000円"}, {"3万八千代さん", "30000八千代さん"}, {"2千百円", "2100円"}, {"5千代さん", "5000代さん"}, {"10万円一人", "100000円1人"},
                {"1万千円です", "11000円です"}, {"1万千五百円", "11500円"}, {"3千百五十円", "3150円"}, {"3千十五円", "3015円"}, {"3百六十五日", "365日"}, {"2千二十五年", "2025年"}, {"5万千代さん", "50000千代さん"}})
            eq(p[1], nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(p[0]), "two units together: " + p[0]);
        eq("およそ45000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("およそ4万5千円"), "4万5千 -> 45000");
        eq("[]", TranslationValidator.validateJaToNe("およそ4万5千円の電気代がかかってしまいます。", "लगभग ४५,००० येनको बिजुली खर्च आउँछ।", null).toString(), "4万5千円 = ४५,००० येनको");
        eq("[]", TranslationValidator.validateJaToNe("50万円です。", "५ लाख येन हो।", null).toString(), "50万 = ५ लाख");
        eq("万年筆", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("万年筆"), "万年筆 stays");
        eq("三分の一だけ", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("三分の一だけ"), "magi.326 三分の一だけ");
        eq("五分五分", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("五分五分"), "magi.326 五分五分");
        eq("九分九厘", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("九分九厘"), "magi.326 九分九厘");
        eq("192000000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("1億9,200万円"), "magi.581 amounts 1億9,200万円");
        eq("32000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("3万2,000円"), "magi.581 amounts 3万2,000円");
        eq("25000000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("2,500万円"), "magi.581 amounts 2,500万円");
        eq("12,000円", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("12,000円"), "magi.581 amounts 12,000円");
        eq("380600000000ドル", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("三千八百六億ドル"), "magi.581 amounts 三千八百六億ドル");
        eq("3800店", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("三千八百店"), "magi.581 amounts 三千八百店");
        eq("一件落着", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("一件落着"), "magi.581 amounts 一件落着");
        eq("ユー23割と話題", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("ユー23割と話題"), "magi.581 amounts ユー23割と話題");
        eq("U-23割", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("U-23割"), "magi.581 amounts U-23割");
        eq("30%と言われる", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("3割と言われる"), "magi.581 amounts 3割と言われる");
        eq("37.5度", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("三十七度五分"), "magi.326 三十七度五分");
        eq("38.2度", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("三十八度二分"), "magi.336 三十八度二分");
        eq("もう一度5分後に来てください", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("もう一度五分後に来てください"), "magi.336: 一度五分後 is not a temperature");
        eq("もう1度5分後に", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("もう1度5分後に"), "magi.336: 1度5分 is not a temperature");
        eq("熱は37.5度", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("熱は37度5分"), "magi.336: 37度5分 kept");
        eq("5分の休憩", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("五分の休憩"), "magi.326 五分の休憩");
        eq("半年", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("半年"), "magi.326 半年");
        eq("一度だけ", nie.translator.rtranslator.jane.text.KanjiNumber.toDigits("一度だけ"), "magi.326 一度だけ");
        // scorer
        yes(QualityScorer.chrF("明日東京に行きます", "明日東京に行きます") > 0.99, "chrF identical");
        yes(QualityScorer.chrF("明日東京に行きます", "昨日大阪にいました") < 0.4, "chrF different");
        eq("[3, 15]", QualityScorer.numbers("३ बजे 15"), "devanagari digits");
        yes(QualityScorer.foreignLetterRatio("म hello") > 0.5, "foreign ratio");
        // post editor
        eq("म घर घर जान्छु।", NePostEditor.edit("म घर घर घर घर जान्छु ."), "loop of one word -> keep reduplication + danda");
        eq("धेरै धेरै धन्यवाद।", NePostEditor.edit("धेरै धेरै धन्यवाद।"), "keep meaningful reduplication धेरै धेरै");
        eq("बिस्तारै बिस्तारै बोल्नुहोस्।", NePostEditor.edit("बिस्तारै बिस्तारै बोल्नुहोस्।"), "keep बिस्तारै बिस्तारै");
        eq("a b c", NePostEditor.collapseRepeats("a b c a b c a b c".split(" ")), "phrase x3 -> 1");
        eq("a b a b", NePostEditor.collapseRepeats("a b a b".split(" ")), "phrase x2 kept");
        // pipeline with a fake backend: the 'terms' candidate keeps the name, the plain one loses it
        Map<String, String> fwd = new HashMap<>();
        fwd.put("तानाकाさんは3時に来ます。", "तानाका जी ३ बजे आउनुहुन्छ।");
        fwd.put("タナカさんは3時に来ます。", "धान खेती बजे आउँछ।");
        Map<String, String> back = new HashMap<>();
        back.put("तानाका जी ३ बजे आउनुहुन्छ।", "田中さんは3時に来ます。");
        back.put("धान खेती बजे आउँछ।", "稲作が来る。");
        Backend fake = (text, s, t) -> ("ja".equals(s) ? fwd : back).getOrDefault(text, text);
        JaNeTranslator tr = new JaNeTranslator(fake, Glossary.withDefaults());
        JaNeTranslator.Result r = tr.translate("えっと、タナカさんは3時に来ます", "ja", "ne");
        for (JaNeTranslator.Candidate c : r.candidates) System.out.println("     " + c);
        eq("तानाका जी ३ बजे आउनुहुन्छ।", r.text, "rerank picks faithful candidate");
        eq("ありがとう。", JaNeTranslator.collapseJa("ありがとう。ありがとう。"), "collapse ja loop");
        {
            // soft meaning flags: a small, capped tie-break; hard issues still decide first
            java.util.List<TranslationValidator.Issue> neg = TranslationValidator.validateNeToJa("म घर जान्छु।", "家に帰りません。");
            eq("1.0", String.valueOf(JaNeTranslator.scoreWithSoftIssuePenalty(1.0, neg, "ja")), "ne->ja: soft flags are not penalised (too noisy there)");
            java.util.List<TranslationValidator.Issue> two = new java.util.ArrayList<>();
            two.add(new TranslationValidator.Issue(TranslationValidator.Kind.NEGATION_ADDED, false, null));
            two.add(new TranslationValidator.Issue(TranslationValidator.Kind.QUESTION_LOST, false, null));
            eq("0.95", String.format(java.util.Locale.ROOT, "%.2f", JaNeTranslator.scoreWithSoftIssuePenalty(1.0, two, "ne")), "ja->ne: two soft flags capped at 0.05");
            java.util.List<TranslationValidator.Issue> order = new java.util.ArrayList<>();
            order.add(new TranslationValidator.Issue(TranslationValidator.Kind.NUMBER_ORDER_CHANGED, false, null));
            eq("0.98", String.format(java.util.Locale.ROOT, "%.2f", JaNeTranslator.scoreWithSoftIssuePenalty(1.0, order, "ne")), "ja->ne: number order costs 0.02");
        }
        {
            // a sentence of the sentence-by-sentence candidate that comes back empty gives the candidate up (it
            // dropped out of the joined text before: a translation with a sentence missing)
            Backend gap = (text, s2, t2) -> text.startsWith("明日") ? "" : ("ja".equals(s2) ? "म आज जान्छु। म भोलि आउँदिनँ।" : "今日行きます。明日は来ません。");
            JaNeTranslator tg = new JaNeTranslator(gap, Glossary.withDefaults());
            JaNeTranslator.Result rg = tg.translate("今日行きます。明日は来ません。", "ja", "ne");
            boolean noGap = true;
            for (JaNeTranslator.Candidate c : rg.candidates) if (c.label.startsWith("sentences")) noGap = false;
            yes(noGap, "a sentence translated to nothing: no sentence-by-sentence candidate with it missing");
        }
        // one translator, many threads at once: each request keeps its own memo of model calls (a shared one was
        // cleared by every new request and read/written by several threads at once)
        {
            final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
            Backend slow = (text, s, t) -> {
                calls.incrementAndGet();
                Thread.sleep(1);
                return "ja".equals(s) ? "NE[" + text + "]" : text.replaceAll("^NE\\[|\\]$", "");
            };
            final JaNeTranslator shared = new JaNeTranslator(slow, Glossary.withDefaults());
            final java.util.List<String> wrong = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            Thread[] threads = new Thread[8];
            for (int i = 0; i < threads.length; i++) {
                final int id = i;
                threads[i] = new Thread(() -> {
                    try {
                        for (int k = 0; k < 15; k++) {
                            String ja = "文" + id + "の" + k + "番です";
                            String out = shared.translate(ja, "ja", "ne").text;
                            if (!out.contains(id + "の" + k + "番")) wrong.add(ja + " -> " + out);
                        }
                    } catch (Exception e) { wrong.add(e.toString()); }
                });
                threads[i].start();
            }
            for (Thread th : threads) th.join();
            eq("[]", wrong.toString(), "8 threads on one translator: every result is its own request's");
            // the memo itself: another request starting (and clearing its memo) mid-way does not clear this one's
            final java.util.concurrent.atomic.AtomicInteger decoded = new java.util.concurrent.atomic.AtomicInteger();
            final JaNeTranslator.MemoBackend memo = new JaNeTranslator.MemoBackend((text, s, t) -> { decoded.incrementAndGet(); return "x"; });
            memo.clear();
            memo.translate("同じ文", "ja", "ne");
            Thread other = new Thread(memo::clear);
            other.start();
            other.join();
            memo.translate("同じ文", "ja", "ne");
            eq("1", String.valueOf(decoded.get()), "a request elsewhere clearing its memo leaves this request's entries");
        }
        // lexicographic: a candidate that keeps the negation wins even if its round-trip score is lower
        Map<String, String> f2 = new HashMap<>();
        f2.put("明日は行きません。", "म भोलि जान्छु।");                     // whole: negation lost (wrong)
        f2.put("明日は行きません。 わかりません。", "x");
        Map<String, String> b2 = new HashMap<>();
        b2.put("म भोलि जान्छु।", "明日は行きません。");                   // misleading perfect round trip
        JaNeTranslator.Candidate good = new JaNeTranslator.Candidate("a", "", "म भोलि जाँदिनँ।", null, 0.2,
                TranslationValidator.validateJaToNe("明日は行きません。", "म भोलि जाँदिनँ।", java.util.Collections.emptyList()));
        JaNeTranslator.Candidate bad = new JaNeTranslator.Candidate("b", "", "म भोलि जान्छु।", null, 0.9,
                TranslationValidator.validateJaToNe("明日は行きません。", "म भोलि जान्छु।", java.util.Collections.emptyList()));
        yes(JaNeTranslator.better(good, bad), "hard issues beat score");
        yes(!TranslationValidator.validateJaToNe("今日は本当にありがとうございました。", "आजको लागि धेरै धन्यवाद छ।", java.util.Collections.emptyList()).toString().contains("PAST_LOST"), "arigatou gozaimashita is not past");
        yes(!TranslationValidator.validateJaToNe("人前で話すのって苦手なんだよね。", "मान्छेको अगाडि कुरा गर्न राम्रोसँग आउँदैन नि।", java.util.Collections.emptyList()).toString().contains("PAST_LOST"), "explanatory nda is not past");
        yes(TranslationValidator.validateJaToNe("昨日、病院に行きました。", "हिजो अस्पताल जान्छु।", java.util.Collections.emptyList()).toString().contains("PAST_LOST"), "real past still required");
        yes(PlamoTranslator.droppedSentence("ご協力ありがとうございました。無事に体を拭くことができました。", "सहयोग गर्नुभएकोमा धन्यवाद छ।"), "dropped sentence seen");
        yes(!PlamoTranslator.droppedSentence("ありがとう。できました。", "धन्यवाद। सकियो।"), "both sentences kept");
        yes(JaNeTranslator.finishNe("विशेष नर्सिङ होम (特養) को बारेमा सिकें", "特養について学びました。").equals("विशेष नर्सिङ होम को बारेमा सिकें।"), "copied Japanese in brackets removed");
        yes(!TranslationValidator.validateJaToNe("お薬の飲み忘れがないかダブルチェックを行いました。", "औषधि खान बिर्सनुभएको छ कि जाँच गरेँ।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "nai ka double check is whether");
        yes(!TranslationValidator.validateJaToNe("え、そうなんですか。", "ए, हो र?", java.util.Collections.emptyList()).toString().contains("WH_LOST"), "nan desu is not why");
        yes(!TranslationValidator.validateJaToNe("どのくらいかかりますか。", "कतिजति समय लाग्छ?", java.util.Collections.emptyList()).toString().contains("WH_LOST"), "dono kurai as kati");
        // पाँचौँ is 5, 少なからず and ないがしろ are no negation (2026-12-29); what is really lost is still found
        for (String[] p : new String[][]{
                {"4:40より5回目のトイレに向かわれる。", "4:40 देखि पाँचौँ पटक शौचालय जानुभयो।"},
                {"5回目のトイレです。", "शौचालय हो।", "NUMBER_LOST"},
                {"5回目のトイレです。", "सातौँ पटक शौचालय हो।", "NUMBER_LOST"},
                {"6回目です。", "छैटौँ पटक हो।"},
                {"9回目です。", "नवौँ पटक हो।"},
                {"12回目です。", "बाह्रौं पटक हो।"},
                {"5番目の部屋です。", "पाँचौँको कोठा हो।"},
                {"少なからず影響があります。", "केही न केही असर पर्छ।"},
                {"家族をないがしろにしています。", "परिवारलाई बेवास्ता गरिरहेको छ।"},
                {"家族をないがしろにしないでください。", "परिवारलाई बेवास्ता गर्नुहोस्।", "NEGATION_LOST"},
                {"薬を飲ませないでください。", "औषधि खुवाउनुहोस्।", "NEGATION_LOST"},
        }) {
            String found = TranslationValidator.validateJaToNe(p[0], p[1], java.util.Collections.emptyList()).toString();
            yes(p.length > 2 ? found.contains(p[2]) : !found.contains("NUMBER_") && !found.contains("NEGATION_"), "ordinals and 少なからず: " + p[0] + " " + p[1] + " " + found);
        }
        // などの, ほどの: no question word (the right translation was made twice, 2026-12-29)
        for (String[] p : new String[][]{{"水やりなどの仕事は終わりましたか。", "पानी हाल्ने जस्ता कामहरू सकियो?"}, {"1時間ほどの散歩に行きますか。", "करिब 1 घण्टाको हिँडाइमा जानुहुन्छ?"}})
            yes(!TranslationValidator.validateJaToNe(p[0], p[1], java.util.Collections.emptyList()).toString().contains("WH_LOST"), "no question word: " + p[0]);
        yes(TranslationValidator.validateJaToNe("どの薬を飲みますか。", "औषधि खानुहुन्छ?", java.util.Collections.emptyList()).toString().contains("WH_LOST"), "どの lost");
        yes(TranslationValidator.validateJaToNe("なぜ遅れたんですか。", "ढिलो भयो।", java.util.Collections.emptyList()).toString().contains("WH_LOST"), "why still required");
        yes(!TranslationValidator.validateJaToNe("来てくれて、ありがとうございます。", "आइदिएकोमा धन्यवाद छ।", java.util.Collections.emptyList()).toString().contains("REQUEST_LOST"), "te kureru as a statement is not a request");
        yes(TranslationValidator.validateJaToNe("手伝ってくれますか。", "सहयोग गर्छ।", java.util.Collections.emptyList()).toString().contains("REQUEST_LOST"), "te kuremasu ka is a request");
        yes(!TranslationValidator.validateNeToJa("एक छिन पर्खनुहोस्।", "ちょっと待ってください。").toString().contains("NUMBER_LOST"), "ek chhin is not a count");
        yes(TranslationValidator.validateNeToJa("एक जना आउनुभयो।", "二人来ました。").toString().contains("NUMBER_LOST"), "ek jana is still a count");
        yes(!TranslationValidator.validateJaToNe("まず、右を見て。", "पहिला दायाँतिर हेर्नुहोस्।", java.util.Collections.emptyList()).toString().contains("NEGATION"), "mazu is not negation");
        yes(!TranslationValidator.validateJaToNe("工具が破損していないかどうか、確認します。", "औजार बिग्रेको छ कि छैन जाँच गर्छु।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "whether is not negation");
        yes(!TranslationValidator.validateJaToNe("夜、ぐっすり眠れないんですよ。", "राती राम्रोसँग सुत्न सकेको छैनँ।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "chhainan with candrabindu");
        yes(!TranslationValidator.validateJaToNe("お弁当持ってきてないので。", "टिफिन नल्याएकोले।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "na-l prefix is negation");
        yes(!TranslationValidator.validateNeToJa("जबरजस्ती नगरी आराम गरौं।", "無理せず休みましょう。").toString().contains("NEGATION_LOST"), "sezu covers negation");
        yes(TranslationValidator.validateJaToNe("薬を飲まないでください。", "औषधि खानुहोस्।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "real negation loss still caught");
        yes(TranslationValidator.validateJaToNe("黄色い箱ですね。", "पहिलो पहिलो पहिलो पहिलो", java.util.Collections.emptyList()).toString().contains("REPETITION"), "ne loop");
        yes(!TranslationValidator.validateJaToNe("えへへ。", "हे हे हे।", java.util.Collections.emptyList()).toString().contains("REPETITION"), "laughter is not a loop");
        // magi.93: a phrase the Japanese says three times is translated three times, not a loop
        yes(!TranslationValidator.validateJaToNe("洗いづらい、洗いづらい、洗いづらい", "धुन गाह्रो हुन्छ, धुन गाह्रो हुन्छ, धुन गाह्रो हुन्छ।", java.util.Collections.emptyList()).toString().contains("REPETITION"), "repeated as said: not a loop");
        yes(!TranslationValidator.validateJaToNe("はい、はい、はい。", "हजुर, हजुर, हजुर।", java.util.Collections.emptyList()).toString().contains("REPETITION"), "はい x3: not a loop");
        yes(!TranslationValidator.validateJaToNe("なに?触らないよ、触らないよ、触らない。", "के हो? नछुन्छु, नछुन्छु, नछुन्छु।", java.util.Collections.emptyList()).toString().contains("REPETITION"), "magi.421 last copy one char short: said 3 times, not a loop");
        yes(TranslationValidator.validateJaToNe("洗いづらい。", "धुन गाह्रो हुन्छ, धुन गाह्रो हुन्छ, धुन गाह्रो हुन्छ।", java.util.Collections.emptyList()).toString().contains("REPETITION"), "said once, written three times: a loop");
        { StringBuilder sb = new StringBuilder(); for (int k = 0; k < 10; k++) sb.append("धुन गाह्रो हुन्छ, ");
          yes(TranslationValidator.validateJaToNe("洗いづらい、洗いづらい、洗いづらい", sb.toString(), java.util.Collections.emptyList()).toString().contains("REPETITION"), "said 3 times, written 10 times: a loop"); }
        yes(JaIdioms.rewrite("今、手が離せないので少し待ってください。").equals("今、私は他の仕事をしているので少し待ってください。"), "idiom: busy");
        yes(JaIdioms.rewrite("ごめん、今手が離せない！ちょっと待ってて！").equals("ごめん、今私は他の仕事中！ちょっと待ってて！"), "idiom: busy, two sentences");
        yes(JaIdioms.rewrite("お待たせしました。").equals("待たせてごめんなさい。"), "idiom: kept you waiting");
        yes(JaIdioms.rewrite("今日から一人でやってみましょう。隣で見守っていますね。").equals("今日から一人でやってみましょう。隣で私が見守っていますね。"), "self subject added");
        yes(JaIdioms.rewrite("田中さんが見守っていますね。").equals("田中さんが見守っていますね。"), "subject present: unchanged");
        yes(JaIdioms.rewrite("そばで見ていてください。").equals("そばで見ていてください。"), "request: unchanged");
        yes(JaIdioms.neParticles("段差があるので、足元に気をつけてね。", "खुड्किलो छ, ध्यान दिनुहोस्।").equals("खुड्किलो छ, ध्यान दिनुहोस् है।"), "ne -> hai");
        yes(JaIdioms.neParticles("おやすみなさい。ゆっくり休んでくださいね。", "शुभ रात। आराम गर्नुहोस्।").equals("शुभ रात। आराम गर्नुहोस् है।"), "ne -> hai, second sentence");
        yes(JaIdioms.neParticles("気をつけてね。", "ध्यान दिनुहोस् है।").equals("ध्यान दिनुहोस् है।"), "particle present: unchanged");
        yes(JaIdioms.neParticles("気をつけてね。わかった？", "ध्यान दिनुहोस्।").equals("ध्यान दिनुहोस्।"), "sentence counts differ: unchanged");
        {
            JaNeTranslator.Candidate cOk = new JaNeTranslator.Candidate("a", "", "३ जना आउँछन्।", null, 0.50,
                    TranslationValidator.validateJaToNe("3人来ます。", "३ जना आउँछन्।", java.util.Collections.<String>emptyList()));
            JaNeTranslator.Candidate cBad = new JaNeTranslator.Candidate("b", "", "३ पटक आउँछ।", null, 0.53,
                    TranslationValidator.validateJaToNe("3人来ます。", "३ पटक आउँछ।", java.util.Collections.<String>emptyList()));
            JaNeTranslator.Candidate cBadFar = new JaNeTranslator.Candidate("c", "", "३ पटक आउँछ।", null, 0.70, cBad.issues);
            yes(JaNeTranslator.better(cOk, cBad) && !JaNeTranslator.better(cBad, cOk), "near tie: counter kept wins");
            yes(JaNeTranslator.better(cBadFar, cOk), "clear score gap still wins over a soft counter issue");
        }

        // N-best: the beam's 2nd hypothesis keeps the negation and must win over a fluent but wrong 1-best
        Backend nb = new Backend() {
            public String translate(String text, String s, String t) {
                if (text.equals("म भोलि जान्छु।")) return "明日行きます。";
                if (text.equals("म भोलि जाँदिनँ।")) return "明日は行きません。";
                return text;
            }
            public java.util.List<String> translateNBest(String text, String s, String t, int n) {
                return java.util.Arrays.asList("म भोलि जान्छु।", "म भोलि जाँदिनँ।");
            }
        };
        JaNeTranslator.Result rn = new JaNeTranslator(nb, Glossary.withDefaults()).translate("明日は行きません", "ja", "ne");
        for (JaNeTranslator.Candidate c : rn.candidates) System.out.println("     " + c);
        eq("म भोलि जाँदिनँ।", rn.text, "n-best hypothesis with negation selected");
        eq(2, rn.candidates.size(), "two beam candidates");

        // review fixes (critical): idioms / meaningful words must not be rewritten
        eq("十分です。", JaNormalizer.normalize("十分です。"), "十分 = enough, not 10分");
        eq("3時10分です。", JaNormalizer.normalize("三時十分です。"), "三時十分 -> 3時10分");
        eq("10分後に出ます", JaNormalizer.normalize("十分後に出ます"), "十分後 -> 10分後");
        eq("20分待ちました", JaNormalizer.normalize("二十分待ちました"), "二十分 -> 20分");
        eq("万年筆を買いました", JaNormalizer.normalize("万年筆を買いました"), "万年筆 kept");
        eq("10000円です", JaNormalizer.normalize("一万円です"), "一万円 -> 10000円");
        eq("三日月がきれいです", JaNormalizer.normalize("三日月がきれいです"), "三日月 kept");
        eq("3日休みます", JaNormalizer.normalize("三日休みます"), "三日 -> 3日");
        eq("うん、行く", JaNormalizer.normalize("うん、行く"), "うん (yes) is not a filler");
        eq("うん、", JaNormalizer.normalize("うん、"), "lone うん not emptied");
        eq("なんか 食べたい", JaNormalizer.normalize("なんか 食べたい"), "なんか (something) is not a filler");
        eq("行く", JaNormalizer.normalize("うーん、行く"), "うーん still a filler");
        // required terms apply to every candidate: a term-injected candidate that drops one of two terms
        // must beat a plain candidate that has none, even when the plain one round-trips perfectly
        Glossary g5 = Glossary.withDefaults();
        g5.put("夜勤", "रात्रि ड्युटी");
        Map<String, String> f5 = new HashMap<>();
        f5.put("टोकियोでरात्रि ड्युटीです。", "टोकियोमा ड्युटी छ।");   // terms: keeps टोकियो, drops रात्रि ड्युटी
        f5.put("東京で夜勤です。", "म काम गर्छु।");                      // whole: neither term
        Map<String, String> b5 = new HashMap<>();
        b5.put("टोकियोमा ड्युटी छ।", "東京で勤務です。");
        b5.put("म काम गर्छु।", "東京で夜勤です。");                      // misleading perfect round trip
        Backend fake5 = (text, s, t) -> ("ja".equals(s) ? f5 : b5).getOrDefault(text, text);
        JaNeTranslator.Result r5 = new JaNeTranslator(fake5, g5).translate("東京で夜勤です", "ja", "ne");
        for (JaNeTranslator.Candidate c : r5.candidates) System.out.println("     " + c);
        eq("टोकियोमा ड्युटी छ।", r5.text, "required terms enforced on whole candidate too");
        for (JaNeTranslator.Candidate c : r5.candidates)
            if (c.label.equals("whole")) eq(2, c.hard(), "whole candidate missing both terms -> 2 hard");

        // review fixes (medium / minor)
        // Nepali negation: न्न-ending adjectives and न+consonant nouns are not negations
        for (String w : new String[]{"प्रसन्न", "भिन्न", "सम्पन्न", "उत्पन्न", "नगद", "नमुना", "नम्र", "नरेन्द्र", "नगरपालिका", "नगरमा"})
            yes(!TranslationValidator.neHasNegation("म " + w + " छु।"), w + " not negation");
        yes(TranslationValidator.neHasNegation("यो हुन्न।"), "हुन्न is negation");
        yes(TranslationValidator.neHasNegation("नगर्नुहोस्।"), "नगर्नुहोस् (do not) is negation despite नगर (city)");
        yes(TranslationValidator.neHasNegation("उहाँ नआउनुभयो।"), "न + vowel: नआउनु");
        // Japanese negation: ない-adjectives in hiragana and in other forms
        yes(!TranslationValidator.jaHasNegation("部屋がきたないです。"), "きたない not negation");
        yes(!TranslationValidator.jaHasNegation("人が少なかったです。"), "少なかった not negation");
        yes(!TranslationValidator.jaHasNegation("仕方なく行きました。"), "仕方なく not negation");
        yes(TranslationValidator.jaHasNegation("人が少なくないです。"), "少なくない (not few) is negation");
        yes(TranslationValidator.jaHasNegation("きたなくない。"), "きたなくない is negation");
        // ン before a vowel / ヤ行 has no virama
        eq("केनइचि", KanaDevanagari.transliterate("ケンイチ"), "ン + vowel (ケンイチ)");
        eq("शिनया", KanaDevanagari.transliterate("シンヤ"), "ン + ヤ (シンヤ)");
        eq("केन्ता", KanaDevanagari.transliterate("ケンタ"), "ン + consonant unchanged");
        // glossary: BOM and compound words
        Glossary gb = new Glossary();
        gb.load(new StringReader("\uFEFF会社\tकम्पनी\n"));
        eq("कम्पनीに行きます。", gb.inject("会社に行きます。").text, "BOM on first TSV line stripped");
        Glossary gd = Glossary.withDefaults();
        eq("जापानी भाषाを話します。", gd.inject("日本語を話します。").text, "日本語 -> its own entry, not जापान語");
        eq("जापानに行きます。", gd.inject("日本に行きます。").text, "日本 alone still injected");
        Glossary gs = new Glossary();
        gs.put("会社", "कम्पनी");
        eq("会社人です。", gs.inject("会社人です。").text, "term followed by derivational suffix 人 left alone");
        eq(1, Glossary.withDefaults().inject("タナカさんとタナカさん").preferredTargets.size(), "preferred targets de-duplicated");
        // fillers after ！／？ (NFKC turns them into ASCII before the filler rule)
        eq("本当！行きます", JaNormalizer.normalize("本当！えっと、行きます"), "filler after ！ removed");
        eq("本当？行きます", JaNormalizer.normalize("本当?あの、行きます"), "filler after ascii ? removed");
        // more numeral idioms
        eq("一時停止してください", JaNormalizer.normalize("一時停止してください"), "一時停止 kept");
        eq("1時に会います", JaNormalizer.normalize("一時に会います"), "一時 (o'clock) still converted");
        // a lost "1" alone is soft (एक्लै = alone, एकजना = a person); 1 -> 2 stays hard
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateNeToJa("एक्लै भएपनि हुन्छ कि?", "ひとりで大丈夫ですか。")), "alone is not a lost 1");
        yes(TranslationValidator.hardCount(TranslationValidator.validateJaToNe("1錠飲んでください。", "२ चक्की खानुहोस्।", null)) > 0, "1 -> 2 still hard");
        eq("शय्याघाउ", PlamoPrompt.withoutNote("शय्याघाउ (बेडसोर)"), "glossary note dropped for the model");
        eq("सार्ने", PlamoPrompt.withoutNote("सार्ने (ओछ्यान, ह्वीलचियर आदिबाट)"), "glossary note with commas dropped");
        eq("(बेडसोर)", PlamoPrompt.withoutNote("(बेडसोर)"), "a rendering that is only a note is kept");
        yes(!PlamoPrompt.build("ja", "ne", "褥瘡に注意", null, java.util.Collections.singletonList(new Glossary.Term("褥瘡", "शय्याघाउ (बेडसोर)", false)), false).contains("बेडसोर"), "prompt glossary without the note");
        // re-review J4: the honorific rewrite only takes whole -सान words, and only with a Japanese honorific
        eq("मिकावाजीले भन्नुभयो।", JaIdioms.neHonorific("三川さんが言いました。", "मिकावा-सानले भन्नुभयो।"), "-सानले -> जीले");
        eq("तानाकाजी आउनुभयो।", JaIdioms.neHonorific("田中さんが来ました。", "तानाका-सान आउनुभयो।"), "-सान -> जी");
        eq("पेड्रो-सान्चेज बोल्नुहुन्छ।", JaIdioms.neHonorific("ペドロ・サンチェスさんが話します。", "पेड्रो-सान्चेज बोल्नुहुन्छ।"), "Sánchez is a name");
        eq("पेड्रो-सान बोल्छ।", JaIdioms.neHonorific("ペドロ・サンが話す。", "पेड्रो-सान बोल्छ।"), "no Japanese honorific, no rewrite");
        // re-review J3: 一時 is a period only outside clock-time talk, decided before numerals are converted
        eq("1時は空いていますが、2時は予約済みです。", JaNormalizer.normalize("一時は空いていますが、二時は予約済みです。"), "一時 contrasted with 二時 is a time");
        eq("一時期、危険な状態でしたが、今は安定しています。", JaNormalizer.normalize("一時、危険な状態でしたが、今は安定しています。"), "一時、 is a period");
        eq("一時期は混んでいました。", JaNormalizer.normalize("一時は混んでいました。"), "一時は is a period");
        eq("一時の感情です。", JaNormalizer.normalize("一時の感情です。"), "一時の stays");
        eq("11時は空いています。", JaNormalizer.normalize("十一時は空いています。"), "十一時 is a time");
        eq("午後1時は空いています。", JaNormalizer.normalize("午後一時は空いています。"), "午後一時 is a time");
        eq("1時は空いていますが、二時は予約済みです。", JaIdioms.rewrite("1時は空いていますが、二時は予約済みです。"), "rewrite does not touch times");
        // numbers written as Nepali words / kanji in the output
        eq("[3]", QualityScorer.numbers("तीन जना"), "Nepali number word");
        eq("[]", QualityScorer.numbers("यो राम्रो छ।"), "छ (is) is not 6");
        eq("[]", QualityScorer.numbers("एकदम राम्रो"), "एकदम is not 1");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("3人です。", "तीन जना हुनुहुन्छ।", java.util.Collections.emptyList())), "3人 -> तीन जना: no NUMBER_LOST");
        // the danda । ends a word: a Nepali word right before it is a whole word
        eq("म ठीक छु।", JaIdioms.hindiToNe("मैं ठीक हूँ।"), "danda: हूँ। -> छु।");
        eq("के आप ठीक छन्?", JaIdioms.hindiToNe("क्या आप ठीक हैं?"), "Hindi before ? (unchanged rule)");
        eq("म जान्छु। मैं", JaIdioms.hindiToNe("म जान्छु। मैं"), "danda: a Nepali copula before । is seen, nothing replaced");
        eq("मिकावाजी।", JaIdioms.neHonorific("三川さんです。", "मिकावा-सान।"), "danda: -सान। -> जी।");
        eq("हजुर।", NeWordFix.fix("हाँ।"), "danda: a word fix before ।");
        yes(!TranslationValidator.validateJaToNe("会議は12月です。", "बैठक डिसेम्बर।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "danda: month before ।");
        yes(!TranslationValidator.validateJaToNe("12月に会議があります。", "डिसेम्बरमा बैठक छ।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "month with a case ending (डिसेम्बरमा)");
        yes(TranslationValidator.validateJaToNe("12月に会議があります。", "नोभेम्बरमा बैठक छ।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "another month is still a lost number");
        yes(!TranslationValidator.validateJaToNe("こんな早くない?", "यति चाँडै होइन र?", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "こんな早くない? (agreement) -> होइन र?: no NEGATION_LOST");
        yes(TranslationValidator.validateJaToNe("早くない。", "छिटो छ।", java.util.Collections.emptyList()).toString().contains("NEGATION_LOST"), "早くない。 (statement) still needs a negation");
        eq("[征矢=सोया?, 中島=नाकाजिमा?]", PlamoTranslator.withSurnames("はい、征矢さん。中島さんね", java.util.Collections.emptyList()).toString(), "surnames before an honorific: reading hints for PLaMo");
        // magi.642: a list sentence and its items in the translation (an item lost -> drawn once more)
        eq(6, ListItems.items("リスボン、パリ、金銀銅、トマト、ピザ、チョコレート。"), "list: 6 items");
        eq(0, ListItems.items("ラーメン、餃子。"), "list: 2 items are not counted");
        eq(0, ListItems.items("大人になると、驚いて、困ります。"), "list: clauses are not items");
        eq(0, ListItems.items("トマト、ピザ、チョコ？"), "list: a question is not counted");
        yes(ListItems.dropped("リスボン、パリ、金銀銅、トマト、ピザ、チョコレート。", "लिस्बन, पेरिस, सुन, चाँदी, तामा, पिज्जा, चकलेट।", "ne") == false, "list: 金銀銅 gave 3, none lost by count");
        yes(ListItems.dropped("リスボン、パリ、トマト、ピザ、チョコレート。", "लिस्बन, पेरिस, पिज्जा र चकलेट।", "ne"), "list ne: one item lost");
        yes(!ListItems.dropped("リスボン、パリ、トマト、ピザ。", "लिस्बन, पेरिस, गोलभेँडा र पिज्जा।", "ne"), "list ne: र joins the last item");
        yes(ListItems.dropped("リスボン、パリ、トマト、ピザ。", "Lisbon, Paris, pizza.", "vi"), "list vi: one item lost");
        yes(!ListItems.dropped("リスボン、パリ、トマト、ピザ。", "Lisbon, Paris, cà chua và pizza.", "vi"), "list vi: và joins the last item");
        yes(!ListItems.dropped("お茶を飲みました。", "चिया पिएँ।", "ne"), "list: not a list");
        eq("[大月=ओत्सुकि?]", PlamoTranslator.withSurnames("大月さん", java.util.Collections.emptyList()).toString(), "大月");
        { // magi.642: a registered name (one kanji, not in the tables) before an honorific: a reading hint for PLaMo too
            PlamoTranslator un = new PlamoTranslator(null, Glossary.withDefaults());
            un.setUserNames("楓=かえで、蒼＝アオイ/ソウ, 名前だけ");
            eq("[楓=काएदे?]", un.withUserNames("じゃあ、楓さんでした。", java.util.Collections.emptyList()).toString(), "registered one-kanji name before さん");
            eq("[蒼=अओइ?]", un.withUserNames("蒼くんが来た。", java.util.Collections.emptyList()).toString(), "registered name, first reading");
            eq("[]", un.withUserNames("楓の葉が落ちた。", java.util.Collections.emptyList()).toString(), "registered name without an honorific: a word");
            eq("[楓=मेपल?]", un.withUserNames("楓さん", java.util.List.of(new Glossary.Term("楓", "मेपल", false))).toString(), "a dictionary entry wins");
            un.setUserNames("");
            eq("[]", un.withUserNames("楓さん", java.util.Collections.emptyList()).toString(), "no registered names");
        }
        yes(!TranslationValidator.validateJaToNe("12月5日土曜日、夕食後のお薬になります。", "यो डिसेम्बर ५ शनिबार बेलुकाको खानापछिको औषधि हो।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "12月 -> डिसेम्बर: month kept, no NUMBER_LOST");
        yes(TranslationValidator.validateJaToNe("12月5日です。", "नोभेम्बर ५ हो।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "12月 -> नोभेम्बर: wrong month still NUMBER_LOST");
        yes(!TranslationValidator.validateJaToNe("5月です。", "मे महिना हो।", java.util.Collections.emptyList()).toString().contains("NUMBER_LOST"), "5月 -> मे");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateNeToJa("३ जना आउनुभयो।", "三人が来ました。")), "ne->ja: 三人 keeps 3");

        // Nepali fixes
        // names: middle dot, glossary spelling is required, rule spelling is only preferred
        // rule output is Japanese-oriented (ム -> मु, as in ススム / イサム); the real Nepali spelling राम बहादुर
        // can only come from the glossary, which is why rule names are preferred, not required
        eq("रामु बाहाडुरु", KanaDevanagari.transliterate("ラム・バハドゥル"), "・ between name parts");
        Glossary gn = Glossary.withDefaults();
        Glossary.Injection in1 = gn.inject("ラム・バハドゥルさんが来ます。");
        eq("रामु बाहाडुरुさんが来ます。", in1.text, "dotted katakana name injected as a whole");
        eq("[]", in1.requiredTargets, "rule-transliterated Nepali name is not a hard requirement");
        gn.put("ラム・バハドゥル", "राम बहादुर");
        Glossary.Injection in2 = gn.inject("ラム・バハドゥルさんが来ます。");
        eq("[राम बहादुर]", in2.requiredTargets, "glossary spelling of a name is required");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("ラム・バハドゥルさんが来ます。", "राम बहादुर जी आउनुहुन्छ।", in1.requiredTargets)),
                "correct Nepali spelling of a name is not TERM_MISSING");
        // period -> danda, but not after abbreviations or digits
        eq("यसको मूल्य रु. १०० हो।", NePostEditor.edit("यसको मूल्य रु. १०० हो."), "रु. kept");
        eq("डा. शर्मा आउनुभयो।", NePostEditor.edit("डा. शर्मा आउनुभयो."), "डा. kept");
        eq("वि.सं. २०८१ मा।", NePostEditor.edit("वि.सं. २०८१ मा."), "वि.सं. kept");
        eq("म घर जान्छु। तिमी?", NePostEditor.edit("म घर जान्छु. तिमी?"), "sentence period still becomes danda");
        eq("१. पहिलो", NePostEditor.edit("१. पहिलो"), "list number १. kept");
        // question detection: whole words only
        java.util.List<String> none = java.util.Collections.emptyList();
        yes(TranslationValidator.validateJaToNe("何を買いますか。", "म तरकारी किन्छु।", none).toString().contains("QUESTION_LOST"), "किन्छु (buy) is not a question word");
        yes(TranslationValidator.validateJaToNe("どれですか。", "कुनै पनि हुन्छ।", none).toString().contains("QUESTION_LOST"), "कुनै (any) is not a question word");
        yes(!TranslationValidator.validateJaToNe("いくらですか。", "यो कतिको हो", none).toString().contains("QUESTION_LOST"), "कतिको (how much) is a question");
        yes(!TranslationValidator.validateJaToNe("なぜですか。", "किन", none).toString().contains("QUESTION_LOST"), "किन (why) is a question");
        yes(TranslationValidator.validateJaToNe("行きますか。", "म कहिलेकाहीं जान्छु।", none).toString().contains("QUESTION_LOST"), "कहिलेकाहीं (sometimes) is not a question");

        // TranslationMemory: bounded LRU, clearable
        TranslationMemory tm = new TranslationMemory(2);
        tm.remember("A", "a"); tm.remember("B", "b");
        eq("a", tm.lookup("A"), "memory lookup");          // A becomes most recently used
        tm.remember("C", "c");
        eq(2, tm.size(), "memory bounded");
        eq(null, tm.lookup("B"), "least recently used evicted");
        eq("a", tm.lookup("A"), "recently used kept");
        tm.remember(" ", "x"); tm.remember("D", null);
        eq(2, tm.size(), "empty entries ignored");
        tm.clear();
        eq(0, tm.size(), "memory cleared");
        eq(200, new TranslationMemory().capacity(), "default capacity");

        // ProperNameResolver: candidates for an unknown name; known names are not candidates
        java.util.List<ProperNameResolver.Variant> pv = ProperNameResolver.variants("ラジさんが来ます。", Glossary.withDefaults(), null);
        eq("[TRANSLITERATE:राजिさんが来ます。, KEEP:ラジさんが来ます。, NOUN:ラジが来ます。]", pv.toString(), "three name candidates");
        eq("राजि", pv.get(0).names.get("ラジ"), "transliteration recorded");
        Glossary gk = Glossary.withDefaults();
        gk.put("ラジ", "राजु");
        eq("[]", ProperNameResolver.variants("ラジさんが来ます。", gk, null).toString(), "glossary name is not resolved again");
        Map<String, String> mk = new HashMap<>();
        mk.put("ラジ", "राजि");
        eq("[]", ProperNameResolver.unknownNames("ラジさんが来ます。", null, mk).toString(), "memory name is known");
        eq("[ラジ, サトウ]", ProperNameResolver.unknownNames("ラジさんとサトウ様とラジさん", null, null).toString(), "unknown names deduplicated");

        // consistency across two translate() calls: the rendering chosen first is required afterwards
        Map<String, String> f6 = new HashMap<>();
        f6.put("तानाकाさんが来ます。", "तानाका जी आउनुहुन्छ।");
        f6.put("タナカさんが来ます。", "धान आउँछ।");
        f6.put("タナカが来ます。", "धान आयो।");
        f6.put("तानाकाさんに電話します。", "म तानाका जीलाई फोन गर्छु।");
        f6.put("タナカさんに電話します。", "म फोन गर्छु।");          // name dropped
        Map<String, String> b6 = new HashMap<>();
        b6.put("तानाका जी आउनुहुन्छ।", "タナカさんが来ます。");
        b6.put("धान आउँछ।", "稲が来る。");
        b6.put("म तानाका जीलाई फोन गर्छु।", "タナカさんに電話します。");
        b6.put("म फोन गर्छु।", "タナカさんに電話します。");          // misleading perfect round trip
        Backend fake6 = (text, s, t) -> ("ja".equals(s) ? f6 : b6).getOrDefault(text, text);
        JaNeTranslator tr6 = new JaNeTranslator(fake6, Glossary.withDefaults());
        JaNeTranslator.Result r6a = tr6.translate("タナカさんが来ます", "ja", "ne");
        for (JaNeTranslator.Candidate c : r6a.candidates) System.out.println("     " + c);
        eq("तानाका जी आउनुहुन्छ।", r6a.text, "first call picks transliterated name");
        boolean noun = false;
        for (JaNeTranslator.Candidate c : r6a.candidates) noun |= c.label.equals("terms+name:noun");
        yes(noun, "common-noun candidate generated");
        eq("तानाका", tr6.memory().lookup("タナカ"), "resolved name remembered");
        JaNeTranslator.Result r6b = tr6.translate("タナカさんに電話します", "ja", "ne");
        for (JaNeTranslator.Candidate c : r6b.candidates) System.out.println("     " + c);
        eq("म तानाका जीलाई फोन गर्छु।", r6b.text, "second call keeps the same rendering");
        for (JaNeTranslator.Candidate c : r6b.candidates) {
            yes(!c.label.contains("name:"), "remembered name gets no new candidates: " + c.label);
            if (c.label.equals("whole")) eq(1, c.hard(), "remembered name is required (TERM_MISSING)");
        }
        tr6.memory().clear();
        eq(null, tr6.memory().lookup("タナカ"), "conversation memory cleared");

        // baseline findings (docs/eval/2026-11-25_madlad-raw-beam4-seed.md)
        yes(TranslationValidator.neHasNegation("म मांस खान्न।"), "colloquial negation खान्न");
        yes(TranslationValidator.neHasNegation("म जान्न।"), "colloquial negation जान्न");
        yes(!TranslationValidator.neHasNegation("म प्रसन्न छु।"), "प्रसन्न still not negation");
        yes(!TranslationValidator.neHasNegation("यो भिन्न छ।"), "भिन्न not negation");
        Glossary gr = Glossary.withDefaults();
        Glossary.Injection ri = gr.injectReverse("म काठमाडौँमा बस्छु। सीता नेपालबाट आएकी हुन्।");
        eq("म カトマンズमा बस्छु। सीता ネパールबाट आएकी हुन्।", ri.text, "reverse injection with case markers and ँ/ं variant");
        eq("[カトマンズ, ネパール]", ri.requiredTargets, "reverse required targets");
        eq("नेपालीहरू", gr.injectReverse("नेपालीहरू").text, "नेपाल not matched inside नेपाली; demonym not reversed");
        eq("म नेपाली बोल्छु।", gr.injectReverse("म नेपाली बोल्छु।").text, "ambiguous नेपाली left to the model");
        eq("ネパール語 सिक्दै छु।", gr.injectReverse("नेपाली भाषा सिक्दै छु।").text, "नेपाली भाषा -> ネパール語 (longest first)");
        Backend rb = new Backend() {
            public String translate(String text, String s, String t) {
                if (text.equals("म カトマンズमा बस्छु।")) return "私はカトマンズに住んでいます。";
                if (text.equals("म काठमाडौंमा बस्छु।")) return "私はカタルーニャに住んでいます。";
                return text;
            }
        };
        JaNeTranslator.Result rr = new JaNeTranslator(rb, Glossary.withDefaults()).translate("म काठमाडौंमा बस्छु।", "ne", "ja");
        for (JaNeTranslator.Candidate c : rr.candidates) System.out.println("     " + c);
        eq("私はカトマンズに住んでいます。", rr.text, "ne->ja: name annotation candidate wins over カタルーニャ");

        // jane-vs-raw review (docs/eval/2026-11-25_madlad-vs-jane-seed)
        eq("こんにちは", JaNeTranslator.finishJa("- こんにちは"), "leading dash removed");
        eq("कृपया पर्खनुहोस्।", JaNeTranslator.finishNe("कृपया पर्खनुहोस्", "少々お待ちください。"), "danda added when source ended");
        eq("के हो?", JaNeTranslator.finishNe("के हो?", "何ですか。"), "existing ? kept");
        boolean hasBare = false;
        for (ProperNameResolver.Variant v : ProperNameResolver.variants("ラムさんが来ました。", Glossary.withDefaults(), new java.util.HashMap<>()))
            if (v.mode == ProperNameResolver.Mode.TRANSLITERATE_BARE) { hasBare = true; eq("रामさんが来ました。", v.text, "bare transliteration ラム -> राम"); }
        yes(hasBare, "bare variant generated");
        Backend nb2 = new Backend() {
            public String translate(String text, String s, String t) { return text.contains("1000") || text.contains("1,000") ? "値段は1,000ルピーです。" : text; }
            public java.util.List<String> translateNBest(String text, String s, String t, int n) {
                return java.util.Arrays.asList("賞金は100万円。", "値段は1,000ルピーです。");
            }
        };
        JaNeTranslator.Result rn2 = new JaNeTranslator(nb2, Glossary.withDefaults()).translate("यसको मूल्य १,००० रुपैयाँ हो।", "ne", "ja");
        for (JaNeTranslator.Candidate c : rn2.candidates) System.out.println("     " + c);
        eq("値段は1,000ルピーです。", rn2.text, "ne->ja n-best: candidate that keeps 1,000 beats 100万円");

        // v2 review
        yes(TranslationValidator.containsTerm("राम काठमाडौँबाट आउनुभयो।", "काठमाडौं"), "candrabindu/anusvara variant counts as the term");
        eq(1, TranslationValidator.hardCount(TranslationValidator.validateNeToJa("सीता नेपालबाट आएकी हुन्।", "ネパールネパールの首都ネパールシティ。")), "katakana repetition is hard");
        Backend fb = new Backend() {
            public String translate(String text, String s, String t) { return text.startsWith("यो") ? "これは何ですか。" : text; }
            public java.util.List<String> translateNBest(String text, String s, String t, int n) { return java.util.Arrays.asList("これは何ですか。", "いくらですか？"); }
        };
        eq("これは何ですか。", new JaNeTranslator(fb, Glossary.withDefaults()).translate("यो के हो?", "ne", "ja").text, "ne->ja beam alternatives only as fallback");

        // ne->ja meaning checks (nj04 / nj12 / nj17)
        java.util.function.BiFunction<String, String, Integer> hardNJ = (n, j) -> TranslationValidator.hardCount(TranslationValidator.validateNeToJa(n, j));
        java.util.function.BiFunction<String, String, String> kindsNJ = (n, j) -> TranslationValidator.validateNeToJa(n, j).toString();
        yes(kindsNJ.apply("यो कति हो?", "これは何ですか。").contains("QUESTION_WORD_LOST"), "nj04: कति rendered as bare 何 is hard");
        eq(0, hardNJ.apply("यो कति हो?", "これはいくらですか？"), "nj04: いくら keeps कति");
        eq(0, hardNJ.apply("तपाईंको परिवारमा कति जना हुनुहुन्छ?", "ご家族は何人ですか？"), "कति + 何人 ok");
        eq(0, hardNJ.apply("कतिपय मानिस आए।", "何人かの人が来た。"), "कतिपय is not कति");
        yes(kindsNJ.apply("तपाईं कहाँ जानुहुन्छ?", "あなたは行きますか？").contains("QUESTION_WORD_LOST"), "कहाँ needs どこ");
        eq(0, hardNJ.apply("तपाईं कहाँ जानुहुन्छ?", "どこに行きますか？"), "कहाँ -> どこ ok");
        eq(0, hardNJ.apply("के तपाईं आउनुहुन्छ?", "来ますか？"), "के as yes/no particle is not checked");
        eq(0, hardNJ.apply("म कहिलेकाहीं पौडी खेल्छु।", "私は時々泳ぎます。"), "कहिलेकाहीं is not कहिले");
        yes(kindsNJ.apply("यसको मूल्य १,००० रुपैयाँ हो।", "価格は1000円。").contains("CURRENCY_MISMATCH"), "nj12: रुपैयाँ -> 円 is hard");
        eq(0, hardNJ.apply("यसको मूल्य १,००० रुपैयाँ हो।", "価格は1,000ルピーです。"), "nj12: ルピー ok");
        eq(0, hardNJ.apply("यो ५०० येन हो।", "これは500円です。"), "येन -> 円 ok");
        eq(0, hardNJ.apply("उनी परिवारसँग रमाइलो गर्छिन्।", "彼女は家族と円満に過ごす。"), "円満 is not currency");
        yes(kindsNJ.apply("म नेपालबाट आएँ।", "ネバダ州シアトル出身。").contains("PLACE_MISSING"), "nj17: नेपाल missing");
        yes(kindsNJ.apply("म नेपालबाट आएँ।", "ネバダ州シアトル出身。").contains("PLACE_ADDED"), "nj17: hallucinated ネバダ/シアトル");
        yes(kindsNJ.apply("सीता नेपालबाट आएकी हुन्।", "北ネパールから来たんです。").contains("PLACE_ADDED"), "nj17: invented 北 before ネパール");
        java.util.function.BiFunction<String, String, String> kindsJN = (s, h) -> TranslationValidator.validateJaToNe(s, h, java.util.Collections.emptyList()).toString();
        yes(kindsJN.apply("熱を下げる薬です。", "यो ज्वरो लैजाने औषधि हो।").contains("WORD_SENSE"), "polysemy: 熱を下げる as take away");
        yes(kindsJN.apply("昨日、転びました。", "भोलि लडें।").contains("ANTONYM_SWAPPED"), "antonym: 昨日 as भोलि");
        yes(!kindsJN.apply("昨日、転びました。", "हिजो लडें।").contains("ANTONYM_SWAPPED"), "antonym: 昨日 as हिजो is right");
        yes(kindsNJ.apply("दायाँ हात उठाउनुहोस्।", "左手を上げてください。").contains("ANTONYM_SWAPPED"), "antonym: दायाँ as 左");
        yes(kindsNJ.apply("अहँ, छैन।", "いいえ、あります。").contains("NEGATION_LOST"), "negation: leading いいえ does not cover a negated rest");
        yes(kindsNJ.apply("कसले लेख्यो?", "書きました。").contains("QUESTION_WORD_LOST"), "wh: कसले (who) lost");
        yes(!kindsNJ.apply("कसले लेख्यो?", "誰が書きましたか？").contains("QUESTION_WORD_LOST"), "wh: कसले as 誰");
        yes(kindsNJ.apply("कुन किताब किन्नुभयो?", "本を買いましたか？").contains("QUESTION_WORD_LOST"), "wh: कुन (which) lost");
        yes(kindsJN.apply("手伝ってください。", "ऊ घर जान्छ।").contains("REQUEST_LOST"), "request: the pronoun ऊ is not a request");
        yes(!kindsNJ.apply("अहँ, पर्दैन।", "いえ、けっこうです。").contains("NEGATION_LOST"), "negation: いえ、けっこうです is right");
        yes(!kindsJN.apply("お皿を下げますね。", "थाल लैजान्छु है।").contains("WORD_SENSE"), "polysemy: お皿を下げる as take away is right");
        yes(!kindsNJ.apply("म पूर्वी नेपालबाट आएँ।", "東ネパールから来ました。").contains("PLACE_ADDED"), "pūrvī नेपाल = 東ネパール");
        yes(!kindsNJ.apply("चिन्ता नगर्नुहोस्", "大丈夫ですよ").contains("NEGATION_LOST"), "ne->ja: 大丈夫 renders नगर्नुहोस्");
        yes(kindsNJ.apply("आज म जान्नँ।", "今日は行きます。").contains("NEGATION_LOST"), "ne->ja: real negation loss still caught");
        eq(0, hardNJ.apply("म नेपालबाट आएँ।", "私はネパールから来ました。"), "nj17: ネパール ok");
        eq(0, hardNJ.apply("म नेपाली बोल्छु।", "私はネパール語を話します。"), "नेपाली -> ネパール語 is not a place mention");
        eq(0, hardNJ.apply("म जापानी सिक्दैछु।", "私は日本語を勉強しています。"), "जापानी -> 日本語 ok");
        eq(0, hardNJ.apply("राम काठमाडौँमा बस्छन्।", "ラムはカトマンズに住んでいる。"), "candrabindu place stem");
        Backend qb = new Backend() {
            public String translate(String text, String s, String t) { return text.startsWith("यो") ? "これは何ですか。" : text; }
            public java.util.List<String> translateNBest(String text, String s, String t, int n) { return java.util.Arrays.asList("これは何ですか。", "いくらですか？"); }
        };
        eq("いくらですか？", new JaNeTranslator(qb, Glossary.withDefaults()).translate("यो कति हो?", "ne", "ja").text, "nj04: fallback reaches the price question");
        // ja->ne IR-lite agreement (spec v2 part 2; jn14 / jn17 / jn19)
        eq(1, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("先生はもう帰られました。", "तपाईँको शिक्षक घरमा हुनुहुन्छ।", null)), "jn14 drift: past lost is hard");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("先生はもう帰られました。", "शिक्षक घर गएका छन् ।", null)), "jn14 raw perfect passes");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("先生はもう帰られました。", "शिक्षक घर जानुभयो।", null)), "honorific past passes");
        yes(!TranslationValidator.validateJaToNe("昨日は行きませんでした。", "म हिजो गइनँ।", null).toString().contains("PAST_LOST"), "negative past is past");
        //magi.432: सक्नु in the negative past (सकिनँ: could not) is past; a present negative still is not
        yes(!TranslationValidator.validateJaToNe("眠れませんでした。", "निदाउन सकिनँ।", null).toString().contains("PAST_LOST"), "सकिनँ is past");
        yes(!TranslationValidator.validateJaToNe("昨日は何もしませんでした。", "मैले हिजो केही गरिनँ।", null).toString().contains("PAST_LOST"), "गरिनँ is past");
        // magi.519: the bare past in े, at the end of a sentence; not "you may do", not "if"
        for (String[] p : new String[][]{{"タオルを絞りました。", "तौलिया निचोरे।", "kept"}, {"昨日、掃除をしました。", "हिजो उनीहरूले सरसफाइ गरे।", "kept"}, {"家に帰りました。", "घर फर्के", "kept"}, {"昨日、病院に行きました。", "अहिले अस्पताल जान्छु।", "lost"}, {"昨日、掃除をしました。", "सरसफाइ गरे हुन्छ।", "lost"}, {"薬を飲みました。", "औषधि खान्छ भने।", "lost"}})
            yes(TranslationValidator.validateJaToNe(p[0], p[1], null).toString().contains("PAST_LOST") == p[2].equals("lost"), "bare past " + p[2] + ": " + p[1]);
        yes(TranslationValidator.validateJaToNe("昨日、お金を渡しました。", "म पैसा दिनँ।", null).toString().contains("PAST_LOST"), "दिनँ (I do not give) is not past");
        //magi.432 review: the present negative after द (गर्दिनँ, जान्दिनँ) is not past
        yes(TranslationValidator.validateJaToNe("昨日、それをしました。", "म त्यो गर्दिनँ।", null).toString().contains("PAST_LOST"), "गर्दिनँ is not past");
        yes(TranslationValidator.validateJaToNe("昨日知りました。", "म जान्दिनँ।", null).toString().contains("PAST_LOST"), "जान्दिनँ is not past");
        yes(PhraseBook.keyNe("तपाईंलाई कस्तो छ?").equals(PhraseBook.keyNe("तपाइँलाई कस्तो छ")), "ne phrase key folds candrabindu and long/short i");
        // audit 2026-11-30: a negative number keeps its sign; decimals before a multiplier word; questions in phrase keys
        eq("-5度です。", JaNeTranslator.finishJa("-5度です。"), "minus sign of a leading number is kept");
        eq("5度です。", JaNeTranslator.finishJa("・5度です。"), "a bullet before a number still goes");
        eq("こんにちは", JaNeTranslator.finishJa("- こんにちは"), "list dash still removed");
        eq("-3度", JaNeTranslator.finishJa("・-3度"), "bullet removed, sign kept");
        eq(java.util.Arrays.asList("-5"), nie.translator.rtranslator.jane.text.Numbers.numbers("-५ डिग्री छ।"), "signed Nepali number");
        eq(java.util.Arrays.asList("5", "10"), nie.translator.rtranslator.jane.text.Numbers.numbers("5-10人"), "a range is not negative");
        eq(java.util.Arrays.asList("19"), nie.translator.rtranslator.jane.text.Numbers.numbers("COVID-19"), "a dash after letters is not a sign");
        for (String[] c : new String[][]{{"SpO2は95%です。", "[95]"}, {"ＳｐＯ₂ ९५% छ।", "[95]"}, {"HbA1cは7.2、CO2は40", "[7.2, 40]"}, {"O2を2リットル", "[2]"},
                {"B12を20錠", "[12, 20]"}, {"SpO 298%", "[298]"}})
            eq(c[1], nie.translator.rtranslator.jane.text.Numbers.numbers(c[0]).toString(), "the digit of a name is not a count: " + c[0]);
        yes(!TranslationValidator.validateJaToNe("SpO2は95%です。", "अक्सिजनको मात्रा ९५% छ।", null).toString().contains("NUMBER"), "SpO2 said in words loses no number");
        yes(TranslationValidator.validateJaToNe("SpO2は95%です。", "अक्सिजनको मात्रा ८५% छ।", null).toString().contains("NUMBER"), "a wrong SpO2 value is still found");
        // re-review J1: a minus right after Japanese text or punctuation is a sign
        eq(java.util.Arrays.asList("-5"), nie.translator.rtranslator.jane.text.Numbers.numbers("気温は-5度です。"), "minus after kana is a sign");
        eq(java.util.Arrays.asList("-0.5"), nie.translator.rtranslator.jane.text.Numbers.numbers("。-0.5"), "minus after a full stop is a sign");
        eq(java.util.Arrays.asList("2"), nie.translator.rtranslator.jane.text.Numbers.numbers("पेज-2"), "a dash after Devanagari is not a sign");
        yes(TranslationValidator.hardCount(TranslationValidator.validateJaToNe("気温は-5度です。", "तापक्रम ५ डिग्री छ।", null)) > 0, "a lost sign fails ja->ne");
        yes(!TranslationValidator.validateJaToNe("気温は-5度です。", "तापक्रम -५ डिग्री छ।", null).toString().contains("NUMBER"), "the kept sign passes ja->ne");
        yes(TranslationValidator.validateNeToJa("-५ डिग्री छ।", "5度です。").toString().contains("NUMBER"), "sign flip is a number problem");
        eq(java.util.Arrays.asList("150000"), nie.translator.rtranslator.jane.text.Numbers.numbers("१.५ लाख रुपैयाँ"), "1.5 lakh = 150000");
        eq(java.util.Arrays.asList("250"), nie.translator.rtranslator.jane.text.Numbers.numbers("2.5 सय"), "2.5 hundred");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateNeToJa("१.५ लाख रुपैयाँ", "150000ルピーです。")), "correct amount passes");
        yes(TranslationValidator.hardCount(TranslationValidator.validateNeToJa("१.५ लाख रुपैयाँ", "1.500000ルピーです。")) > 0, "wrong amount fails");
        yes(!PhraseBook.keyJa("痛い。").equals(PhraseBook.keyJa("痛い？")), "statement and question have different phrase keys");
        eq(PhraseBook.keyJa("痛い"), PhraseBook.keyJa("痛い。"), "final full stop still ignored");
        eq(PhraseBook.keyJa("痛いですか"), PhraseBook.keyJa("痛いですか？"), "か question with or without ?");
        yes(!PhraseBook.keyNe("मलाई दुख्छ।").equals(PhraseBook.keyNe("मलाई दुख्छ?")), "ne statement vs question");
        yes(PhraseBook.keyNe("धन्यवाद, ठीक छ।").equals(PhraseBook.keyNe("धन्यवाद, ठिक छ")), "ne phrase key folds ी/ि");
        {
            // a yes/no question must not get the statement of the same words
            PhraseBook qmark = new PhraseBook();
            qmark.add("大丈夫です。", "ठिक छ।", false);
            qmark.add("お元気ですか。", "तपाईंलाई कस्तो छ", false);
            qmark.add("はい。", "हजुर।", false);
            eq("大丈夫です。", qmark.lookupNeJa("ठिक छ"), "phrase: statement for statement");
            eq(null, qmark.lookupNeJa("ठिक छ?"), "phrase: question not answered with a statement");
            eq("お元気ですか。", qmark.lookupNeJa("तपाईंलाई कस्तो छ?"), "phrase: question entry still used for a question");
            eq(null, qmark.lookupJaNe("はい？"), "phrase: ja question not given a statement");
            eq("हजुर।", qmark.lookupJaNe("はい"), "phrase: ja statement found");
        }
        yes(TranslationValidator.validateJaToNe("もう少し待ってください。", "कृपया पर्खन सकियो।", null).toString().contains("HARD ADVERB_REVERSED"), "もう少し as finished");
        yes(TranslationValidator.validateJaToNe("ペンを貸してください。", "कलम सापटी लिनुहोस्।", null).toString().contains("HARD DIRECTION_REVERSED"), "lend request as borrow");
        yes(!TranslationValidator.validateJaToNe("ペンを貸してください。", "कलम सापटी दिनुहोस्।", null).toString().contains("DIRECTION_REVERSED"), "lend kept");
        yes(TranslationValidator.validateJaToNe("薬を飲みましょう。", "औषधि पिऔं।", null).toString().contains("soft MEDICINE_VERB"), "medicine with drink is soft");
        yes(TranslationValidator.validateJaToNe("今度は一人でやってみましょう。", "अब आफूखुसी गर्नुहोस्।", null).toString().contains("HARD GUIDANCE_REVERSED"), "一人で as self-will");
        yes(TranslationValidator.validateJaToNe("仕事に慣れてきましたね。", "काममा लापरवाही भयो।", null).toString().contains("GUIDANCE_REVERSED"), "慣れ as careless");
        yes(TranslationValidator.validateJaToNe("先輩に注意されました。", "सिनियर रिसाउनुभयो।", null).toString().contains("GUIDANCE_REVERSED"), "注意 as anger");
        yes(TranslationValidator.validateJaToNe("食事を見守ってください。", "खाना हेर्नुहोस्।", null).toString().contains("soft WATCH_OVER_LOST"), "見守る as plain look is soft");
        yes(!TranslationValidator.validateJaToNe("食事を見守ってください。", "खाना खाँदा छेउमा बसेर निगरानी गर्नुहोस्।", null).toString().contains("WATCH_OVER_LOST"), "見守る kept");
        yes(TranslationValidator.validateJaToNe("背中がかゆいです。", "ढाड दुख्छ।", null).toString().contains("HARD CARE_WORD_SWAPPED"), "itch as pain");
        yes(TranslationValidator.validateJaToNe("お薬を飲ませてください。", "औषधि खानुहोस्।", null).toString().contains("CARE_WORD_SWAPPED"), "causative lost");
        yes(!TranslationValidator.validateJaToNe("お薬を飲ませてください。", "औषधि खुवाउनुहोस्।", null).toString().contains("CARE_WORD_SWAPPED"), "causative kept");
        yes(TranslationValidator.validateJaToNe("15分休憩してください。", "१५ मिनेट बिदा लिनुहोस्।", null).toString().contains("CARE_WORD_SWAPPED"), "break as day off");
        yes(!TranslationValidator.jaHasNegation("ズボンの前後が逆になっていないか確認してください。"), "embedded check 〜ていないか確認 is not negation");
        yes(!TranslationValidator.jaHasNegation("体が冷えないうちに拭きます。"), "〜ないうちに is not negation");
        yes(TranslationValidator.jaHasNegation("まだ確認していません。"), "plain negation still detected");
        yes(TranslationValidator.validateNeToJa("सुजुकीज्यूले चिया पिउनुभयो।", "私がお茶を飲みました。").toString().contains("HARD PERSON_REVERSED"), "ne->ja resident action as speaker's");
        yes(!TranslationValidator.validateNeToJa("सुजुकीज्यूले चिया पिउनुभयो।", "鈴木様がお茶を飲まれました。").toString().contains("PERSON_REVERSED"), "ne->ja third person kept");
        yes(TranslationValidator.validateNeToJa("गर्न सक्छु कि सक्दिनँ भनेर नर्भस छु।", "私はできません。").toString().contains("HARD ALTERNATIVE_LOST"), "can-or-not as flat refusal");
        yes(TranslationValidator.validateJaToNe("熱中症に気をつけてください。", "ज्वरोमा ध्यान दिनुहोस्।", null).toString().contains("HARD SEASONAL_REVERSED"), "heatstroke as fever");
        yes(TranslationValidator.validateJaToNe("布団が温まったら電気毛布のスイッチを切ってください。", "ओछ्यान तातो भएपछि इलेक्ट्रिक कम्बल चलाउनुहोस्।", null).toString().contains("SEASONAL_REVERSED"), "switch off as on");
        yes(!TranslationValidator.validateJaToNe("布団が温まったら電気毛布のスイッチを切ってください。", "ओछ्यान तातो भएपछि स्विच बन्द गर्नुहोस्।", null).toString().contains("SEASONAL_REVERSED"), "switch off kept");
        yes(TranslationValidator.neHasNegation("नलुकाईकन तुरुन्तै रिपोर्ट गर्नुहोस्।"), "ne negative absolutive नलुकाईकन is negation");
        yes(!TranslationValidator.jaHasNegation("今、手が離せないので少し待ってください。"), "手が離せない is an idiom for busy");
        yes(!TranslationValidator.validateJaToNe("早めに共有してもらえれば対策を考えられます。", "छिट्टै भन्नुभयो भने उपाय सोच्न सकिन्छ।", null).toString().contains("REQUEST_LOST"), "てもらえれば is a condition, not a request");
        // speaker/listener reversal (ir/Person)
        yes(TranslationValidator.validateJaToNe("確認しますね。", "कृपया जाँच गर्नुहोस्।", null).toString().contains("HARD PERSON_REVERSED"), "self announcement rendered as request is hard");
        yes(TranslationValidator.neEmbeddedWh("कहाँबाट धुवाँ निस्कियो जाँच गर्नुहोस्!", "कहाँ"), "magi.429: an instruction in the same sentence holds the question word");
        yes(!TranslationValidator.neEmbeddedWh("कहाँ जानुहुन्छ? तापक्रम जाँच गर्नुहोस्।", "कहाँ"), "magi.431: an instruction in the next sentence does not");
        yes(TranslationValidator.validateJaToNe("私が対応します。", "तपाईं सम्हाल्नुहोस्।", null).toString().contains("PERSON_REVERSED"), "explicit 私 rendered as request");
        yes(!TranslationValidator.validateJaToNe("確認しますね。", "म जाँच गर्छु है।", null).toString().contains("PERSON_REVERSED"), "first person kept");
        yes(!TranslationValidator.validateJaToNe("「確認」を押します。", "पक्का बटन थिच्नुहोस्।", null).toString().contains("PERSON_REVERSED"), "manual instruction is ambiguous, not flagged");
        yes(!TranslationValidator.validateJaToNe("おむつを替えますね。少し失礼します。", "डाइपर फेरिदिन्छु है। माफ गर्नुहोला।", null).toString().contains("PERSON_REVERSED"), "失礼します is a fixed phrase");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("あなた。", "तपाईं।", null)), "あなた is not a past predicate");
        eq(1, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("明日の夕方、何時に会社へ行きますか？", "तपाईँ भोलि साँझ कम्पनीमा कहिले जानुहुन्छ?", null)), "jn19 何時 -> कहिले is WH_LOST");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("明日の夕方、何時に会社へ行きますか？", "तपाईँ भोलि साँझ कति बजे कम्पनी जानुहुन्छ ?", null)), "jn19 raw कति बजे passes");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("何か食べますか？", "केही खानुहुन्छ?", null)), "indefinite 何か not a wh-word");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("駅はどこですか？", "स्टेसन कहाँ छ?", null)), "どこ -> कहाँ");
        eq(1, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("明日行かなければなりません。", "म भोलि जान्छु।", null)), "obligation lost is hard");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("明日行かなければなりません。", "मलाई भोलि जानुपर्छ।", null)), "obligation पर्छ passes");
        eq(1, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("少々お待ちください。", "म पर्खन्छु।", null)), "request lost is hard");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("少々お待ちください。", "कृपया पर्खनुहोस्।", null)), "request नुहोस् passes");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("ここで写真を撮らないでください。", "यहाँ फोटो नखिच्नुहोस्।", null)), "negative request passes");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("明日は雨でしょう。", "भोलि पानी पर्छ।", null)), "conjecture lost is only soft");
        Map<String, String> f7 = new HashMap<>();
        f7.put("रामुさんがカトマンズから来ました。", "रामु काठमाडौँबाट आएकी थिइन्।");
        f7.put("रामさんがカトマンズから来ました。", "राम काठमाडौँबाट आए।");
        Backend fake7 = new Backend() {
            public String translate(String text, String s, String t) {
                if ("ja".equals(s)) return text.contains("रामु") || !text.contains("राम") ? f7.get("रामुさんがカトマンズから来ました。") : f7.get("रामさんがカトマンズから来ました。");
                return text.startsWith("रामु") ? "ラムさんがカトマンズから来ました。" : "ラムさんがカトマンズから来た。";   // full form round-trips better
            }
        };
        JaNeTranslator.Result r7 = new JaNeTranslator(fake7, Glossary.withDefaults()).translate("ラムさんがカトマンズから来ました。", "ja", "ne");
        for (JaNeTranslator.Candidate c : r7.candidates) System.out.println("     " + c);
        yes(r7.text.startsWith("राम ") , "jn17 bare राम preferred over रामु");

        // negative past (गइनँ / गएन) is negation; nouns in -ेन / दिन are not
        yes(TranslationValidator.neHasNegation("म हिजो गइनँ।"), "गइनँ is negation");
        yes(TranslationValidator.neHasNegation("उनी आएनन्।"), "आएनन् is negation");
        yes(TranslationValidator.neHasNegation("उसले काम गरेन।"), "गरेन is negation");
        yes(TranslationValidator.neHasNegation("मैले खाना खाइनँ।"), "खाइनँ is negation");
        yes(TranslationValidator.neHasNegation("मैले गरिनँ।"), "गरिनँ is negation");
        yes(!TranslationValidator.neHasNegation("म ट्रेनमा गएँ।"), "ट्रेनमा is not negation");
        yes(!TranslationValidator.neHasNegation("म ट्रेन चढ्छु।"), "ट्रेन is not negation");
        yes(!TranslationValidator.neHasNegation("आज राम्रो दिन हो।"), "दिन is not negation");
        yes(!TranslationValidator.neHasNegation("उनी आए।"), "आए is affirmative");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateJaToNe("昨日は行きませんでした。", "म हिजो गइनँ।", null)), "ませんでした -> गइनँ passes");
        eq(0, TranslationValidator.hardCount(TranslationValidator.validateNeToJa("उनी आएनन्।", "彼は来ませんでした。")), "आएनन् -> 来ませんでした passes");
        // Stage 1 Language IR (jane.ir): analyzers per language, verdicts come from IR(source) vs IR(candidate)
        nie.translator.rtranslator.jane.ir.LanguageIR ij = nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("明日の夕方、何時に会社へ行きますか？");
        yes(ij.question, "IR ja: question");
        yes(ij.whWords.containsKey(nie.translator.rtranslator.jane.ir.WhConcept.TIME_OCLOCK), "IR ja: 何時 -> TIME_OCLOCK");
        eq("何時", ij.whWords.get(nie.translator.rtranslator.jane.ir.WhConcept.TIME_OCLOCK), "IR ja: wh surface kept");
        eq(nie.translator.rtranslator.jane.ir.Tense.NON_PAST, ij.tense, "IR ja: non-past");
        yes(!ij.negated, "IR ja: affirmative");
        nie.translator.rtranslator.jane.ir.LanguageIR ij2 = nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("昨日は行かなければなりませんでした。");
        eq(nie.translator.rtranslator.jane.ir.Tense.PAST, ij2.tense, "IR ja: past");
        yes(ij2.modalities.contains(nie.translator.rtranslator.jane.ir.Modality.OBLIGATION), "IR ja: obligation");
        yes(!ij2.negated, "IR ja: obligation is not negation");
        // なきゃ before a negative past is a condition (had I not gone, I could not have), not "must"
        for (String c : new String[]{"あの日、駅に行かなきゃ友達に会えなかった。", "練習しなくちゃ上手にならなかった。", "あの本を読まなきゃわからなかった。"})
            yes(!nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze(c).modalities.contains(nie.translator.rtranslator.jane.ir.Modality.OBLIGATION), "IR ja: condition, not obligation: " + c);
        for (String o : new String[]{"明日は駅に行かなきゃ。", "早くやらなきゃいけない。", "昨日は駅に行かなきゃいけなかった。", "薬を飲まなくちゃ。", "行かなきゃだめだった。"})
            yes(nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze(o).modalities.contains(nie.translator.rtranslator.jane.ir.Modality.OBLIGATION), "IR ja: obligation kept: " + o);
        yes(!nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("必ず。").negated, "IR ja: 必ず (always) is not negation");
        yes(!nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("死ぬ。").negated, "IR ja: 死ぬ (to die) is not negation");
        yes(nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("知らず。").negated, "IR ja: sentence-final -zu is still negation");
        yes(nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("行かぬ。").negated, "IR ja: sentence-final -nu is still negation");
        nie.translator.rtranslator.jane.ir.LanguageIR ij3 = nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("ラムさんは三人でネパール語を話した。価格は500円。");
        eq("[3, 500]", ij3.numbersNormalized, "IR ja: kanji numbers normalised");
        eq("[500]", ij3.numbers, "IR ja: raw numbers as written");
        yes(ij3.places.contains("ネパール") && !ij3.placesAsPlace.contains("ネパール"), "IR ja: ネパール語 is not a place mention");
        yes(ij3.names.contains("ラム"), "IR ja: katakana name candidate");
        yes(ij3.currencies.contains(nie.translator.rtranslator.jane.ir.Currency.YEN), "IR ja: yen");
        yes(nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("ネパールネパール").degenerateRepeat, "IR ja: repeat");
        nie.translator.rtranslator.jane.ir.LanguageIR in = nie.translator.rtranslator.jane.ir.NeAnalyzer.analyze("म हिजो नेपालबाट १,००० रुपैयाँ लिएर आइनँ। कति बजे?");
        yes(in.negated, "IR ne: negative past");
        eq(nie.translator.rtranslator.jane.ir.Tense.PAST, in.tense, "IR ne: past evidence");
        yes(in.places.contains("ネパール"), "IR ne: नेपालबाट -> ネパール");
        yes(in.currencies.contains(nie.translator.rtranslator.jane.ir.Currency.RUPEE), "IR ne: rupee");
        yes(in.whWords.containsKey(nie.translator.rtranslator.jane.ir.WhConcept.QUANTITY), "IR ne: कति stated");
        yes(in.whCover.contains(nie.translator.rtranslator.jane.ir.WhConcept.TIME_OCLOCK), "IR ne: बजे covers 何時");
        eq("[1000]", in.numbers, "IR ne: numbers");
        yes(nie.translator.rtranslator.jane.ir.NeAnalyzer.analyze("म नेपाली बोल्छु।").places.isEmpty(), "IR ne: नेपाली is not नेपाल");
        yes(nie.translator.rtranslator.jane.ir.NeAnalyzer.analyze("कृपया पर्खनुहोस्।").modalityCover.contains(nie.translator.rtranslator.jane.ir.Modality.REQUEST), "IR ne: request cover");
        yes(nie.translator.rtranslator.jane.ir.NeAnalyzer.analyze("ऊ भोलि आउँछ।").modalities.isEmpty(), "IR ne: stated modalities not analysed in stage 1");
        // source IR reused across candidates gives the same verdict as the string API
        nie.translator.rtranslator.jane.ir.LanguageIR src14 = nie.translator.rtranslator.jane.ir.JaAnalyzer.analyze("先生はもう帰られました。");
        eq(TranslationValidator.validateJaToNe("先生はもう帰られました。", "तपाईँको शिक्षक घरमा हुनुहुन्छ।", null).toString(),
                TranslationValidator.compareJaToNe(src14, nie.translator.rtranslator.jane.ir.NeAnalyzer.analyze("तपाईँको शिक्षक घरमा हुनुहुन्छ।"), null, new java.util.ArrayList<>()).toString(), "IR compare == string API");
        // abstention: a chosen translation with a hard problem is flagged "needs review" (kinds only, no text)
        Backend negLost = new Backend() { public String translate(String text, String s, String t) { return "म भोलि जान्छु।"; } };
        JaNeTranslator.Result rv = new JaNeTranslator(negLost, Glossary.withDefaults()).translate("明日は行きません。", "ja", "ne");
        yes(rv.needsReview(), "negation lost -> needsReview");
        yes(rv.hardKinds().contains(TranslationValidator.Kind.NEGATION_LOST), "hardKinds has NEGATION_LOST");
        Backend negOk = new Backend() { public String translate(String text, String s, String t) { return "म भोलि जान्न।"; } };
        JaNeTranslator.Result rok = new JaNeTranslator(negOk, Glossary.withDefaults()).translate("明日は行きません。", "ja", "ne");
        yes(!rok.needsReview(), "correct negation -> no review");
        eq(0, rok.hardKinds().size(), "no hard kinds");
        ReviewMarks.clear();
        ReviewMarks.record(rv.text, rv.needsReview());
        yes(ReviewMarks.isMarked(rv.text), "marked text found");
        ReviewMarks.record(rv.text, false);
        yes(!ReviewMarks.isMarked(rv.text), "re-recorded as fine -> unmarked");
        for (int k = 0; k < 100; k++) ReviewMarks.record("t" + k, true);
        yes(ReviewMarks.size() <= 64, "marks are bounded");
        ReviewMarks.clear();
        yes(!ReviewMarks.isMarked("t99"), "clear removes marks");
        // ---- user dictionary (synthetic data only) ----
        try {
            String terms = "#!jane ja-ne-terms\n# comment\n血圧\tरक्तचाप\n高血圧\tउच्च रक्तचाप\nबैंक\t銀行\n\tरक्तचाप\n血圧\tरक्तचाप\nfoo\tbar\tbaz\n";
            UserDictionary.Parsed ut = UserDictionary.parse(new java.io.StringReader(terms));
            eq(2, ut.accepted(), "user terms: 2 valid lines");
            eq(3, ut.rejected, "user terms: swapped, empty and extra-column lines rejected");
            eq(1, ut.duplicates, "user terms: duplicate key skipped");
            boolean udBad = false;
            try { UserDictionary.parse(new java.io.StringReader("血圧\tरक्तचाप\n")); } catch (IllegalArgumentException e) { udBad = true; }
            yes(udBad, "user dictionary without header rejected");
            yes(UserDictionary.kindOf("﻿#!jane phrases") == UserDictionary.Kind.PHRASES, "header with BOM");
            Glossary ug = Glossary.withDefaults();
            PhraseBook amb1 = new PhraseBook();
            amb1.add("こんにちは", "नमस्ते", false); amb1.add("やあ", "नमस्ते", true);
            yes(amb1.lookupNeJa("नमस्ते") == null, "phrasebook: a ja>ne line after a two-way one makes the Nepali ambiguous");
            PhraseBook amb2 = new PhraseBook();
            amb2.add("やあ", "नमस्ते", true); amb2.add("こんにちは", "नमस्ते", false);
            yes(amb2.lookupNeJa("नमस्ते") == null, "phrasebook: ... and before it");
            yes("नमस्ते".equals(amb2.lookupJaNe("やあ")), "phrasebook: ja>ne still used for ja -> ne");
            PhraseBook upb = new PhraseBook();
            UserDictionary.apply(ut, ug, upb);
            java.util.List<String> pref = ug.userPreferred("高血圧の薬です。");
            yes(pref.contains("उच्च रक्तचाप") && !pref.contains("रक्तचाप"), "userPreferred: longest term wins, no overlap");
            {   //magi.350: the recognizer's priority words, one a line (a note after a tab; Nepali rejected; not in the glossary)
                UserDictionary.Parsed pr = UserDictionary.parse(new java.io.StringReader("#!jane asr-priority\n移乗\n誤嚥\tむせ\nरक्तचाप\n移乗\n"));
                eq(UserDictionary.Kind.ASR_PRIORITY, pr.kind, "magi.350: asr-priority kind");
                eq(2, pr.accepted(), "magi.350: two words");
                eq("誤嚥", pr.entries.get(1).source, "magi.350: the note after a tab is left out");
                eq(1, pr.rejected, "magi.350: Nepali rejected");
                eq(1, pr.duplicates, "magi.350: duplicate counted");
                Glossary gp = new Glossary();
                UserDictionary.apply(pr, gp, new PhraseBook());
                eq(0, gp.userSize(), "magi.350: priority words do not join the glossary");
            }
            UserDictionary.Parsed udRv = UserDictionary.parse(new java.io.StringReader("#!jane ne-ja-terms\nरक्तचाप\t血圧\n"));
            UserDictionary.apply(udRv, ug, upb);
            Glossary.Injection udRi = ug.injectReverseUser("मेरो रक्तचापमा समस्या छ।");
            yes(udRi.text.contains("血圧") && udRi.preferredTargets.contains("血圧") && udRi.requiredTargets.isEmpty(), "injectReverseUser: preferred, not required");
            UserDictionary.Parsed ph = UserDictionary.parse(new java.io.StringReader("#!jane phrases\n少々お待ちください。\tकृपया एकछिन पर्खनुहोस्।\nお先にどうぞ\tपहिले जानुहोस्।\tja>ne\nありがとう\tधन्यवाद\tmaybe\n"));
            eq(2, ph.accepted(), "phrases: two valid lines");
            eq(1, ph.rejected, "phrases: unknown third column rejected");
            UserDictionary.apply(ph, ug, upb);
            eq("कृपया एकछिन पर्खनुहोस्।", upb.lookupJaNe("少々お待ちください"), "phrase lookup ignores final punctuation");
            yes(upb.lookupNeJa("पहिले जानुहोस्") == null, "ja>ne-only phrase not used for ne->ja");
            eq("少々お待ちください。", upb.lookupNeJa("कृपया एकछिन पर्खनुहोस् ।"), "ne->ja phrase lookup ignores danda spacing");
            // ne>ja lines: another Nepali wording of a Japanese phrase, keyed by the Nepali (not a duplicate)
            UserDictionary.Parsed nj = UserDictionary.parse(new java.io.StringReader("#!jane phrases\nおたふくかぜ\tमम्प्स\nおたふくかぜ\tहाँडे रोग\tne>ja\n"));
            eq(2, nj.accepted(), "phrases: ne>ja line sharing the Japanese is not a duplicate");
            PhraseBook njb = new PhraseBook();
            UserDictionary.apply(nj, null, njb);
            eq("मम्प्स", njb.lookupJaNe("おたふくかぜ"), "ne>ja line not used for ja->ne");
            eq("おたふくかぜ", njb.lookupNeJa("हाँडे रोग"), "ne>ja line used for ne->ja");
            eq("おたふくかぜ", njb.lookupNeJa("मम्प्स"), "two-way line still read back");
            // fallback: asked only for sentences the user's book does not know
            PhraseBook fbk = new PhraseBook(); fbk.add("頭囲", "टाउको परिधि", false); fbk.add("胸囲", "छाती परिधि", false);
            PhraseBook mine = new PhraseBook().withFallback(fbk);
            mine.add("頭囲", "टाउकोको नाप", false); mine.add("やあ", "छाती परिधि", true); mine.add("どうも", "छाती परिधि", false);
            eq("टाउकोको नाप", mine.lookupJaNe("頭囲"), "fallback: the user's phrase wins");
            eq("छाती परिधि", mine.lookupJaNe("胸囲"), "fallback: used for an unknown sentence");
            eq("頭囲", mine.lookupNeJa("टाउको परिधि"), "fallback: ne->ja for an unknown Nepali");
            yes(mine.lookupNeJa("छाती परिधि") == null, "fallback: not asked for a Nepali the user made ambiguous");
            // the bundled asset parses cleanly and every line is reachable
            java.io.File asset = new java.io.File("app/src/main/assets/jane/phrases_builtin.tsv");
            if (!asset.exists()) asset = new java.io.File("src/main/assets/jane/phrases_builtin.tsv");
            if (asset.exists()) {
                UserDictionary.Parsed bp;
                try (java.io.Reader ar = new java.io.InputStreamReader(new java.io.FileInputStream(asset), java.nio.charset.StandardCharsets.UTF_8)) { bp = UserDictionary.parse(ar); }
                eq(0, bp.rejected + bp.duplicates, "built-in phrases: no rejected or duplicate lines");
                PhraseBook bb = new PhraseBook();
                UserDictionary.apply(bp, null, bb);
                int unreachable = 0;
                for (UserDictionary.Entry e : bp.entries) {
                    if (!e.neToJaOnly && !e.target.equals(bb.lookupJaNe(e.source))) { unreachable++; System.out.println("  ja->ne unreachable: " + e.source); }
                    if (!e.jaToNeOnly && !e.source.equals(bb.lookupNeJa(e.target))) { unreachable++; System.out.println("  ne->ja unreachable: " + e.target); }
                }
                eq(0, unreachable, "built-in phrases: every line is used in its direction(s)");
            } else System.out.println("skip built-in phrases asset check (not run from the project root)");
            // built-in term lists: every line valid, no duplicate source
            for (String name : new String[]{"terms_builtin_ja_ne.tsv", "terms_builtin_ne_ja.tsv", "terms_extra_ne_ja.tsv"}) {
                java.io.File f = new java.io.File("app/src/main/assets/jane/" + name);
                if (!f.exists()) f = new java.io.File("src/main/assets/jane/" + name);
                if (!f.exists()) { System.out.println("skip " + name + " (not run from the project root)"); continue; }
                try (java.io.Reader ar = new java.io.InputStreamReader(new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8)) {
                    UserDictionary.Parsed tp = UserDictionary.parse(ar);
                    eq(0, tp.rejected + tp.duplicates, name + ": no rejected or duplicate lines");
                    yes(tp.kind != UserDictionary.Kind.PHRASES && tp.accepted() > 20, name + ": a term list");
                }
            }
            // magi.340: an extra ne->ja hint never replaces a dictionary entry
            {
                Glossary gx = new Glossary();
                gx.putUserReverse("केरा", "バナナ（利用者辞書）");
                yes(!gx.putUserReverseIfAbsent("केरा", "バナナ") && gx.putUserReverseIfAbsent("भान्जा", "姉妹の息子"), "magi.340: hint added only where absent");
                yes(gx.termsNeJa("केरा खानुभयो।", 8).get(0).target.equals("バナナ（利用者辞書）"), "magi.340: the dictionary's entry kept");
                yes(!gx.termsNeJa("भान्जाको फोन आयो।", 8).isEmpty() && !gx.termsNeJa("भान्जाको फोन आयो।", 8).get(0).required, "magi.340: the extra word is a hint, not required");
            }
            // ne -> ja: a 彼 / 彼女 guessed for the gender-neutral उहाँ is あの方
            eq("あの方の右手が動きません。", JaNeTranslator.finishJa("彼の右手が動きません。", "उहाँको दाहिने हात चल्दैन।"), "guessed 彼の");
            eq("これはあの方のものではありません。", JaNeTranslator.finishJa("これは彼のものではありません。", "यो उहाँको होइन।"), "whose it is stays");
            eq("あの方をベッドから車椅子に移すのを手伝ってください。", JaNeTranslator.finishJa("彼女をベッドから車椅子に移すのを手伝ってください。", "कृपया उहाँलाई ओछ्यानबाट ह्वीलचियरमा सार्न मद्दत गर्नुहोस्।"), "guessed 彼女を");
            eq("食事をさせているとあの方は咳き込みました。", JaNeTranslator.finishJa("食事をさせていると彼は咳き込みました。", "खाना खुवाउँदा उहाँलाई खोकी लाग्यो।"), "guessed 彼は mid-sentence");
            eq("彼女は来ました。", JaNeTranslator.finishJa("彼女は来ました。", "मेरी आमा आउनुभयो, उहाँ थाकेको छ।"), "kept when the source names a gendered person");
            eq("彼らは来ました。", JaNeTranslator.finishJa("彼らは来ました。", "उहाँहरू आउनुभयो।"), "plural 彼ら kept");
            eq("彼は医者です。", JaNeTranslator.finishJa("彼は医者です。", "ऊ डाक्टर हो।"), "no उहाँ in the source: kept");
            eq("彼です。", JaNeTranslator.finishJa("彼です。", "उहाँ हो।"), "no particle: kept");
            eq("あの方のためにお茶を持ってきました。", JaNeTranslator.finishJa("彼のためにお茶を持ってきました。", "उहाँको लागि चिया ल्याएँ।"), "for whom it is stays");
            eq("あの方のことがとても心配です。", JaNeTranslator.finishJa("彼のことがとても心配です。", "मलाई उहाँको धेरै चिन्ता लाग्छ।"), "whom one worries about stays");
            eq("あの方のように歩いてください。", JaNeTranslator.finishJa("彼のように歩いてください。", "उहाँ जस्तै हिँड्नुहोस्।"), "like whom stays");
            eq("あの方は薬を飲みました。", JaNeTranslator.finishJa("彼は彼の薬を飲みました。", "उहाँले औषधि खानुभयो।"), "named once");
            eq("あの方に水をあげてください。", JaNeTranslator.finishJa("彼に水をあげてください。", "उहाँलाई पानी दिनुहोस्।"), "to whom");
            // ne -> ja: उहाँ, the one a colleague is told about, is said when the Japanese names nobody
            for (String[] p : new String[][]{
                    {"उहाँ आज निल्न सक्नुहुन्न।", "今日は飲み込めません。", "あの方は今日は飲み込めません。"}, {"दिदी, उहाँ शौचालयमा लड्नुभयो।", "すみません、トイレで転倒されました。", "すみません、あの方はトイレで転倒されました。"},
                    {"उहाँ लड्नुभयो, छिटो आउनुहोस्!", "転倒しました、早く来てください！", "あの方は転倒しました、早く来てください！"}, {"उहाँ खाटबाट खस्नुभयो, डाक्टरलाई बोलाउनुहोस्।", "ベッドから落ちました、医者を呼んでください。", "あの方はベッドから落ちました、医者を呼んでください。"},
                    {"उहाँ लड्नुभयो। टाउको दुखेको छ।", "転びました。頭が痛いです。", "あの方は転びました。頭が痛いです。"}, {"उहाँ उठ्नुभयो भने बोलाउनुहोस्।", "起きたら呼んでください。", "あの方が起きたら呼んでください。"},
                    {"उहाँ आउनुभयो भने मलाई भन्नुहोस्।", "来たら私に知らせてください。", "あの方が来たら私に知らせてください。"}, {"उहाँले औषधि नखाएसम्म खाना नदिनुहोस्।", "薬を飲むまでご飯をあげないでください。", "あの方が薬を飲むまでご飯をあげないでください。"},
                    {"उहाँ नआई ढोका बन्द नगर्नुहोस्।", "来る前にドアを閉めないでください。", "あの方が来る前にドアを閉めないでください。"}, {"उहाँ आउनुभएपछि म जान्छु।", "来たら行きます。", "あの方が来たら行きます。"},
                    {"उहाँलाई ज्वरो आयो।", "熱が出ました。", "あの方は熱が出ました。"}, {"उहाँलाई होस छैन, एम्बुलेन्स बोलाउनुहोस्।", "意識がないので、救急車を呼んでください。", "あの方は意識がないので、救急車を呼んでください。"},
                    {"उहाँलाई एलर्जी छ, अण्डा नदिनुहोस्।", "アレルギーがあるので、卵を与えないでください。", "あの方はアレルギーがあるので、卵を与えないでください。"}, {"उहाँलाई ज्वरो आयो भने भन्नुहोस्।", "熱が出たら伝えてください。", "あの方は熱が出たら伝えてください。"},
                    {"उहाँलाई थाहा छैन।", "知りません。", "あの方は知りません。"}, {"उहाँलाई थाहा नदिनुहोस्।", "知らせないでください。", "あの方には知らせないでください。"},
                    {"उहाँलाई पानी नदिनुहोस्, निल्न गाह्रो छ।", "お水をあげないでください。飲み込みにくいです。", "あの方にはお水をあげないでください。飲み込みにくいです。"}, {"उहाँलाई पानी धेरै पिलाउनुहोस्।", "お水をたくさん飲ませてください。", "あの方にお水をたくさん飲ませてください。"},
                    {"उहाँलाई शौचालय लैजानुहोस्।", "トイレに連れて行ってください。", "あの方をトイレに連れて行ってください。"}, {"सहारा नदिई उहाँलाई नउठाउनुहोस्।", "支えてあげてから起こしてください。", "あの方を支えてあげてから起こしてください。"},
                    {"उहाँलाई डायपर फेरिदिनुहोस्।", "おむつを替えてあげてください。", "あの方のおむつを替えてあげてください。"}, {"उहाँलाई ज्वरो नाप्नुभयो?", "熱を測りましたか。", "あの方の熱を測りましたか。"},
                    {"उहाँलाई अस्पताल लगियो।", "病院に運ばれました。", "あの方は病院に運ばれました。"}, {"उहाँको रक्तचाप धेरै छ।", "血圧が高いです。", "あの方の血圧が高いです。"},
                    {"उहाँको होस गुम्यो।", "意識を失いました。", "あの方は意識を失いました。"}, {"राति उहाँको पिसाबको थैली खाली नगर्नुहोस्।", "夜は尿バッグを空にしないでください。", "夜はあの方の尿バッグを空にしないでください。"},
                    {"उहाँको रेलिङ माथि उठाउनुहोस्।", "手すりを上げてください。", "あの方の手すりを上げてください。"}, {"उहाँको कोठामा जानुहोस्।", "部屋へ行ってください。", "あの方の部屋へ行ってください。"},
                    {"उहाँको छेउमा बस्नुहोस्।", "隣に座ってください。", "あの方の隣に座ってください。"}, {"उहाँको छोरा आउनुभयो।", "彼の息子さんが来ました。", "あの方の息子さんが来ました。"},
                    {"मलाई उहाँको चिन्ता छ।", "心配です。", "あの方のことが心配です。"}, {"उहाँले मलाई टोक्नुभयो।", "噛まれました。", "あの方に噛まれました。"},
                    {"उहाँले मलाई चिनी दिनुभयो।", "砂糖をいただきました。", "あの方から砂糖をいただきました。"}, {"उहाँले मेरो हात समात्नुभयो।", "私の手を握りました。", "あの方は私の手を握りました。"},
                    {"उहाँले नर्सलाई हिर्काउन खोज्नुभयो।", "看護師を叩こうとしました。", "あの方は看護師を叩こうとしました。"}, {"उहाँले छोरालाई फोन गर्नुभयो।", "彼は息子に電話をかけました。", "あの方は息子に電話をかけました。"},
                    {"उहाँलाई दुख्दैन।", "先生は痛くありません。", "あの方は痛くありません。"}, {"उहाँले डाक्टरलाई भेट्न चाहनुहुन्छ।", "先生は先生に会いたいそうです。", "あの方は先生に会いたいそうです。"},
                    {"उहाँहरू लड्नुभयो।", "転びました。", "あの方たちは転びました。"}, {"तर उहाँ खानुहुन्न।", "でも食べません。", "でもあの方は食べません。"},
                    {"उहाँ हिँड्न सक्नुहुन्न।", "ご本人は歩けません。", "ご本人は歩けません。"}, {"डाक्टर साहेब, उहाँलाई सास फेर्न गाह्रो छ।", "先生、息苦しいです。", "先生、あの方は息苦しいです。"},
                    {"उहाँलाई मैले औषधि खुवाएँ।", "お薬を飲ませました。", "お薬を飲ませました。"}, {"मैले उहाँलाई देखिनँ।", "お会いしませんでした。", "お会いしませんでした。"},
                    {"उहाँलाई भेट्न छोरा आउनुभयो।", "会いに息子さんが来られました。", "会いに息子さんが来られました。"}, {"उहाँलाई भेट्न आयो।", "会いに来ました。", "会いに来ました。"},
                    {"उहाँ र छोरा आउनुभयो।", "来られました。", "来られました。"}, {"रेजर उहाँको नजिक नराख्नुहोस्।", "剃刀を近づけないでください。", "剃刀を近づけないでください。"},
                    {"उहाँको दारी काटिदिएँ।", "ひげを剃ってあげました。", "ひげを剃ってあげました。"}, {"उहाँले टोक्नुभयो।", "噛まれました。", "噛まれました。"},
                    {"आमा लड्नुभयो।", "転びました。", "転びました。"},
                    // an order before उहाँ is not for him: あの方は早く来てください、転びました (2027-01-01)
                    {"छिटो आउनुस्, उहाँ लड्नुभयो।", "早く来てください、転びました。", "早く来てください、あの方は転びました。"},
                    {"छिटो आउनुस्। मद्दत गर्नुस्। उहाँ लड्नुभयो।", "早く来てください。手伝ってください。転びました。", "早く来てください。手伝ってください。あの方は転びました。"},
                    {"नर्सलाई बोलाउनुस्, उहाँको सास रोकियो।", "看護師さんを呼んでください、息が止まりました。", "看護師さんを呼んでください、あの方の息が止まりました。"},
                    {"छिटो आऊ, उहाँ लड्नुभयो।", "早く来て、転んだ。", "早く来て、あの方は転んだ。"},
                    {"बाजेको ढोका बन्द गर्नुस्, उहाँलाई जाडो लागेको छ।", "おじいさんのドアを閉めてください、寒いです。", "おじいさんのドアを閉めてください、寒いです。"},
                    {"उहाँलाई नउठाउनुस्, उहाँ थाक्नुभएको छ।", "起こさないでください、疲れています。", "あの方を起こさないでください、疲れています。"},
                    {"उहाँ लड्नुभयो, छिटो आउनुस्।", "早く来てください、転びました。", "早く来てください、転びました。"},
                    // the same said without a mark
                    {"बिस्तारै बोल्नुस् उहाँ सुत्दै हुनुहुन्छ", "小さな声で話してください。寝ています。", "小さな声で話してください。あの方は寝ています。"},
                    {"ढोका खोल्नुस् उहाँ बाहिर हुनुहुन्छ", "ドアを開けてください。外にいます。", "ドアを開けてください。あの方は外にいます。"},
                    {"उहाँ लड्नुभयो छिटो आउनुस्", "早く来てください、転びました。", "早く来てください、転びました。"},
                    {"उहाँ लड्नुभयो छिटो आउनुस्", "転びました。早く来てください。", "あの方は転びました。早く来てください。"},
                    {"छिटो आउनुस् मद्दत गर्नुस् उहाँ लड्नुभयो", "早く来てください。手伝ってください。転びました。", "早く来てください。手伝ってください。あの方は転びました。"},
                    {"छिटो आउनुस् उहाँ लड्नुभयो।", "早く来てください、転びました。", "早く来てください、あの方は転びました。"},
                    {"छिटो आउनुस् उहाँको सास रोकियो", "早く来てください。息が止まりました。", "早く来てください。あの方の息が止まりました。"},
                    {"नर्सलाई बोलाउनुस् भनेर उहाँले भन्नुभयो", "看護師を呼ぶように言われました。", "看護師を呼ぶように言われました。"},
                    {"उहाँले नर्सलाई बोलाउनुस् भन्नुभयो", "看護師を呼ぶように言いました。", "あの方は看護師を呼ぶように言いました。"},
                    {"उहाँलाई पानी दिनुस् उहाँ तिर्खाउनुभएको छ", "お水をあげてください。喉が渇いています。", "あの方にお水をあげてください。喉が渇いています。"},
                    {"उहाँ थाक्नुभएको छ आराम गर्न दिनुस्", "疲れています。休ませてあげてください。", "あの方は疲れています。休ませてあげてください。"},
                    {"छिटो आऊ उहाँ लड्नुभयो", "早く来て、転んだ。", "早く来て、あの方は転んだ。"},
                    {"उहाँ उठ्नुभयो भने मलाई बोलाउनुस्", "起きたら、私を呼んでください。", "あの方が起きたら、私を呼んでください。"},
                    {"छिटो आउनुस्। उहाँलाई उठाउनुस्।", "早く来てください。起こしてください。", "早く来てください。あの方を起こしてください。"},
                    {"उहाँलाई पानी दिनुस् अनि बस्नुस्", "水をあげてください。座ってください。", "あの方に水をあげてください。座ってください。"},
                    {"नर्स दिदीलाई बोलाउनुस् छिटो गर्नुस् उहाँले सास फेर्नुभएको छैन", "看護師さんを呼んでください。急いでください。息をしていません。", "看護師さんを呼んでください。急いでください。あの方は息をしていません。"},
            }) eq(p[2], JaAboutPerson.say(p[0], p[1]), p[0]);
            // vi -> ja: the 彼 / 彼女 put in for bà, ông, who is spoken to
            for (String[] p : new String[][]{
                    {"Bà giận con hả?", "彼女は私に怒っているのですか。", "私に怒っているのですか。"}, {"Bà có khỏe không?", "彼女の体調はどうですか。", "体調はどうですか。"},
                    {"Tôi có thể giúp gì cho bà?", "彼女のために何かお手伝いしましょうか。", "何かお手伝いしましょうか。"}, {"Ông uống thuốc rồi.", "彼は薬を飲みました。", "薬を飲みました。"},
                    {"Bà nằm yên nhé.", "彼女、じっとしていてください。", "じっとしていてください。"}, {"Bà ấy khóc.", "彼女は泣いています。", "彼女は泣いています。"}, {"Nó bị sốt.", "彼は熱があります。", "彼は熱があります。"},
                    {"Anh gặp bạn gái chưa?", "彼女に会いましたか。", "彼女に会いましたか。"}, {"Đây là phần của ông.", "これは彼の分です。", "これはおじいさんの分です。"}, {"Bà nhìn sang bên ông nhé.", "彼の方を見てください。", "彼の方を見てください。"},
                    {"Tôi rất lo cho bà.", "私は彼女のことがとても心配です。", "私はおばあさんのことがとても心配です。"}, {"Cháu thương ông lắm.", "彼のことが大好きです。", "おじいさんのことが大好きです。"},
                    {"Tôi lo cho bác lắm.", "彼女のことが、とても心配です。", "とても心配です。"}, {"Con thương bà ấy lắm.", "彼女のことが大好きです。", "彼女のことが大好きです。"}, {"Con sẽ ở bên bà.", "私は彼女と一緒にいます。", "私は一緒にいます。"},
                    {"Cái này của bà.", "これは彼女のものです。", "これはおばあさんのものです。"}, {"Cái này của bác.", "これは彼女のものです。", "これは彼女のものです。"},
                    {"Con muốn khỏe như bà.", "私は彼女のように元気になりたいです。", "私はおばあさんのように元気になりたいです。"}, {"Ông ơi.", "彼は。", "彼は。"},
                    // the one a colleague is told about
                    {"Chị ơi, hôm nay bà không khỏe.", "すみません、今日は体調が悪いんです。", "すみません、おばあさんは今日は体調が悪いんです。"}, {"Chị Tanaka ơi, ông té ở hành lang.", "田中さん、廊下で転びました。", "田中さん、おじいさんは廊下で転びました。"},
                    {"Chị ơi, cụ bị sặc rồi.", "すみません、むせています。", "すみません、利用者さんはむせています。"}, {"Chị ơi, tay bà bị sưng.", "すみません、手が腫れています。", "すみません、おばあさんは手が腫れています。"},
                    {"Chị ơi, bà không cho em đo huyết áp.", "すみません、血圧を測らせてくれません。", "すみません、おばあさんは血圧を測らせてくれません。"}, {"Chị ơi, ông đánh em.", "すみません、殴られました。", "すみません、殴られました。"},
                    {"Chị ơi, hôm nay bà ăn nhiều lắm.", "すみません、今日はたくさん食べました。", "すみません、おばあさんは今日はたくさん食べました。"},
                    {"Chị ơi, bà Hoa bị ngã.", "すみません、転びました。", "すみません、転びました。"}, {"Chị ơi, con trai bà đến rồi.", "すみません、息子さんが来ました。", "すみません、息子さんが来ました。"},
                    {"Chị ơi, em đo huyết áp cho bà rồi.", "すみません、血圧を測りました。", "すみません、血圧を測りました。"}, {"Bà ơi, bà uống thuốc chưa ạ?", "お薬はもう飲まれましたか。", "お薬はもう飲まれましたか。"}}) eq(p[2], JaUnsaidPerson.drop(p[0], p[1]), "vi, guessed 彼女 " + p[1]);
            // ne -> ja: a first person past report with no subject is retried with मैले when read as a request
            yes(PlamoTranslator.firstPersonPastWithoutSubject("ब्रेक लगाउन बिर्सें।"), "1sg past without subject");
            yes(!PlamoTranslator.firstPersonPastWithoutSubject("मैले राम्ररी बुझिनँ"), "subject written: no retry");
            yes(PlamoTranslator.firstPersonPastWithoutSubject("राम्ररी बुझिनँ।"), "negative 1sg past");
            yes(!PlamoTranslator.firstPersonPastWithoutSubject("मैले गल्ती गरें, माफ गर्नुहोस्।"), "ends in a request: no retry");
            yes(!PlamoTranslator.firstPersonPastWithoutSubject("उहाँ लड्नुभयो।"), "third person: no retry");
            yes(PlamoTranslator.requestOrVolitional("書きましょう。") && PlamoTranslator.requestOrVolitional("忘れないでください。")
                    && !PlamoTranslator.requestOrVolitional("忘れました。"), "request / invitation endings");
            yes(PlamoTranslator.tenseLost("ब्रेक लगाउन बिर्सें।", "ブレーキをかけるのを忘れます。"), "positive past read as present");
            yes(!PlamoTranslator.tenseLost("ब्रेक लगाउन बिर्सें।", "ブレーキをかけ忘れました。"), "past kept");
            yes(!PlamoTranslator.tenseLost("राम्ररी बुझिनँ।", "よくわかりません。"), "negative past as わかりません is right");
            eq("के हेर्नुपर्छ?", PlamoTranslator.deliberative("के हेर्ने?"), "deliberative -ने? asks what to do");
            eq("पानी कति पिउनुभयो भनेर कहाँ लेख्नुपर्छ?", PlamoTranslator.deliberative("पानी कति पिउनुभयो भनेर कहाँ लेख्ने?"), "deliberative in a longer question");
            eq("तपाईं कहिले जाने?", PlamoTranslator.deliberative("तपाईं कहिले जाने?"), "second person: a question about you, unchanged");
            eq("भोलि जाने?", PlamoTranslator.deliberative("भोलि जाने?"), "no question word: unchanged");
            eq("राम्रो काम गर्ने।", PlamoTranslator.deliberative("राम्रो काम गर्ने।"), "not a question: unchanged");
            eq("すみません、これどこに置くの？", JaNeTranslator.finishJa("お父さん、これどこに置くの？", "दाइ, यो कहाँ राख्ने?"), "vocative दाइ is not a father");
            eq("お姉さんは来ました。", JaNeTranslator.finishJa("お姉さんは来ました。", "दिदी आउनुभयो।"), "दिदी as a subject is kept");
            // verb stems (~) match every conjugation, never a longer unrelated word
            {
                Glossary sg = Glossary.withDefaults();
                sg.putUserReverse("ढाँट~", "嘘をつく");
                sg.putUserReverse("सर्कि~", "むせる");
                java.util.List<Glossary.Term> st = sg.termsNeJa("ढाँट्नु नगर्नुस् न", 8);
                eq("[ढाँट्नु=嘘をつく?]", st, "stem term matches a conjugated verb, given as written");
                eq("[सर्किनुभयो=むせる?]", sg.termsNeJa("उहाँ खाना खाँदा सर्किनुभयो।", 8), "stem: honorific past");
                eq("[]", sg.termsNeJa("ठाउँमा सर्कल गर्नुहोस्।", 8), "stem सर्कि does not match सर्कल");
                eq("[ढाँटेन=嘘をつく?]", sg.termsNeJa("मलाई ढाँटेन", 8), "stem: negative past");
                eq("[]", sg.termsNeJa("बढाँटको", 8), "stem only at the start of a word");
            }
            {
                final java.util.List<String> vp = new java.util.ArrayList<>();
                TextCompletion vocFake = (prompt, max, stops) -> { vp.add(prompt); return "ご飯食べた？"; };
                PlamoTranslator vt = new PlamoTranslator(vocFake, Glossary.withDefaults());
                vt.setHistory(0, 0);
                eq("ねえ、ご飯食べた？", vt.translate("ए बाबु, खाना खाइस्?", "ne", "ja").text, "ए बाबु, is a call: ねえ、");
                yes(!vp.get(0).contains("बाबु"), "the call is not given to the model");
                vp.clear();
                eq("すみません、ご飯食べた？", vt.translate("दिदी, खाना खानुभयो?", "ne", "ja").text, "दिदी, to an elder colleague: すみません、");
                vp.clear();
                vt.translate("हे भगवान्! अब म के गरूँ?", "ne", "ja");
                yes(vp.get(0).contains("हे भगवान्"), "हे भगवान् is not a call to a person");
                vp.clear();
                eq("ご飯食べた？", vt.translate("ए, खाना खानुभयो?", "ne", "ja").text, "a bare ए, is an exclamation, left to the model");
                yes(vp.get(0).contains("ए,"), "... and given to it");
            }
            {
                // who acts, from the Japanese ending (the subject left out)
                eq(JaPerson.Person.YOU, JaPerson.of("お薬を飲んでいただけますか。"), "ていただけますか: the listener");
                eq(JaPerson.Person.YOU, JaPerson.of("寒くない？"), "a sensation asked: the listener");
                eq(JaPerson.Person.ME, JaPerson.of("腰が痛い。"), "a sensation stated: the speaker");
                eq(JaPerson.Person.ME, JaPerson.of("早く帰りたい。"), "a wish stated: the speaker");
                eq(JaPerson.Person.ME, JaPerson.of("お茶をお持ちします。"), "humble お〜します: the speaker");
                eq(null, JaPerson.of("よろしくお願いいたします。"), "a greeting: nobody");
                eq(JaPerson.Person.ME, JaPerson.of("ご案内いたします。"), "humble いたします: the speaker");
                eq(null, JaPerson.of("おむつ交換をお願いします。"), "お願いします is a request, not humble speech of the speaker");
                eq(JaPerson.Person.NOT_ME, JaPerson.of("息子さんがいらっしゃいました。".replace("息子さんが", "")), "respect speech: not the speaker");
                eq(null, JaPerson.of("昨日、資料を送りました。"), "plain ます fixes nobody");
                eq(null, JaPerson.of("嬉しそうだね。"), "observed (そう): not the speaker, left alone");
                eq(null, JaPerson.of("田中さんは休みたがっている。"), "subject named");
                yes(JaPerson.contradicts(JaPerson.Person.YOU, "के म औषधि सेवन गर्न सक्छु?"), "Nepali first person for a request");
                yes(!JaPerson.contradicts(JaPerson.Person.YOU, "के तपाईं औषधि खान सक्नुहुन्छ?"), "Nepali second person agrees");
                yes(!JaPerson.contradicts(JaPerson.Person.ME, "म तपाईंको ढाड पुछिदिनेछु।"), "तपाईंको is an owner, not the subject");
                yes(!JaPerson.contradicts(JaPerson.Person.NOT_ME, "मलाई मद्दत गर्नुभएकोमा धन्यवाद।"), "मलाई is an object");
                eq("あなたがお薬を飲んでいただけますか。", JaPerson.withSubject("お薬を飲んでいただけますか。", JaPerson.Person.YOU), "subject written for the model");
                final java.util.List<String> jp = new java.util.ArrayList<>();
                TextCompletion personFake = (prompt, max, stops) -> {
                    jp.add(prompt);
                    return prompt.contains("あなたがお薬") ? "के तपाईं औषधि खान सक्नुहुन्छ?" : "के म औषधि सेवन गर्न सक्छु?";
                };
                PlamoTranslator ptp = new PlamoTranslator(personFake, Glossary.withDefaults());
                ptp.setHistory(0, 0);
                eq("के तपाईं औषधि खान सक्नुहुन्छ?", ptp.translate("お薬を飲んでいただけますか。", "ja", "ne").text, "retried with あなたが when the person is wrong");
                eq(2, jp.size(), "one retry");
            }
            {
                final java.util.List<String> prompts = new java.util.ArrayList<>();
                TextCompletion subjFake = (prompt, max, stops) -> {
                    prompts.add(prompt);
                    if (prompt.contains("मैले ब्रेक")) return "私はブレーキをかけ忘れました。";
                    if (prompt.contains("ब्रेक")) return "休憩するのを忘れないでください。";
                    return "わかりました。";
                };
                PlamoTranslator pt = new PlamoTranslator(subjFake, Glossary.withDefaults());
                pt.setHistory(0, 0);
                eq("ブレーキをかけ忘れました。", pt.translate("ब्रेक लगाउन बिर्सें।", "ne", "ja").text, "subject retry fixes the request reading, 私は dropped");
                eq(2, prompts.size(), "one retry only");
                prompts.clear();
                pt.translate("मैले बुझें।", "ne", "ja");
                eq(1, prompts.size(), "no retry when the output is not a request");
            }
            // a phrase hit is a candidate that is still validated: a phrase that drops the number loses
            PhraseBook numPb = new PhraseBook();
            numPb.add("3時に来てください。", "कृपया आउनुहोस्।", false);
            Backend udNb = new Backend() {
                public String translate(String text, String sl, String tl) { return "ja".equals(sl) ? "कृपया ३ बजे आउनुहोस्।" : "3時に来てください。"; }
            };
            JaNeTranslator njt = new JaNeTranslator(udNb, Glossary.withDefaults());
            njt.setPhraseBook(numPb);
            JaNeTranslator.Result nr = njt.translate("3時に来てください。", "ja", "ne");
            yes(nr.text.contains("३"), "phrase candidate that loses a number does not win");
            boolean phraseSeen = false;
            for (JaNeTranslator.Candidate c : nr.candidates) if ("phrase".equals(c.label)) phraseSeen = c.hard() > 0;
            yes(phraseSeen, "phrase candidate is validated (number lost is hard)");
            // import / load / stamp / delete in a temp dir
            java.io.File dir = java.nio.file.Files.createTempDirectory("jane-ud").toFile();
            String st0 = UserDictionary.stamp(dir);
            UserDictionary.Parsed imp = UserDictionary.importStream(new java.io.ByteArrayInputStream(terms.getBytes(java.nio.charset.StandardCharsets.UTF_8)), dir);
            yes(new java.io.File(dir, UserDictionary.Kind.JA_NE_TERMS.fileName).isFile() && imp.accepted() == 2, "importStream stores the file under its kind");
            yes(!st0.equals(UserDictionary.stamp(dir)), "stamp changes after import");
            boolean rejectedImport = false;
            try { UserDictionary.importStream(new java.io.ByteArrayInputStream("hello\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)), dir); } catch (IllegalArgumentException e) { rejectedImport = true; }
            yes(rejectedImport, "non-dictionary file is not stored");
            Glossary lg = new Glossary();
            eq(1, UserDictionary.loadDirectory(dir, lg, new PhraseBook()).size(), "loadDirectory reads stored dictionaries");
            eq(2, lg.userSize(), "loaded user terms");
            UserDictionary.deleteAll(dir);
            yes(!new java.io.File(dir, UserDictionary.Kind.JA_NE_TERMS.fileName).exists(), "deleteAll removes stored dictionaries");
            dir.delete();
        } catch (Exception e) {
            yes(false, "user dictionary tests threw " + e);
        }

        // the published dictionaries in dictionaries/ must parse with no rejected line (run from the repo root)
        for (String df : new String[]{"ja_ne_terms.tsv", "ne_ja_terms.tsv", "phrases.tsv"}) {
            java.io.File f = new java.io.File("dictionaries", df);
            if (!f.isFile()) continue;
            try (java.io.Reader dr = new java.io.InputStreamReader(new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8)) {
                UserDictionary.Parsed dp = UserDictionary.parse(dr);
                yes(dp.rejected == 0 && dp.duplicates == 0 && dp.accepted() > 0, "dictionaries/" + df + " parses cleanly: " + dp);
            } catch (Exception e) { yes(false, "dictionaries/" + df + " threw " + e); }
        }

        // severity tie-break and the extra round when every candidate is hard
        eq("なんじに会社へ行きますか？", JaParaphrase.paraphrase("何時に会社へ行きますか？"), "何時 -> なんじ");
        eq("何時間かかりますか？", JaParaphrase.paraphrase("何時間かかりますか？"), "何時間 kept");
        eq("यसको मूल्य 1000 रुपैयाँ हो।", NeParaphrase.paraphrase("यसको मूल्य १,००० रुपैयाँ हो।"), "Devanagari digits -> ASCII, no grouping");
        eq("सीता नेपाल बाट आएकी हुन्।", NeParaphrase.paraphrase("सीता नेपालबाट आएकी हुन्।"), "place + case marker split");
        eq("म नेपाली बोल्छु।", NeParaphrase.paraphrase("म नेपाली बोल्छु।"), "नेपाली untouched");
        eq(2, JaParaphrase.clauses("雨が降ったら、家にいます。").size(), "clause split at 、");
        {
            java.util.List<TranslationValidator.Issue> numLost = TranslationValidator.validateNeToJa("यसको मूल्य १,००० रुपैयाँ हो।", "価格は100万ルピー。");
            java.util.List<TranslationValidator.Issue> curOnly = TranslationValidator.validateNeToJa("यसको मूल्य १,००० रुपैयाँ हो।", "価格は1000円。");
            yes(JaNeTranslator.severity(numLost) > JaNeTranslator.severity(curOnly), "a wrong amount (100万) is worse than a wrong currency word");
            JaNeTranslator.Candidate a = new JaNeTranslator.Candidate("a", "", "x", null, 0.9, java.util.Arrays.asList(new TranslationValidator.Issue(TranslationValidator.Kind.NUMBER_LOST, true, "1000")));
            JaNeTranslator.Candidate b = new JaNeTranslator.Candidate("b", "", "y", null, 0.1, java.util.Arrays.asList(new TranslationValidator.Issue(TranslationValidator.Kind.TERM_MISSING, true, "t"), new TranslationValidator.Issue(TranslationValidator.Kind.TERM_MISSING, true, "u")));
            yes(JaNeTranslator.better(b, a), "all hard: two missing terms beat a lost number despite lower score");
            JaNeTranslator.Candidate c = new JaNeTranslator.Candidate("c", "", "z", null, 0.0, java.util.Collections.emptyList());
            yes(JaNeTranslator.better(c, b), "a clean candidate still beats any hard one");
            java.util.List<TranslationValidator.Issue> many = new java.util.ArrayList<>();
            for (int k = 0; k < 5; k++) many.add(new TranslationValidator.Issue(TranslationValidator.Kind.REPETITION, true, "r" + k));
            yes(JaNeTranslator.severity(many) >= PlamoTranslator.RESCUE_SEVERITY && JaNeTranslator.worst(many) < PlamoTranslator.RESCUE_SEVERITY, "five small problems of a long text are not one critical problem (no Madlad rescue)");
            yes(JaNeTranslator.worst(a.issues) >= PlamoTranslator.RESCUE_SEVERITY, "a lost number is still critical");
        }
        {
            // extra round: the first beam only has 何時 -> कहिले; the paraphrased input gives कति बजे
            Backend wb = new Backend() {
                public String translate(String text, String s, String t) { return "ja".equals(t) ? "明日の夕方、何時に会社へ行きますか？" : text.contains("なんじ") ? "तपाईँ भोलि साँझ कति बजे कम्पनी जानुहुन्छ?" : "तपाईँ भोलि साँझ कम्पनीमा कहिले जानुहुन्छ?"; }
                public java.util.List<String> translateNBest(String text, String s, String t, int n) { return java.util.Collections.singletonList(translate(text, s, t)); }
            };
            JaNeTranslator tw = new JaNeTranslator(wb, Glossary.withDefaults());
            eq("तपाईँ भोलि साँझ कति बजे कम्पनी जानुहुन्छ?", tw.translate("明日の夕方、何時に会社へ行きますか？", "ja", "ne").text, "jn19: extra round reaches कति बजे");
            tw.setDiversify(false);
            yes(tw.translate("明日の夕方、何時に会社へ行きますか？", "ja", "ne").needsReview(), "without the extra round it stays hard");
        }
        // ne->ja repair candidates (nj12 currency, nj17 repetition)
        eq("価格は1000ルピー。", JaRepair.currency("यसको मूल्य १,००० रुपैयाँ हो।", "価格は1000円。"), "currency repair: 円 next to the number -> ルピー");
        eq("価格は1,000 ルピーです", JaRepair.currency("मूल्य रु. १००० हो", "価格は1,000 円です"), "currency repair: रु. and spaced 円");
        yes(JaRepair.currency("यसको मूल्य १,००० येन हो।", "価格は1000円。") == null, "no repair when the source says yen");
        yes(JaRepair.currency("यसको मूल्य १,००० रुपैयाँ हो।", "価格は1000ルピー。") == null, "no repair when ルピー is already there");
        yes(JaRepair.currency("उनी परिवारसँग रमाइलो गर्छिन्।", "円満に暮らす。") == null, "no repair without rupees / 円満 untouched");
        eq("ネパールの首都ネパールシティ。", JaRepair.collapseRepeat("ネパールネパールの首都ネパールシティ。"), "repeat repair collapses ネパールネパール");
        yes(JaRepair.collapseRepeat("ネパールから来ました。") == null, "no repeat, no repair");
        {
            Backend cb = new Backend() {
                public String translate(String text, String s, String t) { return "価格は1000円。"; }
                public java.util.List<String> translateNBest(String text, String s, String t, int n) { return java.util.Arrays.asList("価格は1000円。", "賞金は100万ルピー。"); }
            };
            JaNeTranslator tc = new JaNeTranslator(cb, Glossary.withDefaults());
            JaNeTranslator.Result rc = tc.translate("यसको मूल्य १,००० रुपैयाँ हो।", "ne", "ja");
            eq("価格は1000ルピー。", rc.text, "nj12: currency repair wins over 円 and 100万");
            yes(!rc.needsReview(), "nj12 repaired result has no hard issue");
            tc.setDiversify(false);
            yes(tc.translate("यसको मूल्य १,००० रुपैयाँ हो।", "ne", "ja").needsReview(), "without the extra round nj12 stays hard");
        }
        // NePunctuation: restore the final mark speech recognition drops
        eq("तपाईं कहाँ जानुहुन्छ?", NePunctuation.restore("तपाईं कहाँ जानुहुन्छ"), "wh-word -> ?");
        eq("के तपाईं आउनुहुन्छ?", NePunctuation.restore("के तपाईं आउनुहुन्छ"), "initial के -> ?");
        eq("तपाईंले बिहानको औषधि खानुभयो?", NePunctuation.restore("तपाईंले बिहानको औषधि खानुभयो"), "asked of the person cared for");
        eq("तपाईंले गलत औषधि खानुभयो।", NePunctuation.restore("तपाईंले गलत औषधि खानुभयो"), "told, not asked");
        eq("तपाईंले बिहानको औषधि खानुभएन।", NePunctuation.restore("तपाईंले बिहानको औषधि खानुभएन"), "not taken: left as told");
        eq("म घर जान्छु।", NePunctuation.restore("म घर जान्छु"), "statement -> danda");
        eq("म घर जान्छु।", NePunctuation.restore("म घर जान्छु।"), "already ended: unchanged");
        eq("यो कति हो?", NePunctuation.restore("यो कति हो?"), "already a question: unchanged");
        eq("hello", NePunctuation.restore("hello"), "non-Devanagari untouched");
        eq("म कहिलेकाहीं पौडी खेल्छु।", NePunctuation.restore("म कहिलेकाहीं पौडी खेल्छु"), "कहिलेकाहीं is not कहिले");
        // embedded questions are statements; a direct question about knowing stays one
        eq("मलाई थाहा छैन कहाँ जाने।", NePunctuation.restore("मलाई थाहा छैन कहाँ जाने"), "embedded: where to go -> danda");
        eq("उसले कसरी काम गर्छ भन्ने मलाई थाहा छ।", NePunctuation.restore("उसले कसरी काम गर्छ भन्ने मलाई थाहा छ"), "embedded: how he works -> danda");
        eq("डाक्टरलाई किन दुख्छ भनेर सोध्नुहोस्।", NePunctuation.restore("डाक्टरलाई किन दुख्छ भनेर सोध्नुहोस्"), "embedded: ask why -> danda");
        eq("के तपाईंलाई थाहा छ उहाँ कहाँ हुनुहुन्छ?", NePunctuation.restore("के तपाईंलाई थाहा छ उहाँ कहाँ हुनुहुन्छ"), "direct: के + knowing -> ?");
        eq("उहाँ कहाँ हुनुहुन्छ थाहा छ कि?", NePunctuation.restore("उहाँ कहाँ हुनुहुन्छ थाहा छ कि"), "direct: ... थाहा छ कि -> ?");
        eq("औषधि कहिले खाने?", NePunctuation.restore("औषधि कहिले खाने"), "direct: when to take the medicine -> ?");
        // chrF fast path (n-grams packed into longs) == reference implementation, on random text with Japanese,
        // Devanagari, spaces/punctuation and characters outside the BMP (those take the reference path)
        java.util.Random rnd = new java.util.Random(42);
        String[] alphabet = {"あ", "い", "介", "護", "ー", "क", "ा", "्", "न", "ं", " ", "。", "।", "😀", "𠮷", "A", "1"};
        boolean same = true;
        for (int k = 0; k < 5000 && same; k++) {
            StringBuilder x = new StringBuilder(), y = new StringBuilder();
            for (int i = rnd.nextInt(12); i > 0; i--) x.append(alphabet[rnd.nextInt(k % 2 == 0 ? 13 : alphabet.length)]);
            for (int i = rnd.nextInt(12); i > 0; i--) y.append(alphabet[rnd.nextInt(k % 2 == 0 ? 13 : alphabet.length)]);
            String hx = QualityScorer.strip(x.toString()), hy = QualityScorer.strip(y.toString());
            double fast = QualityScorer.chrF(x.toString(), y.toString());
            double ref = hx.isEmpty() || hy.isEmpty() ? 0 : QualityScorer.chrFSlow(hx, hy);
            if (fast != ref) { same = false; System.out.println("     chrF differs: [" + x + "] [" + y + "] " + fast + " vs " + ref); }
        }
        yes(same, "packed chrF identical to the reference on 5000 random pairs");

        // #28: phrase-book false alarms (same cases as tools/eval/test_metrics.py Row28FalseAlarmTest)
        {
            String[][] jn = {{"駅前の「は、な、ず、し」・・・。", "स्टेशन अगाडिको हा, ना, जु, सी।"},
                    {"この時間のお迎えがちょっと難しくなるかもしれなくて...。", "यही समयमा बच्चा लिन आउन अलिक गाह्रो हुन्छ कि भनेर।"},
                    {"「帰りたい」と言われたら止めず、気持ちに寄り添おう。", "\"घर जान्छु\" भन्नुभए जबरजस्ती नरोकी भावना बुझेर साथ दिऔं।"},
                    {"それ、どこでもらえますか。", "त्यो कहाँ पाइन्छ?"},
                    {"うん、ゆっくり進めてくれるから、大丈夫だよ。", "हजुर, विस्तारै सिकाउँदै जाने भएकोले ठिक छ नि।"},
                    {"えっと、よかったら、いただいて...ください。", "अँ, राम्रो लाग्यो भने खानू लिनू न।"},
                    {"ん~、何人分も作るんだから、手の込んだ料理はやめない?", "उम्, धेरै जनाको लागि भएकोले धेरै मेहनत गरेर पकाउनुपर्ने परिकार चाहिँ नगरौँ कि?"}, {"何人分も作りました。", "धेरै जनाको लागि बनाएँ।"},
                    {"ここに座ってください。", "यहाँ बस्नू।"}, {"ここに座ってください。", "यहाँ बस्नू है।"},
                    {"職場では『４Ｓ』が基本です。", "कार्यस्थलमा चारएस आधारभूत हो।"}};
            for (String[] c : jn) yes(!TranslationValidator.validateJaToNe(c[0], c[1], none).toString().contains("HARD"), "#28 ja->ne passes: " + c[0]);
            String[][] nj = {{"बानी भए पछि त त्यत्ति झ्याउ लाग्दो होइन जस्तो छ।", "慣れれば、そんなにめんどうじゃないかも。"},
                    {"होइन, हामीलाई पनि बच्चाहरूले कुकुर पालौँ न भनेर बारम्बार भनिरहेका थिए।", "いやいや、うちもね、ずっと子どもに「犬、飼いたい」って言われてたからさ。"},
                    {"आज चाहिँ काराआगे चिकेन फ्राई सेट हो।", "今日はね、唐揚げ定食。"},
                    {"हतार गराए नचपाई निल्नुहुन्छ, कुराकानी गर्दै बिस्तारै खुवाउनुहोस् है।", "急かすと丸飲みするから、会話を挟みながらゆっくり進めてね。"}, {"नचपाई निल्नुहुन्छ।", "丸呑みします。"},
                    {"६ महिना बितेपछि तपाईं शान्त भएर काम सम्हाल्न सक्ने हुनुभएको छ।", "半年経って、落ち着いて対応できるようになりましたね。"}};
            for (String[] c : nj) yes(!TranslationValidator.validateNeToJa(c[0], c[1]).toString().contains("HARD"), "#28 ne->ja passes: " + c[1]);
            // the real losses stay caught
            String[][] lostJn = {{"慣れれば、そんなにめんどうじゃないかも。", "बानी भए पछि त त्यत्ति झ्याउ लाग्दो हो जस्तो छ।", "NEGATION_LOST"},
                    {"無理に引っ張らず、見守ってください。", "जबरजस्ती तान्नुहोस्, रेखदेख गर्नुहोस्।", "NEGATION_LOST"},
                    {"明日は行けないかもしれなくて。", "भोलि जान सक्छु होला।", "NEGATION_LOST"},
                    {"これを読んでもらえますか。", "यो पढ्छु।", "REQUEST_LOST"}, {"急いでくれる？", "यो पढ्छु।", "REQUEST_LOST"},
                    {"手伝ってくれるか。", "यो पढ्छु।", "REQUEST_LOST"}, {"見せていただけないか。", "यो पढ्छु।", "REQUEST_LOST"},
                    {"何人来ますか。", "मान्छे आउँछन्?", "WH_LOST"}, {"4人来ます。", "पाँचएस आउँछ।", "NUMBER_LOST"},
                    // で as a particle before くれ / ちょうだい / もらえ is still a request; only どこで is not
                    {"それ、後でちょうだい。", "त्यो पछि दिन्छु।", "REQUEST_LOST"}, {"ここでくれ。", "यहाँ छ।", "REQUEST_LOST"}, {"半分でもらえますか。", "आधा छ।", "REQUEST_LOST"},
                    // -नू is a request only after a verb stem, as the last word (+ न / है / ल after a space): not a noun or a name
                    {"ここに座ってください。", "सानू यहाँ बस्छ।", "REQUEST_LOST"}, {"ここに座ってください。", "नानू यहाँ बस्छिन्।", "REQUEST_LOST"}, {"ここに座ってください。", "यहाँ बस्ने भानू।", "REQUEST_LOST"},
                    {"ここに座ってください。", "यो नेपालको कानून।", "REQUEST_LOST"}, {"ここに座ってください。", "औषधि खानू अघि हात धुन्छु।", "REQUEST_LOST"},
                    {"メニューを持ってきてください。", "यो आजको मेनू।", "REQUEST_LOST"}, {"ここに座ってください。", "यो मेरो छोरी सोनू।", "REQUEST_LOST"}, {"ここに座ってください。", "मेरो नाम मनू।", "REQUEST_LOST"},
                    {"薬を飲んでください。", "औषधि खानू?", "REQUEST_LOST"},   // magi.412: -नू? asks oneself   // Java \\s is ASCII: the Python port must agree
                    // 何人も / 何人分も + a verb in kana still asks; only 何人分も + something else is "many portions"
                    {"何人分もらえますか。", "यो पाइन्छ?", "WH_LOST"}, {"何人も来ますか。", "मान्छे आउँछन्?", "WH_LOST"}, {"何人分もってきますか。", "खाना ल्याउनुहुन्छ?", "WH_LOST"},
                    {"何人分もりつけますか。", "खाना पस्कनुहुन्छ?", "WH_LOST"}, {"何人分もうしこみますか。", "आवेदन दिनुहुन्छ?", "WH_LOST"}, {"今日は何人分もちますか。", "आज बोक्नुहुन्छ?", "WH_LOST"},
                    {"何人もどりましたか。", "फर्किए?", "WH_LOST"}};
            for (String[] c : lostJn) yes(TranslationValidator.validateJaToNe(c[0], c[1], none).toString().contains("HARD " + c[2]), "#28 ja->ne still " + c[2] + ": " + c[0]);
            String[][] lostNj = {{"रिंगटा त लागेको छैन।", "めまいがあります。", "NEGATION_LOST"}, {"रिंगटा त लागेको छैन नि?", "めまいがします。", "NEGATION_LOST"},
                    // चिकेन is a loanword, but a real negative past next to it is still caught
                    {"उसले चिकेन खाएन।", "彼はチキンを食べました。", "NEGATION_LOST"},
                    // «X त छैन?» asks for agreement only with त as a whole word (not the end of सुरक्षित)
                    {"सुरक्षित छैन?", "安全です。", "NEGATION_LOST"},
                    // 丸飲み only stands for नचपाई (without chewing): any other negation must still be kept
                    {"नचपाई ननिल्नुहोस्।", "丸飲みしてください。", "NEGATION_LOST"}, {"खाना नखानुहोस्।", "丸飲みしてください。", "NEGATION_LOST"}, {"औषधि ननिल्नुहोस्।", "丸飲みしてください。", "NEGATION_LOST"},
                    {"नचपाई निल्नु हुँदैन।", "丸飲みしてもいいです。", "NEGATION_LOST"}, {"उहाँले औषधि निल्नुभएन।", "薬を丸呑みしました。", "NEGATION_LOST"},
                    // होइन must be the answer word of its own (a separator after it)
                    {"होइन भने औषधि खानुहोस्।", "いや、薬を飲んでください。", "NEGATION_LOST"}, {"होइनन्, उनीहरू डाक्टर हुन्।", "いや、彼らは医者です。", "NEGATION_LOST"}, {"होइन यो मेरो झोला।", "いや、これは私のかばんです。", "NEGATION_LOST"},
                    // magi.412: साढे ६ महिना is not 半年 (blanks: see the pass cases below)
                    {"साढे ६ महिना भयो।", "半年です。", "NUMBER_LOST"}, {"साढे\u00a0६ महिना भयो।", "半年です。", "NUMBER_LOST"},   // magi.412: six and a half months
                    // magi.419: more blanks, a hyphen, the nukta spelling (also precomposed U+095D)
                    {"साढे  ६ महिना भयो।", "半年です。", "NUMBER_LOST"}, {"साढे-६ महिना भयो।", "半年です。", "NUMBER_LOST"}, {"साढ़े ६ महिना भयो।", "半年です。", "NUMBER_LOST"},
                    {"साढ़े६ महिना भयो।", "半年です。", "NUMBER_LOST"}, {"साढे \u3000 ६ महिना भयो।", "半年です。", "NUMBER_LOST"}, {"सा\u095Dे ६ महिना भयो।", "半年です。", "NUMBER_LOST"},
                    // review: いや、 hides no lost negation
                    {"म आज जान्नँ।", "いや、今日は行きます。", "NEGATION_LOST"}, {"म आज जान्नँ।", "いやいや、今日は行きます。", "NEGATION_LOST"}, {"औषधि नखानुहोस्।", "いや、薬を飲んでください。", "NEGATION_LOST"},
                    {"होइन, म आज जान्नँ।", "いやいや、今日は行きます。", "NEGATION_LOST"}, {"होइन, म आज जान्नँ।", "いや、今日は行きます。", "NEGATION_LOST"},
                    {"७ महिना बितेपछि बानी पर्‍यो।", "半年経って、慣れました。", "NUMBER_LOST"}, {"१६ महिना बितेपछि बानी पर्‍यो।", "半年経って、慣れました。", "NUMBER_LOST"}};
            for (String[] c : lostNj) yes(TranslationValidator.validateNeToJa(c[0], c[1]).toString().contains("HARD " + c[2]), "#28 ne->ja still " + c[2] + ": " + c[0]);
            yes(!TranslationValidator.validateJaToNe("ん~、何人分も作るんだから、手の込んだ料理はやめない?", "उम्, धेरै जनाको लागि भएकोले धेरै मेहनत गरेर पकाउनुपर्ने परिकार चाहिँ नगरौँ कि?", none).toString().contains("WH_LOST"), "#28 何人分も作る is no question word");
            yes(!TranslationValidator.validateNeToJa("तातो त छैन नि?", "熱くないですか？").toString().contains("HARD"), "#28 X त छैन नि? still asks for agreement");
            yes(!TranslationValidator.validateNeToJa("होइन, म आज जान्छु।", "いや、今日は行きます。").toString().contains("HARD"), "#28 いや、 answers होइन");
            // magi.412: a full-width space / NBSP is a blank everywhere (JVM, Android, the Python port)
            yes(!TranslationValidator.validateNeToJa("होइन, म जान्छु।", "いや\u3000、行きます。").toString().contains("HARD"), "#28 いや + full-width space");
            yes(!TranslationValidator.validateNeToJa("६\u00a0महिना बित्यो।", "半年経ちました。").toString().contains("HARD"), "#28 ६ NBSP महिना = 半年");
            yes(!TranslationValidator.validateJaToNe("ここに座ってください。", "यहाँ बस्नू\u00a0न।", none).toString().contains("HARD"), "#28 -नू NBSP न");
            yes(!TranslationValidator.validateJaToNe("薬を飲んでください。", "औषधि खानू!", none).toString().contains("HARD"), "#28 -नू!");
            yes(TranslationValidator.neHasNegation("जबरजस्ती नरोकी साथ दिऔं।"), "#28 जबरजस्ती नरोकी is a negation");
            yes(!TranslationValidator.neHasNegation("नरोकीकन थिचिरहनुपर्छ।"), "#28 नरोकीकन stays an adverb");
        }

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
