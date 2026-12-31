package nie.translator.rtranslator.voice_translation.neural_networks.translation;

/** plain-Java test (CI: javac + java), magi.163 */
public class NanoViCheckTest {
    static int fails = 0;
    static void eq(String what, String got, boolean ok) {
        boolean pass = ok == got.equals("ok");
        if (!pass) { fails++; System.out.println("FAIL " + what + ": " + got); }
    }
    public static void main(String[] a) {
        eq("ja->vi ok", NanoViCheck.checkJaToVi("3時に来てください。", "Hãy đến lúc 3 giờ."), true);
        eq("ja->vi number lost", NanoViCheck.checkJaToVi("3時に来てください。", "Hãy đến lúc ba giờ."), false);
        //magi.438: 1 + counter + ずつ is "one by one", not a number
        eq("numbers 1文ずつ", NanoViCheck.numbers("次の文を1文ずつ入れてください。", "Hãy nhập từng câu một."), true);
        eq("numbers 1つずつ", NanoViCheck.numbers("1つずつ取ってください。", "Hãy lấy từng cái một."), true);
        eq("numbers 1人ずつ", NanoViCheck.numbers("1人ずつ入ってください。", "Từng người một vào nhé."), true);
        eq("numbers 10文ずつ still checked", NanoViCheck.numbers("10文ずつ入れて。", "Nhập mỗi lần mười câu."), false);
        eq("numbers 1時 still checked", NanoViCheck.numbers("1時に来て。", "Đến lúc một giờ."), false);
        eq("numbers 1分間に", NanoViCheck.numbers("脈拍は1分間に64回です。", "Mạch đập là 64 lần mỗi phút."), true);
        eq("numbers 1日3回", NanoViCheck.numbers("5ミリグラムの薬を1日3回飲ませてください。", "Hãy cho uống 5 miligam thuốc 3 lần một ngày."), true);
        eq("numbers 1滴", NanoViCheck.numbers("目薬を1滴さしてください。", "Hãy nhỏ một giọt thuốc nhỏ mắt vào."), true);
        eq("numbers 1回1滴", NanoViCheck.numbers("目薬は1回1滴、両目にさしてください。", "Hãy nhỏ một giọt thuốc nhỏ mắt vào cả hai mắt."), true);
        eq("numbers 1回1滴, the drop lost", NanoViCheck.numbers("目薬は1回1滴、両目にさしてください。", "Hãy nhỏ thuốc vào cả hai mắt."), false);
        eq("numbers 1回2錠, the times lost", NanoViCheck.numbers("1回2錠飲んでください。", "Hãy uống 2 viên."), false);
        eq("numbers 1日1回1錠, the day lost", NanoViCheck.numbers("1日1回1錠飲んでください。", "Hãy uống một viên."), false);
        eq("numbers 1回10滴", NanoViCheck.numbers("1回10滴です。", "Mười giọt."), false);
        eq("numbers 1錠 lost", NanoViCheck.numbers("薬を1錠飲んでください。", "Hãy uống thuốc."), false);
        eq("numbers 1錠 as a drop", NanoViCheck.numbers("薬を1錠飲んでください。", "Hãy uống một giọt."), false);
        eq("numbers 1日1回, the times lost", NanoViCheck.numbers("1日1回飲んでください。", "Hãy uống mỗi ngày."), false);
        eq("numbers 1日目", NanoViCheck.numbers("1日目に来ます。", "Tôi đến mỗi ngày."), false);
        eq("numbers 21個ずつ still checked", NanoViCheck.numbers("21個ずつ配る。", "Phát mỗi người hai mươi mốt cái."), false);
        eq("ja->vi fullwidth digit", NanoViCheck.checkJaToVi("３時に来てください。", "Hãy đến lúc 3 giờ."), true);
        eq("ja->vi negation ok", NanoViCheck.checkJaToVi("薬を飲まないでください。", "Đừng uống thuốc."), true);
        eq("ja->vi negation lost", NanoViCheck.checkJaToVi("薬を飲まないでください。", "Hãy uống thuốc."), false);
        eq("ja->vi しかない not negation (magi.291)", NanoViCheck.checkJaToVi("パワーを使うしかないね。", "Phải dùng sức thôi."), true);
        eq("ja->vi かもしれない not negation", NanoViCheck.checkJaToVi("雨が降るかもしれません。", "Có thể trời sẽ mưa."), true);
        eq("ja->vi real negation still checked", NanoViCheck.checkJaToVi("しかないと言わないでください。", "Hãy nói."), false);
        eq("ja->vi 少ない not negation", NanoViCheck.checkJaToVi("水が少ないです。", "Nước ít."), true);
        eq("ja->vi kana left", NanoViCheck.checkJaToVi("おむつを交換しましょう。", "Hãy thay おむつ."), false);
        eq("ja->vi copied", NanoViCheck.checkJaToVi("はい", "はい"), false);
        eq("ja->vi brackets", NanoViCheck.checkJaToVi("はい。", "Vâng (lời đáp lịch sự)."), false);
        eq("ja->vi other script", NanoViCheck.checkJaToVi("はい。", "Да."), false);
        eq("vi->ja ok", NanoViCheck.checkViToJa("Tôi đau bụng.", "お腹が痛いです。"), true);
        eq("vi->ja vi left", NanoViCheck.checkViToJa("Tôi đau bụng.", "Tôi đau お腹。"), false);
        eq("vi->ja question không", NanoViCheck.checkViToJa("Bạn có đói không?", "お腹が空いていますか？"), true);
        eq("vi->ja negation ok", NanoViCheck.checkViToJa("Tôi chưa ăn.", "まだ食べていません。"), true);
        eq("vi->ja negation lost", NanoViCheck.checkViToJa("Đừng đi.", "行ってください。"), false);
        eq("vi->ja không ... đâu lost", NanoViCheck.checkViToJa("Tôi không quên đâu.", "忘れていました。"), false);
        eq("vi->ja không ... đâu kept", NanoViCheck.checkViToJa("Tôi không quên đâu.", "忘れていませんよ。"), true);
        eq("vi->ja không sao đâu", NanoViCheck.checkViToJa("Không sao đâu.", "大丈夫ですよ。"), true);
        eq("vi->ja không có gì đâu", NanoViCheck.checkViToJa("Không có gì đâu.", "どういたしまして。"), true);
        eq("vi->ja a question with đâu", NanoViCheck.checkViToJa("Bà có đau ở đâu không?", "どこか痛みますか？"), true);
        eq("vi->ja 万", NanoViCheck.checkViToJa("Lương 1500000 yên.", "給料は150万円です。"), true);
        eq("vi->ja 万, another number", NanoViCheck.checkViToJa("Lương 1500000 yên.", "給料は15万円です。"), false);
        eq("ja->vi grouped digits", NanoViCheck.checkJaToVi("家賃は32500円です。", "Tiền nhà là 32.500 yên."), true);
        eq("ja->vi grouped, another number", NanoViCheck.checkJaToVi("家賃は32500円です。", "Tiền nhà là 3.250 yên."), false);
        eq("vi->ja number", NanoViCheck.checkViToJa("Tôi 85 tuổi.", "私は85歳です。"), true);
        eq("vi->ja number lost", NanoViCheck.checkViToJa("Tôi 85 tuổi.", "私は高齢です。"), false);
        eq("vi->ja latin word", NanoViCheck.checkViToJa("Tôi dùng iPhone.", "私はiPhoneを使います。"), true);
        // the long vowel mark is a Japanese letter
        eq("vi->ja ー", NanoViCheck.checkViToJa("Tôi tắm rồi.", "シャワーを浴びました。"), true);
        eq("vi->ja ー twice", NanoViCheck.checkViToJa("Hãy lấy khăn và ly.", "タオルとコーヒーカップを取ってください。"), true);
        eq("vi->ja ー with Vietnamese left", NanoViCheck.checkViToJa("Hãy bật máy sưởi.", "ヒーターをbậtしてください。"), false);
        eq("ja->vi ー left", NanoViCheck.checkJaToVi("タオルをください。", "Cho tôi タオル."), false);
        // the same words again and again, more often than the source
        eq("vi->ja loop", NanoViCheck.checkViToJa("Dương tốt lắm, tôi rất thích anh ấy.", "ズオンは良い、ズオンは良い、ズオンは良い、ズオンは良い、"), false);
        eq("vi->ja loop in the source too", NanoViCheck.checkViToJa("Đau quá, đau quá, đau quá!", "痛いです、痛いです、痛いです！"), true);
        eq("vi->ja said twice", NanoViCheck.checkViToJa("Cảm ơn nhiều lắm.", "ありがとう、ありがとう。"), true);
        eq("vi->ja どんどん", NanoViCheck.checkViToJa("Ăn nhiều vào nhé.", "どんどん食べてくださいね。"), true);
        eq("vi->ja zeros", NanoViCheck.checkViToJa("Nước này có 1000000000 người.", "この国には1000000000人います。"), true);
        eq("ja->vi loop", NanoViCheck.checkJaToVi("少し休みましょう。", "Nghỉ một chút, nghỉ một chút, nghỉ một chút."), false);
        eq("ja->vi loop in the source too", NanoViCheck.checkJaToVi("はい、はい、はい。", "Vâng, vâng, vâng."), true);
        eq("ja->vi laugh", NanoViCheck.checkJaToVi("はははは、面白いね。", "Ha ha ha ha, thú vị nhỉ."), true);
        eq("clean", NanoViCheck.clean("Tiếng Việt: \"Xin chào\"\nnote").equals("Xin chào") ? "ok" : "x", true);
        // setting viBothDoubtful: Nano's rejected answer and PLaMo's share no kanji or katakana
        eq("doubtful: two sentences", NanoViCheck.bothDoubtful("昨日は雨が降りました。", "新聞を読む人はいません") ? "ok" : "x", true);
        eq("doubtful: same sentence, negation apart", NanoViCheck.bothDoubtful("薬を飲みました。", "薬はまだ飲んでいません。") ? "ok" : "x", false);
        eq("doubtful: too short to tell", NanoViCheck.bothDoubtful("はい。", "大丈夫です。") ? "ok" : "x", false);
        eq("doubtful: no Nano answer", NanoViCheck.bothDoubtful(null, "新聞を読む人はいません") ? "ok" : "x", false);
        eq("doubtful: katakana kept", NanoViCheck.bothDoubtful("トイレに行きたいです。", "トイレはどこですか。") ? "ok" : "x", false);
        if (fails > 0) { System.out.println(fails + " FAILED"); System.exit(1); }
        System.out.println("NanoViCheckTest: ALL PASSED");
    }
}
