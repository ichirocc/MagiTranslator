package nie.translator.rtranslator.tools.gui;

public class FontScaleTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        yes(FontScale.parse(null) == 1.0f && FontScale.parse("") == 1.0f && FontScale.parse("abc") == 1.0f, "missing or bad value: standard size");
        yes(FontScale.parse("1.3") == 1.3f && FontScale.parse(" 1.5 ") == 1.5f, "chosen factor");
        yes(FontScale.parse("0.5") == 1.0f && FontScale.parse("NaN") == 1.0f, "never smaller than standard");
        yes(FontScale.parse("9") == FontScale.MAX, "capped");
        boolean all = true;
        for (String v : FontScale.VALUES) all &= FontScale.parse(v) >= 1.0f;
        yes(all, "every listed value parses");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
