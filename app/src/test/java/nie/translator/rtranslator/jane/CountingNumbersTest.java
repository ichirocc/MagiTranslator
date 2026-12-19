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
        eq(CountingNumbers.toNe("二十五。二十六。"), "२५, २६।", "12-19 13:19:17 (nothing added)");
        eq(CountingNumbers.toNe("三十五四十九。"), "३५, ४९।", "two numbers");
        eq(CountingNumbers.toNe("十九二十二十一二十三。"), "१९, २०, २१, २३।", "12-19 13:19:13");
        eq(CountingNumbers.toNe("十二。"), "१२।", "one number");
        eq(CountingNumbers.toNe("一二三。"), "१, २, ३।", "one two three");
        eq(CountingNumbers.toNe("はい二十六で終わりました。"), null, "a sentence: PLaMo");
        eq(CountingNumbers.toNe("一緒に。"), null, "a word");
        eq(CountingNumbers.toNe("。"), null, "punctuation only");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
    }
}
