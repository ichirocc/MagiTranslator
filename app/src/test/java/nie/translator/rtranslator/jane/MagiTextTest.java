package nie.translator.rtranslator.jane;

/** the trial switches rustText and rustTextCompare (plain Java, run by the release workflow): which result is used, and that the log says what ran */
public class MagiTextTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    /** the counts outlive the app for one version, and say which kinds differed, never a text */
    static void kept() {
        try {
            java.io.File f = java.io.File.createTempFile("rust_text_totals", null);
            f.delete();
            MagiText.onDiff = null;
            MagiText.forget();
            yes(MagiText.totals() == null, "no place given: no line");
            MagiText.keepIn(f, "magi.1");
            yes("magi.1：比べ 0 回、違い 0".equals(MagiText.totals()), "nothing compared yet");
            for (int i = 0; i < 1234; i++) MagiText.compared("tone", "a", "a", "the text");
            MagiText.compared("tone", "a", "b", "the text");
            MagiText.compared("finish_ne", "a", null, "the text");
            MagiText.compared("tone", "a", "c", "the text");
            String line = "magi.1：比べ 1,237 回、違い 3（finish_ne 1、tone 2）";
            yes(line.equals(MagiText.totals()), "counted by kind: " + MagiText.totals());
            MagiText.forget();   // the app closed
            MagiText.keepIn(f, "magi.1");
            yes(line.equals(MagiText.totals()), "the same after a restart");
            MagiText.keepIn(f, "magi.1");
            yes(line.equals(MagiText.totals()), "asked to keep twice: not counted twice");
            String file = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            yes(!file.contains("the text"), "no text in the file");
            MagiText.forget();
            MagiText.keepIn(f, "magi.2");
            yes("magi.2：比べ 0 回、違い 0".equals(MagiText.totals()), "another version starts from nothing");
            MagiText.forget();
            f.delete();
        } catch (java.io.IOException e) {
            yes(false, "the counts kept: " + e);
        }
    }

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
        MagiText.configure(MagiText.OFF, "warm phone");
        yes("not compared: warm phone".equals(MagiText.line()), "comparison resting: the reason in the log");
        MagiText.configure(MagiText.OFF, null);
        yes(MagiText.line() == null, "not resting any more: nothing in the log");
        System.setProperty("jane.jaTone", "false");
        MagiText.configure(MagiText.ON_COMPARE);
        yes("java only: jane.jaTone is switched off".equals(MagiText.line()), "a rule switched off: said");
        yes("j".equals(MagiText.pick("norm", () -> "j", "x")), "and the Java is used");
        kept();
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
