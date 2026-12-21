package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: magi.399 counting aloud written in Nepali digits without PLaMo */
public class CountingNumbersTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        eq(CountingNumbers.toNe("十五、十六十七十八。"), "१५, १६, १७, १८।", "12-19 13:19:03");
        eq(CountingNumbers.toNe("九十十一十二。"), "९, १०, ११, १२।", "12-19 13:18:53 (not ९०)");
        eq(CountingNumbers.toNe("一、二、三、三十五、八十、九十。"), "१, २, ३, ३५, ८०, ९०।", "magi.419 12-21 16:41:37 (not ९, १०)");
        eq(CountingNumbers.toNe("八、九十。"), "८, ९, १०।", "split kept when it continues the count");
        eq(CountingNumbers.toNe("二十、三十、四十。"), "२०, ३०, ४०।", "tens stay whole");
        eq(CountingNumbers.toVi("八十、九十。"), "80, 90.", "magi.419, Vietnamese side");
        eq(CountingNumbers.toNe("二十五。二十六。"), "२५, २६।", "12-19 13:19:17 (nothing added)");
        eq(CountingNumbers.toNe("三十五四十九。"), "३५, ४९।", "two numbers");
        eq(CountingNumbers.toNe("十九二十二十一二十三。"), "१९, २०, २१, २३।", "12-19 13:19:13");
        eq(CountingNumbers.toNe("十二。"), "१२।", "one number");
        eq(CountingNumbers.toNe("一、二、三、三十五、八十、九十。"), "१, २, ३, ३५, ८०, ९०।", "magi.421 BUG-03 九十 after 八十 is 90");
        eq(CountingNumbers.toNe("七、八九十。"), "७, ८, ९, १०।", "magi.421 八九十 after 7");
        eq(CountingNumbers.toNe("八、九十。"), "८, ९, १०।", "magi.421 九十 after 8");
        eq(CountingNumbers.toNe("一二三。"), "१, २, ३।", "one two three");
        eq(CountingNumbers.toNe("はい二十六で終わりました。"), null, "a sentence: PLaMo");
        eq(CountingNumbers.toNe("一緒に。"), null, "a word");
        eq(CountingNumbers.toNe("。"), null, "punctuation only");
        eq(CountingNumbers.followNe("に。", 1), "२।", "magi.403 に after 1");
        eq(CountingNumbers.followNe("さん。", 2), "३।", "さん after 2");
        eq(CountingNumbers.followNe("じゅうはち", 17), "१८।", "じゅうはち after 17");
        eq(CountingNumbers.followNe("にじゅう。", 19), "२०।", "にじゅう after 19");
        eq(CountingNumbers.followNe("に。", 5), null, "not the next number");
        eq(CountingNumbers.followNe("さん。", -1), null, "no counting before");
        eq(CountingNumbers.followNe("いちじゅう", 9), null, "いちじゅう is not said");
        eq(CountingNumbers.followNe("はい。", 3), null, "a word");
        eq(String.valueOf(CountingNumbers.last("十五、十六十七十八。")), "18", "last");
        eq(String.valueOf(CountingNumbers.isCounting("18。")), "true", "magi.404 digits");
        eq(String.valueOf(CountingNumbers.isCounting("１９、２０。")), "true", "full-width digits");
        eq(String.valueOf(CountingNumbers.isCounting("2026。")), "false", "a year is not counting");
        eq(String.valueOf(CountingNumbers.isCounting("18時です。")), "false", "a sentence");
        eq(String.valueOf(CountingNumbers.isCounting("。")), "false", "punctuation only");
        eq(CountingNumbers.toVi("八十三五。"), "83, 5.", "magi.405 vi: 八十三五 (device 12-19 8:50: 835)");
        eq(CountingNumbers.toVi("九五。"), "9, 5.", "vi: 九五 (device: 95)");
        eq(CountingNumbers.toVi("一二三。"), "1, 2, 3.", "vi: one two three");
        eq(CountingNumbers.toVi("はい。"), null, "vi: a word");
        eq(CountingNumbers.toVi("八十。"), "80.", "vi: one number (device 12-20: 80 tuổi)");
        eq(CountingNumbers.fromCtc("八十三五。", "し八十三十五。"), "八十三十五。", "magi.406 CTC numerals (device 12-20 08:50:39)");
        eq(CountingNumbers.toVi(CountingNumbers.fromCtc("八十三五。", "し八十三十五。")), "80, 35.", "magi.406 then vi");
        eq(CountingNumbers.fromCtc("八十三十五。", "八十三五。"), null, "fewer 十 in CTC: kept");
        eq(CountingNumbers.fromCtc("はい。", "八十。"), null, "not counting: kept");
        eq(CountingNumbers.fromCtc("八十。", "やま八十十。"), null, "CTC not counting");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
    }
}
