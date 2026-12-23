package nie.translator.rtranslator.voice_translation.neural_networks.voice;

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
        eq("vi->ja number", NanoViCheck.checkViToJa("Tôi 85 tuổi.", "私は85歳です。"), true);
        eq("vi->ja number lost", NanoViCheck.checkViToJa("Tôi 85 tuổi.", "私は高齢です。"), false);
        eq("vi->ja latin word", NanoViCheck.checkViToJa("Tôi dùng iPhone.", "私はiPhoneを使います。"), true);
        eq("clean", NanoViCheck.clean("Tiếng Việt: \"Xin chào\"\nnote").equals("Xin chào") ? "ok" : "x", true);
        if (fails > 0) { System.out.println(fails + " FAILED"); System.exit(1); }
        System.out.println("NanoViCheckTest: ALL PASSED");
    }
}
