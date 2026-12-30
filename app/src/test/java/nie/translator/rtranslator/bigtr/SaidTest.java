package nie.translator.rtranslator.bigtr;

/** Plain Java: Said (made-up sentences) */
public class SaidTest {
    static int failed;

    static void check(Object want, Object got, String what) {
        if (!String.valueOf(want).equals(String.valueOf(got))) { failed++; System.out.println("FAIL " + what + ": " + got); }
    }

    public static void main(String[] args) {
        Said s = new Said();
        check("[]", s.rows("ja", "ne", 0), "nothing yet");
        s.add("ja", "ne", "一", "A", 0);
        s.add("ne", "ja", "B", "二", 1000);
        check("[{src=ja, text=一, tgt=ne, out=A}, {src=ne, text=B, tgt=ja, out=二}]", s.rows("ja", "ne", 2000), "both sides, oldest first");
        check(0, s.rows("ja", "vi", 2000).size(), "another language: another conversation");
        s.add("ja", "ne", "三", "C", 2000);
        s.add("ja", "ne", "四", "D", 3000);
        check("B", s.rows("ja", "ne", 3000).get(0).get("text"), "three at most");
        check(1, s.rows("ja", "ne", 3000 + Said.KEEP_MS - 500).size(), "old ones go");
        s.add("ja", "ne", "長".repeat(200), "x".repeat(200), 400_000);
        check(0, s.rows("ja", "ne", 400_000).size(), "a very long one is left out");
        s.clear();
        System.out.println(failed == 0 ? "SaidTest: all passed" : failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
