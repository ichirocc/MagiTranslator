package nie.translator.rtranslator.bigtr;

/** Plain Java */
public class RouteTest {
    static int failed;

    static void check(String want, Object got, String what) {
        if (!want.equals(String.valueOf(got))) { failed++; System.out.println("FAIL " + what + ": " + got); }
    }

    public static void main(String[] args) {
        check("COLAB", Route.AUTO.next(true, true, true), "the one that is on");
        check("null", Route.AUTO.next(true, false, true), "never both: the one is still on");
        check("KAGGLE", Route.AUTO.next(false, false, true), "the one is over: the other goes on");
        check("null", Route.AUTO.next(false, false, false), "no key");
        check("COLAB", Route.COLAB.next(true, true, true), "only the one");
        check("null", Route.COLAB.next(false, false, true), "never the other");
        check("KAGGLE", Route.KAGGLE.next(false, false, true), "only the other");
        check("null", Route.KAGGLE.next(true, true, true), "and not while the one is on");
        check("AUTO", Route.of(null), "not chosen yet");
        check("COLAB", Route.of("COLAB"), "kept");
        if (failed > 0) System.exit(1);
        System.out.println("RouteTest: all passed");
    }
}
