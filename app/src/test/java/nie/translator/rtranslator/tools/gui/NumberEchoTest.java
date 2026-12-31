package nie.translator.rtranslator.tools.gui;

public class NumberEchoTest {
    static int failed = 0;
    static void eq(String want, String got) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL want " + want + "\n     got  ") + got);
        if (!ok) failed++;
    }
    public static void main(String[] a) {
        eq("🔢 9時 1錠 → 9 1", NumberEcho.line("午前9時に1錠飲んでください", "बिहान ९ बजे १ चक्की खानुहोस्"));
        eq("🔢 808号室 → ?", NumberEcho.line("部屋番号は808号室です", "कोठा नम्बर हो"));
        eq("🔢 1 → 1", NumberEcho.line("1ケアごとに手袋を替えて", "प्रत्येक हेरचाहपछि पञ्जा फेर्नुहोस्"));
        eq("🔢 1年 → 1", NumberEcho.line("今年も1年間ありがとう", "यो वर्षभरि सहयोग गर्नुभएकोमा धन्यवाद"));
        eq("🔢 3日 → ?", NumberEcho.line("3日ごとに", "प्रत्येक दिन"));
        eq(null, NumberEcho.line("おはようございます", "शुभ प्रभात"));
        eq("🔢 9時 2錠 → 2 9", NumberEcho.line("9時に2錠飲んでください", "Uống hai viên lúc 9 giờ"));
        eq("🔢 15分 → 15", NumberEcho.line("15分後に来ます", "15 phút nữa tôi đến"));
        eq("🔢 1回 → 1", NumberEcho.line("1回だけです", "Chỉ một lần thôi"));
        eq("🔢 12分 → 12", NumberEcho.line("12分です", "mười hai phút"));
        eq("🔢 3人 → 3", NumberEcho.line("3人です", "Ba người ạ, một người nói một lần nữa"));
        eq("🔢 5年 → ?", NumberEcho.line("5年です", "Năm nay bà khỏe"));
        eq("🔢 3 → 3", NumberEcho.line("३ बजे आउँछु", "3時に来ます"));
        eq("🔢 10:30 → 10:30", NumberEcho.line("１０：３０に", "10:30 मा"));
        eq("🔢 2 → 2", NumberEcho.line("パッドは2枚重ねないで", "प्याड दुईवटा नखप्ट्याउनुहोस्"));
        eq("🔢 2階 → 2", NumberEcho.line("2階廊下で", "दोस्रो तलाको करिडोरमा"));
        eq("🔢 3 → 3時", NumberEcho.line("३ बजे आउँछु", "三時に来ます").replace("→ 3", "→ 3時"));
        eq("🔢 12 → 12", NumberEcho.line("१२ बजे", "十二時です"));
        eq("🔢 1 → ?", NumberEcho.line("1 छ", "एकदम राम्रो छ"));
        eq("🔢 38.2度 → 38.2", NumberEcho.line("熱が38度2分あります。", "उहाँलाई ३८.२ डिग्री ज्वरो छ।"));
        eq("🔢 8割 7割 → 80 70", NumberEcho.line("主食8割・おかず7割です。", "भात ८० प्रतिशत र तरकारी ७० प्रतिशत"));
        // magi.214: kanji numbers in the original, Nepali number words to 50, 十分 is "enough"
        eq("🔢 3時 2錠 → 3 2", NumberEcho.line("三時に二錠飲んでください", "तीन बजे दुई चक्की खानुहोस्"));
        eq("🔢 12時 → 12", NumberEcho.line("12時に来てください", "बाह्र बजे आउनुहोस्"));
        eq(null, NumberEcho.line("十分に休んでください", "राम्ररी आराम गर्नुहोस्"));
        // a number word right before the danda is a word too (the danda is no letter)
        eq("🔢 2錠 → 2", NumberEcho.line("薬は2錠です。", "औषधि दुई।"));
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
