package nie.translator.rtranslator.jane;

/** the trial switches rustText and rustTextCompare (plain Java, run by the release workflow): which result is used, and that the log says what ran */
public class MagiTextTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        yes(MagiText.wanted(false, false) == MagiText.OFF && MagiText.wanted(false, true) == MagiText.COMPARE
                && MagiText.wanted(true, false) == MagiText.ON, "one switch");
        yes(MagiText.wanted(true, true) == MagiText.ON_COMPARE, "both switches: used and compared");
        yes(MagiText.usesRust(MagiText.ON, "a") && MagiText.usesRust(MagiText.ON_COMPARE, "a"), "on: the Rust's output");
        yes(!MagiText.usesRust(MagiText.COMPARE, "a") && !MagiText.usesRust(MagiText.ON_COMPARE, null), "only compared, or no output: the Java's");

        StringBuilder kinds = new StringBuilder();
        MagiText.onDiff = (kind, in) -> kinds.append(kind);
        MagiText.compared("same", "a", "a", "");
        MagiText.compared("other", "a", "b", "");
        yes(kinds.toString().equals("other"), "only a difference is reported");

        MagiText.sentenceDone();
        MagiText.sentenceDone();
        yes(MagiText.sentences() == 1, "two rules of one sentence count as one, a sentence without a comparison not at all");

        MagiText.configure(MagiText.OFF);
        yes(MagiText.line() == null, "off: nothing in the log");
        System.setProperty("jane.jaTone", "false");
        MagiText.configure(MagiText.ON_COMPARE);
        yes("java only: jane.jaTone is switched off".equals(MagiText.line()), "a rule switched off: said");
        yes("j".equals(MagiText.pick("norm", () -> "j", "x")), "and the Java is used");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
