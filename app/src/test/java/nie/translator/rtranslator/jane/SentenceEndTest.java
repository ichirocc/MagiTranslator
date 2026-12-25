package nie.translator.rtranslator.jane;

/** Plain main: SentenceEnd says "over" only at a sentence end. "/" marks where the speaker may pause in the sentence. */
public class SentenceEndTest {
    static int failures = 0;

    static void check(String text, String lang, boolean expected) {
        boolean got = SentenceEnd.complete(text, lang);
        if (got != expected) { failures++; System.out.println("FAIL " + lang + " [" + text + "] expected " + expected); }
    }

    /** over at its end (with and without a mark), at none of its pauses, even when the recognizer writes a full stop there */
    static void sentence(String lang, String marked) {
        String[] parts = marked.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            sb.append(parts[i]);
            boolean last = i == parts.length - 1;
            check(sb.toString().trim(), lang, last);
            if (lang.equals("ja")) { check(sb + "。", lang, last); check(sb + "、", lang, last); }
        }
    }

    static void open(String lang, String... texts) { for (String t : texts) check(t, lang, false); }

    public static void main(String[] args) {
        // the word that turns the sentence round comes last
        for (String s : new String[]{
                "この薬は/食前に/飲んで/はいけません", "右足には/体重を/かけないでください", "まだ/起き上がら/ないでくださいね", "今日は/お風呂に/入りません",
                "ひとりで/トイレに/行かないでください", "昨日の夜は/あまり/眠れませんでした", "熱は/ありませんか", "ご飯は/もう/食べましたか",
                "痛いところは/ないですか", "先生には/まだ/話していません", "田中さんは/薬を/飲んでいませんでした", "点滴の管を/引っぱらないでください",
                "明日は/来られないと/思います", "水分は/一日に/1500ミリまでです", "血圧は/140の/90でした", "佐藤さんを/車椅子に/移してください",
                "窓を/閉めても/いいですか", "食堂まで/一緒に/行きましょう", "痛いので/少し/休みたいです", "足が/痛いんですけど/湿布を/もらえますか",
                "ご家族が/来たら/教えてください", "食べ終わって/から/歯を/磨きましょうね", "それは/私の/眼鏡ですよ", "もう/飲んだよ", "今日は/行かないよ",
                "そこを/触らないでね", "起きても/いいのかな", "ナースコールを/押してくださいね", "手すりに/つかまってくださいよ", "足元が/ぬれていますね"}) sentence("ja", s);
        open("ja", "", "。", "はい", "ええと", "えっと、", "うん", "あの", "飲みますけど", "痛いですが", "熱があるので", "食べて", "起きたら", "田中さん", "ロキソニン", "ロキソニン。",
                "120", "38度5分", "食後の薬", "今日のお昼", "行った", "昨日食べた", "飲まない", "大丈夫", "それは", "そうですね", "えーとですね", "昨日はですね", "すみません", "すみません。",
                "ますます", "静かな", "です", "ますか", "飲みますから", "飲みますし", "お茶とか");
        check("おはよう", "ja", true); check("ありがとう。", "ja", true); check("こんにちは！", "ja", true);
        check(" 飲んで ください ", "ja", true);

        for (String s : new String[]{"यो औषधि/खाना अघि/नखानुहोस्।", "एक्लै/नउठ्नुहोस्", "तपाईंलाई/कहाँ/दुख्नुहुन्छ?", "बुवा/हिजो राति/लड्नुभयो", "पानी/धेरै/पिउनुपर्छ",
                "बिस्तारै/हिँड्नुहोस् है", "उहाँले/खाना/खानुभएन"}) sentence("ne", s.replace("/", "/ "));
        open("ne", "", "हजुर", "मलाई", "दुखेको छ", "ज्वरो छ भने", "औषधि खाएँ", "म खान्छु", "भयो", "है", "खानुहोस् र", "पानी");

        for (String s : new String[]{"Bác/uống thuốc/chưa ạ?", "Bác/có/đau chỗ nào/không?", "Đừng/đứng dậy/một mình nhé.", "Tôi/ngồi đây/được không?", "Cụ/đã/ăn cơm/chưa?",
                "Không sao/đâu"}) sentence("vi", s.replace("/", "/ "));
        open("vi", "", "Dạ", "Vâng", "Tôi không", "Tôi chưa", "Bác vẫn chưa", "Tôi đã hỏi nhưng vẫn chưa", "Hôm nay cụ có sốt nhưng không", "Đau quá", "có không", "uống thuốc", "Bồ Đào Nha", "nhé");

        check("飲んでください", "en", false); check(null, "ja", false); check("飲んでください", null, false);
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
