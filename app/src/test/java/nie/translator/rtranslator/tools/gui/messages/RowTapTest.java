package nie.translator.rtranslator.tools.gui.messages;

public class RowTapTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        yes(RowTap.opens(true, true, "こんにちは", 0, 1000), "a finished row with text opens on one tap");
        yes(!RowTap.opens(false, true, "こんにちは", 0, 1000), "the listening row does not open");
        yes(!RowTap.opens(true, false, "こんに", 0, 1000), "a row still being written does not open");
        yes(!RowTap.opens(true, true, "", 0, 1000) && !RowTap.opens(true, true, null, 0, 1000) && !RowTap.opens(true, true, "  ", 0, 1000), "no text: nothing to show");
        yes(!RowTap.opens(true, true, "…", 0, 1000) && !RowTap.opens(true, true, "...", 0, 1000) && !RowTap.opens(true, true, " … ", 0, 1000), "only the waiting dots: nothing to show");
        yes(RowTap.opens(true, true, "はい…", 0, 1000), "text that ends in dots opens");
        yes(!RowTap.opens(true, true, "はい", 1000, 1000 + RowTap.GUARD_MS - 1), "a second tap right after an opening is ignored");
        yes(RowTap.opens(true, true, "はい", 1000, 1000 + RowTap.GUARD_MS), "a later tap opens again");
        yes(RowTap.opens(true, true, "はい", 5000, 100), "a clock that went back does not lock the rows");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
