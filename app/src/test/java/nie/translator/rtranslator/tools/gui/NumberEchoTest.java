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
        eq(null, NumberEcho.line("おはようございます", "शुभ प्रभात"));
        eq("🔢 3 → 3", NumberEcho.line("३ बजे आउँछु", "3時に来ます"));
        eq("🔢 10:30 → 10:30", NumberEcho.line("１０：３０に", "10:30 मा"));
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
