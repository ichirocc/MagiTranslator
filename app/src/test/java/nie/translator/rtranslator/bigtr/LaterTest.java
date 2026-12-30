package nie.translator.rtranslator.bigtr;

/** Plain Java: Later */
public class LaterTest {
    static int failed;

    static void check(boolean want, boolean got, String what) {
        if (want != got) { failed++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        check(true, Later.meant(150, 100, 200), "said while it was prepared");
        check(true, Later.meant(100, 100, 200), "at the tap");
        check(false, Later.meant(99, 100, 200), "before the tap");
        check(false, Later.meant(200, 100, 200), "the model was ready: it was asked live");
        check(false, Later.meant(150, 0, 200), "never tapped");
        check(true, Later.gap(10, 0, 0), "nobody spoke yet");
        check(false, Later.gap(90_000, 1, 1_000), "a live sentence is on its way, however long");
        check(false, Later.gap(2_499, 0, 1_000), "one was just there");
        check(true, Later.gap(2_500, 0, 1_000), "a gap");
        System.out.println(failed == 0 ? "LaterTest ok" : failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
