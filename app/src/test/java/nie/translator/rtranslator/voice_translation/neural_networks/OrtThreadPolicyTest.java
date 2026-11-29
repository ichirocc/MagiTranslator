package nie.translator.rtranslator.voice_translation.neural_networks;

/** The shared ONNX Runtime pool: one processor left free, at most 4 intra-op threads, at least 1. */
public class OrtThreadPolicyTest {
    static int failures = 0;

    static void eq(int exp, int act, String what) {
        if (exp == act) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what + ": expected " + exp + ", got " + act); }
    }

    public static void main(String[] args) {
        eq(1, OrtThreadPolicy.forAvailableProcessors(0).intraOp, "no processors reported: 1 thread");
        eq(1, OrtThreadPolicy.forAvailableProcessors(1).intraOp, "1 processor: 1 thread");
        eq(1, OrtThreadPolicy.forAvailableProcessors(2).intraOp, "2 processors: 1 thread, 1 left free");
        eq(3, OrtThreadPolicy.forAvailableProcessors(4).intraOp, "4 processors: 3 threads");
        eq(4, OrtThreadPolicy.forAvailableProcessors(8).intraOp, "8 processors: capped at 4");
        eq(1, OrtThreadPolicy.forAvailableProcessors(8).interOp, "inter-op: 1");
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures != 0) System.exit(1);
    }
}
