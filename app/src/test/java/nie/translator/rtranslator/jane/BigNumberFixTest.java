package nie.translator.rtranslator.jane;

public class BigNumberFixTest {
    private static int failed = 0;
    private static void eq(String got, String want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failed++;
    }
    public static void main(String[] a) {
        eq(BigNumberFix.ne("売り上げは8億5000万です。", "बिक्री ८५००००००००० छ।"), "बिक्री ८५ करोड छ।", "magi.419 12-21 16:41:44");
        eq(BigNumberFix.ne("売り上げは850000000です。", "बिक्री 85000000000 छ।"), "बिक्री 85 करोड छ।", "digits already, ASCII");
        eq(BigNumberFix.ne("人口は50万人です。", "जनसंख्या ५० लाख छ।"), "जनसंख्या ५ लाख छ।", "50万 written 50 लाख");
        eq(BigNumberFix.ne("費用は4万5千円です。", "खर्च ४,५०० येन हो।"), null, "a small wrong number is left to the review mark");
        eq(BigNumberFix.ne("費用は4万5千円です。", "खर्च ४,५०,००० येन हो।"), "खर्च ४५ हजार येन हो।", "45000 written 450000");
        eq(BigNumberFix.ne("123456人が来ました。", "१२३४५६० जना आए।"), "१२३,४५६ जना आए।", "not a round value: grouped digits");
        eq(BigNumberFix.ne("売り上げは8億5000万です。", "बिक्री ८५ करोड छ।"), null, "right already");
        eq(BigNumberFix.ne("売り上げは8億5000万です。", "बिक्री ८५०,०००,००० छ।"), null, "right in digits");
        eq(BigNumberFix.ne("8億5000万と3億です。", "८५००००००००० र ३०००००००००"), null, "two lost: not changed");
        eq(BigNumberFix.ne("8億5000万です。", "८५००००००००० वा ९०००००००"), null, "two unknown large numbers: not changed");
        eq(BigNumberFix.ne("8億5000万です。", "धेरै छ।"), null, "no number in the translation");
        eq(BigNumberFix.ne("3人来ました。", "३ जना आए।"), null, "small numbers only");
        eq(BigNumberFix.ne("2026年に8億5000万になりました。", "२०२६ मा ८५००००००००० भयो।"), "२०२६ मा ८५ करोड भयो।", "year kept");
        if (failed > 0) { System.out.println(failed + " FAILED"); System.exit(1); }
        System.out.println("ALL OK");
    }
}
